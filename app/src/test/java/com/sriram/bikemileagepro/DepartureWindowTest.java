package com.sriram.bikemileagepro;

import org.junit.Test;

public class DepartureWindowTest {
    private DepartureWindow.Sample[] ride(double kmh, double reported, int seconds, int parked) {
        DepartureWindow.Sample[] fixes = new DepartureWindow.Sample[seconds + parked + 1];
        for (int i = 0; i < fixes.length; i++) {
            double step = i <= parked ? 0 : kmh / 3.6;
            double remaining = (seconds - Math.max(0, i - parked)) * kmh / 3.6;
            fixes[i] = new DepartureWindow.Sample(i * 1000L, 5, i <= parked ? 0 : reported, step, remaining);
        }
        return fixes;
    }

    private void check(int expected, DepartureWindow.Sample[] fixes) {
        int actual = DepartureWindow.start(fixes);
        if (actual != expected) throw new AssertionError(expected + " vs " + actual);
    }

    @Test public void parkedThenRiding() {
        check(-1, ride(0, 0, 30, 0));
        check(-1, ride(5, 5, 7, 0));
        check(-1, ride(3, 3, 10, 0));
        check(0, ride(3, 3, 15, 0));
        check(0, ride(5, 5, 8, 0));
        check(12, ride(3, 3, 15, 12));
        check(0, ride(40, 40, 8, 0));
        DepartureWindow.Sample[] jump = ride(0, 0, 12, 0);
        jump[0] = new DepartureWindow.Sample(0, 5, 0, 0, 30);
        jump[1] = new DepartureWindow.Sample(1000, 5, 0, 30, 0);
        check(-1, jump);
        DepartureWindow.Sample[] weak = ride(5, 5, 8, 0);
        weak[3] = new DepartureWindow.Sample(3000, 25, 5, 1, 7);
        check(-1, weak);
        DepartureWindow.Sample[] drift = ride(0, 0, 30, 0);
        for (int i = 0; i <= 30; i++)
            drift[i] = new DepartureWindow.Sample(i * 1000L, 8, 0, 18, i % 2 == 0 ? 0 : 18);
        check(-1, drift);
    }

    @Test public void speedMissingOrStuck() {
        check(0, ride(3, Double.NaN, 20, 0));
        check(0, ride(3, 0, 20, 0));
        check(-1, ride(3, Double.NaN, 13, 0));
    }
}
