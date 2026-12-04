package com.sriram.bikemileagepro

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleScreen(
    env: Env, vehicles: List<Vehicle>, selected: Vehicle, details: VehicleDetails, overall: Double,
    fuels: List<FuelRecord>, onSelect: (Long) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showEdit by remember(selected.id) { mutableStateOf(false) }

    // Edit form is keyed on the selected vehicle so switching vehicle reloads the fields.
    var name by remember(selected.id) { mutableStateOf(selected.name) }
    var year by remember(selected.id) { mutableStateOf(selected.year) }
    var reg by remember(selected.id) { mutableStateOf(selected.reg) }
    var variant by remember(selected.id) { mutableStateOf(selected.variant) }
    var odo by remember(selected.id) { mutableStateOf(selected.odometer) }
    var tank by remember(selected.id) { mutableStateOf(details.tankLitres?.toString().orEmpty()) }
    var nextService by remember(selected.id) { mutableStateOf(details.nextServiceKm?.toString().orEmpty()) }
    var savedNote by remember(selected.id) { mutableStateOf<String?>(null) }
    var error by remember(selected.id) { mutableStateOf<String?>(null) }
    val odometer = listOfNotNull(fuels.lastOrNull()?.odometerKm, positiveNumber(selected.odometer)).maxOrNull()
    val serviceIn = if (odometer != null) details.nextServiceKm?.minus(odometer) else null

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vehicles.forEach { vehicle ->
                    FilterChip(
                        selected = vehicle.id == selected.id, onClick = { onSelect(vehicle.id) },
                        label = { Text(vehicle.name, maxLines = 2) }, shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Teal, selectedLabelColor = AccentInk, containerColor = Panel
                        )
                    )
                }
                SuggestionChip(onClick = { showAdd = true }, label = { Text("+ Add") }, shape = RoundedCornerShape(50))
            }
        }
        item {
            ScreenCard {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp).heightIn(min = 120.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (selected.reg.isNotBlank()) CardLabel(selected.reg)
                        Text(selected.name, color = White, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                        val details = listOf(selected.variant, selected.year).filter { it.isNotBlank() }
                        if (details.isNotEmpty()) CardLabel(details.joinToString(" · "))
                        TextButton(onClick = { showEdit = !showEdit }) { Text(if (showEdit) "Close editor" else "Edit details") }
                    }
                    Icon(Icons.Default.DirectionsBike, contentDescription = null, tint = Teal, modifier = Modifier.size(56.dp))
                }
            }
        }
        if (showEdit) item {
            ScreenCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DarkField("Make and model", name, { name = it })
                    DarkField("Manufacturing year", year, { year = it }, KeyboardType.Number)
                    DarkField("Registration number", reg, { reg = it })
                    DarkField("Variant / colour", variant, { variant = it })
                    DarkField("Current odometer (km)", odo, { odo = it }, KeyboardType.Decimal)
                    DarkField("Tank capacity (L, optional)", tank, { tank = it }, KeyboardType.Decimal)
                    DarkField("Next service odometer (km, optional)", nextService, { nextService = it }, KeyboardType.Decimal)
                    savedNote?.let { Text(it, color = Green, fontSize = 12.sp) }
                    error?.let { Text(it, color = Red, fontSize = 12.sp) }
                    Button(
                        onClick = {
                            val tankSize = positiveNumber(tank)?.takeIf { it > 0 }
                            val serviceKm = positiveNumber(nextService)
                            if ((tank.isNotBlank() && tankSize == null) || (nextService.isNotBlank() && serviceKm == null)) {
                                error = "Enter a valid tank capacity or service odometer."
                                savedNote = null
                            } else {
                                env.db.updateVehicle(Vehicle(selected.id, name, year, reg, variant, odo))
                                saveVehicleDetails(env.context, selected.id, VehicleDetails(tankSize, serviceKm))
                                savedNote = "Vehicle details saved."
                                error = null
                                env.bump()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = Ink)
                    ) { Text("SAVE VEHICLE DETAILS", fontWeight = FontWeight.Bold) }
                    if (vehicles.size > 1) {
                        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("DELETE THIS VEHICLE", color = Orange, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ScreenMetric("Odometer", odometer?.let { fmt(it, 0) } ?: "—", Modifier.weight(1f), "km")
                ScreenMetric("Tank", details.tankLitres?.let { fmt(it) } ?: "—", Modifier.weight(1f), "L")
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ScreenMetric("Avg mileage", if (overall > 0) fmt(overall) else "—", Modifier.weight(1f), "km/L")
                ScreenMetric(
                    "Service in", serviceIn?.let { if (it > 0) fmt(it, 0) else "Due" } ?: "—",
                    Modifier.weight(1f), if (serviceIn != null && serviceIn > 0) "km" else ""
                )
            }
        }
        item { BluetoothCard(env) }
        item { BikePhotoCard(selected.name) }
    }

    if (showAdd) AddVehicleDialog(
        onDismiss = { showAdd = false },
        onAdd = { n, y, r, v, o ->
            val id = env.db.addVehicle(n, y, r, v, o)
            showAdd = false
            env.bump()
            onSelect(id)
        }
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        containerColor = Panel,
        title = { Text("Delete ${selected.name}?", color = White, fontWeight = FontWeight.Bold) },
        text = { Text("This permanently deletes this vehicle together with all of its trips and fuel records.", color = Muted) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                val others = vehicles.filter { it.id != selected.id }
                if (env.db.deleteVehicle(selected.id)) {
                    saveVehicleDetails(env.context, selected.id, VehicleDetails(null, null))
                    others.firstOrNull()?.let { onSelect(it.id) }
                    env.bump()
                }
            }) { Text("DELETE", color = Orange) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("CANCEL", color = Teal) } }
    )
}

private fun positiveNumber(value: String): Double? =
    value.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

@Composable
private fun AddVehicleDialog(
    onDismiss: () -> Unit, onAdd: (String, String, String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var reg by remember { mutableStateOf("") }
    var variant by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text("Add vehicle", color = White, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DarkField("Make and model", name, { name = it })
                DarkField("Manufacturing year", year, { year = it }, KeyboardType.Number)
                DarkField("Registration number", reg, { reg = it })
                DarkField("Variant / colour", variant, { variant = it })
                DarkField("Current odometer (km)", odo, { odo = it }, KeyboardType.Decimal)
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name, year, reg, variant, odo) }, enabled = name.isNotBlank()) {
                Text("ADD VEHICLE", color = if (name.isNotBlank()) Teal else Muted)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL", color = Muted) } }
    )
}

@SuppressLint("MissingPermission")
@Composable
private fun BluetoothCard(env: Env) {
    val context = env.context
    val ui = env.ui
    val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    val bluetoothAdapter = bluetoothManager?.adapter

    // Detect if phone's native Bluetooth is ON and actively connected to a paired device
    val activeDevice = remember(ui.dataVersion) {
        try {
            if (bluetoothAdapter?.isEnabled == true) {
                bluetoothAdapter.bondedDevices?.firstOrNull { device ->
                    try {
                        val method = device.javaClass.getMethod("isConnected")
                        method.invoke(device) as? Boolean == true
                    } catch (_: Exception) {
                        false
                    }
                }
            } else null
        } catch (_: SecurityException) {
            null
        }
    }

    // Automatically connect Classic OBD transport when phone Bluetooth is connected to the bike
    LaunchedEffect(activeDevice) {
        if (activeDevice != null && ui.obdState == ObdState.DISCONNECTED) {
            val deviceName = try { activeDevice.name ?: "Bike OBD" } catch (_: SecurityException) { "Bike OBD" }
            val connection = ElmClassicConnection(context, env.db) { state, msg, fuelConsumed ->
                ui.obdState = state
                ui.obdMessage = msg
                ui.connectedName = deviceName
                if (fuelConsumed != null) {
                    ObdFuelStore.latestFuelReading = fuelConsumed
                }
                env.bump()
            }
            connection.connect(activeDevice)
        }
    }

    val connected = ui.obdState == ObdState.ECU_READY || ui.obdState == ObdState.ADAPTER_READY
    val busy = ui.obdState == ObdState.CONNECTING || ui.obdState == ObdState.DISCOVERING

    var showDevices by remember { mutableStateOf(false) }
    ScreenCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    CardLabel("OBD adapter")
                    Text(
                        ui.connectedName.ifBlank { if (busy) "Connecting…" else "Not connected" },
                        color = White, fontWeight = FontWeight.SemiBold
                    )
                }
                if (connected || busy) {
                    OutlinedButton(onClick = { env.actions.disconnectBle() }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text("Disconnect", color = Red, fontSize = 11.sp)
                    }
                } else {
                    Button(onClick = { showDevices = true; env.actions.scanBle() }, enabled = !ui.scanning) {
                        Text(if (ui.scanning) "Scanning…" else "Connect")
                    }
                }
            }
            if (connected || busy || ui.obdState == ObdState.ERROR) CardLabel(ui.obdMessage)
            if (showDevices && !connected) {
                CardLabel(ui.scanMessage)
                ui.scanResults.forEach { device ->
                    TextButton(onClick = { env.actions.connectBle(device) }, enabled = !busy) {
                        Text(device.name)
                    }
                }
            }
        }
    }
}
