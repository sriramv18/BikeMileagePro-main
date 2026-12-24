package com.sriram.bikemileagepro

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    fuels: List<FuelRecord>, profile: TankProfile?, onTank: (String) -> Unit, onSelect: (Long) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val looks = remember { env.context.getSharedPreferences("garage", Context.MODE_PRIVATE) }
    val kindKey = "type_${selected.id}"
    val inferred = if (Regex("kia|sonet|car\\b|suv|hyundai|maruti|toyota|nexon|city\\b", RegexOption.IGNORE_CASE).containsMatchIn(selected.name)) "Car" else "Motorcycle"
    val kind = looks.getString(kindKey, inferred) ?: inferred
    var draftKind by remember(selected.id, kind) { mutableStateOf(kind) }
    var showEdit by remember(selected.id) { mutableStateOf(false) }

    // Edit form is keyed on the selected vehicle so switching vehicle reloads the fields.
    var name by remember(selected.id) { mutableStateOf(selected.name) }
    var year by remember(selected.id) { mutableStateOf(selected.year) }
    var reg by remember(selected.id) { mutableStateOf(selected.reg) }
    var variant by remember(selected.id) { mutableStateOf(selected.variant) }
    var odo by remember(selected.id) { mutableStateOf(selected.odometer) }
    var tank by remember(selected.id, details.tankLitres) { mutableStateOf(details.tankLitres?.toString().orEmpty()) }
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
                        TextButton(onClick = { draftKind = kind; showEdit = !showEdit }) { Text(if (showEdit) "Close editor" else "Edit details") }
                    }
                    Icon(if (kind == "Car") Icons.Default.DirectionsCar else Icons.Default.TwoWheeler, contentDescription = null, tint = Teal, modifier = Modifier.size(56.dp))
                }
            }
        }
        item(key = "photo_${selected.id}") { VehicleArt(selected, kind, looks) }
        item {
            OutlinedButton(onClick = { onTank("setup") }, modifier = Modifier.fillMaxWidth()) {
                Text(if (profile == null) "Set up virtual fuel tank" else "Edit virtual fuel tank")
            }
        }
        if (showEdit) item {
            ScreenCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DarkField("Make and model", name, { name = it })
                    DarkField("Manufacturing year", year, { year = it }, KeyboardType.Number)
                    DarkField("Registration number", reg, { reg = it })
                    ScreenSegments(listOf("Motorcycle", "Car"), draftKind, { it }) { draftKind = it }
                    DarkField("Variant / colour", variant, { variant = it })
                    DarkField("Current odometer (km)", odo, { odo = it }, KeyboardType.Decimal)
                    if (profile == null) DarkField("Tank capacity (L, optional)", tank, { tank = it }, KeyboardType.Decimal)
                    DarkField("Next service odometer (km, optional)", nextService, { nextService = it }, KeyboardType.Decimal)
                    savedNote?.let { Text(it, color = Green, fontSize = 12.sp) }
                    error?.let { Text(it, color = Red, fontSize = 12.sp) }
                    Button(
                        onClick = {
                            val tankSize = profile?.capacity ?: positiveNumber(tank)?.takeIf { it > 0 }
                            val serviceKm = positiveNumber(nextService)
                            if ((tank.isNotBlank() && tankSize == null) || (nextService.isNotBlank() && serviceKm == null)) {
                                error = "Enter a valid tank capacity or service odometer."
                                savedNote = null
                            } else {
                                env.db.updateVehicle(Vehicle(selected.id, name, year, reg, variant, odo))
                                saveVehicleDetails(env.context, selected.id, VehicleDetails(tankSize, serviceKm))
                                looks.edit().putString(kindKey, draftKind).apply()
                                showEdit = false
                                android.widget.Toast.makeText(env.context, "Vehicle details saved", android.widget.Toast.LENGTH_SHORT).show()
                                error = null
                                env.bump()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = AccentInk)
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
    }

    if (showAdd) AddVehicleDialog(
        onDismiss = { showAdd = false },
        onAdd = { n, y, r, v, o, type ->
            val id = env.db.addVehicle(n, y, r, v, o)
            looks.edit().putString("type_$id", type).apply()
            showAdd = false
            env.bump()
            onSelect(id)
            onTank("setup")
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
                    looks.edit().remove(kindKey).remove("photo_${selected.id}").apply()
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
    onDismiss: () -> Unit, onAdd: (String, String, String, String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var reg by remember { mutableStateOf("") }
    var variant by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("Motorcycle") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text("Add vehicle", color = White, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ScreenSegments(listOf("Motorcycle", "Car"), type, { it }) { type = it }
                DarkField("Make and model", name, { name = it })
                DarkField("Manufacturing year", year, { year = it }, KeyboardType.Number)
                DarkField("Registration number", reg, { reg = it })
                DarkField("Variant / colour", variant, { variant = it })
                DarkField("Current odometer (km)", odo, { odo = it }, KeyboardType.Decimal)
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name, year, reg, variant, odo, type) }, enabled = name.isNotBlank()) {
                Text("ADD VEHICLE", color = if (name.isNotBlank()) Teal else Muted)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL", color = Muted) } }
    )
}

@Composable
private fun VehicleArt(vehicle: Vehicle, kind: String, prefs: android.content.SharedPreferences) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val key = "photo_${vehicle.id}"
    var path by remember(key) { mutableStateOf(prefs.getString(key, null)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            path = uri.toString()
            prefs.edit().putString(key, path).apply()
        }
    }
    val photo by produceState<android.graphics.Bitmap?>(null, path) {
        value = null
        val uri = path?.let { android.net.Uri.parse(it) } ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                if (android.os.Build.VERSION.SDK_INT >= 29)
                    resolver.loadThumbnail(uri, android.util.Size(1024, 600), null)
                else {
                    val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
                    resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, options) }
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1200) options.inSampleSize *= 2
                    options.inJustDecodeBounds = false
                    resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, options) }
                }
            }.getOrNull()
        }
    }
    val colour = mapOf("red" to 0xFFC83B44, "blue" to 0xFF2876DA, "black" to 0xFF222831,
        "white" to 0xFFFDFDFD, "silver" to 0xFFB7C2CC, "grey" to 0xFF747F89, "gray" to 0xFF747F89,
        "yellow" to 0xFFFFC120, "green" to 0xFF219666, "orange" to 0xFFEE7823, "brown" to 0xFF83563F)
        .entries.firstOrNull { vehicle.variant.contains(it.key, ignoreCase = true) }?.value?.let { Color(it) }
    val paint = colour ?: Teal
    ScreenCard {
        Column {
            val bitmap = photo
            if (bitmap != null && path != null) Image(bitmap.asImageBitmap(), vehicle.name,
                Modifier.fillMaxWidth().height(176.dp), contentScale = ContentScale.Fit)
            else Box(Modifier.fillMaxWidth().height(130.dp).background(Brush.linearGradient(
                listOf(if (paint == Color.White || paint == Color(0xFFFDFDFD)) Color.DarkGray else Color.LightGray,
                    if (paint == Color(0xFF222831)) Color.White else Color.Gray))), contentAlignment = Alignment.Center) {
                Icon(if (kind == "Car") Icons.Default.DirectionsCar else Icons.Default.TwoWheeler,
                    kind, Modifier.size(114.dp), tint = paint)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(listOf(kind, vehicle.variant).filter { it.isNotBlank() }.joinToString(" · "), Modifier.weight(1f), color = White, fontSize = 13.sp)
                TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text(if (path == null) "Add photo" else "Change") }
                if (path != null) TextButton(onClick = { path = null; prefs.edit().remove(key).apply() }) { Text("Remove") }
            }
        }
    }
}
