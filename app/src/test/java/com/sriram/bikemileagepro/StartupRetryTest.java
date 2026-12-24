package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class StartupRetryTest {
    @Test public void silentStartupAndRestart() {
        StartupRetry retry = new StartupRetry();
        retry.arm(1000);
        assertEquals(false, retry.due(6000, true));
        assertEquals(true, retry.due(11000, true));
        assertEquals(false, retry.due(36000, true));
        assertEquals(true, retry.due(41000, true));
        retry.arm(42000);
        assertEquals(false, retry.due(52000, false));
        assertEquals(true, retry.due(53000, true));
        retry.arm(54000);
        retry.callback(62000, 61900);
        assertEquals(false, retry.due(64000, true));
        retry.callback(72000, 55000);
        assertEquals(true, retry.due(72000, true));
        retry.arm(73000);
        for (long t = 74000; t <= 150000; t += 1000) {
            retry.callback(t, t);
            assertEquals(false, retry.due(t, true));
        }
    }
}
