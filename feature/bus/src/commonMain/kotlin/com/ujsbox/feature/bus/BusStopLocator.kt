package com.ujsbox.feature.bus

import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

data class BusLocationRequest(val requestId: Int, val askPermission: Boolean)
enum class BusLocationIssue(val explanation: String) {
    DENIED("请在系统设置中允许定位"), DISABLED("系统定位服务未开启"), UNAVAILABLE("暂时无法定位"),
    TIMEOUT("定位超时"), STALE("定位结果已过期"), IMPRECISE("定位精度不足，请开启精确位置"),
    AMBIGUOUS("附近有多个站点，无法准确区分"), OUTSIDE("附近没有校内公交站"),
    NO_STOPS("当前线路缺少可用站点坐标"),
}
data class BusNearbyState(
    val automatic: Boolean = false,
    val request: BusLocationRequest? = null,
    val distanceMeters: Int? = null,
    val issue: BusLocationIssue? = null,
    val preferenceError: Boolean = false,
) {
    val walkingMinutesToStop: Int? get() = distanceMeters?.let { meters ->
        (meters / 75.0).roundToInt().coerceAtLeast(1)
    }
    val notice: String? get() = when {
        request != null -> "正在查找最近的公交站…"
        issue != null -> "${issue.explanation}，可手动选站。"
        preferenceError -> "自动选站设置未能保存，请稍后重试。"
        distanceMeters != null -> {
            val walk = walkingMinutesToStop?.let { " · 步行约 $it 分钟" }.orEmpty()
            "已自动选站 · 距本站约 $distanceMeters 米$walk"
        }
        else -> null
    }
}

/** Local, single-use WGS84 fix. Only the stop name enters the existing arrival flow. */
internal class BusStopLocator(private val scope: CoroutineScope, private val repository: DefaultBusRepository?) {
    private val selected = MutableStateFlow<String?>(null)
    val boardingStop = selected.asStateFlow()
    private val current = MutableStateFlow(BusNearbyState())
    val state = current.asStateFlow()
    private var initialized = false
    private var sequence = 0
    private var timeout: Job? = null
    private var save: Job? = null

    suspend fun setAvailable(available: Boolean) {
        if (!available) {
            timeout?.cancel()
            if (current.value.automatic) selected.value = null
            current.value = BusNearbyState(automatic = current.value.automatic)
            return
        }
        if (!initialized) {
            val saved = try {
                withContext(Dispatchers.Default) { repository?.autoStopEnabled() == true }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { current.value = BusNearbyState(preferenceError = true); false }
            if (initialized) return // A manual action won while storage was being read.
            initialized = true
            if (!saved) return
        } else {
            // Opt-in can precede the availability collector. Going unavailable clears both fields.
            val nearby = current.value
            if (!nearby.automatic || nearby.request != null || nearby.distanceMeters != null) return
        }
        begin(askPermission = false)
    }

    fun enable() {
        if (current.value.request != null) return
        rememberMode(true)
        begin(askPermission = true)
    }

    fun selectManually(name: String?) {
        timeout?.cancel()
        rememberMode(false)
        current.value = BusNearbyState()
        selected.value = name
    }

    fun invalidateCatalog() {
        if (current.value.automatic) begin(askPermission = false)
    }

    private fun begin(askPermission: Boolean) {
        timeout?.cancel()
        val request = BusLocationRequest(++sequence, askPermission)
        current.value = BusNearbyState(automatic = true, request = request)
        selected.value = null
        timeout = scope.launch {
            delay(20_000)
            fail(request.requestId, BusLocationIssue.TIMEOUT)
        }
    }

    private fun rememberMode(automatic: Boolean) {
        if (initialized && current.value.automatic == automatic && !current.value.preferenceError) return
        initialized = true
        val previous = save
        save = scope.launch {
            previous?.join()
            try {
                withContext(Dispatchers.Default) { repository?.setAutoStopEnabled(automatic) }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { current.value = current.value.copy(preferenceError = true) }
        }
    }

    fun fail(requestId: Int, issue: BusLocationIssue) {
        if (requestId != current.value.request?.requestId) return
        timeout?.cancel()
        if (issue == BusLocationIssue.DENIED) rememberMode(false)
        current.value = current.value.copy(request = null, automatic = issue != BusLocationIssue.DENIED, issue = issue)
    }

    fun accept(fix: BusUiEvent.LocationFix, lines: List<BusLineSummary>, stops: List<String>) {
        if (fix.requestId != current.value.request?.requestId) return
        fun reject(issue: BusLocationIssue) = fail(fix.requestId, issue)
        if (fix.ageSeconds !in -5.0..60.0) return reject(BusLocationIssue.STALE)
        if (fix.accuracyMeters !in 0.0..100.0) return reject(BusLocationIssue.IMPRECISE)
        if (fix.latitude !in -90.0..90.0 || fix.longitude !in -180.0..180.0) return reject(BusLocationIssue.UNAVAILABLE)
        val point = GeoPoint(fix.latitude, fix.longitude, CoordinateSystem.WGS84)
        if (!UjsCampusMap.bounds.containsWgs84(point)) return reject(BusLocationIssue.OUTSIDE)

        // The same physical stop appears on several lines and at both ends of a loop.
        val candidates = lines.flatMap { it.stops }.mapNotNull { stop ->
            val name = stop.name.removeSuffix("（终点）")
            val location = stop.location ?: return@mapNotNull null
            if (name !in stops || !UjsCampusMap.bounds.containsWgs84(location)) return@mapNotNull null
            name to distanceMeters(point, location)
        }.sortedBy { it.second }.distinctBy { it.first }
        val (name, distance) = candidates.firstOrNull() ?: return reject(BusLocationIssue.NO_STOPS)
        if (distance > 500) return reject(BusLocationIssue.OUTSIDE)
        if (candidates.size > 1 && candidates[1].second - distance <= fix.accuracyMeters) {
            return reject(BusLocationIssue.AMBIGUOUS)
        }
        timeout?.cancel()
        selected.value = name
        current.value = current.value.copy(request = null, distanceMeters = distance.roundToInt())
    }
}

// Local tangent-plane distance is sufficient within the campus bounds.
private fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
    val latitude = (a.latitude + b.latitude) * PI / 360
    return hypot(a.latitude - b.latitude, (a.longitude - b.longitude) * cos(latitude)) * (6_371_000 * PI / 180)
}
