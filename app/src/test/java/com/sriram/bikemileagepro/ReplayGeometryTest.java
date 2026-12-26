package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReplayGeometryTest {
    @Test public void skipGapAndPreserveEndpoints() {
        ReplayGeometry g = new ReplayGeometry(new double[]{0,0,Double.NaN,0,0}, new double[]{0,1,0,5,6});
        assertEquals(0, g.position(0)[1], .001);
        assertEquals(.5, g.position(.25)[1], .001);
        assertEquals(5.5, g.position(.75)[1], .001);
        assertEquals(6, g.position(1)[1], .001);
        assertEquals("{\"type\":\"MultiLineString\",\"coordinates\":[[[0.0,0.0],[1.0,0.0]],[[5.0,0.0],[6.0,0.0]]]}",g.lines(1,false));
    }

    @Test public void emptyAndDuplicatePoints() {
        ReplayGeometry empty = new ReplayGeometry(new double[]{Double.NaN},new double[]{0});
        assertEquals(0,empty.track.count);
        ReplayGeometry g = new ReplayGeometry(new double[]{1,1,1}, new double[]{179,179,-179});
        assertEquals(180,Math.abs(g.position(.5)[1]),.001);
        assertEquals(179,g.position(0)[1],.001);
    }
}
