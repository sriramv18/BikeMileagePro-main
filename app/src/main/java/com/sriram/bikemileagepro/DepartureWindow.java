package com.sriram.bikemileagepro;

/** Evaluate five consecutive fixes only while Ready to Ride is armed. */
final class DepartureWindow {
    static final int SIZE = 5;

    private int positionWindows;

    boolean confirmed(long durationMs, double net, double accuracy,
                             double[] steps, int movingReadings) {
        int previous = positionWindows;
        positionWindows = 0;
        if (durationMs < 3000 || durationMs > 24000 || steps.length != SIZE - 1) return false;
        double path = 0;
        int progress = 0;
        for (double step : steps) {
            path += step;
            if (step >= 1.0) progress++;
        }
        // Avoid a single position correction or back-and-forth scatter.
        if (progress < 3 || net < path * 0.8) return false;
        for (double step : steps) if (step > path * 0.65) return false;
        if (movingReadings >= 3) return net >= Math.max(5, accuracy);
        // Missing or stuck speed requires stronger positional evidence.
        if (net >= Math.max(20, accuracy * 2) && net >= durationMs * 0.0015)
            positionWindows = previous + 1;
        return positionWindows >= 3;
    }
}
