package com.sriram.bikemileagepro

import android.content.Context
import android.location.Geocoder
import java.util.Locale
import kotlin.math.roundToInt

/** Compact text encoding for a route: "lat,lon;lat,lon;..." */
object RouteCodec {
    fun sample(points: List<Pair<Double, Double>>, maxPoints: Int = 400): List<Pair<Double, Double>> {
        if (maxPoints <= 0 || points.isEmpty()) return emptyList()
        if (points.size <= maxPoints) return points
        if (maxPoints == 1) return listOf(points.first())
        return List(maxPoints) { index ->
            points[(index * (points.size - 1).toDouble() / (maxPoints - 1)).roundToInt()]
        }
    }

    fun encode(points: List<Pair<Double, Double>>, maxPoints: Int = 400): String =
        sample(points, maxPoints).joinToString(";") { (lat, lon) ->
            String.format(Locale.US, "%.5f,%.5f", lat, lon)
        }

    fun decode(text: String): List<Pair<Double, Double>> {
        if (text.isBlank()) return emptyList()
        return text.split(';').mapNotNull { part ->
            val xy = part.split(',')
            val lat = xy.getOrNull(0)?.toDoubleOrNull()
            val lon = xy.getOrNull(1)?.toDoubleOrNull()
            if (lat != null && lon != null) lat to lon else null
        }
    }
}

object GeoNames {
    fun coords(lat: Double?, lon: Double?): String =
        if (lat == null || lon == null) "Unknown" else String.format(Locale.US, "%.4f, %.4f", lat, lon)

    /** Blocking; call from a background thread. Returns null when no geocoder/network/result. */
    @Suppress("DEPRECATION")
    fun reverse(context: Context, lat: Double, lon: Double, streetDetail: Boolean = false): String? = try {
        if (!Geocoder.isPresent()) null else {
            val a = Geocoder(context, Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull()
            a?.let {
                val area = it.subLocality ?: it.locality
                val feature = it.featureName?.takeIf { name ->
                    name.isNotBlank() && name.any(Char::isLetter) &&
                        !name.equals(area, ignoreCase = true)
                }
                val parts = if (streetDetail) {
                    listOfNotNull(it.thoroughfare ?: feature, area)
                } else listOfNotNull(it.subLocality ?: it.thoroughfare ?: it.featureName, it.locality)
                parts.filter { part -> part.isNotBlank() }.distinctBy { part -> part.lowercase() }.joinToString(", ")
            }?.takeIf { it.isNotBlank() }
        }
    } catch (_: Exception) {
        null
    }
}
