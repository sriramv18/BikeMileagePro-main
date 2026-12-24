package com.sriram.bikemileagepro

import android.content.Context
import android.location.Location
import android.net.Uri
import java.io.File
import java.util.concurrent.Executors

/** Device-local rolling diagnostics. Coordinates and vehicle identifiers are omitted. */
internal object GpsLog {
    private val writer = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private const val HEADER = "received_ms,event,fix_ms,accuracy_m,speed_mps,delta_ms,net_m,satellites_used\n"

    fun write(context: Context, event: String, fix: Location?, dt: Long?, net: Double?, used: Int) {
        val app = context.applicationContext
        val row = listOf(System.currentTimeMillis(), event, fix?.time,
            fix?.takeIf { it.hasAccuracy() }?.accuracy, fix?.takeIf { it.hasSpeed() }?.speed,
            dt, net, used.takeIf { it >= 0 }).joinToString(",") { it?.toString().orEmpty() }
        writer.execute {
            runCatching {
                synchronized(lock) {
                    val file = File(app.noBackupFilesDir, "gps.csv")
                    if (file.length() >= 512 * 1024) {
                        val older = File(app.noBackupFilesDir, "gps-old.csv")
                        older.delete()
                        if (!file.renameTo(older)) file.writeText("")
                    }
                    file.appendText(row + "\n")
                }
            }.onFailure { android.util.Log.w("RideGPS", "Cannot write diagnostics", it) }
        }
    }

    fun export(context: Context, uri: Uri) {
        val snapshot = synchronized(lock) {
            listOf("gps-old.csv", "gps.csv").joinToString("") {
                val file = File(context.noBackupFilesDir, it)
                if (file.exists()) file.readText() else ""
            }
        }
        checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use {
            it.write(HEADER)
            it.write(snapshot)
        }
    }
}
