package com.sriram.bikemileagepro

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth

private enum class MileageChartSource(val label: String) { TRIPS("Per trip"), FILLS("Per fill-up") }

@Composable
internal fun DashboardScreen(
    context: Context, overall: Double, estimatedRange: Double?, fuels: List<FuelRecord>, trips: List<TripRecord>,
    intervals: List<FuelInterval>, tripMileage: Map<Long, TripMileage?>, weekly: WeeklyRides,
    onOpenTrips: () -> Unit
) {
    val prefs = remember { context.getSharedPreferences("app_settings", Context.MODE_PRIVATE) }
    var period by remember { mutableStateOf(Period.entries.firstOrNull { it.name == prefs.getString("chart_period", "MONTH") } ?: Period.MONTH) }
    var metric by remember { mutableStateOf(ChartMetric.entries.firstOrNull { it.name == prefs.getString("chart_metric", "MILEAGE") } ?: ChartMetric.MILEAGE) }
    var source by remember {
        mutableStateOf(if (tripMileage.values.any { it != null }) MileageChartSource.TRIPS else MileageChartSource.FILLS)
    }
    var showOptions by remember { mutableStateOf(false) }
    val display = ChartDisplay.entries.firstOrNull { it.name == prefs.getString("chart_display", "BAR") } ?: ChartDisplay.BAR
    val today = LocalDate.now().toString()
    var activityDate by remember { mutableStateOf(prefs.getString("dashboard_selected_day", today) ?: today) }
    val daily = remember(activityDate, trips, fuels, intervals) { MileageCalc.dailySummary(activityDate, trips, fuels, intervals) }
    val month = YearMonth.now()
    val lastMonth = month.minusMonths(1)
    val todayKm = remember(today, trips) { trips.filter { it.date.take(10) == today }.sumOf { it.distanceKm } }
    val monthlySpend = remember(month, fuels) { fuels.filter { it.date.startsWith(month.toString()) }.sumOf { it.amount } }
    val previousSpend = remember(lastMonth, fuels) { fuels.filter { it.date.startsWith(lastMonth.toString()) }.sumOf { it.amount } }
    val monthlyMileage = remember(month, intervals) { MileageCalc.overall(intervals.filter { it.endDate.startsWith(month.toString()) }) }
    val previousMileage = remember(lastMonth, intervals) { MileageCalc.overall(intervals.filter { it.endDate.startsWith(lastMonth.toString()) }) }
    val lastTrip = trips.maxByOrNull { it.date }
    val travelBuckets = remember(trips, tripMileage, period) {
        val length = when (period) { Period.DAY -> 10; Period.MONTH -> 7; Period.YEAR -> 4 }
        trips.mapNotNull { trip -> tripMileage[trip.id]?.let { trip.date.take(length) to it.kmPerL } }
            .groupBy({ it.first }, { it.second })
            .toSortedMap()
            .map { (date, values) -> ChartBucket(if (period == Period.DAY) date.drop(5) else date, values.average()) }
    }
    val buckets = remember(metric, period, source, intervals, travelBuckets, trips, fuels) {
        when (metric) {
            ChartMetric.MILEAGE -> if (source == MileageChartSource.TRIPS) travelBuckets else MileageCalc.mileageBuckets(intervals, period)
            ChartMetric.DISTANCE -> MileageCalc.distanceBuckets(trips, period)
            ChartMetric.SPEND -> MileageCalc.spendBuckets(fuels, period)
            ChartMetric.TRIPS -> MileageCalc.tripBuckets(trips, period)
        }.takeLast(7)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ScreenMetric(
                    "Avg mileage", if (overall > 0) fmt(overall) else "—", Modifier.weight(1f), "km/L",
                    change = changeFrom(monthlyMileage, previousMileage, "vs last month").takeIf { monthlyMileage > 0 }
                )
                ScreenMetric("Today", fmt(todayKm), Modifier.weight(1f), "km")
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ScreenMetric("Est. range", estimatedRange?.let { fmt(it, 0) } ?: "—", Modifier.weight(1f), "km")
                ScreenMetric(
                    "Fuel spend · month", "₹${fmt(monthlySpend, 0)}", Modifier.weight(1f),
                    change = changeFrom(monthlySpend, previousSpend, "vs last month")?.let { (message, color) ->
                        message to if (color == Green) Red else Green
                    }
                )
            }
        }
        item {
            val change = weekly.current.count - weekly.previous.count
            val trend = when {
                change > 0 -> "▲ $change vs last week" to Green
                change < 0 -> "▼ ${-change} vs last week" to Red
                else -> null
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ScreenMetric("Trips this week", weekly.current.count.toString(), Modifier.weight(1f), change = trend)
                    ScreenMetric("Climb this week", weekly.current.climbMeters?.let { fmt(it, 0) } ?: "—", Modifier.weight(1f), "m")
                }
                CardLabel("Weekly distance ${fmt(weekly.current.km)} km · Ride time ${formatDuration(weekly.current.seconds * 1000L)}")
            }
        }
        item {
            ScreenCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(metric.label, Modifier.weight(1f), color = White, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showOptions = !showOptions }) { Text(if (showOptions) "Done" else "Chart options") }
                    }
                    ScreenSegments(Period.entries, period, { it.label }) {
                        period = it
                        prefs.edit().putString("chart_period", it.name).apply()
                    }
                    if (showOptions) ScreenSegments(ChartMetric.entries, metric, { it.label }) {
                        metric = it
                        prefs.edit().putString("chart_metric", it.name).apply()
                    }
                    if (buckets.isEmpty()) {
                        CardLabel(if (metric == ChartMetric.MILEAGE) "Record fuel use to see mileage trends." else "No ${metric.label.lowercase()} records yet.")
                    } else if (display == ChartDisplay.LINE) {
                        LineChart(buckets, if (metric == ChartMetric.MILEAGE) 1 else 0)
                    } else {
                        val average = overall.takeIf { metric == ChartMetric.MILEAGE && it > 0 }
                        MileageBars(buckets, average)
                        if (average != null) CardLabel("▲ Green at or above average · ▼ red below")
                    }
                    if (metric == ChartMetric.MILEAGE) {
                        ScreenSegments(MileageChartSource.entries, source, { it.label }) { source = it }
                    }
                }
            }
        }
        item {
            val route = remember(lastTrip?.route) { RouteCodec.decode(lastTrip?.route.orEmpty()) }
            ScreenCard(Modifier.clickable(onClick = onOpenTrips)) {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (route.isNotEmpty()) RouteMap(route, Modifier.width(86.dp), height = 68.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CardLabel("Last trip")
                        if (lastTrip == null) {
                            Text("No trips recorded", color = White, fontWeight = FontWeight.SemiBold)
                        } else {
                            val start = lastTrip.startPlace.ifBlank { GeoNames.coords(lastTrip.startLat, lastTrip.startLon) }
                            val end = lastTrip.endPlace.ifBlank { GeoNames.coords(lastTrip.endLat, lastTrip.endLon) }
                            Text("$start → $end", color = White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            val mileage = tripMileage[lastTrip.id]?.let { " · ${fmt(it.kmPerL)} km/L" }.orEmpty()
                            CardLabel("${fmt(lastTrip.distanceKm)} km · ${lastTrip.durationMinutes} min$mileage")
                        }
                    }
                }
            }
        }
        if (showOptions) item {
            ScreenCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Daily activity", color = White, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = {
                        val date = runCatching { LocalDate.parse(activityDate) }.getOrElse { LocalDate.now() }
                        android.app.DatePickerDialog(
                            context,
                            { _, year, monthIndex, day ->
                                activityDate = LocalDate.of(year, monthIndex + 1, day).toString()
                                prefs.edit().putString("dashboard_selected_day", activityDate).apply()
                            },
                            date.year, date.monthValue - 1, date.dayOfMonth
                        ).show()
                    }) { Text(activityDate) }
                    CardLabel("Distance ${fmt(daily.distanceKm, 2)} km · Fuel ₹${fmt(daily.fuelSpend, 0)}")
                    CardLabel("Trips started ${daily.tripsStarted} · Completed ${daily.tripsEnded}")
                    daily.mileageKmPerL?.let { CardLabel("Mileage ${fmt(it)} km/L") }
                }
            }
        }
    }
}
