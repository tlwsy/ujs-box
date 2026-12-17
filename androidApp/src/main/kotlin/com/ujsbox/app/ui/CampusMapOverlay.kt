package com.ujsbox.app.ui

import android.content.res.AssetManager
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.feature.bus.BusMapGeometry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import java.io.IOException

private data class CampusLabel(val name: String, val position: LatLng, val rank: Int, val road: Boolean)

// The bundled campus asset contains points, building outlines and road segments.
// Use only the outer ring of buildings. Keep repeated road segments as alternative anchors.
private fun readCampusLabels(assets: AssetManager): List<CampusLabel> {
    val raw = assets.open("campus.geojson").bufferedReader().use { it.readText() }
    val features = JSONObject(raw).getJSONArray("features")
    fun JSONArray.point() = LatLng(getDouble(1), getDouble(0))
    return buildList {
        for (index in 0 until features.length()) {
            val feature = features.getJSONObject(index)
            val props = feature.getJSONObject("properties")
            val name = props.optString("name")
            if (name.isBlank() || props.optString("kind") == "campus") continue
            val shape = feature.getJSONObject("geometry")
            val coords = shape.getJSONArray("coordinates")
            val type = shape.getString("type")
            val position = when (type) {
                "Point" -> coords.point()
                "LineString" -> coords.getJSONArray(coords.length() / 2).point()
                "Polygon" -> {
                    val ring = coords.getJSONArray(0)
                    if (ring.length() < 4) continue
                    val points = List(ring.length() - 1) { ring.getJSONArray(it).point() }
                    LatLng(points.map { it.latitude }.average(), points.map { it.longitude }.average())
                }
                else -> continue
            }
            val label = if (props.optBoolean("approximate")) "约·$name" else name
            add(CampusLabel(label, position, props.optInt("rank", 3), type == "LineString"))
        }
    }.sortedWith(compareBy({ it.rank }, { it.road }))
}

// Keep interactive cartography in MapLibre. Draw the small campus symbol set in the same
// Compose frame as the controls, without a remote glyph request or a GL sprite atlas.
@Composable
internal fun CampusMapOverlay(
    map: MapLibreMap,
    geometry: BusMapGeometry?,
    boardingStop: String?,
    markers: List<VehicleMarker>,
) {
    val assets = LocalContext.current.assets
    val labels by produceState(emptyList<CampusLabel>(), assets) {
        value = withContext(Dispatchers.Default) {
            try {
                readCampusLabels(assets)
            } catch (_: IOException) {
                Log.w("BusMap", "Campus labels unavailable")
                emptyList()
            } catch (_: JSONException) {
                Log.w("BusMap", "Invalid campus labels")
                emptyList()
            }
        }
    }
    var cameraFrame by remember(map) { mutableIntStateOf(0) }
    DisposableEffect(map) {
        val moving = MapLibreMap.OnCameraMoveListener { cameraFrame++ }
        val settled = MapLibreMap.OnCameraIdleListener { cameraFrame++ }
        map.addOnCameraMoveListener(moving)
        map.addOnCameraIdleListener(settled)
        onDispose {
            map.removeOnCameraMoveListener(moving)
            map.removeOnCameraIdleListener(settled)
        }
    }
    val stops = remember(geometry?.stops, boardingStop) {
        geometry?.stops.orEmpty().mapNotNull { stop ->
            val point = stop.location ?: return@mapNotNull null
            val selected = stop.name.removeSuffix("（终点）") == boardingStop || stop.name == boardingStop
            LatLng(point.latitude, point.longitude) to selected
        }.sortedBy { it.second }
    }
    val vehicles = remember(markers) {
        markers.mapNotNull { marker ->
            val point = toWgs84GeoPoint(marker.point) ?: return@mapNotNull null
            LatLng(point.latitude, point.longitude) to marker
        }
    }
    val colors = MaterialTheme.colorScheme
    val semantic = LocalUjsSemanticColors.current
    val type = MaterialTheme.typography
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        strokeJoin = Paint.Join.ROUND
    } }
    Canvas(Modifier.fillMaxSize()) {
        // Read in the draw phase: moving the camera never recomposes the screen.
        cameraFrame
        val zoom = map.cameraPosition.zoom
        val projection = map.projection
        val occupied = mutableListOf<RectF>()
        val placed = mutableSetOf<String>()
        val gap = UjsSpacing.xs.toPx()
        drawIntoCanvas { surface ->
            val canvas = surface.nativeCanvas
            fun dot(point: LatLng, radius: Float, fill: Int, border: Int): PointF {
                val pos = projection.toScreenLocation(point)
                occupied += RectF(pos.x - radius, pos.y - radius, pos.x + radius, pos.y + radius)
                paint.style = Paint.Style.FILL
                paint.color = border
                canvas.drawCircle(pos.x, pos.y, radius, paint)
                paint.color = fill
                canvas.drawCircle(pos.x, pos.y, radius * 0.72f, paint)
                return pos
            }
            for ((position, selected) in stops) {
                val radius = if (selected) UjsSpacing.xl.toPx() / 2 else UjsSpacing.md.toPx() / 2
                val fill = if (selected) colors.primary else colors.surface
                val border = if (selected) colors.primaryContainer else colors.primary
                dot(position, radius, fill.toArgb(), border.toArgb())
            }
            for ((position, marker) in vehicles) {
                val (fill, border, ink) = when (marker.kind) {
                    VehicleMarkerKind.LIVE -> Triple(semantic.onSuccessContainer, semantic.successContainer, semantic.successContainer)
                    VehicleMarkerKind.DELAYED -> Triple(semantic.onWarningContainer, semantic.warningContainer, semantic.warningContainer)
                    VehicleMarkerKind.HISTORY -> Triple(colors.surface, colors.outline, colors.onSurfaceVariant)
                }
                paint.textSize = type.labelMedium.fontSize.toPx()
                val radius = maxOf(UjsSpacing.md.toPx(), paint.textSize)
                val pos = dot(position, radius, fill.toArgb(), border.toArgb())
                if (marker.kind == VehicleMarkerKind.DELAYED) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = gap / 4
                    paint.color = fill.toArgb()
                    canvas.drawCircle(pos.x, pos.y, radius * 0.88f, paint)
                }
                paint.color = ink.toArgb()
                paint.style = Paint.Style.FILL
                canvas.drawText(marker.tag.shortChar, pos.x, pos.y - (paint.ascent() + paint.descent()) / 2, paint)
            }

            val rank = when {
                zoom >= 16.3 -> 3
                zoom >= 15.1 -> 2
                else -> 1
            }
            for (label in labels) {
                if (label.rank > rank || label.name in placed) continue
                val pos = projection.toScreenLocation(label.position)
                if (pos.x !in 0f..size.width || pos.y !in 0f..size.height) continue
                paint.textSize = (if (label.road) type.labelSmall else type.labelMedium).fontSize.toPx()
                val w = paint.measureText(label.name) / 2 + gap
                val h = (paint.descent() - paint.ascent()) / 2 + gap
                val bounds = RectF(pos.x - w, pos.y - h, pos.x + w, pos.y + h)
                if (occupied.any { RectF.intersects(it, bounds) }) bounds.offset(0f, -2 * h)
                if (bounds.left < 0 || bounds.top < 0 || bounds.right > size.width || bounds.bottom > size.height ||
                    occupied.any { RectF.intersects(it, bounds) }) continue
                occupied += bounds
                placed += label.name
                val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = gap * 0.75f
                paint.color = colors.surface.toArgb()
                canvas.drawText(label.name, pos.x, baseline, paint)
                paint.style = Paint.Style.FILL
                paint.color = (if (label.road) colors.onSurfaceVariant else colors.onSurface).toArgb()
                canvas.drawText(label.name, pos.x, baseline, paint)
            }
        }
    }
}
