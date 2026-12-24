package com.sriram.bikemileagepro

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Foreground Trips screen only. No trip, disk writes or service before Ready to Ride. */
@SuppressLint("MissingPermission")
@Composable
internal fun rememberGpsWarmup(idle: Boolean, enabled: Boolean): Boolean {
    val context = LocalContext.current
    var active by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(!idle) }
    LaunchedEffect(idle) { if (!idle) finished = true }
    if (idle && enabled && !finished) {
        LifecycleResumeEffect(context) {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val handler = Handler(Looper.getMainLooper())
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    // Android's GPS provider retains the fix for the service's preview.
                    if (location.hasAccuracy() && location.accuracy in 0f..20f &&
                        android.os.SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos in 0L..3_000_000_000L)
                        finished = true
                }
                override fun onProviderDisabled(provider: String) { finished = true }
                override fun onProviderEnabled(provider: String) = Unit
                @Deprecated("Deprecated in Android")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
            val timeout = Runnable { finished = true }
            active = runCatching {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
                handler.postDelayed(timeout, 30_000L)
            }.isSuccess
            onPauseOrDispose {
                handler.removeCallbacks(timeout)
                runCatching { manager.removeUpdates(listener) }
                active = false
            }
        }
    }
    return active && idle && !finished
}
