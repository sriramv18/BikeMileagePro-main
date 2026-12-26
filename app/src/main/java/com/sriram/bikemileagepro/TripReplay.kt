package com.sriram.bikemileagepro

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource

private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

private fun replayStyle(online: Boolean, dark: Boolean): String {
    val streets = if (!online) "" else """
        "streets":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
        "tileSize":256,"maxzoom":19,"attribution":"© OpenStreetMap contributors"},"""
    val layer = if (!online) "" else """
        {"id":"roads","source":"streets","type":"raster","paint":{
        "raster-opacity":${if (dark) 0.55 else 1.0},"raster-saturation":-0.35}},"""
    val data = listOf("route","trail","stops","selected","start","end","cursor").joinToString(",") {
        """"$it":{"type":"geojson","data":$EMPTY}"""
    }
    fun dot(id: String, color: String, radius: Int) =
        """{"id":"$id","type":"circle","source":"$id","paint":{"circle-color":"$color",
        "circle-radius":$radius,"circle-stroke-color":"#ffffff","circle-stroke-width":2}}"""
    return """{"version":8,"sources":{$streets$data},"layers":[
        {"id":"ground","type":"background","paint":{"background-color":"${if (dark) "#092333" else "#E4F4EF"}"}},
        $layer
        {"id":"route","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},
         "paint":{"line-color":"#2864DD","line-width":5}},
        {"id":"trail","type":"line","source":"trail","layout":{"line-cap":"round","line-join":"round"},
         "paint":{"line-color":"${if (dark) "#11F2CB" else "#008363"}","line-width":6}},
        ${dot("stops","#DC941E",5)},${dot("selected","#B74C00",10)},
        ${dot("start","#007E63",8)},${dot("end","#EF662A",8)},${dot("cursor","#1140BE",10)}
    ]}"""
}

private fun Style.data(id: String, geometry: String?) {
    getSourceAs<GeoJsonSource>(id)?.setGeoJson(
        geometry?.let { """{"type":"Feature","properties":{},"geometry":$it}""" } ?: EMPTY
    )
}

private fun point(lat: Double, lon: Double) = """{"type":"Point","coordinates":[$lon,$lat]}"""

private fun MapLibreMap.lookAt(target: LatLng, tilt: Double, zoom: Double) {
    moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder()
        .target(target).tilt(tilt).zoom(zoom).bearing(0.0).build()))
}

@Composable
internal fun SavedTripMap(
    route: List<Pair<Double, Double>>, online: Boolean, stops: List<RideStop>,
    selected: Int?, start: String, end: String, modifier: Modifier
) {
    val geometry = remember(route) {
        ReplayGeometry(DoubleArray(route.size) { route[it].first }, DoubleArray(route.size) { route[it].second })
    }
    val track = geometry.track
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val dark = darkAppearance
    val uri = LocalUriHandler.current
    var failed by remember(geometry, online) { mutableStateOf(false) }
    if (failed || track.count < 2 || track.total <= 0) {
        TripMap(route, online, modifier = modifier, stops = stops, selectedStop = selected)
        return
    }
    val view = remember(context, owner, geometry, online, dark) {
        try {
            MapLibre.getInstance(context.applicationContext)
            MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)
                .camera(CameraPosition.Builder().target(LatLng(geometry.lat[0], geometry.lon[0])).zoom(12.0).build())).apply {
                onCreate(null)
                contentDescription = "Recorded trip map"
            }
        } catch (_: LinkageError) { null } catch (_: RuntimeException) { null }
    }
    if (view == null) {
        TripMap(route, online, modifier = modifier, stops = stops, selectedStop = selected)
        return
    }
    var map by remember(view) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(view) { mutableStateOf<Style?>(null) }
    var active by remember(view) { mutableStateOf(false) }
    var tilted by remember(geometry) { mutableStateOf(false) }
    var playing by remember(geometry) { mutableStateOf(false) }
    var speed by remember(geometry) { mutableIntStateOf(1) }
    var progress by remember(geometry) { mutableDoubleStateOf(0.0) }
    var reset by remember(view) { mutableIntStateOf(0) }
    val tilt = if (tilted) 50.0 else 0.0
    val bounds = remember(geometry) {
        LatLngBounds.Builder().apply {
            for (i in 0 until track.count) include(LatLng(geometry.lat[i], geometry.lon[i]))
        }.build()
    }
    DisposableEffect(view) {
        var disposed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> { view.onResume(); active = true }
                Lifecycle.Event.ON_PAUSE -> { active = false; view.onPause() }
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        view.getMapAsync { ready ->
            if (!disposed) {
                ready.uiSettings.setTiltGesturesEnabled(false)
                ready.uiSettings.setAttributionEnabled(false)
                ready.uiSettings.setLogoEnabled(false)
                ready.setStyle(Style.Builder().fromJson(replayStyle(online, dark))) { loaded ->
                    if (!disposed) {
                        map = ready
                        style = loaded
                    }
                }
            }
        }
        onDispose {
            disposed = true
            owner.lifecycle.removeObserver(observer)
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(view, style, active) {
        if (style == null && active) {
            delay(12000)
            if (style == null) failed = true
        }
    }
    LaunchedEffect(style, stops) {
        val s = style ?: return@LaunchedEffect
        s.data("route", geometry.lines(1.0, false))
        s.data("start", point(geometry.lat.first(), geometry.lon.first()))
        s.data("end", point(geometry.lat.last(), geometry.lon.last()))
        val coords = stops.filter { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
            .joinToString(",") { "[${it.longitude},${it.latitude}]" }
        s.data("stops", if (coords.isEmpty()) null else """{"type":"MultiPoint","coordinates":[$coords]}""")
    }
    LaunchedEffect(selected) {
        if (selected != null) { playing = false; progress = 0.0 }
    }
    LaunchedEffect(style, selected, tilt, reset, active, progress >= 1.0, playing) {
        val m = map ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        while (view.width == 0 || view.height == 0) withFrameNanos { }
        val stop = selected?.let { stops.getOrNull(it) }?.takeIf {
            it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
        }
        style?.data("selected", stop?.let { point(it.latitude, it.longitude) })
        if (!playing && progress == 0.0 && stop != null) {
            m.lookAt(LatLng(stop.latitude, stop.longitude), tilt, 16.0)
        } else if (progress == 0.0 || progress >= 1.0) {
            val pad = (minOf(view.width, view.height) * .18).toInt()
            val fit = m.getCameraForLatLngBounds(bounds, intArrayOf(pad,pad,pad,pad), 0.0, tilt)
            if (fit != null) m.moveCamera(CameraUpdateFactory.newCameraPosition(fit))
        }
    }
    LaunchedEffect(style, playing, speed, active, tilt, reset) {
        val s = style ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        if (progress == 0.0 && !playing) {
            s.data("cursor", null)
            s.data("trail", null)
            return@LaunchedEffect
        }
        val zoom = (16.0 - kotlin.math.log2((track.total / 3000.0).coerceAtLeast(1.0))).coerceIn(8.0,16.0)
        var last = withFrameNanos { it }
        var trailAt = -1.0
        do {
            val pos = geometry.position(progress)
            s.data("cursor", if (progress >= 1.0) null else point(pos[0], pos[1]))
            if (progress - trailAt >= .005 || progress >= 1.0) {
                s.data("trail", geometry.lines(progress, progress < 1.0))
                trailAt = progress
            }
            if (progress >= 1.0) { playing = false; break }
            m.lookAt(LatLng(pos[0],pos[1]), tilt, zoom)
            if (!playing) break
            delay(32)
            val now = withFrameNanos { it }
            progress = (progress + (now-last).coerceIn(0L,200_000_000L)*speed / 32_000_000_000.0).coerceAtMost(1.0)
            last = now
        } while (true)
    }

    Box(modifier) {
        AndroidView(factory = { view }, modifier = Modifier.matchParentSize())
        if (style == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Teal)
        Surface(Modifier.align(Alignment.TopCenter).padding(6.dp), color = Ink.copy(alpha = .93f),
            shape = RoundedCornerShape(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text("Start · $start", Modifier.weight(1f), color = White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("End · $end", Modifier.weight(1f), color = White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(if (online) "© OpenStreetMap contributors" else "Offline route",
            Modifier.align(Alignment.BottomStart).background(Ink).clickable(enabled = online) {
                uri.openUri("https://www.openstreetmap.org/copyright")
            }.padding(5.dp), color = White, fontSize = 11.sp)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        listOf(false,true).forEach { mode ->
            FilterChip(selected = tilted == mode, onClick = { tilted = mode },
                label = { Text(if (mode) "3D" else "2D") })
            Spacer(Modifier.width(5.dp))
        }
        TextButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp), enabled = style != null, onClick = {
            if (progress >= 1.0) progress = 0.0
            playing = !playing
        }) { Text(if (playing) "Pause" else if (progress > 0 && progress < 1) "Play" else "Replay") }
        TextButton(modifier = Modifier.width(54.dp), contentPadding = PaddingValues(0.dp), onClick = { speed = when (speed) { 1 -> 2; 2 -> 5; 5 -> 10; else -> 1 } }) { Text("$speed×") }
        TextButton(modifier = Modifier.width(56.dp), contentPadding = PaddingValues(0.dp), onClick = { playing = false; progress = 0.0; reset++ }) { Text("Reset") }
    }
}
