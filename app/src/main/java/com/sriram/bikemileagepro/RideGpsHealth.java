package com.sriram.bikemileagepro;

/** Main-thread only. Use elapsed realtime for delivery and fix age, never distance or speed. */
final class RideGpsHealth {
    enum State { LIVE, SILENT, DELAYED, REJECTED, OFF, PERMISSION }
    private static final long STALE = 15_000L;
    private long received, accepted, measured, nextRetry;
    private boolean disabled;

    void start(long now) {
        received = accepted = measured = now;
        nextRetry = now + 20_000L;
        disabled = false;
    }

    void callback(long now) { received = now; }

    void accept(long now, long fixMs) {
        received = accepted = now;
        measured = Math.min(now, fixMs);
        if (now - measured < STALE) {
            nextRetry = now + 20_000L;
            disabled = false;
        }
    }

    State state(long now, boolean permission, boolean enabled) {
        if (!permission || !enabled) {
            disabled = true;
            received = accepted = measured = now - STALE;
            return permission ? State.OFF : State.PERMISSION;
        }
        if (disabled || now - received >= STALE) return State.SILENT;
        if (now - accepted >= STALE) return State.REJECTED;
        return now - measured >= STALE ? State.DELAYED : State.LIVE;
    }

    boolean retry(long now, State state) {
        if (state != State.SILENT || (!disabled && (now < nextRetry || now - received < 20_000L)))
            return false;
        disabled = false;
        nextRetry = now + 60_000L;
        return true;
    }
}
