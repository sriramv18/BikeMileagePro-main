package com.sriram.bikemileagepro

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

@Composable
internal fun TripReplay(track: ReplayTrack, modifier: Modifier) {
    var playing by remember(track) { mutableStateOf(true) }
    var progress by remember(track) { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, track) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (progress < 1f) {
            val now = withFrameNanos { it }
            progress = (progress + (now - last).coerceIn(0L, 100_000_000L) / 16_000_000_000f).coerceAtMost(1f)
            last = now
        }
        playing = false
    }
    val accent = Color(0xFF48F2C5)
    Box(modifier.background(Color(0xFF092333))) {
        Canvas(Modifier.fillMaxSize().padding(bottom = 46.dp, top = 22.dp)) {
            if (size.minDimension <= 0f) return@Canvas
            val time = progress
            val fraction = ((time - .06f) / .82f).coerceIn(0f, 1f)
            val metres = fraction * track.total
            val next = track.next(metres)
            val j = next - 1
            val k = min(next, track.count - 1)
            val mix = if (j == k) 0.0 else (metres - track.distance[j]) / (track.distance[k] - track.distance[j])
            val east = track.x[j] + mix * (track.x[k] - track.x[j])
            val south = track.y[j] + mix * (track.y[k] - track.y[j])
            val fade = min(time / .12f, (1f - time) / .12f).coerceIn(0f, 1f)
            val follow = fade * fade * (3 - 2 * fade)
            val scale = min(size.width * .69 / track.width, size.height * .96 / track.height) * (1 + follow * 1.7)
            // Perspective camera over a ground plane, with a raised highlighted path.
            fun project(x: Double, y: Double, lift: Float = 0f): Offset {
                val depth = (y - south * follow) * scale
                val perspective = 1 / (1 - depth / (size.height * 2.6)).coerceAtLeast(.26)
                return Offset(center.x + ((x - east * follow) * scale * perspective).toFloat(),
                    center.y + ((depth * .59 - lift) * perspective).toFloat())
            }
            val grid = Color(0xFF183B4B)
            val unit = size.width / scale / 9
            for (i in -24..24) {
                drawLine(grid, project(i*unit, -25*unit), project(i*unit, 25*unit), 1.dp.toPx())
                drawLine(grid, project(-25*unit, i*unit), project(25*unit, i*unit), 1.dp.toPx())
            }
            val lift = 5.dp.toPx()
            val base = Path()
            val trail = Path()
            for (i in 0 until track.count) {
                val pt = project(track.x[i], track.y[i])
                if (track.connected[i]) base.lineTo(pt.x, pt.y) else base.moveTo(pt.x, pt.y)
                if (i <= j) {
                    val raised = project(track.x[i], track.y[i], lift)
                    if (track.connected[i]) trail.lineTo(raised.x, raised.y) else trail.moveTo(raised.x, raised.y)
                }
            }
            val marker = project(east, south, lift)
            trail.lineTo(marker.x, marker.y)
            fun stroke(w: Float) = Stroke(width = w.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(base, Color(0xFF496579), style = stroke(5f))
            drawPath(trail, Color(0xFF07534D), style = stroke(10f))
            drawPath(trail, accent, style = stroke(5f))
            for (i in intArrayOf(0, track.count-1)) {
                val pin = project(track.x[i], track.y[i], lift)
                drawCircle(Color.White, 7.dp.toPx(), pin)
                drawCircle(if (i == 0) accent else Color(0xFFFFB862), 5.dp.toPx(), pin)
            }
            drawCircle(accent.copy(alpha = .24f), 17.dp.toPx(), marker)
            drawCircle(Color.White, 10.dp.toPx(), marker)
            drawCircle(if (fraction == 1f) Color(0xFFFFB862) else Color(0xFF1868E7), 7.dp.toPx(), marker)
        }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xDD071C27)),
            verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                progress < .06f -> "Start"
                progress >= .88f -> "Finish"
                else -> "Route  " + ((progress - .06f) * 100 / .82f).toInt() + "%"
            }, Modifier.weight(1f).padding(start = 16.dp), color = Color.White, fontSize = 14.sp)
            TextButton(onClick = {
                if (progress >= 1f) progress = 0f
                playing = !playing
            }) { Text(if (playing) "Pause" else if (progress >= 1f) "Replay" else "Play", color = accent) }
        }
    }
}
