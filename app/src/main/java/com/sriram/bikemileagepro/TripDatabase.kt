package com.sriram.bikemileagepro

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Vehicle(
   val id: Long,
    val name: String,
    val year: String,
    val reg: String,
    val variant: String,
    val odometer: String
)

data class TripRecord(
    val id: Long, val uid: String, val vehicleId: Long, val date: String,
    val distanceKm: Double, val maxSpeed: Double, val durationMinutes: Int,
    val startLat: Double?, val startLon: Double?, val endLat: Double?, val endLon: Double?,
    val startPlace: String, val endPlace: String, val route: String, val fuelUsedLitres: Double?,
    val idleSeconds: Long? = null, val ascentMeters: Double? = null, val descentMeters: Double? = null,
    val activeSeconds: Long? = null, val stops: List<RideStop> = emptyList(),
    val quality: String = "LEGACY", val movingMs: Long = 0, val pausedMs: Long = 0,
    val unknownMs: Long = 0, val totalMs: Long = 0
)

data class NewTrip(
    val uid: String, val vehicleId: Long, val date: String,
    val distanceKm: Double, val maxSpeed: Double, val durationMinutes: Int,
    val startLat: Double?, val startLon: Double?, val endLat: Double?, val endLon: Double?,
    val route: String,
    val idleSeconds: Long? = null, val ascentMeters: Double? = null, val descentMeters: Double? = null,
    val activeSeconds: Long? = null, val stops: List<RideStop> = emptyList(),
    val quality: String = "LEGACY", val movingMs: Long = 0, val pausedMs: Long = 0,
    val unknownMs: Long = 0, val totalMs: Long = 0
)

data class FuelRecord(
    val id: Long, val date: String, val litres: Double,
    val amount: Double, val odometerKm: Double, val fullTank: Boolean
)

/**
 * Schema v3 adds: vehicles table, vehicle_id on trips and fuel, trip uid (unique, used for
 * duplicate-save protection), start/end coordinates, place names, route, actual fuel used,
 * and the active_points table that backs crash-safe route recording.
 * Schema v4 adds ride measurements and an index for per-vehicle weekly summaries.
 * Schema v6 adds coverage, timing and point metadata without rewriting historic routes.
 */
class TripDatabase(private val appContext: Context) :
    SQLiteOpenHelper(appContext, "bike_mileage_pro.db", null, 7) {

    private companion object {
        const val VEHICLES_SQL = """CREATE TABLE IF NOT EXISTS vehicles (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            year TEXT NOT NULL DEFAULT '',
            reg TEXT NOT NULL DEFAULT '',
            variant TEXT NOT NULL DEFAULT '',
            odo TEXT NOT NULL DEFAULT ''
        )"""
        const val POINTS_SQL = """CREATE TABLE IF NOT EXISTS active_points (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uid TEXT NOT NULL,
            lat REAL NOT NULL,
            lon REAL NOT NULL
        )"""
        const val TRIP_COLS =
            "id,COALESCE(uid,''),vehicle_id,date,distance_km,max_speed,duration_minutes," +
            "start_lat,start_lon,end_lat,end_lon,COALESCE(start_place,''),COALESCE(end_place,'')," +
            "COALESCE(route,''),fuel_used,idle_seconds,ascent_m,descent_m,active_seconds,ride_stops,quality,moving_ms,paused_ms,unknown_ms,total_ms"
        const val TRIPS_WEEK_INDEX = "CREATE INDEX IF NOT EXISTS idx_trips_vehicle_date ON trips(vehicle_id,date)"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(VEHICLES_SQL)
        db.execSQL("""CREATE TABLE trips (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            date TEXT NOT NULL,
            distance_km REAL NOT NULL,
            max_speed REAL NOT NULL,
            duration_minutes INTEGER NOT NULL DEFAULT 0,
            uid TEXT,
            vehicle_id INTEGER NOT NULL DEFAULT 1,
            start_lat REAL, start_lon REAL, end_lat REAL, end_lon REAL,
            start_place TEXT NOT NULL DEFAULT '',
            end_place TEXT NOT NULL DEFAULT '',
            route TEXT NOT NULL DEFAULT '',
            fuel_used REAL,
            idle_seconds INTEGER,
            ascent_m REAL,
            descent_m REAL,
            active_seconds INTEGER,
            ride_stops TEXT NOT NULL DEFAULT ''
        )""")
        db.execSQL("""CREATE TABLE fuel (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            date TEXT NOT NULL,
            litres REAL NOT NULL,
            amount REAL NOT NULL,
            odometer_km REAL NOT NULL,
            full_tank INTEGER NOT NULL DEFAULT 1,
            vehicle_id INTEGER NOT NULL DEFAULT 1
        )""")
        db.execSQL(POINTS_SQL)
        addIntegrityColumns(db)
        createTanks(db)
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_trips_uid ON trips(uid)")
        db.execSQL(TRIPS_WEEK_INDEX)
        insertVehicle(db, "My motorcycle", "", "", "", "")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE trips ADD COLUMN duration_minutes INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE fuel ADD COLUMN full_tank INTEGER NOT NULL DEFAULT 1")
        }
        if (oldVersion < 3) {
            db.execSQL(VEHICLES_SQL)
            db.execSQL(POINTS_SQL)
            // The old single profile lived in SharedPreferences; it becomes vehicle #1.
            val p = appContext.getSharedPreferences("vehicle_profile", Context.MODE_PRIVATE)
            val firstId = insertVehicle(
                db,
                p.getString("name", null)?.takeIf { it.isNotBlank() } ?: "My motorcycle",
                p.getString("year", "") ?: "", p.getString("reg", "") ?: "",
                p.getString("variant", "") ?: "", p.getString("odo", "") ?: ""
            )
            db.execSQL("ALTER TABLE trips ADD COLUMN uid TEXT")
            db.execSQL("ALTER TABLE trips ADD COLUMN vehicle_id INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE trips ADD COLUMN start_lat REAL")
            db.execSQL("ALTER TABLE trips ADD COLUMN start_lon REAL")
            db.execSQL("ALTER TABLE trips ADD COLUMN end_lat REAL")
            db.execSQL("ALTER TABLE trips ADD COLUMN end_lon REAL")
            db.execSQL("ALTER TABLE trips ADD COLUMN start_place TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE trips ADD COLUMN end_place TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE trips ADD COLUMN route TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE trips ADD COLUMN fuel_used REAL")
            db.execSQL("ALTER TABLE fuel ADD COLUMN vehicle_id INTEGER NOT NULL DEFAULT 1")
            db.execSQL("UPDATE trips SET vehicle_id = $firstId")
            db.execSQL("UPDATE fuel SET vehicle_id = $firstId")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_trips_uid ON trips(uid)")
        }
        if (oldVersion < 4) {
            // Missing measurements on existing trips stay NULL instead of reporting zero.
            db.execSQL("ALTER TABLE trips ADD COLUMN idle_seconds INTEGER")
            db.execSQL("ALTER TABLE trips ADD COLUMN ascent_m REAL")
            db.execSQL("ALTER TABLE trips ADD COLUMN descent_m REAL")
            db.execSQL("ALTER TABLE trips ADD COLUMN active_seconds INTEGER")
            val localizedDates = mutableListOf<Pair<Long, String>>()
            db.rawQuery("SELECT id,date FROM trips WHERE date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]*'", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val date = cursor.getString(1)
                    val normalized = asciiTripDate(date)
                    if (date != normalized) localizedDates += cursor.getLong(0) to normalized
                }
            }
            localizedDates.forEach { (id, date) ->
                db.execSQL("UPDATE trips SET date = ? WHERE id = ?", arrayOf(date, id))
            }
            db.execSQL(TRIPS_WEEK_INDEX)
        }
        if (oldVersion < 7) createTanks(db)
        if (oldVersion < 6) addIntegrityColumns(db)
        if (oldVersion < 5) db.execSQL("ALTER TABLE trips ADD COLUMN ride_stops TEXT NOT NULL DEFAULT ''")
    }

    private fun createTanks(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tank_config(vehicle_id INTEGER PRIMARY KEY, capacity REAL NOT NULL, expected REAL NOT NULL, price REAL NOT NULL, warning REAL NOT NULL, automatic INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE tank_levels(id INTEGER PRIMARY KEY AUTOINCREMENT, vehicle_id INTEGER NOT NULL, date TEXT NOT NULL, litres REAL NOT NULL, last_trip INTEGER NOT NULL, last_fuel INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX tank_vehicle ON tank_levels(vehicle_id,id)")
    }

    internal fun tankProfile(id: Long): TankProfile? =
        readableDatabase.rawQuery("SELECT capacity,expected,price,warning,automatic FROM tank_config WHERE vehicle_id=?", arrayOf(id.toString())).use {
            if (!it.moveToFirst()) null else TankProfile(it.getDouble(0), it.getDouble(1), it.getDouble(2), it.getDouble(3), it.getInt(4) == 1)
        }

    internal fun tankAdjustments(id: Long): List<TankEvent> = buildList {
        readableDatabase.rawQuery("SELECT date,id,litres,last_trip,last_fuel FROM tank_levels WHERE vehicle_id=? ORDER BY id", arrayOf(id.toString())).use {
            while (it.moveToNext()) add(TankEvent(it.getString(0), it.getLong(1), 0, it.getDouble(2),
                lastTrip = it.getLong(3), lastFuel = it.getLong(4)))
        }
    }

    internal fun saveTank(id: Long, profile: TankProfile, level: Double?) {
        require(TankMath.positive(profile.capacity) && TankMath.positive(profile.expected) &&
            TankMath.positive(profile.price) && profile.warning in 0.0..profile.capacity &&
            (level == null || level in 0.0..profile.capacity))
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(level != null || tankProfile(id) != null)
            db.execSQL("INSERT OR REPLACE INTO tank_config VALUES (?,?,?,?,?,?)",
                arrayOf(id, profile.capacity, profile.expected, profile.price, profile.warning, if (profile.automatic) 1 else 0))
            if (level != null) db.execSQL("""INSERT INTO tank_levels(vehicle_id,date,litres,last_trip,last_fuel)
                VALUES(?,?,?,(SELECT COALESCE(MAX(id),0) FROM trips WHERE vehicle_id=?),
                (SELECT COALESCE(MAX(id),0) FROM fuel WHERE vehicle_id=?))""",
                arrayOf(id, java.time.LocalDateTime.now().format(tankClock), level, id, id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun addIntegrityColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE trips ADD COLUMN quality TEXT NOT NULL DEFAULT 'LEGACY'")
        for (name in listOf("moving_ms", "paused_ms", "unknown_ms", "total_ms"))
            db.execSQL("ALTER TABLE trips ADD COLUMN $name INTEGER")
        db.execSQL("ALTER TABLE active_points ADD COLUMN boundary TEXT")
        db.execSQL("ALTER TABLE active_points ADD COLUMN fix_ms INTEGER")
        db.execSQL("ALTER TABLE active_points ADD COLUMN accuracy REAL")
        db.execSQL("CREATE INDEX IF NOT EXISTS point_sequence ON active_points(uid,id)")
    }

    private fun insertVehicle(
        db: SQLiteDatabase, name: String, year: String, reg: String, variant: String, odo: String
    ): Long = db.insert("vehicles", null, ContentValues().apply {
        put("name", name); put("year", year); put("reg", reg); put("variant", variant); put("odo", odo)
    })

    // ---------------------------------------------------------------- vehicles

    fun vehicles(): List<Vehicle> {
        val out = mutableListOf<Vehicle>()
        readableDatabase.rawQuery("SELECT id,name,year,reg,variant,odo FROM vehicles ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) out += Vehicle(
                c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5)
            )
        }
        if (out.isEmpty()) {
            val id = insertVehicle(writableDatabase, "My motorcycle", "", "", "", "")
            out += Vehicle(id, "My motorcycle", "", "", "", "")
        }
        return out
    }

    fun addVehicle(name: String, year: String, reg: String, variant: String, odo: String): Long =
        insertVehicle(writableDatabase, name.trim().ifBlank { "My motorcycle" }, year.trim(), reg.trim(), variant.trim(), odo.trim())

    fun updateVehicle(v: Vehicle) {
        writableDatabase.update("vehicles", ContentValues().apply {
            put("name", v.name.trim().ifBlank { "My motorcycle" }); put("year", v.year.trim())
            put("reg", v.reg.trim()); put("variant", v.variant.trim()); put("odo", v.odometer.trim())
        }, "id = ?", arrayOf(v.id.toString()))
    }

    /** Deletes the vehicle together with its trips and fuel records. Refuses to delete the last vehicle. */
    fun deleteVehicle(id: Long): Boolean {
        val db = writableDatabase
        val count = db.rawQuery("SELECT COUNT(*) FROM vehicles", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        if (count <= 1) return false
        val logs = mutableListOf<String>()
        db.beginTransaction()
        try {
            db.rawQuery("SELECT uid FROM trips WHERE vehicle_id = ? AND uid IS NOT NULL", arrayOf(id.toString())).use {
                while (it.moveToNext()) logs.add(it.getString(0))
            }
            db.delete("trips", "vehicle_id = ?", arrayOf(id.toString()))
            db.delete("fuel", "vehicle_id = ?", arrayOf(id.toString()))
            db.delete("tank_levels", "vehicle_id = ?", arrayOf(id.toString()))
            db.delete("tank_config", "vehicle_id = ?", arrayOf(id.toString()))
            db.delete("vehicles", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        logs.forEach { GpsLog.delete(appContext, it) }
        return true
    }

    // ------------------------------------------------------------------- trips

    /** Returns false when a trip with the same uid already exists (duplicate save ignored). */
    fun saveTrip(t: NewTrip): Boolean {
        val id = writableDatabase.insertWithOnConflict("trips", null, ContentValues().apply {
            put("uid", t.uid); put("vehicle_id", t.vehicleId); put("date", t.date)
            put("distance_km", t.distanceKm); put("max_speed", t.maxSpeed)
            put("duration_minutes", t.durationMinutes)
            t.startLat?.let { put("start_lat", it) }; t.startLon?.let { put("start_lon", it) }
            t.endLat?.let { put("end_lat", it) }; t.endLon?.let { put("end_lon", it) }
            put("route", t.route)
            put("ride_stops", encodeRideStops(t.stops))
            put("quality", t.quality)
            put("moving_ms", t.movingMs)
            put("paused_ms", t.pausedMs)
            put("unknown_ms", t.unknownMs)
            put("total_ms", t.totalMs)
            t.idleSeconds?.let { put("idle_seconds", it) }
            t.ascentMeters?.let { put("ascent_m", it) }
            t.descentMeters?.let { put("descent_m", it) }
            t.activeSeconds?.let { put("active_seconds", it) }
        }, SQLiteDatabase.CONFLICT_IGNORE)
        return id != -1L
    }

    fun tripDetails(vehicleId: Long, id: Long) = trips(vehicleId, 1, false, id).firstOrNull()

    fun trips(vehicleId: Long, limit: Int = 300, summary: Boolean = false, tripId: Long? = null): List<TripRecord> {
        val out = mutableListOf<TripRecord>()
        val columns = if (summary) TRIP_COLS.replace("COALESCE(route,'')", "''").replace(",ride_stops,", ", '',") else TRIP_COLS
        val condition = if (tripId == null) "" else " AND id = $tripId"
        readableDatabase.rawQuery(
            "SELECT $columns FROM trips WHERE vehicle_id = ?$condition ORDER BY id DESC LIMIT $limit",
            arrayOf(vehicleId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                fun d(i: Int): Double? = if (c.isNull(i)) null else c.getDouble(i)
                val quality = if (c.getString(20) == "LEGACY" && (7..10).none { c.isNull(it) }) {
                    val metres = FloatArray(1)
                    android.location.Location.distanceBetween(
                        c.getDouble(7), c.getDouble(8), c.getDouble(9), c.getDouble(10), metres
                    )
                    if (rideQuality(c.getDouble(4), metres[0].toDouble(), false) == "INVALID")
                        "INVALID" else "LEGACY"
                } else c.getString(20)
                out += TripRecord(
                    c.getLong(0), c.getString(1), c.getLong(2), c.getString(3),
                    c.getDouble(4), c.getDouble(5), c.getInt(6),
                    d(7), d(8), d(9), d(10), c.getString(11), c.getString(12), c.getString(13), d(14),
                    if (c.isNull(15)) null else c.getLong(15), d(16), d(17),
                    if (c.isNull(18)) null else c.getLong(18), decodeRideStops(c.getString(19)),
                    quality, c.getLong(21), c.getLong(22), c.getLong(23), c.getLong(24)
                )
            }
        }
        return out
    }

    internal fun weeklyRides(vehicleId: Long, week: RideWeek): WeeklyRides {
        val start = week.start.toString()
        var current = WeekTotals()
        var previous = WeekTotals()
        readableDatabase.rawQuery(
            """
            SELECT CASE WHEN date < ? THEN 0 ELSE 1 END AS week,
                COUNT(*), SUM(distance_km), SUM(COALESCE(active_seconds, duration_minutes * 60)), SUM(ascent_m)
            FROM trips
            WHERE vehicle_id = ? AND date >= ? AND date < ?
            GROUP BY week
            """.trimIndent(),
            arrayOf(start, vehicleId.toString(), week.previousStart.toString(), week.nextStart.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val totals = WeekTotals(
                    cursor.getInt(1), cursor.getDouble(2), cursor.getLong(3),
                    if (cursor.isNull(4)) null else cursor.getDouble(4)
                )
                if (cursor.getInt(0) == 0) previous = totals else current = totals
            }
        }
        return WeeklyRides(current, previous)
    }

    fun deleteTrip(id: Long) {
        val args = arrayOf(id.toString())
        val uid = readableDatabase.rawQuery("SELECT uid FROM trips WHERE id = ?", args).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        if (writableDatabase.delete("trips", "id = ?", args) > 0 && uid != null) GpsLog.delete(appContext, uid)
    }

    fun updateTripPlaces(id: Long, startPlace: String, endPlace: String) {
        writableDatabase.update("trips", ContentValues().apply {
            put("start_place", startPlace); put("end_place", endPlace)
        }, "id = ?", arrayOf(id.toString()))
    }

    fun updateTripFuelUsed(id: Long, litres: Double?) {
        writableDatabase.update("trips", ContentValues().apply {
            if (litres == null) putNull("fuel_used") else put("fuel_used", litres)
        }, "id = ?", arrayOf(id.toString()))
    }

    fun totalTripDistance(vehicleId: Long): Double =
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(distance_km), 0) FROM trips WHERE vehicle_id = ?", arrayOf(vehicleId.toString())
        ).use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }

    // ---------------------------------------------------- active route recording

    fun addActivePoint(uid: String, lat: Double, lon: Double, fixMs: Long, accuracy: Float, boundary: String? = null) {
        writableDatabase.insertOrThrow("active_points", null, ContentValues().apply {
            put("boundary", boundary); put("fix_ms", fixMs); put("accuracy", accuracy)
            put("uid", uid); put("lat", lat); put("lon", lon)
        })
    }

    fun activePoints(uid: String): List<Pair<Double, Double>> {
        val out = mutableListOf<Pair<Double, Double>>()
        readableDatabase.rawQuery(
            "SELECT lat,lon,boundary FROM active_points WHERE uid = ? ORDER BY id ASC", arrayOf(uid)
        ).use { c -> while (c.moveToNext()) {
            if (!c.isNull(2) && out.isNotEmpty()) out += routeBreak
            out += c.getDouble(0) to c.getDouble(1)
        } }
        return out
    }

    // The first two fields remain compatible with RouteCodec. Retain the accepted
    // fix metadata and segment boundaries when the active point table is cleared.
    fun savedRoute(uid: String): String = buildString {
        readableDatabase.rawQuery(
            "SELECT lat,lon,boundary,fix_ms,accuracy FROM active_points WHERE uid=? ORDER BY id", arrayOf(uid)
        ).use { c ->
            var segment = 0
            while (c.moveToNext()) {
                if (isNotEmpty()) append(';')
                if (!c.isNull(2)) {
                    segment++
                    append("NaN,NaN,").append(c.getString(2)).append(';')
                }
                append(c.getDouble(0)).append(',').append(c.getDouble(1))
                if (!c.isNull(3)) append(",").append(segment).append(',').append(c.getLong(3))
                    .append(',').append(c.getFloat(4))
            }
        }
    }

    fun clearActivePoints() {
        writableDatabase.delete("active_points", null, null)
    }

    // -------------------------------------------------------------------- fuel

    fun fuels(vehicleId: Long): List<FuelRecord> {
        val out = mutableListOf<FuelRecord>()
        readableDatabase.rawQuery(
            "SELECT id,date,litres,amount,odometer_km,full_tank FROM fuel WHERE vehicle_id = ? " +
                "ORDER BY odometer_km ASC,id ASC", arrayOf(vehicleId.toString())
        ).use { c ->
            while (c.moveToNext()) out += FuelRecord(
                c.getLong(0), c.getString(1), c.getDouble(2), c.getDouble(3),
                c.getDouble(4), c.getInt(5) == 1
            )
        }
        return out
    }

    fun validateFuelEntry(vehicleId: Long, litres: Double, amount: Double, odometer: Double, date: String = "~"): String? {
        if (!litres.isFinite() || litres <= 0.0) return "Fuel quantity must be greater than zero."
        if (!amount.isFinite() || amount < 0.0) return "Enter a valid fuel amount."
        if (!odometer.isFinite() || odometer < 0.0) return "Enter a valid odometer reading."
        val records = fuels(vehicleId)
        if (records.any { it.odometerKm == odometer }) return "This odometer reading is already recorded."
        if (records.any { (it.date < date && it.odometerKm > odometer) ||
                (it.date > date && it.odometerKm < odometer) }) return "Check the refill date and odometer against adjacent receipts."
        return null
    }

    fun saveFuel(vehicleId: Long, date: String, litres: Double, amount: Double, odometer: Double, fullTank: Boolean): Long {
        return writableDatabase.insert("fuel", null, ContentValues().apply {
            put("vehicle_id", vehicleId); put("date", date); put("litres", litres)
            put("amount", amount); put("odometer_km", odometer); put("full_tank", if (fullTank) 1 else 0)
        })
    }

    fun deleteFuel(id: Long) {
        writableDatabase.delete("fuel", "id = ?", arrayOf(id.toString()))
    }

    fun totalFuelSpend(vehicleId: Long): Double =
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(amount), 0) FROM fuel WHERE vehicle_id = ?", arrayOf(vehicleId.toString())
        ).use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }
}
