package com.sriram.bikemileagepro;

/** A fallback must not double-count a simultaneous GPS observation. Times in elapsed ms. */
final class FixFallback {
    static boolean eligible(long now, long since, long sample, long previous, long gps,
                            double accuracy, boolean fused) {
        return fused && accuracy > 0 && accuracy <= 20 &&
            sample >= since && sample <= now && now - sample <= 5000 &&
            (previous == 0 || sample - previous >= 750) &&
            (gps == 0 || sample - gps >= 3000);
    }
}
