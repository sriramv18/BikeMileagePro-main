package com.sriram.bikemileagepro;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TankMathTest {
    @Test public void consumptionAndRange() {
        assertEquals(1.5, TankMath.consumption(60, 0, 40), 1e-8);
        assertEquals(2, TankMath.consumption(60, 2, 40), 1e-8);
        assertEquals(0, TankMath.rate(60, Double.NaN), 1e-8);
        assertEquals(0, TankMath.rate(60, 0), 1e-8);
        assertEquals(240, TankMath.range(6, 40), 1e-8);
    }
    @Test public void balanceLimits() {
        assertEquals(0, TankMath.level(15, 1, -2, false), 1e-8);
        assertEquals(15, TankMath.level(15, 14, 3, false), 1e-8);
        assertEquals(15, TankMath.level(15, 4, 7, true), 1e-8);
        assertEquals(11, TankMath.level(15, 4, 7, false), 1e-8);
    }
}
