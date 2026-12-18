package com.perry.signalbubble;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Every check (including NO TRADE) is kept in calls.json inside the app's private storage. */
public final class CallLog {
    static final int MAX = 3000;
    static final Object LOCK = new Object();

    static File file(Context c) { return new File(c.getFilesDir(), "calls.json"); }

    public static JSONArray read(Context c) {
        synchronized (LOCK) {
            File f = file(c);
            if (!f.exists()) return new JSONArray();
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) bo.write(b, 0, n);
                return new JSONArray(new String(bo.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception e) { return new JSONArray(); }
        }
    }

    public static void write(Context c, JSONArray a) {
        synchronized (LOCK) {
            try {
                JSONArray out = cap(a);
                File tmp = new File(c.getFilesDir(), "calls.json.tmp");
                try (OutputStream o = new FileOutputStream(tmp)) { o.write(out.toString().getBytes(StandardCharsets.UTF_8)); }
                if (!tmp.renameTo(file(c))) throw new IOException("rename failed");
            } catch (Exception ignored) { }
        }
    }

    /** Engine rule that made a log row. Rows from before v3 have no "rule" field. */
    public static final String RULE = "v3";
    static final int RETUNE_AT = 100;

    /** Keeps at most MAX rows. Drops the oldest NO TRADE rows first, so graded calls (the results history) are kept longest. */
    static JSONArray cap(JSONArray a) {
        int extra = a.length() - MAX;
        if (extra <= 0) return a;
        boolean[] drop = new boolean[a.length()];
        for (int i = 0; i < a.length() && extra > 0; i++) {
            JSONObject o = a.optJSONObject(i);
            String call = o == null ? "" : o.optString("call");
            if (!call.equals("BUY") && !call.equals("SELL")) { drop[i] = true; extra--; }
        }
        for (int i = 0; i < a.length() && extra > 0; i++) if (!drop[i]) { drop[i] = true; extra--; }
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (!drop[i]) out.put(a.opt(i));
        return out;
    }

    public static final class Stats { public int graded, wins, pending, total, trades; public Double winRate; }

    public static Stats stats(JSONArray a) {
        Stats s = new Stats(); s.total = a.length();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i); if (o == null) continue;
            String call = o.optString("call"), res = o.optString("fixed_time_result");
            boolean trade = call.equals("BUY") || call.equals("SELL");
            if (trade) s.trades++;
            if (!res.isEmpty()) { s.graded++; if (res.equals("WIN")) s.wins++; }
            else if (trade) s.pending++;
        }
        if (s.graded > 0) s.winRate = Math.round(1000.0 * s.wins / s.graded) / 10.0;
        return s;
    }

    public static String toCsv(JSONArray a) {
        String[] cols = {"logged_at", "symbol", "bar_time", "call", "confidence", "setup", "entry", "stop", "target", "rr", "expiry_minutes", "fixed_time_result", "missed_call", "source", "rule", "notes"};
        StringBuilder sb = new StringBuilder(String.join(",", cols)).append('\n');
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i); if (o == null) continue;
            for (int j = 0; j < cols.length; j++) {
                if (j > 0) sb.append(',');
                sb.append('"').append(o.optString(cols[j]).replace("\"", "\"\"")).append('"');
            }
            sb.append('\n');
        }
        return sb.toString();
    }
    /** Real results of the current rule: overall, per pair, and what to do next. */
    /** Graded calls of the current rule per pair: {wins, graded}, sorted by pair. */
    public static java.util.TreeMap<String, int[]> perPair(JSONArray a) {
        java.util.TreeMap<String, int[]> pair = new java.util.TreeMap<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i); if (o == null || !RULE.equals(o.optString("rule"))) continue;
            String res = o.optString("fixed_time_result"); if (res.isEmpty()) continue;
            int[] p = pair.get(o.optString("symbol")); if (p == null) pair.put(o.optString("symbol"), p = new int[2]);
            p[1]++; if (res.equals("WIN")) p[0]++;
        }
        return pair;
    }

    public static String report(JSONArray a) { return report(a, true); }

    /** withPairs false leaves out the per-pair lines, for screens that draw them as a chart. */
    public static String report(JSONArray a, boolean withPairs) {
        java.util.TreeMap<String, int[]> pair = perPair(a);
        int wins = 0, graded = 0;
        for (int[] p : pair.values()) { wins += p[0]; graded += p[1]; }
        StringBuilder sb = new StringBuilder("Since the v3 filters: ");
        if (graded == 0) return sb.append("no graded calls yet.").toString();
        double wr = Math.round(1000.0 * wins / graded) / 10.0;
        sb.append(wr).append("% wins (").append(wins).append(" of ").append(graded).append(").");
        if (withPairs) sb.append("\nPer pair:");
        if (withPairs) for (java.util.Map.Entry<String, int[]> e : pair.entrySet())
            sb.append("\n  ").append(e.getKey()).append("  ").append(e.getValue()[0]).append("/").append(e.getValue()[1])
              .append("  (").append(Math.round(100.0 * e.getValue()[0] / e.getValue()[1])).append("%)");
        if (graded >= 30 && 9L * wins < 5L * graded) // below 1/1.8, break-even at an 80% payout
            sb.append("\nWarning: your real win rate is below Olymp's break-even (about 55.6% at an 80% payout). Stay on the demo account.");
        if (graded >= RETUNE_AT)
            sb.append("\nYou have ").append(graded).append(" graded calls. Tap Share as CSV and send the file to Claude so the rule can be retuned on your real results.");
        else
            sb.append("\n").append(RETUNE_AT - graded).append(" more graded calls until a retune check. Fewer than 30 per pair is still mostly luck.");
        return sb.toString();
    }

    private CallLog() {}
}
