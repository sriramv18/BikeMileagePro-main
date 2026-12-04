package com.sriram.bikemileagepro

data class ObdReadings(
    val odometerKm: Double? = null,
    val fuelLevelPercent: Double? = null,
    val fuelRateLitresPerHour: Double? = null
)

internal fun obdValue(reply: String, responsePid: String, digits: Int): Long? =
    reply.lineSequence().firstNotNullOfOrNull { line ->
        val compact = line.filterNot(Char::isWhitespace).uppercase()
        val payload = compact.substringAfter(responsePid, "").take(digits)
        payload.takeIf { it.length == digits && it.all { digit -> digit in "0123456789ABCDEF" } }
            ?.toLongOrNull(16)
    }
