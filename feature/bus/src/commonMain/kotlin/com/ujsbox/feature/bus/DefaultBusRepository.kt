package com.ujsbox.feature.bus

import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

class BusRealtimeEndpointConfig(val url: String) {
    init { val parsed = Url(url); require(parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank() && parsed.user == null && parsed.password == null && parsed.parameters.isEmpty() && parsed.fragment.isEmpty()) }
}

@Serializable private data class Location(val latitude: Double, val longitude: Double, val coordinateSystem: CoordinateSystem)
@Serializable private data class VehicleLine(val lineId: String, val lineNumber: String, val directionLabel: String,
    val stopsAway: Int? = null, val etaMinutes: Int? = null, val nearestVehicleLocation: Location? = null,
    val stops: List<JsonElement> = emptyList()) {
    fun summary(live: Boolean): BusLineSummary? {
        val route = campusRoute() ?: return null
        val point = nearestVehicleLocation?.let {
            if (it.latitude !in -90.0..90.0 || it.longitude !in -180.0..180.0) return@let null
            val reported = GeoPoint(it.latitude, it.longitude, it.coordinateSystem)
            val wgs = if (it.coordinateSystem == CoordinateSystem.GCJ02) CoordinateConverter.gcj02ToWgs84(reported) else reported
            wgs.takeIf(UjsCampusMap.bounds::containsWgs84)
        }
        val distance = stopsAway?.takeIf { live && it >= 0 }
        val eta = etaMinutes?.takeIf { live && it >= 0 }
        return route.copy(stopsAway = distance, etaMinutes = eta, nearestVehicleLocation = point,
            isLiveTelemetry = live && (point != null || distance != null || eta != null))
    }

    private fun campusRoute(): BusLineSummary? {
        val label = lineNumber.filterNot(Char::isWhitespace)
        val campusLabel = label.startsWith("江苏大学") || label.startsWith("校内") || label.startsWith("校园巴士")
        val number = label.removePrefix("江苏大学").removePrefix("校内公交")
            .removePrefix("校园巴士").removePrefix("校内").removePrefix("原")
        campusCatalog.forEachIndexed { index, line ->
            if (number in setOf(line.lineNumber, line.lineId, "${index + 1}号线") ||
                (campusLabel && number == (index + 1).toString())) return line
        }
        // Generic campus labels need a known route ID or an unambiguous sequence of official stops.
        if (!campusLabel && label.matches(Regex("""(?i)[a-z]?\d+(?:路|号线)?"""))) return null
        if (campusLabel) campusCatalog.firstOrNull { it.lineId == lineId }?.let { return it }
        val names = stops.map { stop -> when (stop) {
            is JsonPrimitive -> stop.contentOrNull
            is JsonObject -> (stop["name"] as? JsonPrimitive)?.contentOrNull
            else -> null
        } }
        return campusCatalog.singleOrNull { route -> names.size >= (if (campusLabel) 2 else route.stops.size) &&
            route.stops.map { it.name }.windowed(names.size).any { it == names } }
    }
}
@Serializable private data class Feed(val lines: List<VehicleLine>) {
    fun campusLines(live: Boolean) = lines.mapNotNull { it.summary(live) }.distinctBy { it.lineId }
}

private fun wgs(lat: Double, lon: Double) = GeoPoint(lat, lon, CoordinateSystem.WGS84)
private val stopLocations = mapOf(
    "六食堂" to wgs(32.208360, 119.506745), "京江楼" to wgs(32.207352, 119.505272),
    "G区" to wgs(32.205516, 119.505774), "研究生院" to wgs(32.198918, 119.502687),
    "图书馆" to wgs(32.199477, 119.505626), "医学院" to wgs(32.198355, 119.507209),
    "三山楼" to wgs(32.198106, 119.509269), "五棵松" to wgs(32.197270, 119.513559),
    "流体中心" to wgs(32.198726, 119.511888), "三岔口" to wgs(32.200785, 119.510271)
)
private val dayLoop = listOf("京江楼", "G区", "耒耜大楼", "研究生院", "图书馆", "医学院", "材料学院", "三山楼", "五棵松", "流体中心", "三岔口", "C区8栋", "新1区", "D区9栋")
private fun campusLine(id: String, name: String, label: String, hours: String, names: List<String>) =
    BusLineSummary(id, name, label, null, null, null, names.mapIndexed { index, stop ->
        BusStopSummary("$id-$index", stop, stopLocations[stop.removeSuffix("（终点）")])
    }, hours)
internal val campusCatalog = listOf(
    campusLine("campus-boxue", "博学线", "原1号线 · 教学楼与图书馆方向环线 · 0.5元", "07:00 - 18:00", listOf("六食堂") + dayLoop + "六食堂（终点）"),
    campusLine("campus-qiushi", "求是线", "原2号线 · 宿舍区往五棵松与教学楼环线 · 0.5元", "07:00 - 18:00", listOf("六食堂") + dayLoop.reversed() + "六食堂（终点）"),
    campusLine("campus-mingde", "明德线", "原3号线 · 夜间往返线（六食堂↔五棵松）· 0.5元", "18:00 - 22:00",
        listOf("六食堂", "G区", "D区9栋", "新1区", "C区8栋", "三岔口", "流体中心", "五棵松"))
)

class DefaultBusRepository(private val transport: IsolatedHttpClient, private val cache: NamespacedCacheStore,
    private val endpoint: BusRealtimeEndpointConfig? = null) {
    init { require(transport.namespace == NetworkNamespace.BUS) }
    private val json = Json { ignoreUnknownKeys = true }
    suspend fun refresh(): BusUiState.Content {
        val source = endpoint ?: return BusUiState.Content(campusCatalog, inlineNotice = "显示江苏大学校内公交线路目录，尚未接入实时车辆定位。")
        val key = "feed:${source.url}"
        return try {
            val response = transport.client.get(source.url)
            check(response.status.isSuccess())
            val feed = json.decodeFromString<Feed>(response.bodyAsText())
            val lines = feed.campusLines(true)
            val snapshot = Feed(lines.map { line ->
                VehicleLine(line.lineId, line.lineNumber, line.directionLabel, nearestVehicleLocation =
                    line.nearestVehicleLocation?.let { Location(it.latitude, it.longitude, it.coordinateSystem) })
            })
            cache.write(StorageNamespace.BUS, key, json.encodeToString(snapshot))
            if (lines.isEmpty()) return BusUiState.Content(campusCatalog, inlineNotice = "实时源暂未返回校内公交车辆，当前显示校内线路目录。")
            BusUiState.Content(lines, isLiveTelemetry = lines.any { it.isLiveTelemetry }, inlineNotice = if (lines.none { it.isLiveTelemetry }) "当前无车辆上报。" else null)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            val previous = try { cache.read(StorageNamespace.BUS, key)?.let { json.decodeFromString<Feed>(it).campusLines(false).takeIf { lines -> lines.isNotEmpty() } } }
                catch (_: IllegalArgumentException) { null }
            BusUiState.Content(previous ?: campusCatalog, isOfflineCached = previous != null,
                inlineNotice = if (previous == null) "实时服务不可用，显示线路目录。" else "实时服务不可用，显示上次车辆位置。")
        }
    }
}
