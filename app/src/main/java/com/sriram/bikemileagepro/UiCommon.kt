package com.sriram.bikemileagepro

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

internal val Ink = Color(0xFF0B1A2A)
internal val Panel = Color(0xFF13283D)
internal val Panel2 = Color(0xFF1C2B40)
internal val Teal = Color(0xFF22D3EE)
internal val Muted = Color(0xFF93A8BD)
internal val White = Color(0xFFEAF2FB)
internal val Orange = Color(0xFFFFB86B)
internal val Green = Color(0xFF3DDC84)
internal val Red = Color(0xFFFF6B6B)
@OptIn(ExperimentalTextApi::class)
internal val AppFont = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(R.font.inter, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
    }
)

internal data class ScannedDevice(
    val name: String, val address: String, val rssi: Int,
    val likelyObd: Boolean, val device: BluetoothDevice, val classic: Boolean = false
)

/** Everything the UI reads from the Activity. All fields are Compose state. */
internal class UiState {
    var live by mutableStateOf(ActiveTrip())
    var elapsedMs by mutableLongStateOf(0L)
    var waitingForMovement by mutableStateOf(false)
    var gpsStopRemainingMs by mutableStateOf<Long?>(null)
    var gpsSignalMissing by mutableStateOf(false)
    var needsRecovery by mutableStateOf(false)
    var dataVersion by mutableIntStateOf(0)
    var hasLocationPermission by mutableStateOf(false)
    var locationEnabled by mutableStateOf(true)
    var rideNotificationsEnabled by mutableStateOf(true)
    var openTripsRequest by mutableIntStateOf(0)
    var showLocationDialog by mutableStateOf(false)
    var obdVehicleId by mutableStateOf<Long?>(null)
    var obdReadings by mutableStateOf(ObdReadings())
    var obdState by mutableStateOf(ObdState.DISCONNECTED)
    var obdMessage by mutableStateOf("Not connected")
    var connectedName by mutableStateOf("")
    var scanning by mutableStateOf(false)
    var scanMessage by mutableStateOf("Not scanned")
    var scanResults by mutableStateOf<List<ScannedDevice>>(emptyList())
}

internal interface AppActions {
    fun savedVehicleId(): Long
    fun saveSelectedVehicle(id: Long)
    fun readyToRide(vehicleId: Long)
    fun disableGpsDetection()
    fun keepRecording()
    fun pauseTrip()
    fun resumeTrip()
    fun stopTrip()
    fun resumeRecovered()
    fun saveRecovered()
    fun discardRecovered()
    fun scanBle()
    fun connectBle(device: ScannedDevice)
    fun pairedClassicDevices(): List<ScannedDevice>
    fun refreshObdReadings()
    fun disconnectBle()
    fun requestPermissions()
    fun openLocationSettings()
    fun openRideNotificationSettings()
    fun openAppSettings()
    fun openMap(lat: Double, lon: Double, label: String)
}

internal class Env(
    val ui: UiState,
    val actions: AppActions,
    val db: TripDatabase,
    val context: Context,
    val bump: () -> Unit
)

internal fun fmt(value: Double, decimals: Int = 1): String =
    String.format(Locale.US, "%.${decimals}f", value)

internal fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
}

@Composable
internal fun EmptyState(title: String, subtitle: String) {
    Surface(color = Panel, shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.Speed, tint = Teal, contentDescription = null, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, color = White, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun StatusChip(text: String, color: Color) {
    Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(50)) {
        Text(text, Modifier.padding(horizontal = 11.dp, vertical = 6.dp), color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun DarkField(label: String, value: String, onValue: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = Muted, fontSize = 11.sp)
        OutlinedTextField(
            value = value, onValueChange = onValue, modifier = Modifier.fillMaxWidth(),
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Teal, unfocusedBorderColor = Color(0xFF365065),
                focusedTextColor = White, unfocusedTextColor = White,
                cursorColor = Teal, focusedLabelColor = Teal,
                unfocusedContainerColor = Color(0xFF0D1C2A),
                focusedContainerColor = Color(0xFF0D1C2A)
            )
        )
    }
}

/** Offline route preview drawn on a Canvas. No map key or network needed. */
@Composable
internal fun RouteMap(
    points: List<Pair<Double, Double>>, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 190.dp,
    stops: List<RideStop> = emptyList(), selectedStop: Int? = null
) {
    Canvas(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(14.dp)).background(Color(0xFF0D1C2A))) {
        if (points.isEmpty()) return@Canvas
        val allPoints = points.filter { it.first.isFinite() } + stops.map { it.latitude to it.longitude }
        val minLat = allPoints.minOf { it.first }; val maxLat = allPoints.maxOf { it.first }
        val minLon = allPoints.minOf { it.second }; val maxLon = allPoints.maxOf { it.second }
        val lonScale = cos(Math.toRadians((minLat + maxLat) / 2.0))
        val w = max((maxLon - minLon) * lonScale, 1e-6)
        val h = max(maxLat - minLat, 1e-6)
        val pad = 18.dp.toPx()
        val scale = min((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * scale) / 2.0
        val oy = (size.height - h * scale) / 2.0
        fun pt(p: Pair<Double, Double>) = Offset(
            (ox + (p.second - minLon) * lonScale * scale).toFloat(),
            (oy + (maxLat - p.first) * scale).toFloat()
        )
        if (points.size > 1) {
            val path = Path()
            points.forEachIndexed { i, p ->
                if (p.first.isNaN()) return@forEachIndexed
                val o = pt(p)
                if (i == 0 || points[i - 1].first.isNaN()) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            drawPath(path, Teal, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawCircle(Green, radius = 7.dp.toPx(), center = pt(points.first()))
        drawCircle(Orange, radius = 7.dp.toPx(), center = pt(points.last()))
        if (stops.isNotEmpty()) {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = AccentInk.toArgb()
                textAlign = android.graphics.Paint.Align.CENTER
                textSize = 11.sp.toPx()
            }
            stops.forEachIndexed { index, stop ->
                val offset = pt(stop.latitude to stop.longitude)
                drawCircle(if (index == selectedStop) Teal else White, radius = 10.dp.toPx(), center = offset)
                drawContext.canvas.nativeCanvas.drawText(
                    "${index + 1}", offset.x, offset.y - (paint.ascent() + paint.descent()) / 2f, paint
                )
            }
        }
    }
}
