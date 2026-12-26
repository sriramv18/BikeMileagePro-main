package com.sriram.bikemileagepro;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class MarkerHeadingTest {
    @Test public void directionsAndGaps() {
        ReplayGeometry t = new ReplayGeometry(new double[]{0,0,Double.NaN,2,1,1},new double[]{0,1,0,7,7,7});
        assertEquals(90,t.heading(0),.01);
        assertEquals(90,t.heading(.499999),.01);
        assertEquals(180,t.heading(.500001),.01);
        assertEquals(180,t.heading(1),.01);
        assertEquals(270,new ReplayGeometry(new double[]{0,0},new double[]{1,0}).heading(.5),.01);
        assertEquals(0,new ReplayGeometry(new double[]{0,1},new double[]{1,1}).heading(1),.01);
        assertEquals(0,new ReplayGeometry(new double[]{0},new double[]{1}).heading(1),.01);
    }
}
