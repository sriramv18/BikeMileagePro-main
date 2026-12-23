package com.sriram.bikemileagepro

import android.content.Context

enum class TripState { IDLE, RUNNING, PAUSED }

/** The single in-progress trip. Persisted so it survives process death and app restarts. */
internal data class ActiveTrip(
    val movingMs: Long = 0L,
    val pausedMs: Long = 0L,
    val tick: Long = 0L,
    val interrupted: Boolean = false,
    val manual: Boolean = false,
    val uid: String = "",
    val vehicleId: Long = -1L,
    val state: TripState = TripState.IDLE,
    val startedAt: Long = 0L,
    val activeMillis: Long = 0L,      // time accumulated from finished running segments
    val segmentStart: Long = 0L,      // wall-clock start of the current running segment (0 if paused)
    val lastFixAt: Long = 0L,         // wall-clock time of the last accepted GPS fix
    val distanceKm: Double = 0.0,
    val maxSpeed: Double = 0.0,
    val speedKmh: Double = 0.0,
    val startLat: Double? = null,
    val startLon: Double? = null,
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val idleMillis: Long? = null,
    val ascentMeters: Double? = null,
    val descentMeters: Double? = null,
    val bluetoothAddress: String? = null,
    val bluetoothLink: RideLink? = null,
    val stops: List<RideStop> = emptyList()
) {
    fun elapsedMillis(now: Long = android.os.SystemClock.elapsedRealtime()): Long =
        activeMillis + if (tick > 0 && state == TripState.RUNNING) (now - tick).coerceAtLeast(0) else 0L

    fun resumeAt(now: Long, wall: Long): ActiveTrip = copy(
        state = TripState.RUNNING, tick = now, manual = false, pausedMs = pausedDuration(now),
        segmentStart = wall, lastFixAt = wall
    )

    fun pauseAt(now: Long): ActiveTrip = copy(
        state = TripState.PAUSED, tick = now, manual = true, activeMillis = elapsedMillis(now),
        segmentStart = 0L, speedKmh = 0.0
    )

    fun pausedDuration(now: Long): Long =
        pausedMs + if (manual && tick > 0) (now - tick).coerceAtLeast(0) else 0L
}

internal class ActiveTripStore(context: Context) {
    private val boot = android.provider.Settings.Global.getInt(
        context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1
    )
    private val prefs = context.applicationContext.getSharedPreferences("active_trip", Context.MODE_PRIVATE)

    private fun readDouble(key: String): Double =
        java.lang.Double.longBitsToDouble(prefs.getLong(key, java.lang.Double.doubleToRawLongBits(0.0)))

    private fun nullable(key: String): Double? =
        if (prefs.getBoolean("has_$key", false)) readDouble(key) else null

    fun load(): ActiveTrip {
        val state = try {
            TripState.valueOf(prefs.getString("state", TripState.IDLE.name) ?: TripState.IDLE.name)
        } catch (_: IllegalArgumentException) {
            TripState.IDLE
        }
        if (state == TripState.IDLE) return ActiveTrip()
        val reset = prefs.getInt("boot", -2) != boot
        return ActiveTrip(
            movingMs = prefs.getLong("movingMs", 0L),
            pausedMs = prefs.getLong("pausedMs", 0L),
            tick = if (reset) 0L else prefs.getLong("tick", 0L),
            interrupted = reset || prefs.getBoolean("interrupted", false),
            manual = prefs.getBoolean("manual", false),
            uid = prefs.getString("uid", "") ?: "",
            vehicleId = prefs.getLong("vehicle_id", -1L),
            state = state,
            startedAt = prefs.getLong("started_at", 0L),
            activeMillis = prefs.getLong("active_millis", 0L),
            segmentStart = prefs.getLong("segment_start", 0L),
            lastFixAt = prefs.getLong("last_fix_at", 0L),
            distanceKm = readDouble("distance_km"),
            maxSpeed = readDouble("max_speed"),
            speedKmh = readDouble("speed_kmh"),
            startLat = nullable("start_lat"), startLon = nullable("start_lon"),
            lastLat = nullable("last_lat"), lastLon = nullable("last_lon"),
            idleMillis = if (prefs.contains("idle_millis")) prefs.getLong("idle_millis", 0L) else null,
            ascentMeters = nullable("ascent_m"), descentMeters = nullable("descent_m"),
            bluetoothAddress = prefs.getString("bluetooth_address", null),
            bluetoothLink = RideLink.entries.firstOrNull { it.name == prefs.getString("bluetooth_link", null) },
            stops = decodeRideStops(prefs.getString("ride_stops", "").orEmpty())
        )
    }

    /** sync=true uses commit() for state transitions; false uses apply() for frequent GPS updates. */
    fun save(t: ActiveTrip, sync: Boolean = false) {
        val e = prefs.edit()
        e.putInt("boot", boot)
        e.putLong("movingMs", t.movingMs)
        e.putLong("pausedMs", t.pausedMs)
        e.putLong("tick", t.tick)
        e.putBoolean("interrupted", t.interrupted)
        e.putBoolean("manual", t.manual)
        e.putString("state", t.state.name)
        e.putString("uid", t.uid)
        e.putLong("vehicle_id", t.vehicleId)
        e.putLong("started_at", t.startedAt)
        e.putLong("active_millis", t.activeMillis)
        e.putLong("segment_start", t.segmentStart)
        e.putLong("last_fix_at", t.lastFixAt)
        putD(e, "distance_km", t.distanceKm)
        putD(e, "max_speed", t.maxSpeed)
        putD(e, "speed_kmh", t.speedKmh)
        putN(e, "start_lat", t.startLat); putN(e, "start_lon", t.startLon)
        putN(e, "last_lat", t.lastLat); putN(e, "last_lon", t.lastLon)
        if (t.idleMillis == null) e.remove("idle_millis") else e.putLong("idle_millis", t.idleMillis)
        e.putString("bluetooth_address", t.bluetoothAddress)
        e.putString("bluetooth_link", t.bluetoothLink?.name)
        e.putString("ride_stops", encodeRideStops(t.stops))
        putN(e, "ascent_m", t.ascentMeters)
        putN(e, "descent_m", t.descentMeters)
        if (sync) e.commit() else e.apply()
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    // Same-boot downtime contributes to unknown time. After reboot only use
    // checkpointed intervals. Older app versions stored wall-clock segments.
    fun settleInterrupted(t: ActiveTrip): ActiveTrip {
        if (t.state != TripState.RUNNING) return t
        if (prefs.contains("tick")) return t.copy(state = TripState.PAUSED, interrupted = true,
            activeMillis = t.elapsedMillis(), tick = android.os.SystemClock.elapsedRealtime(), speedKmh = 0.0)
        val counted = if (t.lastFixAt > t.segmentStart && t.segmentStart > 0L) t.lastFixAt - t.segmentStart else 0L
        return t.copy(state = TripState.PAUSED, interrupted = true, activeMillis = t.activeMillis + counted, segmentStart = 0L, speedKmh = 0.0)
    }

    private fun putD(e: android.content.SharedPreferences.Editor, key: String, v: Double) {
        e.putLong(key, java.lang.Double.doubleToRawLongBits(v))
    }

    private fun putN(e: android.content.SharedPreferences.Editor, key: String, v: Double?) {
        e.putBoolean("has_$key", v != null)
        e.putLong(key, java.lang.Double.doubleToRawLongBits(v ?: 0.0))
    }
}
