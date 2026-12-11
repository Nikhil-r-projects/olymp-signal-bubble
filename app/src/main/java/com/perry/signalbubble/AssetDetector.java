package com.perry.signalbubble;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the asset name in text read from the screen. Pure Java so it can be unit-tested. */
public final class AssetDetector {
    static final Set<String> CCY = new HashSet<>(Arrays.asList("EUR", "USD", "GBP", "JPY", "AUD", "CAD", "CHF", "NZD", "XAU", "XAG", "BTC", "ETH"));
    static final Pattern PAIR = Pattern.compile("\\b([A-Z]{3})\\s?/\\s?([A-Z]{3})\\b");
    static final Pattern OTC = Pattern.compile("\\bOTC\\b", Pattern.CASE_INSENSITIVE);

    public static final class Hit { public final String symbol; public final boolean otc; public final float size;
        Hit(String s, boolean o, float z) { symbol = s; otc = o; size = z; } }

    /** Returns the symbol in one piece of text, or null. */
    public static String match(String text) {
        if (text == null) return null;
        Matcher m = PAIR.matcher(text);
        while (m.find()) if (CCY.contains(m.group(1)) && CCY.contains(m.group(2))) return m.group(1) + "/" + m.group(2);
        String low = text.toLowerCase(Locale.US);
        if (low.matches(".*\\bgold\\b.*")) return "XAU/USD";
        if (low.matches(".*\\bbitcoin\\b.*")) return "BTC/USD";
        return null;
    }

    /** texts: on-screen strings with a size weight (bigger/higher text first wins). */
    public static Hit best(List<String> texts, List<Float> weights) {
        Hit best = null;
        for (int i = 0; i < texts.size(); i++) {
            String t = texts.get(i);
            if (t == null || t.length() > 40) continue;
            String s = match(t);
            if (s == null) continue;
            float w = weights.get(i);
            if (best == null || w > best.size) best = new Hit(s, OTC.matcher(t).find(), w);
        }
        return best;
    }
    private AssetDetector() {}
}
