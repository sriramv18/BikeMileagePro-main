package com.sriram.bikemileagepro;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReplayTrackTest {
    @Test public void gapDoesNotAddDistance() {
        ReplayTrack t = new ReplayTrack(new double[]{0,0,Double.NaN,0,0}, new double[]{0,.001,0,.5,.501});
        assertEquals(222.64, t.total, .01);
        assertEquals(false, t.connected[2]);
        assertEquals(3, t.next(t.distance[1]));
        assertEquals(4, t.next(t.total));
    }
    @Test public void noReplayForIsolatedPoints() {
        assertEquals(0, new ReplayTrack(new double[]{1,Double.NaN,2},new double[]{1,0,2}).total, 0);
    }
}