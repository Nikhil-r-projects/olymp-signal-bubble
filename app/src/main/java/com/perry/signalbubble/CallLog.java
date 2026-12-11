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
                JSONArray out = a;
                if (a.length() > MAX) { out = new JSONArray(); for (int i = a.length() - MAX; i < a.length(); i++) out.put(a.get(i)); }
                File tmp = new File(c.getFilesDir(), "calls.json.tmp");
                try (OutputStream o = new FileOutputStream(tmp)) { o.write(out.toString().getBytes(StandardCharsets.UTF_8)); }
                if (!tmp.renameTo(file(c))) throw new IOException("rename failed");
            } catch (Exception ignored) { }
        }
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
        String[] cols = {"logged_at", "symbol", "bar_time", "call", "confidence", "setup", "entry", "stop", "target", "rr", "expiry_minutes", "fixed_time_result", "missed_call", "source", "notes"};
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
    private CallLog() {}
}
