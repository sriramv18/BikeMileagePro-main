package com.sriram.bikemileagepro

import android.content.Context

internal data class VehicleDetails(val tankLitres: Double?, val nextServiceKm: Double?)

internal fun vehicleDetails(context: Context, id: Long): VehicleDetails {
    val preferences = context.getSharedPreferences("vehicle_details", Context.MODE_PRIVATE)
    return VehicleDetails(
        preferences.getString("${id}_tank_litres", null)?.toDoubleOrNull(),
        preferences.getString("${id}_next_service_km", null)?.toDoubleOrNull()
    )
}

internal fun saveVehicleDetails(context: Context, id: Long, details: VehicleDetails) {
    context.getSharedPreferences("vehicle_details", Context.MODE_PRIVATE).edit()
        .putString("${id}_tank_litres", details.tankLitres?.toString())
        .putString("${id}_next_service_km", details.nextServiceKm?.toString())
        .apply()
}
