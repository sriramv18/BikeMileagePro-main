package com.sriram.bikemileagepro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsRideDetectionTest {
    @Test fun simulated27KmWithTwoStops() {
        fun simulate(enabled: Boolean): Pair<Double, Boolean> {
            val stationary = SustainedGpsCondition(10_000L)
            var time = 0L
            var distance = 0.0
            var stopped = false
            fun move(seconds: Int) {
                repeat(seconds) {
                    if (!stopped) {
                        time += 1000
                        stationary.reset()
                        if (fixStep(1000, 10.0, 10.0) == FixStep.MOVE) distance += 10
                    }
                }
            }
            fun idle(seconds: Int) {
                repeat(seconds + 1) {
                    if (!stopped) {
                        time += 1000
                        val elapsed = stationary.update(time, fixStep(1000, 0.0, 0.0) == FixStep.IDLE)
                        val remaining = if (enabled) (600_000L - elapsed).coerceAtLeast(0L) else null
                        stopped = shouldAutoStopRide(enabled, remaining, elapsed, 600_000L, true)
                    }
                }
            }
            move(700)
            idle(60)
            move(800)
            idle(720)
            move(1200)
            return distance to stopped
        }
        assertEquals(15000.0 to true, simulate(true))
        assertEquals(27000.0 to false, simulate(false))
    }

    @Test fun movementRequiresConsecutiveFixes() {
        val movement = SustainedGpsCondition(12_000L)
        assertEquals(0L, movement.update(0L, true))
        assertEquals(5_000L, movement.update(5_000L, true))
        assertEquals(10_000L, movement.update(10_000L, true))
        assertEquals(0L, movement.update(15_000L, false))
        assertEquals(0L, movement.update(20_000L, true))
    }

    @Test fun lowSpeedDepartureRequiresTimeAndDisplacement() {
        assertFalse(isGpsDepartureSpeed(3.0))
        assertTrue(isGpsDepartureSpeed(3.5))
        assertTrue(isGpsDepartureSpeed(4.0))
        assertFalse(gpsDepartureConfirmed(2_999L, 30f))
        assertFalse(gpsDepartureConfirmed(3_000L, 2.9f))
        assertTrue(gpsDepartureConfirmed(3_000L, 3f))
    }

    @Test fun signalGapDoesNotCountAsStationaryTime() {
        val stop = SustainedGpsCondition(15_000L)
        stop.update(0L, true)
        assertEquals(10_000L, stop.update(10_000L, true))
        assertEquals(0L, stop.update(STATIONARY_REMINDER_MS, true))
        assertEquals(5_000L, stop.update(STATIONARY_REMINDER_MS + 5_000L, true))
    }

    @Test fun keepRecordingRestartsTheFullTimer() {
        val stop = SustainedGpsCondition(15_000L)
        for (fix in 0L..STATIONARY_REMINDER_MS step 10_000L) {
            assertEquals(fix, stop.update(fix, true))
        }
        stop.reset()
        assertEquals(0L, stop.update(STATIONARY_REMINDER_MS + 10_000L, true))
    }
    @Test fun confirmedStopsSurviveSavingAndLoading() {
        val stops = listOf(RideStop(2.5, 180, 13.01, 80.25), RideStop(4.0, 300, 13.02, 80.26))
        assertEquals(stops, decodeRideStops(encodeRideStops(stops)))
        assertEquals(emptyList<RideStop>(), decodeRideStops(""))
    }

    @Test fun idleBreakdownIncludesIdleWithoutARecordedStopLocation() {
        val shown = listOf(RideStop(1.4, 54, 13.0, 80.2), RideStop(1.42, 33, 13.0, 80.2))
        assertEquals(IdleBreakdown(178, 91), idleBreakdown(178, shown))
        assertEquals(IdleBreakdown(178, 178), idleBreakdown(178, emptyList()))
        assertEquals(IdleBreakdown(87, 0), idleBreakdown(80, shown))
    }
}
