package com.ujsbox.core.common

import kotlin.math.abs
import kotlin.test.*

class RemoteConfigValidationTest {
    @Test
    fun rejectInvalidUrlsDuplicatesAndUnknownModulesWhilePreservingSnapshot() {
        val store = RemoteConfigStore()
        val initialError = store.applyJson(
            """
            {
              "modules": [
                {
                  "key": "bus",
                  "active": false,
                  "title": "公交维护",
                  "message": "系统升级中",
                  "originalServiceUrl": "https://bus.example.edu.cn/app"
                }
              ]
            }
            """.trimIndent()
        )
        assertNull(initialError)
        val expectedSnapshot = store.snapshot.value
        val busAvailability = store.availabilityFor(ModuleId.BUS)
        assertIs<ModuleAvailability.Maintenance>(busAvailability.value)

        // Non-HTTPS URLs: http:// and javascript:
        val httpError = store.applyJson(
            """
            {
              "modules": [
                {
                  "key": "bus",
                  "active": false,
                  "title": "降级",
                  "message": "HTTP 地址应被拒绝",
                  "originalServiceUrl": "http://bus.example.edu.cn/app"
                }
              ]
            }
            """.trimIndent()
        )
        assertIs<DomainError.ParseFailure>(httpError)
        assertEquals(expectedSnapshot, store.snapshot.value)

        val jsError = store.applyJson(
            """
            {
              "modules": [
                {
                  "key": "pangguai",
                  "active": false,
                  "title": "降级",
                  "message": "JS 协议应被拒绝",
                  "originalServiceUrl": "javascript:alert(1)"
                }
              ]
            }
            """.trimIndent()
        )
        assertIs<DomainError.ParseFailure>(jsError)
        assertEquals(expectedSnapshot, store.snapshot.value)

        // Duplicate module keys
        val duplicateError = store.applyJson(
            """
            {
              "modules": [
                { "key": "academic", "active": true },
                { "key": "academic", "active": false, "title": "重复", "message": "重复键" }
              ]
            }
            """.trimIndent()
        )
        assertIs<DomainError.ParseFailure>(duplicateError)
        assertEquals(expectedSnapshot, store.snapshot.value)

        // Unknown module keys
        val unknownError = store.applyJson(
            """
            {
              "modules": [
                { "key": "unknown_module", "active": false, "title": "未知", "message": "未知模块" }
              ]
            }
            """.trimIndent()
        )
        assertIs<DomainError.ParseFailure>(unknownError)
        assertEquals(expectedSnapshot, store.snapshot.value)
        assertEquals(
            ModuleAvailability.Maintenance(MaintenanceNotice("公交维护", "系统升级中", "https://bus.example.edu.cn/app")),
            busAvailability.value
        )
    }

    @Test
    fun zhenjiangCampusCoordinatesRoundTrip() {
        val original = GeoPoint(32.2015, 119.5125, CoordinateSystem.WGS84)
        val gcj = CoordinateConverter.wgs84ToGcj02(original)
        assertEquals(CoordinateSystem.GCJ02, gcj.coordinateSystem)
        assertNotEquals(original.latitude, gcj.latitude)
        assertNotEquals(original.longitude, gcj.longitude)

        val roundTripped = CoordinateConverter.gcj02ToWgs84(gcj)
        assertEquals(CoordinateSystem.WGS84, roundTripped.coordinateSystem)
        assertTrue(abs(roundTripped.latitude - original.latitude) < 1e-6)
        assertTrue(abs(roundTripped.longitude - original.longitude) < 1e-6)
    }
}
