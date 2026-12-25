package com.ujsbox.app.ui.bus

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsSemanticColors
import com.ujsbox.core.common.CoordinateConverter
import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import com.ujsbox.feature.bus.BusLineSummary
import com.ujsbox.feature.bus.BusMapGeometry
import com.ujsbox.feature.bus.BusVehicleRelation
import com.ujsbox.feature.bus.CampusMapBounds
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.util.Locale

private const val ROUTE_SOURCE_ID = "ujs-campus-route-source"
private const val ROUTE_DIMMED_LAYER_ID = "ujs-campus-route-dimmed-layer"
private const val ROUTE_INACTIVE_LAYER_ID = "ujs-campus-route-inactive-layer"
private const val ROUTE_CASING_LAYER_ID = "ujs-campus-route-casing-layer"
private const val ROUTE_PRIMARY_LAYER_ID = "ujs-campus-route-primary-layer"

private fun Color.toHexRgb(): String = String.format(Locale.ROOT, "#%06x", toArgb() and 0xffffff)

@Composable
internal fun UjsCampusOsmMap(
    campusBounds: CampusMapBounds,
    lines: List<BusLineSummary>,
    selectedLineId: String?,
    geometry: BusMapGeometry?,
    refreshing: Boolean,
    boardingStop: String?,
    selectedVehicleId: String?,
    followingVehicleId: String?,
    isUserControllingCamera: Boolean,
    topPaddingPx: Int,
    bottomPaddingPx: Int,
    recenterTrigger: Int,
    animationsEnabled: Boolean,
    onUserGesture: () -> Unit,
    onTapStop: (String) -> Unit,
    onTapVehicle: (String) -> Unit,
    onTapEmpty: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val semantic = LocalUjsSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val campusStyle = remember(colors, semantic) { CampusMapStyle(colors, semantic) }
    val placeholderBackgroundInt = semantic.mapPlaceholderBackground.toArgb()
    val currentUserGesture by rememberUpdatedState(onUserGesture)

    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            // Composite the map and the draggable sheet in the same window.
            .textureMode(true).translucentTextureSurface(false)
        MapView(context, options).apply {
            setBackgroundColor(placeholderBackgroundInt)
            onCreate(null)
        }
    }
    var mapController by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }

    val routeCollection = remember(geometry?.paths, colors, semantic) {
        FeatureCollection.fromFeatures(geometry?.paths.orEmpty().map { path ->
            val points = path.points.map { Point.fromLngLat(it.longitude, it.latitude) }
            Feature.fromGeometry(LineString.fromLngLats(points)).apply {
                addStringProperty("color", path.tone.routeColor(colors, semantic).toHexRgb())
                addStringProperty(
                    "state",
                    when {
                        path.isDimmed -> "dimmed"
                        path.isInactive -> "inactive"
                        else -> "primary"
                    },
                )
                addNumberProperty("offset", path.lateralOffsetSign * 3.0)
            }
        })
    }

    DisposableEffect(lifecycleOwner, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    mapView.onStart()
                    started = true
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!started) {
                        mapView.onStart()
                        started = true
                    }
                    mapView.onResume()
                    resumed = true
                }
                Lifecycle.Event.ON_PAUSE -> if (resumed) {
                    mapView.onPause()
                    resumed = false
                }
                Lifecycle.Event.ON_STOP -> if (started) {
                    mapView.onStop()
                    started = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        revalidateCampusMapCache(context.applicationContext)
        mapView.getMapAsync { map ->
            mapController = map
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isTiltGesturesEnabled = false
            map.moveCamera(CameraUpdateFactory.paddingTo(0.0, topPaddingPx.toDouble(), 0.0, bottomPaddingPx.toDouble()))
            applyCampusBoundsCamera(map, campusBounds, animate = false)
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    currentUserGesture()
                }
            }
        }
    }

    // Keep MapLibre logical viewport centered above the bottom drawer.
    LaunchedEffect(mapController, topPaddingPx, bottomPaddingPx) {
        mapController?.moveCamera(
            CameraUpdateFactory.paddingTo(0.0, topPaddingPx.toDouble(), 0.0, bottomPaddingPx.toDouble())
        )
    }

    LaunchedEffect(mapController, campusStyle) {
        val map = mapController ?: return@LaunchedEffect
        loadedStyle = null
        map.setStyle(Style.Builder().fromJson(campusStyle.json())) { style ->
            installCampusRoutes(style, semantic)
            loadedStyle = style
            campusStyle.addSurroundings(style)
        }
    }

    // Keep the current route visible while a manual refresh is in flight.
    LaunchedEffect(loadedStyle, routeCollection, refreshing) {
        if (!refreshing) loadedStyle?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)?.setGeoJson(routeCollection)
    }

    // Explicit recenter or line selection framing (never overrides user drag during polling).
    LaunchedEffect(recenterTrigger, selectedLineId) {
        val map = mapController ?: return@LaunchedEffect
        if (recenterTrigger == 0 && selectedLineId == null) return@LaunchedEffect
        if (isUserControllingCamera && recenterTrigger == 0) return@LaunchedEffect
        val animate = animationsEnabled
        val targetPoints = buildFocusPoints(geometry, lines, selectedLineId, boardingStop)
        if (targetPoints.size >= 2) {
            val builder = LatLngBounds.Builder()
            targetPoints.forEach { builder.include(LatLng(it.latitude, it.longitude)) }
            val pad = 48
            val update = CameraUpdateFactory.newLatLngBounds(builder.build(), pad, pad, pad, pad)
            if (animate) map.easeCamera(update, 480) else map.moveCamera(update)
        } else {
            applyCampusBoundsCamera(map, campusBounds, animate = animate)
        }
    }

    // Smoothly track a followed vehicle until the user manually pans or stops following.
    val followedVehicle = remember(geometry?.vehicles, followingVehicleId) {
        followingVehicleId?.let { id -> geometry?.vehicles?.firstOrNull { it.markerId == id } }
    }
    LaunchedEffect(mapController, followedVehicle?.displayLocation) {
        val map = mapController ?: return@LaunchedEffect
        val target = toWgs84GeoPoint(followedVehicle?.displayLocation) ?: return@LaunchedEffect
        val zoom = maxOf(map.cameraPosition.zoom, 15.6)
        val pos = CameraPosition.Builder()
            .target(LatLng(target.latitude, target.longitude))
            .zoom(zoom)
            .build()
        val update = CameraUpdateFactory.newCameraPosition(pos)
        if (animationsEnabled) map.easeCamera(update, 420) else map.moveCamera(update)
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        mapController?.let { map ->
            CampusMapOverlay(
                map = map,
                lines = lines,
                geometry = geometry,
                boardingStop = boardingStop,
                selectedVehicleId = selectedVehicleId,
                animationsEnabled = animationsEnabled,
                onTapStop = onTapStop,
                onTapVehicle = onTapVehicle,
                onTapEmpty = onTapEmpty,
            )
        }
    }
}

private fun buildFocusPoints(
    geometry: BusMapGeometry?,
    lines: List<BusLineSummary>,
    selectedLineId: String?,
    boardingStop: String?,
): List<GeoPoint> {
    if (geometry == null) return emptyList()
    val stopPoint = boardingStop?.let { target ->
        geometry.stops.firstOrNull { it.name == target || it.name.removeSuffix("（终点）") == target }?.location
    }
    val relevantVehicles = geometry.vehicles.filter { v ->
        selectedLineId == null || v.lineId == selectedLineId
    }
    val priorityVehicle = relevantVehicles
        .filter { it.isLive && it.relation != BusVehicleRelation.PASSED }
        .maxByOrNull { it.priorityOrder }
        ?: relevantVehicles.maxByOrNull { it.priorityOrder }

    if (stopPoint != null && priorityVehicle != null) {
        return listOf(stopPoint, priorityVehicle.displayLocation)
    }
    if (selectedLineId != null) {
        val selectedLine = lines.firstOrNull { it.lineId == selectedLineId }
        if (selectedLine != null && selectedLine.routePath.size >= 2) {
            return selectedLine.routePath
        }
    }
    return emptyList()
}

private fun applyCampusBoundsCamera(
    map: MapLibreMap,
    bounds: CampusMapBounds,
    animate: Boolean,
) {
    val targetBounds = LatLngBounds.Builder()
        .include(LatLng(bounds.southLat, bounds.westLon))
        .include(LatLng(bounds.northLat, bounds.eastLon))
        .build()
    map.setLatLngBoundsForCameraTarget(targetBounds)
    map.setMinZoomPreference(13.8)
    map.setMaxZoomPreference(18.5)
    val cameraPosition = CameraPosition.Builder()
        // The bus loop is west of the overall campus center. Keep its western stops in view.
        .target(LatLng(bounds.center.latitude, bounds.center.longitude - 0.0007))
        .zoom(14.1)
        .build()
    if (animate) {
        map.easeCamera(CameraUpdateFactory.newCameraPosition(cameraPosition), 500)
    } else {
        map.moveCamera(CameraUpdateFactory.newCameraPosition(cameraPosition))
    }
}

private fun installCampusRoutes(style: Style, semantic: UjsSemanticColors) {
    // Keep even short bends at campus zoom. The source is tiny and already road-matched.
    val routeOptions = GeoJsonOptions().withMaxZoom(19).withTolerance(0f)
    style.addSource(GeoJsonSource(ROUTE_SOURCE_ID, routeOptions))

    if (style.getLayer(ROUTE_DIMMED_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_DIMMED_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("dimmed")))
                setProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(3.0f),
                    PropertyFactory.lineOpacity(0.28f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }

    if (style.getLayer(ROUTE_INACTIVE_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_INACTIVE_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("inactive")))
                setProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(2.8f),
                    PropertyFactory.lineOpacity(0.42f),
                    PropertyFactory.lineDasharray(arrayOf(3.0f, 2.0f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }

    if (style.getLayer(ROUTE_CASING_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_CASING_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("primary")))
                setProperties(
                    PropertyFactory.lineColor(semantic.busRouteCasing.toArgb()),
                    PropertyFactory.lineWidth(7.5f),
                    PropertyFactory.lineOffset(Expression.get("offset")),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }

    if (style.getLayer(ROUTE_PRIMARY_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_PRIMARY_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("primary")))
                setProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(4.5f),
                    PropertyFactory.lineOffset(Expression.get("offset")),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }
}

internal fun toWgs84GeoPoint(point: GeoPoint?): GeoPoint? {
    if (point == null) return null
    return if (point.coordinateSystem == CoordinateSystem.GCJ02) {
        CoordinateConverter.gcj02ToWgs84(point)
    } else {
        point
    }
}
