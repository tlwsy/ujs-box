package com.ujsbox.feature.bus

import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import kotlin.math.hypot
import kotlin.test.*

class BusMapGeometryTest {
    private fun point(lat: Double, lon: Double) = GeoPoint(lat, lon, CoordinateSystem.WGS84)

    @Test fun closedTripsFollowStopsInOrderAndUseTheWukesongTurnaround() {
        for (line in campusCatalog) {
            val path = line.routePath
            assertEquals(path.first(), path.last(), line.lineId)
            assertTrue(path.any { it.longitude > 119.5136 }, "Missing turning circle: ${line.lineId}")
            // Verify stop order along the road, including both visits to the east side at night.
            var index = 0
            for (stop in line.stops) {
                val p = assertNotNull(stop.location)
                while (index < path.lastIndex && distanceToSegment(p, path[index], path[index + 1]) > 12) index++
                assertTrue(index < path.lastIndex, "${line.lineNumber} missed ${stop.name}")
            }
        }
        val night = campusCatalog.single { it.lineId == "campus-mingde" }
        assertEquals(listOf("六食堂", "G区", "D区9栋", "新1区", "C区8栋", "三岔口", "流体中心", "五棵松",
            "流体中心", "三岔口", "C区8栋", "新1区", "D区9栋", "G区", "六食堂（终点）"), night.stops.map { it.name })
    }

    @Test fun correctedStopsAreOnEveryServedRouteBeforeDisplaySnapping() {
        for ((name, expectedVisits) in mapOf("医学院" to 2, "流体中心" to 4)) {
            val positions = campusCatalog.flatMap { line ->
                line.stops.filter { it.name == name }.map { stop ->
                    val position = assertNotNull(stop.location)
                    val distance = line.routePath.zipWithNext { a, b -> distanceToSegment(position, a, b) }.min()
                    assertTrue(distance < 0.1, "${line.lineNumber} $name: $distance m")
                    position
                }
            }
            assertEquals(expectedVisits, positions.size)
            assertEquals(1, positions.distinct().size)
        }
    }

    private fun distanceToSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val dx = (b.longitude - a.longitude) * 94_200
        val dy = (b.latitude - a.latitude) * 111_000
        val x = (p.longitude - a.longitude) * 94_200
        val y = (p.latitude - a.latitude) * 111_000
        val length = hypot(dx, dy)
        assertTrue(length > 0)
        val dot = x * dx + y * dy
        return when {
            dot <= 0 -> hypot(x, y)
            dot >= length * length -> hypot(x - dx, y - dy)
            else -> kotlin.math.abs(x * dy - y * dx) / length
        }
    }

    @Test fun mapUsesEveryVisibleRoadOncePerLineWithoutBridgingSkippedEdges() {
        val state = BusUiState.Content(campusCatalog)
        for (id in listOf(null, "campus-mingde", "campus-boxue", "campus-qiushi", "missing")) {
            val content = state.copy(selectedLineId = id)
            val geometry = content.mapGeometry
            for (line in content.lines) {
                val linePaths = geometry.paths.filter { it.lineId == line.lineId }
                val expected = line.routePath.zipWithNext(::setOf).toSet()
                val drawn = linePaths.flatMap { it.points.zipWithNext(::setOf) }
                assertEquals(expected, drawn.toSet(), "$id:${line.lineId}")
                assertEquals(expected.size, drawn.size, "$id:${line.lineId}")
            }
            assertEquals(geometry.paths.size, geometry.paths.distinctBy { it.pathId }.size)
            assertTrue(geometry.paths.all { it.points.size >= 2 })
            assertEquals(content.mapLines.flatMap { it.stops }.distinctBy { it.location }.size, geometry.stops.size)
        }
        val overview = state.mapGeometry
        assertEquals(15, overview.stops.size)
        assertTrue(overview.paths.any { it.lineId == "campus-mingde" })
        // In overview mode, 博学线 and 求是线 receive opposite parallel lateral offsets.
        assertTrue(overview.paths.filter { it.lineId == "campus-boxue" }.all { it.lateralOffsetSign == -1 })
        assertTrue(overview.paths.filter { it.lineId == "campus-qiushi" }.all { it.lateralOffsetSign == 1 })
        // When a single line is selected, it centers and highlights while others dim.
        val focused = state.copy(selectedLineId = "campus-boxue").mapGeometry
        assertTrue(focused.paths.filter { it.lineId == "campus-boxue" }.all { it.isHighlighted && !it.isDimmed && it.lateralOffsetSign == 0 })
        assertTrue(focused.paths.filter { it.lineId != "campus-boxue" }.all { !it.isHighlighted && it.isDimmed })
        // One-way ring routes emit direction arrows clear of stops.
        assertTrue(focused.arrows.isNotEmpty())
        assertTrue(focused.arrows.all { it.lineId == "campus-boxue" && it.bearingDegrees in 0.0..<360.0 })
    }

    @Test fun markersProjectToSegmentsOnlyWithinTheCorridorAndNeverAlterRealCoordinates() {
        val a = point(32.20, 119.505)
        val b = point(32.20, 119.507)
        val near = point(32.20008, 119.506)
        val far = point(32.2003, 119.506)
        val stops = listOf(BusStopSummary("a", "站1", near), BusStopSummary("b", "站2", far))
        val line = campusCatalog.first().copy(stops = stops, routePath = listOf(a, a, b), nearestVehicleLocation = near)
        val state = BusUiState.Content(listOf(line))
        assertEquals(listOf(point(32.2, 119.506), far), state.mapGeometry.stops.map { it.location })
        assertEquals(near, line.stops.first().location)
        assertEquals(near, state.mapLines.single().nearestVehicleLocation)
        assertEquals(listOf(a, b), state.mapGeometry.paths.single().points)
        val custom = state.copy(isCustomCatalog = true)
        assertEquals(listOf(near, far), custom.mapGeometry.stops.map { it.location })
        for (path in listOf(emptyList(), listOf(a), listOf(a, a))) {
            val markersOnly = custom.copy(lines = listOf(line.copy(routePath = path))).mapGeometry
            assertTrue(markersOnly.paths.isEmpty())
            assertEquals(2, markersOnly.stops.size)
        }
    }
}
