package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class ReplayMotionTest {
    @Test public void boundaryNoiseDoesNotSwapFrames() {
        ReplayMotion m = new ReplayMotion(32);
        m.turn(5, 0, true);
        for (int i=0; i<120; i++) {
            m.turn(i%2==0 ? 7 : 4, .016, false);
            assertEquals(0, m.index());
        }
    }

    @Test public void northCrossingAndRightTurn() {
        ReplayMotion m = new ReplayMotion(32);
        m.turn(358, 0, true);
        m.turn(3, .016, false);
        assertEquals(0, m.index());
        assertEquals(-1.14, m.rotation(), .1);
        for (int i=0; i<60; i++) m.turn(90, .016, false);
        assertEquals(8, m.index());
    }

    @Test public void gapResetsHeading() {
        ReplayGeometry g = new ReplayGeometry(new double[]{0,0,Double.NaN,0,1},new double[]{0,1,0,1,1});
        ReplayMotion m = new ReplayMotion(32);
        m.update(g, .25, 50, 0);
        assertEquals(8, m.index());
        m.update(g, .75, 50, .016);
        assertEquals(0, m.index());
    }
}