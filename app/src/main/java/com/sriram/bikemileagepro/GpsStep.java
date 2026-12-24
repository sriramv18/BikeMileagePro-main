package com.sriram.bikemileagepro;

/** Compare consecutive fixes for jumps, but accumulate movement from the last plotted point. */
public enum GpsStep {
    REJECT, ANCHOR, IDLE, MOVE, HOLD;

    public static final long GAP_MS = 30_000L;

    public static GpsStep decide(Long dt, double step, Double speed, double net, double accuracy) {
        if (dt == null) return ANCHOR;
        if (dt <= 0) return REJECT;
        if (dt >= GAP_MS) return ANCHOR;
        if (!Double.isFinite(step) || step < 0 || step > 70.0 * dt / 1000 + 5 ||
                !Double.isFinite(net) || net < 0) return REJECT;

        boolean moving = speed != null && speed >= 2.0 / 3.6 && speed <= 70;
        double radius = moving ? Math.max(2, accuracy * 0.25) : Math.max(6, accuracy);
        if (net >= radius) return MOVE;
        return moving ? HOLD : IDLE;
    }
}
