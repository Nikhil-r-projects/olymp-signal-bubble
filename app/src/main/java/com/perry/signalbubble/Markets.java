package com.perry.signalbubble;

import java.util.LinkedHashMap;
import java.util.Map;

/** Which markets get calls. tested = fade rule tested out-of-sample (~58%); untested = same class, not in backtest;
 *  study = no tested edge, always NO TRADE. */
public final class Markets {
    public static final Map<String, String> STATUS = new LinkedHashMap<>();
    static {
        for (String s : new String[]{"EUR/USD", "GBP/USD", "USD/JPY", "XAU/USD"}) STATUS.put(s, "tested");
        for (String s : new String[]{"AUD/USD", "USD/CAD", "USD/CHF", "NZD/USD", "EUR/JPY", "GBP/JPY", "EUR/GBP", "AUD/JPY", "EUR/CHF"}) STATUS.put(s, "untested");
        STATUS.put("BTC/USD", "study");
    }
    public static String[] symbols() { return STATUS.keySet().toArray(new String[0]); }
    public static String label(String s) {
        if (s.equals("XAU/USD")) return "Gold (XAU/USD)";
        if (s.equals("BTC/USD")) return "Bitcoin (BTC/USD)";
        return s;
    }
    public static String note(String status) {
        switch (status) {
            case "tested": return "Tested market: ~58% on 670 unseen signals.";
            case "untested": return "Untested pair: same rule, but this pair wasn't in the backtest. Treat results as unknown until your log shows them.";
            default: return "Study only: no tested edge here.";
        }
    }
    private Markets() {}
}
