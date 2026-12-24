package com.sriram.bikemileagepro

import org.junit.Assert.*
import org.junit.Test

class VirtualTankTest {
    private val profile = TankProfile(15.0, 40.0, 100.0, 2.0, false)
    private val start = TankEvent("2026-12-01 08:00", 1, 0, 5.0)
    private fun ride(id: Long, km: Double, used: Double? = null) =
        TripRecord(id, "ride$id", 1, "2026-12-01 10:00", km, 65.0, 60,
            null, null, null, null, "", "", "", used, quality = "COMPLETE")

    @Test fun weightedChartAndMeasuredOverride() {
        val rides = listOf(ride(1, 60.0, 3.0), ride(2, 40.0))
        val state = projectTank(profile, listOf(start), rides, emptyList(), emptyList())
        assertEquals("Actual", state.mileage[1L]?.source)
        assertEquals(1.0, state.remaining, 0.0001)
        assertTrue(state.low)
        for (period in Period.entries)
            assertEquals(25.0, tripTrend(rides, state.mileage, period).single().value, 0.0001)
    }

    @Test fun missedReceiptAndSameMinuteCorrection() {
        val rides = listOf(ride(1, 40.0), ride(2, 80.0))
        val refill = FuelRecord(1, "2026-12-01 09:00", 3.0, 300.0, 200.0, false)
        fun replay(levels: List<TankEvent>) =
            projectTank(profile, levels, rides, listOf(refill), emptyList())
        assertEquals(5.0, replay(listOf(start)).remaining, 0.0001)
        val levels = listOf(start, TankEvent(rides.first().date, 2, 0, 10.0, lastTrip = 1))
        repeat(2) { assertEquals(8.0, replay(levels).remaining, 0.0001) }
    }

    @Test fun automaticRateAndUnverifiedTrip() {
        val fuel = listOf(FuelRecord(1, start.date, 4.0, 400.0, 100.0, true),
            FuelRecord(2, "2026-12-02 09:00", 5.0, 500.0, 250.0, true))
        val trips = listOf(ride(1, 30.0), ride(2, 10.0).copy(quality = "PARTIAL"))
        val state = projectTank(profile.copy(automatic = true), listOf(start), trips, fuel, MileageCalc.intervals(fuel))
        assertEquals(30.0, state.mileage.getValue(1L).kmPerL, 0.0001)
        assertNull(state.mileage[2L])
        assertEquals(15.0, state.remaining, 0.0001)
        assertTrue(projectTank(null, emptyList(), trips, emptyList(), emptyList()).mileage.isEmpty())
    }

    @Test fun sameDayRidesStaySeparateWhileDayIsWeighted() {
        val rides = listOf(ride(2, 40.0, 1.0), ride(1, 60.0, 3.0))
        val rates = projectTank(null, emptyList(), rides, emptyList(), emptyList()).mileage
        val rows = recentMileageTrips(rides, rates)
        assertEquals(listOf(1L, 2L), rows.map { it.id })
        assertEquals(listOf(20.0, 40.0), rows.map { rates.getValue(it.id).kmPerL })
        assertEquals(25.0, tripTrend(rides, rates, Period.DAY).single().value, 0.0001)
    }

    @Test fun equalEstimatesStaySeparateAndExcludedTripsDoNotHideValidOnes() {
        val rides = (1L..9L).map { ride(it, 40.0) } + ride(10, 10.0).copy(quality = "PARTIAL")
        val rates = projectTank(profile, listOf(start), rides, emptyList(), emptyList()).mileage
        assertEquals((3L..9L).toList(), recentMileageTrips(rides.reversed(), rates).map { it.id })
        assertTrue(recentMileageTrips(rides, emptyMap()).isEmpty())
    }

    @Test fun partialRideContributesFuelWithoutBecomingMeasuredMileage() {
        val rides = listOf(ride(1, 40.0), ride(2, 20.0).copy(quality = "PARTIAL"),
            ride(3, 10.0, 0.75))
        val state = projectTank(profile, listOf(start), rides, emptyList(), emptyList())
        assertEquals(2.25, state.consumption.values.sum(), 0.00001)
        assertEquals(2.75, state.remaining, 0.00001)
        assertNull(state.mileage[2L])
        assertTrue(state.uncertain)
    }
}
