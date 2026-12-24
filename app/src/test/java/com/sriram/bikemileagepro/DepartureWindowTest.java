package com.sriram.bikemileagepro;

import org.junit.Test;

public class DepartureWindowTest {
    @Test public void parkedThenRiding() {
        DepartureWindow window = new DepartureWindow();
        for (int i = 0; i < 300; i++) {
            if (window.confirmed(4000, 3, 6, new double[]{8,7,8,7}, 0)) throw new AssertionError();
        }
        if (window.confirmed(4000, 50, 5, new double[]{1,1,1,47}, 4)) throw new AssertionError();
        if (!window.confirmed(4000, 12, 5, new double[]{3,3,3,3}, 4)) throw new AssertionError();
    }

    @Test public void speedMissingOrStuck() {
        DepartureWindow window = new DepartureWindow();
        for (int i = 1; i <= 3; i++) {
            if (window.confirmed(4000, 24, 5, new double[]{6,6,6,6}, 0) != (i == 3))
                throw new AssertionError();
        }
    }
}
