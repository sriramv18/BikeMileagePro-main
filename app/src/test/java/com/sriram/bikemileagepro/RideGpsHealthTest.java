package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static com.sriram.bikemileagepro.RideGpsHealth.State.*;

public class RideGpsHealthTest {
    @Test public void silentListenerRetriesWithoutRestartingTrip() {
        RideGpsHealth h = new RideGpsHealth();
        h.start(0);
        assertEquals(LIVE, h.state(14999, true, true));
        assertEquals(SILENT, h.state(15000, true, true));
        assertEquals(false, h.retry(15000, SILENT));
        assertEquals(true, h.retry(20000, SILENT));
        assertEquals(false, h.retry(79000, SILENT));
        assertEquals(true, h.retry(80000, SILENT));
        h.accept(81000, 81000);
        assertEquals(LIVE, h.state(81001, true, true));
        for (long t = 82000; t < 180000; t += 1000) {
            h.accept(t, t);
            assertEquals(LIVE, h.state(t, true, true));
        }
    }

    @Test public void rejectedBatchedAndDisabledAreDistinct() {
        RideGpsHealth h = new RideGpsHealth();
        h.start(1000);
        h.callback(21000);
        assertEquals(REJECTED, h.state(21000, true, true));
        assertEquals(false, h.retry(21000, REJECTED));
        h.accept(22000, 2000);
        assertEquals(DELAYED, h.state(22000, true, true));
        assertEquals(false, h.retry(22000, DELAYED));
        h.accept(23000, 22900);
        assertEquals(LIVE, h.state(23000, true, true));
        assertEquals(OFF, h.state(24000, true, false));
        assertEquals(PERMISSION, h.state(25000, false, false));
        assertEquals(false, h.retry(25000, PERMISSION));
        assertEquals(true, h.retry(26000, h.state(26000, true, true)));
        assertEquals(SILENT, h.state(26500, true, true));
        h.start(27000);
        assertEquals(LIVE, h.state(27000, true, true));
    }
}
