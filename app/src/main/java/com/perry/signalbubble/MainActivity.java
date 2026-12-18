package com.perry.signalbubble;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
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
    static final int TXT = Theme.PAPER, MUTED = Theme.HAZE, OK = Theme.RISE, BAD = Theme.FALL;
    final Handler ui = new Handler(Looper.getMainLooper());
    boolean removeFailed; // keeps the "couldn't remove" warning across refreshes until removal succeeds
    LinearLayout col; EditText key; TextView keyMsg, overlayMsg, readerMsg, updMsg, stats, rows, gradeMsg, guide;
    Button overlayBtn, readerBtn, startBtn, updBtn; Updater.Info lastInfo;
    TextView[] badges = new TextView[4]; Theme.Dial dial; Theme.PairBars bars;
    final Runnable tickDial = new Runnable() { public void run() { dial.invalidate(); ui.postDelayed(this, 1000); } };
    // Shared by every instance of this screen (it can be recreated, e.g. on rotation), so a slower,
    // earlier "Save and test" can never put the key back after "Remove key".
    static final java.util.concurrent.atomic.AtomicInteger SAVE_GEN = new java.util.concurrent.atomic.AtomicInteger();

    int dp(float v) { return Theme.dp(this, v); }
    TextView text(String s, float sp, int color) { TextView t = Theme.text(this, s, sp, color); t.setPadding(0, dp(3), 0, dp(3)); return t; }
    Button button(String s, boolean primary, View.OnClickListener l) { return Theme.button(this, s, primary, l); }
    LinearLayout.LayoutParams gap(int topDp) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(topDp); return lp; }
    LinearLayout buttons(Button... bs) {
        LinearLayout r = new LinearLayout(this); r.setPadding(0, dp(8), 0, 0);
        for (int i = 0; i < bs.length; i++) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); if (i > 0) lp.leftMargin = dp(8); r.addView(bs[i], lp); }
        return r;
    }

    /** A setup step: a round badge that turns teal with a tick once the step is done, then the step's content. */
    LinearLayout step(int n, String title) {
        LinearLayout row = new LinearLayout(this); row.setPadding(0, dp(18), 0, 0);
        TextView badge = Theme.title(this, String.valueOf(n), 15, TXT); badge.setGravity(Gravity.CENTER);
        badges[n - 1] = badge;
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(32), dp(32)); blp.rightMargin = dp(14); row.addView(badge, blp);
        LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        TextView t = Theme.title(this, title, 18, TXT); t.setPadding(0, dp(4), 0, dp(2)); body.addView(t);
        row.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(row);
        return body;
    }
    void mark(int n, boolean done) {
        TextView b = badges[n - 1];
        b.setText(done ? "✓" : String.valueOf(n));
        b.setTextColor(done ? Theme.INK : TXT);
        b.setBackground(done ? Theme.fill(this, Theme.RISE, 16) : Theme.outline(this, Theme.LINE, Theme.NIGHT, 16));
        b.setContentDescription("Step " + n + (done ? ", done" : ", not done yet"));
    }
    void heading(String s) {
        TextView h = Theme.title(this, s, 22, TXT); h.setPadding(0, dp(34), 0, dp(2)); col.addView(h);
        View rule = new View(this); rule.setBackgroundColor(Theme.LINE); col.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.NIGHT); getWindow().setNavigationBarColor(Theme.NIGHT);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE); // hides the key from screenshots and the recent-apps preview
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(Theme.NIGHT);
        col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL); col.setPadding(dp(20), dp(24), dp(20), dp(48));
        sv.addView(col); setContentView(sv);

        // Header: the live candle dial is the app's mark, and it is real: it counts down to the next 5-minute close.
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        dial = new Theme.Dial(this); dial.showDot = false; dial.setContentDescription("Time to the next 5-minute candle close");
        head.addView(dial, new LinearLayout.LayoutParams(dp(76), dp(76)));
        LinearLayout ht = new LinearLayout(this); ht.setOrientation(LinearLayout.VERTICAL); ht.setPadding(dp(16), 0, 0, 0);
        ht.addView(Theme.title(this, "Signal Bubble", 30, TXT));
        ht.addView(text("Calls at every 5-minute candle close", 14, MUTED));
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(head);

        col.addView(text("A floating dial over Olymp Trade that shows BUY, SELL or NO TRADE. It never taps anything in Olymp and never places trades.", 15, TXT), gap(18));
        col.addView(Theme.caution(this, "Use the demo account for your first 50 to 100 calls. Go live only if your win rate below stays above break-even (55.6% at an 80% payout). Olymp Trade is on the RBI's Alert List of unauthorised forex platforms, so deposits there have no Indian protection.", 14), gap(14));

        heading("Get set up");

        LinearLayout s1 = step(1, "Add your market data key");
        s1.addView(text("Live 5-minute candles come from Twelve Data, the feed the strategy was tested on. Sign up free, copy the API key from your dashboard and paste it here. It's stored encrypted and only sent to Twelve Data.", 14, MUTED));
        s1.addView(buttons(button("Get a free key", false, v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://twelvedata.com/pricing"))))));
        key = new EditText(this); key.setHint("Twelve Data API key"); key.setTextColor(TXT); key.setHintTextColor(MUTED);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD); key.setSingleLine(true);
        key.setTypeface(Theme.display(this, false)); key.setBackground(Theme.outline(this, Theme.LINE, Theme.SURFACE, 10));
        key.setPadding(dp(14), dp(12), dp(14), dp(12));
        s1.addView(key, gap(10));
        s1.addView(buttons(button("Save and test", true, v -> saveKey()),
                button("Remove key", false, v -> {
                    SAVE_GEN.incrementAndGet();
                    boolean ok = Prefs.clearKey(this);
                    removeFailed = !ok; key.setText(""); refresh();
                })));
        keyMsg = text("", 14, MUTED); s1.addView(keyMsg);

        LinearLayout s2 = step(2, "Allow the dial over other apps");
        s2.addView(text("Android needs your OK to draw the dial on top of Olymp. If it says \"Restricted setting\", open Settings > Apps > Signal Bubble, tap ⋮ (top right) > Allow restricted settings, then try again.", 14, MUTED));
        overlayBtn = button("Allow display over other apps", true, v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        s2.addView(buttons(overlayBtn)); overlayMsg = text("", 14, MUTED); s2.addView(overlayMsg);

        LinearLayout s3 = step(3, "Read the asset from the screen");
        s3.addView(text("Optional. Without it, you pick the asset in the dial's list, and it remembers your last choice. With it, the dial reads the name on the Olymp screen, such as EUR/USD, when you tap it. It only reads text at that moment and never taps or types.\n\nTurn it on in Settings > Accessibility > Signal Bubble. The same \"Restricted setting\" fix as step 2 applies.", 14, MUTED));
        readerBtn = button("Open accessibility settings", false, v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        s3.addView(buttons(readerBtn)); readerMsg = text("", 14, MUTED); s3.addView(readerMsg);

        LinearLayout s4 = step(4, "Start the dial");
        s4.addView(text("Then open Olymp Trade. Drag the dial anywhere and tap it for a call. Turn on Watch in its panel to check right after every candle close: the tested edge only lasts about 60 seconds. Most checks say NO TRADE, and that's normal.\n\nTurn on Scan all pairs in the panel to check every tested pair at each close and list the ones with an entry. That uses 8 of your 800 free daily checks per candle, so about 8 hours of scanning a day.\n\nTo turn the dial off: tap Turn off in its panel, long-press the dial, or tap Turn off in its notification.", 14, MUTED));
        startBtn = button("Start the dial", true, v -> toggleBubble()); s4.addView(buttons(startBtn));

        heading("Your results");
        stats = text("", 15, TXT); col.addView(stats, gap(10));
        bars = new Theme.PairBars(this); col.addView(bars, gap(12));
        guide = text("", 14, MUTED); col.addView(guide, gap(6));
        col.addView(buttons(button("Grade waiting calls", true, v -> grade()), button("Share as CSV", false, v -> share())));
        gradeMsg = text("", 14, MUTED); col.addView(gradeMsg);
        TextView rh = Theme.title(this, "Recent checks", 16, TXT); rh.setPadding(0, dp(18), 0, dp(4)); col.addView(rh);
        rows = text("", 13, TXT); rows.setTypeface(Theme.display(this, false)); rows.setLineSpacing(0, 1.35f); col.addView(rows);

        heading("Updates");
        updMsg = text("This is version " + Updater.currentName(this) + ". The app checks for a new version twice a day and shows a notification. Installing still needs one tap from you, because Android doesn't let apps from outside the Play Store update silently.", 14, MUTED);
        col.addView(updMsg, gap(10));
        updBtn = button("Check for updates", false, v -> checkUpdates()); col.addView(buttons(updBtn));

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        if (getIntent().getBooleanExtra("update", false)) checkUpdates();
        else Updater.checkInBackground(this, false);
    }

    @Override protected void onResume() { super.onResume(); refresh(); ui.post(tickDial); }
    @Override protected void onPause() { ui.removeCallbacks(tickDial); super.onPause(); }

    void refresh() {
        String k = Prefs.key(this);
        if (!Integrity.genuine(this)) { keyMsg.setText("Warning: this copy of the app has been modified by someone else. Uninstall it and install the official version."); keyMsg.setTextColor(BAD); return; }
        if (key.getText().length() == 0 && !k.isEmpty()) key.setText(k);
        if (removeFailed && !k.isEmpty()) { keyMsg.setText("Couldn't remove the key. Try again. To stop it working right away, delete it in your Twelve Data account."); keyMsg.setTextColor(BAD); }
        else { removeFailed = false; keyMsg.setText(k.isEmpty() ? "No key saved yet." : "A key is saved."); keyMsg.setTextColor(k.isEmpty() ? MUTED : OK); }
        boolean ov = Settings.canDrawOverlays(this), rd = ScreenReaderService.enabled();
        overlayMsg.setText(ov ? "Allowed." : "Not allowed yet."); overlayMsg.setTextColor(ov ? OK : MUTED);
        readerMsg.setText(rd ? "Screen reading is on." : "Screen reading is off."); readerMsg.setTextColor(rd ? OK : MUTED);
        startBtn.setText(BubbleService.running ? "Stop the dial" : "Start the dial");
        mark(1, !k.isEmpty()); mark(2, ov); mark(3, rd); mark(4, BubbleService.running);
        JSONArray log = CallLog.read(this); CallLog.Stats s = CallLog.stats(log);
        stats.setText(s.graded > 0 ? "Win rate after 15 minutes: " + s.winRate + "%, " + s.wins + " of " + s.graded + " graded calls." + (s.graded < 100 ? " Under 100 calls this is still mostly noise." : "")
                : s.total + " checks logged so far, " + s.trades + " of them BUY or SELL. Results appear once calls are graded.");
        bars.set(CallLog.perPair(log));
        guide.setText(CallLog.report(log, false));
        StringBuilder sb = new StringBuilder();
        for (int i = log.length() - 1, n = 0; i >= 0 && n < 40; i--) {
            JSONObject o = log.optJSONObject(i); if (o == null) continue;
            String call = o.optString("call");
            if (call.equals("NO TRADE") && o.optString("missed_call").isEmpty() && n > 10) continue;
            String bt = o.optString("bar_time");
            sb.append(bt.length() >= 16 ? bt.substring(5, 16) : bt).append("   ").append(o.optString("symbol")).append("   ")
              .append(call).append(o.optString("missed_call").isEmpty() ? "" : " (missed " + o.optString("missed_call") + ")")
              .append(call.equals("NO TRADE") ? "" : "   " + (o.optString("fixed_time_result").isEmpty() ? "waiting" : o.optString("fixed_time_result"))).append('\n');
            n++;
        }
        rows.setText(sb.length() == 0 ? "No checks yet. Start the dial and tap it in Olymp." : "Candle time is UTC.\n" + sb.toString().trim());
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
        Toast.makeText(this, olymp != null ? "Dial on. Opening Olymp Trade…" : "Dial on. Now open Olymp Trade.", Toast.LENGTH_LONG).show();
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
