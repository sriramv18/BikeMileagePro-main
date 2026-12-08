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
        const val ACTION_PAUSE = "com.sriram.bikemileagepro.PAUSE"
        const val ACTION_RESUME = "com.sriram.bikemileagepro.RESUME"
        const val ACTION_STOP = "com.sriram.bikemileagepro.STOP"
        const val ACTION_UPDATE = "com.sriram.bikemileagepro.UPDATE"
        const val ACTION_FINISHED = "com.sriram.bikemileagepro.FINISHED"
        const val ACTION_SHOW_TRIPS = "com.sriram.bikemileagepro.SHOW_TRIPS"
        const val EXTRA_VEHICLE_ID = "vehicle_id"
        const val EXTRA_REQUIRE_BLUETOOTH = "require_bluetooth"
        const val EXTRA_SAVED = "saved"
        const val EXTRA_DISTANCE = "distance_km"
        const val EXTRA_RESULT_MESSAGE = "result_message"
        const val CHANNEL_ID = "bike_ride_tracking"
        private const val NOTIFICATION_ID = 41
        private const val TRIP_RESULT_ID = 42
        private const val GPS_FIX_TIMEOUT_MS = 30_000L

        /** True while a service instance exists in this process. */
        @Volatile var isAlive = false
    }

    private lateinit var locationManager: LocationManager
    private lateinit var store: ActiveTripStore
    private val db by lazy { TripDatabase(applicationContext) }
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
    private var activeGnss: GnssStatus.Callback? = null
    private var hadGpsFix = false
    private var receivedSatelliteFix = false
    private var gpsTimeoutPending = false
    private val gpsTimeout = Runnable {
        gpsTimeoutPending = false
        stopForLoss(RideLoss.GPS)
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
                    if (!gpsAvailable()) stopForLoss(RideLoss.GPS)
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
        stopListening()
        scope.cancel()
        unregisterReceiver(prerequisites)
        isAlive = false
        try { db.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(
                intent.getLongExtra(EXTRA_VEHICLE_ID, -1L),
                intent.getBooleanExtra(EXTRA_REQUIRE_BLUETOOTH, false)
            )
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
        val text = String.format(Locale.US, "%s · %.2f km", if (paused) "Paused" else "Tracking", trip.distanceKm)
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        val toggle = if (paused)
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_play), "Resume", servicePi(ACTION_RESUME, 2)).build()
        else
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_pause), "Pause", servicePi(ACTION_PAUSE, 1)).build()
        val stop = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Stop & save", servicePi(ACTION_STOP, 3)
        ).build()
        return builder.setContentTitle("Bike Mileage Pro")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(openTripsIntent())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .addAction(toggle)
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
        if (monitoringRide && store.load().state == TripState.RUNNING) finishRide(reason)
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

    private fun begin(vehicleId: Long, requireBluetooth: Boolean) {
        val existing = store.load()
        if (existing.state != TripState.IDLE) {
            // A repeated tap or an interrupted service start can deliver START more than once.
            if (!monitoringRide) restoreAfterRestart()
            else ping()
            return
        }
        val connection = obd.state.value.takeIf { it.ready && it.address != null && it.vehicleId == vehicleId }
        if (!gpsAvailable() || vehicleId < 0L || (requireBluetooth && connection == null)) {
            abortStart()
            return
        }
        val now = System.currentTimeMillis()
        val trip = ActiveTrip(
            uid = UUID.randomUUID().toString(), vehicleId = vehicleId, state = TripState.RUNNING,
            startedAt = now, segmentStart = now, lastFixAt = now,
            bluetoothAddress = connection?.address, bluetoothLink = connection?.link
        )
        db.clearActivePoints()
        store.save(trip, sync = true)
        try {
            enterForeground(trip)
            monitoringRide = true
            if (!startListening()) finishRide(RideLoss.GPS)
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
        stopListening()
        val now = System.currentTimeMillis()
        val paused = trip.copy(
            state = TripState.PAUSED, activeMillis = trip.elapsedMillis(now), segmentStart = 0L, speedKmh = 0.0
        )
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
        val now = System.currentTimeMillis()
        val running = trip.copy(
            state = TripState.RUNNING, segmentStart = now, lastFixAt = now
        )
        restartRunning(running)
    }

    private fun restoreAfterRestart() {
        val trip = store.load()
        when (trip.state) {
            TripState.IDLE -> stopSelf()
            TripState.PAUSED -> try { enterForeground(trip) } catch (_: Exception) { stopSelf() }
            TripState.RUNNING -> {
                val settled = store.settleInterrupted(trip)
                val link = obd.state.value
                when {
                    !gpsAvailable() -> finishRide(RideLoss.GPS, settled)
                    trip.bluetoothAddress != null &&
                        (!link.ready || !matchesRideLink(trip.bluetoothAddress, trip.bluetoothLink, link.address, link.link)) -> {
                        // The old process owned the Bluetooth session. Preserve the ride for recovery.
                        store.save(settled, sync = true)
                        try { enterForeground(settled) } catch (_: Exception) { stopSelf() }
                    }
                    else -> {
                        val now = System.currentTimeMillis()
                        restartRunning(settled.copy(state = TripState.RUNNING, segmentStart = now, lastFixAt = now))
                    }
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
            if (!startListening()) finishRide(RideLoss.GPS)
        } catch (_: Exception) {
            monitoringRide = false
            store.save(store.settleInterrupted(trip), sync = true)
            stopSelf()
        }
        ping()
    }

    private fun startListening(): Boolean {
        if (listening) return true
        if (!gpsAvailable()) return false
        previous = null   // never bridge a gap (pause / restart) with a straight line
        segmentStartedNanos = SystemClock.elapsedRealtimeNanos()
        elevation.resetSegment()
        pressureSample = null
        hadGpsFix = false
        receivedSatelliteFix = false
        cancelGpsTimeout()
        return try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 2f, this, Looper.getMainLooper())
            listening = true
            startGnssMonitoring()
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
        val trip = store.load()
        if (trip.state != TripState.RUNNING || !listening) return
        // Ignore cached fixes from before this segment and poor GPS fixes.
        if (location.elapsedRealtimeNanos < segmentStartedNanos ||
            !location.hasAccuracy() || location.accuracy !in 0f..35f) return
        hadGpsFix = true
        if (receivedSatelliteFix) armGpsTimeout() else cancelGpsTimeout()

        var distance = trip.distanceKm
        var idleMillis = trip.idleMillis
        var added = previous == null
        var plausibleFix = true
        val measuredSpeed = if (location.hasSpeed()) location.speed * 3.6 else null
        val old = previous
        if (old != null) {
            val elapsedNanos = location.elapsedRealtimeNanos - old.elapsedRealtimeNanos
            if (elapsedNanos <= 0) return
            val segment = old.distanceTo(location)
            val metersPerSecond = segment / (elapsedNanos / 1e9)
            // Ignore GPS spikes: at most 250 m between fixes and 70 m/s.
            plausibleFix = segment in 0f..250f && metersPerSecond <= 70.0
            if (plausibleFix) {
                idleMillis = (idleMillis ?: 0L) +
                    confirmedIdleMillis(elapsedNanos / 1_000_000L, segment.toDouble(), measuredSpeed)
                if (segment >= 2f) {
                    distance += segment / 1000.0
                    added = true
                }
            }
        }
        previous = location
        val change = if (plausibleFix) elevationChange(location) else null
        val speed = measuredSpeed?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val max = if (speed in 0.0..250.0 && speed > trip.maxSpeed) speed else trip.maxSpeed
        val updated = trip.copy(
            distanceKm = distance, maxSpeed = max, speedKmh = speed, idleMillis = idleMillis,
            ascentMeters = change?.let { (trip.ascentMeters ?: 0.0) + it.ascentMeters } ?: trip.ascentMeters,
            descentMeters = change?.let { (trip.descentMeters ?: 0.0) + it.descentMeters } ?: trip.descentMeters,
            lastFixAt = System.currentTimeMillis(),
            startLat = trip.startLat ?: location.latitude, startLon = trip.startLon ?: location.longitude,
            lastLat = location.latitude, lastLon = location.longitude
        )
        store.save(updated)
        if (added) db.addActivePoint(trip.uid, location.latitude, location.longitude)
        refreshNotification(updated)
        ping()
    }

    // ------------------------------------------------------------------- finish

    private fun finishRide(loss: RideLoss? = null, trip: ActiveTrip = store.load()) {
        monitoringRide = false
        if (trip.state == TripState.IDLE) {
            // Duplicate STOP: nothing to save, never create a second row.
            stopForegroundAndSelf()
            return
        }
        stopListening()
        val now = System.currentTimeMillis()
        val elapsedMillis = trip.elapsedMillis(now)
        val minutes = Math.round(elapsedMillis / 60000.0).toInt()
        var saved = false
        if (loss != null || trip.distanceKm > 0.02) {
            val points = db.activePoints(trip.uid)
            val startLat = trip.startLat ?: points.firstOrNull()?.first
            val startLon = trip.startLon ?: points.firstOrNull()?.second
            val endLat = trip.lastLat ?: points.lastOrNull()?.first
            val endLon = trip.lastLon ?: points.lastOrNull()?.second
            val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(trip.startedAt))
            saved = db.saveTrip(
                NewTrip(
                    trip.uid, trip.vehicleId, date, trip.distanceKm, trip.maxSpeed, minutes,
                    startLat, startLon, endLat, endLon, RouteCodec.encode(points),
                    idleSeconds = trip.idleMillis?.coerceIn(0L, elapsedMillis)?.div(1000L),
                    ascentMeters = trip.ascentMeters, descentMeters = trip.descentMeters,
                    activeSeconds = elapsedMillis / 1000L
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
            else -> "Trip ended — too short to save (under 20 m)."
        }
        sendBroadcast(
            Intent(ACTION_FINISHED).setPackage(packageName)
                .putExtra(EXTRA_SAVED, saved).putExtra(EXTRA_DISTANCE, trip.distanceKm)
                .putExtra(EXTRA_RESULT_MESSAGE, result)
        )
        if (loss != null || saved) showTripResult(if (saved) "Ride saved" else "Ride ended", result)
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
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            // GPS is a required trip prerequisite. Stop & save rather than silently tracking without it.
            stopForLoss(RideLoss.GPS)
        }
    }
    @Deprecated("Deprecated in Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
