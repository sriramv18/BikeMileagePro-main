package com.sriram.bikemileagepro

import java.time.format.DateTimeFormatter

internal val tankClock = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", java.util.Locale.US)
internal data class TankProfile(val capacity: Double, val expected: Double, val price: Double,
    val warning: Double, val automatic: Boolean)
internal data class TankEvent(val date: String, val id: Long, val kind: Int, val litres: Double,
    val full: Boolean = false, val trip: TripRecord? = null, val price: Double = 0.0,
    val lastTrip: Long = 0, val lastFuel: Long = 0)
internal data class TankLine(val event: TankEvent, val balance: Double, val estimated: Boolean)
internal data class TankState(val profile: TankProfile?, val rate: Double, val source: String,
    val mileage: Map<Long, TripMileage>, val lines: List<TankLine>, val remaining: Double,
    val uncertain: Boolean, val consumption: Map<Long, Double> = emptyMap()) {
    val low get() = profile != null && remaining <= profile.warning
    val range get() = TankMath.range(remaining, rate)
}

internal fun TripDatabase.tankState(id: Long): TankState {
    val fuel = fuels(id)
    return projectTank(tankProfile(id), tankAdjustments(id), trips(id, -1, true), fuel, MileageCalc.intervals(fuel))
}

internal fun projectTank(profile: TankProfile?, adjustments: List<TankEvent>, trips: List<TripRecord>,
    fuels: List<FuelRecord>, intervals: List<FuelInterval>): TankState {
    val measured = MileageCalc.overall(intervals, trips)
    val manual = profile?.automatic == false
    val rate = if (!manual && measured.isFinite() && measured > 0) measured else profile?.expected ?: 0.0
    val source = when {
        manual -> "Manual"
        intervals.isNotEmpty() -> "Full tanks"
        measured > 0 -> "Recorded rides"
        else -> "Expected"
    }
    val mileage = mutableMapOf<Long, TripMileage>()
    val events = mutableListOf<TankEvent>()
    events.addAll(adjustments)
    fuels.forEach { f ->
        if (TankMath.positive(f.litres)) events += TankEvent(f.date, f.id, 1, f.litres, f.fullTank,
            price = TankMath.rate(f.amount, f.litres))
    }
    val consumption = mutableMapOf<Long, Double>()
    for (t in trips) {
        val actual = MileageCalc.tripMileage(t)
        val interval = if (manual) null else intervals.firstOrNull { t.date >= it.startDate && t.date < it.endDate }
        val basis = interval?.kmPerL ?: rate
        if (actual != null) mileage[t.id] = actual
        else if (t.quality == "COMPLETE" && TankMath.positive(t.distanceKm) && TankMath.positive(basis))
            mileage[t.id] = TripMileage(basis, if (interval != null) "Interval est." else "$source est.")
        val litres = TankMath.consumption(t.distanceKm, t.fuelUsedLitres ?: 0.0, basis)
        if (TankMath.positive(litres)) consumption[t.id] = litres
        events += TankEvent(t.date, t.id, 2, -litres, trip = t)
    }
    if (profile == null || adjustments.isEmpty()) return TankState(profile, rate, source, mileage, emptyList(), 0.0, false, consumption)
    // Stored dates have minute precision. IDs distinguish earlier rows from later ones within that minute.
    val ranks = adjustments.groupBy { it.date }
    fun order(e: TankEvent): Int {
        val same = ranks[e.date] ?: return e.kind
        if (e.kind == 0) return same.indexOf(e) * 3 + 2
        return same.count { e.id > (if (e.kind == 1) it.lastFuel else it.lastTrip) } * 3 + e.kind - 1
    }
    events.sortWith(compareBy<TankEvent>({ it.date }, { order(it) }, { it.id }))
    var balance = 0.0
    var active = false
    var uncertain = false
    val lines = mutableListOf<TankLine>()
    for (e in events) {
        if (e.kind == 0) {
            active = true
            balance = e.litres.coerceIn(0.0, profile.capacity)
            uncertain = e.litres > profile.capacity
        } else {
            if (!active) continue
            if (e.full) uncertain = false
            else if (balance + e.litres !in -0.000001..(profile.capacity + 0.000001) ||
                (e.trip != null && e.trip.quality != "COMPLETE" && e.trip.fuelUsedLitres == null)) uncertain = true
            balance = TankMath.level(profile.capacity, balance, e.litres, e.full)
        }
        lines += TankLine(e, balance, e.trip != null && e.trip.fuelUsedLitres == null)
    }
    return TankState(profile, rate, source, mileage, lines.asReversed(), balance, uncertain, consumption)
}

internal fun tripRate(trips: List<TripRecord>, values: Map<Long, TripMileage?>): Double {
    var km = 0.0
    var litres = 0.0
    for (trip in trips) {
        val rate = values[trip.id]?.kmPerL ?: continue
        if (!TankMath.positive(rate) || !TankMath.positive(trip.distanceKm)) continue
        km += trip.distanceKm
        litres += trip.distanceKm / rate
    }
    return TankMath.rate(km, litres)
}

internal fun tripTrend(trips: List<TripRecord>, values: Map<Long, TripMileage?>, period: Period): List<ChartBucket> {
    val size = when (period) { Period.DAY -> 10; Period.MONTH -> 7; Period.YEAR -> 4 }
    return trips.groupBy { it.date.take(size) }.toSortedMap().mapNotNull { (date, group) ->
        val rate = tripRate(group, values)
        if (rate <= 0) null else ChartBucket(if (size == 10) date.drop(5) else date, rate)
    }
}

/** Keep individual rides separate even when the stored start minute is identical. */
internal fun recentMileageTrips(trips: List<TripRecord>, values: Map<Long, TripMileage?>): List<TripRecord> =
    trips.filter { trip ->
        trip.quality == "COMPLETE" && TankMath.positive(trip.distanceKm) &&
            TankMath.positive(values[trip.id]?.kmPerL ?: 0.0)
    }.sortedWith(compareBy<TripRecord> { it.date }.thenBy { it.id }).takeLast(7)
