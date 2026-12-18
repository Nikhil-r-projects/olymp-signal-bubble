package com.perry.signalbubble;

import android.content.Context;
import android.content.SharedPreferences;

/** App-private settings. The API key never leaves the phone except in requests to api.twelvedata.com. */
public final class Prefs {
    static SharedPreferences p(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }
    // key/setKey/clearKey are synchronized: a migration running on a worker thread finishes before
    // "Remove key" runs, so removal can never be undone by it.
    /** The key is stored encrypted with an Android Keystore key (see SecureStore). Old plain values are migrated. */
    public static synchronized String key(Context c) {
        SharedPreferences sp = p(c);
        String plain = sp.getString("tdKey", null);
        if (plain != null) { migrate(sp, plain); return plain.trim(); }
        if (removePending) removePending = !sp.edit().remove("tdKey").commit();
        String enc = sp.getString("tdKeyEnc", null);
        if (enc == null) return "";
        String k = SecureStore.decrypt(enc);
        return k == null ? "" : k.trim();
    }
    /** Two separate commits: the plain copy is removed only after the encrypted copy is on disk.
     *  If either commit fails, the plain copy is still there (in memory or on disk), so the next read retries. */
    private static void migrate(SharedPreferences sp, String plain) {
        String enc = SecureStore.encrypt(plain.trim());
        if (enc == null || !sp.edit().putString("tdKeyEnc", enc).commit()) return;
        removePending = !sp.edit().remove("tdKey").commit();
    }
    /** A failed removal can drop "tdKey" from memory while it stays on disk; retry it on every read until it sticks. */
    private static boolean removePending;
    /** Returns true only when the encrypted key was written. */
    public static synchronized boolean setKey(Context c, String k) {
        String enc = SecureStore.encrypt(k.trim());
        return enc != null && p(c).edit().putString("tdKeyEnc", enc).remove("tdKey").commit();
    }
    /** Returns true once the removal is written to disk. */
    public static synchronized boolean clearKey(Context c) { return p(c).edit().remove("tdKeyEnc").remove("tdKey").commit(); }
    public static String lastSymbol(Context c) { return p(c).getString("lastSymbol", "EUR/USD"); }
    public static void setLastSymbol(Context c, String s) { p(c).edit().putString("lastSymbol", s).apply(); }
    public static int bubbleX(Context c) { return p(c).getInt("bx", -1); }
    public static int bubbleY(Context c) { return p(c).getInt("by", 400); }
    public static void setBubble(Context c, int x, int y) { p(c).edit().putInt("bx", x).putInt("by", y).apply(); }
    public static boolean scanAll(Context c) { return p(c).getBoolean("scanAll", false); }
    public static void setScanAll(Context c, boolean on) { p(c).edit().putBoolean("scanAll", on).apply(); }
    public static long lastUpdateCheck(Context c) { return p(c).getLong("lastUpd", 0); }
    public static void setLastUpdateCheck(Context c, long t) { p(c).edit().putLong("lastUpd", t).apply(); }
    private Prefs() {}
}
