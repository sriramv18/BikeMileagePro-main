package com.sriram.bikemileagepro

import org.junit.Assert.*
import org.junit.Test

class LegAverageTest {
    @Test fun movingTimeSurvivesSavingAndExcludesIdle() {
        val stop = RideStop(1.0, 75, 12.0, 80.0, 72000L)
        assertEquals(stop, decodeRideStops(encodeRideStops(listOf(stop))).single())
        assertEquals(50.0, legAverage(1.0, null, stop.movingMs)!!, 0.001)
        assertEquals(36.0, legAverage(0.5, stop, 122000L)!!, 0.001)
        assertNull(legAverage(1.0, stop, 72000L))
    }

    @Test fun oldStopsRemainReadableWithoutInventingSpeeds() {
        val old = decodeRideStops("1.0,75,12.0,80.0").single()
        assertEquals(75L, old.seconds)
        assertNull(legAverage(1.0, null, old.movingMs))
        assertNull(legAverage(1.0, old, 122000L))
    }
}
