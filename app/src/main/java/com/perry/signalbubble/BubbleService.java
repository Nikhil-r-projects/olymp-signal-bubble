package com.perry.signalbubble;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import com.perry.signalbubble.engine.Engine;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Draws the movable bubble and the call panel on top of other apps. It never touches the app underneath. */
public class BubbleService extends Service {
    static final String CH_RUN = "bubble", CH_CALLS = "calls";
    static final int BG = Theme.NIGHT, CARD = Theme.SURFACE, MUTED = Theme.HAZE, TXT = Theme.PAPER;
    public static volatile boolean running;
    private volatile boolean alive; // this instance only; a stale callback from a stopped instance must not render

    WindowManager wm; Handler ui; ExecutorService io;
    View bubble; WindowManager.LayoutParams bp;
    ScrollView panel; WindowManager.LayoutParams pp; boolean panelShown;
    TextView clock, assetBtn, detected, out; LinearLayout list, resultBox; Switch watch, scanAll; Button go;
    /** Set when the Olymp screen shows an asset this app can't analyse (e.g. "AI Global Index"); null otherwise. */
    String foreign; boolean foreignSynthetic;
    String symbol; boolean otc; long deadline; boolean busy; TextView deadlineView; Theme.WindowBar windowBar;
    final Runnable ticker = new Runnable() { public void run() {
        // Stop everything (Watch included) if "display over other apps" is turned off while running.
        if (!android.provider.Settings.canDrawOverlays(BubbleService.this)) { stopSelf(); return; }
        tick(); ui.postDelayed(this, 1000);
    } };
    final Runnable watcher = new Runnable() { public void run() { readAsset(false); runCheck("watch"); scheduleWatch(); } };

    @Override public IBinder onBind(Intent i) { return null; }

    int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    @Override public void onCreate() {
        super.onCreate();
        running = true; alive = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        ui = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();
        symbol = Prefs.lastSymbol(this);
        startInForeground();
        if (!android.provider.Settings.canDrawOverlays(this)) { stopSelf(); return; }
        buildBubble(); buildPanel();
        ui.post(ticker);
        Updater.checkInBackground(this, false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false; alive = false;
        if (ui != null) ui.removeCallbacksAndMessages(null);
        try { if (bubble != null) wm.removeView(bubble); } catch (Exception ignored) { }
        try { if (panelShown) wm.removeView(panel); } catch (Exception ignored) { }
        if (io != null) io.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------ foreground notification
    void startInForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_RUN, "Bubble running", NotificationManager.IMPORTANCE_MIN));
        NotificationChannel calls = new NotificationChannel(CH_CALLS, "BUY / SELL calls (Watch mode)", NotificationManager.IMPORTANCE_HIGH);
        calls.enableVibration(true); nm.createNotificationChannel(calls);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, BubbleService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH_RUN).setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("Signal dial is on").setContentText("Calls only. It never places trades. Tap Turn off to remove it.")
                .setContentIntent(open).addAction(new Notification.Action.Builder(null, "Turn off", stop).build()).setOngoing(true).build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(7, n);
    }

    // ------------------------------------------------------------ bubble
    static final int BUBBLE_DP = 62, PANEL_DP = 310;

    int overlayType() { return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY; }

    void buildBubble() {
        Theme.Dial v = new Theme.Dial(this); bubble = v;
        v.setContentDescription("Signal dial. Tap for a call, drag to move.");
        int size = dp(BUBBLE_DP);
        bp = new WindowManager.LayoutParams(size, size, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        bp.gravity = Gravity.TOP | Gravity.START;
        int sw = getResources().getDisplayMetrics().widthPixels;
        bp.x = Prefs.bubbleX(this) < 0 ? sw - size - dp(8) : Prefs.bubbleX(this);
        bp.y = Prefs.bubbleY(this);
        v.setOnClickListener(x -> onTap()); // also reached by accessibility clicks (TalkBack, Switch Access)
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        v.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved, longPressed;
            final Runnable longPress = () -> { longPressed = true; turnOff(); };
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: sx = e.getRawX(); sy = e.getRawY(); ox = bp.x; oy = bp.y; moved = false; longPressed = false;
                        ui.postDelayed(longPress, ViewConfiguration.getLongPressTimeout() * 2L); return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                        if (!moved && Math.hypot(dx, dy) < slop) return true;
                        ui.removeCallbacks(longPress);
                        moved = true; bp.x = (int) (ox + dx); bp.y = (int) (oy + dy); clampBubble();
                        wm.updateViewLayout(bubble, bp); if (panelShown) placePanel(); return true;
                    case MotionEvent.ACTION_CANCEL: ui.removeCallbacks(longPress); return true;
                    case MotionEvent.ACTION_UP:
                        ui.removeCallbacks(longPress);
                        if (longPressed) return true;
                        if (moved) Prefs.setBubble(BubbleService.this, bp.x, bp.y); else view.performClick(); // click listener runs onTap()
                        return true;
                }
                return false;
            }
        });
        wm.addView(bubble, bp);
    }

    /** Removes the dial and stops checking. Start it again from the app. */
    void turnOff() {
        Toast.makeText(this, "Signal dial off. Start it again from the Signal Bubble app.", Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    void clampBubble() {
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels, s = dp(BUBBLE_DP);
        bp.x = Math.max(0, Math.min(bp.x, sw - s)); bp.y = Math.max(0, Math.min(bp.y, sh - s - dp(24)));
    }

    // ------------------------------------------------------------ panel
    TextView text(String s, float sp, int color) { return Theme.text(this, s, sp, color); }
    GradientDrawable round(int color, float radiusDp) { return Theme.fill(this, color, radiusDp); }

    void buildPanel() {
        panel = new ScrollView(this); panel.setBackground(Theme.outline(this, Theme.LINE, BG, 16));
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL); col.setPadding(dp(14), dp(12), dp(14), dp(14));
        panel.addView(col);

        LinearLayout hd = new LinearLayout(this); hd.setGravity(Gravity.CENTER_VERTICAL);
        clock = Theme.title(this, "", 15, Theme.CLOCK); clock.setTypeface(Theme.display(this, false));
        hd.addView(clock, new LinearLayout.LayoutParams(0, -2, 1));
        TextView off = Theme.title(this, "Turn off", 14, Theme.FALL); off.setPadding(dp(10), dp(6), dp(6), dp(6));
        off.setContentDescription("Turn off the dial"); off.setOnClickListener(v -> turnOff()); hd.addView(off);
        TextView close = text("✕", 18, MUTED); close.setContentDescription("Close panel"); close.setPadding(dp(12), dp(4), dp(4), dp(4));
        close.setOnClickListener(v -> hidePanel()); hd.addView(close);
        col.addView(hd);

        LinearLayout row = new LinearLayout(this); row.setPadding(0, dp(8), 0, 0); row.setGravity(Gravity.CENTER_VERTICAL);
        assetBtn = Theme.title(this, "", 16, TXT); assetBtn.setBackground(Theme.outline(this, Theme.LINE, CARD, 10));
        assetBtn.setPadding(dp(12), dp(10), dp(12), dp(10)); assetBtn.setContentDescription("Asset. Tap to pick another.");
        assetBtn.setOnClickListener(v -> list.setVisibility(list.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        row.addView(assetBtn, new LinearLayout.LayoutParams(0, -2, 1));
        go = Theme.button(this, "Analyse", true, null);
        go.setOnClickListener(v -> { readAsset(false); runCheck("button"); });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, dp(44)); glp.leftMargin = dp(8); row.addView(go, glp);
        col.addView(row);

        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); list.setVisibility(View.GONE);
        list.setBackground(round(CARD, 10)); list.setPadding(0, dp(4), 0, dp(4));
        for (String s : Markets.symbols()) {
            boolean ok = Markets.tradable(s);
            TextView t = text(Markets.label(s) + ("dropped".equals(Markets.STATUS.get(s)) ? "   skipped, lost in testing" : "study".equals(Markets.STATUS.get(s)) ? "   study only" : ""), 15, ok ? TXT : MUTED);
            t.setPadding(dp(12), dp(10), dp(12), dp(10));
            t.setOnClickListener(v -> { symbol = s; otc = false; foreign = null; Prefs.setLastSymbol(this, s); list.setVisibility(View.GONE); refreshAsset("Picked by hand."); });
            list.addView(t);
        }
        col.addView(list);

        detected = text("", 12, MUTED); detected.setPadding(0, dp(4), 0, 0); col.addView(detected);
        watch = new Switch(this); watch.setText("Watch: check at every candle close"); watch.setTextColor(TXT); watch.setTextSize(14);
        watch.setThumbTintList(android.content.res.ColorStateList.valueOf(Theme.PAPER));
        watch.setTrackTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Theme.RISE, Theme.LINE}));
        watch.setPadding(0, dp(6), 0, dp(4));
        watch.setOnCheckedChangeListener((b, on) -> { ((Theme.Dial) bubble).watching = on; bubble.invalidate(); scheduleWatch(); });
        col.addView(watch);

        scanAll = new Switch(this); scanAll.setText("Scan all pairs, not just this one"); scanAll.setTextColor(TXT); scanAll.setTextSize(14);
        scanAll.setThumbTintList(android.content.res.ColorStateList.valueOf(Theme.PAPER));
        scanAll.setTrackTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Theme.RISE, Theme.LINE}));
        scanAll.setPadding(0, dp(2), 0, dp(4)); scanAll.setChecked(Prefs.scanAll(this));
        scanAll.setOnCheckedChangeListener((b, on) -> { Prefs.setScanAll(this, on); go.setText(on ? "Scan" : "Analyse"); });
        col.addView(scanAll);
        if (scanAll.isChecked()) go.setText("Scan");

        resultBox = new LinearLayout(this); resultBox.setOrientation(LinearLayout.VERTICAL); col.addView(resultBox);

        TextView ft = text("Calls only, never trades. Use the demo account for your first 50 to 100 calls. Olymp Trade is on the RBI's Alert List, so real deposits have no Indian protection.", 11, MUTED);
        ft.setPadding(0, dp(10), 0, 0); col.addView(ft);

        pp = new WindowManager.LayoutParams(dp(PANEL_DP), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        pp.gravity = Gravity.TOP | Gravity.START;
        refreshAsset("");
    }

    void refreshAsset(String note) {
        assetBtn.setText(foreign != null ? foreign + "   ▾" : Markets.label(symbol) + (otc ? " (OTC)" : "") + "   ▾");
        if (note != null) detected.setText(note);
    }

    void placePanel() {
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        int w = dp(PANEL_DP), maxH = (int) (sh * 0.7);
        pp.height = Math.min(maxH, Math.max(dp(200), panel.getChildAt(0).getHeight() > 0 ? panel.getChildAt(0).getHeight() : maxH));
        boolean bubbleLeft = bp.x + dp(BUBBLE_DP / 2f) < sw / 2;
        pp.x = bubbleLeft ? Math.min(bp.x + dp(BUBBLE_DP + 6), sw - w) : Math.max(0, bp.x - w - dp(4));
        if (pp.x < 0) pp.x = 0;
        pp.y = Math.max(dp(24), Math.min(bp.y, sh - pp.height - dp(24)));
        if (panelShown) wm.updateViewLayout(panel, pp);
    }

    void showPanel() { if (!panelShown) { placePanel(); wm.addView(panel, pp); panelShown = true; panel.post(this::placePanel); } }
    void hidePanel() { if (panelShown) { wm.removeView(panel); panelShown = false; } }

    void onTap() {
        if (panelShown && !busy) { hidePanel(); return; }
        showPanel(); readAsset(true); runCheck("button");
    }

    void readAsset(boolean verbose) {
        if (!ScreenReaderService.enabled()) {
            if (verbose) refreshAsset("Auto-read is off, so pick the asset above. You can turn on screen reading in the app.");
            return;
        }
        ScreenReaderService.Read rd = ScreenReaderService.readAsset();
        AssetDetector.Hit h = rd.hit;
        if (h != null && h.symbol != null && Markets.STATUS.containsKey(h.symbol)) {
            symbol = h.symbol; otc = h.otc; foreign = null; Prefs.setLastSymbol(this, symbol);
            refreshAsset("Read from the screen: " + h.symbol + (h.otc ? " (OTC)" : "") + ". Wrong? Pick it above.");
        } else if (h != null && h.otc) {
            otc = true; foreign = null; // unsupported OTC asset: force NO TRADE rather than reusing the previous asset
            refreshAsset("Screen shows " + h.name + " (OTC), which isn't supported. NO TRADE until you pick an asset.");
        } else if (h != null) {
            // Not a market with outside price data (Olymp's own indices, stocks, crypto, other pairs): say so plainly.
            foreign = h.name; foreignSynthetic = h.synthetic;
            refreshAsset(foreignSynthetic ? "Screen shows " + h.name + ", an Olymp Trade made-up index. Can't analyse it." : "Screen shows " + h.name + ", which this app doesn't analyse.");
        } else if (!rd.olympVisible) {
            if (verbose) refreshAsset("Screen reading is on, but Olymp Trade isn't open under the dial. Pick the asset above.");
        } else if (rd.texts == 0) {
            refreshAsset("Olymp Trade isn't sharing any screen text right now. Pick the asset above.");
        } else {
            refreshAsset("Couldn't find the asset name in Olymp's screen text. Pick it above." + (verbose && !rd.sample.isEmpty() ? "\nSeen: " + TextUtils.join(" · ", rd.sample) : ""));
        }
    }

    /** A plain card for an asset this app can't analyse, instead of a call. */
    void renderForeign() {
        resultBox.removeAllViews(); deadlineView = null; windowBar = null; deadline = 0;
        Theme.Dial dialView = (Theme.Dial) bubble; dialView.dir = 0; dialView.deadline = 0;
        TextView head = Theme.title(this, "Can't analyse " + foreign, 18, TXT); head.setPadding(0, dp(10), 0, dp(4)); resultBox.addView(head);
        String why = foreignSynthetic
                ? foreign + " is one of Olymp Trade's own made-up indices. Its price is made inside Olymp Trade and exists nowhere else, so there is no outside market data to check it against, and the rule was never tested on it."
                : foreign + " isn't one of the markets this app was tested on, so it gives no calls for it.";
        resultBox.addView(text(why, 13, MUTED));
        resultBox.addView(Theme.caution(this, "Switch Olymp to a forex pair or gold (EUR/USD, GBP/USD, USD/JPY, gold, USD/CHF, EUR/JPY, GBP/JPY, EUR/GBP or AUD/JPY), or turn on Scan all pairs.", 12), gapTop(8));
        if (panelShown) panel.post(this::placePanel);
    }

    // ------------------------------------------------------------ calls
    void runCheck(String source) {
        if (scanAll != null && scanAll.isChecked()) { runScan(source); return; }
        if (busy) return;
        if (foreign != null) { renderForeign(); return; }
        busy = true;
        go.setEnabled(false); go.setText("…");
        resultBox.removeAllViews(); resultBox.addView(text("Pulling live 5-minute candles for " + symbol + "…", 13, MUTED));
        final String sym = symbol; final boolean o = otc;
        io.execute(() -> {
            Analyzer.Result r;
            try { r = Analyzer.analyze(this, sym, o, source); }
            catch (Exception e) { r = new Analyzer.Result(); r.error = "Something went wrong: " + e.getMessage(); }
            final Analyzer.Result res = r;
            ui.post(() -> {
                // The service may have stopped (overlay permission revoked) while the request was in flight.
                if (!alive || !android.provider.Settings.canDrawOverlays(this)) return;
                busy = false; go.setEnabled(true); go.setText(scanAll.isChecked() ? "Scan" : "Analyse");
                if (foreign != null) { renderForeign(); return; }
                // The asset changed while this request was running: drop the stale result. An OTC asset gets
                // its NO TRADE at once (no network request); any other asset waits for the next tap or Watch tick.
                if (!sym.equals(symbol) || o != otc) {
                    if (otc) runCheck(source);
                    else { resultBox.removeAllViews(); resultBox.addView(text("Asset changed to " + symbol + ". Tap Analyse for a fresh call.", 13, MUTED)); }
                    return;
                }
                render(res, source);
            });
        });
    }

    void runScan(String source) {
        if (busy) return; busy = true;
        go.setEnabled(false); go.setText("…");
        final List<String> syms = Analyzer.scanList(System.currentTimeMillis());
        resultBox.removeAllViews();
        final TextView progress = text("Checking " + syms.size() + " pairs at this candle close…", 13, MUTED);
        resultBox.addView(progress);
        io.execute(() -> {
            List<Analyzer.Result> rs = Analyzer.scan(this, syms, source, msg -> ui.post(() -> progress.setText(msg)));
            ui.post(() -> {
                if (!alive || !android.provider.Settings.canDrawOverlays(this)) return;
                busy = false; go.setEnabled(true); go.setText(scanAll.isChecked() ? "Scan" : "Analyse");
                renderScan(rs, syms.size(), source);
            });
        });
    }

    /** Lists the pairs that have an entry now; tapping one shows its full ticket. */
    void renderScan(List<Analyzer.Result> rs, int asked, String source) {
        resultBox.removeAllViews(); deadlineView = null; windowBar = null; deadline = 0;
        Theme.Dial dialView = (Theme.Dial) bubble; dialView.dir = 0; dialView.deadline = 0;
        List<Analyzer.Result> hits = new ArrayList<>(); StringBuilder none = new StringBuilder(), failed = new StringBuilder(), waiting = new StringBuilder();
        for (Analyzer.Result r : rs) {
            if ("RATE_LOCAL".equals(r.errorCode)) { if (waiting.length() > 0) waiting.append(", "); waiting.append(r.symbol); continue; }
            if (!r.ok) { failed.append(r.symbol).append(": ").append(r.error).append('\n'); continue; }
            if (!r.call.call.equals("NO TRADE")) hits.add(r);
            else { if (none.length() > 0) none.append(", "); none.append(r.symbol); }
        }
        TextView head = Theme.title(this, hits.isEmpty() ? "No entry on any pair" : hits.size() == 1 ? "1 pair has an entry" : hits.size() + " pairs have an entry", 20, hits.isEmpty() ? TXT : Theme.RISE);
        head.setPadding(0, dp(10), 0, dp(4)); resultBox.addView(head);
        for (Analyzer.Result r : hits) {
            boolean buy = r.call.call.equals("BUY"); int tone = buy ? Theme.RISE : Theme.FALL;
            LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Theme.outline(this, tone, Theme.alpha(tone, 0.08f), 12)); row.setPadding(dp(12), dp(10), dp(12), dp(10));
            TextView call = Theme.title(this, r.call.call, 22, tone); row.addView(call, new LinearLayout.LayoutParams(dp(70), -2));
            TextView pair = Theme.title(this, Markets.label(r.symbol), 16, TXT); row.addView(pair, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(text("Open", 13, MUTED));
            row.setContentDescription(r.call.call + " " + r.symbol + ". Tap for the full call.");
            row.setOnClickListener(v -> { symbol = r.symbol; otc = false; foreign = null; Prefs.setLastSymbol(this, r.symbol); refreshAsset("From the scan."); render(r, "scan"); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(6); resultBox.addView(row, lp);
        }
        if (!hits.isEmpty()) {
            Analyzer.Result first = hits.get(0);
            dialView.dir = first.call.call.equals("BUY") ? 1 : -1; dialView.deadline = first.deadlineMs;
            resultBox.addView(Theme.caution(this, "Switch Olymp to that pair before you trade, and enter within 60 seconds of the close or skip it.", 12), gapTop(8));
        }
        StringBuilder sb = new StringBuilder();
        if (none.length() > 0) sb.append("No trade: ").append(none).append(".\n");
        if (waiting.length() > 0) sb.append("Sat out this candle to stay inside the free plan's 8 checks a minute: ").append(waiting).append(". A different pair sits out each candle.\n");
        if (hits.isEmpty()) sb.append("In testing, only about 5 or 6 entries came up per weekday across all 9 pairs, so most candles have none.\n");
        if (failed.length() > 0) sb.append(failed);
        TextView foot = text(sb.toString().trim(), 12, MUTED); foot.setPadding(0, dp(8), 0, 0); resultBox.addView(foot);
        if (!hits.isEmpty() && "watch".equals(source)) alert(hits.get(0));
        if (panelShown) panel.post(this::placePanel);
    }

    static int tradableCount() { int n = 0; for (String x : Markets.symbols()) if (Markets.tradable(x)) n++; return n; }

    LinearLayout.LayoutParams gapTop(int d) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(d); return lp; }

    static String fmtNum(double x) { return Double.isNaN(x) ? "" : Engine.g6(x); }

    /** One label/value line of the call ticket. */
    void detail(LinearLayout box, String label, String value) {
        if (value == null || value.isEmpty()) return;
        LinearLayout row = new LinearLayout(this); row.setPadding(0, dp(3), 0, dp(3));
        TextView l = text(label, 13, MUTED); row.addView(l, new LinearLayout.LayoutParams(dp(78), -2));
        TextView v = text(value, 13, TXT); row.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(row);
    }

    void render(Analyzer.Result r, String source) {
        resultBox.removeAllViews(); deadlineView = null; windowBar = null; deadline = 0;
        Theme.Dial dialView = (Theme.Dial) bubble; dialView.dir = 0; dialView.deadline = 0;
        if (!r.ok) {
            TextView e = text(r.error + ("NO_KEY".equals(r.errorCode) || "BAD_KEY".equals(r.errorCode) ? "\nTap here to open the app." : ""), 14, TXT);
            e.setBackground(Theme.outline(this, Theme.FALL, Theme.alpha(Theme.FALL, 0.10f), 12)); e.setPadding(dp(12), dp(10), dp(12), dp(10));
            e.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2); elp.topMargin = dp(10);
            resultBox.addView(e, elp); if (panelShown) panel.post(this::placePanel); return;
        }
        Engine.Call c = r.call; boolean trade = !c.call.equals("NO TRADE"); boolean buy = c.call.equals("BUY");
        int tone = trade ? (buy ? Theme.RISE : Theme.FALL) : Theme.HAZE;

        // The ticket: call word large in its colour, what to press in Olymp beside it, then the entry window draining.
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        card.setBackground(trade ? Theme.outline(this, tone, Theme.alpha(tone, 0.08f), 14) : Theme.fill(this, CARD, 14));
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.BOTTOM);
        TextView big = Theme.title(this, trade ? c.call : "NO TRADE", trade ? 44 : 30, trade ? tone : TXT);
        big.setIncludeFontPadding(false); top.addView(big);
        if (trade) {
            TextView press = text((buy ? "Press Up" : "Press Down") + "\n" + c.expiryMinutes + " min expiry", 13, TXT);
            press.setPadding(dp(12), 0, 0, dp(4)); top.addView(press);
        }
        card.addView(top);
        card.addView(text(Markets.label(r.symbol) + (trade ? "   confidence " + c.confidence.toLowerCase(Locale.US)
                : r.missedCall != null ? "   the engine saw a " + r.missedCall + ", but it can't be taken now" : ""), 13, MUTED));
        if (trade) {
            windowBar = new Theme.WindowBar(this);
            LinearLayout.LayoutParams wb = new LinearLayout.LayoutParams(-1, dp(8)); wb.topMargin = dp(12); card.addView(windowBar, wb);
            deadlineView = Theme.title(this, "", 15, Theme.CLOCK); deadlineView.setPadding(0, dp(6), 0, 0); card.addView(deadlineView);
            deadline = r.deadlineMs; windowBar.deadline = deadline;
            dialView.dir = buy ? 1 : -1; dialView.deadline = deadline;
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2); clp.topMargin = dp(10);
        resultBox.addView(card, clp);

        if (trade) {
            LinearLayout d = new LinearLayout(this); d.setOrientation(LinearLayout.VERTICAL); d.setPadding(0, dp(8), 0, 0);
            detail(d, "Entry near", fmtNum(c.entry));
            detail(d, "Wrong if", c.invalidation);
            detail(d, "Setup", c.setup);
            detail(d, "Tested", "about 59% if entered within 60 seconds");
            resultBox.addView(d);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2); wlp.topMargin = dp(8);
            resultBox.addView(Theme.caution(this, "Check Olymp's payout first: at 80% you need 55.6% wins to break even, so skip anything lower. Risk 1 to 2% of the account at most, and never double up after a loss.", 12), wlp);
            if ("dropped".equals(r.status)) resultBox.addView(text(r.statusNote, 12, Theme.CLOCK));
        }
        StringBuilder sb = new StringBuilder();
        if (c.trendRead != null) sb.append("Engine read: ").append(c.trendRead).append('\n');
        for (String s : c.reasons) sb.append("•  ").append(s).append('\n');
        if (c.candleClosedAtMs > 0) sb.append("Candle closed ").append(c.dataAgeSeconds).append("s ago. ");
        if (r.stats != null) sb.append(r.stats.graded > 0 ? "Your logged win rate: " + r.stats.winRate + "% of " + r.stats.graded + " graded calls." : "No graded calls yet (" + r.stats.pending + " waiting).");
        TextView reasons = text(sb.toString().trim(), 12, MUTED); reasons.setPadding(0, dp(8), 0, 0); resultBox.addView(reasons);
        tick();
        if (trade && "watch".equals(source)) alert(r);
        if (panelShown) panel.post(this::placePanel);
    }

    void alert(Analyzer.Result r) {
        PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH_CALLS).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(r.call.call + " " + r.symbol + " · 15 min expiry")
                .setContentText("Enter within 60 seconds or skip. Demo account only. Check the payout is 80%+.")
                .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(60000).build();
        try { getSystemService(NotificationManager.class).notify(8, n); } catch (SecurityException ignored) { }
        if (!panelShown) showPanel();
    }

    void tick() {
        long now = System.currentTimeMillis();
        clock.setText("Candle closes in " + Theme.mmss(Theme.secondsToClose(now)));
        if (deadlineView != null && deadline > 0) {
            long left = (deadline - now) / 1000;
            deadlineView.setText(left > 0 ? "Enter within " + left + "s, or skip it" : "Entry window passed. Skip this one.");
            if (left <= 0) deadlineView.setTextColor(MUTED);
        }
        if (windowBar != null) windowBar.invalidate();
        if (bubble != null) bubble.invalidate();
    }

    void scheduleWatch() {
        ui.removeCallbacks(watcher);
        if (watch == null || !watch.isChecked()) return;
        long now = System.currentTimeMillis(), next = (now / 300000 + 1) * 300000 + 6000; // 6s after close so the feed has the candle
        ui.postDelayed(watcher, next - now);
    }

    static boolean empty(CharSequence s) { return TextUtils.isEmpty(s); }
}
