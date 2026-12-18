package com.perry.signalbubble;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Setup and log screen: API key, permissions, start/stop the bubble, updates, call log. */
public class MainActivity extends Activity {
    static final int BG = 0xFF0B1220, CARD = 0xFF111827, TXT = 0xFFE5E7EB, MUTED = 0xFF9CA3AF, OK = 0xFF6EE7B7, BAD = 0xFFFCA5A5;
    final Handler ui = new Handler(Looper.getMainLooper());
    boolean removeFailed; // keeps the "couldn't remove" warning across refreshes until removal succeeds
    LinearLayout col; EditText key; TextView keyMsg, overlayMsg, readerMsg, updMsg, stats, rows, gradeMsg;
    Button overlayBtn, readerBtn, startBtn, updBtn; Updater.Info lastInfo;
    // Shared by every instance of this screen (it can be recreated, e.g. on rotation), so a slower,
    // earlier "Save and test" can never put the key back after "Remove key".
    static final java.util.concurrent.atomic.AtomicInteger SAVE_GEN = new java.util.concurrent.atomic.AtomicInteger();

    int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }
    TextView text(String s, float sp, int color) { TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setPadding(0, dp(4), 0, dp(4)); return t; }
    GradientDrawable round(int color) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(12)); return g; }
    Button button(String s, View.OnClickListener l) { Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setOnClickListener(l); return b; }
    LinearLayout section(String title) {
        LinearLayout s = new LinearLayout(this); s.setOrientation(LinearLayout.VERTICAL); s.setBackground(round(CARD)); s.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView t = text(title, 17, TXT); t.setTypeface(Typeface.DEFAULT_BOLD); s.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(12); col.addView(s, lp);
        return s;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE); // hides the key from screenshots and the recent-apps preview
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG);
        col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL); col.setPadding(dp(16), dp(20), dp(16), dp(40));
        sv.addView(col); setContentView(sv);

        TextView h = text("Signal Bubble", 26, TXT); h.setTypeface(Typeface.DEFAULT_BOLD); col.addView(h);
        col.addView(text("A floating button that shows the signal engine's BUY / SELL / NO TRADE call while you use Olymp Trade. It never taps anything in Olymp and never places trades.", 14, MUTED));
        TextView warn = text("Use the DEMO account. Practise for your first 50-100 calls and watch your win rate below. Go live only if it stays above break-even (55.6% at an 80% payout). Olymp Trade is on the RBI's Alert List of unauthorised forex platforms, so deposits there have no Indian protection.", 14, 0xFFFDE68A);
        warn.setBackground(round(0xFF422006)); warn.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, -2); wl.topMargin = dp(12); col.addView(warn, wl);

        // 1. key
        LinearLayout s1 = section("1. Market data key");
        s1.addView(text("Live 5-minute candles come from Twelve Data, the feed the strategy was tested on. Sign up free at twelvedata.com, copy your API key from the dashboard and paste it here. It's stored encrypted and only ever sent to Twelve Data.", 13, MUTED));
        Button site = button("Open twelvedata.com", v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://twelvedata.com/pricing"))));
        s1.addView(site);
        key = new EditText(this); key.setHint("Twelve Data API key"); key.setTextColor(TXT); key.setHintTextColor(MUTED);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD); key.setSingleLine(true);
        s1.addView(key);
        LinearLayout kr = new LinearLayout(this);
        kr.addView(button("Save and test", v -> saveKey()));
        kr.addView(button("Remove key", v -> {
            SAVE_GEN.incrementAndGet();
            boolean ok = Prefs.clearKey(this);
            removeFailed = !ok; key.setText(""); refresh();
        }));
        s1.addView(kr);
        keyMsg = text("", 13, MUTED); s1.addView(keyMsg);

        // 2. overlay permission
        LinearLayout s2 = section("2. Allow the bubble");
        s2.addView(text("Android needs your OK to draw the bubble over other apps.", 13, MUTED));
        overlayBtn = button("Allow display over other apps", v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        s2.addView(overlayBtn); overlayMsg = text("", 13, MUTED); s2.addView(overlayMsg);

        // 3. optional screen reading
        LinearLayout s3 = section("3. Optional: read the asset name from the screen");
        s3.addView(text("Without this, you pick the asset in the bubble's list (it remembers your last choice). With it, the bubble reads the name written on the Olymp screen, such as EUR/USD, when you tap it. It only reads text at that moment; it never taps or types.\n\nIn Settings > Accessibility > Signal Bubble, turn it on. If Android says \"Restricted setting\", open Settings > Apps > Signal Bubble, tap ⋮ (top right) > Allow restricted settings, then try again.", 13, MUTED));
        readerBtn = button("Open accessibility settings", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        s3.addView(readerBtn); readerMsg = text("", 13, MUTED); s3.addView(readerMsg);

        // 4. start
        LinearLayout s4 = section("4. Start");
        s4.addView(text("Start the bubble, then open Olymp Trade. Drag the bubble anywhere; tap it for a call. Turn on Watch in the bubble to check automatically right after every 5-minute candle closes: the tested edge only lasts about 60 seconds after the close. Most checks say NO TRADE; that's normal.", 13, MUTED));
        startBtn = button("Start bubble", v -> toggleBubble()); s4.addView(startBtn);

        // 5. updates
        LinearLayout s5 = section("5. Updates");
        updMsg = text("This is version " + Updater.currentName(this) + ". The app checks for a new version twice a day and shows a notification. Installing still needs one tap from you: Android doesn't allow apps from outside the Play Store to update silently.", 13, MUTED);
        s5.addView(updMsg);
        updBtn = button("Check for updates", v -> checkUpdates()); s5.addView(updBtn);

        // 6. log
        LinearLayout s6 = section("6. Your call log");
        stats = text("", 13, TXT); s6.addView(stats);
        LinearLayout r = new LinearLayout(this);
        r.addView(button("Grade waiting calls", v -> grade()));
        r.addView(button("Share as CSV", v -> share()));
        s6.addView(r);
        gradeMsg = text("", 13, MUTED); s6.addView(gradeMsg);
        rows = text("", 12, MUTED); rows.setTypeface(Typeface.MONOSPACE); s6.addView(rows);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        if (getIntent().getBooleanExtra("update", false)) checkUpdates();
        else Updater.checkInBackground(this, false);
    }

    @Override protected void onResume() { super.onResume(); refresh(); }

    void refresh() {
        String k = Prefs.key(this);
        if (!Integrity.genuine(this)) { keyMsg.setText("Warning: this copy of the app has been modified by someone else. Uninstall it and install the official version."); keyMsg.setTextColor(BAD); return; }
        if (key.getText().length() == 0 && !k.isEmpty()) key.setText(k);
        if (removeFailed && !k.isEmpty()) { keyMsg.setText("Couldn't remove the key. Please try again. To stop it working right away, delete it in your Twelve Data account."); keyMsg.setTextColor(BAD); }
        else { removeFailed = false; keyMsg.setText(k.isEmpty() ? "No key saved yet." : "A key is saved."); keyMsg.setTextColor(k.isEmpty() ? MUTED : OK); }
        boolean ov = Settings.canDrawOverlays(this);
        overlayMsg.setText(ov ? "Allowed." : "Not allowed yet."); overlayMsg.setTextColor(ov ? OK : MUTED);
        readerMsg.setText(ScreenReaderService.enabled() ? "Screen reading is on." : "Screen reading is off (optional).");
        startBtn.setText(BubbleService.running ? "Stop bubble" : "Start bubble");
        JSONArray log = CallLog.read(this); CallLog.Stats s = CallLog.stats(log);
        stats.setText(s.total + " checks logged, " + s.trades + " BUY/SELL calls. " +
                (s.graded > 0 ? "Win rate after 15 min: " + s.winRate + "% (" + s.wins + " of " + s.graded + " graded). " : "No calls graded yet. ") +
                (s.graded < 100 ? "Treat any win rate under 100 calls as noise." : "") + "\n\n" + CallLog.report(log));
        StringBuilder sb = new StringBuilder();
        for (int i = log.length() - 1, n = 0; i >= 0 && n < 40; i--) {
            JSONObject o = log.optJSONObject(i); if (o == null) continue;
            String call = o.optString("call");
            if (call.equals("NO TRADE") && o.optString("missed_call").isEmpty() && n > 10) continue;
            String bt = o.optString("bar_time");
            sb.append(bt.length() >= 16 ? bt.substring(5, 16) : bt).append("  ").append(o.optString("symbol")).append("  ")
              .append(call).append(o.optString("missed_call").isEmpty() ? "" : " (missed " + o.optString("missed_call") + ")")
              .append(call.equals("NO TRADE") ? "" : "  " + (o.optString("fixed_time_result").isEmpty() ? "waiting" : o.optString("fixed_time_result"))).append('\n');
            n++;
        }
        rows.setText(sb.length() == 0 ? "No checks yet." : "Candle (UTC)   Asset   Call   Result\n" + sb);
    }

    void saveKey() {
        String k = key.getText().toString().trim();
        if (k.isEmpty()) { keyMsg.setText("Paste a key first."); keyMsg.setTextColor(BAD); return; }
        keyMsg.setText("Testing the key…"); keyMsg.setTextColor(MUTED);
        final int gen = SAVE_GEN.incrementAndGet();
        new Thread(() -> {
            String err = null;
            try { Analyzer.fetch("EUR/USD", k, 300); } catch (Analyzer.ApiError e) { err = e.getMessage(); }
            final String e = err;
            ui.post(() -> {
                if (gen != SAVE_GEN.get()) return; // removed or re-saved meanwhile
                if (e == null) {
                    if (Prefs.setKey(this, k)) { removeFailed = false; keyMsg.setText("Saved. The key works."); keyMsg.setTextColor(OK); }
                    else { keyMsg.setText("The key works, but the phone couldn't store it securely. Try again."); keyMsg.setTextColor(BAD); }
                }
                else { keyMsg.setText("Not saved: " + e); keyMsg.setTextColor(BAD); }
            });
        }).start();
    }

    void toggleBubble() {
        if (BubbleService.running) { stopService(new Intent(this, BubbleService.class)); ui.postDelayed(this::refresh, 300); return; }
        if (!Settings.canDrawOverlays(this)) { Toast.makeText(this, "First allow display over other apps (step 2).", Toast.LENGTH_LONG).show(); return; }
        startForegroundService(new Intent(this, BubbleService.class));
        ui.postDelayed(this::refresh, 300);
        Intent olymp = getPackageManager().getLaunchIntentForPackage("com.ticno.olymptrade");
        Toast.makeText(this, olymp != null ? "Bubble on. Opening Olymp Trade…" : "Bubble on. Now open Olymp Trade.", Toast.LENGTH_LONG).show();
        if (olymp != null) startActivity(olymp);
    }

    void checkUpdates() {
        updMsg.setText("Checking…");
        new Thread(() -> {
            Updater.Info i = Updater.check(this);
            ui.post(() -> {
                lastInfo = i;
                if (i.error != null) updMsg.setText("This is version " + Updater.currentName(this) + ". " + i.error);
                else if (i.available) {
                    updMsg.setText("New version " + i.latestName + " is ready.\n" + i.notes);
                    updBtn.setText("Download and install"); updBtn.setOnClickListener(v -> install());
                } else updMsg.setText("You have the latest version (" + Updater.currentName(this) + ").");
            });
        }).start();
    }

    void install() {
        if (lastInfo == null || lastInfo.apkUrl == null) return;
        updMsg.setText("Downloading…");
        new Thread(() -> { String e = Updater.downloadAndInstall(this, lastInfo.apkUrl); ui.post(() -> updMsg.setText(e == null ? "Follow Android's prompt to install. Your settings and log are kept." : e)); }).start();
    }

    void grade() {
        gradeMsg.setText("Fetching candles to grade waiting calls…");
        new Thread(() -> { String m = Analyzer.gradeAll(this); ui.post(() -> { gradeMsg.setText(m); refresh(); }); }).start();
    }

    void share() {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Signal Bubble call log").putExtra(Intent.EXTRA_TEXT, CallLog.toCsv(CallLog.read(this)));
        startActivity(Intent.createChooser(i, "Share call log"));
    }
}
