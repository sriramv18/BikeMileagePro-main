package com.sriram.bikemileagepro

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

internal const val ONLINE_TRIP_MAP = "online_trip_map"

internal fun tripVehicleKind(env: Env, id: Long, name: String): String =
    env.context.getSharedPreferences("garage", Context.MODE_PRIVATE)
        .getString("type_$id", null) ?: inferKind(name)

@Composable
internal fun rememberHasInternet(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    return produceState(initialValue = manager?.hasValidatedNetwork() == true, key1 = manager) {
        if (manager == null) return@produceState
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }

            override fun onLost(network: Network) {
                value = false
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        value = manager.hasValidatedNetwork()
        awaitDispose { manager.unregisterNetworkCallback(callback) }
    }.value
}

private fun ConnectivityManager.hasValidatedNetwork(): Boolean =
    getNetworkCapabilities(activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true


internal data class MarkerVehicle(val type: String, val paint: androidx.compose.ui.graphics.Color?)

internal fun markerVehicle(env: Env, vehicle: Vehicle?): MarkerVehicle =
    if (vehicle == null) MarkerVehicle("Vehicle", null)
    else MarkerVehicle(tripVehicleKind(env, vehicle.id, vehicle.name), garagePaint(vehicle.variant))
