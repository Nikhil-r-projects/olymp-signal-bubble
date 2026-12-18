package com.perry.signalbubble;

import java.util.LinkedHashMap;
import java.util.Map;

/** Which markets get calls (backtest v3, Sep-Dec 2026 weekday 5-min candles).
 *  tested = rule held up on this pair; dropped = pair lost money in testing, always NO TRADE;
 *  study = no tested edge, always NO TRADE. */
public final class Markets {
    public static final Map<String, String> STATUS = new LinkedHashMap<>();
    static {
        for (String s : new String[]{"EUR/USD", "GBP/USD", "USD/JPY", "XAU/USD", "USD/CHF", "EUR/JPY", "GBP/JPY", "EUR/GBP", "AUD/JPY"}) STATUS.put(s, "tested");
        for (String s : new String[]{"AUD/USD", "USD/CAD", "NZD/USD", "EUR/CHF"}) STATUS.put(s, "dropped");
        STATUS.put("BTC/USD", "study");
    }
    public static String[] symbols() { return STATUS.keySet().toArray(new String[0]); }
    public static boolean tradable(String s) { return "tested".equals(STATUS.get(s)); }
    public static String label(String s) {
        if (s.equals("XAU/USD")) return "Gold (XAU/USD)";
        if (s.equals("BTC/USD")) return "Bitcoin (BTC/USD)";
        return s;
    }
    public static String note(String status) {
        switch (status) {
            case "tested": return "Tested market: ~59% on 418 weekday signals (Sep-Dec 2026), if entered within 60 seconds.";
            case "dropped": return "Skipped pair: the rule lost on this pair in testing, so it never gives calls here.";
            default: return "Study only: no tested edge here.";
        }
    }
    /** Why a non-tradable market gets NO TRADE. */
    public static String skipReason(String symbol) {
        if ("study".equals(STATUS.get(symbol))) return "Bitcoin tested unstable (30-62% by period), so no calls.";
        return symbol + " was below 52% in testing (below Olymp break-even), so this pair is skipped. Use EUR/USD, GBP/USD, USD/JPY, gold, USD/CHF, EUR/JPY, GBP/JPY, EUR/GBP or AUD/JPY.";
    }
    private Markets() {}
}
