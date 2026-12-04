package com.sriram.bikemileagepro

import android.content.Context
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
    tripMileage: Map<Long, TripMileage?>, overall: Double, listState: LazyListState,
    onOpenVehicle: () -> Unit, onOpenTrip: (Long) -> Unit, onOpenMap: () -> Unit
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

    val isBluetoothConnected = ui.obdState == ObdState.ECU_READY || ui.obdState == ObdState.ADAPTER_READY

    val route = liveRoute(env)
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val gpsReady = ui.hasLocationPermission && ui.locationEnabled
                StatusChip(if (gpsReady) "GPS on" else "GPS unavailable", if (gpsReady) Teal else Red)
                FilterChip(
                    selected = isBluetoothConnected, onClick = onOpenVehicle,
                    label = { Text(if (isBluetoothConnected) "Vehicle connected" else "Connect vehicle") },
                    shape = RoundedCornerShape(50)
                )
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
                        if (live.state == TripState.RUNNING) StatusChip("Live", Teal)
                        if (live.state == TripState.PAUSED) StatusChip("Paused", Orange)
                    }
                    if (route.isNotEmpty()) TripMap(route, onlineMaps, live = true, height = 180.dp)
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
                        val measurements = listOfNotNull(idle, elevation)
                        if (measurements.isNotEmpty()) CardLabel(measurements.joinToString(" · "))
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScreenMetric("Time", formatDuration(ui.elapsedMs), Modifier.weight(1f), compact = true)
                ScreenMetric("Speed", live.speedKmh.toInt().toString(), Modifier.weight(1f), "km/h", compact = true)
                val estimate = overall.takeIf { it > 0 && live.state != TripState.IDLE && live.vehicleId == vehicle.id }
                ScreenMetric("Mileage est.", estimate?.let { fmt(it) } ?: "—", Modifier.weight(1f), "km/L", compact = true)
            }
        }
        item {
            if (live.state == TripState.IDLE) {
                Button(
                    onClick = { env.actions.startTrip(vehicle.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = isBluetoothConnected, shape = RoundedCornerShape(16.dp)
                ) {
                    Text(if (isBluetoothConnected) "Start trip" else "Connect Bluetooth to start")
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
                ) { Text("Stop trip") }
            }
        }
        item { CardLabel("Recent trips") }
        if (trips.isEmpty()) item { EmptyState("No trips recorded yet", "Connect your bike via Bluetooth in phone settings and start a ride.") }
        items(trips, key = { it.id }) { trip ->
            val m = tripMileage[trip.id]
            Surface(color = Panel, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().clickable { onOpenTrip(trip.id) }.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF1A3A45)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Route, tint = Teal, contentDescription = null)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(trip.date, color = White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(
                            placeLabel(trip.startPlace, trip.startLat, trip.startLon) + "  →  " +
                                placeLabel(trip.endPlace, trip.endLat, trip.endLon),
                            color = Muted, fontSize = 10.sp, maxLines = 2
                        )
                        Text("Max ${trip.maxSpeed.toInt()} km/h · ${trip.durationMinutes} min", color = Muted, fontSize = 10.sp)
                        trip.ascentMeters?.let { StatusChip("▲ ${fmt(it, 0)} m", Teal) }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(fmt(trip.distanceKm, 2) + " km", color = Teal, fontWeight = FontWeight.Bold)
                        if (m != null) {
                            Text(fmt(m.kmPerL, 1) + " km/L", color = Green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(m.source, color = Muted, fontSize = 9.sp)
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
internal fun TripDetailsScreen(env: Env, trip: TripRecord, mileage: TripMileage?, onDeleted: () -> Unit) {
    var startPlace by remember(trip.id) { mutableStateOf(trip.startPlace) }
    var endPlace by remember(trip.id) { mutableStateOf(trip.endPlace) }
    var fuelText by remember(trip.id) { mutableStateOf(trip.fuelUsedLitres?.let { fmt(it, 2) } ?: "") }
    var fuelError by remember(trip.id) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(trip.id) { mutableStateOf(false) }
    val route = remember(trip.id, trip.route) { RouteCodec.decode(trip.route) }
    val onlineMaps = rememberOnlineMaps(env)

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
    val avgSpeed = if (durationSeconds > 0) trip.distanceKm * 3600 / durationSeconds else 0.0

    FullMapPanel(
        route, onlineMaps, live = false,
        summary = {
            ScreenMetric("Distance", fmt(trip.distanceKm, 2), Modifier.weight(1f), "km", compact = true)
            ScreenMetric("Time", formatDuration(durationSeconds * 1000), Modifier.weight(1f), compact = true)
            ScreenMetric("Mileage", mileage?.let { fmt(it.kmPerL) } ?: "—", Modifier.weight(1f), "km/L", compact = true)
        }
    ) {
        CardLabel(trip.date)
        Text("From: " + placeLabel(startPlace, trip.startLat, trip.startLon), color = White)
        Text("To: " + placeLabel(endPlace, trip.endLat, trip.endLon), color = White)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (trip.startLat != null && trip.startLon != null) {
                TextButton(onClick = { env.actions.openMap(trip.startLat, trip.startLon, "Trip start") }) {
                    Text("OPEN START IN MAPS", color = Teal, fontSize = 11.sp)
                }
            }
            if (trip.endLat != null && trip.endLon != null) {
                TextButton(onClick = { env.actions.openMap(trip.endLat, trip.endLon, "Trip end") }) {
                    Text("OPEN END", color = Teal, fontSize = 11.sp)
                }
            }
        }
        Text("Average speed: " + fmt(avgSpeed, 1) + " km/h", color = White)
        Text("Maximum speed: " + fmt(trip.maxSpeed, 1) + " km/h", color = White)
        trip.idleSeconds?.let { idle ->
            val share = trip.activeSeconds?.takeIf { it > 0 }?.let { seconds ->
                " (${(idle.toDouble() / seconds * 100).roundToInt().coerceIn(0, 100)}% of trip)"
            }.orEmpty()
            Text("Idle ${idleLabel(idle)}$share", color = White)
        }
        elevationLabel(trip.ascentMeters, trip.descentMeters)?.let { Text(it, color = White) }
        if (mileage != null) {
            Text(
                "Mileage: " + fmt(mileage.kmPerL, 2) + " km/L (" + mileage.source + ")", color = Green, fontWeight = FontWeight.Bold
            )
            val litres = trip.distanceKm / mileage.kmPerL
            Text("Fuel for this trip: " + fmt(litres, 2) + " L" + if (mileage.source == "Actual") "" else " (estimated)", color = Muted, fontSize = 12.sp)
        } else {
            Text("Mileage: not available yet — add two full-tank fuel entries or enter the litres used below.", color = Muted, fontSize = 12.sp)
        }
        DarkField("Actual fuel used on this trip (litres, optional)", fuelText, { fuelText = it }, KeyboardType.Decimal)
        fuelError?.let { Text(it, color = Red, fontSize = 11.sp) }
        OutlinedButton(onClick = {
            val trimmed = fuelText.trim()
            if (trimmed.isEmpty()) {
                env.db.updateTripFuelUsed(trip.id, null); fuelError = null; env.bump()
            } else {
                val v = trimmed.toDoubleOrNull()
                if (v == null || !v.isFinite() || v <= 0.0) fuelError = "Enter litres greater than zero."
                else { env.db.updateTripFuelUsed(trip.id, v); fuelError = null; env.bump() }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("SAVE FUEL USED", color = Teal) }
        Text(
            "Without litres, mileage is an estimate from your full-tank fuel entries; it cannot be measured per trip from GPS alone.",
            color = Muted, fontSize = 10.sp
        )
        TextButton(onClick = { confirmDelete = true }) { Text("Delete trip", color = Red) }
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
            route = withContext(Dispatchers.IO) { RouteCodec.sample(env.db.activePoints(live.uid)) }
        }
    }
    return route
}

@Composable
private fun rememberOnlineMaps(env: Env): Boolean = remember(env.context) {
    env.context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean(ONLINE_TRIP_MAP, true)
}

@Composable
internal fun LiveTripMapScreen(env: Env, averageMileage: Double?) {
    val live = env.ui.live
    FullMapPanel(
        liveRoute(env), rememberOnlineMaps(env), live = true,
        summary = {
            ScreenMetric("Distance", fmt(live.distanceKm, 2), Modifier.weight(1f), "km", compact = true)
            ScreenMetric("Time", formatDuration(env.ui.elapsedMs), Modifier.weight(1f), compact = true)
            ScreenMetric("Speed", fmt(live.speedKmh, 0), Modifier.weight(1f), "km/h", compact = true)
        }
    ) {
        CardLabel("Max speed ${fmt(live.maxSpeed, 0)} km/h")
        live.idleMillis?.let { CardLabel("Idle ${idleLabel(it / 1000)}") }
        elevationLabel(live.ascentMeters, live.descentMeters)?.let { CardLabel(it) }
        averageMileage?.let { CardLabel("Estimated mileage ${fmt(it)} km/L") }
        if (live.state != TripState.IDLE) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { if (live.state == TripState.PAUSED) env.actions.resumeTrip() else env.actions.pauseTrip() },
                    modifier = Modifier.weight(1f)
                ) { Text(if (live.state == TripState.PAUSED) "Resume" else "Pause") }
                Button(onClick = env.actions::stopTrip, modifier = Modifier.weight(1f)) { Text("Stop & save") }
            }
        } else CardLabel("Trip ended")
    }
}

@Composable
private fun FullMapPanel(
    route: List<Pair<Double, Double>>, onlineMaps: Boolean, live: Boolean,
    summary: @Composable RowScope.() -> Unit, details: @Composable ColumnScope.() -> Unit
) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TripMap(route, onlineMaps, live = live, modifier = Modifier.fillMaxWidth().weight(1f))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val detailsHeight = maxHeight * 0.52f
            Surface(color = NavigationPanel, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = summary)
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
