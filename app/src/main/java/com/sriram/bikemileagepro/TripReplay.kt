package com.sriram.bikemileagepro

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.PropertyFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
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

@Composable
private fun vehicleBadge(kind: String): android.graphics.Bitmap {
    val painter = rememberVectorPainter(garageIcon(kind))
    val pixels = LocalDensity.current
    return remember(kind, pixels) {
        val side = with(pixels) { 38.dp.roundToPx() }
        val image = ImageBitmap(side, side)
        CanvasDrawScope().draw(pixels, LayoutDirection.Ltr, Canvas(image), Size(side.toFloat(), side.toFloat())) {
            drawCircle(Color.White)
            drawCircle(Color(0xFF006955), radius = side * .44f)
            inset(side * .2f) {
                with(painter) { draw(size, colorFilter = ColorFilter.tint(Color.White)) }
            }
        }
        image.asAndroidBitmap().apply { this.density = (pixels.density * 160).toInt() }
    }
}

// Each sheet has eight columns of 100 px renders, clockwise from north.
@Composable
private fun vehicleFrames(kind: MarkerVehicle): List<android.graphics.Bitmap> {
    val resource = when (kind.type) {
        "Motorcycle" -> R.drawable.route_motorcycle
        "Car" -> R.drawable.route_car
        else -> return listOf(vehicleBadge(kind.type))
    }
    val resources = LocalContext.current.resources
    return remember(kind, resources) {
        val sheet = android.graphics.BitmapFactory.decodeResource(resources, resource)
        val tint = kind.paint
        val pixels = IntArray(10000)
        List(32) { frame ->
            sheet.getPixels(pixels, 0, 100, (frame % 8) * 100, (frame / 8) * 100, 100, 100)
            // Only the red bodywork is painted. Preserve the glass, tyres and white edge.
            if (tint != null) for (index in pixels.indices) {
                val pixel = pixels[index]
                val r = android.graphics.Color.red(pixel)
                val g = android.graphics.Color.green(pixel)
                val b = android.graphics.Color.blue(pixel)
                if (r > 80 && r > 2 * maxOf(g, b)) {
                    val shade = r / 210f
                    pixels[index] = android.graphics.Color.argb(android.graphics.Color.alpha(pixel),
                        (tint.red * shade * 255).toInt().coerceIn(0,255),
                        (tint.green * shade * 255).toInt().coerceIn(0,255),
                        (tint.blue * shade * 255).toInt().coerceIn(0,255))
                }
            }
            android.graphics.Bitmap.createBitmap(pixels, 100, 100, android.graphics.Bitmap.Config.ARGB_8888)
                .apply { density = 320 }
        }.also { sheet.recycle() }
    }
}

private fun Style.vehicleAt(lat: Double, lon: Double, heading: Double, frames: Int) {
    val turn = if (frames == 1) 0.0 else heading
    val step = 360.0 / frames
    val index = (turn / step + .5).toInt()
    val properties = """{"image":"garage-${index % frames}","angle":${turn - index * step}}"""
    getSourceAs<GeoJsonSource>("motorpulse-cursor")?.setGeoJson(
        """{"type":"Feature","properties":$properties,"geometry":${point(lat, lon)}}"""
    )
}

private fun Style.motorLayers(dark: Boolean, frames: List<android.graphics.Bitmap>) {
    fun source(key: String): String {
        val name = "motorpulse-$key"
        addSource(GeoJsonSource(name))
        return name
    }
    fun line(key: String, tint: String, width: Float) {
        val id = source(key)
        addLayer(LineLayer(id, id).withProperties(PropertyFactory.lineWidth(width),
            PropertyFactory.lineColor(tint), PropertyFactory.lineJoin("round"), PropertyFactory.lineCap("round")))
    }
    fun pin(key: String, tint: String, radius: Float) {
        val id = source(key)
        addLayer(CircleLayer(id, id).withProperties(PropertyFactory.circleColor(tint),
            PropertyFactory.circleRadius(radius), PropertyFactory.circleStrokeWidth(2f),
            PropertyFactory.circleStrokeColor("#FFFFFF")))
    }
    line("route", "#2864DD", 5f)
    line("trail", if (dark) "#11F2CB" else "#008363", 6f)
    pin("stops", "#DC941E", 5f)
    pin("selected", "#B74C00", 10f)
    pin("start", "#007E63", 8f)
    pin("end", "#EF662A", 8f)
    val cursor = source("cursor")
    frames.forEachIndexed { i, bitmap -> addImage("garage-$i", bitmap) }
    addLayer(SymbolLayer(cursor, cursor).withProperties(PropertyFactory.iconImage(Expression.get("image")),
        PropertyFactory.iconRotate(Expression.get("angle")),
        PropertyFactory.iconRotationAlignment(if (frames.size > 1) "map" else "viewport"),
        PropertyFactory.iconPitchAlignment("viewport"),
        PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true)))
}

private fun Style.data(id: String, geometry: String?) {
    getSourceAs<GeoJsonSource>("motorpulse-$id")?.setGeoJson(
        geometry?.let { """{"type":"Feature","properties":{},"geometry":$it}""" } ?: """{"type":"FeatureCollection","features":[]}"""
    )
}

private fun point(lat: Double, lon: Double) = """{"type":"Point","coordinates":[$lon,$lat]}"""

private fun MapLibreMap.lookAt(target: LatLng, tilt: Double, zoom: Double) {
    moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder()
        .target(target).tilt(tilt).zoom(zoom).bearing(0.0).build()))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripMap(
    route: List<Pair<Double, Double>>, online: Boolean, stops: List<RideStop> = emptyList(),
    selectedStop: Int? = null, start: String = "", end: String = "", modifier: Modifier,
    kind: MarkerVehicle, live: Boolean = false
) {
    val selected = selectedStop
    val geometry = remember(route) {
        ReplayGeometry(DoubleArray(route.size) { route[it].first }, DoubleArray(route.size) { route[it].second })
    }
    val track = geometry.track
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val dark = darkAppearance
    val uri = LocalUriHandler.current
    if (track.count == 0) {
        Box(modifier.background(Ink), contentAlignment = Alignment.Center) {
            if (live) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Teal)
                Text("Finding your location…", color = White)
            } else CardLabel("No route was recorded for this trip.")
        }
        return
    }
    val frames = vehicleFrames(kind)
    val available = online && rememberHasInternet()
    var unavailable by remember(available, dark) { mutableStateOf(false) }
    val streets = available && !unavailable
    val view = remember(context, owner, streets, dark, kind) {
        try {
            MapLibre.getInstance(context.applicationContext)
            MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)
                .camera(CameraPosition.Builder().target(LatLng(geometry.lat[0], geometry.lon[0])).zoom(12.0).build())).apply {
                onCreate(null)
                contentDescription = "${kind.type} · " + if (live) "Live trip map" else "Recorded trip map"
            }
        } catch (_: LinkageError) { null } catch (_: RuntimeException) { null }
    }
    if (view == null) {
        RouteMap(route, height = 190.dp, modifier = modifier, stops = stops, selectedStop = selected)
        return
    }
    var map by remember(view) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(view) { mutableStateOf<Style?>(null) }
    var active by remember(view) { mutableStateOf(false) }
    var tilted by remember(geometry) { mutableStateOf(false) }
    var playing by remember(geometry) { mutableStateOf(false) }
    var speed by remember(geometry) { mutableIntStateOf(1) }
    var progress by remember(geometry) { mutableDoubleStateOf(0.0) }
    val complete by remember(geometry) { derivedStateOf { progress >= 1.0 } }
    var frameIndex by remember(view) { mutableIntStateOf(-1) }
    var rotation by remember(view) { mutableFloatStateOf(0f) }
    var reset by remember(view) { mutableIntStateOf(0) }
    val tilt = if (tilted) 50.0 else 0.0
    val bounds = remember(geometry) {
        if (live || track.total <= 0) null else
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
                val builder = if (streets) {
                    Style.Builder().fromUri("https://tiles.openfreemap.org/styles/" + if (dark) "dark" else "liberty")
                } else {
                    val color = if (dark) "#092333" else "#E4F4EF"
                    Style.Builder().fromJson("""{"version":8,"sources":{},"layers":[{"id":"ground","type":"background","paint":{"background-color":"$color"}}]}""")
                }
                ready.setStyle(builder) { loaded ->
                    if (!disposed) {
                        loaded.motorLayers(dark, frames)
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
            if (style == null) unavailable = true
        }
    }
    LaunchedEffect(style, stops, geometry) {
        val s = style ?: return@LaunchedEffect
        s.data("route", if (track.total > 0) geometry.lines(1.0, false) else null)
        s.data("start", point(geometry.lat.first(), geometry.lon.first()))
        if (live) s.vehicleAt(geometry.lat.last(), geometry.lon.last(), geometry.heading(1.0), frames.size)
        else s.data("end", point(geometry.lat.last(), geometry.lon.last()))
        val coords = stops.filter { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
            .joinToString(",") { "[${it.longitude},${it.latitude}]" }
        s.data("stops", if (coords.isEmpty()) null else """{"type":"MultiPoint","coordinates":[$coords]}""")
    }
    LaunchedEffect(selected) {
        if (selected != null) { playing = false; progress = 0.0 }
    }
    var follow by remember(view) { mutableStateOf(true) }
    LaunchedEffect(geometry, follow, style, selected, tilt, reset, active, complete, playing) {
        val m = map ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        while (view.width == 0 || view.height == 0) withFrameNanos { }
        val stop = selected?.let { stops.getOrNull(it) }?.takeIf {
            it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
        }
        style?.data("selected", stop?.let { point(it.latitude, it.longitude) })
        if (live || bounds == null) {
            if (follow) m.lookAt(LatLng(geometry.lat.last(), geometry.lon.last()), tilt, 16.0)
        } else if (!playing && progress == 0.0 && stop != null) {
            m.lookAt(LatLng(stop.latitude, stop.longitude), tilt, 16.0)
        } else if (!playing && (progress == 0.0 || progress >= 1.0)) {
            val pad = (minOf(view.width, view.height) * .18).toInt()
            val fit = m.getCameraForLatLngBounds(bounds, intArrayOf(pad,pad,pad,pad), 0.0, tilt)
            if (fit != null) m.moveCamera(CameraUpdateFactory.newCameraPosition(fit))
        }
    }
    LaunchedEffect(style, playing, speed, active, tilt, reset) {
        if (live || track.total <= 0.0) return@LaunchedEffect
        val s = style ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        if (progress == 0.0 && !playing) {
            s.data("cursor", null)
            s.data("trail", null)
            return@LaunchedEffect
        }
        val zoom = (16.0 - kotlin.math.log2((track.total / 3000.0).coerceAtLeast(1.0))).coerceIn(8.0,16.0)
        // While playing the camera follows the route. A screen-space vehicle
        // avoids the asynchronous GeoJSON marker lagging behind the camera.
        if (playing) s.data("cursor", null)
        val motion = ReplayMotion(frames.size)
        var last = withFrameNanos { it }
        var seconds = 0.0
        var trailAt = -1.0
        do {
            if (progress >= 1.0) {
                s.data("cursor", null)
                s.data("trail", geometry.lines(1.0, false))
                frameIndex = -1
                playing = false
                break
            }
            val pos = geometry.position(progress)
            if (progress - trailAt >= .005) {
                s.data("trail", geometry.lines(progress, true))
                trailAt = progress
            }
            m.lookAt(LatLng(pos[0],pos[1]), tilt, zoom)
            if (!playing) {
                s.vehicleAt(pos[0], pos[1], geometry.heading(progress), frames.size)
                break
            }
            motion.update(geometry, progress, tilt, seconds)
            frameIndex = motion.index()
            rotation = motion.rotation()
            val now = withFrameNanos { it }
            seconds = (now - last).coerceIn(0L, 66_666_667L) / 1_000_000_000.0
            progress = (progress + seconds * speed / 32.0).coerceAtMost(1.0)
            last = now
        } while (true)
    }

    Box(modifier) {
        key(view) {
            AndroidView(factory = {
                view.setOnTouchListener { v, event ->
                    if (playing) return@setOnTouchListener true
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                        android.view.MotionEvent.ACTION_MOVE -> if (live) follow = false
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                view
            }, modifier = Modifier.matchParentSize())
        }
        if (playing && style != null && frameIndex in frames.indices) {
            Image(
                bitmap = frames[frameIndex].asImageBitmap(),
                contentDescription = kind.type,
                modifier = Modifier.align(Alignment.Center)
                    .size(if (frames.size == 1) 38.dp else 50.dp)
                    .graphicsLayer { rotationZ = rotation }
            )
        }
        if (live && !follow) {
            FilledTonalButton(onClick = { follow = true }, modifier = Modifier.align(Alignment.TopEnd)) {
                Text("Recenter")
            }
        }
        if (style == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Teal)
        if (live) Surface(Modifier.align(Alignment.TopStart).padding(6.dp), color = Ink, shape = RoundedCornerShape(10.dp)) {
            Text(kind.type, Modifier.padding(horizontal = 9.dp, vertical = 5.dp), color = White, fontSize = 12.sp)
        }
        if (!live) Surface(Modifier.align(Alignment.TopCenter).padding(6.dp), color = Ink.copy(alpha = .93f),
            shape = RoundedCornerShape(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                Icon(garageIcon(kind.type), contentDescription = kind.type, tint = Teal, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Start · $start", Modifier.weight(1f), color = White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("End · $end", Modifier.weight(1f), color = White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        var intro by remember(view) { mutableStateOf(true) }
        var details by remember(view) { mutableStateOf(false) }
        LaunchedEffect(view, active, style, intro) {
            if (streets && active && style != null && intro) {
                delay(5000L)
                intro = false
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart)
                .padding(start = 6.dp, end = if (live) 96.dp else 6.dp, bottom = 6.dp)
                .background(Color(0xE6072430), RoundedCornerShape(10.dp))
                .padding(start = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f, fill = false).padding(vertical = 6.dp)) {
                Text("@MotorPulse", color = Color(0xFF64F4CD), fontSize = 12.sp, lineHeight = 16.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                if (streets && (intro || details)) {
                    Text("© OpenMapTiles", Modifier.clickable { uri.openUri("https://openmaptiles.org/") },
                        color = Color.White, fontSize = 12.sp, lineHeight = 18.sp)
                    Text("© OpenStreetMap", Modifier.clickable { uri.openUri("https://www.openstreetmap.org/copyright") },
                        color = Color.White, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
            if (streets) {
                val expanded = intro || details
                IconButton(onClick = { details = !expanded; intro = false }) {
                    Icon(if (expanded) Icons.Default.Close else Icons.Default.Info,
                        if (expanded) "Hide map credits" else "Show map credits",
                        tint = Color.White, modifier = Modifier.size(18.dp))
                }
            } else Spacer(Modifier.width(9.dp))
        }
    }
    if (live || track.total <= 0.0) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        listOf(false,true).forEach { mode ->
            FilterChip(selected = tilted == mode, onClick = { tilted = mode },
                label = { Text(if (mode) "3D" else "2D") })
            Spacer(Modifier.width(5.dp))
        }
        TextButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp), enabled = style != null, onClick = {
            if (!playing) frameIndex = -1
            if (complete) progress = 0.0
            playing = !playing
        }) { Text(if (playing) "Pause" else if (progress > 0 && progress < 1) "Play" else "Replay") }
        TextButton(modifier = Modifier.width(54.dp), contentPadding = PaddingValues(0.dp), onClick = { speed = when (speed) { 1 -> 2; 2 -> 5; 5 -> 10; else -> 1 } }) { Text("$speed×") }
        TextButton(modifier = Modifier.width(56.dp), contentPadding = PaddingValues(0.dp), onClick = { playing = false; progress = 0.0; reset++ }) { Text("Reset") }
    }
}
