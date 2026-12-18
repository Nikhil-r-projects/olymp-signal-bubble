package com.perry.signalbubble.engine;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

/**
 * Confluence Signal Engine v3, Java port of signal-analyzer/signal_engine.py.
 * Same parameters, layers and v2 decision rules. Checked bar-for-bar against the Python engine
 * by EngineParityTest (no Android dependencies, so it runs on a plain JVM).
 */
public final class Engine {
    // parameters (P in the Python engine)
    static final int EMA_FAST = 20, EMA_HTF = 50, ATR_N = 14, PIVOT_K = 3, ZONE_LOOKBACK = 300;
    static final double ZONE_MERGE_ATR = 0.35, MIN_RR = 1.5;
    static final int SWEEP_LOOKBACK = 30, RVOL_N = 20, CVD_N = 12, RSI_N = 14, HIGH_SCORE = 7, MED_SCORE = 5;
    static final double ATR_PCT_LO = 0.15, ATR_PCT_HI = 0.97;

    public static final class Bar {
        public final long ts; public final double open, high, low, close, volume;
        public Bar(long ts, double o, double h, double l, double c, double v) { this.ts = ts; open = o; high = h; low = l; close = c; volume = v; }
    }

    public static final class Call {
        public String time, call = "NO TRADE", confidence = "-", setup, trendRead, invalidation, testedHitRate, entryDeadline;
        public double price, entry = Double.NaN, stop = Double.NaN, target = Double.NaN, rr = Double.NaN;
        public int score = 0, expiryMinutes = 0;
        public boolean volumeData;
        public List<String> reasons = new ArrayList<>();
        // filled by analyzeLatest
        public long candleClosedAtMs; public long dataAgeSeconds;
    }

    public static final class Features {
        public Bar[] bars; public int n, bm; double[] O, H, L, C, V, atr, ema20, rsi, atrPct, clv, body, rvol, cvd, vwap;
        int[] tr1h, tr15, tr4h; boolean[] ph, pl; boolean hasVol;
        public double close(int i) { return C[i]; }
    }

    static boolean fin(double x) { return !Double.isNaN(x) && !Double.isInfinite(x); }
    static double sign(double x) { return fin(x) ? Math.signum(x) : Double.NaN; }

    /** Sorts by time and drops duplicate timestamps (keeps the first, like pandas). */
    public static Bar[] clean(List<Bar> raw) {
        TreeMap<Long, Bar> m = new TreeMap<>();
        for (Bar b : raw) m.putIfAbsent(b.ts, b);
        return m.values().toArray(new Bar[0]);
    }

    static double[] ewm(double[] xs, double alpha) {
        double[] out = new double[xs.length]; double y = Double.NaN;
        for (int i = 0; i < xs.length; i++) {
            double x = xs[i];
            if (!fin(x)) { out[i] = y; continue; }
            y = fin(y) ? alpha * x + (1 - alpha) * y : x;
            out[i] = y;
        }
        return out;
    }
    static double[] ema(double[] xs, int n) { return ewm(xs, 2.0 / (n + 1)); }

    public static int baseMinutes(Bar[] bars) {
        TreeMap<Long, Integer> cnt = new TreeMap<>();
        for (int i = 1; i < bars.length; i++) cnt.merge(bars[i].ts - bars[i - 1].ts, 1, Integer::sum);
        long best = 300000; int bc = -1;
        for (Map.Entry<Long, Integer> e : cnt.entrySet()) if (e.getValue() > bc) { best = e.getKey(); bc = e.getValue(); }
        return (int) (best / 60000);
    }

    static int[] htfTrend(Bar[] bars, int ruleMin, int n, int bm) {
        long R = ruleMin * 60000L;
        List<long[]> starts = new ArrayList<>(); List<Double> closes = new ArrayList<>();
        for (Bar b : bars) {
            long k = Math.floorDiv(b.ts, R) * R;
            if (!starts.isEmpty() && starts.get(starts.size() - 1)[0] == k) closes.set(closes.size() - 1, b.close);
            else { starts.add(new long[]{k}); closes.add(b.close); }
        }
        double[] hc = new double[closes.size()]; for (int i = 0; i < hc.length; i++) hc[i] = closes.get(i);
        double[] e = ema(hc, n); int[] tr = new int[hc.length];
        for (int i = 0; i < hc.length; i++) {
            double slope = i >= 3 ? e[i] - e[i - 3] : Double.NaN;
            tr[i] = (hc[i] > e[i] && slope > 0) ? 1 : (hc[i] < e[i] && slope < 0) ? -1 : 0;
        }
        int[] out = new int[bars.length]; int j = -1;
        for (int i = 0; i < bars.length; i++) {
            long ct = bars[i].ts + bm * 60000L;
            while (j + 1 < starts.size() && starts.get(j + 1)[0] + R <= ct) j++;
            out[i] = j >= 0 ? tr[j] : 0;
        }
        return out;
    }

    static double[] rollingMean(double[] xs, int n) {
        double[] out = new double[xs.length];
        for (int i = 0; i < xs.length; i++) {
            if (i < n - 1) { out[i] = Double.NaN; continue; }
            double s = 0; boolean ok = true;
            for (int j = i - n + 1; j <= i; j++) { if (!fin(xs[j])) { ok = false; break; } s += xs[j]; }
            out[i] = ok ? s / n : Double.NaN;
        }
        return out;
    }

    public static Features features(Bar[] bars) {
        Features f = new Features(); int n = bars.length; f.bars = bars; f.n = n; f.bm = baseMinutes(bars);
        f.O = new double[n]; f.H = new double[n]; f.L = new double[n]; f.C = new double[n]; f.V = new double[n];
        for (int i = 0; i < n; i++) { f.O[i] = bars[i].open; f.H[i] = bars[i].high; f.L[i] = bars[i].low; f.C[i] = bars[i].close; f.V[i] = bars[i].volume; }
        double[] tr = new double[n];
        for (int i = 0; i < n; i++) tr[i] = i == 0 ? f.H[i] - f.L[i] :
                Math.max(f.H[i] - f.L[i], Math.max(Math.abs(f.H[i] - f.C[i - 1]), Math.abs(f.L[i] - f.C[i - 1])));
        f.atr = ewm(tr, 1.0 / ATR_N);
        f.ema20 = ema(f.C, EMA_FAST);
        double[] up = new double[n], dn = new double[n]; up[0] = dn[0] = Double.NaN;
        for (int i = 1; i < n; i++) { double d = f.C[i] - f.C[i - 1]; up[i] = Math.max(d, 0); dn[i] = Math.max(-d, 0); }
        double[] eu = ewm(up, 1.0 / RSI_N), ed = ewm(dn, 1.0 / RSI_N);
        f.rsi = new double[n];
        for (int i = 0; i < n; i++) f.rsi[i] = (ed[i] == 0 || !fin(ed[i])) ? Double.NaN : 100 - 100 / (1 + eu[i] / ed[i]);
        f.atrPct = new double[n];
        for (int i = 0; i < n; i++) {
            int lo = Math.max(0, i - 499), cnt = i - lo + 1;
            if (cnt < 100) { f.atrPct[i] = Double.NaN; continue; }
            int less = 0, eq = 0; double a = f.atr[i];
            for (int j = lo; j <= i; j++) { if (f.atr[j] < a) less++; else if (f.atr[j] == a) eq++; }
            f.atrPct[i] = (less + (eq + 1) / 2.0) / cnt;
        }
        f.tr1h = htfTrend(bars, 60, EMA_HTF, f.bm); f.tr15 = htfTrend(bars, 15, EMA_HTF, f.bm);
        f.tr4h = htfTrend(bars, 240, EMA_HTF, f.bm);
        f.clv = new double[n]; f.body = new double[n];
        for (int i = 0; i < n; i++) {
            double rng = f.H[i] - f.L[i];
            f.clv[i] = rng != 0 ? (2 * f.C[i] - f.H[i] - f.L[i]) / rng : 0;
            f.body[i] = rng != 0 ? Math.abs(f.C[i] - f.O[i]) / rng : Double.NaN;
        }
        int finV = 0, posV = 0;
        for (double v : f.V) { if (fin(v)) finV++; if (fin(v) && v > 0) posV++; }
        f.hasVol = (double) finV / n > 0.9 && (double) posV / n > 0.9;
        f.rvol = new double[n]; f.cvd = new double[n]; f.vwap = new double[n];
        Arrays.fill(f.rvol, Double.NaN); Arrays.fill(f.cvd, Double.NaN); Arrays.fill(f.vwap, Double.NaN);
        if (f.hasVol) {
            double[] vm = rollingMean(f.V, RVOL_N);
            double[] delta = new double[n];
            for (int i = 0; i < n; i++) { f.rvol[i] = f.V[i] / vm[i]; delta[i] = f.V[i] * f.clv[i]; }
            double[] ds = rollingMean(delta, CVD_N), vs = rollingMean(f.V, CVD_N);
            for (int i = 0; i < n; i++) f.cvd[i] = (ds[i] * CVD_N) / (vs[i] * CVD_N);
            long day = Long.MIN_VALUE; double pv = 0, vv = 0;
            for (int i = 0; i < n; i++) {
                long d = Math.floorDiv(bars[i].ts, 86400000L);
                if (d != day) { day = d; pv = 0; vv = 0; }
                if (fin(f.V[i])) { pv += f.C[i] * f.V[i]; vv += f.V[i]; }
                f.vwap[i] = pv / vv;
            }
        }
        int k = PIVOT_K; f.ph = new boolean[n]; f.pl = new boolean[n];
        for (int i = k; i < n - k; i++) {
            double mx = Double.NEGATIVE_INFINITY, mn = Double.POSITIVE_INFINITY;
            for (int j = i - k; j <= i + k; j++) { mx = Math.max(mx, f.H[j]); mn = Math.min(mn, f.L[j]); }
            f.ph[i] = f.H[i] == mx; f.pl[i] = f.L[i] == mn;
        }
        return f;
    }

    // zone = {min, max, count}
    static List<double[]>[] zonesAt(Features f, int t) {
        int lo = Math.max(0, t - ZONE_LOOKBACK), hi = t - PIVOT_K;
        List<double[]> sup = new ArrayList<>(), res = new ArrayList<>();
        @SuppressWarnings("unchecked") List<double[]>[] out = new List[]{sup, res};
        if (hi <= lo) return out;
        List<Double> lv = new ArrayList<>();
        for (int i = lo; i <= hi; i++) if (f.ph[i]) lv.add(f.H[i]);
        for (int i = lo; i <= hi; i++) if (f.pl[i]) lv.add(f.L[i]);
        Collections.sort(lv);
        double a = f.atr[t]; List<List<Double>> zones = new ArrayList<>();
        for (double x : lv) {
            List<Double> cur = zones.isEmpty() ? null : zones.get(zones.size() - 1);
            if (cur != null && x - cur.get(cur.size() - 1) <= ZONE_MERGE_ATR * a) cur.add(x);
            else { List<Double> z = new ArrayList<>(); z.add(x); zones.add(z); }
        }
        double px = f.C[t];
        for (List<Double> c : zones) {
            double[] z = {Collections.min(c), Collections.max(c), c.size()};
            if (z[1] < px) sup.add(z);
            if (z[0] > px) res.add(z);
        }
        sup.sort((p, q) -> Double.compare(q[1], p[1]));
        res.sort((p, q) -> Double.compare(p[0], q[0]));
        return out;
    }

    static int structureAt(Features f, int t) {
        int a = Math.max(0, t - 200), b = t - PIVOT_K;
        List<Double> hs = new ArrayList<>(), ls = new ArrayList<>();
        for (int i = a; i <= b; i++) { if (f.ph[i]) hs.add(f.H[i]); if (f.pl[i]) ls.add(f.L[i]); }
        if (hs.size() < 2 || ls.size() < 2) return 0;
        double h0 = hs.get(hs.size() - 2), h1 = hs.get(hs.size() - 1), l0 = ls.get(ls.size() - 2), l1 = ls.get(ls.size() - 1);
        return (h1 > h0 && l1 > l0) ? 1 : (h1 < h0 && l1 < l0) ? -1 : 0;
    }

    static boolean sessionOk(long ts, String kind) {
        long minOfDay = Math.floorMod(ts, 86400000L) / 60000; int h = (int) (minOfDay / 60);
        if (kind.equals("nse")) return minOfDay >= 240 && minOfDay < 585;
        if (kind.equals("us")) return minOfDay >= 825 && minOfDay < 1185;
        int dow = Math.floorMod(Math.floorDiv(ts, 86400000L) + 3, 7); // 0 = Monday
        if (dow >= 5) return false;            // weekend quotes are not real tradable prices
        if (h >= 5 && h <= 9) return false;    // 05:00-09:59 UTC (10:30-15:30 IST): tested weak
        return !(h >= 20 && h <= 23);
    }

    /** Usual release times of major scheduled news, in each centre's local time. */
    static final String[] NEWS_ZONES = {"America/New_York", "Europe/London", "Europe/Berlin"};
    static final int[][] NEWS_TIMES = {{8 * 60 + 30, 10 * 60, 14 * 60}, {7 * 60, 12 * 60}, {14 * 60 + 15, 14 * 60 + 45}};

    /** True within 15 minutes either side of a usual major-news release time. */
    static boolean nearNews(long ts) {
        java.time.Instant at = java.time.Instant.ofEpochMilli(ts);
        for (int z = 0; z < NEWS_ZONES.length; z++) {
            java.time.ZonedDateTime lt = at.atZone(java.time.ZoneId.of(NEWS_ZONES[z]));
            int mm = lt.getHour() * 60 + lt.getMinute();
            for (int x : NEWS_TIMES[z]) if (Math.abs(mm - x) <= 15) return true;
        }
        return false;
    }

    static double minRange(double[] xs, int a, int b) { double m = Double.POSITIVE_INFINITY; for (int i = Math.max(0, a); i < b; i++) m = Math.min(m, xs[i]); return m; }
    static double maxRange(double[] xs, int a, int b) { double m = Double.NEGATIVE_INFINITY; for (int i = Math.max(0, a); i < b; i++) m = Math.max(m, xs[i]); return m; }
    /** Python's f"{x:.1f}" (exact binary value, half-even). */
    static String f1(double x) { return new BigDecimal(x).setScale(1, RoundingMode.HALF_EVEN).toPlainString(); }
    /** Python's f"{x:.6g}" for ordinary prices. */
    public static String g6(double x) { return new BigDecimal(x).round(new MathContext(6, RoundingMode.HALF_EVEN)).stripTrailingZeros().toPlainString(); }
    public static String isoUTC(long ts) {
        java.time.LocalDateTime d = java.time.LocalDateTime.ofEpochSecond(Math.floorDiv(ts, 1000L), 0, java.time.ZoneOffset.UTC);
        return String.format(Locale.US, "%04d-%02d-%02d %02d:%02d:%02d", d.getYear(), d.getMonthValue(), d.getDayOfMonth(), d.getHour(), d.getMinute(), d.getSecond());
    }

    public static Call decide(Features f, int t, String kind) {
        double px = f.C[t], a = f.atr[t];
        Call out = new Call(); out.time = isoUTC(f.bars[t].ts); out.price = px;
        List<String> R = out.reasons;
        if (t < 120 || !fin(a) || a <= 0) { R.add("not enough history"); return out; }
        if (!sessionOk(f.bars[t].ts, kind)) { R.add("outside good trading hours"); return out; }
        if (kind.equals("fx") && nearNews(f.bars[t].ts)) { R.add("within 15 min of a usual major-news time"); return out; }
        if (fin(f.atrPct[t]) && f.atrPct[t] < ATR_PCT_LO) { R.add("volatility too low (chop)"); return out; }
        if (fin(f.atrPct[t]) && f.atrPct[t] > ATR_PCT_HI) { R.add("volatility spike (news?) - stand aside"); return out; }

        List<double[]>[] zr = zonesAt(f, t); List<double[]> sup = zr[0], res = zr[1];
        int st = structureAt(f, t); boolean hv = f.hasVol; int p = t - 1;
        double rOpen = f.O[t], rHigh = f.H[t], rLow = f.L[t], rEma = f.ema20[t], rClv = f.clv[t], rBody = f.body[t];
        double rRvol = f.rvol[t], rCvd = f.cvd[t], rVwap = f.vwap[t], rRsi = f.rsi[t]; int tr1h = f.tr1h[t], tr15 = f.tr15[t];
        double pOpen = f.O[p], pHigh = f.H[p], pLow = f.L[p], pClose = f.C[p], pClv = f.clv[p], pRvol = f.rvol[p];

        Integer bestS = null; int bestD = 0; String bestSetup = null; List<String> bestWhy = null;
        for (int d : new int[]{1, -1}) {
            int s = 0; String setup = null; List<String> why = new ArrayList<>();
            if (tr1h == d) { s += 2; why.add("1h trend agrees"); } else if (tr1h == -d) { s -= 3; why.add("1h trend AGAINST"); }
            if (tr15 == d) { s += 1; why.add("15m trend agrees"); } else if (tr15 == -d) s -= 1;
            if (st == d) { s += 1; why.add(d == 1 ? "structure HH/HL" : "structure LH/LL"); }
            double[] near = d == 1 ? (sup.isEmpty() ? null : sup.get(0)) : (res.isEmpty() ? null : res.get(0));
            double[] opp = d == 1 ? (res.isEmpty() ? null : res.get(0)) : (sup.isEmpty() ? null : sup.get(0));
            double loSeg = minRange(f.L, t - SWEEP_LOOKBACK, t - 1), hiSeg = maxRange(f.H, t - SWEEP_LOOKBACK, t - 1);
            boolean touched, rej;
            if (d == 1) {
                touched = rLow <= (near != null ? near[1] + 0.2 * a : rEma) || rLow <= rEma;
                rej = px > rOpen && rClv > 0.3 && px > rEma;
            } else {
                touched = rHigh >= (near != null ? near[0] - 0.2 * a : rEma) || rHigh >= rEma;
                rej = px < rOpen && rClv < -0.3 && px < rEma;
            }
            if (touched && rej && tr1h == d) setup = "A pullback-rejection";
            if (d == 1 && rLow < loSeg && px > loSeg && rClv > 0.2) setup = "B liquidity sweep reversal";
            if (d == -1 && rHigh > hiSeg && px < hiSeg && rClv < -0.2) setup = "B liquidity sweep reversal";
            double[] zoneBrk = null;
            if (d == 1) { for (int i = 0; i < Math.min(2, sup.size()); i++) { double[] z = sup.get(i); if (pClose <= z[1] && z[1] < px) zoneBrk = z; } }
            else { for (int i = 0; i < Math.min(2, res.size()); i++) { double[] z = res.get(i); if (pClose >= z[0] && z[0] > px) zoneBrk = z; } }
            if (zoneBrk != null && rBody > 0.6 && (!hv || rRvol > 1.5) && tr1h == d) setup = "C breakout with conviction";
            if (setup == null) continue;
            s += 2; why.add("trigger: " + setup);
            boolean engulf = (d == 1 && px > pOpen && rOpen <= pClose && pClose < pOpen) || (d == -1 && px < pOpen && rOpen >= pClose && pClose > pOpen);
            double rng = rHigh - rLow;
            boolean pin = rng > 0 && ((d == 1 && (Math.min(rOpen, px) - rLow) / rng > 0.55) || (d == -1 && (rHigh - Math.max(rOpen, px)) / rng > 0.55));
            if (engulf) { s += 1; why.add("engulfing candle"); } else if (pin) { s += 1; why.add("rejection wick (pin bar)"); }
            if (hv && fin(rRvol)) {
                if (rRvol > 1.2 && sign(rClv) == d) { s += 1; why.add("volume " + f1(rRvol) + "x avg on signal candle"); }
                if (sign(rCvd) == d && Math.abs(rCvd) > 0.1) { s += 1; why.add("cumulative delta (buy-sell proxy) agrees"); }
                else if (sign(rCvd) == -d && Math.abs(rCvd) > 0.1) { s -= 1; why.add("delta disagrees"); }
                if (pRvol > 1.8 && pHigh - pLow < 0.7 * a && sign(pClv) == -d) { s += 1; why.add("absorption: heavy opposite volume failed to move price"); }
                if (fin(rVwap) && sign(px - rVwap) == d) { s += 1; why.add("price on right side of VWAP"); }
            }
            if ((d == 1 && rRsi > 72) || (d == -1 && rRsi < 28)) { s -= 2; why.add("momentum stretched (RSI)"); }
            double stop, tgt;
            if (d == 1) {
                double swing = Math.min(rLow, minRange(f.L, t - 5, t));
                stop = Math.min(swing, near != null && setup.startsWith("A") ? near[0] : swing) - 0.2 * a;
                stop = Math.min(stop, px - 1.0 * a);
                tgt = opp != null ? opp[0] : px + 2.5 * (px - stop);
            } else {
                double swing = Math.max(rHigh, maxRange(f.H, t - 5, t));
                stop = Math.max(swing, near != null && setup.startsWith("A") ? near[1] : swing) + 0.2 * a;
                stop = Math.max(stop, px + 1.0 * a);
                tgt = opp != null ? opp[1] : px - 2.5 * (stop - px);
            }
            double risk = Math.abs(px - stop), rr = risk != 0 ? Math.abs(tgt - px) / risk : 0;
            if (rr > 4) { rr = 4; }
            if (rr < MIN_RR) { why.add("reward:risk only " + f1(rr) + " - next zone too close"); s -= 10; }
            else if (rr >= 2.5) { s += 1; why.add("room to run (R:R " + f1(rr) + ")"); }
            if (bestS == null || s > bestS) { bestS = s; bestD = d; bestSetup = setup; bestWhy = why; }
        }
        if (bestS == null) { R.add("no valid setup on this candle (no pullback rejection, sweep or breakout)"); return out; }
        int s = bestS, d = bestD; String setup = bestSetup;
        String grade = (s >= HIGH_SCORE && (hv || s >= HIGH_SCORE + 1)) ? "HIGH" : s >= MED_SCORE ? "MEDIUM" : null;
        out.score = s; out.reasons = bestWhy;
        if (grade == null) { bestWhy.add("score " + s + " below " + MED_SCORE + " - not enough confluence"); return out; }
        String lean = d == 1 ? "BUY" : "SELL";
        out.trendRead = lean + " impulse (" + setup + ", confluence score " + s + ")"; out.volumeData = hv;
        if (!kind.equals("fx")) { bestWhy.add("stocks: no setup in this engine beat 50% in testing -> NO TRADE (lean shown for study only)"); return out; }
        if (setup.startsWith("B")) { bestWhy.add("liquidity-sweep setup tested at ~50% -> NO TRADE"); return out; }
        if (f.tr4h[t] == d) { bestWhy.add("4h trend supports this move, so fading it tested weak -> NO TRADE"); return out; }
        int fd = -d;
        double stop2 = fd == -1 ? rHigh + 0.25 * a : rLow - 0.25 * a, tgt2 = px + fd * 1.0 * a;
        out.call = fd == 1 ? "BUY" : "SELL"; out.confidence = "MEDIUM"; out.setup = "Exhaustion fade of " + setup;
        out.entry = px; out.stop = stop2; out.target = tgt2;
        out.rr = Math.round(Math.abs(tgt2 - px) / Math.abs(px - stop2) * 100) / 100.0;
        out.expiryMinutes = 3 * f.bm;
        out.testedHitRate = "~59% on 418 weekday signals, Sep-Dec 2026 (59.4% on 106 unseen), 15-min expiry, entry at candle close";
        out.entryDeadline = "enter within 60 seconds of the signal candle closing; a 5-minute delay cut the tested hit rate to ~54% (below Olymp break-even)";
        out.invalidation = "price trades " + (fd == -1 ? "above" : "below") + " " + g6(stop2);
        bestWhy.add("strong " + lean + " impulse candle on 5m: short-term traders chasing it tend to get trapped; the next 15 min usually retraces");
        return out;
    }

    public static final class Analysis { public Call call; public Features features; }

    /** Analyses the latest CLOSED candle (drops a still-forming one), like `signal_engine.py analyze`. */
    public static Analysis analyzeLatest(List<Bar> raw, String kind, long nowMs) {
        Bar[] bars = clean(raw);
        int bm = baseMinutes(bars);
        if (bars[bars.length - 1].ts + bm * 60000L > nowMs) bars = Arrays.copyOf(bars, bars.length - 1);
        Features f = features(bars);
        Call c = decide(f, f.n - 1, kind);
        c.candleClosedAtMs = bars[bars.length - 1].ts + bm * 60000L;
        c.dataAgeSeconds = Math.round((nowMs - c.candleClosedAtMs) / 1000.0);
        Analysis an = new Analysis(); an.call = c; an.features = f; return an;
    }

    /** "WIN"/"LOSS" if the call's expiry is inside the data, else null. Tie counts as LOSS, as in Python. */
    public static String fixedTimeResult(Features f, long barTs, String call, int expiryMinutes) {
        int t = -1;
        for (int i = 0; i < f.n; i++) if (f.bars[i].ts == barTs) { t = i; break; }
        if (t < 0) return null;
        int nb = Math.max(1, expiryMinutes / f.bm);
        if (t + nb >= f.n) return null;
        int d = call.equals("BUY") ? 1 : -1;
        return Math.signum(f.C[t + nb] - f.C[t]) == d ? "WIN" : "LOSS";
    }
}
