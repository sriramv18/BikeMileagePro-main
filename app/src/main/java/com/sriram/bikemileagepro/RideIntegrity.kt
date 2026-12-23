package com.sriram.bikemileagepro

internal const val COVERAGE_LIMIT_MS = 30_000L
internal val routeBreak = Double.NaN to Double.NaN

internal enum class FixStep { REJECT, ANCHOR, IDLE, MOVE, HOLD }

internal fun fixStep(dt: Long?, metres: Double, speed: Double?): FixStep {
    if (speed != null && speed !in 0.0..70.0) return FixStep.REJECT
    if (dt != null && dt <= 0) return FixStep.REJECT
    if (dt == null || dt >= COVERAGE_LIMIT_MS) return FixStep.ANCHOR
    if (!metres.isFinite() || metres > 70 * dt / 1000.0 + 5) return FixStep.REJECT
    if (speed != null && speed < 2.0 / 3.6 && metres < 20) return FixStep.IDLE
    return if (metres >= 2) FixStep.MOVE else FixStep.HOLD
}

internal fun rideQuality(km: Double, separationM: Double, interrupted: Boolean) = when {
    km <= 0 || km * 1000 + 70 < separationM -> "INVALID"
    interrupted -> "PARTIAL"
    else -> "COMPLETE"
}
