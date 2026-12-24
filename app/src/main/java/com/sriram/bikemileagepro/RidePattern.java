package com.sriram.bikemileagepro;

/** Offline riding-pattern estimate, not a road designation. */
final class RidePattern {
    static String estimate(double km, long movingMs, long idleSeconds, String quality) {
        if ("INVALID".equals(quality) || !Double.isFinite(km) || km <= 0 || movingMs < 30000)
            return "Unclassified";
        double speed = km * 3600000.0 / movingMs;
        double idle = Math.max(0L, idleSeconds) * 1000.0;
        double stopped = idle / (idle + movingMs);
        if (speed > 200) return "Unclassified";
        if (speed <= 35 || (speed < 50 && stopped >= 0.20)) return "City";
        if (km >= 3 && speed >= 55 && stopped <= 0.12) return "Highway";
        return "Mixed";
    }
}
