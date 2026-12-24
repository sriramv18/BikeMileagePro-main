package com.sriram.bikemileagepro;

/** Stateless projection: opening the screen repeatedly cannot consume fuel. */
final class TankMath {
    static boolean positive(double v) { return Double.isFinite(v) && v > 0; }

    static double rate(double km, double litres) {
        double result = km / litres;
        return positive(km) && positive(litres) && positive(result) ? result : 0;
    }

    static double consumption(double km, double entered, double kmPerL) {
        if (positive(entered)) return entered;
        return rate(km, kmPerL);
    }

    static double level(double capacity, double before, double delta, boolean full) {
        if (!positive(capacity) || !Double.isFinite(before) || !Double.isFinite(delta))
            throw new IllegalArgumentException("Invalid tank reading");
        return full ? capacity : Math.max(0, Math.min(capacity, before + delta));
    }

    static double range(double remaining, double kmPerL) {
        return positive(remaining) && positive(kmPerL) ? remaining * kmPerL : 0;
    }
}
