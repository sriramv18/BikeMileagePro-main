package com.sriram.bikemileagepro

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal var appearanceChoice by mutableStateOf("System")

@Composable
internal fun SettingsScreen(env: Env, vehicleCount: Int, onOpenVehicle: () -> Unit) {
    val prefs = remember { env.context.getSharedPreferences("app_settings", Context.MODE_PRIVATE) }
    var tripChime by remember { mutableStateOf(prefs.getBoolean("trip_start_chime", true)) }
    var onlineMaps by remember { mutableStateOf(prefs.getBoolean(ONLINE_TRIP_MAP, true)) }
    var weekStart by remember { mutableStateOf(WeekStart.fromPreference(prefs.getString(WEEK_START_PREF, null))) }
    var metric by remember {
        mutableStateOf(ChartMetric.entries.firstOrNull { it.name == prefs.getString("chart_metric", "MILEAGE") } ?: ChartMetric.MILEAGE)
    }
    var period by remember {
        mutableStateOf(Period.entries.firstOrNull { it.name == prefs.getString("chart_period", "DAY") } ?: Period.DAY)
    }
    var display by remember {
        mutableStateOf(ChartDisplay.entries.firstOrNull { it.name == prefs.getString("chart_display", "BAR") } ?: ChartDisplay.BAR)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = ScreenPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            CardLabel("Appearance")
            Spacer(Modifier.height(6.dp))
            ScreenCard {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Theme", Modifier.weight(1f), color = White)
                    PrefDropdown(appearanceChoice, listOf("System", "Light", "Dark")) { mode ->
                        appearanceChoice = mode
                        prefs.edit().putString("appearance_choice", mode).apply()
                    }
                }
            }
        }
        item {
            CardLabel("Vehicle & device")
            Spacer(Modifier.height(6.dp))
            ScreenCard {
                Column {
                    SettingsRow("Vehicles", vehicleCount.toString(), onOpenVehicle)
                    HorizontalDivider(color = CardBorder)
                }
            }
        }
        item {
            CardLabel("Preferences")
            Spacer(Modifier.height(6.dp))
            ScreenCard {
                Column {
                    SettingsRow("Distance", "km")
                    HorizontalDivider(color = CardBorder)
                    SettingsRow("Fuel", "Litres")
                    HorizontalDivider(color = CardBorder)
                    SettingsRow("Currency", "₹ INR")
                    HorizontalDivider(color = CardBorder)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Week starts", Modifier.weight(1f), color = White, fontSize = 14.sp)
                        PrefDropdown(weekStart.label, WeekStart.entries.map { it.label }) { label ->
                            weekStart = WeekStart.entries.first { it.label == label }
                            prefs.edit().putString(WEEK_START_PREF, weekStart.name).apply()
                            env.bump()
                        }
                    }
                }
            }
        }
        item {
            CardLabel("Permissions")
            Spacer(Modifier.height(6.dp))
            ScreenCard {
                Column {
                    SettingsRow("Location", if (env.ui.hasLocationPermission) "Allowed" else "Off", env.actions::openAppSettings)
                    HorizontalDivider(color = CardBorder)
                    SettingsRow("Ride notifications", if (env.ui.rideNotificationsEnabled) "Allowed" else "Off", env.actions::openRideNotificationSettings)
                }
            }
        }
        item {
            CardLabel("Tracking sound")
            Spacer(Modifier.height(6.dp))
            ScreenCard {
                Row(
                    Modifier.fillMaxWidth().toggleable(
                        value = tripChime,
                        role = Role.Switch,
                        onValueChange = {
                            tripChime = it
                            prefs.edit().putBoolean("trip_start_chime", it).apply()
                        }
                    ).padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Trip start sound", color = White, fontWeight = FontWeight.SemiBold)
                        CardLabel("Play a short chime when GPS starts recording a new trip.")
                    }
                    Switch(checked = tripChime, onCheckedChange = null)
                }
            }
        }
        item {
            CardLabel("Trip maps")
            Spacer(Modifier.height(6.dp))
            ScreenCard {
                Row(
                    Modifier.fillMaxWidth().toggleable(
                        value = onlineMaps,
                        role = Role.Switch,
                        onValueChange = {
                            onlineMaps = it
                            prefs.edit().putBoolean(ONLINE_TRIP_MAP, it).apply()
                        }
                    ).padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("MapLibre street map", color = White, fontWeight = FontWeight.SemiBold)
                        CardLabel("Show OpenFreeMap streets when online. The recorded route is available offline.")
                    }
                    Switch(checked = onlineMaps, onCheckedChange = null)
                }
            }
        }
        item {
            Surface(color = Panel, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("REPORT CHART DEFAULTS", color = Teal, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text("Default chart metric", color = Muted, fontSize = 12.sp)
                    PrefDropdown(metric.label, ChartMetric.entries.map { it.label }) { label ->
                        metric = ChartMetric.entries.first { it.label == label }
                        prefs.edit().putString("chart_metric", metric.name).apply()
                    }
                    Text("Default time range", color = Muted, fontSize = 12.sp)
                    PrefDropdown(period.label, Period.entries.map { it.label }) { label ->
                        period = Period.entries.first { it.label == label }
                        prefs.edit().putString("chart_period", period.name).apply()
                    }
                    Text("Chart style", color = Muted, fontSize = 12.sp)
                    PrefDropdown(display.label, ChartDisplay.entries.map { it.label }) { label ->
                        display = ChartDisplay.entries.first { it.label == label }
                        prefs.edit().putString("chart_display", display.name).apply()
                    }
                    Text("These defaults are saved and applied the next time you open Reports.", color = Muted, fontSize = 12.sp)
                }
            }
        }
        item {
            CardLabel("About")
            Spacer(Modifier.height(6.dp))
            val context = env.context
            @Suppress("DEPRECATION")
            val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
            ScreenCard { SettingsRow("Version", version) }
            Spacer(Modifier.height(8.dp))
            if (canUpdate(context)) {
                val busy = env.ui.live.state != TripState.IDLE || env.ui.waitingForMovement
                TextButton(enabled = !busy, onClick = { updateRequest++ }) {
                    Text(if (busy) "Stop ride detection to check updates" else "Check for updates")
                }
            }
            CardLabel("© 2026 MotorPulse. All rights reserved.")
        }
    }
}

@Composable
private fun SettingsRow(title: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f), color = White, fontSize = 14.sp)
        Text(
            value + if (onClick != null) " ›" else "",
            Modifier.weight(0.72f, fill = false), color = Muted, fontSize = 12.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PrefDropdown(value: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
            Text(value)
            Spacer(Modifier.width(8.dp))
            Text("▾")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(option) }, onClick = {
                    expanded = false
                    onSelect(option)
                })
            }
        }
    }
}
