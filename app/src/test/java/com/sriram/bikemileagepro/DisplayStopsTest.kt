package com.sriram.bikemileagepro

import org.junit.Assert.*
import org.junit.Test

class DisplayStopsTest {
    @Test fun mergeBeforeFilteringAndRespectReturnVisits() {
        val a = RideStop(1.0, 8, 12.0, 80.0)
        val b = a.copy(distanceKm = 1.01, seconds = 7, latitude = 12.0001)
        val back = a.copy(distanceKm = 2.0, seconds = 20)
        val raw = listOf(a, b, back, back.copy(distanceKm = 3.0, seconds = 6))
        val shown = displayStops(raw)
        assertEquals(listOf(a.copy(seconds = 15), back), shown)
        assertEquals(6L, idleBreakdown(41, shown).otherSeconds)
        assertEquals(8L, raw.first().seconds)
    }

    @Test fun doNotChainAcrossThirtyMetres() {
        val a = RideStop(1.0, 20, 12.0, 80.0)
        val b = a.copy(latitude = 12.0002)
        val c = a.copy(latitude = 12.0004)
        assertEquals(listOf(a.copy(seconds = 40), c), displayStops(listOf(a, b, c)))
    }
}
