package com.sriram.bikemileagepro

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Garage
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
    fuels: List<FuelRecord>, profile: TankProfile?, version: Int, onTank: (String) -> Unit, onSelect: (Long) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val looks = remember { env.context.getSharedPreferences("garage", Context.MODE_PRIVATE) }
    val kindKey = "type_${selected.id}"
    val inferred = inferKind(selected.name)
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
            Button(onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth()) { Text("+ Add vehicle") }
        }
        vehicles.sortedByDescending { it.id == selected.id }.forEach { car ->
            item(key = "garage_${car.id}") {
                val active = selected.id == car.id
                val model = looks.getString("type_${car.id}", null) ?: inferKind(car.name)
                val state by produceState<TankState?>(null, car.id, version) {
                    value = withContext(Dispatchers.IO) { env.db.tankState(car.id) }
                }
                Surface(shape = ScreenCardShape, color = Panel,
                    border = BorderStroke(if (active) 2.dp else 1.dp, if (active) Teal else CardBorder)) {
                    Column {
                        VehicleArt(car, model, looks)
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(car.name, color = White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            CardLabel(listOf(car.year, car.reg).filter { it.isNotBlank() }.joinToString(" · "))
                            val values = state
                            val config = values?.profile
                            if (values != null) {
                                Text(listOfNotNull(values.rate.takeIf { it > 0 }?.let { "${fmt(it)} km/L · ${values.source}" },
                                    config?.let { "${fmt(values.remaining / it.capacity * 100, 0)}% · ≈ ${fmt(values.remaining, 2)} L" })
                                    .joinToString("    "), color = Teal, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            }
                            if (active) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = {
                                        name = selected.name; year = selected.year; variant = selected.variant
                                        reg = selected.reg; odo = selected.odometer; draftKind = kind
                                        tank = details.tankLitres?.toString().orEmpty()
                                        nextService = details.nextServiceKm?.toString().orEmpty()
                                        error = null; showEdit = true
                                    }, modifier = Modifier.weight(1f)) { Text("Edit details") }
                                    Button(onClick = { onTank("setup") }, modifier = Modifier.weight(1f)) {
                                        Text(if (profile == null) "Set up tank" else "Edit tank")
                                    }
                                }
                            } else OutlinedButton(onClick = { onSelect(car.id) }, modifier = Modifier.fillMaxWidth()) { Text("Select vehicle") }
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

    if (showEdit && !confirmDelete) FormSheet("Edit vehicle", { showEdit = false }) {
                    DarkField("Make and model", name, { name = it })
                    YearPicker(year) { year = it }
                    DarkField("Registration number", reg, { reg = it })
                    KindPicker(draftKind) { draftKind = it }
                    PaintPicker(variant) { variant = it }
                    DarkField("Current odometer (km)", odo, { odo = it }, KeyboardType.Decimal)
                    if (profile == null) DarkField("Tank capacity (L, optional)", tank, { tank = it }, KeyboardType.Decimal)
                    DarkField("Next service odometer (km, optional)", nextService, { nextService = it }, KeyboardType.Decimal)
                    savedNote?.let { Text(it, color = Green, fontSize = 12.sp) }
                    error?.let { Text(it, color = Red, fontSize = 12.sp) }
                    Button(
                        onClick = {
                            val tankSize = profile?.capacity ?: positiveNumber(tank)?.takeIf { it > 0 }
                            val serviceKm = positiveNumber(nextService)
                            if (name.isBlank()) error = "Enter a vehicle name."
                            else if (odo.isNotBlank() && positiveNumber(odo) == null) error = "Check odometer."
                            else if ((tank.isNotBlank() && tankSize == null) || (nextService.isNotBlank() && serviceKm == null)) {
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
                    ) { Text("Save vehicle", fontWeight = FontWeight.Bold) }
                    if (vehicles.size > 1) {
                        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("DELETE THIS VEHICLE", color = Orange, fontSize = 12.sp)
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
                    showEdit = false
                    looks.edit().remove("services_${selected.id}").remove(kindKey).remove("photo_${selected.id}").apply()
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
    FormSheet("Add vehicle", onDismiss) {
        KindPicker(type) { type = it }
        DarkField("Make and model", name, { name = it })
        YearPicker(year) { year = it }
        DarkField("Registration number", reg, { reg = it })
        PaintPicker(variant) { variant = it }
        DarkField("Current odometer (km)", odo, { odo = it }, KeyboardType.Decimal)
        CardLabel("Next, set the tank capacity and expected mileage.")
        Button(onClick = { onAdd(name.trim(), year, reg, variant, odo, type) },
            enabled = name.isNotBlank() && (odo.isBlank() || positiveNumber(odo) != null),
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text("Save vehicle") }
    }
}

internal fun inferKind(name: String) = if (Regex("truck|lorry|tractor", RegexOption.IGNORE_CASE).containsMatchIn(name)) "Truck" else if (Regex("bus|coach", RegexOption.IGNORE_CASE).containsMatchIn(name)) "Bus" else if (Regex("kia|sonet|car\\b|suv|hyundai|maruti|toyota|nexon|city\\b", RegexOption.IGNORE_CASE).containsMatchIn(name)) "Car" else "Motorcycle"

internal fun garageIcon(kind: String) = when (kind) {
    "Motorcycle" -> Icons.Default.TwoWheeler
    "Car" -> Icons.Default.DirectionsCar
    "Truck" -> Icons.Default.LocalShipping
    "Bus" -> Icons.Default.DirectionsBus
    else -> Icons.Default.Garage
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KindPicker(current: String, select: (String) -> Unit) {
    Text("Vehicle type", fontWeight = FontWeight.SemiBold)
    FlowRow(maxItemsInEachRow = 2, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Motorcycle", "Car", "Truck", "Bus", "Other").forEach { label ->
            val chosen = label == current
            Surface(onClick = { select(label) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp),
                border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) Teal else CardBorder),
                color = if (chosen) Teal.copy(alpha = .12f) else Panel) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(garageIcon(label),
                        null, Modifier.size(36.dp), tint = if (chosen) Teal else Muted)
                    Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun YearPicker(year: String, set: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Model year · ${year.ifBlank { "Select" }}  ▾")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 280.dp)) {
            for (n in java.time.Year.now().value + 1 downTo 1900)
                DropdownMenuItem(text = { Text(n.toString()) }, onClick = { set(n.toString()); expanded = false })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaintPicker(value: String, set: (String) -> Unit) {
    DarkField("Variant / colour", value, set)
    val palette = mapOf("Black" to Color.Black, "Red" to Color(0xFFC83B44), "Blue" to Color(0xFF2876DA),
        "Silver" to Color.LightGray, "White" to Color.White, "Green" to Color(0xFF376341))
    FlowRow {
        palette.forEach { (label, paint) ->
            val selected = value.endsWith(label, true)
            Box(Modifier.size(48.dp).semantics { contentDescription = label }.clickable {
                val prefix = value.substringBefore(" · ").takeUnless { text -> palette.keys.any { it.equals(text,true) } }
                set(listOfNotNull(prefix?.takeIf { it.isNotBlank() }, label).joinToString(" · "))
            }.padding(5.dp)) {
                Surface(shape = CircleShape, color = paint, modifier = Modifier.fillMaxSize(),
                    border = BorderStroke(if (selected) 3.dp else 1.dp, if (selected) Teal else Muted)) {}
            }
        }
    }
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
    var expanded by remember(path) { mutableStateOf(false) }
    var failed by remember(path) { mutableStateOf(false) }
    val photo by produceState<GaragePhoto?>(null, path) {
        value = null
        val source = path ?: return@produceState
        val uri = android.net.Uri.parse(source)
        value = withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
                resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, options) }
                val w = options.outWidth
                val h = options.outHeight
                require(w > 0 && h > 0)
                val orientation = runCatching {
                    resolver.openInputStream(uri)?.use {
                        android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
                    }
                }.getOrNull() ?: 1
                while (maxOf(w, h) / options.inSampleSize > 1600) options.inSampleSize *= 2
                options.inJustDecodeBounds = false
                val raw = requireNotNull(resolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, options)
                })
                val transform = android.graphics.Matrix()
                when (orientation) {
                    3, 4 -> transform.postRotate(180f)
                    5, 6 -> transform.postRotate(90f)
                    7, 8 -> transform.postRotate(-90f)
                }
                if (orientation in listOf(2, 4, 5, 7)) transform.postScale(-1f, 1f)
                val image = android.graphics.Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, transform, true)
                if (orientation in 5..8) GaragePhoto(source, image, h, w) else GaragePhoto(source, image, w, h)
            }.getOrNull()
        }
        failed = value == null
    }
    val colour = garagePaint(vehicle.variant)
    val paint = colour ?: Teal
    ScreenCard {
        Column {
            val loaded = photo?.takeIf { it.source == path }
            if (loaded != null) {
                val bitmap = loaded.bitmap
                Image(bitmap.asImageBitmap(), vehicle.name, Modifier.fillMaxWidth().heightIn(max = 320.dp)
                    .aspectRatio(bitmap.width.toFloat() / bitmap.height).clickable { expanded = true },
                    contentScale = ContentScale.Fit)
                CardLabel("${loaded.width} × ${loaded.height} px · Tap to enlarge")
                if (expanded) androidx.compose.ui.window.Dialog(onDismissRequest = { expanded = false },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                    Box(Modifier.fillMaxSize().background(Color.Black).clickable { expanded = false }) {
                        Image(bitmap.asImageBitmap(), vehicle.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        TextButton(onClick = { expanded = false }, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding()
                            .background(Color.Black.copy(alpha = 0.65f))) { Text("Close", color = Color.White) }
                    }
                }
            }
            else Box(Modifier.fillMaxWidth().height(130.dp).background(Brush.linearGradient(
                listOf(if (paint == Color.White || paint == Color(0xFFFDFDFD)) Color.DarkGray else Color.LightGray,
                    if (paint == Color(0xFF222831)) Color.White else Color.Gray))), contentAlignment = Alignment.Center) {
                Icon(garageIcon(kind),
                    kind, Modifier.size(114.dp), tint = paint)
            }
            if (loaded == null) CardLabel(when {
                path == null -> "Suggested photo size 1200 × 675 px"
                failed -> "Cannot open photo. Tap Change to choose another."
                else -> "Loading photo…"
            })
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(listOf(kind, vehicle.variant).filter { it.isNotBlank() }.joinToString(" · "), Modifier.weight(1f), color = White, fontSize = 13.sp)
                TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text(if (path == null) "Add photo" else "Change") }
                if (path != null) TextButton(onClick = { path = null; prefs.edit().remove(key).apply() }) { Text("Remove") }
            }
        }
    }
}

private data class GaragePhoto(val source: String, val bitmap: android.graphics.Bitmap, val width: Int, val height: Int)

internal fun garagePaint(variant: String): Color? = mapOf("red" to 0xFFC83B44, "blue" to 0xFF2876DA, "black" to 0xFF222831,
        "white" to 0xFFFDFDFD, "silver" to 0xFFB7C2CC, "grey" to 0xFF747F89, "gray" to 0xFF747F89,
        "yellow" to 0xFFFFC120, "green" to 0xFF219666, "orange" to 0xFFEE7823, "brown" to 0xFF83563F)
        .entries.firstOrNull { variant.contains(it.key, ignoreCase = true) }?.value?.let { Color(it) }
