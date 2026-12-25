package com.ujsbox.feature.library

import kotlin.test.*

class LibraryCrowdingEstimatorTest {
    @Test fun exactThresholdsAndConfidence() {
        val expected = mapOf(
            0 to LibraryCrowdingLevel.RELAXED, 44 to LibraryCrowdingLevel.RELAXED,
            45 to LibraryCrowdingLevel.MODERATE, 71 to LibraryCrowdingLevel.MODERATE,
            72 to LibraryCrowdingLevel.CROWDED, 89 to LibraryCrowdingLevel.CROWDED,
            90 to LibraryCrowdingLevel.FULL, 100 to LibraryCrowdingLevel.FULL,
        )
        for ((used, level) in expected) {
            val result = LibraryCrowdingEstimator.assess(true, 100, 100 - used)
            assertEquals(level, result.level)
            assertEquals(used, result.reservedOccupancyPercent)
            assertEquals(CrowdingConfidence.COLD_START_ESTIMATE, result.confidence)
            assertTrue(listOf("65%", "未经核实", "现场").all { it in result.confidenceNote })
        }
        assertEquals(LibraryCrowdingLevel.CLOSED, LibraryCrowdingEstimator.assess(false, 100, 0).level)
        assertEquals(LibraryCrowdingLevel.CLOSED, LibraryCrowdingEstimator.assess(true, 0, 0).level)
        assertEquals(LibraryCrowdingLevel.RELAXED, LibraryCrowdingEstimator.assess(true, 1000, 551).level)
        val overall = LibraryCrowdingEstimator.overall(LibraryFixtures.overview(0).summary.halls)
        assertNull(overall.reservedOccupancyPercent)
        assertEquals(CrowdingConfidence.CALIBRATED_REALTIME,
            LibraryCrowdingEstimator.assess(true, 50, 15, HallCalibrationProfile(1, 0.8, true)).confidence)
    }
}
