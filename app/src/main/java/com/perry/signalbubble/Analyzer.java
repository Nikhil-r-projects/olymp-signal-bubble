package com.perry.signalbubble;

import android.content.Context;
import com.perry.signalbubble.engine.Engine;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Fetches live 5-minute candles, runs the engine, applies the honesty gates, logs and grades calls.
 *  Must be called off the main thread. Never talks to Olymp Trade. */
public final class Analyzer {
    static final int ENTRY_WINDOW_S = 60;

    public static final class Result {
        public boolean ok; public String error, errorCode;
        public Engine.Call call; public String symbol, status, statusNote, missedCall; public long deadlineMs;
        public CallLog.Stats stats;
    }

    static final class ApiError extends Exception { final String code; ApiError(String code, String msg) { super(msg); this.code = code; } }

    /** Twelve Data's free plan allows 8 requests a minute. Every request goes through here so the app never
     *  sends a 9th one inside a minute (scanning all pairs would otherwise hit the limit). */
    static final int PER_MINUTE = 8;
    private static final ArrayDeque<Long> SENT = new ArrayDeque<>();
    static void takeSlot() throws ApiError {
        synchronized (SENT) {
            long now = System.currentTimeMillis();
            while (!SENT.isEmpty() && now - SENT.peekFirst() >= 60000) SENT.pollFirst();
            if (SENT.size() >= PER_MINUTE) {
                long wait = (60000 - (now - SENT.peekFirst()) + 999) / 1000;
                throw new ApiError("RATE_LOCAL", "Holding back to stay inside the free plan's 8 checks a minute. Try again in " + wait + "s.");
            }
            SENT.addLast(now);
        }
    }
    /** Free slots left in the current minute. */
    static int slotsLeft() {
        synchronized (SENT) {
            long now = System.currentTimeMillis();
            while (!SENT.isEmpty() && now - SENT.peekFirst() >= 60000) SENT.pollFirst();
            return PER_MINUTE - SENT.size();
        }
    }

    // Candles already downloaded this session, per pair. After the first full download only the newest few candles
    // are fetched, so scanning every pair at each close stays light on mobile data.
    static final int KEEP = 5000;
    private static final Map<String, TreeMap<Long, Engine.Bar>> CACHE = new HashMap<>();

    /** Up to 5,000 recent candles for a pair: from the cache topped up with the newest candles, or a full download. */
    public static List<Engine.Bar> history(String symbol, String key) throws ApiError {
        TreeMap<Long, Engine.Bar> have;
        synchronized (CACHE) { have = CACHE.get(symbol); have = have == null ? null : new TreeMap<>(have); }
        long now = System.currentTimeMillis();
        boolean fresh = have != null && have.size() >= MIN_BARS && now - have.lastKey() < 4 * 3600_000L;
        List<Engine.Bar> got = fetch(symbol, key, fresh ? 60 : KEEP);
        if (!fresh) have = new TreeMap<>();
        for (Engine.Bar b : got) have.put(b.ts, b); // newer copy of a candle replaces the older one (it may have been still forming)
        while (have.size() > KEEP) have.pollFirstEntry();
        synchronized (CACHE) { CACHE.put(symbol, have); }
        return new ArrayList<>(have.values());
    }

    public static List<Engine.Bar> fetch(String symbol, String key, int outputsize) throws ApiError {
        takeSlot();
        HttpURLConnection con = null;
        try {
            String url = "https://api.twelvedata.com/time_series?symbol=" + URLEncoder.encode(symbol, "UTF-8")
                    + "&interval=5min&outputsize=" + outputsize + "&timezone=UTC&order=ASC";
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestProperty("Authorization", "apikey " + key);
            con.setConnectTimeout(10000); con.setReadTimeout(15000); con.setUseCaches(false);
            int code = con.getResponseCode();
            InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
            String body = in == null ? "{}" : readAll(in);
            JSONObject j;
            try { j = new JSONObject(body); } catch (Exception e) { j = new JSONObject(); }
            if ("error".equals(j.optString("status")) || code >= 400) {
                int c = j.optInt("code", code);
                if (c == 401 || c == 403) throw new ApiError("BAD_KEY", "Twelve Data rejected the API key. Open the app and check it.");
                if (c == 429) throw new ApiError("RATE", "Twelve Data limit reached (free plan: 8 a minute, 800 a day). Wait a minute and try again.");
                throw new ApiError("API", "Twelve Data: " + j.optString("message", "request failed"));
            }
            JSONArray v = j.optJSONArray("values");
            if (v == null || v.length() < Math.min(300, outputsize)) throw new ApiError("DATA", "Not enough candle history came back for this asset.");
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            List<Engine.Bar> bars = new ArrayList<>();
            for (int i = 0; i < v.length(); i++) {
                JSONObject b = v.getJSONObject(i);
                String dt = b.getString("datetime"); if (dt.length() == 10) dt += " 00:00:00";
                long ts = fmt.parse(dt).getTime();
                bars.add(new Engine.Bar(ts, num(b, "open"), num(b, "high"), num(b, "low"), num(b, "close"), num(b, "volume")));
            }
            return bars;
        } catch (ApiError e) { throw e;
        } catch (IOException e) { throw new ApiError("NETWORK", "Couldn't reach Twelve Data. Check your internet connection.");
        } catch (Exception e) { throw new ApiError("API", "Couldn't read the market data: " + e.getMessage());
        } finally { if (con != null) con.disconnect(); }
    }

    static double num(JSONObject o, String k) {
        String s = o.optString(k, ""); if (s.isEmpty()) return Double.NaN;
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return Double.NaN; }
    }

    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) bo.write(b, 0, n);
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Candles needed for the 4-hour trend to match full history (99.7% agreement at 5,000 in testing). */
    static final int MIN_BARS = 4000;

    public static Result analyze(Context ctx, String symbol, boolean otc, String source) {
        Result r = new Result(); r.symbol = symbol;
        String status = Markets.STATUS.get(symbol);
        if (status == null) { r.errorCode = "UNSUPPORTED"; r.error = symbol + " isn't supported. Pick a forex pair or gold."; return r; }
        r.status = status; r.statusNote = Markets.note(status);
        if (otc) {
            r.ok = true; r.call = new Engine.Call();
            r.call.reasons.add("This is an OTC asset. OTC prices are made by Olymp Trade itself (often at weekends), not by the real market, so live market data can't read them. The engine was never tested on OTC.");
            return r;
        }
        if (!Integrity.genuine(ctx)) { r.errorCode = "TAMPERED"; r.error = "This copy of the app has been modified by someone else. Uninstall it and install the official version from the GitHub Releases page."; return r; }
        String key = Prefs.key(ctx);
        if (key.isEmpty()) { r.errorCode = "NO_KEY"; r.error = "Add your free Twelve Data API key in the app first."; return r; }
        List<Engine.Bar> raw;
        try { raw = history(symbol, key); } catch (ApiError e) { r.errorCode = e.code; r.error = e.getMessage(); return r; }
        long now = System.currentTimeMillis();
        Engine.Analysis an = Engine.analyzeLatest(raw, "fx", now);
        Engine.Call c = an.call;
        if (c.dataAgeSeconds > 15 * 60) {
            if (!c.call.equals("NO TRADE")) r.missedCall = c.call;
            c.call = "NO TRADE"; c.confidence = "-";
            c.reasons.add("Latest closed candle is " + Math.round(c.dataAgeSeconds / 60.0) + " min old: the market looks closed (forex shuts Fri ~22:00 to Sun ~22:00 UTC, Sat 3:30 am to Mon 3:30 am India time) or the feed is delayed.");
        } else if (raw.size() < MIN_BARS && !c.call.equals("NO TRADE")) {
            r.missedCall = c.call; c.call = "NO TRADE"; c.confidence = "-";
            c.reasons.add("Only " + raw.size() + " candles came back; the 4-hour trend check needs about " + MIN_BARS + " to match testing.");
        } else if (!Markets.tradable(symbol) && !c.call.equals("NO TRADE")) {
            r.missedCall = c.call; c.call = "NO TRADE"; c.confidence = "-";
            c.reasons.add(Markets.skipReason(symbol));
        } else if (!c.call.equals("NO TRADE") && c.dataAgeSeconds > ENTRY_WINDOW_S) {
            r.missedCall = c.call; c.call = "NO TRADE"; c.confidence = "-";
            c.reasons.add("Too late: the signal candle closed " + c.dataAgeSeconds + "s ago. The edge only held when entered within 60s. Turn on Watch so the check runs right at each candle close.");
        }
        if (!c.call.equals("NO TRADE")) r.deadlineMs = c.candleClosedAtMs + ENTRY_WINDOW_S * 1000L;
        r.call = c; r.ok = true;

        JSONArray log = CallLog.read(ctx);
        grade(log, symbol, an.features);
        boolean exists = false;
        for (int i = 0; i < log.length(); i++) {
            JSONObject o = log.optJSONObject(i);
            if (o != null && symbol.equals(o.optString("symbol")) && c.time.equals(o.optString("bar_time"))) {
                exists = true;
                if (o.optString("call").equals("NO TRADE") && !c.call.equals("NO TRADE")) put(o, c, r);
            }
        }
        if (!exists) {
            JSONObject o = new JSONObject();
            try {
                SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US); f.setTimeZone(TimeZone.getTimeZone("UTC"));
                o.put("logged_at", f.format(new Date(now))); o.put("symbol", symbol); o.put("bar_time", c.time);
                o.put("fixed_time_result", ""); o.put("source", source);
                StringBuilder notes = new StringBuilder(); for (String s : c.reasons) { if (notes.length() > 0) notes.append("; "); notes.append(s); }
                o.put("notes", notes.length() > 300 ? notes.substring(0, 300) : notes.toString());
                put(o, c, r);
            } catch (Exception ignored) { }
            log.put(o);
        }
        CallLog.write(ctx, log);
        r.stats = CallLog.stats(log);
        return r;
    }

    static void put(JSONObject o, Engine.Call c, Result r) {
        try {
            o.put("rule", CallLog.RULE); o.put("call", c.call); o.put("confidence", c.confidence); o.put("setup", c.setup == null ? "" : c.setup);
            o.put("entry", Double.isNaN(c.entry) ? "" : Engine.g6(c.entry)); o.put("stop", Double.isNaN(c.stop) ? "" : Engine.g6(c.stop));
            o.put("target", Double.isNaN(c.target) ? "" : Engine.g6(c.target)); o.put("rr", Double.isNaN(c.rr) ? "" : String.valueOf(c.rr));
            o.put("expiry_minutes", c.expiryMinutes == 0 ? "" : String.valueOf(c.expiryMinutes));
            o.put("missed_call", r.missedCall == null ? "" : r.missedCall);
        } catch (Exception ignored) { }
    }

    static int grade(JSONArray log, String symbol, Engine.Features f) {
        int changed = 0;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US); fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        for (int i = 0; i < log.length(); i++) {
            JSONObject o = log.optJSONObject(i); if (o == null) continue;
            String call = o.optString("call");
            if (!symbol.equals(o.optString("symbol")) || !o.optString("fixed_time_result").isEmpty() || !(call.equals("BUY") || call.equals("SELL"))) continue;
            try {
                long ts = fmt.parse(o.getString("bar_time")).getTime();
                String res = Engine.fixedTimeResult(f, ts, call, Integer.parseInt(o.optString("expiry_minutes", "15")));
                if (res != null) { o.put("fixed_time_result", res); changed++; }
            } catch (Exception ignored) { }
        }
        return changed;
    }

    /** Grades waiting calls for every symbol (one request per symbol, max 7). */
    public static String gradeAll(Context ctx) {
        String key = Prefs.key(ctx);
        if (key.isEmpty()) return "Add your API key first.";
        JSONArray log = CallLog.read(ctx);
        LinkedHashSet<String> syms = new LinkedHashSet<>();
        for (int i = 0; i < log.length(); i++) {
            JSONObject o = log.optJSONObject(i); if (o == null) continue;
            String call = o.optString("call");
            if ((call.equals("BUY") || call.equals("SELL")) && o.optString("fixed_time_result").isEmpty()) syms.add(o.optString("symbol"));
        }
        StringBuilder err = new StringBuilder(); int n = 0;
        for (String s : syms) {
            if (n++ >= 7) break;
            try { grade(log, s, Engine.analyzeLatest(history(s, key), "fx", System.currentTimeMillis()).features); }
            catch (ApiError e) { err.append(s).append(": ").append(e.getMessage()).append(' '); }
        }
        CallLog.write(ctx, log);
        return err.length() == 0 ? "Done." : "Some failed: " + err;
    }
    /** Pairs to scan at this candle: every tested pair, at most as many as the free plan allows this minute.
     *  When one has to be left out, a different one is left out at each candle so every pair gets its turn. */
    public static List<String> scanList(long now) {
        List<String> all = new ArrayList<>();
        for (String s : Markets.symbols()) if (Markets.tradable(s)) all.add(s);
        int room = Math.min(all.size(), slotsLeft());
        if (room >= all.size()) return all;
        int start = (int) ((now / 300000) % all.size());
        List<String> out = new ArrayList<>();
        for (int i = 0; i < room; i++) out.add(all.get((start + i) % all.size()));
        return out;
    }

    /** Checks each pair in turn. Results come back in the same order; failed checks carry their error. */
    public static List<Result> scan(Context ctx, List<String> syms, String source) {
        List<Result> out = new ArrayList<>();
        for (String s : syms) {
            Result r;
            try { r = analyze(ctx, s, false, source); }
            catch (Exception e) { r = new Result(); r.symbol = s; r.error = "Something went wrong: " + e.getMessage(); }
            out.add(r);
            if ("BAD_KEY".equals(r.errorCode) || "NO_KEY".equals(r.errorCode) || "TAMPERED".equals(r.errorCode)) break;
        }
        return out;
    }

    private Analyzer() {}
}
