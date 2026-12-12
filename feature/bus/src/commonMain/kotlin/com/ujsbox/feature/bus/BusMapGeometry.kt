package com.ujsbox.feature.bus

import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import kotlin.math.PI
import kotlin.math.cos

/** Drawing data only. The ordered itinerary, boarding coordinates and GPS fixes stay untouched. */
data class BusMapPath(val pathId: String, val points: List<GeoPoint>)
data class BusMapGeometry(val paths: List<BusMapPath>, val stops: List<BusStopSummary>)

internal fun busMapGeometry(lines: List<BusLineSummary>, custom: Boolean): BusMapGeometry {
    val paths = mutableListOf<BusMapPath>()
    val stops = mutableListOf<BusStopSummary>()
    val seenStops = mutableSetOf<Pair<String, GeoPoint>>()
    val edges = mutableSetOf<Pair<GeoPoint, GeoPoint>>()
    for (line in lines) {
        val path = line.routePath
        // Opposite directions and return trips share road segments. Split at every skipped
        // edge: joining the remaining vertices would draw a shortcut across the campus.
        var start = 0
        fun emit(end: Int) {
            if (end > start) paths += BusMapPath("${line.lineId}:$start", path.subList(start, end + 1))
        }
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            if (a == b || (b to a) in edges || !edges.add(a to b)) {
                emit(i - 1)
                start = i
            }
        }
        emit(path.lastIndex)

        // An imported stop list alone is not a road shape. Show its markers without guessing.
        for ((index, stop) in line.stops.withIndex()) {
            val point = stop.location ?: continue
            val name = stop.name.removeSuffix("（终点）")
            if (!seenStops.add(name to point)) continue
            stops += BusStopSummary("${line.lineId}:$index", name, if (custom) point else point.onRoute(path))
        }
    }
    return BusMapGeometry(paths, stops)
}

// Only align built-in platform markers within the road corridor. Never move far-away stops,
// personal location fixes or actual vehicle reports to make a line look plausible.
private const val PLATFORM_RADIUS_METERS = 12.0
private const val METERS_PER_DEGREE = 6_371_000 * PI / 180

private fun GeoPoint.onRoute(path: List<GeoPoint>): GeoPoint {
    val lonScale = METERS_PER_DEGREE * cos(latitude * PI / 180)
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
            closest = GeoPoint(a.latitude + fraction * (b.latitude - a.latitude),
                a.longitude + fraction * (b.longitude - a.longitude), CoordinateSystem.WGS84)
        }
    }
    return closest
}
