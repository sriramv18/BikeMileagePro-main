package com.sriram.bikemileagepro

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Foreground GPS trip service: start / pause / resume / stop.
 *
 * All trip state lives in [ActiveTripStore] (and route points in SQLite), never only in memory, so:
 *  - a repeated START or STOP cannot create a second trip or a second saved row,
 *  - if Android kills the process the trip can be resumed or saved when the app is reopened,
 *  - the trip uid is UNIQUE in the database, so even a replayed save cannot insert twice.
 */
class RideTrackingService : Service(), LocationListener, SensorEventListener {
    companion object {
        const val ACTION_START = "com.sriram.bikemileagepro.START"
        const val ACTION_ARM_GPS = "com.sriram.bikemileagepro.ARM_GPS"
        const val ACTION_DISARM_GPS = "com.sriram.bikemileagepro.DISARM_GPS"
        const val ACTION_KEEP_RECORDING = "com.sriram.bikemileagepro.KEEP_RECORDING"
        const val ACTION_PAUSE = "com.sriram.bikemileagepro.PAUSE"
        const val ACTION_RESUME = "com.sriram.bikemileagepro.RESUME"
        const val ACTION_STOP = "com.sriram.bikemileagepro.STOP"
        const val ACTION_UPDATE = "com.sriram.bikemileagepro.UPDATE"
        const val ACTION_FINISHED = "com.sriram.bikemileagepro.FINISHED"
        const val ACTION_SHOW_TRIPS = "com.sriram.bikemileagepro.SHOW_TRIPS"
        const val EXTRA_VEHICLE_ID = "vehicle_id"
        const val EXTRA_SAVED = "saved"
        const val EXTRA_DISTANCE = "distance_km"
        const val EXTRA_RESULT_MESSAGE = "result_message"
        const val CHANNEL_ID = "bike_ride_tracking"
        private const val NOTIFICATION_ID = 41
        private const val TRIP_RESULT_ID = 42


        private const val WAITING_FIX_INTERVAL_MS = 1_000L
        private const val GPS_DETECTION_PREFS = "gps_ride_detection"
        fun enabledGpsVehicle(context: Context): Long? =
            context.getSharedPreferences(GPS_DETECTION_PREFS, MODE_PRIVATE)
                .getLong("vehicle_id", -1L).takeIf { it >= 0L }
        private val recoveryText = kotlinx.coroutines.flow.MutableStateFlow("")
        val recoveryStatus: kotlinx.coroutines.flow.StateFlow<String> = recoveryText
        private val preview = kotlinx.coroutines.flow.MutableStateFlow<Pair<Double, Double>?>(null)
        val waitingPosition: kotlinx.coroutines.flow.StateFlow<Pair<Double, Double>?> = preview
        private val startupStatus = kotlinx.coroutines.flow.MutableStateFlow("Acquiring GPS…")
        val waitingStatus: kotlinx.coroutines.flow.StateFlow<String> = startupStatus
        private var recentGps: Location? = null
        var waitingVehicleId: Long? = null
            private set
        var gpsStopRemainingMs: Long? = null
            private set
        var gpsSignalMissing = false
            private set

        /** True while a service instance exists in this process. */
        @Volatile var isAlive = false
    }

    private lateinit var locationManager: LocationManager
    private lateinit var store: ActiveTripStore
    private val db by lazy { TripDatabase(applicationContext) }
    private var routeAnchor: Location? = null
    private var previous: Location? = null
    private var listening = false
    private var segmentStartedNanos = 0L
    private val elevation = ElevationTracker()
    private val sensorManager by lazy { getSystemService(SensorManager::class.java) }
    private var pressureListening = false
    private var pressureSample: PressureAltitude? = null

    private data class PressureAltitude(val meters: Double, val timestamp: Long)
    private enum class RideLoss(val message: String) { GPS("GPS connection lost") }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var monitoringRide = false
    private var foregroundActive = false
    private var activeGnss: GnssStatus.Callback? = null
    private var satellites = -1
    private var logUid = ""
    private var lastCallbackMs = 0L
    private var lastAcceptedMs = 0L
    private val power by lazy { getSystemService(android.os.PowerManager::class.java) }

    private fun trace(event: String, fix: Location? = null, dt: Long? = null, metres: Double? = null,
                      stepMetres: Double? = null, km: Double? = null, unknown: Long? = null) {
        if (logUid.isBlank()) return
        val now = SystemClock.elapsedRealtime()
        if (fix != null) lastCallbackMs = now
        val status = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrNull()
        GpsLog.append(this, logUid, System.currentTimeMillis(), now, event, fix?.time,
            fix?.let { now - it.elapsedRealtimeNanos / 1_000_000L },
            fix?.takeIf { it.hasAccuracy() }?.accuracy, fix?.takeIf { it.hasSpeed() }?.speed,
            dt, stepMetres, metres, satellites.takeIf { it >= 0 }, power?.isInteractive,
            power?.isPowerSaveMode, hasLocationPermission(), status, km, unknown)
    }

    private fun gapReason() = if (lastCallbackMs > lastAcceptedMs)
        "no_usable_fix_rejections" else "no_location_callbacks"

    private fun discardWaitingLog() {
        if (waitingVehicleId == null) return
        GpsLog.delete(this, logUid)
        gpsPrefs.edit().remove("waiting_log").apply()
        logUid = ""
    }

    private fun Location.validSpeed() = speed.toDouble().takeIf { hasSpeed() && it in 0.0..70.0 }

    private fun usable(fix: Location, since: Long): Boolean {
        val reason = when {
            fix.elapsedRealtimeNanos < since -> "reject_before_segment"
            fix.latitude !in -90.0..90.0 || fix.longitude !in -180.0..180.0 -> "reject_coordinates"
            !fix.hasAccuracy() || fix.accuracy !in 0f..35f -> "reject_accuracy_over_35m_or_invalid"
            else -> return true
        }
        trace(reason, fix)
        return false
    }
    private val gpsPrefs by lazy { getSharedPreferences(GPS_DETECTION_PREFS, MODE_PRIVATE) }
    private var armedVehicleId: Long?
        get() = enabledGpsVehicle(this)
        set(value) { gpsPrefs.edit().putLong("vehicle_id", value ?: -1L).apply() }
    private val departureFixes = mutableListOf<Location>()
    private val stationary = SustainedGpsCondition(10_000L)
    // Temporary diagnostic build: retain idle detection but require manual trip stop.
    private val idleAutoStopEnabled = false
    private val autoStopIdleMs = 600_000L
    private var armedAtNanos = 0L
    private var stationaryAnchor: Location? = null
    private var stationaryMillis = 0L
    private val health = RideGpsHealth()

    @Suppress("MissingPermission")
    private fun requestRideUpdates() {
        val provider = LocationManager.GPS_PROVIDER
        if (Build.VERSION.SDK_INT >= 31) {
            val request = android.location.LocationRequest.Builder(1000L)
                .setQuality(android.location.LocationRequest.QUALITY_HIGH_ACCURACY)
                .setMaxUpdateDelayMillis(0L).build()
            locationManager.requestLocationUpdates(provider, request, mainExecutor, this)
        } else {
            locationManager.requestLocationUpdates(provider, 1000L, 0f, this, Looper.getMainLooper())
        }
    }

    private fun reportHealth(state: RideGpsHealth.State) {
        val text = when (state) {
            RideGpsHealth.State.LIVE -> ""
            RideGpsHealth.State.SILENT -> "GPS updates stopped · Reconnecting"
            RideGpsHealth.State.REJECTED -> "Waiting for a usable GPS position"
            RideGpsHealth.State.DELAYED -> "Delayed GPS updates · Catching up"
            RideGpsHealth.State.OFF -> "Turn on GPS to continue this ride"
            RideGpsHealth.State.PERMISSION -> "Allow precise location to continue this ride"
        }
        if (text == recoveryText.value) return
        recoveryText.value = text
        gpsSignalMissing = text.isNotEmpty()
        trace("gps_" + state.name.lowercase(Locale.US))
        refreshNotification(store.load())
        ping()
    }

    private val rideWatchdog = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            if (!listening || store.load().state != TripState.RUNNING) return
            val now = SystemClock.elapsedRealtime()
            val state = health.state(now, hasLocationPermission(), gpsAvailable())
            reportHealth(state)
            if (health.retry(now, state)) {
                // Reuse the listener without removing queued fixes, clearing anchors or starting a new trip.
                runCatching { requestRideUpdates() }
                    .onSuccess { trace("gps_subscription_renewed") }
                    .onFailure { trace("gps_subscription_failed") }
            }
            handler.postDelayed(this, 5_000L)
        }
    }

    private var displayedFix: Location? = null
    private var livePreview = false

    private fun rememberGps(fix: Location) {
        if (fix.elapsedRealtimeNanos > (recentGps?.elapsedRealtimeNanos ?: 0L)) recentGps = Location(fix)
    }

    private var visibleSatellites = -1
    private var directMs = 0L
    private var auxiliary: LocationListener? = null

    @Suppress("MissingPermission")
    private fun startFallback(waiting: Boolean) {
        stopFallback()
        directMs = 0L
        val listener = object : LocationListener {
            override fun onLocationChanged(fix: Location) {
                if (auxiliary !== this || !fix.hasAccuracy()) return
                // Let older direct fixes drain before a newer fallback can advance the route.
                val priorNanos = (if (waiting) departureFixes.lastOrNull() else previous)?.elapsedRealtimeNanos
                if (fix.provider == "fused" && priorNanos != null &&
                    fix.elapsedRealtimeNanos - priorNanos > 6_000_000_000L) {
                    val copy = Location(fix)
                    handler.postDelayed({ deliver(copy) }, 1000L)
                } else deliver(fix)
            }
            private fun deliver(fix: Location) {
                if (auxiliary !== this) return
                val since = if (waiting) armedAtNanos else segmentStartedNanos
                val prior = if (waiting) departureFixes.lastOrNull() else previous
                val fused = Build.VERSION.SDK_INT >= 31 && fix.provider == LocationManager.FUSED_PROVIDER
                val eligible = FixFallback.eligible(SystemClock.elapsedRealtime(), since / 1_000_000L,
                    fix.elapsedRealtimeNanos / 1_000_000L, (prior?.elapsedRealtimeNanos ?: 0L) / 1_000_000L,
                    directMs, fix.accuracy.toDouble(), fused)
                if (eligible) {
                    trace("fused_candidate", fix)
                    if (waiting) waitingListener.onLocationChanged(fix)
                    else this@RideTrackingService.onLocationChanged(fix)
                } else if (waiting && !livePreview && fix.accuracy > 0f) {
                    displayGps(fix, cached = true)
                }
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Deprecated in Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        auxiliary = listener
        if (Build.VERSION.SDK_INT >= 31) runCatching {
            val provider = LocationManager.FUSED_PROVIDER
            val request = android.location.LocationRequest.Builder(1000L)
                .setQuality(android.location.LocationRequest.QUALITY_HIGH_ACCURACY)
                .setMaxUpdateDelayMillis(0L).build()
            locationManager.requestLocationUpdates(provider, request, mainExecutor, listener)
            trace("fused_registered")
        }.onFailure { trace("fused_unavailable") }
        if (waiting) runCatching {
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f,
                listener, Looper.getMainLooper())
        }.onFailure { trace("network_preview_unavailable") }
    }

    private fun stopFallback() {
        val listener = auxiliary ?: return
        auxiliary = null
        runCatching { locationManager.removeUpdates(listener) }
    }

    private var cachedPreview = false

    private fun displayGps(fix: Location?, cached: Boolean = false) {
        if (waitingVehicleId == null) return
        val now = SystemClock.elapsedRealtimeNanos()
        val current = displayedFix
        val freshLive = current != null && !cachedPreview && now - current.elapsedRealtimeNanos < 15_000_000_000L
        if (fix != null && !(cached && freshLive) && fix.hasAccuracy() && fix.latitude in -90.0..90.0 && fix.longitude in -180.0..180.0 &&
            ((!cached && cachedPreview && fix.elapsedRealtimeNanos >= armedAtNanos) ||
                fix.elapsedRealtimeNanos > (displayedFix?.elapsedRealtimeNanos ?: 0L) ||
                (!cached && cachedPreview && fix.elapsedRealtimeNanos == displayedFix?.elapsedRealtimeNanos)) &&
            StartupFix.classify(now, armedAtNanos, fix.elapsedRealtimeNanos, fix.accuracy.toDouble()) != StartupFix.NONE) {
            displayedFix = Location(fix)
            cachedPreview = cached
        }
        val point = displayedFix
        val classification = point?.let { StartupFix.classify(now, armedAtNanos, it.elapsedRealtimeNanos, it.accuracy.toDouble()) }
            ?: StartupFix.NONE
        val kind = if (cachedPreview && classification != StartupFix.NONE) StartupFix.LAST_KNOWN else classification
        preview.value = if (kind == StartupFix.NONE || point == null) null else point.latitude to point.longitude
        val accuracy = point?.accuracy?.toInt()
        val seconds = (now - armedAtNanos) / 1_000_000_000L
        val sky = if (satellites >= 0) " · $satellites/$visibleSatellites satellites used" else ""
        val message = when (kind) {
            StartupFix.READY -> (if (point?.provider == "fused") "Fused" else "GPS") + " ±$accuracy m · Waiting for movement"
            StartupFix.APPROXIMATE -> "Approximate ±$accuracy m · Improving GPS accuracy"
            StartupFix.LAST_KNOWN -> "Preview only ±$accuracy m · Searching ${seconds}s$sky"
            else -> if (seconds >= 10) "Searching for GPS · ${seconds}s$sky" else "Acquiring GPS…"
        }
        val ready = kind == StartupFix.READY
        val changed = startupStatus.value != message
        startupStatus.value = message
        if (changed && foregroundActive && (ready != livePreview || !ready)) refreshNotification(ActiveTrip())
        livePreview = ready
    }

    @Suppress("MissingPermission")
    private fun readRecentGps() {
        // Cache reads are display-only, even when Android has delayed callback delivery.
        val last = runCatching { locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
        if (last != null) displayGps(last, cached = true)
        if (!livePreview) {
            val sources = mutableListOf(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= 31) sources.add(LocationManager.FUSED_PROVIDER)
            for (source in sources) runCatching {
                locationManager.getLastKnownLocation(source)?.let { displayGps(it, cached = true) }
            }
        }
    }

    private val startupRetry = StartupRetry()

    @Suppress("MissingPermission")
    private fun requestWaitingUpdates() {
        val provider = LocationManager.GPS_PROVIDER
        if (Build.VERSION.SDK_INT >= 31) {
            val request = android.location.LocationRequest.Builder(WAITING_FIX_INTERVAL_MS)
                .setQuality(android.location.LocationRequest.QUALITY_HIGH_ACCURACY)
                .setMaxUpdateDelayMillis(0L).build()
            locationManager.requestLocationUpdates(provider, request, mainExecutor, waitingListener)
        } else {
            locationManager.requestLocationUpdates(provider, WAITING_FIX_INTERVAL_MS, 0f, waitingListener, Looper.getMainLooper())
        }
    }

    private val previewTimer = object : Runnable {
        override fun run() {
            if (waitingVehicleId == null) return
            if (startupRetry.due(SystemClock.elapsedRealtime(), gpsAvailable())) {
                // Keep satellite acquisition and the opening route intact across retries.
                runCatching { requestWaitingUpdates() }
                    .onSuccess { trace("startup_subscription_renewed") }
                    .onFailure { trace("startup_subscription_failed") }
            }
            displayGps(null)
            if (!livePreview) {
                readRecentGps()
                val last = displayedFix
                trace(when {
                    last == null -> "startup_no_position"
                    cachedPreview || last.elapsedRealtimeNanos < armedAtNanos -> "startup_cached_only"
                    SystemClock.elapsedRealtimeNanos() - last.elapsedRealtimeNanos >= 15_000_000_000L -> "startup_delayed"
                    else -> "startup_waiting_for_accuracy"
                })
            }
            handler.postDelayed(this, 5_000L)
        }
    }
    private var departureBatch: MutableList<Location>? = null
    private val waitingListener = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            val vehicleId = waitingVehicleId ?: return
            departureBatch?.let { batch ->
                if (fix.provider == LocationManager.GPS_PROVIDER) batch.add(Location(fix))
                return
            }
            if (fix.elapsedRealtimeNanos >= armedAtNanos) {
                startupRetry.callback(SystemClock.elapsedRealtime(), fix.elapsedRealtimeNanos / 1_000_000L)
            }
            if (!usable(fix, armedAtNanos)) {
                displayGps(fix)
                return
            }
            val prior = departureFixes.lastOrNull()
            if (prior != null) {
                val dt = (fix.elapsedRealtimeNanos - prior.elapsedRealtimeNanos) / 1_000_000L
                if (dt <= 0L) {
                    trace("reject_timestamp", fix, dt)
                    return
                }
                if (dt > 6_000L) resetMovement()
                else if (fixStep(dt, prior.distanceTo(fix).toDouble(), fix.validSpeed()) == FixStep.REJECT) {
                    trace("reject_jump", fix, dt)
                    return
                }
            }
            trace(when {
                fix.accuracy > 20f -> "preview_only_accuracy"
                prior == null -> "first"
                else -> "waiting_for_motion"
            }, fix)
            displayGps(fix)
            rememberGps(fix)
            // A weak fix must not erase good fixes. The six-second gap check still applies.
            if (fix.accuracy > 20f) return
            if (fix.provider == LocationManager.GPS_PROVIDER) directMs = fix.elapsedRealtimeNanos / 1_000_000L
            departureFixes.add(fix)
            while (fix.elapsedRealtimeNanos - departureFixes.first().elapsedRealtimeNanos >
                DepartureWindow.BUFFER_MS * 1_000_000L) departureFixes.removeAt(0)
            if (departureFixes.size < 5) return
            val samples = Array(departureFixes.size) { i ->
                val point = departureFixes[i]
                val step = if (i == 0) 0.0 else departureFixes[i - 1].distanceTo(point).toDouble()
                DepartureWindow.Sample(point.elapsedRealtimeNanos / 1_000_000L,
                    point.accuracy.toDouble(), point.validSpeed()?.times(3.6) ?: Double.NaN,
                    step, point.distanceTo(fix).toDouble())
            }
            val start = DepartureWindow.start(samples)
            if (start < 0) return
            val openingRoute = departureFixes.drop(start)
            // Unregistering during a delayed batch discards the remaining departure points.
            val batch = mutableListOf<Location>()
            departureBatch = batch
            val handoff = Runnable {
                if (departureBatch !== batch || waitingVehicleId != vehicleId) return@Runnable
                stopWaiting()
                startRide(vehicleId, alreadyForeground = true, openingRoute = openingRoute)
                if (listening && previous === openingRoute.last()) {
                    batch.sortedBy { it.elapsedRealtimeNanos }.forEach { point ->
                        this@RideTrackingService.onLocationChanged(point)
                    }
                }
            }
            if (SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos > 5_000_000_000L)
                handler.postDelayed(handoff, 1000L)
            else handoff.run()
        }
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) {
            if (provider == LocationManager.GPS_PROVIDER && !gpsAvailable()) stopWhenGpsDisabled()
        }
        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private fun resetMovement() {
        departureFixes.clear()
    }

    @Suppress("MissingPermission")
    private fun waitForMovement(vehicleId: Long) {
        if (store.load().state != TripState.IDLE || waitingVehicleId != null) return
        if (!gpsAvailable() || db.vehicles().none { it.id == vehicleId }) {
            if (foregroundActive) stopForegroundAndSelf() else abortStart()
            return
        }
        logUid = gpsPrefs.getString("waiting_log", null) ?: UUID.randomUUID().toString()
        gpsPrefs.edit().putString("waiting_log", logUid).apply()
        waitingVehicleId = vehicleId
        gpsSignalMissing = !gpsAvailable()
        armedAtNanos = SystemClock.elapsedRealtimeNanos()
        try {
            if (foregroundActive) refreshNotification(ActiveTrip()) else enterForeground(ActiveTrip())
            trace("armed")
            startupRetry.arm(SystemClock.elapsedRealtime())
            requestWaitingUpdates()
            startFallback(true)
            startGnssMonitoring()
            displayGps(recentGps, cached = true)
            readRecentGps()
            handler.postDelayed(previewTimer, 5_000L)
            armedVehicleId = vehicleId
            ping()
        } catch (_: Exception) {
            discardWaitingLog()
            stopWaiting()
            abortStart()
        }
    }

    private fun stopWaiting() {
        if (waitingVehicleId == null) return
        handler.removeCallbacks(previewTimer)
        displayedFix = null
        cachedPreview = false
        livePreview = false
        startupStatus.value = "Acquiring GPS…"
        preview.value = null
        departureBatch = null
        waitingVehicleId = null
        gpsSignalMissing = false
        resetMovement()
        stopFallback()
        stopGnssMonitoring()
        runCatching { locationManager.removeUpdates(waitingListener) }
        ping()
    }

    private fun resetAutoStop() {
        stationary.reset()
        stationaryMillis = 0L
        stationaryAnchor = null
        gpsStopRemainingMs = null
    }

    private fun observeStationaryFix(location: Location, trip: ActiveTrip, step: FixStep) {
        val anchor = stationaryAnchor
        val radius = maxOf(10f, minOf(20f, location.accuracy))
        if (step != FixStep.IDLE || location.accuracy > 20f) {
            recordStop(trip)
            resetAutoStop()
            return
        }
        if (anchor == null || anchor.distanceTo(location) > radius) {
            recordStop(trip)
            resetAutoStop()
            stationaryAnchor = location
        }
        val elapsed = stationary.update(location.elapsedRealtimeNanos / 1_000_000L, true)
        stationaryMillis = elapsed
        gpsStopRemainingMs = if (idleAutoStopEnabled && armedVehicleId == trip.vehicleId)
            (autoStopIdleMs - elapsed).coerceAtLeast(0L) else null
        return
    }

    private fun recordStop(trip: ActiveTrip): ActiveTrip {
        val anchor = stationaryAnchor ?: return trip
        if (stationaryMillis < 5_000L) return trip
        val remainingSeconds = (trip.idleMillis ?: 0L) / 1000L - trip.stops.sumOf { it.seconds }
        val seconds = minOf(stationaryMillis / 1000L, remainingSeconds)
        if (seconds < 5L) return trip
        val updated = trip.copy(stops = trip.stops + RideStop(
            trip.distanceKm, seconds, anchor.latitude, anchor.longitude, trip.movingMs
        ))
        store.save(updated)
        return updated
    }

    private fun startGnssMonitoring() {
        if (activeGnss != null) return
        val listener = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                if (activeGnss !== this) return
                visibleSatellites = status.satelliteCount
                satellites = (0 until status.satelliteCount).count { status.usedInFix(it) }
            }
        }
        if (runCatching { locationManager.registerGnssStatusCallback(listener, handler) }.getOrDefault(false)) {
            activeGnss = listener
        }
    }

    private fun stopGnssMonitoring() {
        visibleSatellites = -1
        satellites = -1
        val listener = activeGnss ?: return
        activeGnss = null
        runCatching { locationManager.unregisterGnssStatusCallback(listener) }
    }

    private val prerequisites = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                LocationManager.PROVIDERS_CHANGED_ACTION -> {
                    if (!gpsAvailable()) stopWhenGpsDisabled()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isAlive = true
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        store = ActiveTripStore(this)
        logUid = store.load().uid
        trace("service_recreated")
        ContextCompat.registerReceiver(this, prerequisites, IntentFilter().apply {
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
        }, ContextCompat.RECEIVER_EXPORTED)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Ride tracking", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        trace("service_destroyed")
        monitoringRide = false
        stopWaiting()
        stopListening()
        scope.cancel()
        unregisterReceiver(prerequisites)
        isAlive = false
        try { db.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent.getLongExtra(EXTRA_VEHICLE_ID, -1L))
            ACTION_ARM_GPS -> waitForMovement(intent.getLongExtra(EXTRA_VEHICLE_ID, -1L))
            ACTION_DISARM_GPS -> {
                armedVehicleId = null
                if (waitingVehicleId != null) {
                    discardWaitingLog()
                    stopWaiting()
                    stopForegroundAndSelf()
                }
            }
            ACTION_KEEP_RECORDING -> {
                resetAutoStop()
                refreshNotification(store.load())
                ping()
            }
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> finishRide()
            null -> restoreAfterRestart()   // START_STICKY redelivery after the process was killed
        }
        return START_STICKY
    }

    // ------------------------------------------------------------ notification

    private fun servicePi(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code, Intent(this, RideTrackingService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun openTripsIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java)
            .setAction(ACTION_SHOW_TRIPS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun notification(trip: ActiveTrip): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        val paused = trip.state == TripState.PAUSED
        val waiting = waitingVehicleId != null
        val remaining = gpsStopRemainingMs
        val text = when {
            waiting && gpsSignalMissing -> "GPS off · Ride detection enabled"
            waiting -> startupStatus.value
            gpsSignalMissing -> recoveryText.value
            remaining != null && !paused -> "Still stopped? Keep recording or end trip"
            else -> String.format(Locale.US, "%s · %.2f km", if (paused) "Paused" else "Tracking", trip.distanceKm)
        }
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        val toggle = if (paused)
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_play), "Resume", servicePi(ACTION_RESUME, 2)).build()
        else
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_pause), "Pause", servicePi(ACTION_PAUSE, 1)).build()
        val stop = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            if (waiting) "Turn off detection" else "Stop & save",
            if (waiting) servicePi(ACTION_DISARM_GPS, 5) else servicePi(ACTION_STOP, 3)
        ).build()
        if (!waiting) {
            if (remaining != null && !paused) {
                builder.addAction(Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_play),
                    "Keep recording", servicePi(ACTION_KEEP_RECORDING, 4)
                ).build())
            } else builder.addAction(toggle)
        }
        return builder.setContentTitle("MotorPulse")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(openTripsIntent())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .addAction(stop)
            .setOngoing(true)
            .build()
    }

    private fun enterForeground(trip: ActiveTrip) {
        val n = notification(trip)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        foregroundActive = true
    }

    private fun refreshNotification(trip: ActiveTrip) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.areNotificationsEnabled()) {
            try { manager.notify(NOTIFICATION_ID, notification(trip)) } catch (_: SecurityException) { }
        }
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun gpsAvailable(): Boolean = hasLocationPermission() &&
        runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)


    private fun stopWhenGpsDisabled() {
        stopWaiting()
        if (store.load().state == TripState.IDLE) stopForegroundAndSelf()
        else if (store.load().state == TripState.RUNNING) {
            previous = null
            routeAnchor = null
            segmentStartedNanos = SystemClock.elapsedRealtimeNanos()
            trace("provider_off")
            rideWatchdog.run()
        }
    }

    /** Called when a foreground start was requested but there is nothing valid to track. */
    private fun abortStart() {
        try {
            enterForeground(ActiveTrip(state = TripState.PAUSED))
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    private fun ping() {
        sendBroadcast(Intent(ACTION_UPDATE).setPackage(packageName))
    }

    // ---------------------------------------------------------------- lifecycle

    private fun begin(vehicleId: Long) {
        if (waitingVehicleId != null) {
            discardWaitingLog()
            stopWaiting()
        }
        val existing = store.load()
        if (existing.state != TripState.IDLE) {
            // A repeated tap or an interrupted service start can deliver START more than once.
            if (!monitoringRide) restoreAfterRestart()
            else ping()
            return
        }
        if (!gpsAvailable() || vehicleId < 0L || db.vehicles().none { it.id == vehicleId }) {
            abortStart()
            return
        }
        startRide(vehicleId)
    }

    // A sound failure must never interrupt recording. Respect the phone's sound profile.
    private fun playStartChime() {
        runCatching {
            if (!getSharedPreferences("app_settings", MODE_PRIVATE).getBoolean("trip_start_chime", true)) return
            val audio = getSystemService(android.media.AudioManager::class.java) ?: return
            val stream = android.media.AudioManager.STREAM_NOTIFICATION
            if (audio.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL ||
                audio.isStreamMute(stream) || audio.getStreamVolume(stream) == 0) return
            val notifications = getSystemService(android.app.NotificationManager::class.java) ?: return
            if (notifications.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL) return
            val tone = android.media.ToneGenerator(stream, 75)
            var scheduled = false
            try {
                if (tone.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 300)) {
                    scheduled = handler.postDelayed({ runCatching { tone.release() } }, 500L)
                }
            } finally {
                if (!scheduled) tone.release()
            }
        }
    }

    private fun startRide(
        vehicleId: Long, alreadyForeground: Boolean = false,
        openingRoute: List<Location> = emptyList()
    ) {
        val now = System.currentTimeMillis()
        val first = openingRoute.firstOrNull()
        val last = openingRoute.lastOrNull()
        val recordedMillis = if (first != null && last != null) {
            ((last.elapsedRealtimeNanos - first.elapsedRealtimeNanos) / 1_000_000L).coerceAtLeast(0L)
        } else 0L
        if (!alreadyForeground || logUid.isBlank()) logUid = UUID.randomUUID().toString()
        gpsPrefs.edit().remove("waiting_log").apply()
        lastCallbackMs = 0L
        lastAcceptedMs = SystemClock.elapsedRealtime()
        trace("start")
        val elapsedAtStart = recordedMillis + (last?.let {
            ((SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000L).coerceAtLeast(0L)
        } ?: 0L)
        val trip = ActiveTrip(
            uid = logUid, vehicleId = vehicleId, state = TripState.RUNNING,
            tick = SystemClock.elapsedRealtime(), movingMs = recordedMillis, idleMillis = 0L,
            startedAt = now - elapsedAtStart, segmentStart = now, lastFixAt = now, activeMillis = elapsedAtStart,
            distanceKm = openingRoute.zipWithNext { from, to -> from.distanceTo(to).toDouble() }.sum() / 1000.0,
            maxSpeed = openingRoute.maxOfOrNull { (it.validSpeed() ?: 0.0) * 3.6 } ?: 0.0,
            speedKmh = last?.let { (it.validSpeed() ?: 0.0) * 3.6 } ?: 0.0,
            startLat = first?.latitude, startLon = first?.longitude, lastLat = last?.latitude, lastLon = last?.longitude
        )
        db.clearActivePoints()
        openingRoute.forEach { db.addActivePoint(trip.uid, it.latitude, it.longitude, it.time, it.accuracy) }
        store.save(trip, sync = true)
        try {
            if (alreadyForeground) refreshNotification(trip) else enterForeground(trip)
            monitoringRide = true
            if (startListening()) {
                if (last != null) segmentStartedNanos = last.elapsedRealtimeNanos
                previous = last
                routeAnchor = last
                if (last != null) playStartChime()
            } else pauseInternal(trip)
        } catch (_: Exception) {
            monitoringRide = false
            store.save(store.settleInterrupted(trip), sync = true)
            stopSelf()
        }
        ping()
    }

    private fun pause() {
        val trip = store.load()
        if (trip.state != TripState.RUNNING) return
        pauseInternal(trip)
        ping()
    }

    private fun pauseInternal(trip: ActiveTrip) {
        monitoringRide = false
        trace("pause")
        val recorded = recordStop(trip)
        stopListening()
        val paused = recorded.pauseAt(SystemClock.elapsedRealtime())
        store.save(paused, sync = true)
        refreshNotification(paused)
    }

    private fun resume() {
        val trip = store.load()
        if (trip.state == TripState.IDLE) { abortStart(); return }
        if (trip.state == TripState.RUNNING) {
            if (!monitoringRide) restoreAfterRestart()
            return
        }
        if (!gpsAvailable()) {
            try {
                enterForeground(trip)
                showTripResult("Ride still paused", "Enable GPS to resume.")
            } catch (_: SecurityException) { stopSelf() }
            ping()
            return
        }
        trace("resume")
        restartRunning(trip.resumeAt(SystemClock.elapsedRealtime(), System.currentTimeMillis()))
    }

    private fun restoreAfterRestart() {
        val trip = store.load()
        when (trip.state) {
            TripState.IDLE -> armedVehicleId?.takeIf { gpsAvailable() }?.let { waitForMovement(it) } ?: stopSelf()
            TripState.PAUSED -> try { enterForeground(trip) } catch (_: Exception) { stopSelf() }
            TripState.RUNNING -> {
                val settled = store.settleInterrupted(trip)
                when {
                    !hasLocationPermission() -> { store.save(settled, true); stopSelf() }
                    else -> restartRunning(settled.resumeAt(SystemClock.elapsedRealtime(), System.currentTimeMillis()))
                }
            }
        }
        ping()
    }

    private fun restartRunning(trip: ActiveTrip) {
        store.save(trip, sync = true)
        try {
            enterForeground(trip)
            monitoringRide = true
            if (!startListening()) pauseInternal(trip)
        } catch (_: Exception) {
            monitoringRide = false
            store.save(store.settleInterrupted(trip), sync = true)
            stopSelf()
        }
        ping()
    }

    private fun startListening(): Boolean {
        if (listening) return true
        if (!hasLocationPermission()) return false
        previous = null   // never bridge a gap (pause / restart) with a straight line
        segmentStartedNanos = SystemClock.elapsedRealtimeNanos()
        elevation.resetSegment()
        pressureSample = null
        routeAnchor = null
        return try {
            requestRideUpdates()
            listening = true
            startFallback(false)
            lastAcceptedMs = SystemClock.elapsedRealtime()
            trace("listener_started")
            startGnssMonitoring()
            health.start(lastAcceptedMs)
            handler.postDelayed(rideWatchdog, 5_000L)
            val manager = sensorManager
            pressureListening = if (manager == null) false else runCatching {
                val pressure = manager.getDefaultSensor(Sensor.TYPE_PRESSURE)
                pressure != null && manager.registerListener(this, pressure, SensorManager.SENSOR_DELAY_NORMAL)
            }.getOrDefault(false)
            true
        } catch (_: SecurityException) {
            trace("permission_denied")
            false
        } catch (_: IllegalArgumentException) {
            trace("provider_unavailable")
            false   // no GPS provider on this device
        }
    }

    private fun stopListening() {
        handler.removeCallbacks(rideWatchdog)
        recoveryText.value = ""
        resetAutoStop()
        gpsSignalMissing = false

        if (!listening) return
        listening = false
        stopFallback()
        stopGnssMonitoring()
        try { locationManager.removeUpdates(this) } catch (_: SecurityException) {}
        if (pressureListening) sensorManager?.unregisterListener(this)
        pressureListening = false
        pressureSample = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!pressureListening || event.sensor.type != Sensor.TYPE_PRESSURE ||
            event.timestamp < segmentStartedNanos) return
        val pressure = event.values.firstOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return
        val meters = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pressure).toDouble()
        if (meters.isFinite()) pressureSample = PressureAltitude(meters, event.timestamp)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun elevationChange(location: Location): ElevationChange? {
        val barometric = pressureSample?.takeIf {
            kotlin.math.abs(it.timestamp - location.elapsedRealtimeNanos) <= 5_000_000_000L
        }
        if (barometric != null) return elevation.add(barometric.meters, ElevationSource.PRESSURE)
        if (location.hasAltitude() && location.hasVerticalAccuracy() && location.verticalAccuracyMeters in 0f..20f) {
            return elevation.add(location.altitude, ElevationSource.GPS)
        }
        return null
    }

    // ----------------------------------------------------------------- locations

    override fun onLocationChanged(location: Location) {
        var trip = store.load()
        if (trip.state != TripState.RUNNING || !listening) return
        health.callback(SystemClock.elapsedRealtime())
        // Ignore cached fixes from before this segment and poor GPS fixes.
        if (!usable(location, segmentStartedNanos)) return
        val old = previous
        val dt = old?.let { (location.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000L }
        val speedMps = location.validSpeed()
        val metres = old?.distanceTo(location)?.toDouble() ?: 0.0
        val anchor = routeAnchor
        val net = anchor?.distanceTo(location)?.toDouble() ?: 0.0
        val accuracy = maxOf(location.accuracy, anchor?.accuracy ?: 0f).toDouble()
        val step = GpsStep.decide(dt, metres, speedMps, net, accuracy)
        val event = when {
            step == FixStep.REJECT && dt != null && dt <= 0 -> "reject_timestamp"
            step == FixStep.REJECT -> "reject_jump"
            step == FixStep.ANCHOR && old != null -> "gap_recovered"
            else -> step.name
        }
        trace(event, location, dt, net, metres)
        if (step == FixStep.REJECT) return
        if (location.provider == LocationManager.GPS_PROVIDER && location.accuracy <= 20f) directMs = location.elapsedRealtimeNanos / 1_000_000L
        rememberGps(location)
        lastAcceptedMs = lastCallbackMs
        health.accept(lastAcceptedMs, location.elapsedRealtimeNanos / 1_000_000L)
        reportHealth(health.state(lastAcceptedMs, true, true))
        if (step == FixStep.ANCHOR) {
            if (old != null || trip.startLat != null) {
                trip = recordStop(trip).copy(interrupted = true)
                resetAutoStop()
            }
            elevation.resetSegment()
        }
        observeStationaryFix(location, trip, step)
        trip = store.load().copy(interrupted = trip.interrupted)

        val interval = if (step == FixStep.ANCHOR) 0L else dt ?: 0L
        val idleMillis = (trip.idleMillis ?: 0L) + if (step == FixStep.IDLE) interval else 0L
        val moving = step == FixStep.MOVE || step == FixStep.HOLD
        val added = step == FixStep.ANCHOR || step == FixStep.MOVE
        val distance = trip.distanceKm + if (step == FixStep.MOVE) net / 1000.0 else 0.0
        previous = location
        val change = elevationChange(location)
        val speed = (speedMps ?: 0.0) * 3.6
        val max = if (speed in 0.0..250.0 && speed > trip.maxSpeed) speed else trip.maxSpeed
        val clock = SystemClock.elapsedRealtime()
        val updated = trip.copy(
            tick = clock, activeMillis = trip.elapsedMillis(clock),
            movingMs = trip.movingMs + if (moving) interval else 0L,
            distanceKm = distance, maxSpeed = max, speedKmh = speed, idleMillis = idleMillis,
            ascentMeters = change?.let { (trip.ascentMeters ?: 0.0) + it.ascentMeters } ?: trip.ascentMeters,
            descentMeters = change?.let { (trip.descentMeters ?: 0.0) + it.descentMeters } ?: trip.descentMeters,
            lastFixAt = System.currentTimeMillis(),
            startLat = trip.startLat ?: location.latitude, startLon = trip.startLon ?: location.longitude,
            lastLat = if (added) location.latitude else trip.lastLat, lastLon = if (added) location.longitude else trip.lastLon
        )
        if (added) {
            val boundary = if (step != FixStep.ANCHOR || trip.startLat == null) null
                else if (trip.interrupted) "coverage" else "resume"
            db.addActivePoint(trip.uid, location.latitude, location.longitude, location.time, location.accuracy, boundary)
            routeAnchor = location
        }
        store.save(updated)
        if (added && trip.startLat == null) playStartChime()
        if (shouldAutoStopRide(idleAutoStopEnabled, gpsStopRemainingMs, stationaryMillis,
                autoStopIdleMs, armedVehicleId == updated.vehicleId)) {
            finishRide()
            return
        }
        refreshNotification(updated)
        ping()
    }

    // ------------------------------------------------------------------- finish

    private fun finishRide(loss: RideLoss? = null, trip: ActiveTrip = recordStop(store.load())) {
        monitoringRide = false
        if (trip.state == TripState.IDLE) {
            // A duplicate Stop may arrive after detection has already rearmed.
            if (waitingVehicleId == null) stopForegroundAndSelf()
            return
        }
        armedVehicleId = null
        if (listening && SystemClock.elapsedRealtime() - lastAcceptedMs >= COVERAGE_LIMIT_MS) trace(gapReason())
        trace("stop")
        stopListening()
        val clock = SystemClock.elapsedRealtime()
        val elapsedMillis = maxOf(trip.elapsedMillis(clock), trip.movingMs + (trip.idleMillis ?: 0))
        val paused = trip.pausedDuration(clock)
        val unknown = (elapsedMillis - trip.movingMs - (trip.idleMillis ?: 0)).coerceAtLeast(0)
        val minutes = Math.round((elapsedMillis + paused) / 60000.0).toInt()
        var saved = false
        val eligible = TripMinimum.reached(trip.distanceKm, trip.movingMs)
        if (eligible) {
            val points = db.activePoints(trip.uid)
            val startLat = trip.startLat ?: points.firstOrNull()?.first
            val startLon = trip.startLon ?: points.firstOrNull()?.second
            val endLat = trip.lastLat ?: points.lastOrNull()?.first
            val endLon = trip.lastLon ?: points.lastOrNull()?.second
            val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(trip.startedAt))
            val separation = FloatArray(1)
            if (startLat != null && startLon != null && endLat != null && endLon != null)
                Location.distanceBetween(startLat, startLon, endLat, endLon, separation)
            saved = db.saveTrip(
                NewTrip(
                    trip.uid, trip.vehicleId, date, trip.distanceKm, trip.maxSpeed, minutes,
                    startLat, startLon, endLat, endLon, db.savedRoute(trip.uid),
                    idleSeconds = trip.idleMillis?.coerceIn(0L, elapsedMillis)?.div(1000L),
                    ascentMeters = trip.ascentMeters, descentMeters = trip.descentMeters,
                    activeSeconds = elapsedMillis / 1000L, stops = trip.stops,
                    movingMs = trip.movingMs, pausedMs = paused, unknownMs = unknown, totalMs = elapsedMillis + paused,
                    quality = rideQuality(trip.distanceKm, separation[0].toDouble(),
                        trip.interrupted || unknown >= COVERAGE_LIMIT_MS || routeBreak in points)
                )
            )
        }
        trace(if (saved) "trip_saved" else "trip_unsaved", km = trip.distanceKm, unknown = unknown)
        if (!eligible) GpsLog.delete(this, trip.uid)
        logUid = ""
        // Clear the session after saving or deliberately discarding a short ride.
        store.clear()
        db.clearActivePoints()
        val result = when {
            !eligible -> "Trip discarded. Saving requires ${TripMinimum.METRES} m and ${TripMinimum.MOVING_SECONDS} seconds of movement."
            saved && loss != null -> "${loss.message}. Trip saved (${fmt(trip.distanceKm, 2)} km)."
            saved -> "Trip saved (${fmt(trip.distanceKm, 2)} km)."
            loss != null -> "${loss.message}. Trip ended."
            else -> "Trip ended before any movement was recorded."
        }
        sendBroadcast(
            Intent(ACTION_FINISHED).setPackage(packageName)
                .putExtra(EXTRA_SAVED, saved).putExtra(EXTRA_DISTANCE, trip.distanceKm)
                .putExtra(EXTRA_RESULT_MESSAGE, result)
        )
        if (!eligible || loss != null || saved) showTripResult(if (saved) "Ride saved" else "Ride ended", result)
        stopForegroundAndSelf()
    }

    private fun showTripResult(title: String, message: String) {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(openTripsIntent())
            .setAutoCancel(true)
            .build()
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.areNotificationsEnabled()) {
            try { manager.notify(TRIP_RESULT_ID, notification) } catch (_: SecurityException) { }
        }
    }

    private fun stopForegroundAndSelf() {
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onProviderEnabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER && listening) {
            trace("provider_on")
            rideWatchdog.run()
        }
    }
    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            if (!gpsAvailable()) stopWhenGpsDisabled()
        }
    }
    @Deprecated("Deprecated in Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
