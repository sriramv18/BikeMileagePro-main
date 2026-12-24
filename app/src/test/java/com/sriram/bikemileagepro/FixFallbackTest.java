package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class FixFallbackTest {
    @Test public void startupAndDropout() {
        assertEquals(true, FixFallback.eligible(120000, 100, 119900, 0, 0, 10, true));
        assertEquals(true, FixFallback.eligible(120000, 100, 120000, 117000, 117000, 20, true));
        assertEquals(false, FixFallback.eligible(120000, 100, 120000, 119800, 0, 10, true));
        assertEquals(false, FixFallback.eligible(120000, 100, 120000, 119000, 119000, 10, true));
    }
    @Test public void previewOnly() {
        assertEquals(false, FixFallback.eligible(120000, 100, 120000, 0, 0, 10, false));
        assertEquals(false, FixFallback.eligible(120000, 100, 120000, 0, 0, 21, true));
        assertEquals(false, FixFallback.eligible(120000, 100, 114000, 0, 0, 10, true));
        assertEquals(false, FixFallback.eligible(120000, 119500, 119000, 0, 0, 5, true));
        assertEquals(false, FixFallback.eligible(120000, 100, 121000, 0, 0, 5, true));
    }
}
