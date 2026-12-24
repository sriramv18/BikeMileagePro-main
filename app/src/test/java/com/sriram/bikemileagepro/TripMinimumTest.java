package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TripMinimumTest {
    @Test public void requiresDistanceAndMovement() {
        assertEquals(false, TripMinimum.reached(0, 0));
        assertEquals(false, TripMinimum.reached(0.04999, 60000));
        assertEquals(false, TripMinimum.reached(0.3, 0));
        assertEquals(false, TripMinimum.reached(0.1, 9999));
        assertEquals(false, TripMinimum.reached(Double.NaN, 20000));
        assertEquals(false, TripMinimum.reached(Double.POSITIVE_INFINITY, 20000));
        assertEquals(true, TripMinimum.reached(0.05, 10000));
        assertEquals(true, TripMinimum.reached(26.945, 2100000));
    }
}
