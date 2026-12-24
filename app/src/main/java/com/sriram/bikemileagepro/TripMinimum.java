package com.sriram.bikemileagepro;

final class TripMinimum {
    private TripMinimum() {}
    static final int METRES = 50;
    static final int MOVING_SECONDS = 10;

    static boolean reached(double km, long movingMs) {
        return Double.isFinite(km) && km >= METRES / 1000.0 && movingMs >= MOVING_SECONDS * 1000L;
    }
}
