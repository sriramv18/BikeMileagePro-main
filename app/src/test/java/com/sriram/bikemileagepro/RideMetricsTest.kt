package com.sriram.bikemileagepro

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideMetricsTest {
    @Test fun mondayAndSundayWeeksUseExclusiveNextBoundary() {
        val sunday = LocalDate.of(2026, 12, 6)
        val mondayWeek = RideWeek.containing(sunday, WeekStart.MONDAY)
        assertEquals(LocalDate.of(2026, 11, 30), mondayWeek.start)
        assertEquals(LocalDate.of(2026, 11, 23), mondayWeek.previousStart)
        assertEquals(LocalDate.of(2026, 12, 7), mondayWeek.nextStart)
        assertEquals(sunday, RideWeek.containing(sunday, WeekStart.SUNDAY).start)
        assertEquals(WeekStart.MONDAY, WeekStart.fromPreference(null))
    }

    @Test fun legacyNumericDatesNormalizeWithoutChangingTheirTime() {
        assertEquals("2026-12-04 10:30", asciiTripDate("٢٠٢٦-١٢-٠٤ ١٠:٣٠"))
        assertEquals("2026-12-04", asciiTripDate("2026-12-04"))
    }

    @Test fun idleUsesSpeedOrSmallMovementAfterGapAndCapsOutages() {
        assertEquals(5000L, confirmedIdleMillis(5000, 1.0, 0.0))
        assertEquals(17000L, confirmedIdleMillis(17000, 20.0, 5.0))
        assertEquals(600000L, confirmedIdleMillis(900000, 1.0, 0.0))
        assertEquals(0L, confirmedIdleMillis(15000, 20.0, 5.0))
        assertEquals(0L, confirmedIdleMillis(17000, 30.0, 5.0))
        assertEquals(0L, confirmedIdleMillis(5000, 30.0, null))
        assertEquals(0L, confirmedIdleMillis(0, 0.0, 0.0))
    }

    @Test fun flatElevationNoiseAddsNeitherAscentNorDescent() {
        val tracker = ElevationTracker()
        val changes = List(30) { index ->
            tracker.add(100.0 + listOf(0.0, 1.0, -1.0)[index % 3], ElevationSource.GPS)
        }.filterNotNull()
        assertEquals(0.0, changes.sumOf { it.ascentMeters }, 0.001)
        assertEquals(0.0, changes.sumOf { it.descentMeters }, 0.001)
    }

    @Test fun steadyFiftyMeterClimbAndDescentSurviveFiltering() {
        val tracker = ElevationTracker()
        val climbAndDescent = (0..25).map { it * 2.0 } + List(5) { 50.0 } +
            (24 downTo 0).map { it * 2.0 } + List(5) { 0.0 }
        val changes = climbAndDescent.mapNotNull { tracker.add(it, ElevationSource.PRESSURE) }
        assertEquals(50.0, changes.sumOf { it.ascentMeters }, 3.0)
        assertEquals(50.0, changes.sumOf { it.descentMeters }, 3.0)
    }

    @Test fun changingSourceOrResumingStartsNewElevationBaseline() {
        val tracker = ElevationTracker()
        tracker.add(20.0, ElevationSource.PRESSURE)
        assertNull(tracker.add(120.0, ElevationSource.GPS))
        assertEquals(ElevationChange(0.0, 0.0), tracker.add(120.0, ElevationSource.GPS))
        tracker.resetSegment()
        assertNull(tracker.add(350.0, ElevationSource.GPS))
    }
}
