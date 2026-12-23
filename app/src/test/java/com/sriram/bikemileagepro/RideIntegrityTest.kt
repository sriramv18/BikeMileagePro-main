package com.sriram.bikemileagepro

import org.junit.Assert.*
import org.junit.Test

class RideIntegrityTest {
    @Test fun threeKmThenFifteenMinuteBreakThenAnotherKm() {
        var distance = 0.0
        var idle = 0L
        var moving = 0L
        fun fix(m: Double, speed: Double) {
            when (fixStep(1000, m, speed)) {
                FixStep.MOVE -> { moving += 1000; distance += m }
                FixStep.IDLE -> idle += 1000
                else -> fail("Unexpected break")
            }
        }
        repeat(300) { fix(10.0, 10.0) }
        repeat(900) { fix(3.0, 0.0) }
        repeat(100) { fix(10.0, 10.0) }
        assertEquals(4000.0, distance, 0.001)
        assertEquals(900000L, idle)
        assertEquals(1300000L, moving + idle)
    }

    @Test fun stationaryEvidenceContinuesPastReminderWithoutDistance() {
        for (minutes in listOf(2, 5, 15, 30, 60)) {
            val stationary = SustainedGpsCondition(COVERAGE_LIMIT_MS)
            var elapsed = 0L
            for (second in 0..minutes * 60) {
                val step = fixStep(1000, 3.0, 0.0)
                assertEquals(FixStep.IDLE, step)
                elapsed = stationary.update(second * 1000L, step == FixStep.IDLE)
            }
            assertEquals(minutes * 60000L, elapsed)
            assertEquals(minutes >= 30, elapsed >= STATIONARY_REMINDER_MS)
            assertEquals(FixStep.MOVE, fixStep(1000, 8.0, 8.0))
        }
    }

    @Test fun manualPausePreservesSessionAndIgnoresWallClockChanges() {
        val ride = ActiveTrip(uid = "ride", state = TripState.RUNNING, tick = 1000, distanceKm = 3.0)
        val paused = ride.pauseAt(301000)
        assertEquals(TripState.PAUSED, paused.state)
        assertEquals(300000L, paused.elapsedMillis(1201000))
        val resumed = paused.resumeAt(1201000, 1)
        assertEquals("ride", resumed.uid)
        assertEquals(3.0, resumed.distanceKm, 0.0)
        assertEquals(900000L, resumed.pausedDuration(1301000))
        assertEquals(400000L, resumed.elapsedMillis(1301000))
        assertEquals(300000L, resumed.elapsedMillis(100))
    }

    @Test fun recoveryNeverConnectsAcrossMissingCoverage() {
        assertEquals(FixStep.ANCHOR, fixStep(null, 0.0, null))
        assertEquals(FixStep.ANCHOR, fixStep(900000, 15000.0, 10.0))
        assertEquals(FixStep.REJECT, fixStep(0, 10.0, 2.0))
        assertEquals(FixStep.REJECT, fixStep(-1, 10.0, 2.0))
        assertEquals(FixStep.REJECT, fixStep(1000, 300.0, 2.0))
        assertEquals(FixStep.MOVE, fixStep(2000, 20.0, 10.0))
    }

    @Test fun impossibleEndpointsAndMissingCoverageAreFlagged() {
        assertEquals("INVALID", rideQuality(7.42, 15900.0, true))
        assertEquals("PARTIAL", rideQuality(18.0, 15900.0, true))
        assertEquals("COMPLETE", rideQuality(18.0, 15900.0, false))
    }
}
