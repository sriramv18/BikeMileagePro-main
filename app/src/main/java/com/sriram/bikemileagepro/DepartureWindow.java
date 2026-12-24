package com.sriram.bikemileagepro;

/** Sliding GPS evidence before a trip. All times use the monotonic fix clock. */
final class DepartureWindow {
    static final long BUFFER_MS = 30_000L;

    static final class Sample {
        final long ms;
        final double accuracy, speed, step, remaining;
        Sample(long ms, double accuracy, double speed, double step, double remaining) {
            this.ms = ms;
            this.accuracy = accuracy;
            this.speed = speed;
            this.step = step;
            this.remaining = remaining;
        }
    }

    // Return the earliest supported departure, leaving parked samples out of the trip.
    static int start(Sample[] fixes) {
        int last = fixes.length - 1;
        for (int first = 0; first <= last - 4; first++) {
            long elapsed = fixes[last].ms - fixes[first].ms;
            if (elapsed < 8000) break;
            if (elapsed <= BUFFER_MS && consistent(fixes, first, last, elapsed)) return first;
        }
        return -1;
    }

    private static boolean consistent(Sample[] fixes, int first, int last, long elapsed) {
        double net = fixes[first].remaining;
        double calculated = net * 3600 / elapsed;
        if (!(net >= 10 && calculated >= 2 && calculated <= 252)) return false;
        double path = 0, worst = 0, peakStep = 0;
        int supporting = 0, progress = 0;
        boolean early = false, late = false;
        for (int i = first; i <= last; i++) {
            Sample s = fixes[i];
            if (!(s.accuracy >= 0 && s.accuracy <= 20)) return false;
            worst = Math.max(worst, s.accuracy);
            if (i == first) continue;
            long dt = s.ms - fixes[i - 1].ms;
            if (dt <= 0 || dt > 6000 || !Double.isFinite(s.step)) return false;
            path += s.step;
            peakStep = Math.max(peakStep, s.step);
            if (s.speed >= 2 && Math.abs(s.speed - calculated) <= Math.max(2, calculated * 0.65))
                supporting++;
            double advance = fixes[i - 1].remaining - s.remaining;
            if (i == first + 1 && advance < 0.25) return false;
            if (advance >= 0.25) {
                progress++;
                long age = s.ms - fixes[first].ms;
                if (age <= elapsed * 0.35) early = true;
                if (age >= elapsed * 0.75) late = true;
            }
        }
        if (!early || !late || progress < 4 || peakStep > net * 0.55) return false;
        boolean speedAgrees = supporting * 2 >= last - first;
        double minimum = speedAgrees ? Math.max(10, worst) : Math.max(15, 2 * worst);
        return net >= minimum && net >= path * (speedAgrees ? 0.70 : 0.85);
    }
}
