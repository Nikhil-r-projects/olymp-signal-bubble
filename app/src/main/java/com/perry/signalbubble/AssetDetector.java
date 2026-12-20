package com.perry.signalbubble;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the asset name in text read from the screen. Pure Java so it can be unit-tested.
 *
 *  Olymp Trade's phone app shows the open asset in a pill above the trade panel, written as its name and the
 *  payout, e.g. "EUR/USD 82%", "Eur/Usd 82%" or "AI Global Index 85%". Real forex pairs and gold become a
 *  symbol; any other pill (Olymp's own made-up indices such as AI Global Index or Europe Composite Index,
 *  stocks, crypto) comes back as a name with no symbol, so the bubble can say it can't analyse it. */
public final class AssetDetector {
    static final Set<String> CCY = new HashSet<>(Arrays.asList("EUR", "USD", "GBP", "JPY", "AUD", "CAD", "CHF", "NZD", "XAU", "XAG", "BTC", "ETH"));
    /** "EUR/USD", "Eur/Usd", "eur / usd", "EUR-USD", "EURUSD". */
    static final Pattern PAIR = Pattern.compile("(?<![A-Za-z])([A-Za-z]{3})\\s?[/\\-]?\\s?([A-Za-z]{3})(?![A-Za-z])");
    static final Pattern OTC = Pattern.compile("\\bOTC\\b", Pattern.CASE_INSENSITIVE);
    /** An asset pill: a name followed by its payout, e.g. "AI Global Index 85%". */
    static final Pattern PILL = Pattern.compile("^\\s*(.{2,48}?)\\s*[·•|]?\\s*\\+?(\\d{1,3})\\s?%\\s*$", Pattern.DOTALL);
    static final Map<String, String> NAMES = new LinkedHashMap<>();
    static {
        NAMES.put("new zealand dollar", "NZD"); NAMES.put("australian dollar", "AUD"); NAMES.put("canadian dollar", "CAD");
        NAMES.put("us dollar", "USD"); NAMES.put("u.s. dollar", "USD"); NAMES.put("british pound", "GBP"); NAMES.put("pound sterling", "GBP");
        NAMES.put("japanese yen", "JPY"); NAMES.put("swiss franc", "CHF"); NAMES.put("euro", "EUR");
    }
    /** Words that end in a percentage on Olymp's screen but aren't assets. */
    static final Set<String> NOT_ASSETS = new HashSet<>(Arrays.asList("payout", "profit", "income", "up", "down", "buy", "sell", "higher", "lower", "return", "bonus", "cashback", "risk", "win", "won", "loss", "discount"));
    /** Olymp Trade's own made-up (synthetic) assets: their price exists only inside Olymp Trade. */
    static final Pattern SYNTHETIC = Pattern.compile("\\b(index|composite|indices|synthetic|halal|quickler|axis|moonch)\\b", Pattern.CASE_INSENSITIVE);

    public static final class Hit {
        /** The symbol this app knows (e.g. "EUR/USD"), or null when the screen shows another kind of asset. */
        public final String symbol;
        /** The name as written on screen, without the payout. */
        public final String name;
        public final boolean otc, synthetic; public final float size;
        Hit(String s, String n, boolean o, boolean syn, float z) { symbol = s; name = n; otc = o; synthetic = syn; size = z; }
    }

    /** Returns the symbol in one piece of text, or null. */
    public static String match(String text) {
        if (text == null) return null;
        Matcher m = PAIR.matcher(text);
        while (m.find()) {
            String a = m.group(1).toUpperCase(Locale.US), b = m.group(2).toUpperCase(Locale.US);
            if (!a.equals(b) && CCY.contains(a) && CCY.contains(b)) return a + "/" + b;
        }
        String low = text.toLowerCase(Locale.US);
        if (low.matches("(?s).*\\bgold\\b.*")) return "XAU/USD";
        if (low.matches("(?s).*\\bsilver\\b.*")) return "XAG/USD";
        if (low.matches("(?s).*\\bbitcoin\\b.*")) return "BTC/USD";
        // "Euro / US Dollar", "British Pound vs Japanese Yen"
        List<int[]> found = new ArrayList<>(); List<String> codes = new ArrayList<>();
        for (Map.Entry<String, String> e : NAMES.entrySet()) {
            Matcher n = Pattern.compile("\\b" + Pattern.quote(e.getKey()) + "\\b").matcher(low);
            while (n.find()) {
                boolean inside = false;
                for (int[] f : found) if (n.start() >= f[0] && n.start() < f[1]) inside = true;
                if (!inside) { found.add(new int[]{n.start(), n.end()}); codes.add(e.getValue()); }
            }
        }
        if (found.size() == 2 && !codes.get(0).equals(codes.get(1))) {
            boolean firstFirst = found.get(0)[0] < found.get(1)[0];
            return firstFirst ? codes.get(0) + "/" + codes.get(1) : codes.get(1) + "/" + codes.get(0);
        }
        return null;
    }

    /** The asset name in a pill such as "AI Global Index 85%", or null if the text isn't a pill. */
    public static String pillName(String text) {
        if (text == null) return null;
        Matcher m = PILL.matcher(text);
        if (!m.matches()) return null;
        String name = m.group(1).replaceAll("\\s+", " ").trim();
        int letters = 0; for (char ch : name.toCharArray()) if (Character.isLetter(ch)) letters++;
        if (letters < 2 || name.contains(":") || name.contains("%") || name.matches(".*\\d{3,}.*")) return null;
        String first = name.toLowerCase(Locale.US).split("[^a-z]+")[0];
        if (NOT_ASSETS.contains(first) || NOT_ASSETS.contains(name.toLowerCase(Locale.US))) return null;
        return name;
    }

    public static boolean synthetic(String name) { return name != null && SYNTHETIC.matcher(name).find(); }

    /** texts: on-screen strings with a size weight (bigger/higher/further-left text first wins). */
    public static Hit best(List<String> texts, List<Float> weights) {
        Hit best = null;
        for (int i = 0; i < texts.size(); i++) {
            String t = texts.get(i);
            if (t == null || t.length() > 60) continue;
            float w = weights.get(i);
            if (best != null && w <= best.size) continue;
            String s = match(t), pill = pillName(t);
            if (s != null) best = new Hit(s, pill != null ? pill : s, OTC.matcher(t).find(), false, w);
            else if (pill != null && !pill.endsWith("…") && !pill.endsWith("...")) best = new Hit(null, pill, OTC.matcher(pill).find(), synthetic(pill), w);
        }
        return best;
    }
    private AssetDetector() {}
}
