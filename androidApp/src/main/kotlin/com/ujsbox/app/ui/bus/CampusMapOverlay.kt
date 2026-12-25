package com.ujsbox.app.ui.bus

import android.content.res.AssetManager
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsSemanticColors
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.core.common.GeoPoint
import com.ujsbox.feature.bus.BusFixStatus
import com.ujsbox.feature.bus.BusLineSummary
import com.ujsbox.feature.bus.BusLineTone
import com.ujsbox.feature.bus.BusMapGeometry
import com.ujsbox.feature.bus.BusMapVehicle
import com.ujsbox.feature.bus.BusVehicleRelation
import com.ujsbox.feature.bus.geoDistanceMeters
import com.ujsbox.feature.bus.interpolatePointOnRoute
import com.ujsbox.feature.bus.routeLengthMeters
import com.ujsbox.feature.bus.shortestAngleDelta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private data class CampusLabel(val name: String, val position: LatLng, val rank: Int, val road: Boolean)

private data class VehicleAnimTrack(
    val lineId: String,
    val fromPoint: GeoPoint,
    val toPoint: GeoPoint,
    val fromProgress: Double?,
    val toProgress: Double?,
    val fromHeading: Double?,
    val toHeading: Double?,
    val startNanos: Long,
    val durationNanos: Long,
)

private data class RenderedHitTarget(
    val id: String,
    val x: Float,
    val y: Float,
)

private const val VEHICLE_ANIM_DURATION_NANOS = 720_000_000L
private const val MAX_SMOOTH_STEP_METERS = 480.0

internal fun BusLineTone.routeColor(colors: ColorScheme, semantic: UjsSemanticColors): Color = when (this) {
    BusLineTone.BOXUE -> semantic.busLineBoxue
    BusLineTone.QIUSHI -> semantic.busLineQiushi
    BusLineTone.MINGDE -> semantic.busLineMingde
    BusLineTone.GENERIC -> colors.primary
}

internal fun BusLineTone.onRouteColor(colors: ColorScheme, semantic: UjsSemanticColors): Color = when (this) {
    BusLineTone.BOXUE -> semantic.onBusLineBoxue
    BusLineTone.QIUSHI -> semantic.onBusLineQiushi
    BusLineTone.MINGDE -> semantic.onBusLineMingde
    BusLineTone.GENERIC -> colors.onPrimary
}

internal fun BusLineTone.shortChar(): String = when (this) {
    BusLineTone.BOXUE -> "博"
    BusLineTone.QIUSHI -> "求"
    BusLineTone.MINGDE -> "明"
    BusLineTone.GENERIC -> "车"
}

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

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

private fun evaluateTrack(
    track: VehicleAnimTrack,
    nowNanos: Long,
    routePath: List<GeoPoint>?,
): Pair<GeoPoint, Double?> {
    val rawFraction = if (track.durationNanos <= 0L) 1f else {
        ((nowNanos - track.startNanos).toDouble() / track.durationNanos.toDouble()).toFloat().coerceIn(0f, 1f)
    }
    if (rawFraction >= 1f) return track.toPoint to track.toHeading
    val eased = easeOutCubic(rawFraction).toDouble()

    // Prefer gliding along the route polyline when both endpoints sit on the same route.
    if (routePath != null && routePath.size >= 2 && track.fromProgress != null && track.toProgress != null) {
        val total = routeLengthMeters(routePath)
        if (total > 0.0) {
            var delta = track.toProgress - track.fromProgress
            val closedLoop = geoDistanceMeters(routePath.first(), routePath.last()) <= 15.0
            if (closedLoop && delta < -total * 0.5) {
                delta += total
            }
            if (delta in 0.2..MAX_SMOOTH_STEP_METERS) {
                val sample = interpolatePointOnRoute(routePath, track.fromProgress + delta * eased)
                if (sample != null) return sample.location to sample.bearingDegrees
            }
        }
    }

    val lat = track.fromPoint.latitude + (track.toPoint.latitude - track.fromPoint.latitude) * eased
    val lon = track.fromPoint.longitude + (track.toPoint.longitude - track.fromPoint.longitude) * eased
    val heading = when {
        track.fromHeading != null && track.toHeading != null ->
            ((track.fromHeading + shortestAngleDelta(track.fromHeading, track.toHeading) * eased) % 360.0 + 360.0) % 360.0
        else -> track.toHeading ?: track.fromHeading
    }
    return GeoPoint(lat, lon, track.toPoint.coordinateSystem) to heading
}

// Keep interactive cartography in MapLibre. Draw directional chevrons, heading-rotated vehicles,
// stops and campus labels in the same Compose frame without remote glyph requests.
@Composable
internal fun CampusMapOverlay(
    map: MapLibreMap,
    lines: List<BusLineSummary>,
    geometry: BusMapGeometry?,
    boardingStop: String?,
    selectedVehicleId: String?,
    animationsEnabled: Boolean,
    onTapStop: (String) -> Unit,
    onTapVehicle: (String) -> Unit,
    onTapEmpty: () -> Unit,
) {
    val assets = LocalContext.current.assets
    val density = LocalDensity.current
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
    val routesByLineId = remember(lines) { lines.associate { it.lineId to it.routePath } }
    val animTracks = remember { mutableMapOf<String, VehicleAnimTrack>() }
    var animNowNanos by remember { mutableLongStateOf(0L) }

    val vehicles = geometry?.vehicles.orEmpty()
    val hasLiveVehicle = vehicles.any { it.isLive }

    // Update vehicle smooth-motion tracks when new telemetry arrives.
    LaunchedEffect(vehicles, animationsEnabled) {
        val now = System.nanoTime()
        val activeIds = vehicles.mapTo(mutableSetOf()) { it.markerId }
        animTracks.keys.retainAll(activeIds)
        var needsAnimation = false
        for (vehicle in vehicles) {
            val target = toWgs84GeoPoint(vehicle.displayLocation) ?: continue
            val existing = animTracks[vehicle.markerId]
            val currentEval = existing?.let {
                evaluateTrack(it, now, routesByLineId[it.lineId])
            }
            val startPoint = currentEval?.first ?: target
            val startHeading = currentEval?.second ?: vehicle.headingDegrees
            val targetHeading = vehicle.headingDegrees
            val movedMeters = geoDistanceMeters(startPoint, target)
            val headingChanged = startHeading != null && targetHeading != null &&
                kotlin.math.abs(shortestAngleDelta(startHeading, targetHeading)) > 4.0
            val shouldAnimate = animationsEnabled &&
                existing != null &&
                existing.lineId == vehicle.lineId &&
                ((movedMeters in 0.5..MAX_SMOOTH_STEP_METERS) || headingChanged)
            animTracks[vehicle.markerId] = VehicleAnimTrack(
                lineId = vehicle.lineId,
                fromPoint = if (shouldAnimate) startPoint else target,
                toPoint = target,
                fromProgress = if (shouldAnimate) existing.toProgress else vehicle.routeProgressMeters,
                toProgress = vehicle.routeProgressMeters,
                fromHeading = if (shouldAnimate) startHeading else vehicle.headingDegrees,
                toHeading = vehicle.headingDegrees,
                startNanos = now,
                durationNanos = if (shouldAnimate) VEHICLE_ANIM_DURATION_NANOS else 0L,
            )
            if (shouldAnimate) needsAnimation = true
        }
        animNowNanos = now
        if (needsAnimation) {
            val deadline = now + VEHICLE_ANIM_DURATION_NANOS + 32_000_000L
            while (System.nanoTime() <= deadline) {
                withFrameNanos { frameTime ->
                    animNowNanos = frameTime
                }
            }
            animNowNanos = System.nanoTime()
        }
    }

    val pulsePhase by if (animationsEnabled && hasLiveVehicle) {
        val infinite = rememberInfiniteTransition(label = "busLivePulse")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "busPulsePhase",
        )
    } else {
        remember { mutableIntStateOf(0) }.let {
            remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        }
    }

    val renderedVehicles = remember { mutableListOf<RenderedHitTarget>() }
    val renderedStops = remember { mutableListOf<RenderedHitTarget>() }
    val currentTapStop by rememberUpdatedState(onTapStop)
    val currentTapVehicle by rememberUpdatedState(onTapVehicle)
    val currentTapEmpty by rememberUpdatedState(onTapEmpty)

    DisposableEffect(map, density) {
        val moving = MapLibreMap.OnCameraMoveListener { cameraFrame++ }
        val settled = MapLibreMap.OnCameraIdleListener { cameraFrame++ }
        val hitRadiusPx = with(density) { (UjsTouchTarget.minimum / 2).toPx() }
        val vehicleHitRadiusPx = hitRadiusPx + with(density) { UjsSpacing.xs.toPx() }
        val clickListener = MapLibreMap.OnMapClickListener { latLng ->
            val tap = map.projection.toScreenLocation(latLng)
            val hitVehicle = renderedVehicles.asReversed().minByOrNull { target ->
                hypot(target.x - tap.x, target.y - tap.y)
            }?.takeIf { hypot(it.x - tap.x, it.y - tap.y) <= vehicleHitRadiusPx }
            if (hitVehicle != null) {
                currentTapVehicle(hitVehicle.id)
                return@OnMapClickListener true
            }
            val hitStop = renderedStops.asReversed().minByOrNull { target ->
                hypot(target.x - tap.x, target.y - tap.y)
            }?.takeIf { hypot(it.x - tap.x, it.y - tap.y) <= hitRadiusPx }
            if (hitStop != null) {
                currentTapStop(hitStop.id)
                return@OnMapClickListener true
            }
            currentTapEmpty()
            false
        }
        map.addOnCameraMoveListener(moving)
        map.addOnCameraIdleListener(settled)
        map.addOnMapClickListener(clickListener)
        onDispose {
            map.removeOnCameraMoveListener(moving)
            map.removeOnCameraIdleListener(settled)
            map.removeOnMapClickListener(clickListener)
        }
    }

    val stops = remember(geometry?.stops, boardingStop) {
        geometry?.stops.orEmpty().mapNotNull { stop ->
            val point = stop.location ?: return@mapNotNull null
            val cleanName = stop.name.removeSuffix("（终点）")
            val selected = cleanName == boardingStop || stop.name == boardingStop
            Triple(cleanName, LatLng(point.latitude, point.longitude), selected)
        }.sortedBy { it.third }
    }
    val arrows = geometry?.arrows.orEmpty()

    val colors = MaterialTheme.colorScheme
    val semantic = LocalUjsSemanticColors.current
    val type = MaterialTheme.typography
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
    }
    val dashedEffect = remember(density) {
        val dash = with(density) { UjsSpacing.xs.toPx() }
        DashPathEffect(floatArrayOf(dash, dash * 0.8f), 0f)
    }
    val tempPath = remember { Path() }

    Canvas(Modifier.fillMaxSize()) {
        // Read in the draw phase: moving the camera or pulsing never recomposes the screen.
        cameraFrame
        val now = animNowNanos.takeIf { it > 0L } ?: System.nanoTime()
        val pulse = pulsePhase
        val zoom = map.cameraPosition.zoom
        val projection = map.projection
        val occupied = mutableListOf<RectF>()
        val placed = mutableSetOf<String>()
        val gap = UjsSpacing.xs.toPx()
        val ribbonOffsetStepPx = UjsSpacing.xs.toPx() * 0.75f
        val clusterSpreadPx = UjsSpacing.md.toPx()

        renderedStops.clear()
        renderedVehicles.clear()

        drawIntoCanvas { surface ->
            val canvas = surface.nativeCanvas

            // 1. Directional route chevrons (clear of stops and vehicle badges)
            if (zoom >= 13.8) {
                val arrowSize = (gap * 1.15f).coerceAtLeast(3.5f)
                for (arrow in arrows) {
                    val base = projection.toScreenLocation(LatLng(arrow.location.latitude, arrow.location.longitude))
                    val rad = arrow.bearingDegrees * PI / 180.0
                    // MapLibre positive line-offset shifts right of line direction.
                    val perpX = (cos(rad) * arrow.lateralOffsetSign * ribbonOffsetStepPx).toFloat()
                    val perpY = (sin(rad) * arrow.lateralOffsetSign * ribbonOffsetStepPx).toFloat()
                    val ax = base.x + perpX
                    val ay = base.y + perpY
                    if (ax !in -arrowSize..(size.width + arrowSize) || ay !in -arrowSize..(size.height + arrowSize)) continue

                    canvas.save()
                    canvas.translate(ax, ay)
                    canvas.rotate(arrow.bearingDegrees.toFloat())
                    tempPath.reset()
                    tempPath.moveTo(-arrowSize, arrowSize * 0.55f)
                    tempPath.lineTo(0f, -arrowSize * 0.65f)
                    tempPath.lineTo(arrowSize, arrowSize * 0.55f)

                    paint.pathEffect = null
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = gap * 0.85f
                    paint.color = semantic.busRouteCasing.toArgb()
                    canvas.drawPath(tempPath, paint)

                    paint.strokeWidth = gap * 0.48f
                    paint.color = arrow.tone.routeColor(colors, semantic).toArgb()
                    canvas.drawPath(tempPath, paint)
                    canvas.restore()
                }
            }

            // 2. Stops (selected boarding stop gets high-contrast pill anchor)
            for ((name, position, selected) in stops) {
                val pos = projection.toScreenLocation(position)
                if (pos.x !in -48f..(size.width + 48f) || pos.y !in -48f..(size.height + 48f)) continue
                renderedStops += RenderedHitTarget(name, pos.x, pos.y)

                val radius = if (selected) UjsSpacing.md.toPx() * 0.72f else UjsSpacing.sm.toPx() * 0.62f
                occupied += RectF(pos.x - radius, pos.y - radius, pos.x + radius, pos.y + radius)

                paint.pathEffect = null
                paint.style = Paint.Style.FILL
                paint.color = if (selected) colors.primaryContainer.toArgb() else colors.primary.toArgb()
                canvas.drawCircle(pos.x, pos.y, radius + gap * 0.5f, paint)
                paint.color = if (selected) colors.primary.toArgb() else colors.surface.toArgb()
                canvas.drawCircle(pos.x, pos.y, radius * 0.78f, paint)
                if (selected) {
                    paint.color = colors.onPrimary.toArgb()
                    canvas.drawCircle(pos.x, pos.y, radius * 0.34f, paint)
                }

                // Always label the selected boarding stop cleanly right above its pin.
                if (selected) {
                    val label = "候车·$name"
                    paint.textSize = type.labelMedium.fontSize.toPx()
                    paint.isFakeBoldText = true
                    val textW = paint.measureText(label)
                    val padH = UjsSpacing.sm.toPx()
                    val padV = UjsSpacing.xs.toPx()
                    val pillH = (paint.descent() - paint.ascent()) + padV * 2
                    val pillW = textW + padH * 2
                    val pillTop = pos.y - radius - gap * 1.6f - pillH
                    val pillRect = RectF(pos.x - pillW / 2, pillTop, pos.x + pillW / 2, pillTop + pillH)
                    occupied += pillRect
                    placed += name

                    paint.style = Paint.Style.FILL
                    paint.color = colors.primary.toArgb()
                    canvas.drawRoundRect(pillRect, pillH / 2, pillH / 2, paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = gap * 0.45f
                    paint.color = semantic.busRouteCasing.toArgb()
                    canvas.drawRoundRect(pillRect, pillH / 2, pillH / 2, paint)
                    paint.style = Paint.Style.FILL
                    paint.color = colors.onPrimary.toArgb()
                    val baseline = pillRect.centerY() - (paint.ascent() + paint.descent()) / 2
                    canvas.drawText(label, pillRect.centerX(), baseline, paint)
                    paint.isFakeBoldText = false
                }
            }

            // 3. Vehicles (direction beak + upright badge + status ring + cluster fan-out)
            for (vehicle in vehicles) {
                val track = animTracks[vehicle.markerId]
                val (evalPoint, evalHeading) = if (track != null) {
                    evaluateTrack(track, now, routesByLineId[vehicle.lineId])
                } else {
                    (toWgs84GeoPoint(vehicle.displayLocation) ?: continue) to vehicle.headingDegrees
                }
                val basePos = projection.toScreenLocation(LatLng(evalPoint.latitude, evalPoint.longitude))
                val (dxCluster, dyCluster) = if (vehicle.clusterSize > 1) {
                    val angle = (2.0 * PI * vehicle.clusterIndex / vehicle.clusterSize) - PI / 4.0
                    (cos(angle) * clusterSpreadPx).toFloat() to (sin(angle) * clusterSpreadPx).toFloat()
                } else {
                    0f to 0f
                }
                val pos = PointF(basePos.x + dxCluster, basePos.y + dyCluster)
                if (pos.x !in -64f..(size.width + 64f) || pos.y !in -64f..(size.height + 64f)) continue
                renderedVehicles += RenderedHitTarget(vehicle.markerId, pos.x, pos.y)

                val isSelected = vehicle.markerId == selectedVehicleId
                val isPassed = vehicle.isLive && vehicle.relation == BusVehicleRelation.PASSED
                val alphaFactor = when {
                    isSelected -> 1f
                    isPassed -> 0.64f
                    vehicle.status == BusFixStatus.STALE || vehicle.status == BusFixStatus.CACHED -> 0.78f
                    else -> 1f
                }

                paint.textSize = type.labelMedium.fontSize.toPx()
                val baseRadius = maxOf(UjsSpacing.md.toPx(), paint.textSize * 0.92f)
                val radius = if (isSelected) baseRadius * 1.12f else baseRadius
                occupied += RectF(pos.x - radius * 1.35f, pos.y - radius * 1.35f, pos.x + radius * 1.35f, pos.y + radius * 1.35f)

                val lineFill = vehicle.tone.routeColor(colors, semantic)
                val lineInk = vehicle.tone.onRouteColor(colors, semantic)
                val (fillColor, inkColor) = when (vehicle.status) {
                    BusFixStatus.LIVE -> lineFill to lineInk
                    BusFixStatus.DELAYED -> lineFill.copy(alpha = 0.78f) to lineInk
                    BusFixStatus.STALE, BusFixStatus.CACHED -> colors.surfaceContainerHighest to colors.onSurfaceVariant
                }

                // Live breathing pulse halo
                if (vehicle.isLive && !isPassed && animationsEnabled) {
                    val haloRadius = radius * (1.05f + pulse * 0.65f)
                    val haloAlpha = ((1f - pulse) * 0.28f * alphaFactor).coerceIn(0f, 1f)
                    paint.pathEffect = null
                    paint.style = Paint.Style.FILL
                    paint.color = lineFill.copy(alpha = haloAlpha).toArgb()
                    canvas.drawCircle(pos.x, pos.y, haloRadius, paint)
                }

                // Selected focus halo
                if (isSelected) {
                    paint.pathEffect = null
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = gap * 0.9f
                    paint.color = lineFill.copy(alpha = 0.42f).toArgb()
                    canvas.drawCircle(pos.x, pos.y, radius + gap * 1.35f, paint)
                }

                // Directional beak pointing along travel heading (rotated around badge center)
                if (evalHeading != null) {
                    val tipDist = radius + UjsSpacing.sm.toPx() * 0.95f
                    val wingSpread = radius * 0.68f
                    val wingBase = -radius * 0.42f
                    canvas.save()
                    canvas.translate(pos.x, pos.y)
                    canvas.rotate(evalHeading.toFloat())
                    tempPath.reset()
                    tempPath.moveTo(0f, -tipDist)
                    tempPath.lineTo(wingSpread, wingBase)
                    tempPath.lineTo(-wingSpread, wingBase)
                    tempPath.close()

                    paint.pathEffect = null
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = gap * 0.9f
                    paint.color = semantic.busRouteCasing.copy(alpha = alphaFactor).toArgb()
                    canvas.drawPath(tempPath, paint)

                    paint.style = Paint.Style.FILL
                    paint.color = fillColor.copy(alpha = alphaFactor).toArgb()
                    canvas.drawPath(tempPath, paint)
                    canvas.restore()
                }

                // Main badge circle (casing + fill)
                paint.pathEffect = null
                paint.style = Paint.Style.FILL
                paint.color = semantic.busRouteCasing.copy(alpha = alphaFactor).toArgb()
                canvas.drawCircle(pos.x, pos.y, radius + gap * 0.55f, paint)

                paint.color = fillColor.copy(alpha = alphaFactor).toArgb()
                canvas.drawCircle(pos.x, pos.y, radius, paint)

                // Delayed dashed amber warning ring or history outline
                if (vehicle.isDelayed) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = gap * 0.6f
                    paint.pathEffect = dashedEffect
                    paint.color = semantic.onWarningContainer.toArgb()
                    canvas.drawCircle(pos.x, pos.y, radius + gap * 0.85f, paint)
                    paint.pathEffect = null
                } else if (vehicle.status == BusFixStatus.STALE || vehicle.status == BusFixStatus.CACHED) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = gap * 0.4f
                    paint.color = colors.outline.copy(alpha = alphaFactor).toArgb()
                    canvas.drawCircle(pos.x, pos.y, radius, paint)
                }

                // Upright line initial character
                paint.style = Paint.Style.FILL
                paint.isFakeBoldText = true
                paint.color = inkColor.copy(alpha = alphaFactor).toArgb()
                canvas.drawText(vehicle.tone.shortChar(), pos.x, pos.y - (paint.ascent() + paint.descent()) / 2, paint)
                paint.isFakeBoldText = false

                // Multi-bus cluster count indicator on lead badge when zoomed out
                if (vehicle.clusterSize > 1 && vehicle.clusterIndex == 0 && zoom < 16.0) {
                    val countText = "${vehicle.clusterSize}"
                    val badgeR = gap * 1.65f
                    val bx = pos.x + radius * 0.85f
                    val by = pos.y - radius * 0.85f
                    paint.style = Paint.Style.FILL
                    paint.color = colors.inverseSurface.toArgb()
                    canvas.drawCircle(bx, by, badgeR, paint)
                    paint.textSize = type.labelSmall.fontSize.toPx() * 0.85f
                    paint.color = colors.inverseOnSurface.toArgb()
                    canvas.drawText(countText, bx, by - (paint.ascent() + paint.descent()) / 2, paint)
                }
            }

            // 4. Campus landmark & road labels with zoom rank + collision avoidance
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
                    occupied.any { RectF.intersects(it, bounds) }
                ) continue
                occupied += bounds
                placed += label.name
                val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2
                paint.pathEffect = null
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
