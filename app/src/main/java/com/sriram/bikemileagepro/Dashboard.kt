package com.sriram.bikemileagepro

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Timeline
import android.content.Context
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun DashboardScreen(
    env: Env, vehicle: Vehicle, overall: Double, totalKm: Double, spend: Double,
    fuels: List<FuelRecord>, trips: List<TripRecord>, intervals: List<FuelInterval>,
    tripMileage: Map<Long, TripMileage?>, onOpenTrips: () -> Unit, onOpenFuel: () -> Unit,
    onOpenVehicle: () -> Unit
) {
    val live = env.ui.live

    // Tab state: 0 for Summary, 1 for Charts
    var selectedTab by remember { mutableStateOf(0) }

    // Chart preferences survive app restarts and are shared with Settings.
    val chartPrefs = remember { env.context.getSharedPreferences("app_settings", Context.MODE_PRIVATE) }
    var metric by remember {
        mutableStateOf(ChartMetric.entries.firstOrNull { it.name == chartPrefs.getString("chart_metric", "MILEAGE") } ?: ChartMetric.MILEAGE)
    }
    var period by remember {
        mutableStateOf(Period.entries.firstOrNull { it.name == chartPrefs.getString("chart_period", "DAY") } ?: Period.DAY)
    }
    var chartDisplay by remember {
        mutableStateOf(ChartDisplay.entries.firstOrNull { it.name == chartPrefs.getString("chart_display", "BAR") } ?: ChartDisplay.BAR)
    }

    val buckets = remember(metric, period, intervals, trips, fuels) {
        val all = when (metric) {
            ChartMetric.MILEAGE -> MileageCalc.mileageBuckets(intervals, period, trips)
            ChartMetric.DISTANCE -> MileageCalc.distanceBuckets(trips, period)
            ChartMetric.SPEND -> MileageCalc.spendBuckets(fuels, period)
            ChartMetric.TRIPS -> MileageCalc.tripBuckets(trips, period)
        }
        all.takeLast(when (period) { Period.DAY -> 10; Period.MONTH -> 12; Period.YEAR -> 6 })
    }

    val mileageByFuel = remember(intervals) { MileageCalc.mileageByFuelId(intervals) }
    val today = remember { java.time.LocalDate.now().toString() }
    var selectedDate by remember {
        mutableStateOf(chartPrefs.getString("dashboard_selected_day", today) ?: today)
    }
    val dailySummary = remember(selectedDate, trips, fuels, intervals) {
        MileageCalc.dailySummary(selectedDate, trips, fuels, intervals)
    }
    val lastOdo = fuels.lastOrNull()?.odometerKm

    // Calculate total running time in minutes for this vehicle
    val totalMinutes = trips.sumOf { it.durationMinutes }
    val runHours = totalMinutes / 60
    val runMins = totalMinutes % 60

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            DashboardHero(
                vehicleName = vehicle.name,
                onOpenVehicle = onOpenVehicle
            )
        }
        if (live.state != TripState.IDLE) {
            item {
                if (live.state == TripState.RUNNING) StatusChip("● TRACKING", Teal)
                else StatusChip("❚❚ PAUSED", Orange)
            }
        }
        if (selectedTab == 0) {
            item { BikePhotoCard(vehicle.name, onEnterModel = onOpenVehicle) }
        }

        // Tab Selector (Summary vs Charts)
        item {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Panel,
                contentColor = Teal,
                indicator = {}
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Summary", fontWeight = FontWeight.Bold, color = if (selectedTab == 0) Teal else Muted) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Charts", fontWeight = FontWeight.Bold, color = if (selectedTab == 1) Teal else Muted) }
                )
            }
        }

        if (selectedTab == 0) {
            // ================= SUMMARY TAB =================
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp), color = Panel,
                    border = BorderStroke(1.dp, Color(0xFF254357))
                ) {
                    Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF183750), Panel))).padding(20.dp)) {
                        Text("OVERALL FUEL MILEAGE", color = Muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(if (overall > 0) fmt(overall) else "--", color = Teal, fontSize = 54.sp, fontWeight = FontWeight.ExtraBold)
                            Text(" km/L", Modifier.padding(bottom = 9.dp), color = White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            when {
                                intervals.isNotEmpty() -> "${intervals.size} full-tank interval(s) · total km ÷ total litres"
                                overall > 0 -> "Based on trips with recorded fuel used"
                                else -> "Log two full tanks with increasing odometer readings, or record fuel used on a trip."
                            },
                            color = Muted, fontSize = 11.sp
                        )
                        Spacer(Modifier.height(15.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricPill("TOTAL RIDE KM", fmt(totalKm) + " km", Modifier.weight(1f))
                            MetricPill("RUNNING TIME", "${runHours}h ${runMins}m", Modifier.weight(1f))
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("FUEL SPEND", "₹${spend.toInt()}", "All recorded fill-ups", Modifier.weight(1f), Orange)
                    StatCard(
                        "LAST ODOMETER", lastOdo?.let { fmt(it, 0) + " km" } ?: "Not set",
                        "Latest service reading", Modifier.weight(1f), Teal
                    )
                }
            }
            item {
                Surface(color = Panel, shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Mileage per fuel top-up", color = White, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = onOpenFuel) { Text("ALL", color = Teal, fontSize = 11.sp) }
                        }
                        if (fuels.isEmpty()) {
                            Text("No fuel entries yet.", color = Muted, fontSize = 11.sp)
                        }
                        fuels.asReversed().take(5).forEach { f ->
                            val m = mileageByFuel[f.id]
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(f.date.take(10), color = White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        fmt(f.litres, 2) + " L · " + (if (f.fullTank) "full tank" else "partial fill") +
                                            " · " + fmt(f.odometerKm, 0) + " km",
                                        color = Muted, fontSize = 10.sp
                                    )
                                }
                                Text(
                                    if (m != null) fmt(m, 2) + " km/L" else if (f.fullTank) "baseline" else "—",
                                    color = if (m != null) Green else Muted, fontWeight = FontWeight.Bold, fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }
            item {
                Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
                    Row(Modifier.fillMaxWidth().clickable { onOpenTrips() }.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Route, tint = Teal, contentDescription = null, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Track your next ride", color = White, fontWeight = FontWeight.Bold)
                            Text("GPS distance, route, speed and duration", color = Muted, fontSize = 11.sp)
                        }
                        Text("OPEN  →", color = Teal, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            // ================= CHARTS TAB =================
            item {
                DailyActivityCard(
                    summary = dailySummary,
                    selectedDate = selectedDate,
                    onSelectDate = { selectedDate = it; chartPrefs.edit().putString("dashboard_selected_day", it).apply() }
                )
            }
            item {
                Surface(color = Panel, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Color(0xFF20384B))) {
                    Column(Modifier.fillMaxWidth().padding(17.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Trends", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                Text("${metric.label} (${metric.unit}) by ${period.label.lowercase()}", color = Muted, fontSize = 11.sp)
                            }
                            Icon(Icons.Default.Timeline, tint = Teal, contentDescription = null)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ChartMetric.entries.forEach { m ->
                                FilterChip(
                                    selected = metric == m, onClick = { metric = m; chartPrefs.edit().putString("chart_metric", m.name).apply() },
                                    label = { Text(m.label, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF1C4951), selectedLabelColor = Teal, labelColor = Muted
                                    )
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Period.entries.forEach { p ->
                                FilterChip(
                                    selected = period == p, onClick = { period = p; chartPrefs.edit().putString("chart_period", p.name).apply() },
                                    label = { Text(p.label, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF1C4951), selectedLabelColor = Teal, labelColor = Muted
                                    )
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Chart style", color = Muted, fontSize = 11.sp)
                            ChartDisplay.entries.forEach { display ->
                                FilterChip(
                                    selected = chartDisplay == display,
                                    onClick = {
                                        chartDisplay = display
                                        chartPrefs.edit().putString("chart_display", display.name).apply()
                                    },
                                    label = { Text(display.label, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF1C4951),
                                        selectedLabelColor = Teal, labelColor = Muted
                                    )
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (buckets.isEmpty()) {
                            Text(
                                when (metric) {
                                    ChartMetric.MILEAGE -> "Log two full tanks or record fuel used on a trip."
                                    ChartMetric.DISTANCE -> "Distance appears after you save a trip."
                                    ChartMetric.SPEND -> "Spend appears after you save a fuel entry."
                                    ChartMetric.TRIPS -> "Trip count appears after you save a trip."
                                },
                                color = Muted, fontSize = 11.sp
                            )
                        } else {
                            if (chartDisplay == ChartDisplay.BAR) {
                                BarChart(buckets, when (metric) {
                                ChartMetric.MILEAGE -> 1
                                ChartMetric.TRIPS -> 0
                                else -> 0
                            })
                            } else {
                                LineChart(buckets, if (metric == ChartMetric.MILEAGE) 1 else 0)
                            }
                            Text("${buckets.size} ${period.label.lowercase()}(s) shown · ${metric.unit}", color = Muted, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun DailyActivityCard(
    summary: DailyActivitySummary,
    selectedDate: String,
    onSelectDate: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Surface(
        color = Panel,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Color(0xFF254357))
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Daily activity", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("Mileage, distance, fuel spend and trip activity", color = Muted, fontSize = 11.sp)
                }
                OutlinedButton(onClick = {
                    val date = runCatching { java.time.LocalDate.parse(selectedDate) }.getOrElse { java.time.LocalDate.now() }
                    android.app.DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            onSelectDate(java.time.LocalDate.of(year, month + 1, day).toString())
                        },
                        date.year, date.monthValue - 1, date.dayOfMonth
                    ).show()
                }) { Text(selectedDate, color = Teal, fontSize = 11.sp) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DailyStat("DISTANCE", fmt(summary.distanceKm, 2) + " km", Teal, Modifier.weight(1f))
                DailyStat("MILEAGE", summary.mileageKmPerL?.let { fmt(it, 1) + " km/L" } ?: "--", Green, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DailyStat("FUEL SPEND", "₹" + fmt(summary.fuelSpend, 0), Orange, Modifier.weight(1f))
                DailyStat("TRIPS", summary.tripsStarted.toString(), White, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TripCountPill("Started", summary.tripsStarted, Teal)
                TripCountPill("Completed", summary.tripsEnded, Green)
            }
            Text(
                "Distance is grouped by trip start date. Completion date is estimated from the saved start time plus trip duration.",
                color = Muted, fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun DailyStat(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Surface(modifier, color = Color(0xFF102432), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = Muted, fontSize = 9.sp, letterSpacing = 1.sp)
            Text(value, color = tint, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun TripCountPill(label: String, count: Int, tint: Color) {
    Surface(color = Color(0xFF102432), shape = RoundedCornerShape(50)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$label: ", color = Muted, fontSize = 11.sp)
            Text(count.toString(), color = tint, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
}


@Composable
private fun DashboardHero(vehicleName: String, onOpenVehicle: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Open vehicle", onClick = onOpenVehicle)
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0xFF195C88), Ink),
                    center = Offset(size.width * 0.53f, size.height * 0.52f),
                    radius = size.width * 0.57f
                )
            )
            val center = Offset(size.width * 0.75f, size.height * 0.60f)
            for (ring in 0..3) {
                drawCircle(
                    color = Color(0xFF2589BD).copy(alpha = 0.23f),
                    radius = size.width * (0.20f + ring * 0.095f),
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 27.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text("BIKE MILEAGE PRO", color = Muted, fontSize = 14.sp)
            Text(
                "Dashboard", color = White, fontSize = 39.sp, lineHeight = 46.sp,
                fontFamily = DashboardFont, fontWeight = FontWeight.Bold
            )
            Text(vehicleName.uppercase(), color = Color(0xFF62A6FF), fontSize = 15.sp)
            Spacer(Modifier.height(5.dp))
            Box(Modifier.width(64.dp).height(4.dp).clip(RoundedCornerShape(50)).background(Color(0xFFF04449)))
        }
    }
}
