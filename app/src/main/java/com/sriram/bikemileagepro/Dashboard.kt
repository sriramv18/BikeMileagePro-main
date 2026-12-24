package com.sriram.bikemileagepro

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Eco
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
    tank: TankState, onTank: (String) -> Unit, vehicleName: String, onTrips: () -> Unit, onFuel: () -> Unit, onVehicle: () -> Unit, onAnalytics: () -> Unit
) {
    val prefs = remember { context.getSharedPreferences("app_settings", Context.MODE_PRIVATE) }
    var period by remember { mutableStateOf(Period.entries.firstOrNull { it.name == prefs.getString("chart_period", "DAY") } ?: Period.DAY) }
    var metric by remember { mutableStateOf(ChartMetric.entries.firstOrNull { it.name == prefs.getString("chart_metric", "DISTANCE") } ?: ChartMetric.DISTANCE) }
    var source by remember(vehicleName, tripMileage.isNotEmpty()) {
        mutableStateOf(if (tripMileage.values.any { it != null }) MileageChartSource.TRIPS else MileageChartSource.FILLS)
    }
    val display = ChartDisplay.entries.firstOrNull { it.name == prefs.getString("chart_display", null) }
        ?: if (metric == ChartMetric.SPEND) ChartDisplay.LINE else ChartDisplay.BAR
    val (accent, icon) = when (metric) {
        ChartMetric.MILEAGE -> Green to Icons.Default.Speed
        ChartMetric.DISTANCE -> Teal to Icons.Default.Route
        ChartMetric.SPEND -> SpendAccent to Icons.Default.LocalGasStation
        ChartMetric.TRIPS -> (if (darkAppearance) Green else Color(0xFF5FA88F)) to Icons.Default.Eco
    }
    val today = LocalDate.now().toString()
    val month = YearMonth.now()
    val lastMonth = month.minusMonths(1)
    val perTrip = metric == ChartMetric.MILEAGE && source == MileageChartSource.TRIPS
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
                MileageChartSource.FILLS -> MileageCalc.mileageBuckets(intervals, period)
            }
            ChartMetric.DISTANCE -> MileageCalc.distanceBuckets(trips, period)
            ChartMetric.SPEND -> MileageCalc.spendBuckets(fuels, period)
            ChartMetric.TRIPS -> MileageCalc.tripBuckets(trips, period)
        }.filter { it.value.isFinite() && it.value >= 0.0 }.takeLast(7)
    }

    val (windowStart, currentStart) = when (period) {
        Period.DAY -> LocalDate.parse(today).let { it.minusDays(1) to it }
        Period.MONTH -> lastMonth.atDay(1) to month.atDay(1)
        Period.YEAR -> LocalDate.parse(today).withDayOfYear(1).let { it.minusYears(1) to it }
    }
    val previousValue = remember(metric, trips, fuels, windowStart, currentStart) {
        fun inPreviousPeriod(date: String): Boolean {
            val day = date.take(10)
            return day >= windowStart.toString() && day < currentStart.toString()
        }
        when (metric) {
            ChartMetric.DISTANCE -> trips.filter { inPreviousPeriod(it.date) && it.distanceKm.isFinite() && it.distanceKm >= 0 }.sumOf { it.distanceKm }
            ChartMetric.SPEND -> fuels.filter { inPreviousPeriod(it.date) && it.amount.isFinite() && it.amount >= 0 }.sumOf { it.amount }
            ChartMetric.TRIPS -> trips.count { inPreviousPeriod(it.date) && it.distanceKm.isFinite() && it.distanceKm >= 0 }.toDouble()
            ChartMetric.MILEAGE -> null
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (tank.profile != null) TankCard(tank, today, onFuel, onTank)
        else {
            BikePhotoCard(vehicleName, compact = true)
            Button(onClick = { onTank("setup") }, modifier = Modifier.fillMaxWidth()) { Text("Set up virtual fuel tank") }
        }
        val measured = MileageCalc.overall(intervals, trips)
        val overall = if (measured > 0) measured else tank.rate
        val estimated = tripMileage.values.any { it != null && it.source != "Actual" }
        ScreenCard {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.LocalGasStation, null, tint = Teal, modifier = Modifier.size(36.dp))
                Column(Modifier.weight(1f)) {
                    CardLabel(if (measured > 0) "Recorded mileage" else "Expected mileage")
                    Text(if (overall.isFinite() && overall > 0) "${fmt(overall)} km/L" else "—", color = White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                if (intervals.size >= 2) changeFrom(intervals.last().kmPerL, intervals[intervals.lastIndex - 1].kmPerL, "")?.let { Text(it.first, color = it.second, fontSize = 11.sp) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ScreenMetric("Distance", fmt(trips.filter { it.distanceKm.isFinite() && it.distanceKm >= 0 }.sumOf { it.distanceKm }), Modifier.weight(1f), "km", compact = true)
            ScreenMetric("Fuel spend", "₹" + fmt(fuels.filter { it.amount.isFinite() && it.amount >= 0 }.sumOf { it.amount }, 0), Modifier.weight(1f), compact = true)
            val average = tripRate(trips, tripMileage)
            ScreenMetric(if (estimated) "Est. trip avg" else "Avg trip", if (average <= 0) "—" else fmt(average), Modifier.weight(1f), "km/L", compact = true)
        }
        val monthly = tripTrend(trips.filter { it.date.startsWith(month.toString()) }, tripMileage, Period.DAY)
        AnalyticsPanel(if (estimated) "Daily average · includes estimates" else "Daily average · this month",
            monthly, ChartMetric.MILEAGE, ChartDisplay.LINE, Teal)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DashboardAction("Trips", Icons.Default.Route, onTrips, Modifier.weight(1f))
            DashboardAction("Add fuel", Icons.Default.LocalGasStation, onFuel, Modifier.weight(1f))
            DashboardAction("Vehicle", Icons.Default.Speed, onVehicle, Modifier.weight(1f))
            DashboardAction("Reports", Icons.Default.Eco, onAnalytics, Modifier.weight(1f))
        }
        Text("Explore trends", color = White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        FlowRow(
            Modifier.fillMaxWidth().background(Panel2, RoundedCornerShape(12.dp)).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            ChartMetric.entries.forEach { option ->
                FilterChip(
                    selected = option == metric,
                    onClick = {
                        metric = option
                        prefs.edit().putString("chart_metric", option.name).apply()
                    },
                    label = { Text(option.label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = accent, selectedLabelColor = if (metric == ChartMetric.SPEND || metric == ChartMetric.TRIPS) White else AccentInk, labelColor = White
                    )
                )
            }
        }
        if (metric == ChartMetric.MILEAGE) {
            ScreenSegments(MileageChartSource.entries, source, { it.label }) { source = it }
        }
        if (!perTrip) Row(
            Modifier.fillMaxWidth().background(Panel2, RoundedCornerShape(12.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Period.entries.forEach { option ->
                Surface(
                    onClick = { period = option; prefs.edit().putString("chart_period", option.name).apply() },
                    modifier = Modifier.weight(1f),
                    color = if (period == option) Teal else Color.Transparent,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                        Text(option.label, color = if (period == option) AccentInk else White, fontSize = 13.sp)
                    }
                }
            }
        }
        Surface(
            Modifier.fillMaxWidth(), shape = ScreenCardShape,
            color = accent.copy(alpha = 0.14f).compositeOver(Ink),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.30f))
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Icon(icon, contentDescription = null, tint = accent)
                    Text(if (perTrip) "Mileage per trip" else "${metric.label} by ${period.label.lowercase()}", Modifier.weight(1f),
                        color = White, fontWeight = FontWeight.Bold)
                }
                if (perTrip) {
                    if (recent.isNotEmpty()) CardLabel("Latest eligible rides · Tap a point for trip details")
                    if (recent.any { tripMileage[it.id]?.source != "Actual" })
                        CardLabel("Estimated rides can share the same km/L. Enter measured fuel for actual mileage.")
                    if (trips.size > tripMileage.size) CardLabel("Rides without verified distance or a mileage value are excluded.")
                } else if (metric == ChartMetric.MILEAGE && source == MileageChartSource.PERIOD && estimated)
                    CardLabel("Weighted averages include estimates.")
                if (metric == ChartMetric.TRIPS) CardLabel("Counts completed rides for this vehicle.")
                if (buckets.isEmpty()) {
                    CardLabel(when (metric) {
                        ChartMetric.MILEAGE -> "Record fuel use to see mileage trends."
                        ChartMetric.SPEND -> "Add a fuel entry with an amount to see spending."
                        else -> "Save a ride to see this chart."
                    })
                } else {
                    val total = if (metric == ChartMetric.MILEAGE) buckets.last().value else buckets.sumOf { it.value }
                    CardLabel(if (perTrip) "Latest eligible trip #${recent.last().id} · ${tripMileage[recent.last().id]?.source}"
                        else if (metric == ChartMetric.MILEAGE) "Latest period" else "Total")
                    Text(metric.chartValue(total), color = White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (metric == ChartMetric.TRIPS) {
                            val activeDate = activeTrip?.startedAt?.let { startedAt ->
                                java.time.Instant.ofEpochMilli(startedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
                            }
                            val activeLabel = activeDate?.let {
                                when (period) {
                                    Period.DAY -> it.drop(5)
                                    Period.MONTH -> it.take(7)
                                    Period.YEAR -> it.take(4)
                                }
                            }
                            val started = total.toInt() + if (buckets.any { it.label == activeLabel }) 1 else 0
                            DashboardCountChip("Started $started")
                            DashboardCountChip("Completed ${total.toInt()}", accent.copy(alpha = 0.28f))
                        }
                        previousValue?.let { previous ->
                            DashboardCountChip("Previous ${period.label.lowercase()} · ${metric.chartValue(previous)}")
                        }
                    }
                    DashboardChart(buckets, metric, display, accent)
                }

            }
        }
    }
}


@Composable
private fun DashboardCountChip(text: String, color: Color = Ink.copy(alpha = 0.55f)) {
    Surface(shape = RoundedCornerShape(8.dp), color = color, border = BorderStroke(1.dp, CardBorder)) {
        Text(text, Modifier.padding(horizontal = 9.dp, vertical = 6.dp), color = White, fontSize = 12.sp)
    }
}


@Composable
internal fun RideAnalyticsScreen(fuels: List<FuelRecord>, trips: List<TripRecord>, intervals: List<FuelInterval>, rates: Map<Long, TripMileage?>) {
    var period by remember { mutableStateOf(Period.MONTH) }
    val distance = MileageCalc.distanceBuckets(trips, period)
    val spend = MileageCalc.spendBuckets(fuels, period)
    val mileage = MileageCalc.mileageBuckets(intervals, period)
    val distanceByLabel = distance.associate { it.label to it.value }
    val cost = spend.mapNotNull { bucket ->
        val km = distanceByLabel[bucket.label]
        if (km != null && km.isFinite() && km > 0 && bucket.value.isFinite() && bucket.value >= 0)
            ChartBucket(bucket.label, bucket.value / km) else null
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenSegments(Period.entries, period, { it.label }) { period = it }
        AnalyticsPanel(if (rates.values.any { it != null && it.source != "Actual" }) "Period average · includes estimates" else "Period average", tripTrend(trips, rates, period), ChartMetric.MILEAGE, ChartDisplay.LINE, Teal)
        AnalyticsPanel("Mileage trend · full tank", mileage, ChartMetric.MILEAGE, ChartDisplay.LINE, Teal)
        AnalyticsPanel("Distance travelled", distance, ChartMetric.DISTANCE, ChartDisplay.BAR, Teal)
        AnalyticsPanel("Fuel expenditure", spend, ChartMetric.SPEND, ChartDisplay.BAR, SpendAccent)
        ScreenCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Fuel spend per recorded km", color = White, fontWeight = FontWeight.Bold)
                CardLabel("₹/km · spending divided by recorded distance in the same period; not actual fuel consumed.")
                MileageBars(cost.takeLast(7), null)
            }
        }
        ScreenCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Monthly comparison", color = White, fontWeight = FontWeight.Bold)
                val month = YearMonth.now()
                listOf(month, month.minusMonths(1)).forEach { m ->
                    val km = trips.filter { it.date.startsWith(m.toString()) && it.distanceKm.isFinite() && it.distanceKm >= 0 }.sumOf { it.distanceKm }
                    val paid = fuels.filter { it.date.startsWith(m.toString()) && it.amount.isFinite() && it.amount >= 0 }.sumOf { it.amount }
                    CardLabel("${m}: ${fmt(km)} km · ₹${fmt(paid)}")
                }
            }
        }
    }
}

@Composable
private fun AnalyticsPanel(title: String, buckets: List<ChartBucket>, metric: ChartMetric, display: ChartDisplay, accent: Color) {
    ScreenCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = White, fontWeight = FontWeight.Bold)
            val valid = buckets.filter { it.value.isFinite() && it.value >= 0 }.takeLast(7)
            if (valid.isEmpty()) CardLabel("No records for this chart yet.")
            else DashboardChart(valid, metric, display, accent)
        }
    }
}

@Composable
private fun DashboardAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit, modifier: Modifier) {
    Surface(onClick = onClick, modifier = modifier, color = Panel, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, CardBorder)) {
        Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Teal)
            Text(label, color = White, fontSize = 11.sp)
        }
    }
}
