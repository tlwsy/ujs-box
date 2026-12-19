package com.ujsbox.feature.bus

import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import kotlin.math.abs
import kotlin.test.*

class BusVehicleProjectionTest {
    private fun wgs(lat: Double, lon: Double) = GeoPoint(lat, lon, CoordinateSystem.WGS84)

    @Test
    fun snapsWithinCorridorPreservesRawLocationAndRejectsFarOffRouteFixes() {
        val boxue = campusCatalog.single { it.lineId == "campus-boxue" }
        val onRouteAnchor = boxue.routePath[10]
        val nearPoint = wgs(onRouteAnchor.latitude + 0.00012, onRouteAnchor.longitude) // ~13m north
        val farPoint = wgs(onRouteAnchor.latitude + 0.0009, onRouteAnchor.longitude) // ~100m north

        val nearVehicle = BusVehicleSummary("8821:near", nearPoint, "08:00:00", "京江楼", status = BusFixStatus.LIVE)
        val farVehicle = BusVehicleSummary(
            markerId = "8821:far",
            location = farPoint,
            reportedTime = "08:00:00",
            nextStopName = "京江楼",
            status = BusFixStatus.LIVE,
            fallbackHeadingDegrees = 123.0,
        )
        val line = boxue.copy(vehicles = listOf(nearVehicle, farVehicle), isLiveTelemetry = true)
        val geometry = BusUiState.Content(listOf(line)).mapGeometry

        val nearMapped = geometry.vehicles.single { it.markerId == "8821:near" }
        assertTrue(nearMapped.isSnapped)
        assertEquals(nearPoint, nearMapped.rawLocation)
        assertTrue(geoDistanceMeters(nearMapped.displayLocation, nearPoint) <= 35.0)
        assertNotNull(nearMapped.headingDegrees)
        assertNotNull(nearMapped.routeProgressMeters)

        val farMapped = geometry.vehicles.single { it.markerId == "8821:far" }
        assertFalse(farMapped.isSnapped)
        assertEquals(farPoint, farMapped.rawLocation)
        assertEquals(farPoint, farMapped.displayLocation)
        assertEquals(123.0, farMapped.headingDegrees)
        assertNull(farMapped.routeProgressMeters)
    }

    @Test
    fun oppositeLoopLinesYieldOppositeHeadingsAtSameRoadPoint() {
        val boxue = campusCatalog.single { it.lineId == "campus-boxue" }
        val qiushi = campusCatalog.single { it.lineId == "campus-qiushi" }
        val anchor = boxue.routePath[boxue.routePath.size / 3]

        val v1 = BusVehicleSummary("8821:v1", anchor, "08:05:00", null)
        val v2 = BusVehicleSummary("8822:v2", anchor, "08:05:00", null)
        val geometry = BusUiState.Content(
            listOf(
                boxue.copy(vehicles = listOf(v1), isLiveTelemetry = true),
                qiushi.copy(vehicles = listOf(v2), isLiveTelemetry = true),
            )
        ).mapGeometry

        val h1 = assertNotNull(geometry.vehicles.single { it.markerId == "8821:v1" }.headingDegrees)
        val h2 = assertNotNull(geometry.vehicles.single { it.markerId == "8822:v2" }.headingDegrees)
        val diff = abs(shortestAngleDelta(h1, h2))
        assertTrue(diff > 150.0, "Expected opposite bearings for boxue ($h1) vs qiushi ($h2), diff=$diff")
    }

    @Test
    fun mingdeUsesNextStopIndexToDistinguishOutboundAndReturnHeadings() {
        val mingde = campusCatalog.single { it.lineId == "campus-mingde" }
        val sharedRoadPoint = mingde.stops.first { it.name == "三岔口" }.location!!
        val outbound = BusVehicleSummary("8823:out", sharedRoadPoint, "19:00:00", "流体中心", nextStopIndex = 6)
        val inbound = BusVehicleSummary("8823:in", sharedRoadPoint, "19:00:00", "C区8栋", nextStopIndex = 11)

        val geometry = BusUiState.Content(
            listOf(mingde.copy(vehicles = listOf(outbound, inbound), isLiveTelemetry = true))
        ).mapGeometry

        val hOut = assertNotNull(geometry.vehicles.single { it.markerId == "8823:out" }.headingDegrees)
        val hIn = assertNotNull(geometry.vehicles.single { it.markerId == "8823:in" }.headingDegrees)
        val diff = abs(shortestAngleDelta(hOut, hIn))
        assertTrue(diff > 150.0, "Expected outbound ($hOut) and return ($hIn) headings to oppose, diff=$diff")
    }

    @Test
    fun nearbyVehiclesFormStableClusterIndicesAndSeparateFarVehicles() {
        val boxue = campusCatalog.single { it.lineId == "campus-boxue" }
        val p1 = boxue.routePath[5]
        val p2 = wgs(p1.latitude + 0.00005, p1.longitude + 0.00005) // ~7m away
        val p3 = boxue.routePath[boxue.routePath.size / 2] // far away

        val line = boxue.copy(
            vehicles = listOf(
                BusVehicleSummary("8821:a", p1, "08:00:00", null, relation = BusVehicleRelation.ARRIVING),
                BusVehicleSummary("8821:b", p2, "08:00:00", null, relation = BusVehicleRelation.PASSED),
                BusVehicleSummary("8821:c", p3, "08:00:00", null, relation = BusVehicleRelation.APPROACHING),
            ),
            isLiveTelemetry = true,
        )
        val vehicles = BusUiState.Content(listOf(line)).mapGeometry.vehicles
        val a = vehicles.single { it.markerId == "8821:a" }
        val b = vehicles.single { it.markerId == "8821:b" }
        val c = vehicles.single { it.markerId == "8821:c" }

        assertEquals(2, a.clusterSize)
        assertEquals(2, b.clusterSize)
        assertEquals(0, a.clusterIndex) // higher priority gets index 0
        assertEquals(1, b.clusterIndex)
        assertEquals(1, c.clusterSize)
        assertEquals(0, c.clusterIndex)
    }

    @Test
    fun interpolatesAlongClosedRouteAndWrapsAnglesCleanly() {
        val boxue = campusCatalog.single { it.lineId == "campus-boxue" }
        val total = routeLengthMeters(boxue.routePath)
        assertTrue(total > 2000.0)
        val start = assertNotNull(interpolatePointOnRoute(boxue.routePath, 0.0))
        val wrapped = assertNotNull(interpolatePointOnRoute(boxue.routePath, total))
        assertTrue(geoDistanceMeters(start.location, wrapped.location) < 1.0)
        assertEquals(10.0, shortestAngleDelta(355.0, 5.0), 0.001)
        assertEquals(-10.0, shortestAngleDelta(5.0, 355.0), 0.001)
    }

    @Test
    fun evaluatesServicePeriodAndWalkingMinutesAccurately() {
        assertEquals(BusServicePeriod.OFF_HOURS, evaluateBusServicePeriod("07:00 - 18:00", 6 * 60 + 30))
        assertEquals(BusServicePeriod.OPERATING, evaluateBusServicePeriod("07:00 - 18:00", 12 * 60))
        assertEquals(BusServicePeriod.CLOSING_SOON, evaluateBusServicePeriod("07:00 - 18:00", 17 * 60 + 45))
        assertEquals(BusServicePeriod.OFF_HOURS, evaluateBusServicePeriod("07:00 - 18:00", 18 * 60 + 1))
        assertEquals(1, BusNearbyState(distanceMeters = 12).walkingMinutesToStop)
        assertEquals(4, BusNearbyState(distanceMeters = 300).walkingMinutesToStop)
    }
}
