package com.sriram.bikemileagepro

import android.content.Context
import android.net.Uri
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** One queue orders writes, snapshots and deletion. No positions or vehicle IDs in the CSV. */
internal object GpsLog {
    private val writer = Executors.newSingleThreadExecutor()

    private fun enqueue(action: () -> Unit) {
        writer.execute {
            runCatching(action).onFailure { android.util.Log.w("RideGPS", "GPS log error", it) }
        }
    }

    fun append(context: Context, uid: String, vararg fields: Any?) {
        val app = context.applicationContext
        enqueue { TripCsv(app.noBackupFilesDir, uid).append(*fields) }
    }

    fun delete(context: Context, uid: String) {
        val app = context.applicationContext
        if (uid.isNotBlank()) enqueue { TripCsv(app.noBackupFilesDir, uid).delete() }
    }

    // Call from Dispatchers.IO. Wait for the trip's last row before opening its file.
    fun available(context: Context, uid: String): Boolean = runCatching {
        writer.submit(Callable { TripCsv(context.noBackupFilesDir, uid).available() }).get()
    }.getOrDefault(false)

    fun export(context: Context, uid: String, uri: Uri) {
        writer.submit(Callable { TripCsv(context.noBackupFilesDir, uid).open() }).get().use { input ->
            checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { input.copyTo(it) }
        }
    }
}
