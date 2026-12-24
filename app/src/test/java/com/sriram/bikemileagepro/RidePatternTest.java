package com.sriram.bikemileagepro;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class RidePatternTest {
    @Test public void estimates() {
        assertEquals("City", RidePattern.estimate(5,600000,0,"COMPLETE"));
        assertEquals("Highway", RidePattern.estimate(10,600000,20,"COMPLETE"));
        assertEquals("Mixed", RidePattern.estimate(10,600000,180,"COMPLETE"));
        assertEquals("City", RidePattern.estimate(7,600000,180,"COMPLETE"));
        assertEquals("Unclassified", RidePattern.estimate(5,0,0,"LEGACY"));
        assertEquals("Unclassified", RidePattern.estimate(5,600000,0,"INVALID"));
    }
}
