package com.sriram.bikemileagepro

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

@Composable
internal fun FuelScreen(env: Env, fuels: List<FuelRecord>, intervals: List<FuelInterval>, overall: Double, tank: TankState, onTank: (String) -> Unit, saved: Boolean) {
    val mileageByFuel = remember(intervals) { MileageCalc.mileageByFuelId(intervals) }
    val latest = intervals.lastOrNull()
    val previous = intervals.getOrNull(intervals.lastIndex - 1)
    val month = YearMonth.now()
    val spend = remember(fuels, month) { fuels.filter { it.date.startsWith(month.toString()) }.sumOf { it.amount } }
    val previousSpend = remember(fuels, month) {
        fuels.filter { it.date.startsWith(month.minusMonths(1).toString()) }.sumOf { it.amount }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            OutlinedButton(onClick = { onTank(if (tank.profile == null) "setup" else "history") }, modifier = Modifier.fillMaxWidth()) {
                Text(if (tank.profile == null) "Set up virtual tank" else "Fuel history · ${fmt(tank.remaining, 2)} L estimated")
            }
        }
        if (saved) item { Text("Fuel log saved", color = Green, fontWeight = FontWeight.SemiBold) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScreenMetric(
                    "Last", latest?.let { fmt(it.kmPerL) } ?: "—", Modifier.weight(1f), "km/L", compact = true,
                    change = if (latest != null && previous != null) changeFrom(latest.kmPerL, previous.kmPerL, "") else null
                )
                ScreenMetric("Average", if (overall > 0) fmt(overall) else "—", Modifier.weight(1f), "km/L", compact = true)
                ScreenMetric("Spent · month", "₹${fmt(spend, 0)}", Modifier.weight(1f), compact = true,
                    change = changeFrom(spend, previousSpend, "")?.let { (message, color) ->
                        message to if (color == Green) Red else Green
                    })
            }
        }
        item {
            ScreenCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Mileage per fill-up", Modifier.weight(1f), color = White, fontWeight = FontWeight.Bold)
                        CardLabel("km/L")
                    }
                    MileageBars(intervals.takeLast(6).map { ChartBucket(it.endDate.take(10).drop(5), it.kmPerL) }, overall.takeIf { it > 0 })
                }
            }
        }
        item { CardLabel("History") }
        if (fuels.isEmpty()) item { EmptyState("No fuel entries yet", "Tap Add to log a fill-up.") }
        items(fuels.asReversed(), key = { it.id }) { fuel ->
            ScreenCard {
                Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(fuel.date, color = White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            CardLabel("${fmt(fuel.litres, 2)} L · ₹${fmt(fuel.amount, 2)}")
                        }
                        val mileage = mileageByFuel[fuel.id]
                        if (mileage != null) {
                            val tint = if (mileage >= overall) Green else Red
                            StatusChip((if (mileage >= overall) "▲ " else "▼ ") + "${fmt(mileage)} km/L", tint)
                        }
                    }
                    CardLabel("${fmt(fuel.odometerKm, 0)} km · ${if (fuel.fullTank) "Full tank" else "Partial fill"}")
                    TextButton(onClick = { env.db.deleteFuel(fuel.id); env.bump() }) {
                        Text("Delete entry", color = Red, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private enum class FuelField(val title: String, val unit: String) {
    ODOMETER("Odometer", "km"), AMOUNT("Amount paid", "₹"), PRICE("Price per litre", "₹/L"), LITRES("Litres filled", "L")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddFuelScreen(env: Env, vehicle: Vehicle, fuels: List<FuelRecord>, overall: Double, profile: TankProfile?, onSaved: () -> Unit) {
    val dateFormat = remember { DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.US).withResolverStyle(ResolverStyle.STRICT) }
    var date by rememberSaveable(vehicle.id) { mutableStateOf(LocalDateTime.now().format(dateFormat)) }
    var odo by rememberSaveable(vehicle.id) { mutableStateOf("") }
    var litres by rememberSaveable(vehicle.id) { mutableStateOf("") }
    var amount by rememberSaveable(vehicle.id) { mutableStateOf("") }
    var price by rememberSaveable(vehicle.id) { mutableStateOf(profile?.price?.toString().orEmpty()) }
    var fullTank by rememberSaveable(vehicle.id) { mutableStateOf(true) }
    var active by rememberSaveable(vehicle.id) { mutableStateOf(FuelField.ODOMETER) }
    var error by remember(vehicle.id) { mutableStateOf<String?>(null) }
    val context = LocalContext.current


    val distance = decimal(odo)
    val paid = decimal(amount) ?: if (amount.isBlank()) decimal(litres)?.let { l -> decimal(price)?.times(l) } else null
    val receiptLitres = MileageCalc.litresFromReceipt(paid, decimal(price))
    val used = if (litres.isBlank()) receiptLitres else decimal(litres)
    val preview = if (distance != null && used != null) {
        MileageCalc.previewNewEntry(fuels, distance, used, fullTank)
    } else null
    val values = mapOf(FuelField.ODOMETER to odo, FuelField.AMOUNT to amount, FuelField.PRICE to price, FuelField.LITRES to litres)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardLabel("Fuel date and time")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val current = runCatching { LocalDateTime.parse(date, dateFormat) }.getOrElse { LocalDateTime.now() }
                        DatePickerDialog(context, { _, year, month, day ->
                            date = java.time.LocalDate.of(year, month + 1, day).atTime(current.toLocalTime()).format(dateFormat)
                            error = null
                        }, current.year, current.monthValue - 1, current.dayOfMonth).show()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.DateRange, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(date.take(10))
                }
                OutlinedButton(
                    onClick = {
                        val current = runCatching { LocalDateTime.parse(date, dateFormat) }.getOrElse { LocalDateTime.now() }
                        TimePickerDialog(context, { _, hour, minute ->
                            date = current.withHour(hour).withMinute(minute).format(dateFormat)
                            error = null
                        }, current.hour, current.minute, android.text.format.DateFormat.is24HourFormat(context)).show()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(date.takeLast(5)) }
                }
                FuelFieldCard(FuelField.ODOMETER, odo, active == FuelField.ODOMETER) { active = FuelField.ODOMETER }
                if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 380 ||
                    androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f) {
                    FuelFieldCard(FuelField.AMOUNT, amount, active == FuelField.AMOUNT) { active = FuelField.AMOUNT }
                    FuelFieldCard(FuelField.PRICE, price, active == FuelField.PRICE) { active = FuelField.PRICE }
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FuelFieldCard(FuelField.AMOUNT, amount, active == FuelField.AMOUNT, Modifier.weight(1f)) { active = FuelField.AMOUNT }
                    FuelFieldCard(FuelField.PRICE, price, active == FuelField.PRICE, Modifier.weight(1f)) { active = FuelField.PRICE }
                }
                FuelFieldCard(FuelField.LITRES, litres.ifBlank { receiptLitres?.let { fmt(it, 3) }.orEmpty() }, active == FuelField.LITRES) {
                    active = FuelField.LITRES
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScreenMetric(if (litres.isBlank()) "Litres (auto)" else "Litres filled", used?.let { fmt(it, 3) } ?: "—", Modifier.weight(1f), "L", compact = true)
                ScreenMetric(
                    preview?.let { "Mileage · ${fmt(it.km, 0)} km" } ?: "Mileage", preview?.let { fmt(it.kmPerL) } ?: "—",
                    Modifier.weight(1f), "km/L", compact = true,
                    change = preview?.let { changeFrom(it.kmPerL, overall, "vs avg") }
                )
            }
        }
        item {
            ScreenCard {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Full tank", Modifier.weight(1f), color = White)
                    Switch(checked = fullTank, onCheckedChange = { fullTank = it })
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (row in listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("Delete", "0", "."))) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { key ->
                            Surface(
                                onClick = {
                                    val before = values.getValue(active)
                                    val edited = when {
                                        key == "Delete" -> before.dropLast(1)
                                        before.length >= 13 || (key == "." && '.' in before) -> before
                                        key == "." && before.isEmpty() -> "0."
                                        else -> before + key
                                    }
                                    when (active) {
                                        FuelField.ODOMETER -> odo = edited
                                        FuelField.AMOUNT -> amount = edited
                                        FuelField.PRICE -> price = edited
                                        FuelField.LITRES -> litres = edited
                                    }
                                    error = null
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(14.dp), color = Panel, border = BorderStroke(1.dp, CardBorder)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (key == "Delete") Icon(Icons.Filled.Backspace, contentDescription = "Delete digit", tint = White)
                                    else Text(key, color = White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            ScreenCard {
                Column(Modifier.padding(12.dp)) {
                    Text("Fuel trend · last 5 fills", color = White, fontWeight = FontWeight.Bold)
                    MileageBars(MileageCalc.intervals(fuels).takeLast(5).map { ChartBucket(it.endDate.take(10).drop(5), it.kmPerL) }, overall.takeIf { it > 0 })
                }
            }
        }
        item {
            error?.let { Text(it, color = Red, fontSize = 12.sp) }
            Button(
                onClick = {
                    if (distance == null || used == null || paid == null) {
                        error = "Enter odometer and two of amount, litres and price per litre."
                    } else if (runCatching { LocalDateTime.parse(date.trim(), dateFormat) }.isFailure) {
                        error = "Enter a valid date and time as yyyy-MM-dd HH:mm."
                    } else {
                        val problem = when {
                            LocalDateTime.parse(date.trim(), dateFormat).isAfter(LocalDateTime.now()) -> "Refill time cannot be in the future."
                            profile != null && used > profile.capacity -> "Refill exceeds the tank capacity."
                            else -> env.db.validateFuelEntry(vehicle.id, used, paid, distance, date.trim())
                        }
                        if (problem != null) error = problem
                        else if (env.db.saveFuel(vehicle.id, date.trim(), used, paid, distance, fullTank) <= 0L) {
                            error = "Fuel log could not be saved. Try again."
                        } else {
                            env.bump()
                            onSaved()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Save fuel entry", fontWeight = FontWeight.SemiBold)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardLabel("Fuel log details")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CardLabel(if (fullTank) "Full tank" else "Partial fill")
                }
                if (preview == null) CardLabel(
                    if (fullTank) "Mileage needs two full-tank logs with increasing odometer readings."
                    else "Partial fills count toward the next full-tank mileage calculation."
                )
            }
        }
    }
}

@Composable
private fun FuelFieldCard(field: FuelField, value: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier.selectable(selected = active, role = Role.Button, onClick = onClick),
        color = if (active) Teal.copy(alpha = .08f) else NavigationPanel, shape = RoundedCornerShape(16.dp), border = BorderStroke(if (active) 2.dp else 1.dp, if (active) Teal else CardBorder)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text(field.title, color = if (active) Teal else Muted, style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(value.ifBlank { "—" }, Modifier.weight(1f), color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                CardLabel(field.unit)
            }
        }
    }
}

private fun decimal(input: String): Double? =
    input.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
