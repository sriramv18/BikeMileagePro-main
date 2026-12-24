package com.sriram.bikemileagepro

internal const val COVERAGE_LIMIT_MS = GpsStep.GAP_MS
internal val routeBreak = Double.NaN to Double.NaN

internal typealias FixStep = GpsStep

internal fun fixStep(dt: Long?, metres: Double, speed: Double?): FixStep =
    GpsStep.decide(dt, metres, speed, metres, 5.0)

internal fun rideQuality(km: Double, separationM: Double, interrupted: Boolean) = when {
    km <= 0 || km * 1000 + 70 < separationM -> "INVALID"
    interrupted -> "PARTIAL"
    else -> "COMPLETE"
}
