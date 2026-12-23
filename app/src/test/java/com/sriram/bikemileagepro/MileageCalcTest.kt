package com.sriram.bikemileagepro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MileageCalcTest {
    private fun fuel(id: Long, date: String, litres: Double, odo: Double, full: Boolean) =
        FuelRecord(id, date, litres, litres * 100.0, odo, full)

    private fun trip(date: String, km: Double, fuelUsed: Double? = null) = TripRecord(
        1L, "uid", 1L, date, km, 60.0, 30, null, null, null, null, "", "", "", fuelUsed, quality = "COMPLETE"
    )

    @Test fun coverageGapsSurviveRouteDecodingAndBlockFuelEstimates() {
        val points = RouteCodec.decode("13,80,0,2000,4;NaN,NaN,coverage;14,81,1,90000,3")
        assertEquals(routeBreak, points[1])
        for (status in listOf("PARTIAL", "INVALID")) {
            val ride = trip("2026-12-10", 7.42, 1.0).copy(quality = status)
            assertNull(MileageCalc.tripMileage(ride))
            assertEquals(0.0, MileageCalc.overall(emptyList(), listOf(ride)), 0.001)
        }
    }

    @Test fun fullToFullGivesKmPerLitre() {
        val list = MileageCalc.intervals(listOf(
            fuel(1, "2026-11-01 08:00", 10.0, 1000.0, true),
            fuel(2, "2026-11-10 08:00", 4.0, 1150.0, true)
        ))
        assertEquals(1, list.size)
        assertEquals(37.5, list[0].kmPerL, 1e-9)
        assertEquals(2L, list[0].fuelId)
    }

    @Test fun partialFillsAreAddedToNextFullTank() {
        val list = MileageCalc.intervals(listOf(
            fuel(1, "2026-11-01 08:00", 10.0, 1000.0, true),
            fuel(2, "2026-11-05 08:00", 2.0, 1080.0, false),
            fuel(3, "2026-11-10 08:00", 2.0, 1150.0, true)
        ))
        assertEquals(1, list.size)
        assertEquals(150.0, list[0].km, 1e-9)
        assertEquals(4.0, list[0].litres, 1e-9)
        assertEquals(37.5, list[0].kmPerL, 1e-9)
    }

    @Test fun singleFullTankIsOnlyABaseline() {
        assertTrue(MileageCalc.intervals(listOf(fuel(1, "2026-11-01 08:00", 10.0, 1000.0, true))).isEmpty())
        assertEquals(0.0, MileageCalc.overall(emptyList()), 0.0)
    }

    @Test fun overallIsDistanceWeighted() {
        val a = FuelInterval(2, "a", "b", 150.0, 4.0)
        val b = FuelInterval(3, "b", "c", 100.0, 3.0)
        assertEquals(250.0 / 7.0, MileageCalc.overall(listOf(a, b)), 1e-9)
    }

    @Test fun previewMatchesWhatSavingWouldCalculate() {
        val existing = listOf(fuel(1, "2026-11-01 08:00", 10.0, 1000.0, true))
        val p = MileageCalc.previewNewEntry(existing, 1150.0, 4.0, true)
        assertNotNull(p)
        assertEquals(37.5, p!!.kmPerL, 1e-9)
        assertNull(MileageCalc.previewNewEntry(existing, 1150.0, 4.0, false))
    }

    @Test fun twoFullTanksDoNotAssignTheSameMileageToEveryRide() {
        val fills = listOf(
            FuelRecord(1, "2026-12-07", 12.0, 1299.0, 6534.0, true),
            FuelRecord(2, "2026-12-12", 12.0, 1299.0, 7034.0, true)
        )
        val intervals = MileageCalc.intervals(fills)
        val ride = trip("2026-12-09", 69.6)
        assertEquals(500.0 / 12, MileageCalc.overall(intervals, listOf(ride)), 1e-9)
        assertNull(MileageCalc.tripMileage(ride))
        assertNull(MileageCalc.tripMileage(ride.copy(date = "2026-12-13")))
        for (quality in listOf("INVALID", "LEGACY", "PARTIAL")) {
            val unreliable = ride.copy(quality = quality, fuelUsedLitres = 12.0)
            assertNull(MileageCalc.tripMileage(unreliable))
            assertEquals(0.0, MileageCalc.overall(emptyList(), listOf(unreliable)), 0.0)
        }
        val actual = MileageCalc.tripMileage(ride.copy(fuelUsedLitres = 2.0))!!
        assertEquals("Actual", actual.source)
        assertEquals(34.8, actual.kmPerL, 1e-9)
    }

    @Test fun monthBucketsGroupAndWeight() {
        val intervals = listOf(
            FuelInterval(2, "2026-11-01 08:00", "2026-11-10 08:00", 150.0, 4.0),
            FuelInterval(3, "2026-11-10 08:00", "2026-11-20 08:00", 100.0, 3.0),
            FuelInterval(4, "2026-12-01 08:00", "2026-12-05 08:00", 90.0, 2.0)
        )
        val month = MileageCalc.mileageBuckets(intervals, Period.MONTH)
        assertEquals(listOf("2026-11", "2026-12"), month.map { it.label })
        assertEquals(250.0 / 7.0, month[0].value, 1e-9)
        assertEquals(45.0, month[1].value, 1e-9)
        assertEquals(3, MileageCalc.mileageBuckets(intervals, Period.DAY).size)
        assertEquals(1, MileageCalc.mileageBuckets(intervals, Period.YEAR).size)
    }

    @Test fun distanceBucketsSumTripsPerDay() {
        val trips = listOf(trip("2026-11-05 09:00", 10.0), trip("2026-11-05 18:00", 5.0), trip("2026-11-06 09:00", 7.0))
        val day = MileageCalc.distanceBuckets(trips, Period.DAY)
        assertEquals(listOf(15.0, 7.0), day.map { it.value })
    }

    @Test fun tripCountBucketsAreAvailableForDashboardCharts() {
        val trips = listOf(
            trip("2026-11-05 09:00", 10.0),
            trip("2026-11-05 18:00", 5.0),
            trip("2026-12-06 09:00", 7.0)
        )
        val month = MileageCalc.tripBuckets(trips, Period.MONTH)
        assertEquals(listOf("2026-11", "2026-12"), month.map { it.label })
        assertEquals(listOf(2.0, 1.0), month.map { it.value })
    }

    @Test fun invalidFuelRowsDoNotCorruptMileage() {
        val list = MileageCalc.intervals(listOf(
            fuel(1, "2026-11-01 08:00", 10.0, 1000.0, true),
            fuel(2, "2026-11-05 08:00", Double.NaN, 1080.0, false),
            fuel(3, "2026-11-10 08:00", 4.0, 1150.0, true)
        ))
        assertEquals(1, list.size)
        assertEquals(150.0, list.single().km, 1e-9)
        assertEquals(4.0, list.single().litres, 1e-9)
    }

    @Test fun receiptUsesTotalPaidAndUnitPrice() {
        assertEquals(4.0, MileageCalc.litresFromReceipt(420.0, 105.0)!!, 1e-9)
        assertNull(MileageCalc.litresFromReceipt(420.0, 0.0))
        assertNull(MileageCalc.litresFromReceipt(Double.NaN, 105.0))
    }

    @Test fun measuredTripsSupplyMileageWithNoMatchingFullTankReading() {
        val date = "2026-11-05"
        val trips = listOf(trip("$date 08:00", 80.0, 2.0), trip("$date 09:00", 25.0, 1.0), trip("$date 10:00", 10.0))
        assertEquals(35.0, MileageCalc.overall(emptyList(), trips), 1e-9)
        assertEquals(35.0, MileageCalc.dailySummary(date, trips, emptyList(), emptyList()).mileageKmPerL!!, 1e-9)
        assertEquals(35.0, MileageCalc.mileageBuckets(emptyList(), Period.DAY, trips).single().value, 1e-9)

        val interval = FuelInterval(2, "2026-11-01", date, 150.0, 4.0)
        assertEquals(37.5, MileageCalc.overall(listOf(interval), trips), 1e-9)
        assertEquals(37.5, MileageCalc.mileageBuckets(listOf(interval), Period.DAY, trips).single().value, 1e-9)
    }

    @Test fun obdPayloadDecoderHandlesSpacedAndCompactReplies() {
        assertEquals(128L, obdValue("01 2F\r41 2F 80\r>", "412F", 2))
        assertEquals(100L, obdValue("415E0064\r>", "415E", 4))
        assertEquals(123456L, obdValue("41A60001E240\r>", "41A6", 8))
        assertNull(obdValue("NO DATA\r>", "412F", 2))
        assertNull(obdValue("41 A6 00 01\r41 2F 80\r>", "41A6", 8))
    }

    @Test fun routeCodecRoundTripAndDownsample() {
        val pts = (0 until 1000).map { 13.0 + it * 0.0001 to 80.0 + it * 0.0001 }
        val decoded = RouteCodec.decode(RouteCodec.encode(pts, 400))
        assertEquals(400, decoded.size)
        assertEquals(13.0, decoded.first().first, 1e-5)
        assertEquals(13.0 + 999 * 0.0001, decoded.last().first, 1e-5)
        assertEquals(1, RouteCodec.decode(RouteCodec.encode(listOf(13.1 to 80.2))).size)
        assertTrue(RouteCodec.decode("").isEmpty())
    }

    @Test fun liveMapSamplesWholeRouteWithoutRoundingItsEndpoints() {
        val points = (0 until 501).map { 13.012345678 + it * 0.000001 to 80.012345678 }
        val sampled = RouteCodec.sample(points, 200)
        assertEquals(200, sampled.size)
        assertEquals(points.first(), sampled.first())
        assertEquals(points.last(), sampled.last())
    }

    @Test fun invalidValuesDoNotHideValidDistanceAndFuelSpendBuckets() {
        val day = "2026-12-08"
        val distances = MileageCalc.distanceBuckets(listOf(trip(day, 0.24), trip(day, Double.NaN)), Period.DAY)
        val fuels = listOf(
            fuel(1, day, 2.5, 100.0, true),
            fuel(2, day, 1.0, 101.0, true).copy(amount = Double.POSITIVE_INFINITY),
            fuel(3, day, 1.0, 102.0, true).copy(amount = -50.0)
        )
        assertEquals(0.24, distances.single().value, 1e-9)
        assertEquals(250.0, MileageCalc.spendBuckets(fuels, Period.DAY).single().value, 1e-9)
    }
}
