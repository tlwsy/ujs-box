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
    "耒耜大楼" to wgs(32.203554, 119.505534),
    "研究生院" to wgs(32.199824, 119.503914),
    "图书馆" to wgs(32.199517, 119.505699),
    "医学院" to wgs(32.198564, 119.508346),
    "材料学院" to wgs(32.198165, 119.50937),
    "三山楼" to wgs(32.197503, 119.510107),
    "五棵松" to wgs(32.197246, 119.513329),
    "流体中心" to wgs(32.197921, 119.511398),
    "三岔口" to wgs(32.200822, 119.510585),
    "C区8栋" to wgs(32.202966, 119.508879),
    "新1区" to wgs(32.205678, 119.510375),
    "D区9栋" to wgs(32.206961, 119.50916),
)

private fun pts(vararg coords: Double): List<GeoPoint> {
    require(coords.size % 2 == 0)
    return List(coords.size / 2) { index -> wgs(coords[index * 2], coords[index * 2 + 1]) }
}

private val boxueRoutePath: List<GeoPoint> = pts(
    32.208519, 119.506685, 32.20823, 119.50665, 32.208165, 119.506619,
    32.208073, 119.506539, 32.207953, 119.50638, 32.207779, 119.506052,
    32.207423, 119.505463, 32.207369, 119.505388, 32.207269, 119.505297,
    32.207158, 119.505255, 32.206725, 119.505222, 32.206574, 119.505226,
    32.206281, 119.505274, 32.206073, 119.505361, 32.205294, 119.505877,
    32.205121, 119.505951, 32.204924, 119.505994, 32.204717, 119.505998,
    32.204601, 119.505977, 32.204129, 119.505855, 32.203865, 119.505742,
    32.203596, 119.505575, 32.203311, 119.505306, 32.201922, 119.503402,
    32.201673, 119.503157, 32.201253, 119.502874, 32.201086, 119.502792,
    32.200908, 119.502736, 32.200778, 119.502718, 32.200587, 119.502731,
    32.200303, 119.502846, 32.20016, 119.502958, 32.200021, 119.503123,
    32.199957, 119.503225, 32.199869, 119.503466, 32.199843, 119.503645,
    32.19981, 119.504162, 32.199719, 119.504795, 32.199672, 119.505079,
    32.199468, 119.50585, 32.199418, 119.506186, 32.199409, 119.506592,
    32.199431, 119.506989, 32.199635, 119.508231, 32.199606, 119.508251,
    32.198207, 119.508231, 32.198193, 119.508245, 32.198177, 119.50839,
    32.198166, 119.509488, 32.198153, 119.509522, 32.19811, 119.509548,
    32.19803, 119.509555, 32.197593, 119.509555, 32.197562, 119.50962,
    32.197411, 119.510876, 32.197213, 119.512731, 32.197212, 119.512937,
    32.197239, 119.513287, 32.197212, 119.512937, 32.197213, 119.512731,
    32.197344, 119.511488, 32.197357, 119.511395, 32.197387, 119.51133,
    32.198179, 119.511339, 32.198928, 119.51132, 32.199229, 119.511278,
    32.20041, 119.510966, 32.20056, 119.510878, 32.200634, 119.510807,
    32.200781, 119.510609, 32.200834, 119.510515, 32.200945, 119.510182,
    32.201048, 119.51002, 32.201228, 119.509883, 32.201566, 119.509734,
    32.201927, 119.509526, 32.201962, 119.509474, 32.202098, 119.509126,
    32.202151, 119.509064, 32.202262, 119.509015, 32.203097, 119.508815,
    32.203481, 119.508752, 32.203755, 119.508746, 32.203991, 119.508793,
    32.204142, 119.508868, 32.204464, 119.509124, 32.20577, 119.510413,
    32.205846, 119.510551, 32.205902, 119.510933, 32.206562, 119.510782,
    32.206656, 119.510747, 32.206719, 119.510706, 32.207055, 119.510341,
    32.207098, 119.510288, 32.207132, 119.510203, 32.206832, 119.50843,
    32.206839, 119.50839, 32.206893, 119.508347, 32.207975, 119.506977,
    32.208117, 119.506784, 32.20817, 119.506646, 32.208191, 119.506634,
    32.208316, 119.506671, 32.20852, 119.506685,
)

private val mingdeRoutePath: List<GeoPoint> = pts(
    32.208545, 119.506687, 32.208264, 119.506661, 32.208178, 119.506625,
    32.208073, 119.506539, 32.207953, 119.50638, 32.207779, 119.506052,
    32.207369, 119.505388, 32.207234, 119.505278, 32.20709, 119.505242,
    32.206563, 119.505226, 32.206281, 119.505274, 32.206177, 119.505309,
    32.205849, 119.505502, 32.205274, 119.505888, 32.205017, 119.505978,
    32.204717, 119.505998, 32.204197, 119.505873, 32.204145, 119.505877,
    32.204084, 119.506024, 32.20393, 119.506576, 32.20388, 119.50682,
    32.203872, 119.507481, 32.203887, 119.507534, 32.2044, 119.507869,
    32.205821, 119.508517, 32.205959, 119.508554, 32.206151, 119.508555,
    32.206807, 119.508405, 32.206831, 119.50843, 32.207131, 119.510197,
    32.207097, 119.510279, 32.206752, 119.510672, 32.206663, 119.510744,
    32.206562, 119.510782, 32.205903, 119.510932, 32.205853, 119.510569,
    32.205823, 119.51049, 32.205757, 119.5104, 32.204464, 119.509124,
    32.204142, 119.508868, 32.203991, 119.508793, 32.203755, 119.508746,
    32.203481, 119.508752, 32.203097, 119.508815, 32.202279, 119.509011,
    32.202191, 119.509041, 32.202123, 119.509089, 32.202067, 119.50919,
    32.201971, 119.50945, 32.201914, 119.509535, 32.201566, 119.509734,
    32.201228, 119.509883, 32.201029, 119.510038, 32.200934, 119.510204,
    32.200833, 119.510516, 32.200797, 119.510587, 32.200634, 119.510807,
    32.20056, 119.510878, 32.20041, 119.510966, 32.199229, 119.511278,
    32.198928, 119.51132, 32.198179, 119.511339, 32.197387, 119.51133,
    32.197357, 119.511395, 32.197344, 119.511488, 32.197213, 119.512731,
    32.197212, 119.512937, 32.197242, 119.513329,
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
        listOf("六食堂", "G区", "D区9栋", "新1区", "C区8栋", "三岔口", "流体中心", "五棵松"), mingdeRoutePath)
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
