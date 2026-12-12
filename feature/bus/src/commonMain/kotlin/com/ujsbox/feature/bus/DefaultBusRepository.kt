package com.ujsbox.feature.bus

import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

class BusRealtimeEndpointConfig(val url: String) {
    init { val parsed = Url(url); require(parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank() && parsed.user == null && parsed.password == null && parsed.parameters.isEmpty() && parsed.fragment.isEmpty()) }
}

@Serializable private data class Location(val latitude: Double, val longitude: Double, val coordinateSystem: CoordinateSystem)
@Serializable private data class VehicleLine(val lineId: String, val lineNumber: String, val directionLabel: String,
    val stopsAway: Int? = null, val etaMinutes: Int? = null, val nearestVehicleLocation: Location? = null,
    val stops: List<JsonElement> = emptyList()) {
    fun summary(live: Boolean, catalog: List<BusLineSummary>): BusLineSummary? {
        val official = campusRoute()
        val route = if (catalog === campusCatalog) official else {
            // An edited built-in line keeps its identity even when the feed uses a legacy line number.
            catalog.firstOrNull { it.lineId == lineId } ?: catalog.firstOrNull { it.lineId == official?.lineId }
                ?: catalog.singleOrNull { it.lineNumber == lineNumber && !lineNumber.any(Char::isDigit) }
        } ?: return null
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
    fun campusLines(live: Boolean, catalog: List<BusLineSummary>) = lines.mapNotNull { it.summary(live, catalog) }.distinctBy { it.lineId }
}

private fun wgs(lat: Double, lon: Double) = GeoPoint(lat, lon, CoordinateSystem.WGS84)
// WGS84 coordinates from tools/bus-route-editor/ujs-campus-bus-catalog-smoothed.json (© OpenStreetMap contributors).
private val stopLocations = mapOf(
    "六食堂" to wgs(32.208544, 119.506708),
    "京江楼" to wgs(32.207292, 119.505329),
    "G区" to wgs(32.205506, 119.505741),
    "耒耜大楼" to wgs(32.202393, 119.504076),
    "研究生院" to wgs(32.199824, 119.503914),
    "图书馆" to wgs(32.199517, 119.505699),
    "医学院" to wgs(32.198565, 119.508236),
    "材料学院" to wgs(32.198165, 119.50937),
    "三山楼" to wgs(32.197503, 119.510107),
    "五棵松" to wgs(32.197246, 119.513329),
    "流体中心" to wgs(32.197921, 119.511335),
    "三岔口" to wgs(32.200822, 119.510585),
    "C区8栋" to wgs(32.202966, 119.508879),
    "新1区" to wgs(32.205678, 119.510375),
    "D区9栋" to wgs(32.206961, 119.50916),
)

private val dayLoop = listOf("京江楼", "G区", "耒耜大楼", "研究生院", "图书馆", "医学院", "材料学院", "三山楼", "五棵松", "流体中心", "三岔口", "C区8栋", "新1区", "D区9栋")
private fun campusLine(id: String, name: String, label: String, hours: String, names: List<String>, routePath: List<GeoPoint>) =
    BusLineSummary(id, name, label, null, null, null, names.mapIndexed { index, stop ->
        BusStopSummary("$id-$index", stop, stopLocations.getValue(stop.removeSuffix("（终点）")))
    }, hours, routePath = routePath)
internal val campusCatalog = listOf(
    campusLine("campus-boxue", "博学线", "原1号线 · 教学楼与图书馆方向环线 · 0.5元", "07:00 - 18:00", listOf("六食堂") + dayLoop + "六食堂（终点）", boxueRoutePath),
    campusLine("campus-qiushi", "求是线", "原2号线 · 宿舍区往五棵松与教学楼环线 · 0.5元", "07:00 - 18:00", listOf("六食堂") + dayLoop.reversed() + "六食堂（终点）", boxueRoutePath.reversed()),
    campusLine("campus-mingde", "明德线", "原3号线 · 夜间往返线（六食堂↔五棵松）· 0.5元", "18:00 - 22:00",
        listOf("六食堂", "G区", "D区9栋", "新1区", "C区8栋", "三岔口", "流体中心", "五棵松",
            "流体中心", "三岔口", "C区8栋", "新1区", "D区9栋", "G区", "六食堂（终点）"), mingdeRoutePath)
)

@Serializable internal data class CustomBusCatalogJson(val version: Int = 1, val coordinateSystem: String = "WGS84", val lines: List<CustomBusLineJson>)
@Serializable internal data class CustomBusLineJson(val lineId: String, val lineNumber: String, val directionLabel: String = "",
    val serviceHours: String = "", val stops: List<CustomBusStopJson>, val routePath: List<CustomBusPointJson> = emptyList())
@Serializable internal data class CustomBusStopJson(val stopId: String = "", val name: String, val lat: Double? = null, val lon: Double? = null)
@Serializable internal data class CustomBusPointJson(val lat: Double, val lon: Double)

private const val customKey = "custom_campus_catalog.v1"
private const val autoStopKey = "auto_boarding_stop.v1"
private val catalogJson = Json { encodeDefaults = true }
private class CatalogError(message: String) : IllegalArgumentException(message)
private fun invalidCatalog(reason: String): Nothing = throw CatalogError(reason)
private fun decodeCatalog(raw: String): List<BusLineSummary> {
    val catalog = try { catalogJson.decodeFromString<CustomBusCatalogJson>(raw) }
        catch (_: IllegalArgumentException) { invalidCatalog("线路 JSON 格式错误") }
    if (catalog.version != 1) invalidCatalog("仅支持第 1 版线路目录")
    val system = CoordinateSystem.entries.find { it.name.equals(catalog.coordinateSystem, true) }
        ?: invalidCatalog("坐标系须为 WGS84 或 GCJ02")
    fun wgsPoint(lat: Double, lon: Double): GeoPoint {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) invalidCatalog("经纬度无效")
        val source = GeoPoint(lat, lon, system)
        val point = if (system == CoordinateSystem.GCJ02) CoordinateConverter.gcj02ToWgs84(source) else source
        if (point.latitude !in 32.185..32.220 || point.longitude !in 119.490..119.535) invalidCatalog("坐标超出江苏大学校园范围")
        return point
    }
    if (catalog.lines.isEmpty()) invalidCatalog("线路目录不能为空")
    val ids = mutableSetOf<String>()
    return catalog.lines.map { line ->
        val id = line.lineId.trim()
        if (id.isEmpty() || !ids.add(id)) invalidCatalog("线路标识不能为空或重复")
        if (line.lineNumber.isBlank() || line.stops.isEmpty()) invalidCatalog("每条线路须有名称和站点")
        val stops = line.stops.mapIndexed { index, stop ->
            if (stop.name.isBlank()) invalidCatalog("站点名称不能为空")
            val point = when {
                stop.lat == null && stop.lon == null -> null
                stop.lat != null && stop.lon != null -> wgsPoint(stop.lat, stop.lon)
                else -> invalidCatalog("站点经纬度须成对填写")
            }
            BusStopSummary(stop.stopId.ifBlank { "$id-$index" }, stop.name, point)
        }
        BusLineSummary(id, line.lineNumber, line.directionLabel, null, null, null, stops, line.serviceHours,
            routePath = line.routePath.map { wgsPoint(it.lat, it.lon) })
    }
}
private fun encodeCatalog(lines: List<BusLineSummary>) = catalogJson.encodeToString(CustomBusCatalogJson(lines = lines.map { line ->
    CustomBusLineJson(line.lineId, line.lineNumber, line.directionLabel, line.serviceHours,
        line.stops.map { CustomBusStopJson(it.stopId, it.name, it.location?.latitude, it.location?.longitude) },
        line.routePath.map { CustomBusPointJson(it.latitude, it.longitude) })
}))

class DefaultBusRepository(private val transport: IsolatedHttpClient, private val cache: NamespacedCacheStore,
    private val endpoint: BusRealtimeEndpointConfig? = null, private val diagnostics: DiagnosticLogStore? = null) {
    init { require(transport.namespace == NetworkNamespace.BUS) }
    internal fun autoStopEnabled() = cache.read(StorageNamespace.BUS, autoStopKey) == "true"
    internal fun setAutoStopEnabled(enabled: Boolean) = cache.write(StorageNamespace.BUS, autoStopKey, enabled.toString())
    private val json = Json { ignoreUnknownKeys = true }
    fun activeCatalog(): Pair<List<BusLineSummary>, Boolean> {
        val raw = cache.read(StorageNamespace.BUS, customKey)
        if (!raw.isNullOrEmpty()) try { return decodeCatalog(raw) to true } catch (_: CatalogError) {
            diagnostics?.record("Bus", "已保存的线路目录无效", DiagnosticLogLevel.WARN)
        }
        return campusCatalog to false
    }
    fun importCustomCatalog(rawJson: String): Result<List<BusLineSummary>> = try {
        val lines = decodeCatalog(rawJson)
        cache.write(StorageNamespace.BUS, customKey, encodeCatalog(lines))
        diagnostics?.record("Bus", "线路已导入 lines=${lines.size}")
        Result.success(lines)
    } catch (e: CatalogError) { Result.failure(e) }
      catch (_: Exception) { Result.failure(IllegalStateException("线路目录保存失败")) }

    fun resetCustomCatalog(): List<BusLineSummary> {
        // The cache only supports namespace-wide deletes. Clear just this record.
        cache.write(StorageNamespace.BUS, customKey, "")
        diagnostics?.record("Bus", "已恢复内置线路")
        return campusCatalog
    }
    fun exportActiveCatalogJson(): String = encodeCatalog(activeCatalog().first)

    // An explicitly configured HTTPS feed remains authoritative. Never send its data to LongYiXing.
    internal fun observeVehicles(catalog: BusUiState.Content, boardingStop: String?): Flow<BusUiState.Content> =
        if (endpoint == null) LongYiXing(transport).observe(catalog, boardingStop) else flowOf(catalog)

    suspend fun refresh(): BusUiState.Content {
        val (catalog, custom) = activeCatalog()
        fun merge(lines: List<BusLineSummary>) = if (!custom) lines else {
            val telemetry = lines.associateBy { it.lineId }
            catalog.map { telemetry[it.lineId] ?: it }
        }
        val source = endpoint ?: return BusUiState.Content(catalog, isCustomCatalog = custom, inlineNotice = "显示江苏大学校内公交线路目录。")
        val key = "feed:${source.url}"
        return try {
            val response = transport.client.get(source.url)
            check(response.status.isSuccess())
            val feed = json.decodeFromString<Feed>(response.bodyAsText())
            val lines = feed.campusLines(true, catalog)
            val snapshot = Feed(lines.map { line ->
                VehicleLine(line.lineId, line.lineNumber, line.directionLabel, nearestVehicleLocation =
                    line.nearestVehicleLocation?.let { Location(it.latitude, it.longitude, it.coordinateSystem) })
            })
            cache.write(StorageNamespace.BUS, key, json.encodeToString(snapshot))
            if (lines.isEmpty()) return BusUiState.Content(catalog, isCustomCatalog = custom, inlineNotice = "实时源暂未返回校内公交车辆，当前显示校内线路目录。")
            BusUiState.Content(merge(lines), isCustomCatalog = custom, isLiveTelemetry = lines.any { it.isLiveTelemetry }, inlineNotice = if (lines.none { it.isLiveTelemetry }) "当前无车辆上报。" else null)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            val previous = try { cache.read(StorageNamespace.BUS, key)?.let { json.decodeFromString<Feed>(it).campusLines(false, catalog).takeIf { lines -> lines.isNotEmpty() } } }
                catch (_: IllegalArgumentException) { null }
            BusUiState.Content(previous?.let(::merge) ?: catalog, isCustomCatalog = custom, isOfflineCached = previous != null,
                inlineNotice = if (previous == null) "实时服务不可用，显示线路目录。" else "实时服务不可用，显示上次车辆位置。")
        }
    }
}
