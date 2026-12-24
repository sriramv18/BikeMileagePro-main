package com.sriram.bikemileagepro

internal const val GPS_START_SPEED_KMH = 3.5
internal const val GPS_START_CONFIRM_MS = 3_000L
internal const val GPS_START_DISTANCE_METERS = 3f

internal const val STATIONARY_REMINDER_MS = 1_800_000L

internal fun isGpsDepartureSpeed(speedKmh: Double): Boolean = speedKmh in GPS_START_SPEED_KMH..252.0

internal fun gpsDepartureConfirmed(elapsedMs: Long, displacementMeters: Float): Boolean =
    elapsedMs >= GPS_START_CONFIRM_MS && displacementMeters >= GPS_START_DISTANCE_METERS

/** Measures uninterrupted evidence from fresh fixes using the elapsed realtime clock. */
internal class SustainedGpsCondition(private val maxGapMillis: Long) {
    private var firstFix: Long? = null
    private var lastFix: Long? = null

    fun update(fixMillis: Long, matches: Boolean): Long {
        val previous = lastFix
        if (!matches) {
            reset()
            return 0L
        }
        if (previous != null && fixMillis <= previous) return 0L
        if (previous == null || fixMillis - previous > maxGapMillis) firstFix = fixMillis
        lastFix = fixMillis
        return fixMillis - (firstFix ?: fixMillis)
    }

    fun reset() {
        firstFix = null
        lastFix = null
    }
}

data class RideStop(val distanceKm: Double, val seconds: Long, val latitude: Double, val longitude: Double, val movingMs: Long? = null)

internal fun encodeRideStops(stops: List<RideStop>): String = stops.joinToString(";") {
    "${it.distanceKm},${it.seconds},${it.latitude},${it.longitude}" + (it.movingMs?.let { ms -> ",$ms" } ?: "")
}

internal fun decodeRideStops(encoded: String): List<RideStop> = encoded.split(';').mapNotNull { row ->
    val fields = row.split(',')
    if (fields.size !in 4..5) return@mapNotNull null
    val distance = fields[0].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return@mapNotNull null
    val seconds = fields[1].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
    val latitude = fields[2].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
    val longitude = fields[3].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
    RideStop(distance, seconds, latitude, longitude, fields.getOrNull(4)?.toLongOrNull()?.takeIf { it >= 0 })
}

internal data class IdleBreakdown(val totalSeconds: Long, val otherSeconds: Long)

internal fun idleBreakdown(totalSeconds: Long?, stops: List<RideStop>): IdleBreakdown {
    val mappedSeconds = stops.sumOf { it.seconds }
    val total = maxOf(totalSeconds ?: 0L, mappedSeconds)
    return IdleBreakdown(total, total - mappedSeconds)
}

internal fun shouldAutoStopRide(enabled: Boolean, remainingMs: Long?, stationaryMs: Long,
    thresholdMs: Long, armed: Boolean): Boolean =
    enabled && remainingMs == 0L && stationaryMs >= thresholdMs && armed

internal fun legAverage(km: Double, previous: RideStop?, endMovingMs: Long?): Double? {
    val start = if (previous == null) 0L else previous.movingMs ?: return null
    val duration = (endMovingMs ?: return null) - start
    if (duration <= 0 || km <= 0) return null
    return (km * 3_600_000.0 / duration).takeIf { it in 0.0..252.0 }
}
