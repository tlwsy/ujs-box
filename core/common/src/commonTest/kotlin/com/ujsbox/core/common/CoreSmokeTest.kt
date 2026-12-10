package com.ujsbox.core.common

import kotlin.math.abs
import kotlin.test.*

class CoreSmokeTest {
    @Test fun coordinateRoundTrip() {
        val original = GeoPoint(39.908823, 116.397470, CoordinateSystem.WGS84)
        val encoded = CoordinateConverter.wgs84ToGcj02(original)
        assertTrue(abs(encoded.longitude - 116.403714) < 0.00001)
        val decoded = CoordinateConverter.gcj02ToWgs84(encoded)
        assertTrue(abs(decoded.latitude - original.latitude) < 1e-7)
        assertTrue(abs(decoded.longitude - original.longitude) < 1e-7)
    }
    @Test fun configRetainsGoodSnapshotAndOverrides() {
        val config = RemoteConfigStore()
        val bus = config.availabilityFor(ModuleId.BUS)
        assertNull(config.applyJson("""{"modules":[{"key":"bus","active":false}]}"""))
        assertIs<ModuleAvailability.Maintenance>(bus.value)
        config.setModuleAvailabilityOverride(ModuleId.BUS, ModuleAvailability.Active)
        assertIs<DomainError.ParseFailure>(config.applyJson("{}"))
        assertEquals(ModuleAvailability.Active, bus.value)
        config.setModuleAvailabilityOverride(ModuleId.BUS, null)
        assertIs<ModuleAvailability.Maintenance>(bus.value)
    }
    @Test fun secretKeysDropWholeMessage() {
        for (key in "Cookie token password passwd Authorization ticket JSESSIONID CASTGC pwdEncryptSalt execution session lt captcha username studentId".split(' ')) {
            assertEquals("[REDACTED]", AppLogger.redact("$key: example; second=value"))
        }
    }
}
