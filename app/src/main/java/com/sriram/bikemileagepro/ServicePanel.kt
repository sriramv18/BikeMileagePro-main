package com.sriram.bikemileagepro

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun MorePanel(service: () -> Unit, reports: () -> Unit, settings: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(Triple("Maintenance", Icons.Default.Build, service), Triple("Reports", Icons.Default.BarChart, reports),
            Triple("Settings", Icons.Default.Settings, settings)).forEach { (name, icon, action) ->
            ScreenCard {
                Row(Modifier.fillMaxWidth().clickable(onClick = action).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = Teal)
                    Text(name, Modifier.weight(1f).padding(horizontal = 14.dp), color = White, fontWeight = FontWeight.Bold)
                    Icon(Icons.Default.ChevronRight, null, tint = Muted)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServicePanel(env: Env, vehicle: Vehicle, details: VehicleDetails, fuels: List<FuelRecord>) {
    val prefs = remember { env.context.getSharedPreferences("garage", 0) }
    val key = "services_${vehicle.id}"
    var raw by remember { mutableStateOf(prefs.getString(key, "[]") ?: "[]") }
    val records = remember(raw) {
        val data = JSONArray(raw)
        List(data.length()) { data.getJSONObject(it) }
    }
    val pending = records.filter { !it.has("date") }.sortedBy { it.getDouble("km") }
    val done = records.filter { it.has("date") }
    val current = listOfNotNull(vehicle.odometer.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }, fuels.maxOfOrNull { it.odometerKm },
        done.maxOfOrNull { it.getDouble("km") }).maxOrNull()
    val next = listOfNotNull(details.nextServiceKm, pending.firstOrNull()?.getDouble("km")).minOrNull()
    fun due(at: Double): String = when {
        current == null -> "Due at ${fmt(at, 0)} km"
        current >= at -> "Due now"
        else -> "${fmt(at - current, 0)} km left"
    }
    fun save(rows: List<JSONObject>) {
        raw = JSONArray().apply { rows.forEach { put(it) } }.toString()
        prefs.edit().putString(key, raw).apply()
        env.bump()
    }
    var editing by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<JSONObject?>(null) }
    var title by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf("") }
    var completed by remember { mutableStateOf(false) }
    var garageDue by remember { mutableStateOf(false) }
    fun open(row: JSONObject? = null, garage: Boolean = false) {
        garageDue = garage
        target = row
        completed = garage || row != null
        title = row?.getString("title") ?: if (garage) "Scheduled service" else ""
        reading = if (completed) current?.toString().orEmpty() else ""
        editing = true
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(vehicle.name, color = White, style = MaterialTheme.typography.titleLarge)
        ScreenCard {
            Column(Modifier.fillMaxWidth().background(PrimaryGradient).padding(20.dp)) {
                Text("Next service", color = AccentInk)
                Text(next?.let { due(it) } ?: "No service planned", color = AccentInk, fontWeight = FontWeight.Bold, fontSize = 25.sp)
                Text("Last odometer · " + (current?.let { "${fmt(it,0)} km" } ?: "Update in Garage"), color = AccentInk)
            }
        }
        Button(onClick = { open() }, modifier = Modifier.fillMaxWidth()) { Text("+ Add service") }
        Text("Upcoming services", color = White, fontWeight = FontWeight.Bold)
        details.nextServiceKm?.let { at ->
            OutlinedButton(onClick = { open(garage = true) }) { Text("Scheduled service · ${due(at)}") }
        }
        pending.forEach { row ->
            ScreenCard {
                Column(Modifier.padding(14.dp)) {
                    Text(row.getString("title"), color = White, fontWeight = FontWeight.Bold)
                    val at = row.getDouble("km")
                    CardLabel("${due(at)} · ${fmt(at, 0)} km")
                    Row {
                        TextButton(onClick = { open(row) }) { Text("Complete") }
                        TextButton(onClick = { save(records - row) }) { Text("Remove", color = Red) }
                    }
                }
            }
        }
        Text("Service history", color = White, fontWeight = FontWeight.Bold)
        if (done.isEmpty()) CardLabel("Completed services will appear here.")
        done.asReversed().forEach { row ->
            ScreenCard {
                Column(Modifier.padding(14.dp)) {
                    Text(row.getString("title"), color = White)
                    CardLabel(row.getString("date") + " · " + fmt(row.getDouble("km"), 0) + " km")
                }
            }
        }
    }
    if (editing) ModalBottomSheet(onDismissRequest = { editing = false }, containerColor = Panel,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Service details", style = MaterialTheme.typography.titleLarge)
            if (target == null && !garageDue) ScreenSegments(listOf("Upcoming", "Done today"),
                if (completed) "Done today" else "Upcoming", { it }) { completed = it == "Done today" }
            if (target == null && !garageDue) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Engine oil", "Tyre check", "Chain care", "Brake check", "Battery").forEach { option ->
                        FilterChip(selected = title == option, onClick = { title = option }, label = { Text(option) })
                    }
                }
            }
            DarkField("Service name", title, { title = it })
            DarkField(if (completed) "Service odometer (km)" else "Due at (km)", reading, { reading = it }, KeyboardType.Decimal)
            val at = reading.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
            Button(enabled = title.isNotBlank() && at != null, modifier = Modifier.fillMaxWidth(), onClick = {
                val record = JSONObject().put("title", title.trim()).put("km", requireNotNull(at))
                if (completed) record.put("date", LocalDate.now().toString())
                if (garageDue) saveVehicleDetails(env.context, vehicle.id, VehicleDetails(details.tankLitres, null))
                save(records.filterNot { it === target } + record)
                editing = false
            }) { Text(if (completed) "Save to history" else "Schedule service") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FormSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = White,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                IconButton(onClick = close) { Icon(Icons.Default.Close, "Close") }
            }
            content()
        }
    }
}
