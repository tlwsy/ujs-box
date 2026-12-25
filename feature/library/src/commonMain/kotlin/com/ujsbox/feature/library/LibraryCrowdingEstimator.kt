package com.ujsbox.feature.library

import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

object LibraryCrowdingEstimator {
    fun assess(
        isOpen: Boolean, seatsTotal: Int, seatsAvailable: Int,
        profile: HallCalibrationProfile = HallCalibrationProfile(null),
    ): LibraryCrowdingAssessment {
        val percent = if (isOpen && seatsTotal > 0) {
            ((seatsTotal - seatsAvailable.coerceIn(0, seatsTotal)) * 100L / seatsTotal).toInt()
        } else null
        val (level, label) = when {
            percent == null -> LibraryCrowdingLevel.CLOSED to "已闭馆"
            percent >= 90 -> LibraryCrowdingLevel.FULL to "爆满"
            percent >= 72 -> LibraryCrowdingLevel.CROWDED to "拥挤"
            percent >= 45 -> LibraryCrowdingLevel.MODERATE to "适中"
            else -> LibraryCrowdingLevel.RELAXED to "宽松"
        }
        val share = profile.reservedShareEstimate.takeIf { it > 0 && it <= 1 }
        val calibrated = profile.isCalibrated && share != null
        val note = if (calibrated) "根据已校准场馆的预约区实时占用分级，自由座位请以现场为准。"
            else "根据预约区实时占用分级，预约座位占比约 ${((share ?: 0.65) * 100).toInt()}%（估计值，未经核实），自由座位请以现场为准。"
        return LibraryCrowdingAssessment(
            level, label, percent,
            if (calibrated) CrowdingConfidence.CALIBRATED_REALTIME else CrowdingConfidence.COLD_START_ESTIMATE,
            note,
        )
    }

    internal fun overall(halls: List<LibraryHallSummary>): LibraryCrowdingAssessment {
        val open = halls.filter { it.isOpen }
        return assess(open.isNotEmpty(), open.sumOf { it.seatsTotal }, open.sumOf { it.seatsAvailable })
            .copy(reservedOccupancyPercent = null)
    }
}

@Serializable
internal data class LibraryCrowdingSample(
    val timestampEpochMillis: Long,
    val libId: Int,
    val seatsTotal: Int,
    val seatsUsed: Int,
    val seatsAvailable: Int,
    val weekday: Int,
    val hourOfDay: Int,
)

internal class LibrarySampleStore(private val cache: NamespacedCacheStore) {
    private val key = "library.crowding.samples.v1"

    // Called under the repository cache mutex. Never serialize a response or a reservation here.
    fun append(overview: LibraryCachedOverview) {
        val raw = cache.read(StorageNamespace.LIBRARY, key)
        val old = try {
            raw?.let { Json.decodeFromString<List<LibraryCrowdingSample>>(it) }.orEmpty()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
        val now = overview.updatedAtEpochMillis
        val local = Instant.fromEpochMilliseconds(now).toLocalDateTime(TimeZone.of("Asia/Shanghai"))
        val recent = old.filter { now - it.timestampEpochMillis < 900_000L }.mapTo(mutableSetOf()) { it.libId }
        val added = overview.halls.filter { recent.add(it.libId) }.map { hall ->
            LibraryCrowdingSample(now, hall.libId, hall.seatsTotal, hall.seatsUsed, hall.seatsAvailable,
                local.dayOfWeek.isoDayNumber, local.hour)
        }
        if (added.isNotEmpty()) cache.write(StorageNamespace.LIBRARY, key, Json.encodeToString((old + added).takeLast(500)))
    }
}
