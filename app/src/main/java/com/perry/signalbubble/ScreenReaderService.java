package com.perry.signalbubble;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional. Lets the bubble read the asset name (e.g. "EUR/USD") that is written on the Olymp Trade screen.
 * It only reads text, and only when you tap the bubble. It never taps, types or performs any action,
 * and it ignores every event (no background monitoring).
 */
public class ScreenReaderService extends AccessibilityService {
    static volatile ScreenReaderService instance;
    /** The only apps whose screen text is ever read. Everything else (banking, chats, passwords) is skipped. */
    static final java.util.Set<String> OLYMP = new java.util.HashSet<>(java.util.Arrays.asList("com.ticno.olymptrade", "com.ticno.olymptrade.lite"));

    @Override protected void onServiceConnected() { instance = this; }
    @Override public boolean onUnbind(android.content.Intent intent) { instance = null; return super.onUnbind(intent); }
    @Override public void onDestroy() { instance = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { /* not used */ }
    @Override public void onInterrupt() { }

    public static boolean enabled() { return instance != null; }

    /** What one read found: the asset (or null), and how much Olymp text was visible, to explain a miss. */
    public static final class Read {
        public AssetDetector.Hit hit; public boolean olympVisible; public int texts; public final List<String> sample = new ArrayList<>();
    }

    static boolean isOlymp(CharSequence pkg) {
        if (pkg == null) return false;
        String p = pkg.toString();
        return OLYMP.contains(p) || p.toLowerCase(java.util.Locale.US).contains("olymp");
    }

    /** Reads visible text from the Olymp Trade window under the bubble and picks the most prominent asset name. */
    public static Read readAsset() {
        Read out = new Read();
        ScreenReaderService s = instance;
        if (s == null) return out;
        List<String> texts = new ArrayList<>(); List<Float> weights = new ArrayList<>();
        try {
            List<AccessibilityWindowInfo> ws = s.getWindows();
            for (AccessibilityWindowInfo w : ws) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null || !isOlymp(root.getPackageName())) continue;
                walk(root, texts, weights); out.olympVisible = true;
            }
            if (!out.olympVisible) {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                if (root != null && isOlymp(root.getPackageName())) { walk(root, texts, weights); out.olympVisible = true; }
            }
        } catch (Exception ignored) { }
        out.texts = texts.size();
        for (String t : texts) {
            if (out.sample.size() >= 8) break;
            if (t.length() <= 30 && t.matches("(?s).*[A-Za-z]{2}.*") && !out.sample.contains(t)) out.sample.add(t);
        }
        out.hit = AssetDetector.best(texts, weights);
        return out;
    }

    /** Collects every visible text and content description, plus the joined text of small groups
     *  (so a pill drawn as "AI Global Index" and "85%" in two views is also seen as "AI Global Index 85%"). */
    static List<String> walk(AccessibilityNodeInfo n, List<String> texts, List<Float> weights) { return walk(n, texts, weights, 0); }

    static List<String> walk(AccessibilityNodeInfo n, List<String> texts, List<Float> weights, int depth) {
        List<String> mine = new ArrayList<>();
        if (n == null || depth > 150 || texts.size() > 6000) return mine;
        boolean vis = n.isVisibleToUser();
        Rect r = new Rect(); n.getBoundsInScreen(r);
        // taller first, then higher on the screen, then further left (the open asset's pill is the first one)
        float w = r.height() - r.top / 1000f - Math.max(0, r.left) / 1000000f;
        if (vis) {
            if (n.getText() != null && n.getText().length() > 0) { String t = n.getText().toString(); texts.add(t); weights.add(w); mine.add(t); }
            if (n.getContentDescription() != null && n.getContentDescription().length() > 0) {
                String t = n.getContentDescription().toString(); texts.add(t); weights.add(w - 0.5f);
                if (mine.isEmpty()) mine.add(t);
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null) mine.addAll(walk(c, texts, weights, depth + 1));
        }
        if (vis && mine.size() >= 2 && mine.size() <= 4) {
            String joined = TextUtils.join(" ", mine).trim();
            if (joined.length() <= 60) { texts.add(joined); weights.add(w); }
        }
        return mine;
    }
}
