package com.sriram.bikemileagepro;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class GpsStepTest {
    @Test public void commuteWithStops() {
        for (Double speed : new Double[]{null, 0.0, Double.NaN, 90.0, 5.0}) {
            double position = 0, plotted = 0, total = 0;
            for (int i = 0; i < 5000; i++) {
                position += 5;
                double net = position - plotted;
                if (GpsStep.decide(1000L, 5, speed, net, 8) == GpsStep.MOVE) {
                    total += net;
                    plotted = position;
                }
                if (i == 2499) {
                    for (int j = 0; j < 900; j++)
                        assertEquals(GpsStep.IDLE, GpsStep.decide(1000L, 4, null, 2, 8));
                }
            }
            assertEquals(25000.0, total, 0.001);
        }
    }

    @Test public void recovery() {
        assertEquals(GpsStep.ANCHOR, GpsStep.decide(null, 0, null, 0, 5));
        assertEquals(GpsStep.REJECT, GpsStep.decide(-1L, 0, null, 0, 5));
        assertEquals(GpsStep.REJECT, GpsStep.decide(0L, 0, null, 0, 5));
        assertEquals(GpsStep.REJECT, GpsStep.decide(1000L, 300, null, 300, 5));
        assertEquals(GpsStep.ANCHOR, GpsStep.decide(30000L, 300, null, 300, 5));
        assertEquals(GpsStep.MOVE, GpsStep.decide(1000L, 10, null, 10, 5));
        assertEquals(GpsStep.IDLE, GpsStep.decide(1000L, 10, null, 10, 30));
        assertEquals(GpsStep.MOVE, GpsStep.decide(1000L, 10, null, 30, 30));
        assertEquals(GpsStep.HOLD, GpsStep.decide(1000L, 1, 1.0, 1, 5));
    }
}
