package com.sriram.bikemileagepro

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings as SettingsIcon
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private lateinit var db: TripDatabase
    private lateinit var store: ActiveTripStore
    private lateinit var elm: ElmBleConnection
    private val ui = UiState()
    private val handler = Handler(Looper.getMainLooper())
    private val appPrefs by lazy { getSharedPreferences("app_state", MODE_PRIVATE) }
    private var scanCallback: ScanCallback? = null
    private val scanFound = linkedMapOf<String, ScannedDevice>()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshLocationState()
        if (ui.hasLocationPermission && !ui.locationEnabled) ui.showLocationDialog = true
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                RideTrackingService.ACTION_UPDATE -> syncLive()
                RideTrackingService.ACTION_FINISHED -> {
                    val saved = intent?.getBooleanExtra(RideTrackingService.EXTRA_SAVED, false) ?: false
                    val km = intent?.getDoubleExtra(RideTrackingService.EXTRA_DISTANCE, 0.0) ?: 0.0
                    Toast.makeText(
                        this@MainActivity,
                        if (saved) "Trip saved (${fmt(km, 2)} km)." else "Trip ended — too short to save (under 20 m).",
                        Toast.LENGTH_LONG
                    ).show()
                    ui.dataVersion++
                    syncLive()
                }
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            syncLive()
            handler.postDelayed(this, 1000L)
        }
    }

    private val stopScanRunnable = Runnable { stopScan() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TripMapConfiguration.initialize(this)
        db = TripDatabase(this)
        store = ActiveTripStore(this)
        elm = ElmBleConnection(this, onReadings = { ui.obdReadings = it }) { state, message ->
            ui.obdState = state
            ui.obdMessage = message
            if (state == ObdState.DISCONNECTED || state == ObdState.ERROR) ui.connectedName = ""
            // Automatic ride mode requires BOTH GPS and a live OBD Bluetooth connection.
            if (state == ObdState.ADAPTER_READY || state == ObdState.ECU_READY) {
                maybeAutoStartTrip()
            } else if (state == ObdState.DISCONNECTED || state == ObdState.ERROR) {
                stopTripForLostPrerequisite("Bluetooth OBD connection lost")
            }
        }
        db.vehicles() // guarantees at least one vehicle exists
        // If the process died while a trip was running, convert it to PAUSED so it can be resumed or saved.
        val saved = store.load()
        if (saved.state == TripState.RUNNING && !RideTrackingService.isAlive) {
            store.save(store.settleInterrupted(saved), sync = true)
        }
        refreshLocationState()
        requestNeededPermissions()
        syncLive()
        setContent {
            MileageTheme {
                MileageApp(Env(ui, actions, db, this@MainActivity, bump = { ui.dataVersion++ }))
            }
        }
    }

    // ---------------------------------------------------------------- automatic ride lifecycle

    /** Start only when GPS is enabled and the BLE adapter has completed its connection setup. */
    private fun maybeAutoStartTrip() {
        refreshLocationState()
        if (!ui.hasLocationPermission || !ui.locationEnabled) return
        if (ui.obdState != ObdState.ADAPTER_READY && ui.obdState != ObdState.ECU_READY) return
        val vehicleId = actions.savedVehicleId().takeIf { it >= 0L } ?: db.vehicles().firstOrNull()?.id ?: -1L
        if (vehicleId < 0L || store.load().state != TripState.IDLE) return
        appPrefs.edit().putLong("selected_vehicle", vehicleId).apply()
        sendServiceAction(RideTrackingService.ACTION_START, true, vehicleId)
        Toast.makeText(this, "Auto trip started: GPS and Bluetooth connected", Toast.LENGTH_SHORT).show()
    }

    /** A lost prerequisite ends and saves the active trip exactly once. */
    private fun stopTripForLostPrerequisite(reason: String) {
        if (store.load().state != TripState.IDLE) {
            sendServiceAction(RideTrackingService.ACTION_STOP, false)
            Toast.makeText(this, "Trip automatically stopped: $reason", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------- state sync

    private fun syncLive() {
        val t = store.load()
        ui.live = t
        ui.elapsedMs = t.elapsedMillis()
        ui.needsRecovery = t.state != TripState.IDLE && !RideTrackingService.isAlive
    }

    private fun gpsEnabled(): Boolean {
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        return try { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) } catch (_: Exception) { false }
    }

    private fun refreshLocationState() {
        ui.hasLocationPermission =
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ui.locationEnabled = gpsEnabled()
    }

    private fun requestNeededPermissions() {
        val required = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 31) {
            required += Manifest.permission.BLUETOOTH_SCAN
            required += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) required += Manifest.permission.POST_NOTIFICATIONS
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    // ------------------------------------------------------------------ actions

    private fun sendServiceAction(action: String, foreground: Boolean, vehicleId: Long = -1L) {
        val intent = Intent(this, RideTrackingService::class.java).setAction(action)
        if (vehicleId >= 0L) intent.putExtra(RideTrackingService.EXTRA_VEHICLE_ID, vehicleId)
        if (foreground && Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    private val actions = object : AppActions {
        override fun savedVehicleId(): Long = appPrefs.getLong("selected_vehicle", -1L)
        override fun saveSelectedVehicle(id: Long) { appPrefs.edit().putLong("selected_vehicle", id).apply() }

        override fun startTrip(vehicleId: Long) {
            refreshLocationState()
            if (!ui.hasLocationPermission) {
                requestNeededPermissions()
                ui.showLocationDialog = true
                return
            }
            if (!ui.locationEnabled) { ui.showLocationDialog = true; return }
            if (ui.live.state != TripState.IDLE) {
                Toast.makeText(this@MainActivity, "A trip is already in progress.", Toast.LENGTH_SHORT).show()
                return
            }
            sendServiceAction(RideTrackingService.ACTION_START, true, vehicleId)
            Toast.makeText(this@MainActivity, "Trip tracking started", Toast.LENGTH_SHORT).show()
        }

        override fun pauseTrip() = sendServiceAction(RideTrackingService.ACTION_PAUSE, false)
        override fun resumeTrip() {
            refreshLocationState()
            if (!ui.locationEnabled) { ui.showLocationDialog = true; return }
            sendServiceAction(RideTrackingService.ACTION_RESUME, !RideTrackingService.isAlive)
        }
        override fun stopTrip() = sendServiceAction(RideTrackingService.ACTION_STOP, false)

        override fun resumeRecovered() {
            refreshLocationState()
            if (!ui.hasLocationPermission || !ui.locationEnabled) { ui.showLocationDialog = true; return }
            ui.needsRecovery = false
            sendServiceAction(RideTrackingService.ACTION_RESUME, true)
        }
        override fun saveRecovered() {
            ui.needsRecovery = false
            sendServiceAction(RideTrackingService.ACTION_STOP, false)
        }
        override fun discardRecovered() {
            store.clear()
            db.clearActivePoints()
            ui.needsRecovery = false
            syncLive()
            Toast.makeText(this@MainActivity, "Unfinished trip discarded.", Toast.LENGTH_SHORT).show()
        }

        override fun scanBle() = startScan()
        override fun connectBle(device: ScannedDevice) = connectDevice(device)
        override fun refreshObdReadings() = elm.refreshReadings()
        override fun disconnectBle() { elm.disconnect(); ui.connectedName = "" }

        override fun requestPermissions() = requestNeededPermissions()
        override fun openLocationSettings() {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        override fun openAppSettings() {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        }
        override fun openMap(lat: Double, lon: Double, label: String) {
            val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(label)})")
            try { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            catch (_: ActivityNotFoundException) {
                Toast.makeText(this@MainActivity, "No maps app installed.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------------------------------------------------------------------- BLE

    private fun bleAllowed(): Boolean {
        if (Build.VERSION.SDK_INT >= 31 &&
            (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)) {
            requestNeededPermissions()
            ui.scanMessage = "Allow “Nearby devices”, then scan again."
            return false
        }
        if (Build.VERSION.SDK_INT < 31 && !ui.hasLocationPermission) {
            requestNeededPermissions()
            ui.scanMessage = "Allow location permission (required for Bluetooth scanning on this Android version)."
            return false
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun startScan() {
        if (!bleAllowed()) return
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) { ui.scanMessage = "Turn on Bluetooth first."; return }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) { ui.scanMessage = "BLE scanner unavailable."; return }
        stopScan()
        scanFound.clear()
        ui.scanResults = emptyList()
        ui.scanning = true
        ui.scanMessage = "Scanning nearby BLE devices…"
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = addResult(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { addResult(it) } }
            override fun onScanFailed(errorCode: Int) {
                ui.scanning = false
                ui.scanMessage = "Scan failed (error $errorCode)."
            }
        }
        scanCallback = cb
        try {
            scanner.startScan(cb)
            handler.postDelayed(stopScanRunnable, 10_000L)
        } catch (_: SecurityException) {
            ui.scanning = false
            ui.scanMessage = "Bluetooth permission denied."
        }
    }

    @SuppressLint("MissingPermission")
    private fun addResult(r: ScanResult) {
        val name = (try { r.scanRecord?.deviceName ?: r.device.name } catch (_: SecurityException) { null }) ?: ""
        val upper = name.uppercase()
        val likely = listOf("OBD", "ELM", "VLINK", "VGATE", "ICAR", "LELINK", "VIECAR", "CARISTA", "KONNWEI", "OBDLINK", "V-LINK")
            .any { upper.contains(it) }
        scanFound[r.device.address] = ScannedDevice(
            name.ifBlank { "Unnamed BLE device" }, r.device.address, r.rssi, likely, r.device
        )
        ui.scanResults = scanFound.values.sortedWith(compareByDescending<ScannedDevice> { it.likelyObd }.thenByDescending { it.rssi })
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        handler.removeCallbacks(stopScanRunnable)
        val cb = scanCallback
        if (cb != null) {
            try {
                (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner?.stopScan(cb)
            } catch (_: Exception) {}
        }
        scanCallback = null
        if (ui.scanning) {
            ui.scanning = false
            ui.scanMessage = if (scanFound.isEmpty())
                "No BLE devices found. Make sure the adapter is plugged in and is a BLE (not classic Bluetooth) model."
            else "Found ${scanFound.size} device(s). Tap CONNECT on your adapter."
        }
    }

    private fun connectDevice(d: ScannedDevice) {
        if (!bleAllowed()) return
        stopScan()
        ui.connectedName = d.name
        ui.obdVehicleId = actions.savedVehicleId()
        ui.obdReadings = ObdReadings()
        elm.connect(d.device)
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction(RideTrackingService.ACTION_UPDATE)
            addAction(RideTrackingService.ACTION_FINISHED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(receiver, filter)
        refreshLocationState()
        maybeAutoStartTrip()
        // First time the app is opened with permission but location switched off: ask to turn it on.
        if (ui.hasLocationPermission && !ui.locationEnabled && !promptedOnce) {
            promptedOnce = true
            ui.showLocationDialog = true
        }
        handler.post(ticker)
    }

    private var promptedOnce = false

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        try { unregisterReceiver(receiver) } catch (_: IllegalArgumentException) {}
    }

    override fun onDestroy() {
        stopScan()
        if (isFinishing) elm.disconnect()
        try { db.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}

@Composable
private fun MileageTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Teal, onPrimary = AccentInk, secondary = Orange, background = Ink,
        surface = Panel, onSurface = White, onBackground = White,
        surfaceVariant = Panel2, onSurfaceVariant = Muted
    )
    val default = Typography()
    val typography = default.copy(
        displayLarge = default.displayLarge.copy(fontFamily = AppFont),
        displayMedium = default.displayMedium.copy(fontFamily = AppFont),
        displaySmall = default.displaySmall.copy(fontFamily = AppFont),
        headlineLarge = default.headlineLarge.copy(fontFamily = AppFont),
        headlineMedium = default.headlineMedium.copy(fontFamily = AppFont),
        headlineSmall = default.headlineSmall.copy(fontFamily = AppFont),
        titleLarge = default.titleLarge.copy(fontFamily = AppFont),
        titleMedium = default.titleMedium.copy(fontFamily = AppFont),
        titleSmall = default.titleSmall.copy(fontFamily = AppFont),
        bodyLarge = default.bodyLarge.copy(fontFamily = AppFont),
        bodyMedium = default.bodyMedium.copy(fontFamily = AppFont),
        bodySmall = default.bodySmall.copy(fontFamily = AppFont),
        labelLarge = default.labelLarge.copy(fontFamily = AppFont),
        labelMedium = default.labelMedium.copy(fontFamily = AppFont),
        labelSmall = default.labelSmall.copy(fontFamily = AppFont)
    )
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}

private enum class Screen(val label: String) {
    HOME("Dashboard"), VEHICLE("Vehicle"), TRIPS("Trip"), FUEL("Fuel"), SETTINGS("Settings"), ADD_FUEL("Add fuel")
}

@Composable
private fun MileageApp(env: Env) {
    val ui = env.ui
    val db = env.db
    var selected by remember { mutableStateOf(Screen.HOME) }
    var settingsReturn by remember { mutableStateOf(Screen.HOME) }
    var savedFuelVehicle by remember { mutableStateOf<Long?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var vehicleId by remember { mutableLongStateOf(env.actions.savedVehicleId()) }
    val version = ui.dataVersion + refresh
    val appEnv = remember(env) { Env(env.ui, env.actions, env.db, env.context, bump = { refresh++ }) }

    val vehicles = remember(version) { db.vehicles() }
    val vehicle = vehicles.firstOrNull { it.id == vehicleId } ?: vehicles.first()
    LaunchedEffect(vehicle.id) {
        if (vehicle.id != vehicleId) vehicleId = vehicle.id
        env.actions.saveSelectedVehicle(vehicle.id)
    }

    val details = remember(version, vehicle.id) { vehicleDetails(env.context, vehicle.id) }
    val trips = remember(version, vehicle.id) { db.trips(vehicle.id) }
    val fuels = remember(version, vehicle.id) { db.fuels(vehicle.id) }
    val intervals = remember(fuels) { MileageCalc.intervals(fuels) }
    val overall = remember(intervals, trips) { MileageCalc.overall(intervals, trips) }
    val level = ui.obdReadings.fuelLevelPercent.takeIf { ui.obdVehicleId == vehicle.id }
    val estimatedRange = details.tankLitres?.let { capacity ->
        level?.takeIf { it in 0.0..100.0 && overall > 0 }?.let { capacity * (it / 100) * overall }
    }?.takeIf { it.isFinite() }
    val tripMileage = remember(trips, intervals, overall) {
        trips.associate { it.id to MileageCalc.tripMileage(it, intervals, overall) }
    }
    val closeScreen = {
        selected = when (selected) {
            Screen.ADD_FUEL -> Screen.FUEL
            Screen.SETTINGS -> settingsReturn
            else -> Screen.HOME
        }
    }
    BackHandler(enabled = selected != Screen.HOME, onBack = closeScreen)

    Scaffold(
        containerColor = Ink,
        contentWindowInsets = if (selected == Screen.ADD_FUEL) WindowInsets.safeDrawing
        else WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        bottomBar = {
            if (selected != Screen.ADD_FUEL) {
                ScreenNavigation(selected) {
                    selected = it
                    refresh++
                }
            }
        }
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                TopHeader(
                    screen = selected, vehicles = vehicles, current = vehicle,
                    onPick = { vehicleId = it.id },
                    onBack = closeScreen,
                    onSettings = { settingsReturn = selected; selected = Screen.SETTINGS },
                    onAddFuel = { savedFuelVehicle = null; selected = Screen.ADD_FUEL }
                )
                if ((selected == Screen.HOME || selected == Screen.TRIPS) &&
                    (!ui.hasLocationPermission || !ui.locationEnabled)) LocationBanner(env)
                when (selected) {
                    Screen.HOME -> {
                        val prefs = remember(env.context) { env.context.getSharedPreferences("app_settings", Context.MODE_PRIVATE) }
                        val weekStart = WeekStart.fromPreference(prefs.getString(WEEK_START_PREF, null))
                        val week = RideWeek.containing(java.time.LocalDate.now(), weekStart)
                        val weekly = remember(version, vehicle.id, week) { db.weeklyRides(vehicle.id, week) }
                        DashboardScreen(
                            env.context, overall, estimatedRange, fuels, trips, intervals, tripMileage, weekly,
                            onOpenTrips = { selected = Screen.TRIPS }
                        )
                    }
                    Screen.VEHICLE -> VehicleScreen(
                        appEnv, vehicles, vehicle, details, overall, fuels, onSelect = { vehicleId = it }
                    )
                    Screen.TRIPS -> TripsScreen(appEnv, vehicle, trips, tripMileage, overall, onOpenVehicle = { selected = Screen.VEHICLE })
                    Screen.FUEL -> FuelScreen(appEnv, fuels, intervals, overall, saved = savedFuelVehicle == vehicle.id)
                    Screen.ADD_FUEL -> AddFuelScreen(appEnv, vehicle, fuels, overall) {
                        savedFuelVehicle = vehicle.id
                        selected = Screen.FUEL
                    }
                    Screen.SETTINGS -> SettingsScreen(appEnv, vehicles.size, onOpenVehicle = { selected = Screen.VEHICLE })
                }
            }
        }
    }

    if (ui.showLocationDialog) LocationDialog(env)
    if (ui.needsRecovery) RecoveryDialog(env)
}

@Composable
private fun ScreenNavigation(selected: Screen, onSelect: (Screen) -> Unit) {
    val entries = listOf(
        Screen.HOME to Icons.Default.Dashboard,
        Screen.VEHICLE to Icons.AutoMirrored.Filled.DirectionsBike,
        Screen.TRIPS to Icons.Default.LocationOn,
        Screen.FUEL to Icons.Default.WaterDrop
    )
    Box(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars),
        contentAlignment = Alignment.BottomCenter
    ) {
        Box(
            Modifier.fillMaxWidth().height(68.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(NavigationPanel)
        )
        Row(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().height(80.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            entries.forEach { (screen, icon) ->
                val active = screen == selected
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.offset(y = if (active) (-8).dp else 4.dp)
                            .size(if (active) 60.dp else 48.dp)
                            .clip(CircleShape).background(if (active) Teal else Color.Transparent)
                            .selectable(selected = active, role = Role.Tab, onClick = { onSelect(screen) }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = screen.label, tint = if (active) AccentInk else Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopHeader(
    screen: Screen, vehicles: List<Vehicle>, current: Vehicle, onPick: (Vehicle) -> Unit,
    onBack: () -> Unit, onSettings: () -> Unit, onAddFuel: () -> Unit
) {
    var open by remember(screen) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val showBack = screen == Screen.SETTINGS || screen == Screen.ADD_FUEL
        if (showBack) {
            HeaderIcon(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        }
        Text(
            screen.label, Modifier.weight(1f), color = White, fontSize = 24.sp, lineHeight = 29.sp,
            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        if (screen == Screen.HOME || screen == Screen.TRIPS) {
            Box(Modifier.fillMaxWidth(0.33f)) {
                Surface(onClick = { open = true }, shape = CircleShape, color = Panel, border = BorderStroke(1.dp, CardBorder)) {
                    Row(
                        Modifier.padding(start = 10.dp, end = 4.dp).heightIn(min = 42.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(7.dp).background(Teal, CircleShape))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            current.name, Modifier.weight(1f, fill = false), color = White,
                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Switch vehicle", tint = Muted)
                    }
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    vehicles.forEach { v ->
                        DropdownMenuItem(
                            text = { Text(if (v.id == current.id) "● ${v.name}" else v.name) },
                            onClick = { open = false; onPick(v) }
                        )
                    }
                }
            }
        }
        if (screen == Screen.FUEL) {
            Button(onClick = onAddFuel, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("+ Add") }
        }
        if (!showBack) {
            HeaderIcon(onClick = onSettings) { Icon(Icons.Default.SettingsIcon, contentDescription = "Settings") }
        }
    }
}

@Composable
private fun HeaderIcon(onClick: () -> Unit, icon: @Composable () -> Unit) {
    Surface(
        onClick = onClick, modifier = Modifier.size(48.dp), shape = CircleShape,
        color = Panel, contentColor = White, border = BorderStroke(1.dp, CardBorder)
    ) {
        Box(contentAlignment = Alignment.Center) { icon() }
    }
}

@Composable
private fun LocationBanner(env: Env) {
    val ui = env.ui
    Surface(color = Color(0xFF3A2A12)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.LocationOn, contentDescription = null, tint = Orange, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (!ui.hasLocationPermission) "Location permission is off — trips cannot be tracked."
                else "Location (GPS) is turned off — trips cannot be tracked.",
                color = Orange, fontSize = 12.sp, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { ui.showLocationDialog = true }) { Text("FIX", color = Teal, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun LocationDialog(env: Env) {
    val ui = env.ui
    AlertDialog(
        onDismissRequest = { ui.showLocationDialog = false },
        containerColor = Panel,
        title = { Text("Turn on location", color = White, fontWeight = FontWeight.Bold) },
        text = {
            Text(
                if (!ui.hasLocationPermission)
                    "Bike Mileage Pro needs location permission to record trip distance, speed and the start/end points. " +
                        "If the permission prompt does not appear, open the app settings and allow Location."
                else
                    "Location (GPS) is switched off on this phone. Turn it on in the system settings, then come back to the app.",
                color = Muted
            )
        },
        confirmButton = {
            TextButton(onClick = {
                ui.showLocationDialog = false
                if (!ui.hasLocationPermission) env.actions.openAppSettings() else env.actions.openLocationSettings()
            }) { Text(if (!ui.hasLocationPermission) "APP SETTINGS" else "OPEN LOCATION SETTINGS", color = Teal) }
        },
        dismissButton = {
            TextButton(onClick = {
                ui.showLocationDialog = false
                if (!ui.hasLocationPermission) env.actions.requestPermissions()
            }) { Text(if (!ui.hasLocationPermission) "ASK AGAIN" else "NOT NOW", color = Muted) }
        }
    )
}

@Composable
private fun RecoveryDialog(env: Env) {
    val t = env.ui.live
    AlertDialog(
        onDismissRequest = {},
        containerColor = Panel,
        title = { Text("Unfinished trip found", color = White, fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "The app was closed while a trip was in progress: ${fmt(t.distanceKm, 2)} km, " +
                    "${formatDuration(t.elapsedMillis())} so far. Resume tracking, save it as it is, or discard it. " +
                    "Distance travelled while tracking was not running is not included.",
                color = Muted
            )
        },
        confirmButton = {
            TextButton(onClick = { env.actions.resumeRecovered() }) { Text("RESUME", color = Teal, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { env.actions.saveRecovered() }) { Text("SAVE", color = Teal) }
                TextButton(onClick = { env.actions.discardRecovered() }) { Text("DISCARD", color = Orange) }
            }
        }
    )
}
