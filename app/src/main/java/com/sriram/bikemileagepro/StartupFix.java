package com.sriram.bikemileagepro;

/** Preview age is independent of departure eligibility. All times are monotonic. */
enum StartupFix {
    NONE, LAST_KNOWN, APPROXIMATE, READY;

    static StartupFix classify(long now, long armed, long sample, double accuracy) {
        if (sample <= 0 || sample > now || now - sample > 120_000_000_000L ||
                !(accuracy >= 0 && accuracy <= 100)) return NONE;
        if (sample < armed || now - sample >= 15_000_000_000L) return LAST_KNOWN;
        return accuracy <= 20 ? READY : APPROXIMATE;
    }
}
