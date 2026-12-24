package com.sriram.bikemileagepro

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Garage
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings as SettingsIcon
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var db: TripDatabase
    private lateinit var store: ActiveTripStore
    private val ui = UiState()
    private val handler = Handler(Looper.getMainLooper())
    private val appPrefs by lazy { getSharedPreferences("app_state", MODE_PRIVATE) }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshLocationState()
        refreshRideNotifications()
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
                        intent?.getStringExtra(RideTrackingService.EXTRA_RESULT_MESSAGE)
                            ?: if (saved) "Trip saved (${fmt(km, 2)} km)." else "Trip ended before any movement was recorded.",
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
            refreshLocationState()
            maybeResumeGpsDetection()
            handler.postDelayed(this, 1000L)
        }
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(243, 250, 247)
        window.navigationBarColor = android.graphics.Color.rgb(255, 255, 255)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        TripMapConfiguration.initialize(this)
        db = TripDatabase(this)
        store = ActiveTripStore(this)
        if (intent.action == RideTrackingService.ACTION_SHOW_TRIPS) ui.openTripsRequest++
        db.vehicles() // guarantees at least one vehicle exists
        refreshLocationState()
        val saved = store.load()
        if (saved.state == TripState.RUNNING && !RideTrackingService.isAlive &&
            ui.hasLocationPermission) {
            sendServiceAction(RideTrackingService.ACTION_RESUME, true)
        }
        requestNeededPermissions()
        syncLive()
        val preferences = getSharedPreferences("app_settings", MODE_PRIVATE)
        appearanceChoice = preferences.getString("appearance_choice", null)
            ?: if (preferences.contains("dark_appearance")) {
                if (preferences.getBoolean("dark_appearance", false)) "Dark" else "Light"
            } else "System"
        setContent {
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val dark = when (appearanceChoice) {
                "Dark" -> true
                "Light" -> false
                else -> systemDark
            }
            if (darkAppearance != dark) darkAppearance = dark
            SideEffect {
                window.statusBarColor = if (dark) android.graphics.Color.rgb(7, 19, 33) else android.graphics.Color.rgb(243, 250, 247)
                window.navigationBarColor = if (dark) android.graphics.Color.rgb(9, 24, 39) else android.graphics.Color.WHITE
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MileageTheme {
                var intro by remember { mutableStateOf(savedInstanceState == null && intent.action == Intent.ACTION_MAIN) }
                if (intro) {
                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(650)
                        intro = false
                    }
                    MotorPulseIntro(dark)
                } else {
                    MotorPulseUpdates(ui.live.state != TripState.IDLE || ui.waitingForMovement)
                    MileageApp(Env(ui, actions, db, this@MainActivity, bump = { ui.dataVersion++ }))
                }
            }
        }
    }

    // ---------------------------------------------------------------- automatic ride lifecycle

    private fun maybeResumeGpsDetection() {
        if (RideTrackingService.isAlive || ui.live.state != TripState.IDLE ||
            !ui.hasLocationPermission || !ui.locationEnabled) return
        val vehicleId = RideTrackingService.enabledGpsVehicle(this) ?: return
        sendServiceAction(RideTrackingService.ACTION_ARM_GPS, true, vehicleId)
    }

    // ---------------------------------------------------------------- state sync

    private fun syncLive() {
        val t = store.load()
        ui.live = t
        ui.waitingForMovement = RideTrackingService.waitingVehicleId != null
        ui.gpsStopRemainingMs = RideTrackingService.gpsStopRemainingMs
        ui.gpsSignalMissing = RideTrackingService.gpsSignalMissing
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

    private fun refreshRideNotifications() {
        val notifications = getSystemService(NotificationManager::class.java)
        ui.rideNotificationsEnabled = notifications != null && notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(RideTrackingService.CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun requestNeededPermissions() {
        val required = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) required += Manifest.permission.POST_NOTIFICATIONS
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    // ------------------------------------------------------------------ actions

    private fun sendServiceAction(action: String, foreground: Boolean, vehicleId: Long = -1L) {
        val intent = Intent(this, RideTrackingService::class.java).setAction(action)
        if (vehicleId >= 0L) intent.putExtra(RideTrackingService.EXTRA_VEHICLE_ID, vehicleId)
        try {
            if (foreground) startForegroundService(intent) else startService(intent)
        } catch (_: SecurityException) {
            Toast.makeText(this, "Check the app’s location permissions.", Toast.LENGTH_LONG).show()
        } catch (_: IllegalStateException) {
            Toast.makeText(this, "Open MotorPulse to control the ride.", Toast.LENGTH_LONG).show()
        }
    }

    private val actions = object : AppActions {
        override fun savedVehicleId(): Long = appPrefs.getLong("selected_vehicle", -1L)
        override fun saveSelectedVehicle(id: Long) { appPrefs.edit().putLong("selected_vehicle", id).apply() }

        override fun readyToRide(vehicleId: Long) {
            refreshLocationState()
            if (!ui.hasLocationPermission || !ui.locationEnabled) {
                if (!ui.hasLocationPermission) requestNeededPermissions()
                ui.showLocationDialog = true
                return
            }
            sendServiceAction(RideTrackingService.ACTION_ARM_GPS, true, vehicleId)
        }

        override fun disableGpsDetection() = sendServiceAction(RideTrackingService.ACTION_DISARM_GPS, false)
        override fun keepRecording() = sendServiceAction(RideTrackingService.ACTION_KEEP_RECORDING, false)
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


        override fun requestPermissions() = requestNeededPermissions()
        override fun openLocationSettings() {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        override fun openRideNotificationSettings() {
            val notifications = getSystemService(NotificationManager::class.java)
            val channelBlocked = notifications != null && notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(RideTrackingService.CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
            val settings = Intent(if (channelBlocked) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            if (channelBlocked) settings.putExtra(Settings.EXTRA_CHANNEL_ID, RideTrackingService.CHANNEL_ID)
            startActivity(settings)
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
        refreshRideNotifications()
        syncLive()
        ui.dataVersion++
        // First time the app is opened with permission but location switched off: ask to turn it on.
        if (ui.hasLocationPermission && !ui.locationEnabled && !promptedOnce) {
            promptedOnce = true
            ui.showLocationDialog = true
        }
        handler.post(ticker)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == RideTrackingService.ACTION_SHOW_TRIPS) ui.openTripsRequest++
    }

    private var promptedOnce = false

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        try { unregisterReceiver(receiver) } catch (_: IllegalArgumentException) {}
    }

    override fun onDestroy() {
        try { db.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}

@Composable
private fun MileageTheme(content: @Composable () -> Unit) {
    val colors = if (darkAppearance) darkColorScheme(
        primary = Teal, onPrimary = AccentInk, secondary = Orange, background = Ink,
        surface = Panel, onSurface = White, onBackground = White,
        surfaceVariant = Panel2, onSurfaceVariant = Muted, error = Red, outline = CardBorder
    ) else lightColorScheme(
        primary = Teal, onPrimary = AccentInk, secondary = Orange, background = Ink,
        surface = Panel, onSurface = White, onBackground = White,
        surfaceVariant = Panel2, onSurfaceVariant = Muted,
        onSecondary = AccentInk, error = Red, onError = AccentInk, outline = Muted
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
    MaterialTheme(colorScheme = colors.copy(primaryContainer = Panel2, onPrimaryContainer = White,
        secondaryContainer = Panel2, onSecondaryContainer = White, surfaceTint = Teal,
        surfaceContainer = Panel, surfaceContainerHigh = Panel2, surfaceContainerHighest = Panel2,
        surfaceContainerLow = NavigationPanel, surfaceContainerLowest = NavigationPanel),
        shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp)),
        typography = typography, content = content)
}

private enum class Screen(val label: String) {
    HOME("Dashboard"), VEHICLE("Garage"), MORE("More"), SERVICE("Maintenance"), TRIPS("Trips"), FUEL("Fuel"), SETTINGS("Settings"), ADD_FUEL("Add fuel"),
    TRIP_DETAILS("Trip details"), TRIP_MAP("Trip map"), ANALYTICS("Reports")

}

@Composable
private fun MileageApp(env: Env) {
    val ui = env.ui
    val db = env.db
    var selected by rememberSaveable { mutableStateOf(Screen.HOME) }
    var rideFromHome by rememberSaveable { mutableStateOf(false) }
    var selectedTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    var liveMapTripUid by rememberSaveable { mutableStateOf<String?>(null) }
    val tripListState = rememberLazyListState()
    LaunchedEffect(ui.openTripsRequest) {
        if (ui.openTripsRequest > 0) selected = Screen.TRIPS
    }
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
    val trips = remember(version, vehicle.id) { db.trips(vehicle.id, -1, true) }
    LaunchedEffect(selected, ui.live.state, ui.live.uid, ui.waitingForMovement, trips) {
        if (selected == Screen.TRIP_MAP && ui.live.uid.isNotBlank()) liveMapTripUid = ui.live.uid
        if (selected == Screen.TRIP_MAP && ui.live.state == TripState.IDLE && !ui.waitingForMovement) {
            selectedTripId = trips.firstOrNull { it.uid == liveMapTripUid }?.id
            selected = if (selectedTripId == null) Screen.TRIPS else Screen.TRIP_DETAILS
        }
    }
    val fuels = remember(version, vehicle.id) { db.fuels(vehicle.id) }
    val intervals = remember(fuels) { MileageCalc.intervals(fuels) }
    val overall = remember(intervals, trips) { MileageCalc.overall(intervals, trips) }
    val tank = remember(version, vehicle.id) {
        projectTank(db.tankProfile(vehicle.id), db.tankAdjustments(vehicle.id), trips, fuels, intervals)
    }
    val tripMileage = tank.mileage
    var panel by rememberSaveable { mutableStateOf("") }
    val openTank: (String) -> Unit = { panel = it }
    if (panel.isNotEmpty()) key(vehicle.id, panel) {
        if (panel == "history") TankHistory(tank, dismiss = { panel = "" }, refill = {
            panel = ""
            savedFuelVehicle = null
            selected = Screen.ADD_FUEL
        }, adjust = { panel = "adjust" })
        else TankEditor(appEnv, vehicle.id, tank, details, panel == "adjust", ui.live.vehicleId == vehicle.id &&
            ui.live.state != TripState.IDLE) { panel = "" }
    }
    val closeScreen = {
        selected = when (selected) {
            Screen.SERVICE -> Screen.MORE
            Screen.ADD_FUEL -> Screen.FUEL
            Screen.SETTINGS -> settingsReturn
            Screen.TRIP_DETAILS -> if (rideFromHome) Screen.HOME else Screen.TRIPS
            Screen.TRIP_MAP -> Screen.TRIPS
            else -> Screen.HOME
        }
    }
    BackHandler(enabled = selected != Screen.HOME, onBack = closeScreen)

    val fullScreen = selected in listOf(Screen.ADD_FUEL, Screen.TRIP_MAP, Screen.ANALYTICS)
    Box(Modifier.fillMaxSize().background(BackgroundGradient)) {
    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = if (fullScreen) WindowInsets.safeDrawing
        else WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        bottomBar = {
            if (!fullScreen) {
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
                val openSettings = { settingsReturn = selected; selected = Screen.SETTINGS }
                if (selected == Screen.HOME) {
                    DashboardHeader(vehicles, vehicle, onPick = { vehicleId = it.id }, onSettings = openSettings)
                } else {
                    TopHeader(
                        screen = selected, vehicles = vehicles, current = vehicle,
                        onPick = { vehicleId = it.id },
                        onBack = closeScreen,
                        onSettings = openSettings,
                        onAddFuel = { savedFuelVehicle = null; selected = Screen.ADD_FUEL }
                    )
                }
                if (selected == Screen.TRIPS && (!ui.hasLocationPermission || !ui.locationEnabled)) LocationBanner(env)
                when (selected) {
                    Screen.MORE -> MorePanel({ selected = Screen.SERVICE }, { selected = Screen.ANALYTICS }, openSettings)
                    Screen.SERVICE -> key(vehicle.id) { ServicePanel(appEnv, vehicle, details, fuels) }
                    Screen.HOME -> DashboardScreen(
                        env.context, fuels, trips, intervals, tripMileage,
                        activeTrip = ui.live.takeIf { it.state != TripState.IDLE && it.vehicleId == vehicle.id },
                        tank = tank, onTank = openTank, vehicleName = vehicle.name, onTrips = { selected = Screen.TRIPS },
                        onFuel = { savedFuelVehicle = null; selected = Screen.ADD_FUEL }, onRide = { id -> rideFromHome = true; selectedTripId = id; selected = Screen.TRIP_DETAILS }, onAnalytics = { selected = Screen.ANALYTICS }
                    )
                    Screen.ANALYTICS -> RideAnalyticsScreen(fuels, trips, intervals, tank)
                    Screen.VEHICLE -> VehicleScreen(
                        appEnv, vehicles, vehicle, details, overall, fuels, tank.profile, version, openTank, onSelect = { vehicleId = it }
                    )
                    Screen.TRIPS -> TripsScreen(
                        appEnv, vehicle, trips, tripMileage, tripListState,
                        onOpenTrip = { id -> rideFromHome = false; selectedTripId = id; selected = Screen.TRIP_DETAILS },
                        onOpenMap = { rideFromHome = false; liveMapTripUid = ui.live.uid; selected = Screen.TRIP_MAP }
                    )
                    Screen.TRIP_DETAILS -> {
                        val trip = remember(vehicle.id, selectedTripId, version) { selectedTripId?.let { db.tripDetails(vehicle.id, it) } }
                        if (trip != null) TripDetailsScreen(appEnv, trip, tripMileage[trip.id], tank.consumption[trip.id], onDeleted = closeScreen)
                        else EmptyState("Trip unavailable", "Go back to your saved trips.")
                    }
                    Screen.TRIP_MAP -> LiveTripMapScreen(appEnv)
                    Screen.FUEL -> FuelScreen(appEnv, fuels, intervals, overall, tank, openTank, saved = savedFuelVehicle == vehicle.id)
                    Screen.ADD_FUEL -> AddFuelScreen(appEnv, vehicle, fuels, overall, tank.profile) {
                        savedFuelVehicle = vehicle.id
                        selected = Screen.FUEL
                    }
                    Screen.SETTINGS -> SettingsScreen(appEnv, vehicles.size, onOpenVehicle = { selected = Screen.VEHICLE })
                }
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
        Screen.HOME to Icons.Default.Home,
        Screen.VEHICLE to Icons.Default.Garage,
        Screen.TRIPS to Icons.Default.Route,
        Screen.FUEL to Icons.Default.LocalGasStation,
        Screen.MORE to Icons.Default.MoreVert
    )
    Surface(color = NavigationPanel, border = BorderStroke(1.dp, CardBorder)) {
        Box(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars),
            contentAlignment = Alignment.Center
        ) {
            Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = 62.dp)) {
                entries.forEach { (screen, icon) ->
                    val active = screen == selected || (screen == Screen.MORE && selected == Screen.SERVICE) || (selected == Screen.TRIP_DETAILS && screen == Screen.TRIPS)
                    val tint = if (active && selected == Screen.TRIP_DETAILS) TripAccent else if (active) Teal else Muted
                    Column(
                        Modifier.weight(1f).heightIn(min = 62.dp)
                            .selectable(selected = active, role = Role.Tab, onClick = { onSelect(screen) })
                            .padding(horizontal = 2.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
                    ) {
                        Box(Modifier.background(if (active && selected == Screen.TRIP_DETAILS) androidx.compose.ui.graphics.SolidColor(TripAccent) else if (active) PrimaryGradient else androidx.compose.ui.graphics.SolidColor(NavigationPanel), RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Icon(icon, contentDescription = null, tint = if (active && selected == Screen.TRIP_DETAILS) Ink else if (active) AccentInk else tint, modifier = Modifier.size(25.dp))
                        }
                        Text(if (screen == Screen.HOME) "Home" else screen.label, color = tint, fontSize = 12.sp, maxLines = 1,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardHeader(
    vehicles: List<Vehicle>, current: Vehicle, onPick: (Vehicle) -> Unit, onSettings: () -> Unit
) {
    var showVehicles by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.motorpulse_mark), null,
            modifier = Modifier.size(34.dp).then(Modifier.graphicsLayer { scaleX = 1.65f; scaleY = 1.65f }), tint = TripAccent)
        Text("MotorPulse", Modifier.weight(1.2f), color = White, fontSize = 18.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f)) {
            Surface(onClick = { showVehicles = true }, shape = RoundedCornerShape(24.dp),
                color = Panel2, border = BorderStroke(1.dp, CardBorder)) {
                Row(Modifier.padding(start = 10.dp, end = 4.dp).heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(current.name, Modifier.weight(1f), color = White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.ArrowDropDown, contentDescription = "Switch vehicle", tint = White)
                }
            }
            DropdownMenu(expanded = showVehicles, onDismissRequest = { showVehicles = false }) {
                vehicles.forEach { vehicle ->
                    DropdownMenuItem(
                        text = { Text(vehicle.name) },
                        onClick = { showVehicles = false; onPick(vehicle) }
                    )
                }
            }
        }
        HeaderIcon(onClick = onSettings) { Icon(Icons.Default.SettingsIcon, contentDescription = "Settings") }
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
        val showBack = screen in listOf(Screen.SERVICE, Screen.SETTINGS, Screen.ADD_FUEL, Screen.TRIP_DETAILS, Screen.TRIP_MAP, Screen.ANALYTICS)
        if (showBack) {
            HeaderIcon(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = if (screen == Screen.TRIP_DETAILS) TripAccent else LocalContentColor.current) }
        }
        Text(
            screen.label, Modifier.weight(1f), color = White, fontSize = if (screen == Screen.SERVICE) 18.sp else 22.sp, lineHeight = 29.sp,
            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        if (screen == Screen.TRIPS || screen == Screen.SERVICE) {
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
    Surface(color = Color(0xFFFFF1CF)) {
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
                    "MotorPulse needs location permission to record trip distance, speed and the start/end points. " +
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
