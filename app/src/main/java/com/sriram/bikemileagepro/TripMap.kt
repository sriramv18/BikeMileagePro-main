package com.sriram.bikemileagepro

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File

internal const val ONLINE_TRIP_MAP = "online_trip_map"

internal object TripMapConfiguration {
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        val basePath = File(app.cacheDir, "osmdroid")
        val tilePath = File(basePath, "tiles")
        tilePath.mkdirs()

        @Suppress("DEPRECATION")
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
        Configuration.getInstance().apply {
            osmdroidBasePath = basePath
            osmdroidTileCache = tilePath
            load(app, app.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            userAgentValue = "BikeMileagePro/$version (${app.packageName})"
            osmdroidBasePath = basePath
            osmdroidTileCache = tilePath
        }
        initialized = true
    }
}

@Composable
internal fun TripMap(
    points: List<Pair<Double, Double>>,
    onlineMaps: Boolean,
    live: Boolean = false,
    height: Dp = 190.dp,
    modifier: Modifier = Modifier.fillMaxWidth().height(height),
    stops: List<RideStop> = emptyList(),
    selectedStop: Int? = null
) {
    val validPoints = remember(points) {
        points.filter { (lat, lon) -> lat.isNaN() || lat in -90.0..90.0 && lon in -180.0..180.0 }
            .dropWhile { it.first.isNaN() }.dropLastWhile { it.first.isNaN() }
    }
    if (validPoints.isEmpty()) {
        Box(modifier.background(Ink), contentAlignment = Alignment.Center) {
            if (live) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.material3.CircularProgressIndicator(color = Teal, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(10.dp))
                Text("Finding your location…", color = White)
            } else CardLabel("No route was recorded for this trip.")
        }
    } else if (onlineMaps && rememberHasInternet()) {
        key(darkAppearance) { OpenStreetRoute(validPoints, live, modifier, stops, selectedStop) }
    } else {
        Box(modifier) {
            if (live && validPoints.size == 1) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.MyLocation, "Current location", tint = Teal)
                    Text(GeoNames.coords(validPoints.first().first, validPoints.first().second), color = White)
                    CardLabel("Offline · GPS position")
                }
            } else RouteMap(validPoints, height = height, modifier = Modifier.matchParentSize(),
                stops = stops, selectedStop = selectedStop)
            if (!live || validPoints.size > 1) Surface(
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                color = Ink, shape = RoundedCornerShape(6.dp)
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("● Start", color = Green, fontSize = 12.sp)
                    Text(if (live) "● Current" else "● End", color = Orange, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun rememberHasInternet(): Boolean {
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

@Composable
private fun OpenStreetRoute(
    points: List<Pair<Double, Double>>, live: Boolean, modifier: Modifier,
    stops: List<RideStop>, selectedStop: Int?
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val uriHandler = LocalUriHandler.current
    val padding = with(LocalDensity.current) { 24.dp.roundToPx() }
    val route = remember(points) { points.filter { it.first.isFinite() }.map { (lat, lon) -> GeoPoint(lat, lon) } }
    val map = remember(context, lifecycle) {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            setVerticalMapRepetitionEnabled(false)
            controller.setZoom(16.0)
            controller.setCenter(route.last())
            overlayManager.tilesOverlay.apply {
                // Tint only the street tiles. Route, markers and attribution retain their colors.
                if (darkAppearance) setColorFilter(android.graphics.ColorMatrixColorFilter(floatArrayOf(
                    -0.36f, -0.55f, -0.09f, 0f, 269f,
                    -0.55f, -0.16f, -0.29f, 0f, 285f,
                    -0.43f, -0.65f,  0.08f, 0f, 303f,
                     0f,     0f,     0f,    1f,   0f
                )))
                setLoadingBackgroundColor(Ink.toArgb())
                setLoadingLineColor(Panel.toArgb())
            }
            contentDescription = "Trip route map"
        }
    }
    val paths = remember(map) { mutableListOf<Polyline>() }
    fun newPath(): Polyline =
        Polyline(map).apply {
            outlinePaint.color = if (darkAppearance) 0xFF2196FF.toInt() else 0xFF1565EB.toInt()
            outlinePaint.strokeWidth = with(context.resources.displayMetrics) { 4f * density }
            setInfoWindow(null)
            map.overlays.add(0, this)
        }
    fun dot(titleText: String, tint: Int, halo: Boolean): Marker {
        val size = padding * 2
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val center = size / 2f
        fun circle(scale: Float, color: Int) {
            paint.color = color
            canvas.drawCircle(center, center, center * scale, paint)
        }
        if (halo) circle(1f, 0x402563EB)
        circle(0.46f, android.graphics.Color.WHITE)
        circle(0.34f, tint)
        return Marker(map).apply {
            title = titleText
            icon = android.graphics.drawable.BitmapDrawable(context.resources, bitmap)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setInfoWindow(null)
            map.overlays.add(this)
        }
    }
    val startMarker = remember(map) { dot("Start", 0xFF007E63.toInt(), false) }
    val endMarker = remember(map) { dot(if (live) "Current" else "End", 0xFF1565FF.toInt(), true) }
    val stopMarkers = remember(map, stops, selectedStop, padding) {
        stops.mapIndexed { index, stop ->
            Marker(map).apply {
                position = GeoPoint(stop.latitude, stop.longitude)
                title = "Stop ${index + 1}"
                textLabelBackgroundColor = (if (index == selectedStop) White else TripAccent).toArgb()
                textLabelForegroundColor = Ink.toArgb()
                textLabelFontSize = padding / 2
                setTextIcon("${index + 1}")
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setInfoWindow(null)
            }
        }
    }
    DisposableEffect(map, stopMarkers) {
        map.overlays.addAll(stopMarkers)
        map.invalidate()
        onDispose {
            map.overlays.removeAll(stopMarkers.toSet())
            map.invalidate()
        }
    }
    var laidOut by remember(map) { mutableStateOf(map.isLayoutOccurred) }
    var follow by remember(map, live) { mutableStateOf(live) }
    var recenter by remember(map) { mutableIntStateOf(0) }

    DisposableEffect(map, lifecycle) {
        val layoutListener = MapView.OnFirstLayoutListener { _, _, _, _, _ -> laidOut = true }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> Unit
            }
        }
        if (!laidOut) map.addOnFirstLayoutListener(layoutListener)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            map.removeOnFirstLayoutListener(layoutListener)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) map.onPause()
            map.onDetach()
        }
    }

    LaunchedEffect(map, points) {
        paths.forEach { map.overlays.remove(it) }
        paths.clear()
        var segment = mutableListOf<GeoPoint>()
        fun flush() {
            if (segment.size > 1) paths.add(newPath().apply { setPoints(segment) })
            segment = mutableListOf()
        }
        points.forEach { (lat, lon) -> if (lat.isNaN()) flush() else segment.add(GeoPoint(lat, lon)) }
        flush()
        startMarker.setEnabled(!live || route.size > 1)
        startMarker.position = route.first()
        endMarker.position = route.last()
        map.invalidate()
    }
    LaunchedEffect(map, laidOut, recenter, if (live) null else route) {
        if (laidOut && !live) {
            val bounds = BoundingBox.fromGeoPointsSafe(route + stops.map { GeoPoint(it.latitude, it.longitude) })
            if (bounds.latitudeSpan > 0.00001 || bounds.longitudeSpanWithDateLine > 0.00001) {
                map.zoomToBoundingBox(bounds, false, padding, 17.0, null)
            } else {
                map.controller.setZoom(16.0)
                map.controller.setCenter(route.last())
            }
        }
    }
    LaunchedEffect(map, laidOut, selectedStop, stops) {
        val stop = selectedStop?.let(stops::getOrNull)
        if (laidOut && stop != null) map.controller.animateTo(GeoPoint(stop.latitude, stop.longitude))
    }
    LaunchedEffect(map, laidOut, route, live, follow, recenter) {
        if (laidOut && live && follow) map.controller.setCenter(route.last())
    }

    Box(modifier.clip(RoundedCornerShape(14.dp))) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = {
                map.setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> view.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_MOVE -> if (live) follow = false
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                map
            }
        )
        Surface(
            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
            color = Ink.copy(alpha = 0.9f), shape = RoundedCornerShape(4.dp)
        ) {
            Text(
                "© OpenStreetMap contributors",
                Modifier.clickable { uriHandler.openUri("https://www.openstreetmap.org/copyright") }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                color = White, fontSize = 10.sp, lineHeight = 13.sp
            )
        }
        IconButton(
            onClick = { follow = live; recenter++ },
            modifier = Modifier.align(if (live) Alignment.TopEnd else Alignment.BottomEnd).padding(4.dp).size(44.dp)
                .clip(RoundedCornerShape(12.dp)).background(Ink.copy(alpha = 0.85f))
        ) {
            Icon(Icons.Default.MyLocation, contentDescription = "Recenter trip map", tint = TripAccent)
        }
    }
}
