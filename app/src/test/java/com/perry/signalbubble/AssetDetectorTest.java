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
}
