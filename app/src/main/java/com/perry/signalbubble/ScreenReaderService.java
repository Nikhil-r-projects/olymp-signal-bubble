package com.perry.signalbubble;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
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

    /** Reads visible text from the app windows under the bubble and picks the most prominent asset name. */
    public static AssetDetector.Hit readAsset() {
        ScreenReaderService s = instance;
        if (s == null) return null;
        List<String> texts = new ArrayList<>(); List<Float> weights = new ArrayList<>();
        try {
            List<AccessibilityWindowInfo> ws = s.getWindows();
            boolean any = false;
            for (AccessibilityWindowInfo w : ws) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null || !OLYMP.contains(String.valueOf(root.getPackageName()))) continue;
                walk(root, texts, weights, 0); any = true;
            }
            if (!any) {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                if (root != null && OLYMP.contains(String.valueOf(root.getPackageName()))) walk(root, texts, weights, 0);
            }
        } catch (Exception ignored) { }
        return AssetDetector.best(texts, weights);
    }

    static void walk(AccessibilityNodeInfo n, List<String> texts, List<Float> weights, int depth) {
        if (n == null || depth > 60 || texts.size() > 4000) return;
        if (n.isVisibleToUser()) {
            Rect r = new Rect(); n.getBoundsInScreen(r);
            float w = r.height() - r.top / 1000f; // taller text first, then higher on the screen
            if (n.getText() != null) { texts.add(n.getText().toString()); weights.add(w); }
            if (n.getContentDescription() != null) { texts.add(n.getContentDescription().toString()); weights.add(w - 0.5f); }
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), texts, weights, depth + 1);
    }
}
