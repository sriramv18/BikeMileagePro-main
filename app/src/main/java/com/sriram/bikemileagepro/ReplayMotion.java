package com.sriram.bikemileagepro;

/** Presentation only. No changes to the stored GPS path or distance. */
final class ReplayMotion {
    private double angle = Double.NaN;
    private int frame;
    private int previous = -1;
    private final int count;
    private final double step;

    ReplayMotion(int count) {
        this.count = count;
        step = 360.0 / count;
    }

    void update(ReplayGeometry geometry, double fraction, double tilt, double seconds) {
        ReplayTrack path = geometry.track;
        int current = path.next(fraction * path.total) - 1;
        boolean reset = previous < 0 || current < previous;
        for (int i = previous + 1; !reset && i <= current; i++) reset = !path.connected[i];
        previous = current;
        double bearing = Math.toRadians(geometry.heading(fraction));
        double target = Math.toDegrees(Math.atan2(Math.sin(bearing),
                Math.cos(bearing) * Math.cos(Math.toRadians(tilt))));
        turn(target, seconds, reset);
    }

    void turn(double target, double seconds, boolean reset) {
        if (count == 1) { angle = 0; return; }
        if (reset || !Double.isFinite(angle)) {
            angle = target;
            frame = (int)Math.round(angle / step);
            return;
        }
        double delta = Math.IEEEremainder(target - angle, 360);
        double dt = Math.max(0, Math.min(.1, seconds));
        if (Math.abs(delta) > 1.5) {
            angle += Math.copySign(Math.min(360 * dt, Math.abs(delta) * (1 - Math.exp(-dt / .085))), delta);
        }
        // Extra margin prevents alternating frames at a rounding boundary.
        if (Math.abs(angle - frame * step) > step * .72) frame = (int)Math.round(angle / step);
    }

    int index() { return Math.floorMod(frame, count); }
    float rotation() { return (float)(angle - frame * step); }
}
