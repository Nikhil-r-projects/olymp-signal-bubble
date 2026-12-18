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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Draws the movable bubble and the call panel on top of other apps. It never touches the app underneath. */
public class BubbleService extends Service {
    static final String CH_RUN = "bubble", CH_CALLS = "calls";
    static final int GREEN = 0xFF34D399, BG = 0xF20B1220, CARD = 0xFF1F2937, MUTED = 0xFF9CA3AF, TXT = 0xFFE5E7EB;
    public static volatile boolean running;
    private volatile boolean alive; // this instance only; a stale callback from a stopped instance must not render

    WindowManager wm; Handler ui; ExecutorService io;
    View bubble; WindowManager.LayoutParams bp;
    ScrollView panel; WindowManager.LayoutParams pp; boolean panelShown;
    TextView clock, assetBtn, detected, out; LinearLayout list, resultBox; Switch watch; Button go;
    String symbol; boolean otc; long deadline; boolean busy; TextView deadlineView;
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
                .setContentTitle("Signal bubble is on").setContentText("Calls only. It never places trades.")
                .setContentIntent(open).addAction(new Notification.Action.Builder(null, "Stop", stop).build()).setOngoing(true).build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(7, n);
    }

    // ------------------------------------------------------------ bubble
    static class BubbleView extends View {
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean watching;
        final Path arrow = new Path();
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            arrow.reset();
            arrow.moveTo(w * .26f, h * .64f); arrow.lineTo(w * .44f, h * .46f); arrow.lineTo(w * .56f, h * .56f); arrow.lineTo(w * .74f, h * .36f);
            arrow.moveTo(w * .62f, h * .36f); arrow.lineTo(w * .74f, h * .36f); arrow.lineTo(w * .74f, h * .48f);
        }
        @Override public boolean performClick() { return super.performClick(); }
        BubbleView(Context c) {
            super(c);
            fill.setColor(0xFF111827); ring.setColor(GREEN); ring.setStyle(Paint.Style.STROKE);
            line.setColor(GREEN); line.setStyle(Paint.Style.STROKE); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
            setContentDescription("Signal bubble. Tap to analyse, drag to move.");
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
            ring.setStrokeWidth(r * 0.08f); line.setStrokeWidth(r * 0.12f);
            c.drawCircle(w / 2, h / 2, r * 0.92f, fill); c.drawCircle(w / 2, h / 2, r * 0.92f, ring);
            c.drawPath(arrow, line);
            dot.setColor(watching ? GREEN : 0xFF6B7280); c.drawCircle(w * .82f, h * .18f, r * 0.14f, dot);
        }
    }

    int overlayType() { return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY; }

    void buildBubble() {
        BubbleView v = new BubbleView(this); bubble = v;
        int size = dp(56);
        bp = new WindowManager.LayoutParams(size, size, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        bp.gravity = Gravity.TOP | Gravity.START;
        int sw = getResources().getDisplayMetrics().widthPixels;
        bp.x = Prefs.bubbleX(this) < 0 ? sw - size - dp(8) : Prefs.bubbleX(this);
        bp.y = Prefs.bubbleY(this);
        v.setOnClickListener(x -> onTap()); // also reached by accessibility clicks (TalkBack, Switch Access)
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        v.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved;
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: sx = e.getRawX(); sy = e.getRawY(); ox = bp.x; oy = bp.y; moved = false; return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                        if (!moved && Math.hypot(dx, dy) < slop) return true;
                        moved = true; bp.x = (int) (ox + dx); bp.y = (int) (oy + dy); clampBubble();
                        wm.updateViewLayout(bubble, bp); if (panelShown) placePanel(); return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) Prefs.setBubble(BubbleService.this, bp.x, bp.y); else view.performClick(); // click listener runs onTap()
                        return true;
                }
                return false;
            }
        });
        wm.addView(bubble, bp);
    }

    void clampBubble() {
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels, s = dp(56);
        bp.x = Math.max(0, Math.min(bp.x, sw - s)); bp.y = Math.max(0, Math.min(bp.y, sh - s - dp(24)));
    }

    // ------------------------------------------------------------ panel
    TextView text(String s, float sp, int color) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(color); return t;
    }
    GradientDrawable round(int color, float radiusDp) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radiusDp)); return g; }

    void buildPanel() {
        panel = new ScrollView(this); panel.setBackground(round(BG, 14));
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL); col.setPadding(dp(12), dp(10), dp(12), dp(12));
        panel.addView(col);

        LinearLayout hd = new LinearLayout(this); hd.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Signal", 16, TXT); title.setTypeface(Typeface.DEFAULT_BOLD);
        hd.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        clock = text("", 12, MUTED); hd.addView(clock);
        TextView close = text("  ✕", 18, MUTED); close.setContentDescription("Close panel"); close.setPadding(dp(8), 0, 0, 0);
        close.setOnClickListener(v -> hidePanel()); hd.addView(close);
        col.addView(hd);

        LinearLayout row = new LinearLayout(this); row.setPadding(0, dp(8), 0, 0); row.setGravity(Gravity.CENTER_VERTICAL);
        assetBtn = text("", 15, TXT); assetBtn.setBackground(round(CARD, 8)); assetBtn.setPadding(dp(10), dp(8), dp(10), dp(8));
        assetBtn.setOnClickListener(v -> list.setVisibility(list.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        row.addView(assetBtn, new LinearLayout.LayoutParams(0, -2, 1));
        go = new Button(this); go.setText("Analyse"); go.setTextColor(Color.WHITE); go.setBackground(round(0xFF059669, 8)); go.setAllCaps(false);
        go.setOnClickListener(v -> { readAsset(false); runCheck("button"); });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, dp(42)); glp.leftMargin = dp(8); row.addView(go, glp);
        col.addView(row);

        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); list.setVisibility(View.GONE);
        for (String s : Markets.symbols()) {
            TextView t = text(Markets.label(s) + ("dropped".equals(Markets.STATUS.get(s)) ? "  · skipped" : "study".equals(Markets.STATUS.get(s)) ? "  · study only" : ""), 14, TXT);
            t.setPadding(dp(10), dp(8), dp(10), dp(8));
            t.setOnClickListener(v -> { symbol = s; otc = false; Prefs.setLastSymbol(this, s); list.setVisibility(View.GONE); refreshAsset("Picked by hand."); });
            list.addView(t);
        }
        col.addView(list);

        detected = text("", 12, MUTED); detected.setPadding(0, dp(4), 0, 0); col.addView(detected);
        watch = new Switch(this); watch.setText("Watch: check at every candle close"); watch.setTextColor(TXT); watch.setTextSize(13);
        watch.setPadding(0, dp(6), 0, dp(4));
        watch.setOnCheckedChangeListener((b, on) -> { ((BubbleView) bubble).watching = on; bubble.invalidate(); scheduleWatch(); });
        col.addView(watch);

        resultBox = new LinearLayout(this); resultBox.setOrientation(LinearLayout.VERTICAL); col.addView(resultBox);

        TextView ft = text("Calls only: this app never places trades. Practise on the DEMO account for your first 50-100 calls. Olymp Trade is on the RBI's list of unauthorised forex platforms, so real deposits have no Indian protection.", 11, MUTED);
        ft.setPadding(0, dp(10), 0, 0); col.addView(ft);

        pp = new WindowManager.LayoutParams(dp(300), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        pp.gravity = Gravity.TOP | Gravity.START;
        refreshAsset("");
    }

    void refreshAsset(String note) {
        assetBtn.setText(Markets.label(symbol) + (otc ? " (OTC)" : "") + "  ▾");
        if (note != null) detected.setText(note);
    }

    void placePanel() {
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        int w = dp(300), maxH = (int) (sh * 0.7);
        pp.height = Math.min(maxH, Math.max(dp(200), panel.getChildAt(0).getHeight() > 0 ? panel.getChildAt(0).getHeight() : maxH));
        boolean bubbleLeft = bp.x + dp(28) < sw / 2;
        pp.x = bubbleLeft ? Math.min(bp.x + dp(60), sw - w) : Math.max(0, bp.x - w - dp(4));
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
        AssetDetector.Hit h = ScreenReaderService.readAsset();
        if (h != null && Markets.STATUS.containsKey(h.symbol)) {
            symbol = h.symbol; otc = h.otc; Prefs.setLastSymbol(this, symbol);
            refreshAsset("Read from the screen: " + h.symbol + (h.otc ? " (OTC)" : "") + ". Wrong? Pick it above.");
        } else if (h != null && h.otc) {
            otc = true; // unsupported OTC asset: force NO TRADE rather than reusing the previous asset
            refreshAsset("Screen shows " + h.symbol + " (OTC), which isn't supported. NO TRADE until you pick an asset.");
        } else if (h != null) refreshAsset("Screen shows " + h.symbol + ", which isn't supported. Using " + symbol + ".");
        else refreshAsset("Couldn't read the asset on screen. Pick it above.");
    }

    // ------------------------------------------------------------ calls
    void runCheck(String source) {
        if (busy) return; busy = true;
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
                busy = false; go.setEnabled(true); go.setText("Analyse");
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

    static String fmtNum(double x) { return Double.isNaN(x) ? "" : Engine.g6(x); }

    void render(Analyzer.Result r, String source) {
        resultBox.removeAllViews(); deadlineView = null; deadline = 0;
        if (!r.ok) {
            TextView e = text(r.error + ("NO_KEY".equals(r.errorCode) || "BAD_KEY".equals(r.errorCode) ? "\nTap here to open the app." : ""), 13, 0xFFFECACA);
            e.setBackground(round(0xFF450A0A, 8)); e.setPadding(dp(10), dp(8), dp(10), dp(8));
            e.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            resultBox.addView(e); if (panelShown) panel.post(this::placePanel); return;
        }
        Engine.Call c = r.call; boolean trade = !c.call.equals("NO TRADE");
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(10), dp(10), dp(10), dp(10));
        card.setBackground(round(c.call.equals("BUY") ? 0xFF064E3B : c.call.equals("SELL") ? 0xFF7F1D1D : CARD, 12));
        TextView big = text(c.call.equals("BUY") ? "BUY (Up)" : c.call.equals("SELL") ? "SELL (Down)" : "NO TRADE", 28,
                c.call.equals("BUY") ? 0xFF6EE7B7 : c.call.equals("SELL") ? 0xFFFCA5A5 : 0xFFD1D5DB);
        big.setTypeface(Typeface.DEFAULT_BOLD); card.addView(big);
        if (trade) {
            card.addView(text(Markets.label(r.symbol) + " · confidence " + c.confidence + " · expiry " + c.expiryMinutes + " min", 13, TXT));
            deadlineView = text("", 14, 0xFFFBBF24); deadlineView.setTypeface(Typeface.DEFAULT_BOLD); card.addView(deadlineView);
            deadline = r.deadlineMs;
        } else {
            card.addView(text(Markets.label(r.symbol) + (r.missedCall != null ? " · engine saw a " + r.missedCall + " but it isn't tradeable now" : ""), 12, MUTED));
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2); clp.topMargin = dp(8);
        resultBox.addView(card, clp);
        if (trade) {
            resultBox.addView(text("Entry near " + fmtNum(c.entry) + "\nWrong if " + c.invalidation + "\nSetup: " + c.setup + "\nTested: ~59% hit rate if entered within 60s, 15-min expiry", 13, TXT));
            TextView w = text("Check Olymp's payout first: 80% needs 55.6% wins to break even. Below 80%, skip. Risk 1-2% of the account at most, and never double up after a loss.", 12, 0xFFFDE68A);
            w.setBackground(round(0xFF422006, 8)); w.setPadding(dp(8), dp(6), dp(8), dp(6));
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2); wlp.topMargin = dp(6); resultBox.addView(w, wlp);
            if ("dropped".equals(r.status)) resultBox.addView(text(r.statusNote, 12, 0xFFFDE68A));
        }
        if (c.trendRead != null) resultBox.addView(text("Engine read: " + c.trendRead, 12, MUTED));
        StringBuilder sb = new StringBuilder();
        for (String s : c.reasons) sb.append("• ").append(s).append('\n');
        if (c.candleClosedAtMs > 0) sb.append("Candle closed ").append(c.dataAgeSeconds).append("s ago. ");
        if (r.stats != null) sb.append(r.stats.graded > 0 ? "Your logged win rate: " + r.stats.winRate + "% of " + r.stats.graded + " graded calls." : "No graded calls yet (" + r.stats.pending + " waiting).");
        TextView reasons = text(sb.toString().trim(), 12, MUTED); reasons.setPadding(0, dp(6), 0, 0); resultBox.addView(reasons);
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
        long now = System.currentTimeMillis(), next = (now / 300000 + 1) * 300000, s = (next - now + 999) / 1000;
        clock.setText(String.format(Locale.US, "next candle %d:%02d", s / 60, s % 60));
        if (deadlineView != null && deadline > 0) {
            long left = (deadline - now) / 1000;
            deadlineView.setText(left > 0 ? "Enter within " + left + "s, or skip it" : "Entry window passed. Skip this one.");
        }
    }

    void scheduleWatch() {
        ui.removeCallbacks(watcher);
        if (watch == null || !watch.isChecked()) return;
        long now = System.currentTimeMillis(), next = (now / 300000 + 1) * 300000 + 6000; // 6s after close so the feed has the candle
        ui.postDelayed(watcher, next - now);
    }

    static boolean empty(CharSequence s) { return TextUtils.isEmpty(s); }
}
