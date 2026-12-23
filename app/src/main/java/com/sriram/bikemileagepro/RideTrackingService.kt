package com.sriram.bikemileagepro

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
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
        private const val GPS_FIX_TIMEOUT_MS = 30_000L

        private const val WAITING_FIX_INTERVAL_MS = 2_000L
        private const val GPS_DETECTION_PREFS = "gps_ride_detection"
        fun enabledGpsVehicle(context: Context): Long? =
            context.getSharedPreferences(GPS_DETECTION_PREFS, MODE_PRIVATE)
                .getLong("vehicle_id", -1L).takeIf { it >= 0L }
        private const val GPS_IDLE_GAP_MS = COVERAGE_LIMIT_MS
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
    private enum class RideLoss(val message: String) { BLUETOOTH("Bluetooth connection lost"), GPS("GPS connection lost") }

    private val obd by lazy { RideObdConnection.get(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var monitoringRide = false
    private var foregroundActive = false
    private var activeGnss: GnssStatus.Callback? = null
    private var hadGpsFix = false
    private var receivedSatelliteFix = false
    private var gpsTimeoutPending = false
    private val gpsTimeout = Runnable {
        gpsTimeoutPending = false
        stopForLoss(RideLoss.GPS)
    }

    private val gpsPrefs by lazy { getSharedPreferences(GPS_DETECTION_PREFS, MODE_PRIVATE) }
    private var armedVehicleId: Long?
        get() = enabledGpsVehicle(this)
        set(value) { gpsPrefs.edit().putLong("vehicle_id", value ?: -1L).apply() }
    private val movement = SustainedGpsCondition(6_000L)
    private val departureFixes = mutableListOf<Location>()
    private var lastStationaryFix: Location? = null
    private val stationary = SustainedGpsCondition(10_000L)
    private val autoStopIdleMs = 600_000L
    private var armedAtNanos = 0L
    private var stationaryAnchor: Location? = null
    private var stationaryMillis = 0L
    private val gpsAutoFixTimeout = Runnable {
        val current = store.load()
        if (current.state == TripState.RUNNING) store.save(recordStop(current).copy(interrupted = true, speedKmh = 0.0), true)
        resetAutoStop()
        previous = null
        segmentStartedNanos = SystemClock.elapsedRealtimeNanos()
        gpsSignalMissing = true
        refreshNotification(store.load())
        ping()
    }
    private val waitingListener = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            val vehicleId = waitingVehicleId ?: return
            if (fix.elapsedRealtimeNanos < armedAtNanos || !fix.hasAccuracy() ||
                fix.accuracy !in 0f..35f) return
            val priorFix = departureFixes.lastOrNull() ?: lastStationaryFix
            val dtMs = priorFix?.let { (fix.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000L }
            if (dtMs != null && dtMs <= 0L) return
            val displacement = priorFix?.distanceTo(fix) ?: 0f
            val inferredSpeed = if (dtMs != null && dtMs in 1L..6_000L &&
                displacement >= maxOf(8f, (fix.accuracy + (priorFix?.accuracy ?: 0f)) / 2f))
                displacement * 3600.0 / dtMs else null
            val speedKmh = if (fix.hasSpeed()) fix.speed * 3.6 else inferredSpeed
            if (speedKmh == null) {
                if (priorFix == null || (dtMs ?: 0L) > 6_000L) {
                    resetMovement()
                    lastStationaryFix = fix
                }
                return
            }
            if (!isGpsDepartureSpeed(speedKmh)) {
                resetMovement()
                lastStationaryFix = fix
                return
            }
            val elapsed = movement.update(fix.elapsedRealtimeNanos / 1_000_000L, true)
            if (elapsed == 0L) {
                departureFixes.clear()
                lastStationaryFix?.takeIf {
                    fix.elapsedRealtimeNanos - it.elapsedRealtimeNanos in 1L..6_000_000_000L &&
                        it.distanceTo(fix) <= 45f
                }?.let(departureFixes::add)
            }
            departureFixes.lastOrNull()?.let { prior ->
                val dt = (fix.elapsedRealtimeNanos - prior.elapsedRealtimeNanos) / 1_000_000L
                if (fixStep(dt, prior.distanceTo(fix).toDouble(), speedKmh / 3.6) == FixStep.REJECT) {
                    resetMovement()
                    return
                }
            }
            departureFixes.add(fix)
            // Keep a bounded departure buffer even if the reported speed and position disagree.
            if (departureFixes.size > 8) departureFixes.removeAt(0)
            if (gpsDepartureConfirmed(elapsed, departureFixes.first().distanceTo(fix))) {
                val openingRoute = departureFixes.toList()
                stopWaiting()
                startRide(vehicleId, null, alreadyForeground = true, openingRoute = openingRoute)
            }
        }
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) {
            if (provider == LocationManager.GPS_PROVIDER && !gpsAvailable()) stopWhenGpsDisabled()
        }
        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private fun resetMovement() {
        movement.reset()
        departureFixes.clear()
        lastStationaryFix = null
    }

    @Suppress("MissingPermission")
    private fun waitForMovement(vehicleId: Long) {
        if (store.load().state != TripState.IDLE || waitingVehicleId != null) return
        if (!gpsAvailable() || db.vehicles().none { it.id == vehicleId }) {
            if (foregroundActive) stopForegroundAndSelf() else abortStart()
            return
        }
        waitingVehicleId = vehicleId
        gpsSignalMissing = !gpsAvailable()
        armedAtNanos = SystemClock.elapsedRealtimeNanos()
        try {
            if (foregroundActive) refreshNotification(ActiveTrip()) else enterForeground(ActiveTrip())
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, WAITING_FIX_INTERVAL_MS, 0f, waitingListener, Looper.getMainLooper()
            )
            armedVehicleId = vehicleId
            ping()
        } catch (_: Exception) {
            stopWaiting()
            abortStart()
        }
    }

    private fun stopWaiting() {
        if (waitingVehicleId == null) return
        waitingVehicleId = null
        gpsSignalMissing = false
        resetMovement()
        runCatching { locationManager.removeUpdates(waitingListener) }
        ping()
    }

    private fun resetAutoStop() {
        stationary.reset()
        stationaryMillis = 0L
        stationaryAnchor = null
        gpsStopRemainingMs = null
    }

    private fun observeStationaryFix(location: Location, trip: ActiveTrip) {
        handler.removeCallbacks(gpsAutoFixTimeout)
        handler.postDelayed(gpsAutoFixTimeout, GPS_IDLE_GAP_MS)
        gpsSignalMissing = false
        val anchor = stationaryAnchor
        val radius = maxOf(10f, minOf(20f, location.accuracy))
        if (location.accuracy > 20f ||
            (location.hasSpeed() && location.speed !in 0f..(2f / 3.6f))) {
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
        gpsStopRemainingMs = if (armedVehicleId == trip.vehicleId && trip.bluetoothAddress == null)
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
            trip.distanceKm, seconds, anchor.latitude, anchor.longitude
        ))
        store.save(updated)
        return updated
    }

    private fun startGnssMonitoring() {
        val listener = object : GnssStatus.Callback() {
            override fun onStopped() {
                if (activeGnss !== this || !listening || !hadGpsFix) return
                if (!gpsAvailable()) stopForLoss(RideLoss.GPS)
                else if (!gpsTimeoutPending) armGpsTimeout()
            }

            override fun onSatelliteStatusChanged(status: GnssStatus) {
                if (activeGnss !== this || !listening || !hadGpsFix) return
                if ((0 until status.satelliteCount).any { status.usedInFix(it) }) {
                    receivedSatelliteFix = true
                    armGpsTimeout()
                } else if (!gpsTimeoutPending) {
                    armGpsTimeout()
                }
            }
        }
        if (runCatching { locationManager.registerGnssStatusCallback(listener, handler) }.getOrDefault(false)) {
            activeGnss = listener
        }
    }

    private val prerequisites = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                        stopForLoss(RideLoss.BLUETOOTH)
                        obd.disconnect()
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                    val disconnectedLink = when (intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO)) {
                        BluetoothDevice.TRANSPORT_LE -> RideLink.BLE
                        BluetoothDevice.TRANSPORT_BREDR -> RideLink.CLASSIC
                        else -> null
                    }
                    val connection = obd.state.value
                    // GATT and RFCOMM report their own disconnects. An untyped ACL event
                    // can refer to another Bluetooth transport on the same adapter.
                    if (!connection.ready || disconnectedLink == null || connection.link != disconnectedLink) return
                    val trip = store.load()
                    if (matchesRideLink(trip.bluetoothAddress, trip.bluetoothLink, device.address, disconnectedLink)) {
                        stopForLoss(RideLoss.BLUETOOTH)
                    }
                    if (matchesRideLink(connection.address, connection.link, device.address, disconnectedLink)) {
                        obd.disconnect()
                    }
                }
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
        ContextCompat.registerReceiver(this, prerequisites, IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
        }, ContextCompat.RECEIVER_EXPORTED)
        // The platform broadcasts are protected; Bluetooth may originate outside the system UID.
        scope.launch {
            obd.state.collect { link ->
                val trip = store.load()
                if (monitoringRide && trip.state == TripState.RUNNING && trip.bluetoothAddress != null &&
                    (!link.ready || !matchesRideLink(trip.bluetoothAddress, trip.bluetoothLink, link.address, link.link))) {
                    stopForLoss(RideLoss.BLUETOOTH)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Ride tracking", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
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
            waiting -> "Waiting for movement · starts at $GPS_START_SPEED_KMH km/h"
            gpsSignalMissing -> "Waiting for a GPS fix"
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
        return builder.setContentTitle("Bike Mileage Pro")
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
            val hasBluetoothPermission = Build.VERSION.SDK_INT < 31 ||
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val deviceType = if (trip.bluetoothAddress != null && hasBluetoothPermission) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else 0
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or deviceType)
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

    private fun cancelGpsTimeout() {
        handler.removeCallbacks(gpsTimeout)
        gpsTimeoutPending = false
    }

    private fun armGpsTimeout() {
        handler.removeCallbacks(gpsTimeout)
        gpsTimeoutPending = true
        handler.postDelayed(gpsTimeout, GPS_FIX_TIMEOUT_MS)
    }

    private fun stopForLoss(reason: RideLoss) {
        val trip = store.load()
        if (!monitoringRide || trip.state != TripState.RUNNING) return
        if (reason == RideLoss.GPS) {
            gpsAutoFixTimeout.run()
        } else if (trip.bluetoothAddress != null) finishRide(reason)
    }

    private fun stopWhenGpsDisabled() {
        stopWaiting()
        if (store.load().state == TripState.IDLE) stopForegroundAndSelf()
        else if (store.load().state == TripState.RUNNING) gpsAutoFixTimeout.run()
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
        if (waitingVehicleId != null) stopWaiting()
        val existing = store.load()
        if (existing.state != TripState.IDLE) {
            // A repeated tap or an interrupted service start can deliver START more than once.
            if (!monitoringRide) restoreAfterRestart()
            else ping()
            return
        }
        val connection = obd.state.value.takeIf { it.ready && it.address != null && it.vehicleId == vehicleId }
        if (!gpsAvailable() || vehicleId < 0L || db.vehicles().none { it.id == vehicleId }) {
            abortStart()
            return
        }
        startRide(vehicleId, connection)
    }

    private fun startRide(
        vehicleId: Long, connection: RideObdState?, alreadyForeground: Boolean = false,
        openingRoute: List<Location> = emptyList()
    ) {
        val now = System.currentTimeMillis()
        val first = openingRoute.firstOrNull()
        val last = openingRoute.lastOrNull()
        val recordedMillis = if (first != null && last != null) {
            ((last.elapsedRealtimeNanos - first.elapsedRealtimeNanos) / 1_000_000L).coerceAtLeast(0L)
        } else 0L
        val trip = ActiveTrip(
            uid = UUID.randomUUID().toString(), vehicleId = vehicleId, state = TripState.RUNNING,
            tick = SystemClock.elapsedRealtime(), movingMs = recordedMillis, idleMillis = 0L,
            startedAt = now - recordedMillis, segmentStart = now, lastFixAt = now, activeMillis = recordedMillis,
            distanceKm = openingRoute.zipWithNext { from, to -> from.distanceTo(to).toDouble() }.sum() / 1000.0,
            maxSpeed = openingRoute.maxOfOrNull { it.speed * 3.6 } ?: 0.0,
            speedKmh = last?.let { it.speed * 3.6 } ?: 0.0,
            startLat = first?.latitude, startLon = first?.longitude, lastLat = last?.latitude, lastLon = last?.longitude,
            bluetoothAddress = connection?.address, bluetoothLink = connection?.link
        )
        db.clearActivePoints()
        openingRoute.forEach { db.addActivePoint(trip.uid, it.latitude, it.longitude, it.time, it.accuracy) }
        store.save(trip, sync = true)
        try {
            if (alreadyForeground) refreshNotification(trip) else enterForeground(trip)
            monitoringRide = true
            if (startListening()) { previous = last; routeAnchor = last } else pauseInternal(trip)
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
        val connection = obd.state.value.takeIf {
            it.ready && it.vehicleId == trip.vehicleId &&
                matchesRideLink(trip.bluetoothAddress, trip.bluetoothLink, it.address, it.link)
        }
        if (!gpsAvailable() || (trip.bluetoothAddress != null && connection == null)) {
            try {
                enterForeground(trip)
                showTripResult("Ride still paused", "Connect this bike’s Bluetooth adapter and enable GPS to resume.")
            } catch (_: SecurityException) { stopSelf() }
            ping()
            return
        }
        restartRunning(trip.resumeAt(SystemClock.elapsedRealtime(), System.currentTimeMillis()))
    }

    private fun restoreAfterRestart() {
        val trip = store.load()
        when (trip.state) {
            TripState.IDLE -> armedVehicleId?.takeIf { gpsAvailable() }?.let { waitForMovement(it) } ?: stopSelf()
            TripState.PAUSED -> try { enterForeground(trip) } catch (_: Exception) { stopSelf() }
            TripState.RUNNING -> {
                val settled = store.settleInterrupted(trip)
                val link = obd.state.value
                when {
                    !hasLocationPermission() -> { store.save(settled, true); stopSelf() }
                    trip.bluetoothAddress != null &&
                        (!link.ready || !matchesRideLink(trip.bluetoothAddress, trip.bluetoothLink, link.address, link.link)) -> {
                        // The old process owned the Bluetooth session. Preserve the ride for recovery.
                        store.save(settled, sync = true)
                        try { enterForeground(settled) } catch (_: Exception) { stopSelf() }
                    }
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
        hadGpsFix = false
        receivedSatelliteFix = false
        cancelGpsTimeout()
        return try {
            val gpsOnly = store.load().bluetoothAddress == null
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper()
            )
            listening = true
            handler.postDelayed(gpsAutoFixTimeout, GPS_IDLE_GAP_MS)
            if (!gpsOnly) startGnssMonitoring()
            val manager = sensorManager
            pressureListening = if (manager == null) false else runCatching {
                val pressure = manager.getDefaultSensor(Sensor.TYPE_PRESSURE)
                pressure != null && manager.registerListener(this, pressure, SensorManager.SENSOR_DELAY_NORMAL)
            }.getOrDefault(false)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false   // no GPS provider on this device
        }
    }

    private fun stopListening() {
        handler.removeCallbacks(gpsAutoFixTimeout)
        resetAutoStop()
        gpsSignalMissing = false
        cancelGpsTimeout()
        if (!listening) return
        listening = false
        val listener = activeGnss
        activeGnss = null
        if (listener != null) runCatching { locationManager.unregisterGnssStatusCallback(listener) }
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
        // Ignore cached fixes from before this segment and poor GPS fixes.
        if (location.elapsedRealtimeNanos < segmentStartedNanos ||
            location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0 ||
            !location.hasAccuracy() || location.accuracy !in 0f..35f) return
        val old = previous
        val dt = old?.let { (location.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000L }
        val speedMps = if (location.hasSpeed()) location.speed.toDouble() else null
        val metres = old?.distanceTo(location)?.toDouble() ?: 0.0
        val step = if (dt != null && dt in 1L until COVERAGE_LIMIT_MS && speedMps == null &&
            location.accuracy <= 20f && metres <= 10.0 &&
            (stationaryAnchor?.distanceTo(location) ?: metres.toFloat()) <= 10f) FixStep.IDLE
            else fixStep(dt, metres, speedMps)
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            android.util.Log.d("RideGPS", "step=$step dt=$dt accuracy=${location.accuracy} fix=${location.time}")
        }
        if (step == FixStep.REJECT) return
        if (step == FixStep.ANCHOR) {
            if (old != null || trip.startLat != null) {
                trip = recordStop(trip).copy(interrupted = true)
                resetAutoStop()
            }
            elevation.resetSegment()
        }
        observeStationaryFix(location, trip)
        trip = store.load().copy(interrupted = trip.interrupted)
        hadGpsFix = true
        if (receivedSatelliteFix) armGpsTimeout() else cancelGpsTimeout()
        val interval = if (step == FixStep.ANCHOR) 0L else dt ?: 0L
        val idleMillis = (trip.idleMillis ?: 0L) + if (step == FixStep.IDLE) interval else 0L
        val moving = step == FixStep.MOVE || (step == FixStep.HOLD && speedMps != null)
        val anchor = routeAnchor
        val added = step == FixStep.ANCHOR || (moving && anchor != null && anchor.distanceTo(location) >= 2f)
        val distance = trip.distanceKm + if (added && step != FixStep.ANCHOR && anchor != null)
            anchor.distanceTo(location) / 1000.0 else 0.0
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
        store.save(updated, sync = true)
        if (gpsStopRemainingMs == 0L && stationaryMillis >= autoStopIdleMs &&
            armedVehicleId == updated.vehicleId && updated.bluetoothAddress == null) {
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
        stopListening()
        val clock = SystemClock.elapsedRealtime()
        val elapsedMillis = maxOf(trip.elapsedMillis(clock), trip.movingMs + (trip.idleMillis ?: 0))
        val paused = trip.pausedDuration(clock)
        val unknown = (elapsedMillis - trip.movingMs - (trip.idleMillis ?: 0)).coerceAtLeast(0)
        val minutes = Math.round((elapsedMillis + paused) / 60000.0).toInt()
        var saved = false
        if (trip.distanceKm > 0.0 || trip.startLat != null) {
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
        // Only clear the active trip after the row is written (the unique uid makes a replay harmless).
        store.clear()
        db.clearActivePoints()
        val result = when {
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
        if (loss != null || saved) showTripResult(if (saved) "Ride saved" else "Ride ended", result)
        val nextVehicle = armedVehicleId
        if (nextVehicle != null && gpsAvailable()) waitForMovement(nextVehicle)
        else stopForegroundAndSelf()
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
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            if (!gpsAvailable()) stopWhenGpsDisabled()
        }
    }
    @Deprecated("Deprecated in Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
