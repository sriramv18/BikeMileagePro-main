package com.sriram.bikemileagepro

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun placeLabel(place: String, lat: Double?, lon: Double?): String =
    place.ifBlank { GeoNames.coords(lat, lon) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripsScreen(
    env: Env, vehicle: Vehicle, trips: List<TripRecord>,
    tripMileage: Map<Long, TripMileage?>, listState: LazyListState,
    onOpenTrip: (Long) -> Unit, onOpenMap: () -> Unit
) {
    val ui = env.ui
    val live = ui.live
    val context = env.context
    val onlineMaps = remember(context) {
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean(ONLINE_TRIP_MAP, true)
    }
    val liveVehicleName = remember(live.vehicleId, env.ui.dataVersion) {
        env.db.vehicles().firstOrNull { it.id == live.vehicleId }?.name ?: ""
    }


    var historyFilter by remember(vehicle.id) { mutableStateOf("All trips") }
    val today = java.time.LocalDate.now()
    var customStart by remember(vehicle.id) { mutableStateOf(today.withDayOfMonth(1)) }
    var customEnd by remember(vehicle.id) { mutableStateOf(today) }
    val filteredTrips = trips.filter { trip -> when (historyFilter) {
        "Custom" -> trip.date.take(10) in customStart.toString()..customEnd.toString()
        "Today" -> trip.date.take(10) == today.toString()
        "This month" -> trip.date.startsWith(java.time.YearMonth.from(today).toString())
        else -> true
    } }
    val visibleStops = remember(live.stops) { displayStops(live.stops) }
    val warming = rememberGpsWarmup(live.state == TripState.IDLE && !ui.waitingForMovement,
        ui.hasLocationPermission && ui.locationEnabled)
    val route = liveRoute(env)
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val gpsReady = ui.hasLocationPermission && ui.locationEnabled
                StatusChip(if (warming) "Preparing GPS…" else if (gpsReady && ui.waitingForMovement) "Detection on" else if (gpsReady) "GPS on" else "GPS unavailable", if (gpsReady) Teal else Red)
            }
        }
        if (!ui.rideNotificationsEnabled) item {
            TextButton(onClick = env.actions::openRideNotificationSettings) { Text("Enable ride notifications") }
        }
        item {
            ScreenCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            CardLabel("Distance")
                            Text("${fmt(live.distanceKm)} km", color = White, fontSize = 37.sp, lineHeight = 43.sp, fontWeight = FontWeight.Bold)
                        }
                        if (live.state == TripState.RUNNING) StatusChip(if (ui.gpsSignalMissing) "GPS issue" else "Live", if (ui.gpsSignalMissing) Orange else Teal)
                        if (live.state == TripState.PAUSED) StatusChip("Paused", Orange)
                    }
                    if (route.isNotEmpty() || ui.waitingForMovement || live.state != TripState.IDLE) {
                        Box(Modifier.fillMaxWidth()) {
                            TripMap(route, onlineMaps, live = true, modifier = Modifier.fillMaxWidth().height(190.dp),
                                kind = tripVehicleKind(env, if (live.state == TripState.IDLE) vehicle.id else live.vehicleId,
                                    liveVehicleName.ifBlank { vehicle.name }))
                            if (live.state == TripState.RUNNING) SpeedBadge(
                                live.speedKmh.takeUnless { ui.gpsSignalMissing }, "Now",
                                Modifier.align(Alignment.BottomEnd).padding(8.dp))
                        }
                        if (ui.waitingForMovement && route.isNotEmpty())
                            TextButton(onClick = onOpenMap) { Text("Open full map") }
                    }
                    else Box(Modifier.fillMaxWidth().heightIn(min = 105.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Route, contentDescription = null, tint = Teal, modifier = Modifier.size(30.dp))
                            CardLabel(if (live.state == TripState.IDLE) "Your route appears here during a trip." else "Waiting for a GPS fix…")
                        }
                    }
                    if (live.state != TripState.IDLE) {
                        TextButton(onClick = onOpenMap) { Text("Open full map") }
                        if (liveVehicleName.isNotBlank()) CardLabel("$liveVehicleName · Max ${live.maxSpeed.toInt()} km/h")
                        val elevation = elevationLabel(live.ascentMeters, live.descentMeters)
                        val idle = live.idleMillis?.let { "Idle ${idleLabel(it / 1000)}" }
                        val measurements = listOfNotNull("Moving ${formatDuration(live.movingMs)}", idle, elevation)
                        if (measurements.isNotEmpty()) CardLabel(measurements.joinToString(" · "))
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScreenMetric("Time", formatDuration(ui.elapsedMs), Modifier.weight(1f), compact = true)
                ScreenMetric("Speed", if (ui.gpsSignalMissing) "—" else live.speedKmh.toInt().toString(), Modifier.weight(1f), "km/h", compact = true)
                ScreenMetric("Moving", formatDuration(live.movingMs), Modifier.weight(1f), compact = true)
            }
        }
        item {
            if (live.state == TripState.IDLE) {
                if (ui.waitingForMovement) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CardLabel(if (ui.gpsSignalMissing) "GPS off · Ride detection enabled" else RideTrackingService.waitingStatus.collectAsState().value)
                        TextButton(onClick = env.actions::disableGpsDetection) { Text("Turn off detection") }
                    }
                } else {
                    Button(
                        onClick = { env.actions.readyToRide(vehicle.id) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Ready to ride") }
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val paused = live.state == TripState.PAUSED
                OutlinedButton(
                    onClick = { if (paused) env.actions.resumeTrip() else env.actions.pauseTrip() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(16.dp)
                ) { Text(if (paused) "Resume" else "Pause") }
                Button(
                    onClick = { env.actions.stopTrip() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = AccentInk)
                ) { Text(stopLabel(live)) }
            }
        }
        if (live.state == TripState.RUNNING) item {
            val remaining = ui.gpsStopRemainingMs
            when {
                ui.gpsSignalMissing -> CardLabel(RideTrackingService.recoveryStatus.collectAsState().value)
                remaining != null -> Column {
                    CardLabel("Auto-save in ${formatDuration(remaining)}")
                    TextButton(onClick = env.actions::keepRecording) { Text("Keep recording") }
                }
            }
        }
        if (live.state != TripState.IDLE && visibleStops.isNotEmpty()) item {
            RideTimeline(visibleStops, live.distanceKm, movingMs = live.movingMs, endName = "Current position")
        }
        item {
            Column {
                Text("Trip history", color = White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                ScreenSegments(listOf("All trips", "Today", "This month", "Custom"), historyFilter, { it }) { historyFilter = it }
                if (historyFilter == "Custom") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { android.app.DatePickerDialog(context, { _, y, m, d -> customStart = java.time.LocalDate.of(y, m + 1, d); if (customEnd < customStart) customEnd = customStart }, customStart.year, customStart.monthValue - 1, customStart.dayOfMonth).show() }, modifier = Modifier.weight(1f)) { Text(customStart.toString()) }
                    OutlinedButton(onClick = { android.app.DatePickerDialog(context, { _, y, m, d -> customEnd = java.time.LocalDate.of(y, m + 1, d); if (customStart > customEnd) customStart = customEnd }, customEnd.year, customEnd.monthValue - 1, customEnd.dayOfMonth).show() }, modifier = Modifier.weight(1f)) { Text(customEnd.toString()) }
                }
                val km = filteredTrips.filter { it.distanceKm.isFinite() && it.distanceKm >= 0 }.sumOf { it.distanceKm }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScreenMetric("Saved rides", filteredTrips.size.toString(), Modifier.weight(1f), compact = true)
                    ScreenMetric("Distance", fmt(km), Modifier.weight(1f), "km", compact = true)
                }
            }
        }
        item { TripDistributionCard(context, filteredTrips) }
        if (filteredTrips.isEmpty()) item { EmptyState("No trips recorded yet", "Tap Ready to ride to record your next trip automatically.") }
        items(filteredTrips, key = { it.id }) { trip ->
            val m = tripMileage[trip.id]
            Surface(color = Panel, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().clickable { onOpenTrip(trip.id) }.padding(12.dp)) {
                val previewRoute by produceState<List<Pair<Double, Double>>>(emptyList(), trip.id) {
                    value = withContext(Dispatchers.IO) { RouteCodec.decode(env.db.tripDetails(vehicle.id, trip.id)?.route.orEmpty()) }
                }
                if (previewRoute.any { it.first.isFinite() && it.second.isFinite() }) RouteMap(previewRoute, height = 100.dp)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(Panel), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Route, tint = Teal, contentDescription = null)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(trip.date, color = White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(
                            placeLabel(trip.startPlace, trip.startLat, trip.startLon) + "  →  " +
                                placeLabel(trip.endPlace, trip.endLat, trip.endLon),
                            color = Muted, fontSize = 12.sp, maxLines = 2
                        )
                        CardLabel(readRideCategory(context, trip))
                        Text("Max ${trip.maxSpeed.toInt()} km/h · ${trip.durationMinutes} min · ${trip.quality}", color = Muted, fontSize = 12.sp)
                        trip.idleSeconds?.let { Text("Idle ${idleLabel(it)}", color = Muted, fontSize = 12.sp) }
                        trip.ascentMeters?.let { StatusChip("▲ ${fmt(it, 0)} m", Teal) }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(fmt(trip.distanceKm, 2) + " km", color = Teal, fontWeight = FontWeight.Bold)
                        if (m != null) {
                            Text(fmt(m.kmPerL, 1) + " km/L", color = Green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(m.source, color = Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
    }
}

private fun idleLabel(seconds: Long): String = if (seconds < 60L) "${seconds} s"
else if (seconds % 60L == 0L) "${seconds / 60} min"
else "${seconds / 60} min ${seconds % 60} s"

private fun elevationLabel(ascent: Double?, descent: Double?): String? =
    if (ascent != null && descent != null) "Climb ${fmt(ascent, 0)} m · Descent ${fmt(descent, 0)} m" else null

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripDetailsScreen(env: Env, trip: TripRecord, mileage: TripMileage?, consumed: Double?, onDeleted: () -> Unit) {
    var choice by remember(trip.id) { mutableStateOf(rideChoice(env.context, trip)) }
    val category = if (choice == "Auto") estimateCategory(trip) else choice
    var startPlace by remember(trip.id) { mutableStateOf(trip.startPlace) }
    var endPlace by remember(trip.id) { mutableStateOf(trip.endPlace) }
    var editFuel by remember(trip.id) { mutableStateOf(false) }
    var fuelText by remember(trip.id) { mutableStateOf(trip.fuelUsedLitres?.let { fmt(it, 2) } ?: "") }
    var fuelError by remember(trip.id) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(trip.id) { mutableStateOf(false) }
    val visibleStops = remember(trip.stops) { displayStops(trip.stops) }
    val route = remember(trip.id, trip.route) { RouteCodec.decode(trip.route) }
    val onlineMaps = rememberOnlineMaps(env)
    var selectedStop by remember(trip.id) { mutableStateOf<Int?>(null) }
    var stopNames by remember(trip.id, visibleStops) { mutableStateOf<Map<Int, String>>(emptyMap()) }

    LaunchedEffect(trip.id, visibleStops) {
        val cache = env.context.getSharedPreferences("trip_address_cache", Context.MODE_PRIVATE)
        for ((index, stop) in visibleStops.withIndex()) {
            val key = "${stop.latitude},${stop.longitude}"
            val name = withContext(Dispatchers.IO) {
                cache.getString(key, null) ?: GeoNames.reverse(
                    env.context, stop.latitude, stop.longitude, streetDetail = true
                )?.also { cache.edit().putString(key, it).apply() }
            }
            if (name != null) stopNames = stopNames + (index to name)
        }
    }

    LaunchedEffect(trip.id) {
        if ((startPlace.isBlank() && trip.startLat != null && trip.startLon != null) ||
            (endPlace.isBlank() && trip.endLat != null && trip.endLon != null)) {
            val (s, e) = withContext(Dispatchers.IO) {
                val s = if (startPlace.isBlank() && trip.startLat != null && trip.startLon != null)
                    GeoNames.reverse(env.context, trip.startLat, trip.startLon) else null
                val e = if (endPlace.isBlank() && trip.endLat != null && trip.endLon != null)
                    GeoNames.reverse(env.context, trip.endLat, trip.endLon) else null
                s to e
            }
            if (s != null) startPlace = s
            if (e != null) endPlace = e
            if (s != null || e != null) env.db.updateTripPlaces(trip.id, startPlace, endPlace)
        }
    }

    val durationSeconds = trip.activeSeconds ?: trip.durationMinutes * 60L
    val avgSpeed = if (trip.totalMs > 0) trip.distanceKm * 3600000 / trip.totalMs else if (durationSeconds > 0) trip.distanceKm * 3600 / durationSeconds else 0.0

    val idle = idleBreakdown(trip.idleSeconds ?: trip.stops.sumOf { it.seconds }, visibleStops)
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(trip.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val mapFrame = Modifier.fillMaxWidth().fillMaxHeight(0.42f)
            .clip(RoundedCornerShape(18.dp)).border(1.dp, TripEdge, RoundedCornerShape(18.dp))
        key(trip.id) {
            val kind = remember(trip.vehicleId, env.ui.dataVersion) {
                tripVehicleKind(env, trip.vehicleId, env.db.vehicles().firstOrNull { it.id == trip.vehicleId }?.name.orEmpty())
            }
            TripMap(route, onlineMaps, visibleStops, selectedStop,
                placeLabel(startPlace, trip.startLat, trip.startLon),
                placeLabel(endPlace, trip.endLat, trip.endLon), mapFrame, kind = kind)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().background(CardGradient, RoundedCornerShape(14.dp))
                .border(1.dp, TripEdge, RoundedCornerShape(14.dp)).padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TripStat("Distance", fmt(trip.distanceKm, 2) + " km")
                Box(Modifier.width(1.dp).height(32.dp).background(TripEdge))
                TripStat("Time", formatDuration(trip.totalMs.takeIf { it > 0 } ?: durationSeconds * 1000))
                Box(Modifier.width(1.dp).height(32.dp).background(TripEdge))
                TripStat("Idle", if (trip.idleSeconds == null && trip.stops.isEmpty()) "—" else idleLabel(idle.totalSeconds))
            }
            CardLabel("Ride type · $category" + if (choice == "Auto") " (automatic estimate)" else " (manual)")
            ScreenSegments(listOf("Auto", "City", "Highway", "Mixed", "Unclassified"), choice, { it }) { picked ->
                env.context.getSharedPreferences("ride_categories", Context.MODE_PRIVATE).edit()
                    .putString(categoryKey(trip), picked).apply()
                choice = picked
                env.bump()
            }
            if (choice == "Auto") CardLabel(if (category == "Unclassified")
                "Insufficient movement data. Choose a ride type above."
                else "Based on moving speed and idle time. Select a type to override.")
            RideTimeline(visibleStops, trip.distanceKm, stopNames, movingMs = trip.movingMs, otherIdleSeconds = idle.otherSeconds,
                startName = startPlace.ifBlank { "Start" }, endName = endPlace.ifBlank { "End" },
                onStopSelected = { selectedStop = if (selectedStop == it) null else it }
            )
            TripLogDownload(env.context, trip)
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                Text(if (expanded) "Hide details" else "More details", color = TripAccent)
            }
            if (expanded) {
                CardLabel(trip.date)
                Text("From: " + startPlace.ifBlank { "Start marker" }, color = White)
                Text("To: " + endPlace.ifBlank { "End marker" }, color = White)
                if (trip.totalMs > 0) {
                    CardLabel("GPS ${trip.quality} · Total ${formatDuration(trip.totalMs)}")
                    CardLabel("Moving ${formatDuration(trip.movingMs)} · Paused ${formatDuration(trip.pausedMs)} · Unknown ${formatDuration(trip.unknownMs)}")
                    if (trip.movingMs > 0) CardLabel("Moving average ${fmt(trip.distanceKm * 3600000 / trip.movingMs, 1)} km/h")
                    when (trip.quality) {
                        "INVALID" -> CardLabel("Distance failed GPS validation. Check the start and end markers.")
                        "PARTIAL" -> CardLabel("Route gaps are unrecorded. Distance may be understated.")
                        else -> Unit
                    }
                } else if (trip.quality == "INVALID") {
                    CardLabel("Legacy trip · Recorded distance is inconsistent with GPS endpoints.")
                } else CardLabel("Legacy trip · GPS quality unverified")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (trip.startLat != null && trip.startLon != null) {
                        TextButton(onClick = { env.actions.openMap(trip.startLat, trip.startLon, "Trip start") }) {
                            Text("OPEN START IN MAPS", color = Teal, fontSize = 12.sp)
                        }
                    }
                    if (trip.endLat != null && trip.endLon != null) {
                        TextButton(onClick = { env.actions.openMap(trip.endLat, trip.endLon, "Trip end") }) {
                            Text("OPEN END", color = Teal, fontSize = 12.sp)
                        }
                    }
                }
                Text("Average speed: " + fmt(avgSpeed, 1) + " km/h", color = White)
                Text("Maximum speed: " + fmt(trip.maxSpeed, 1) + " km/h", color = White)
                if (trip.idleSeconds != null || trip.stops.isNotEmpty()) {
                    val idleSeconds = idle.totalSeconds
                    val share = trip.activeSeconds?.takeIf { it > 0 }?.let { seconds ->
                        " (${(idleSeconds.toDouble() / seconds * 100).roundToInt().coerceIn(0, 100)}% of active time)"
                    }.orEmpty()
                    Text("GPS idle ${idleLabel(idleSeconds)}$share", color = White)
                    CardLabel("Time stationary during tracking, including traffic stops. GPS cannot tell if the engine was running.")
                    if (idle.otherSeconds > 0) CardLabel("Includes ${idleLabel(idle.otherSeconds)} outside listed stops.")
                }
                elevationLabel(trip.ascentMeters, trip.descentMeters)?.let { Text(it, color = White) }
                if (mileage != null) {
                    Text(
                        "Mileage: " + fmt(mileage.kmPerL, 2) + " km/L (" + mileage.source + ")", color = Green, fontWeight = FontWeight.Bold
                    )
                    val fuelLabel = if (trip.fuelUsedLitres == null) "Estimated fuel" else "Recorded fuel"
                    Text("$fuelLabel: ${fmt(trip.fuelUsedLitres ?: (trip.distanceKm / mileage.kmPerL), 3)} L", color = Muted, fontSize = 12.sp)
                } else {
                    val reason = if (trip.quality != "COMPLETE") "GPS distance is unverified. Trip mileage is unavailable."
                        else "Set up the virtual tank or enter the litres consumed on this ride."
                    Text(reason, color = Muted, fontSize = 12.sp)
                }
                if (mileage == null && consumed != null) {
                    val label = if (trip.fuelUsedLitres != null) "Recorded fuel" else "Estimated fuel · recorded distance only"
                    Text("$label · ${fmt(consumed, 3)} L", color = White)
                }
                TextButton(onClick = { editFuel = !editFuel }) { Text(if (editFuel) "Cancel" else "Correct measured fuel") }
                if (editFuel) {
                DarkField("Actual fuel used on this trip (litres, optional)", fuelText, { fuelText = it }, KeyboardType.Decimal)
                fuelError?.let { Text(it, color = Red, fontSize = 12.sp) }
                OutlinedButton(onClick = {
                    val trimmed = fuelText.trim()
                    if (trimmed.isEmpty()) {
                        env.db.updateTripFuelUsed(trip.id, null); fuelError = null; editFuel = false; env.bump()
                    } else {
                        val v = trimmed.toDoubleOrNull()
                        if (v == null || !v.isFinite() || v <= 0.0) fuelError = "Enter litres greater than zero."
                        else { env.db.updateTripFuelUsed(trip.id, v); fuelError = null; editFuel = false; env.bump() }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("SAVE FUEL USED", color = Teal) }
                Text(
                    "Use only fuel consumed on this ride. A full-tank refill can cover several trips.",
                    color = Muted, fontSize = 12.sp
                )
                }
                TextButton(onClick = { confirmDelete = true }) { Text("Delete trip", color = Red) }
            }
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        containerColor = Panel,
        title = { Text("Delete this trip?", color = White, fontWeight = FontWeight.Bold) },
        text = { Text("This cannot be undone.", color = Muted) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                env.db.deleteTrip(trip.id)
                env.bump()
                onDeleted()
            }) { Text("DELETE", color = Orange) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("CANCEL", color = Teal) } }
    )
}


@Composable
private fun liveRoute(env: Env): List<Pair<Double, Double>> {
    val live = env.ui.live
    var route by remember(live.uid) { mutableStateOf(emptyList<Pair<Double, Double>>()) }
    LaunchedEffect(live.uid, live.lastFixAt) {
        if (live.uid.isNotEmpty()) {
            route = withContext(Dispatchers.IO) { env.db.activePoints(live.uid) }
        }
    }
    val preview by RideTrackingService.waitingPosition.collectAsState()
    return if (live.state == TripState.IDLE && env.ui.waitingForMovement) listOfNotNull(preview) else route
}

@Composable
private fun rememberOnlineMaps(env: Env): Boolean = remember(env.context) {
    env.context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean(ONLINE_TRIP_MAP, true)
}

@Composable
internal fun LiveTripMapScreen(env: Env, vehicle: Vehicle) {
    val live = env.ui.live
    val visibleStops = remember(live.stops) { displayStops(live.stops) }
    val kind = remember(live.vehicleId, vehicle.id, env.ui.dataVersion) {
        val current = env.db.vehicles().firstOrNull { it.id == live.vehicleId } ?: vehicle
        tripVehicleKind(env, current.id, current.name)
    }
    FullMapPanel(
        liveRoute(env), rememberOnlineMaps(env), live = true, kind = kind, stops = visibleStops,
        summary = {
            ScreenMetric("Distance", fmt(live.distanceKm, 2), Modifier.weight(1f), "km", compact = true)
            ScreenMetric("Time", formatDuration(env.ui.elapsedMs), Modifier.weight(1f), compact = true)
            ScreenMetric("Speed", if (env.ui.gpsSignalMissing) "—" else fmt(live.speedKmh, 0), Modifier.weight(1f), "km/h", compact = true)
        },
        controls = {
            if (live.state != TripState.IDLE) {
                if (env.ui.gpsSignalMissing) CardLabel(RideTrackingService.recoveryStatus.collectAsState().value)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { if (live.state == TripState.PAUSED) env.actions.resumeTrip() else env.actions.pauseTrip() },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (live.state == TripState.PAUSED) "Resume" else "Pause") }
                    Button(onClick = env.actions::stopTrip, modifier = Modifier.weight(1f)) { Text(stopLabel(live)) }
                }
            } else if (env.ui.waitingForMovement) {
                CardLabel(if (env.ui.gpsSignalMissing) "GPS off · Ride detection enabled" else RideTrackingService.waitingStatus.collectAsState().value)
                TextButton(onClick = env.actions::disableGpsDetection) { Text("Turn off detection") }
            } else CardLabel("Trip ended")
        }
    ) {
        CardLabel("Max speed ${fmt(live.maxSpeed, 0)} km/h")
        live.idleMillis?.let { CardLabel("Idle ${idleLabel(it / 1000)}") }
        RideTimeline(visibleStops, live.distanceKm, movingMs = live.movingMs, endName = "Current position")
        elevationLabel(live.ascentMeters, live.descentMeters)?.let { CardLabel(it) }


    }
}

@Composable
private fun RideTimeline(
    stops: List<RideStop>, totalKm: Double, stopNames: Map<Int, String> = emptyMap(),
    movingMs: Long,
    startName: String = "Start", endName: String = "End", otherIdleSeconds: Long = 0L, onStopSelected: ((Int) -> Unit)? = null
) {
    if (stops.isEmpty() && otherIdleSeconds == 0L && totalKm <= 0.0) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Trip timeline", Modifier.weight(1f), color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Avg moving speed", color = Muted, fontSize = 12.sp)
        }
        stops.forEachIndexed { index, stop ->
            val previousKm = stops.getOrNull(index - 1)?.distanceKm ?: 0.0
            val from = if (index == 0) startName else stopNames[index - 1] ?: "Stop $index"
            val place = stopNames[index]
            val stopNumber = index + 1
            val destination = place ?: "Stop $stopNumber"
            val km = (stop.distanceKm - previousKm).coerceAtLeast(0.0)
            LegCard(stopNumber, "$from → $destination", km, stop.seconds,
                legAverage(km, stops.getOrNull(index - 1), stop.movingMs),
                onStopSelected?.let { select -> { select(index) } })
        }
        val lastLegKm = totalKm - (stops.lastOrNull()?.distanceKm ?: 0.0)
        if (lastLegKm >= 0.01) {
            val from = if (stops.isEmpty()) startName else stopNames[stops.lastIndex] ?: "Stop ${stops.size}"
            LegCard(stops.size + 1, "$from → $endName", lastLegKm, null, legAverage(lastLegKm, stops.lastOrNull(), movingMs))
        }
        if (otherIdleSeconds > 0L) {
            RideTimelineRow("Other idle · Includes short stops", idleLabel(otherIdleSeconds))
        }
    }
}

@Composable
private fun RideTimelineRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    val modifier = Modifier.fillMaxWidth()
    Surface(
        modifier = if (onClick == null) modifier else modifier.clickable(onClick = onClick),
        color = Panel, shape = RoundedCornerShape(12.dp)
    ) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, modifier = Modifier.weight(1f), color = White, fontSize = 12.sp)
            Text(value, color = Teal, fontSize = 12.sp)
        }
    }
}

@Composable
private fun FullMapPanel(
    route: List<Pair<Double, Double>>, onlineMaps: Boolean, live: Boolean, kind: String,
    summary: @Composable RowScope.() -> Unit,
    stops: List<RideStop> = emptyList(),
    selectedStop: Int? = null,
    controls: @Composable ColumnScope.() -> Unit = {},
    details: @Composable ColumnScope.() -> Unit
) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TripMap(route, onlineMaps, live = live, kind = kind, modifier = Modifier.fillMaxWidth().weight(1f),
            stops = stops, selectedStop = selectedStop)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val detailsHeight = maxHeight * 0.52f
            Surface(color = NavigationPanel, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = summary)
                    controls()
                    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(if (expanded) "Hide trip details" else "Show trip details")
                    }
                    if (expanded) Column(
                        Modifier.fillMaxWidth().heightIn(max = detailsHeight).verticalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = details
                    )
                }
            }
        }
    }
}


private fun categoryKey(t: TripRecord) = "ride:${t.vehicleId}:${t.id}:${t.uid}"

private fun rideChoice(context: Context, trip: TripRecord): String {
    val prefs = context.getSharedPreferences("ride_categories", Context.MODE_PRIVATE)
    val saved = prefs.getString(categoryKey(trip), null)
        ?: trip.uid.takeIf { it.isNotBlank() }?.let { prefs.getString(it, null) }
    return saved?.takeIf { it in listOf("City", "Highway", "Mixed", "Unclassified") } ?: "Auto"
}

private fun estimateCategory(trip: TripRecord): String {
    val idle = trip.idleSeconds ?: 0L
    val moving = trip.movingMs.takeIf { it > 0 } ?: if (trip.quality == "LEGACY")
        ((trip.activeSeconds ?: trip.durationMinutes * 60L) - idle).coerceAtLeast(0L) * 1000L else 0L
    return RidePattern.estimate(trip.distanceKm, moving, idle, trip.quality)
}

private fun readRideCategory(context: Context, trip: TripRecord): String =
    rideChoice(context, trip).let { if (it == "Auto") estimateCategory(trip) else it }

@Composable
private fun TripDistributionCard(context: Context, trips: List<TripRecord>) {
    val categories = listOf("City", "Highway", "Mixed", "Unclassified")
    val colors = if (darkAppearance) listOf(Teal, Color(0xFFFF8A34), Color(0xFFFF3485), Muted) else listOf(Teal, Color(0xFF5FA88F), Color(0xFFE0A526), Color(0xFFB6C8C0))
    val valid = trips.filter { it.distanceKm.isFinite() && it.distanceKm > 0 }
    val distances = categories.map { category -> valid.filter { readRideCategory(context, it) == category }.sumOf { it.distanceKm } }
    val total = distances.sum()
    ScreenCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Trip distribution", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(116.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        val stroke = 17.dp.toPx()
                        val diameter = size.minDimension - stroke
                        val top = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2)
                        val arcSize = androidx.compose.ui.geometry.Size(diameter, diameter)
                        if (total <= 0) drawArc(CardBorder, 0f, 360f, false, topLeft = top, size = arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        else {
                            var angle = -90f
                            distances.forEachIndexed { index, km ->
                                val sweep = (km / total * 360).toFloat()
                                if (sweep > 0) drawArc(colors[index], angle, sweep, false, topLeft = top, size = arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                                angle += sweep
                            }
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(fmt(total, 0), color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        CardLabel("km")
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    categories.forEachIndexed { index, category ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(colors[index]))
                            Text(category, Modifier.weight(1f), color = White, fontSize = 12.sp)
                            Text(if (total > 0) fmt(distances[index] / total * 100, 0) + "%" else "—", color = White, fontSize = 12.sp)
                        }
                    }
                }
            }
            CardLabel(if (total <= 0) "Record a ride to see distribution." else "Distance by ride type · includes automatic estimates and manual selections.")
        }
    }
}

@Composable
private fun TripLogDownload(context: Context, trip: TripRecord) {
    val scope = rememberCoroutineScope()
    var available by remember(trip.id, trip.uid) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(trip.id, trip.uid) {
        available = withContext(Dispatchers.IO) { GpsLog.available(context, trip.uid) }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    if (GpsLog.available(context, trip.uid)) {
                        GpsLog.export(context, trip.uid, uri)
                    } else {
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                            SavedTripCsv.write(it, trip.route, trip.distanceKm, trip.durationMinutes,
                                trip.totalMs, trip.unknownMs, trip.stops.size, trip.quality)
                        }
                    }
                }.isSuccess
            }
            android.widget.Toast.makeText(context,
                if (ok) "GPS log saved" else "Could not save GPS log. Try another folder.",
                android.widget.Toast.LENGTH_LONG).show()
        }
    }
    when (available) {
        true -> OutlinedButton(
            onClick = { save.launch("MotorPulse-trip-${trip.id}-GPS.csv") },
            modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, TripAccent),
            shape = RoundedCornerShape(12.dp)
        ) { Text("↓  Download GPS log (CSV)", color = TripAccent) }
        false -> {
            OutlinedButton(
                onClick = { save.launch("MotorPulse-trip-${trip.id}-saved.csv") },
                modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, TripAccent),
                shape = RoundedCornerShape(12.dp)
            ) { Text("↓  Download saved trip (CSV)", color = TripAccent) }
            CardLabel(if (trip.route.isBlank()) "Trip summary only. No route points saved."
                else "Saved points only. GPS rejection reasons are unavailable.")
        }
        null -> Unit
    }
}

internal val TripAccent: Color get() = if (darkAppearance) Color(0xFF20E6D5) else Color(0xFF006A55)
private val TripEdge: Color get() = TripAccent.copy(alpha = if (darkAppearance) 0.40f else 0.22f)

@Composable
private fun RowScope.TripStat(label: String, value: String) {
    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value, color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

@Composable
private fun LegCard(number: Int, label: String, km: Double, idle: Long?, average: Double?, select: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(CardGradient).border(1.dp, TripEdge, shape)
        .then(if (select == null) Modifier else Modifier.clickable(onClick = select))
        .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(24.dp, 30.dp), contentAlignment = Alignment.TopCenter) {
            val tint = TripAccent
            androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                val radius = size.width / 2
                drawCircle(tint, radius, androidx.compose.ui.geometry.Offset(radius, radius))
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(0.12f * size.width, radius * 1.6f)
                    lineTo(radius, size.height)
                    lineTo(0.88f * size.width, radius * 1.6f)
                    close()
                }, tint)
            }
            Text(number.toString(), Modifier.padding(top = 4.dp), color = Ink,
                fontSize = if (number < 100) 11.sp else 9.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            Text(label, color = White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp)
            Text(fmt(km, 2) + " km" + (idle?.let { "  ·  Idle " + idleLabel(it) } ?: ""),
                color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        SpeedBadge(average, "Avg")
    }
}

@Composable
private fun SpeedBadge(speed: Double?, label: String, modifier: Modifier = Modifier) {
    val diameter = if (label == "Avg") 42.dp else 56.dp
    Column(modifier.sizeIn(minWidth = diameter, minHeight = diameter)
        .background(Color(0xFF006B58), CircleShape).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (label != "Avg") Text(label, color = Color.White, fontSize = 12.sp, lineHeight = 11.sp)
        Text(speed?.let { fmt(it, 0) } ?: "—", color = Color.White, fontSize = 16.sp,
            lineHeight = 18.sp, fontWeight = FontWeight.Bold)
        Text("km/h", color = Color.White, fontSize = 12.sp, lineHeight = 11.sp)
    }
}

private fun stopLabel(trip: ActiveTrip): String =
    if (TripMinimum.reached(trip.distanceKm, trip.movingMs)) "Stop & save" else "Stop & discard"
