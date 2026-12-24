package com.sriram.bikemileagepro

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

internal fun ChartMetric.chartValue(value: Double): String {
    val decimals = when (this) {
        ChartMetric.MILEAGE -> 1
        ChartMetric.DISTANCE -> 2
        ChartMetric.SPEND -> if (value % 1.0 == 0.0) 0 else 2
        ChartMetric.TRIPS -> 0
    }
    val number = NumberFormat.getNumberInstance().apply {
        minimumFractionDigits = decimals
        maximumFractionDigits = decimals
    }.format(value)
    return when (this) {
        ChartMetric.SPEND -> "₹$number"
        ChartMetric.TRIPS -> if (value == 1.0) "$number ride" else "$number rides"
        else -> "$number $unit"
    }
}

@Composable
internal fun DashboardChart(
    buckets: List<ChartBucket>, metric: ChartMetric, display: ChartDisplay, color: Color, compact: Boolean = false
) {
    var selected by remember(buckets) { mutableIntStateOf(buckets.lastIndex) }
    val peak = buckets.maxOf { it.value }
    val rawStep = (peak / 4).coerceAtLeast(0.01)
    val magnitude = 10.0.pow(floor(log10(rawStep)))
    val step = (listOf(1, 2, 5, 10).firstOrNull { it * magnitude >= rawStep } ?: 10) * magnitude
    val tick = if (metric == ChartMetric.TRIPS) step.coerceAtLeast(1.0) else step
    val tickCount = ceil(peak / tick).toInt().coerceAtLeast(1)
    val upper = tick * tickCount
    fun axisLabel(value: Double): String {
        val compact = when {
            value >= 1_000_000 -> "${fmt(value / 1_000_000, 1).removeSuffix(".0")}m"
            value >= 1000 -> "${fmt(value / 1000, 1).removeSuffix(".0")}k"
            else -> fmt(value, if (tick < 0.1) 2 else if (tick < 1) 1 else 0)
        }
        return if (metric == ChartMetric.SPEND) "₹$compact" else compact
    }
    val labels = remember(buckets) {
        buckets.map { bucket ->
            val raw = bucket.label
            val month = raw.substringBefore('-').toIntOrNull()
            val day = raw.substringAfter('-', "").toIntOrNull()
            if (raw.length == 5 && month != null && month in 1..12 && day != null && day in 1..31) {
                "${Month.of(month).getDisplayName(TextStyle.SHORT, Locale.getDefault())} $day"
            } else raw
        }
    }
    val axisLabels = (0..tickCount).map { axisLabel(it * tick) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(if (compact) 142.dp else 216.dp)
                .background(Ink.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                .pointerInput(buckets) {
                    detectTapGestures {
                        val left = 47.dp.toPx()
                        val width = (size.width - left - 8.dp.toPx()).coerceAtLeast(1f)
                        selected = (((it.x - left) / width) * buckets.size).toInt().coerceIn(buckets.indices)
                    }
                }.semantics {
                    contentDescription = buckets.mapIndexed { index, bucket -> "${labels[index]}: ${metric.chartValue(bucket.value)}" }.joinToString(". ")
                }
        ) {
            val left = 47.dp.toPx()
            val right = (size.width - 8.dp.toPx()).coerceAtLeast(left)
            val top = 20.dp.toPx()
            val bottom = size.height - 29.dp.toPx()
            val slot = (right - left) / buckets.size
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 10.sp.toPx()
                textAlign = Paint.Align.RIGHT
            }
            val canvas = drawContext.canvas.nativeCanvas
            for (index in 0..tickCount) {
                val y = bottom - (bottom - top) * index / tickCount
                drawLine(Muted.copy(alpha = if (index == 0) 0.65f else 0.30f), Offset(left, y), Offset(right, y), 1.dp.toPx())
                paint.color = Muted.toArgb()
                canvas.drawText(axisLabels[index], left - 5.dp.toPx(), y + paint.textSize / 3, paint)
            }
            val points = buckets.mapIndexed { index, bucket ->
                Offset(left + slot * (index + 0.5f), bottom - (bucket.value / upper * (bottom - top)).toFloat())
            }
            if (display == ChartDisplay.LINE) {
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                val area = Path().apply {
                    moveTo(points.first().x, bottom)
                    points.forEach { lineTo(it.x, it.y) }
                    lineTo(points.last().x, bottom)
                    close()
                }
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.32f), color.copy(alpha = 0.02f)), startY = top, endY = bottom))
                drawPath(path, color, style = Stroke(width = 2.5.dp.toPx()))
                points.forEachIndexed { index, point -> drawCircle(color, if (index == selected) 5.dp.toPx() else 3.dp.toPx(), point) }
            } else {
                val width = minOf(36.dp.toPx(), slot * 0.58f)
                points.forEachIndexed { index, point ->
                    if (buckets[index].value > 0) {
                        val height = (bottom - point.y).coerceAtLeast(2.dp.toPx())
                        drawRoundRect(Brush.verticalGradient(listOf(color, color.copy(alpha = 0.35f)), startY = bottom - height, endY = bottom),
                            Offset(point.x - width / 2, bottom - height), Size(width, height),
                            CornerRadius(3.dp.toPx()))
                    }
                }
            }
            paint.textAlign = Paint.Align.CENTER
            val labelStep = (labels.size * 38.dp.toPx() / (right - left).coerceAtLeast(1f)).roundToInt().coerceAtLeast(1)
            points.forEachIndexed { index, point ->
                if (index % labelStep == 0 || index == labels.lastIndex && labels.lastIndex % labelStep != 1) {
                    paint.color = (if (index == selected) White else Muted).toArgb()
                    canvas.drawText(labels[index], point.x, bottom + 18.dp.toPx(), paint)
                }
                if (buckets.size <= 3) {
                    paint.color = White.toArgb()
                    canvas.drawText(metric.chartValue(buckets[index].value), point.x, point.y - 7.dp.toPx(), paint)
                }
            }
        }
        CardLabel("${labels[selected]} · ${metric.chartValue(buckets[selected].value)}")
        buckets[selected].detail?.let { CardLabel(it) }
    }
}
