package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class StartupFixTest {
    @Test public void restartDoesNotReuseThePreviousRideAsLive() {
        long now = 300_000_000_000L;
        long armed = now - 5_000_000_000L;
        assertEquals(StartupFix.LAST_KNOWN, StartupFix.classify(now, armed, armed - 1, 5));
        assertEquals(StartupFix.READY, StartupFix.classify(now, armed, now, 20));
        assertEquals(StartupFix.APPROXIMATE, StartupFix.classify(now, armed, now, 65));
        assertEquals(StartupFix.NONE, StartupFix.classify(now, armed, now, 101));
        assertEquals(StartupFix.NONE, StartupFix.classify(now, armed, now, Double.NaN));
        assertEquals(StartupFix.NONE, StartupFix.classify(now, armed, now + 1, 1));
        assertEquals(StartupFix.NONE, StartupFix.classify(now, armed, now - 121_000_000_000L, 1));
        assertEquals(StartupFix.LAST_KNOWN, StartupFix.classify(now, 1, now - 15_000_000_000L, 3));
    }
}
