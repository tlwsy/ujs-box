package com.ujsbox.feature.bus

import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** Drawing data only. The ordered itinerary, boarding coordinates and GPS fixes stay untouched. */
data class BusMapPath(
    val pathId: String,
    val lineId: String,
    val tone: BusLineTone,
    val points: List<GeoPoint>,
    val isHighlighted: Boolean = true,
    val isDimmed: Boolean = false,
    val isInactive: Boolean = false,
    val lateralOffsetSign: Int = 0,
)

data class BusMapDirectionArrow(
    val arrowId: String,
    val lineId: String,
    val tone: BusLineTone,
    val location: GeoPoint,
    val bearingDegrees: Double,
    val isHighlighted: Boolean = true,
    val lateralOffsetSign: Int = 0,
)

data class BusMapVehicle(
    val markerId: String,
    val lineId: String,
    val lineNumber: String,
    val tone: BusLineTone,
    val rawLocation: GeoPoint,
    val displayLocation: GeoPoint,
    val isSnapped: Boolean,
    val headingDegrees: Double?,
    val routeProgressMeters: Double?,
    val status: BusFixStatus,
    val statusText: String,
    val relation: BusVehicleRelation,
    val relationLabel: String?,
    val nextStopName: String?,
    val arrivalText: String?,
    val reportedTime: String,
    val ageSeconds: Int?,
    val ageLabel: String?,
    val clusterIndex: Int = 0,
    val clusterSize: Int = 1,
) {
    val isLive: Boolean get() = status == BusFixStatus.LIVE
    val isDelayed: Boolean get() = status == BusFixStatus.DELAYED
    val priorityOrder: Int get() = when {
        status == BusFixStatus.LIVE && relation == BusVehicleRelation.ARRIVING -> 5
        status == BusFixStatus.LIVE && relation == BusVehicleRelation.APPROACHING -> 4
        status == BusFixStatus.LIVE && relation == BusVehicleRelation.NEUTRAL -> 3
        status == BusFixStatus.LIVE && relation == BusVehicleRelation.PASSED -> 2
        status == BusFixStatus.DELAYED -> 1
        else -> 0
    }
}

data class BusRouteSample(val location: GeoPoint, val bearingDegrees: Double)

data class BusMapGeometry(
    val paths: List<BusMapPath>,
    val stops: List<BusStopSummary>,
    val arrows: List<BusMapDirectionArrow> = emptyList(),
    val vehicles: List<BusMapVehicle> = emptyList(),
)

// Only align built-in platform markers within the road corridor. Never move far-away stops,
// personal location fixes or actual vehicle reports to make a line look plausible.
private const val PLATFORM_RADIUS_METERS = 12.0
private const val VEHICLE_SNAP_CORRIDOR_METERS = 35.0
private const val VEHICLE_CLUSTER_RADIUS_METERS = 25.0
private const val ARROW_SPACING_METERS = 220.0
private const val ARROW_START_OFFSET_METERS = 110.0
private const val ARROW_STOP_CLEARANCE_METERS = 35.0
private const val METERS_PER_DEGREE = 6_371_000.0 * PI / 180.0

fun geoDistanceMeters(a: GeoPoint, b: GeoPoint): Double {
    val midLat = (a.latitude + b.latitude) * PI / 360.0
    val dx = (b.longitude - a.longitude) * METERS_PER_DEGREE * cos(midLat)
    val dy = (b.latitude - a.latitude) * METERS_PER_DEGREE
    return hypot(dx, dy)
}

/** Clockwise degrees from true North in [0, 360). */
fun geoBearingDegrees(from: GeoPoint, to: GeoPoint): Double {
    val midLat = (from.latitude + to.latitude) * PI / 360.0
    val dx = (to.longitude - from.longitude) * METERS_PER_DEGREE * cos(midLat)
    val dy = (to.latitude - from.latitude) * METERS_PER_DEGREE
    if (dx == 0.0 && dy == 0.0) return 0.0
    val raw = atan2(dx, dy) * 180.0 / PI
    return ((raw % 360.0) + 360.0) % 360.0
}

/** Signed shortest rotation delta in [-180, 180]. */
fun shortestAngleDelta(fromDegrees: Double, toDegrees: Double): Double {
    val diff = ((toDegrees - fromDegrees + 540.0) % 360.0 + 360.0) % 360.0 - 180.0
    return if (diff == -180.0) 180.0 else diff
}

fun routeLengthMeters(path: List<GeoPoint>): Double {
    if (path.size < 2) return 0.0
    var total = 0.0
    for (i in 1 until path.size) {
        total += geoDistanceMeters(path[i - 1], path[i])
    }
    return total
}

/** Interpolates a point and tangent heading at [progressMeters] along [path]. */
fun interpolatePointOnRoute(path: List<GeoPoint>, progressMeters: Double): BusRouteSample? {
    if (path.size < 2) return null
    val totalLength = routeLengthMeters(path)
    if (totalLength <= 0.0) return null
    val closedLoop = geoDistanceMeters(path.first(), path.last()) <= 15.0
    val target = if (closedLoop) {
        ((progressMeters % totalLength) + totalLength) % totalLength
    } else {
        progressMeters.coerceIn(0.0, totalLength)
    }
    var walked = 0.0
    var lastNonZeroBearing = 0.0
    for (i in 1 until path.size) {
        val a = path[i - 1]
        val b = path[i]
        val segLen = geoDistanceMeters(a, b)
        if (segLen <= 0.0) continue
        val bearing = geoBearingDegrees(a, b)
        lastNonZeroBearing = bearing
        if (walked + segLen >= target) {
            val fraction = ((target - walked) / segLen).coerceIn(0.0, 1.0)
            val point = GeoPoint(
                latitude = a.latitude + fraction * (b.latitude - a.latitude),
                longitude = a.longitude + fraction * (b.longitude - a.longitude),
                coordinateSystem = CoordinateSystem.WGS84,
            )
            return BusRouteSample(point, bearing)
        }
        walked += segLen
    }
    return BusRouteSample(path.last(), lastNonZeroBearing)
}

internal fun busMapGeometry(
    lines: List<BusLineSummary>,
    selectedLineId: String? = null,
    boardingStop: String? = null,
    custom: Boolean = false,
): BusMapGeometry {
    val hasSelected = selectedLineId != null && lines.any { it.lineId == selectedLineId }
    val activeDaytimeLive = lines.any { it.tone != BusLineTone.MINGDE && it.isLiveTelemetry }
    val showParallelRing = !hasSelected &&
        lines.any { it.tone == BusLineTone.BOXUE } &&
        lines.any { it.tone == BusLineTone.QIUSHI }

    val paths = mutableListOf<BusMapPath>()
    val arrows = mutableListOf<BusMapDirectionArrow>()
    val stops = mutableListOf<BusStopSummary>()
    val seenStops = mutableSetOf<Pair<String, GeoPoint>>()

    // Render dimmed/inactive paths first and highlighted paths last so active routes sit on top.
    val orderedForPaths = lines.sortedBy { line ->
        when {
            hasSelected && line.lineId == selectedLineId -> 2
            !hasSelected && !(line.tone == BusLineTone.MINGDE && !line.isLiveTelemetry && activeDaytimeLive) -> 1
            else -> 0
        }
    }

    for (line in orderedForPaths) {
        val isHighlighted = !hasSelected || line.lineId == selectedLineId
        val isDimmed = hasSelected && !isHighlighted
        val isInactive = line.tone == BusLineTone.MINGDE &&
            line.vehicles.isEmpty() &&
            !line.isLiveTelemetry &&
            selectedLineId != line.lineId &&
            activeDaytimeLive
        val offsetSign = when {
            !showParallelRing -> 0
            line.tone == BusLineTone.BOXUE -> -1
            line.tone == BusLineTone.QIUSHI -> 1
            else -> 0
        }

        val path = line.routePath
        val lineEdges = mutableSetOf<Pair<GeoPoint, GeoPoint>>()
        // Opposite directions and return trips on the same line share road segments. Split at every
        // skipped edge so joining remaining vertices never draws a shortcut across the campus.
        var start = 0
        fun emit(end: Int) {
            if (end > start) {
                paths += BusMapPath(
                    pathId = "${line.lineId}:$start",
                    lineId = line.lineId,
                    tone = line.tone,
                    points = path.subList(start, end + 1),
                    isHighlighted = isHighlighted,
                    isDimmed = isDimmed,
                    isInactive = isInactive,
                    lateralOffsetSign = offsetSign,
                )
            }
        }
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            if (a == b || (b to a) in lineEdges || !lineEdges.add(a to b)) {
                emit(i - 1)
                start = i
            }
        }
        emit(path.lastIndex)

        if (isHighlighted && !isInactive && path.size >= 2) {
            arrows += sampleRouteArrows(line, offsetSign)
        }
    }

    val activeLines = if (selectedLineId == null) lines else lines.filter { it.lineId == selectedLineId }
    for (line in activeLines) {
        val path = line.routePath
        // An imported stop list alone is not a road shape. Show its markers without guessing.
        for ((index, stop) in line.stops.withIndex()) {
            val point = stop.location ?: continue
            val name = stop.name.removeSuffix("（终点）")
            if (!seenStops.add(name to point)) continue
            stops += BusStopSummary("${line.lineId}:$index", name, if (custom) point else point.onRoute(path))
        }
    }

    val rawVehicles = buildMapVehicles(activeLines, custom)
    val clusteredVehicles = assignVehicleClusters(rawVehicles)
        .sortedWith(compareBy<BusMapVehicle> { it.priorityOrder }.thenBy { it.markerId })

    return BusMapGeometry(
        paths = paths,
        stops = stops,
        arrows = arrows,
        vehicles = clusteredVehicles,
    )
}

private fun sampleRouteArrows(line: BusLineSummary, offsetSign: Int): List<BusMapDirectionArrow> {
    val path = line.routePath
    if (path.size < 2) return emptyList()
    val directedEdges = path.zipWithNext().toSet()
    val stopPoints = line.stops.mapNotNull { it.location }
    val result = mutableListOf<BusMapDirectionArrow>()
    var walked = 0.0
    var nextSampleAt = ARROW_START_OFFSET_METERS
    var arrowIndex = 0
    for (i in 1 until path.size) {
        val a = path[i - 1]
        val b = path[i]
        val segLen = geoDistanceMeters(a, b)
        if (segLen <= 0.0) continue
        // Skip bidirectional segments (like Mingde outbound/return overlap) to avoid opposing arrows.
        val isOneWay = (b to a) !in directedEdges
        val bearing = geoBearingDegrees(a, b)
        while (nextSampleAt <= walked + segLen) {
            if (isOneWay) {
                val fraction = ((nextSampleAt - walked) / segLen).coerceIn(0.0, 1.0)
                val point = GeoPoint(
                    latitude = a.latitude + fraction * (b.latitude - a.latitude),
                    longitude = a.longitude + fraction * (b.longitude - a.longitude),
                    coordinateSystem = CoordinateSystem.WGS84,
                )
                val clearOfStops = stopPoints.none { geoDistanceMeters(point, it) < ARROW_STOP_CLEARANCE_METERS }
                if (clearOfStops) {
                    result += BusMapDirectionArrow(
                        arrowId = "${line.lineId}:arrow:${arrowIndex++}",
                        lineId = line.lineId,
                        tone = line.tone,
                        location = point,
                        bearingDegrees = bearing,
                        isHighlighted = true,
                        lateralOffsetSign = offsetSign,
                    )
                }
            }
            nextSampleAt += ARROW_SPACING_METERS
        }
        walked += segLen
    }
    return result
}

private data class RouteProjection(
    val point: GeoPoint,
    val distanceMeters: Double,
    val bearingDegrees: Double,
    val progressMeters: Double,
)

private fun projectVehicleOntoRoute(
    point: GeoPoint,
    line: BusLineSummary,
    nextStopIndex: Int?,
    preferredHeading: Double?,
): RouteProjection? {
    val path = line.routePath
    if (path.size < 2) return null

    // For Mingde round-trip line, constrain projection to outbound (0..turnaround) or return
    // (turnaround..last) based on nextStopIndex so heading always matches actual travel half.
    val segmentRange: IntRange = if (line.lineId == "campus-mingde" && nextStopIndex != null) {
        val turnaroundIndex = path.indices.maxByOrNull { path[it].longitude } ?: 0
        if (turnaroundIndex in 1 until path.lastIndex) {
            if (nextStopIndex <= 7) 1..turnaroundIndex else (turnaroundIndex + 1)..path.lastIndex
        } else {
            1..path.lastIndex
        }
    } else {
        1..path.lastIndex
    }

    val cumulative = DoubleArray(path.size)
    for (i in 1 until path.size) {
        cumulative[i] = cumulative[i - 1] + geoDistanceMeters(path[i - 1], path[i])
    }

    val lonScale = METERS_PER_DEGREE * cos(point.latitude * PI / 180.0)
    var best: RouteProjection? = null
    var bestScore = Double.POSITIVE_INFINITY

    for (i in segmentRange) {
        val a = path[i - 1]
        val b = path[i]
        val dx = (b.longitude - a.longitude) * lonScale
        val dy = (b.latitude - a.latitude) * METERS_PER_DEGREE
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared <= 0.0) continue
        val x = (point.longitude - a.longitude) * lonScale
        val y = (point.latitude - a.latitude) * METERS_PER_DEGREE
        val fraction = ((x * dx + y * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val ex = x - fraction * dx
        val ey = y - fraction * dy
        val dist = hypot(ex, ey)
        val bearing = geoBearingDegrees(a, b)
        // Small alignment tie-breaker when two segments are nearly equidistant (e.g., overlapping roads).
        val headingPenalty = preferredHeading?.let { pref ->
            abs(shortestAngleDelta(pref, bearing)) / 180.0 * 4.0
        } ?: 0.0
        val score = dist + headingPenalty
        if (score < bestScore) {
            bestScore = score
            val segLen = cumulative[i] - cumulative[i - 1]
            best = RouteProjection(
                point = GeoPoint(
                    latitude = a.latitude + fraction * (b.latitude - a.latitude),
                    longitude = a.longitude + fraction * (b.longitude - a.longitude),
                    coordinateSystem = CoordinateSystem.WGS84,
                ),
                distanceMeters = dist,
                bearingDegrees = bearing,
                progressMeters = cumulative[i - 1] + fraction * segLen,
            )
        }
    }
    return best
}

private fun buildMapVehicles(lines: List<BusLineSummary>, custom: Boolean): List<BusMapVehicle> {
    val result = mutableListOf<BusMapVehicle>()
    for (line in lines) {
        if (line.vehicles.isNotEmpty()) {
            for (vehicle in line.vehicles) {
                val projection = if (!custom) {
                    projectVehicleOntoRoute(
                        point = vehicle.location,
                        line = line,
                        nextStopIndex = vehicle.nextStopIndex,
                        preferredHeading = vehicle.fallbackHeadingDegrees,
                    )
                } else {
                    null
                }
                val snapped = projection != null && projection.distanceMeters <= VEHICLE_SNAP_CORRIDOR_METERS
                result += BusMapVehicle(
                    markerId = vehicle.markerId,
                    lineId = line.lineId,
                    lineNumber = line.lineNumber,
                    tone = line.tone,
                    rawLocation = vehicle.location,
                    displayLocation = if (snapped) projection.point else vehicle.location,
                    isSnapped = snapped,
                    headingDegrees = if (snapped) projection.bearingDegrees else vehicle.fallbackHeadingDegrees,
                    routeProgressMeters = if (snapped) projection.progressMeters else null,
                    status = vehicle.status,
                    statusText = vehicle.statusText,
                    relation = vehicle.relation,
                    relationLabel = vehicle.relationLabel,
                    nextStopName = vehicle.nextStopName,
                    arrivalText = vehicle.arrivalText,
                    reportedTime = vehicle.reportedTime,
                    ageSeconds = vehicle.ageSeconds,
                    ageLabel = vehicle.ageLabel,
                )
            }
        } else {
            val summaryLocation = line.nearestVehicleLocation ?: continue
            val projection = if (!custom) {
                projectVehicleOntoRoute(summaryLocation, line, null, null)
            } else {
                null
            }
            val snapped = projection != null && projection.distanceMeters <= VEHICLE_SNAP_CORRIDOR_METERS
            val status = if (line.isLiveTelemetry) BusFixStatus.LIVE else BusFixStatus.CACHED
            result += BusMapVehicle(
                markerId = "summary:${line.lineId}",
                lineId = line.lineId,
                lineNumber = line.lineNumber,
                tone = line.tone,
                rawLocation = summaryLocation,
                displayLocation = if (snapped) projection.point else summaryLocation,
                isSnapped = snapped,
                headingDegrees = if (snapped) projection.bearingDegrees else null,
                routeProgressMeters = if (snapped) projection.progressMeters else null,
                status = status,
                statusText = if (line.isLiveTelemetry) "实时位置" else "上次位置",
                relation = if (line.isLiveTelemetry && line.stopsAway != null) {
                    if (line.stopsAway <= 1 && (line.etaMinutes == null || line.etaMinutes <= 1)) BusVehicleRelation.ARRIVING
                    else BusVehicleRelation.APPROACHING
                } else {
                    BusVehicleRelation.NEUTRAL
                },
                relationLabel = null,
                nextStopName = null,
                arrivalText = line.etaText,
                reportedTime = "",
                ageSeconds = null,
                ageLabel = null,
            )
        }
    }
    return result
}

private fun assignVehicleClusters(vehicles: List<BusMapVehicle>): List<BusMapVehicle> {
    if (vehicles.size <= 1) return vehicles
    val visited = BooleanArray(vehicles.size)
    val updated = vehicles.toMutableList()
    for (i in vehicles.indices) {
        if (visited[i]) continue
        val groupIndices = mutableListOf<Int>()
        val queue = ArrayDeque<Int>()
        queue.add(i)
        visited[i] = true
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            groupIndices += current
            for (j in vehicles.indices) {
                if (!visited[j] && geoDistanceMeters(vehicles[current].displayLocation, vehicles[j].displayLocation) <= VEHICLE_CLUSTER_RADIUS_METERS) {
                    visited[j] = true
                    queue.add(j)
                }
            }
        }
        if (groupIndices.size > 1) {
            val ordered = groupIndices.sortedWith(
                compareByDescending<Int> { vehicles[it].priorityOrder }.thenBy { vehicles[it].markerId }
            )
            ordered.forEachIndexed { idx, originalIndex ->
                updated[originalIndex] = updated[originalIndex].copy(
                    clusterIndex = idx,
                    clusterSize = ordered.size,
                )
            }
        }
    }
    return updated
}

private fun GeoPoint.onRoute(path: List<GeoPoint>): GeoPoint {
    val lonScale = METERS_PER_DEGREE * cos(latitude * PI / 180.0)
    var bestSquared = PLATFORM_RADIUS_METERS * PLATFORM_RADIUS_METERS
    var closest = this
    for (i in 1 until path.size) {
        val a = path[i - 1]
        val b = path[i]
        val x = (longitude - a.longitude) * lonScale
        val y = (latitude - a.latitude) * METERS_PER_DEGREE
        val dx = (b.longitude - a.longitude) * lonScale
        val dy = (b.latitude - a.latitude) * METERS_PER_DEGREE
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0.0) continue
        val fraction = ((x * dx + y * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val ex = x - fraction * dx
        val ey = y - fraction * dy
        val distanceSquared = ex * ex + ey * ey
        if (distanceSquared < bestSquared) {
            bestSquared = distanceSquared
            closest = GeoPoint(
                a.latitude + fraction * (b.latitude - a.latitude),
                a.longitude + fraction * (b.longitude - a.longitude),
                CoordinateSystem.WGS84,
            )
        }
    }
    return closest
}
