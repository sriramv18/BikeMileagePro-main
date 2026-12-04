package com.sriram.bikemileagepro

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

internal const val WEEK_START_PREF = "week_start"

internal enum class WeekStart(val label: String, val day: DayOfWeek) {
    MONDAY("Monday", DayOfWeek.MONDAY),
    SUNDAY("Sunday", DayOfWeek.SUNDAY);

    companion object {
        fun fromPreference(name: String?): WeekStart = entries.firstOrNull { it.name == name } ?: MONDAY
    }
}

internal data class RideWeek(val start: LocalDate) {
    val previousStart: LocalDate get() = start.minusWeeks(1)
    val nextStart: LocalDate get() = start.plusWeeks(1)

    companion object {
        fun containing(date: LocalDate, weekStart: WeekStart): RideWeek =
            RideWeek(date.with(TemporalAdjusters.previousOrSame(weekStart.day)))
    }
}

internal data class WeekTotals(
    val count: Int = 0,
    val km: Double = 0.0,
    val seconds: Long = 0,
    val climbMeters: Double? = null
)

internal data class WeeklyRides(val current: WeekTotals = WeekTotals(), val previous: WeekTotals = WeekTotals())

/** Accepts a confirmed GPS interval from one uninterrupted ride segment. */
internal fun confirmedIdleMillis(elapsedMillis: Long, movedMeters: Double, speedKmh: Double?): Long {
    if (elapsedMillis <= 0 || !movedMeters.isFinite() || movedMeters < 0.0) return 0
    val elapsedSeconds = elapsedMillis / 1000.0
    val speed = speedKmh?.takeIf { it.isFinite() && it >= 0.0 } ?: (movedMeters / elapsedSeconds * 3.6)
    val stationary = speed < 2.0 || (elapsedMillis > 15_000 && movedMeters < 30.0)
    return if (stationary) elapsedMillis.coerceAtMost(600_000) else 0
}

internal enum class ElevationSource { PRESSURE, GPS }

internal data class ElevationChange(val ascentMeters: Double, val descentMeters: Double)

/** Filter one offset-consistent segment at a time. The active trip owns the persisted totals. */
internal class ElevationTracker {
    private val window = ArrayDeque<Double>()
    private var source: ElevationSource? = null
    private var anchor: Double? = null

    fun resetSegment() {
        source = null
        anchor = null
        window.clear()
    }

    fun add(meters: Double, sampleSource: ElevationSource): ElevationChange? {
        if (!meters.isFinite()) return null
        // Pressure and GPS estimate different absolute heights even at the same position.
        if (sampleSource != source) {
            resetSegment()
            source = sampleSource
        }
        if (window.size == 5) window.removeFirst()
        window.addLast(meters)
        val smoothed = window.average()
        val previous = anchor
        if (previous == null) {
            anchor = smoothed
            return null
        }

        val change = smoothed - previous
        return when {
            change >= 3.0 -> {
                anchor = smoothed
                ElevationChange(change, 0.0)
            }
            change <= -3.0 -> {
                anchor = smoothed
                ElevationChange(0.0, -change)
            }
            else -> ElevationChange(0.0, 0.0)
        }
    }
}

/** Earlier versions formatted ISO timestamps using the device's preferred decimal digits. */
internal fun asciiTripDate(date: String): String = buildString(date.length) {
    date.forEach { char ->
        val digit = Character.digit(char, 10)
        append(if (digit == -1) char else '0' + digit)
    }
}
