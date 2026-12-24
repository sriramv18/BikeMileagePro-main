package com.sriram.bikemileagepro

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth

private enum class MileageChartSource(val label: String) { TRIPS("Per trip"), PERIOD("By period"), FILLS("Per fill-up") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DashboardScreen(
    context: Context, fuels: List<FuelRecord>, trips: List<TripRecord>,
    intervals: List<FuelInterval>, tripMileage: Map<Long, TripMileage?>, activeTrip: ActiveTrip?,
    tank: TankState, onTank: (String) -> Unit, vehicle: Vehicle, onTrips: () -> Unit, onFuel: () -> Unit, onRide: (Long) -> Unit, onAnalytics: () -> Unit
) {
    val today = LocalDate.now()
    val month = today.toString().take(7)
    val monthly = trips.filter { it.date.startsWith(month) }
    val daily = monthly.filter { it.date.startsWith(today.toString()) }
    val rate = tripRate(monthly, tripMileage)
    val estimated = monthly.any { tripMileage[it.id]?.let { m -> m.source != "Actual" } == true }
    val litres = usage(daily, tank)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (tank.profile != null) key(vehicle.id) {
            val garage = context.getSharedPreferences("garage", Context.MODE_PRIVATE)
            TankCard(tank, (garage.getString("type_${vehicle.id}", null) ?: inferKind(vehicle.name)) == "Motorcycle", onFuel, onTank)
        }
        else Row { Button(onClick = { onTank("setup") }) { Text("Set up virtual tank") }; TextButton(onClick = onFuel) { Text("+ Add fuel") } }
        if (activeTrip != null) TextButton(onClick = onTrips) { Text("Return to active ride →") }
        Heading("This month", "Reports ↗", onAnalytics)
        Stats("Distance" to "${fmt(km(monthly))} km",
            (if (estimated) "Est. mileage" else "Mileage") to if (rate > 0) "${fmt(rate)} km/L" else "—",
            "Fuel spend" to "₹${fmt(spend(fuels.filter { it.date.startsWith(month) }), 0)}")
        Heading("Today")
        Stats("Trips" to daily.size.toString(), "Moving" to "${daily.sumOf { it.movingMs } / 60000} min",
            "Fuel used" to litres)
        UsageNote(litres)
        Heading("Recent trips", "View all ›", onTrips)
        ScreenCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                if (trips.isEmpty()) Text("No saved trips yet", Modifier.padding(12.dp), color = Muted)
                trips.sortedWith(compareByDescending<TripRecord> { it.date }.thenByDescending { it.id }).take(3).forEachIndexed { i, ride ->
                    if (i > 0) HorizontalDivider(color = CardBorder)
                    Row(Modifier.fillMaxWidth().clickable { onRide(ride.id) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("●\n○", color = TripAccent, fontSize = 12.sp, lineHeight = 15.sp)
                        Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                            val route = if (ride.startPlace.isBlank() && ride.endPlace.isBlank()) ride.date
                                else ride.startPlace.ifBlank { "Start" } + " → " + ride.endPlace.ifBlank { "End" }
                            Text(route, color = White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            CardLabel("${fmt(ride.distanceKm)} km · ${ride.durationMinutes} min")
                        }
                        Text(tripMileage[ride.id]?.let { "${fmt(it.kmPerL)} km/L" + if (it.source == "Actual") "" else " est." } ?: "—",
                            color = White, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun km(rows: List<TripRecord>) = rows.sumOf { it.distanceKm.takeIf { n -> TankMath.positive(n) } ?: 0.0 }
private fun spend(rows: List<FuelRecord>) = rows.sumOf { it.amount.takeIf { n -> TankMath.positive(n) } ?: 0.0 }
private fun usage(rows: List<TripRecord>, tank: TankState): String {
    val known = rows.filter { it.id in tank.consumption }
    if (rows.isNotEmpty() && known.isEmpty()) return "—"
    val total = known.sumOf { tank.consumption.getValue(it.id) }
    val label = when {
        known.size < rows.size -> " partial"
        known.any { it.quality != "COMPLETE" && it.fuelUsedLitres == null } -> " est.*"
        known.any { it.fuelUsedLitres == null } -> " est."
        else -> ""
    }
    return "${fmt(total, 2)} L$label"
}

@Composable
private fun UsageNote(value: String) {
    if (value.endsWith("*")) CardLabel("* Estimated from recorded distance. GPS gaps may understate fuel use.")
    if (value.endsWith("partial")) CardLabel("Partial total · some trips have no fuel data.")
}

@Composable
private fun Heading(title: String, link: String = "", action: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (link.isNotEmpty()) TextButton(onClick = action) { Text(link, color = TripAccent) }
    }
}

@Composable
private fun Stats(vararg cells: Pair<String, String>) {
    ScreenCard {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 320.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cells.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(label, Modifier.weight(1f), color = Muted)
                        Text(value, Modifier.weight(1f), color = White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 12.dp)) {
            cells.forEachIndexed { i, cell ->
                if (i > 0) VerticalDivider(color = CardBorder)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    val symbol = when (cell.first) {
                        "Trips" -> Icons.Default.Route
                        "Moving" -> Icons.Default.Schedule
                        "Fuel used" -> Icons.Default.LocalGasStation
                        else -> null
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (symbol != null) Icon(symbol, null, Modifier.size(16.dp).padding(end = 2.dp), tint = TripAccent)
                        CardLabel(cell.first)
                    }
                    Text(cell.second, color = White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        }
    }
}

@Composable
private fun Trends(trips: List<TripRecord>, fuels: List<FuelRecord>, intervals: List<FuelInterval>,
    tripMileage: Map<Long, TripMileage?>, metric: ChartMetric, period: Period, source: MileageChartSource,
    display: ChartDisplay, compact: Boolean, choose: (ChartMetric) -> Unit, time: (Period) -> Unit,
    mode: (MileageChartSource) -> Unit) {

    val recent = remember(trips, tripMileage) { recentMileageTrips(trips, tripMileage) }
    val travelBuckets = remember(recent, tripMileage) {
        recent.map { ride ->
            val mileage = requireNotNull(tripMileage[ride.id])
            ChartBucket("#${ride.id}", mileage.kmPerL,
                "${ride.date} · ${fmt(ride.distanceKm, 2)} km · ${mileage.source}")
        }
    }
    val buckets = remember(metric, period, source, intervals, travelBuckets, tripMileage, trips, fuels) {
        when (metric) {
            ChartMetric.MILEAGE -> when (source) {
                MileageChartSource.TRIPS -> travelBuckets
                MileageChartSource.PERIOD -> tripTrend(trips, tripMileage, period)
                MileageChartSource.FILLS -> intervals.sortedBy { it.endDate }.map { ChartBucket("#${it.fuelId}", it.kmPerL, "${it.startDate} → ${it.endDate}") }
            }
            ChartMetric.DISTANCE -> MileageCalc.distanceBuckets(trips, period)
            ChartMetric.SPEND -> MileageCalc.spendBuckets(fuels, period)
            ChartMetric.TRIPS -> MileageCalc.tripBuckets(trips, period)
        }.filter { it.value.isFinite() && it.value >= 0.0 }.takeLast(7)
    }


    ScreenCard {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            ScreenSegments(ChartMetric.entries, metric, { when (it) {
                ChartMetric.SPEND -> "Spend"
                ChartMetric.TRIPS -> "Rides"
                else -> it.label
            } }, choose)
            if (metric == ChartMetric.MILEAGE) ScreenSegments(MileageChartSource.entries, source, { it.label }, mode)
            if (metric != ChartMetric.MILEAGE || source == MileageChartSource.PERIOD)
                ScreenSegments(Period.entries, period, { it.label }, time)
            if (buckets.isEmpty()) CardLabel("No eligible records for this view.")
            else {
                if (metric == ChartMetric.MILEAGE && source != MileageChartSource.FILLS &&
                    trips.any { tripMileage[it.id]?.let { value -> value.source != "Actual" } == true })
                    CardLabel("Includes estimates · Tap a point for details")
                DashboardChart(buckets, metric, display, TripAccent, compact)
            }
        }
    }
}

@Composable
internal fun RideAnalyticsScreen(fuels: List<FuelRecord>, trips: List<TripRecord>, intervals: List<FuelInterval>, tank: TankState) {
    val rates = tank.mileage
    val context = LocalContext.current
    val today = LocalDate.now()
    val first = today.withDayOfMonth(1)
    val previous = first.minusMonths(1)
    var filter by remember { mutableStateOf("This month") }
    var from by remember { mutableStateOf(first) }
    var to by remember { mutableStateOf(today) }
    val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    var metric by remember { mutableStateOf(ChartMetric.entries.firstOrNull { it.name == prefs.getString("chart_metric", null) } ?: ChartMetric.MILEAGE) }
    var period by remember { mutableStateOf(Period.entries.firstOrNull { it.name == prefs.getString("chart_period", null) } ?: Period.DAY) }
    val style = ChartDisplay.entries.firstOrNull { it.name == prefs.getString("chart_display", null) } ?: ChartDisplay.BAR
    var source by remember { mutableStateOf(MileageChartSource.TRIPS) }
    fun pick(day: LocalDate, change: (LocalDate) -> Unit) {
        android.app.DatePickerDialog(context, { _, y, m, d -> change(LocalDate.of(y, m + 1, d)) },
            day.year, day.monthValue - 1, day.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
            }.show()
    }
    fun within(date: String) = date.take(10) in from.toString()..to.toString()
    val rides = trips.filter { within(it.date) }
    val receipts = fuels.filter { within(it.date) }
    val distance = km(rides)
    val paid = spend(receipts)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenSegments(listOf("This month", "Last month", "Custom"), filter, { it }) {
            filter = it
            if (it != "Custom") {
                from = if (it == "This month") first else previous
                to = if (it == "This month") today else first.minusDays(1)
            }
        }
        if (filter == "Custom") Row {
            TextButton(onClick = { pick(from) { from = it; if (to < it) to = it } }) { Text("From $from") }
            TextButton(onClick = { pick(to) { to = it; if (from > it) from = it } }) { Text("To $to") }
        } else CardLabel("$from  →  $to")
        Heading("Ride analysis")
        Trends(rides, receipts, intervals.filter { within(it.endDate) }, rates, metric, period, source,
            style, false,
            { metric = it }, { period = it }, { source = it })
        CardLabel("Chart shows up to seven recent values. Totals cover the selected dates.")
        Heading("Fuel & cost")
        Stats("Used" to usage(rides, tank), "Spend" to "₹${fmt(paid, 0)}",
            "Spend/km" to if (distance > 0) "₹${fmt(paid / distance, 2)}" else "—")
        UsageNote(usage(rides, tank))
        CardLabel("${rides.size} rides · ${fmt(distance)} km · Spend uses purchases during this period.")
        Heading("Monthly comparison")
        val start = to.withDayOfMonth(1)
        val prev = start.minusMonths(1)
        val days = minOf(to.dayOfMonth, prev.lengthOfMonth())
        fun covered(d: LocalDate) = km(trips.filter { it.date.take(10) in d.toString()..d.plusDays(days.toLong()-1).toString() })
        val before = covered(prev)
        val after = covered(start)
        ScreenCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                CardLabel("Distance · first $days days of each month")
                for ((date, value) in listOf(prev to before, start to after)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(YearMonth.from(date).toString(), color = White, fontSize = 12.sp)
                        LinearProgressIndicator(progress = { (value / maxOf(before, after, 0.01)).toFloat() },
                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp).height(9.dp),
                            color = if (date == prev) Muted else TripAccent)
                        Text("${fmt(value)} km", color = White, fontSize = 13.sp)
                    }
                }
                if (before > 0) CardLabel("Change · ${fmt((after / before - 1) * 100)}%")
            }
        }
    }
}
