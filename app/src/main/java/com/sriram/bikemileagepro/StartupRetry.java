package com.sriram.bikemileagepro;

/** Elapsed realtime, independent of motion and wall-clock adjustments. */
final class StartupRetry {
    private long lastSignal;
    private long nextRetry;

    void arm(long now) {
        lastSignal = now;
        nextRetry = now + 10_000L;
    }

    void callback(long now, long measured) {
        if (measured > 0 && measured <= now && now - measured < 10_000L) lastSignal = now;
    }

    boolean due(long now, boolean enabled) {
        if (!enabled || now < nextRetry || now - lastSignal < 10_000L) return false;
        nextRetry = now + 30_000L;
        return true;
    }
}
