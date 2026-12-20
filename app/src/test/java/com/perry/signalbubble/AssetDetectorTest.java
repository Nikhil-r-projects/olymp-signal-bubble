package com.perry.signalbubble;

import static org.junit.Assert.*;
import java.util.Arrays;
import org.junit.Test;

public class AssetDetectorTest {
    @Test public void readsPairsAndNames() {
        assertEquals("EUR/USD", AssetDetector.match("EUR/USD"));
        assertEquals("GBP/JPY", AssetDetector.match("GBP / JPY 82%"));
        assertEquals("XAU/USD", AssetDetector.match("Gold"));
        assertNull(AssetDetector.match("Apple"));
        assertNull(AssetDetector.match("ABC/DEF"));
    }
    @Test public void picksTheBiggestAndFlagsOtc() {
        AssetDetector.Hit h = AssetDetector.best(Arrays.asList("GBP/USD 82%", "EUR/USD OTC", "Up"), Arrays.asList(20f, 60f, 40f));
        assertEquals("EUR/USD", h.symbol);
        assertTrue(h.otc);
    }

    @Test public void readsOlympPhonePills() {
        assertEquals("EUR/USD", AssetDetector.match("Eur/Usd"));
        assertEquals("USD/JPY", AssetDetector.match("USDJPY 82%"));
        assertEquals("EUR/USD", AssetDetector.match("Euro / US Dollar"));
        assertEquals("GBP/JPY", AssetDetector.match("British Pound vs Japanese Yen"));
        assertNull(AssetDetector.match("Europe Composite Index"));
        assertNull(AssetDetector.match("Fixed Time"));
        assertEquals("AI Global Index", AssetDetector.pillName("AI Global Index 85%"));
        assertNull(AssetDetector.pillName("46%"));
        assertNull(AssetDetector.pillName("Payout 85%"));
        assertNull(AssetDetector.pillName("AI Global Index 85% AN 80%"));
    }
    @Test public void flagsOlympIndicesAsSynthetic() {
        AssetDetector.Hit h = AssetDetector.best(Arrays.asList("46%", "AI Global Index 85%", "AI Global Index", "Up", "Potential profit: Ð59.50"),
                Arrays.asList(30f, 80f, 40f, 90f, 30f));
        assertNotNull(h); assertNull(h.symbol); assertEquals("AI Global Index", h.name); assertTrue(h.synthetic);
    }
    @Test public void pillSplitAcrossViewsAndLeftmostWins() {
        // the joined text of a pill made of two views, and a second pill further right (same height, lower weight)
        AssetDetector.Hit h = AssetDetector.best(Arrays.asList("EUR/USD 82%", "Europe Composite Index 80%"), Arrays.asList(80.0001f, 80f));
        assertEquals("EUR/USD", h.symbol);
        AssetDetector.Hit cut = AssetDetector.best(Arrays.asList("Eur… 82%"), Arrays.asList(80f));
        assertNull(cut);
    }
}
