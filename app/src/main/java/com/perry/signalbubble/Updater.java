package com.perry.signalbubble;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Checks GitHub Releases for a newer build and installs it with one tap.
 * Android doesn't let a side-loaded app update itself silently, so the user always confirms the install.
 * Android also refuses an update that isn't signed with the same key, so a tampered file can't replace the app.
 */
public final class Updater {
    public static final String REPO = "Nikhil-r-projects/olymp-signal-bubble";
    static final String CH = "updates";
    /** Updates are only ever downloaded from this repo's own release files. */
    static final String DOWNLOAD_PREFIX = "https://github.com/" + REPO + "/releases/download/";

    public static final class Info { public boolean available; public int latestCode; public String latestName, apkUrl, notes, error; }

    public static int currentCode(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 28) return (int) c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) { return 0; }
    }
    public static String currentName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    /** Blocking. Call off the main thread. */
    public static Info check(Context c) {
        Info info = new Info();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
            con.setRequestProperty("Accept", "application/vnd.github+json");
            con.setConnectTimeout(10000); con.setReadTimeout(15000);
            int code = con.getResponseCode();
            if (code == 404) { info.error = "No public release found yet. (If the GitHub repo is private, updates can't be checked.)"; return info; }
            if (code != 200) { info.error = "GitHub answered " + code + ". Try again later."; return info; }
            JSONObject j = new JSONObject(Analyzer.readAll(con.getInputStream()));
            String tag = j.optString("tag_name");                 // e.g. v1.0.12 -> versionCode 12
            info.latestName = tag;
            info.latestCode = Integer.parseInt(tag.replaceAll(".*?(\\d+)$", "$1"));
            info.notes = j.optString("body", "");
            JSONArray assets = j.optJSONArray("assets");
            for (int i = 0; assets != null && i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                String u = a.optString("browser_download_url");
                if (a.optString("name").endsWith(".apk") && u.startsWith(DOWNLOAD_PREFIX)) info.apkUrl = u;
            }
            info.available = info.apkUrl != null && info.latestCode > currentCode(c);
        } catch (Exception e) {
            info.error = "Couldn't check for updates: " + e.getMessage();
        } finally { if (con != null) con.disconnect(); }
        return info;
    }

    /** At most twice a day (or when forced), check and post a notification if there's a new version. */
    public static void checkInBackground(Context c, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - Prefs.lastUpdateCheck(c) < 12 * 3600_000L) return;
        Prefs.setLastUpdateCheck(c, now);
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            Info i = check(app);
            if (!i.available) return;
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CH, "App updates", NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open = PendingIntent.getActivity(app, 4, new Intent(app, MainActivity.class).putExtra("update", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(app, CH).setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Signal Bubble update ready (" + i.latestName + ")").setContentText("Tap to install it.")
                    .setContentIntent(open).setAutoCancel(true).build();
            try { nm.notify(9, n); } catch (SecurityException ignored) { }
        }).start();
    }

    /** Blocking download to the app's cache, then hands it to Android's installer. Returns an error message or null. */
    public static synchronized String downloadAndInstall(Context c, String url) {
        if (url == null || !url.startsWith(DOWNLOAD_PREFIX)) return "Refused: that download isn't from the app's own GitHub releases.";
        if (!c.getPackageManager().canRequestPackageInstalls()) {
            c.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return "Allow \"Install unknown apps\" for Signal Bubble, come back, and tap Install again.";
        }
        File dir = new File(c.getCacheDir(), "updates"); dir.mkdirs();
        // Download to a private temp file; only a verified file is moved to update.apk (atomic rename),
        // so the installer can never be handed a file that skipped the signer check.
        File apk = new File(dir, "update.apk");
        File tmp = new File(dir, "download-" + System.nanoTime() + ".part");
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setInstanceFollowRedirects(true); con.setConnectTimeout(15000); con.setReadTimeout(60000);
            if (con.getResponseCode() != 200) return "Download failed (" + con.getResponseCode() + ").";
            try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            }
        } catch (IOException e) { tmp.delete(); return "Download failed: " + e.getMessage();
        } finally { if (con != null) con.disconnect(); }
        if (!Integrity.sameSigner(c, tmp.getAbsolutePath())) {
            tmp.delete();
            return "Refused: the downloaded file isn't signed with this app's key, so it may have been tampered with.";
        }
        if (!tmp.renameTo(apk)) { tmp.delete(); return "Couldn't prepare the update file. Please try again."; }
        Uri uri = Uri.parse("content://" + c.getPackageName() + ".apk/update.apk");
        c.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
        return null;
    }
    private Updater() {}
}
