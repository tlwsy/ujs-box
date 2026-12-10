package com.ujsbox.feature.bus

import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class BusRealtimeEndpointConfig(val url: String) {
    init { val parsed = Url(url); require(parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank() && parsed.user == null && parsed.password == null && parsed.parameters.isEmpty() && parsed.fragment.isEmpty()) }
}

@Serializable private data class Location(val latitude: Double, val longitude: Double, val coordinateSystem: CoordinateSystem)
@Serializable private data class VehicleLine(val lineId: String, val lineNumber: String, val directionLabel: String,
    val stopsAway: Int? = null, val etaMinutes: Int? = null, val nearestVehicleLocation: Location? = null) {
    fun summary(live: Boolean): BusLineSummary {
        require(lineId.isNotBlank() && lineNumber.isNotBlank() && (stopsAway == null || stopsAway >= 0) && (etaMinutes == null || etaMinutes >= 0))
        val point = nearestVehicleLocation?.let { GeoPoint(it.latitude, it.longitude, it.coordinateSystem) }
        return BusLineSummary(lineId, lineNumber, directionLabel, stopsAway.takeIf { live }, etaMinutes.takeIf { live }, point,
            stops = catalog.firstOrNull { it.lineNumber == lineNumber }?.stops.orEmpty(),
            isLiveTelemetry = live && (point != null || stopsAway != null || etaMinutes != null))
    }
}
@Serializable private data class Feed(val lines: List<VehicleLine>)

// Published stop POIs BV10128224 and BV10845970 (GCJ-02).
private val campusGate = BusStopSummary("jsu-middle", "江苏大学中门", GeoPoint(32.193382,119.518824,CoordinateSystem.GCJ02))
private val rushan = BusStopSummary("rushan", "汝山", GeoPoint(32.195005,119.508898,CoordinateSystem.GCJ02))
private val nanshan = BusStopSummary("nanshan-west", "南山西入口", GeoPoint(32.161649,119.431433,CoordinateSystem.GCJ02))
private val catalog = listOf(
    Triple("D1", "江苏大学中门（历史线路，请核对站牌）", listOf(campusGate)),
    Triple("201", "途经汝山、江苏大学中门", listOf(rushan, campusGate)),
    Triple("202", "途经汝山、江苏大学中门", listOf(rushan, campusGate)),
    Triple("208", "途经汝山、江苏大学中门", listOf(rushan, campusGate)),
    Triple("218", "途经南山西入口", listOf(nanshan))
).map { (number, label, stops) -> BusLineSummary(number, number, label, null, null, null, stops) }

class DefaultBusRepository(private val transport: IsolatedHttpClient, private val cache: NamespacedCacheStore,
    private val endpoint: BusRealtimeEndpointConfig? = null) {
    init { require(transport.namespace == NetworkNamespace.BUS) }
    private val json = Json { ignoreUnknownKeys = true }
    suspend fun refresh(): BusUiState.Content {
        val source = endpoint ?: return BusUiState.Content(catalog, inlineNotice = "显示线路目录，尚未接入实时车辆数据。")
        val key = "feed:${source.url}"
        return try {
            val response = transport.client.get(source.url)
            check(response.status.isSuccess())
            val feed = json.decodeFromString<Feed>(response.bodyAsText())
            val lines = feed.lines.map { it.summary(true) }
            require(lines.map { it.lineId }.distinct().size == lines.size)
            cache.write(StorageNamespace.BUS, key, json.encodeToString(feed))
            BusUiState.Content(lines, isLiveTelemetry = lines.any { it.isLiveTelemetry }, inlineNotice = if (lines.none { it.isLiveTelemetry }) "当前无车辆上报。" else null)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            val previous = try { cache.read(StorageNamespace.BUS, key)?.let { json.decodeFromString<Feed>(it).lines.map { line -> line.summary(false) } } }
                catch (_: IllegalArgumentException) { null }
            BusUiState.Content(previous ?: catalog, isOfflineCached = previous != null,
                inlineNotice = if (previous == null) "实时服务不可用，显示线路目录。" else "实时服务不可用，显示上次车辆位置。")
        }
    }
}
