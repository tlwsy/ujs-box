package com.ujsbox.feature.bus

import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.GeoPoint
import com.ujsbox.core.network.IsolatedHttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// Fixed public, read-only URL used by the map page. Never forward userNo, coordinates or catalog input.
private const val LINE_BUS = "http://121.40.11.192:8080/lyx/lineBus/"
private const val MAX_BYTES = 64 * 1024L

// The operator numbers stops from 1, counts 五棵松 twice and reports the entire night round trip.
// These numbers must not be applied to the shorter (or user-edited) map polylines / stop lists.
private data class Route(val id: String, val stations: List<String>) {
    // 六食堂 is both origin and terminus: query arrivals, not the departure at index 0.
    // Collapse consecutive 五棵松 platform records, but retain distinct outbound/return visits on 明德线.
    fun arrivalsAt(stop: String?): List<Int> = stations.indices.filter { i ->
        i > 0 && stations[i] == stop && stations[i - 1] != stop
    }.map { it + 1 }
}
private val boxue = listOf("六食堂", "京江楼", "G区", "耒耜大楼", "研究生院", "图书馆", "医学院", "材料学院",
    "三山楼", "五棵松", "五棵松", "流体中心", "三岔口", "C区8栋", "新1区", "D区9栋", "六食堂")
private val routes = mapOf(
    "campus-boxue" to Route("8821", boxue),
    "campus-qiushi" to Route("8822", boxue.reversed()),
    "campus-mingde" to Route("8823", listOf("六食堂", "D区9栋", "新1区", "C区8栋", "三岔口", "流体中心", "五棵松",
        "五棵松", "流体中心", "三岔口", "C区8栋", "新1区", "D区9栋", "G区", "六食堂"))
)

internal fun validatedBusStop(lineId: String, stop: String?): String? =
    stop?.takeIf { routes[lineId]?.stations?.contains(it) == true }

// When no station is selected use the line endpoint, otherwise query every distinct visit.
private fun <T> directionQueries(orders: List<Int>, query: (String, Int?) -> T): List<T> {
    val targets: List<Int?> = orders.ifEmpty { listOf(null) }
    return targets.flatMap { order -> listOf(query("0", order), query("1", order)) }
}

private data class Forecast(val stops: Int, val minutes: Double?) {
    val relation: BusVehicleRelation get() = when {
        stops <= 0 -> BusVehicleRelation.PASSED
        stops == 1 && (minutes == null || minutes <= 1.5) -> BusVehicleRelation.ARRIVING
        else -> BusVehicleRelation.APPROACHING
    }
    val text: String get() = when {
        stops <= 0 -> "已过本站"
        minutes == null -> "距本站 $stops 站"
        else -> "距本站 $stops 站 · ${formatBusEta(minutes.toInt())}"
    }
}
private val byArrival = compareBy<Forecast> { it.minutes ?: Double.POSITIVE_INFINITY }.thenBy { it.stops }
private data class Fix(val time: Instant, val vehicle: BusVehicleSummary, val forecast: Forecast?)
private data class Update(
    val fixes: List<Fix> = emptyList(), val error: DomainError? = null,
    val vehicles: Set<String> = emptySet(), val withGps: Set<String> = emptySet(),
)
private data class Reading(val update: Update, val received: Instant, val fallback: List<Fix>)
private val liveLimit = 60.seconds
private val delayedLimit = 120.seconds
private val historyLimit = 180.seconds
private val ageLimits = listOf(liveLimit, delayedLimit, historyLimit)
private val invalidResponse = DomainError.ParseFailure("车辆定位数据格式异常")

/** Cold stream: cancelling the map subscription also cancels requests and discards all fixes. */
internal class LongYiXing(
    private val transport: IsolatedHttpClient,
    private val clock: Clock = Clock.System,
    private val interval: Duration = 10.seconds,
) {
    /** One parallel round only. No subscription, retained fixes or retries. */
    internal suspend fun fetchOnce(line: BusLineSummary, boardingStop: String?): BusLineSummary {
        val route = routes[line.lineId] ?: return line
        val stop = validatedBusStop(line.lineId, boardingStop)
        val orders = route.arrivalsAt(stop)
        return coroutineScope {
            val readings = directionQueries(orders) { direction, order ->
                async { Reading(request(route, direction, order), clock.now(), emptyList()) }
            }.awaitAll()
            summarize(line, readings.toTypedArray(), clock.now(), stop, orders.isNotEmpty())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(catalog: BusUiState.Content, boardingStop: String? = null): Flow<BusUiState.Content> {
        val stops = catalog.lines.flatMap { routes[it.lineId]?.stations.orEmpty() }.distinct()
        if (stops.isEmpty()) {
            return flowOf(catalog.copy(inlineNotice = "当前目录没有匹配的实时公交线路。"))
        }
        val stop = boardingStop?.takeIf { it in stops }
        val base = catalog.copy(boardingStops = stops, boardingStop = stop)
        val lines = catalog.lines.map { line ->
            val route = routes[line.lineId] ?: return@map flowOf(line)
            val orders = route.arrivalsAt(stop)
            // The station endpoint includes GPS, so it replaces rather than supplements getLinePipe.
            val feeds = directionQueries(orders) { dir, order -> direction(route, dir, order) }
            combine(feeds) { it }.transformLatest { readings ->
                // Age markers even during a timeout/backoff, without polling the server more often.
                val times = readings.flatMap { it.update.fixes + it.fallback }.map { it.time }.distinct()
                while (true) {
                    val now = clock.now()
                    emit(summarize(line, readings, now, stop, orders.isNotEmpty()))
                    val next = times.mapNotNull { time ->
                        val age = now - time
                        ageLimits.firstOrNull { age <= it }?.minus(age)
                    }.minOrNull() ?: break
                    delay(next + 1.milliseconds)
                }
            }.distinctUntilChanged()
        }
        return combine(lines) { summaries ->
            val live = summaries.any { it.isLiveTelemetry }
            val error = summaries.firstNotNullOfOrNull { it.telemetryError }
            val historical = summaries.any { line -> line.vehicles.any { !it.isLive } }
            val notice = when {
                historical && error != null -> "部分数据暂不可用，历史位置不参与到站预报。正在自动重试。"
                live && error != null -> "部分线路或方向的数据暂不可用，正在自动重试。"
                error is DomainError.Timeout -> "车辆定位请求超时，正在自动重试。"
                error is DomainError.ParseFailure -> "${error.userMessage}，正在自动重试。"
                error != null -> "暂时无法获取车辆位置，正在自动重试。"
                !live && historical -> "当前仅显示历史位置，不参与到站预报。"
                !live -> "暂无车辆上报有效位置，线路和站点仍可查看。"
                stop == "六食堂" -> "六食堂显示车辆抵达终点的预计时间，不是下一班发车时间。"
                else -> null
            }
            base.copy(lines = summaries.toList(), isLiveTelemetry = live, inlineNotice = notice)
        }.onStart { emit(base.copy(inlineNotice = if (stop == null) "正在获取车辆位置…" else "正在查询${stop}的到站时间…")) }
            .flowOn(Dispatchers.Default)
    }

    private fun direction(route: Route, direction: String, order: Int?) = flow {
        // Scoped to one subscription, direction and stop visit. A successful empty list is authoritative.
        var previous = emptyList<Fix>()
        val lastPositions = mutableMapOf<String, Pair<GeoPoint, Double?>>()
        while (currentCoroutineContext().isActive) {
            val rawUpdate = request(route, direction, order)
            val enrichedFixes = rawUpdate.fixes.map { fix ->
                val id = fix.vehicle.markerId
                val prev = lastPositions[id]
                val bearing = when {
                    prev != null && geoDistanceMeters(prev.first, fix.vehicle.location) >= 8.0 ->
                        geoBearingDegrees(prev.first, fix.vehicle.location)
                    else -> prev?.second
                }
                lastPositions[id] = fix.vehicle.location to bearing
                if (bearing != null) fix.copy(vehicle = fix.vehicle.copy(fallbackHeadingDegrees = bearing)) else fix
            }
            val update = if (enrichedFixes === rawUpdate.fixes) rawUpdate else rawUpdate.copy(fixes = enrichedFixes)
            val now = clock.now()
            val failed = update.error != null && update.fixes.isEmpty()
            previous = if (failed) previous.filter { now - it.time <= historyLimit } else update.fixes
            emit(Reading(update, now, if (failed) previous else emptyList()))
            // Match the page's 10 s schedule for running buses, back off on inactive directions and failures.
            delay(if (update.fixes.isEmpty()) interval * 3 else interval)
        }
    }

    private suspend fun request(route: Route, direction: String, order: Int?): Update = try {
        withTimeoutOrNull(8.seconds) {
            val path = if (order == null) "getLinePipe" else "toLineDetails4StationId"
            transport.client.prepareGet(LINE_BUS + path) {
                parameter("lineId", route.id)
                parameter("upOrDownStr", direction)
                if (order != null) parameter("stationOrderStr", order)
                header(HttpHeaders.CacheControl, "no-cache, no-store")
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    return@execute Update(error = DomainError.HttpFailure(response.status.value, "车辆定位服务不可用"))
                }
                val bytes = response.bodyAsChannel().readBuffer(MAX_BYTES + 1).readByteArray()
                if (bytes.size > MAX_BYTES) return@execute Update(error = invalidResponse)
                decode(bytes.decodeToString(), route, direction, order, clock.now())
            }
        } ?: Update(error = DomainError.Timeout)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Update(error = when (e) {
            is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException -> DomainError.Timeout
            is IllegalArgumentException -> invalidResponse
            else -> DomainError.NetworkUnavailable
        })
    }
}

private fun List<Fix>.latestByVehicle(): List<Fix> = groupBy { it.vehicle.markerId }.values.map { reports ->
    // A stop may appear twice; only combine forecasts from the same GPS report.
    val latest = reports.maxBy { it.time }
    val forecasts = reports.filter { it.time == latest.time }.mapNotNull { it.forecast }
    val next = forecasts.filter { it.stops > 0 }.minWithOrNull(byArrival) ?: forecasts.firstOrNull()
    latest.copy(forecast = next)
}

private fun Fix.forDisplay(now: Instant, cached: Boolean): Fix? {
    val age = now - time
    val status = when {
        age < (-15).seconds || age > historyLimit -> return null
        age > delayedLimit -> BusFixStatus.STALE
        age > liveLimit -> BusFixStatus.DELAYED
        cached -> BusFixStatus.CACHED
        else -> BusFixStatus.LIVE
    }
    val ageSec = age.inWholeSeconds.coerceAtLeast(0).toInt()
    return if (status == BusFixStatus.LIVE) {
        copy(vehicle = vehicle.copy(
            arrivalText = forecast?.text,
            stopsAway = forecast?.stops?.takeIf { it > 0 },
            etaMinutes = forecast?.minutes?.toInt(),
            relation = forecast?.relation ?: BusVehicleRelation.NEUTRAL,
            ageSeconds = ageSec,
        ))
    } else {
        copy(
            vehicle = vehicle.copy(
                status = status,
                nextStopName = null,
                arrivalText = null,
                stopsAway = null,
                etaMinutes = null,
                relation = BusVehicleRelation.NEUTRAL,
                ageSeconds = ageSec,
            ),
            forecast = null,
        )
    }
}

private fun requestStatus(errors: List<DomainError>, total: Int): String {
    val error = errors.firstOrNull() ?: return "成功"
    val reason = when (error) {
        DomainError.Timeout -> "请求超时"
        is DomainError.HttpFailure -> "服务异常"
        is DomainError.ParseFailure -> error.userMessage
        else -> "网络不可用"
    }
    return if (errors.size < total) "部分异常 · $reason" else reason
}

private fun summarize(line: BusLineSummary, readings: Array<Reading>, now: Instant, stop: String?, served: Boolean): BusLineSummary {
    val errors = readings.mapNotNull { it.update.error }
    val ids = readings.flatMap { it.update.vehicles }.toSet()
    val gps = readings.flatMap { it.update.withGps }.toSet()
    val current = readings.flatMap { it.update.fixes }.latestByVehicle()
    val reported = current.map { it.vehicle.markerId }.toSet()
    val cached = readings.flatMap { it.fallback }.latestByVehicle().filterNot { it.vehicle.markerId in reported }
    val visible = current.mapNotNull { it.forDisplay(now, cached = false) }
    val history = cached.mapNotNull { it.forDisplay(now, cached = true) }
    val vehicles = (visible + history).sortedByDescending { it.time }.map { it.vehicle }
    val live = visible.filter { it.vehicle.isLive }
    val nearest = live.mapNotNull { it.forecast }.filter { it.stops > 0 }.minWithOrNull(byArrival)
    val notice = when {
        stop == null || nearest != null -> null
        !served -> "不经本站"
        errors.isNotEmpty() -> "预报暂不可用"
        live.isEmpty() && ids.isEmpty() -> "暂无来车"
        live.isEmpty() -> "暂无实时定位"
        live.all { it.forecast != null && it.forecast.stops <= 0 } -> "已过本站"
        else -> "暂无预报"
    }
    val diagnostics = BusLineDiagnostics(
        lineId = line.lineId, lineNumber = line.lineNumber,
        requestTime = (readings.maxOf { it.received } + 8.hours).toString().take(19).replace('T', ' '),
        requestStatus = requestStatus(errors, readings.size),
        vehicleCount = ids.size, gpsCount = gps.size, missingCount = ids.size - gps.size,
        invalidCount = gps.size - current.size, liveCount = live.size,
        delayedCount = visible.count { it.vehicle.isDelayed }, staleCount = visible.count { it.vehicle.status == BusFixStatus.STALE },
        expiredCount = current.size - visible.size, cachedCount = history.size,
    )
    return line.copy(
        vehicles = vehicles, diagnostics = diagnostics,
        isLiveTelemetry = live.isNotEmpty(), telemetryError = errors.firstOrNull(), arrivalNotice = notice,
        stopsAway = nearest?.stops, etaMinutes = nearest?.minutes?.toInt(),
    )
}

private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.forecast(id: String, order: Int): Forecast? {
    if (text("vehicleId") != id || text("stationOrder")?.toIntOrNull() != order) return null
    val stops = text("surplusStationNum")?.toIntOrNull()?.takeIf { it <= order } ?: return null
    // The public page uses decimal minutes, NOT seconds. Non-positive stop counts mean already passed.
    val minutes = text("surplusTime")?.toDoubleOrNull()?.takeIf { stops > 0 && it in 0.0..1440.0 }
    return Forecast(stops, minutes)
}

private fun decode(body: String, route: Route, direction: String, order: Int?, now: Instant): Update {
    val root = Json.parseToJsonElement(body) as? JsonObject ?: return Update(error = invalidResponse)
    if (root.text("success") != "true") return Update(error = invalidResponse)
    val trips = root["linePipeBeans"] as? JsonArray ?: return Update(error = invalidResponse)
    if (trips.isEmpty()) return Update() // gpsMap is absent when no buses are running.
    val ids = trips.mapNotNull { item ->
        val trip = item as? JsonObject ?: return@mapNotNull null
        if (trip.text("lineId") != route.id || trip.text("direction") != direction) return@mapNotNull null
        trip.text("vehicleId")?.takeIf { it.isNotBlank() }
    }.toSet()
    if (ids.isEmpty()) return Update(error = invalidResponse)
    val rawGps = root[if (order == null) "gpsMap" else "busGPS"]
    val positions = rawGps as? JsonObject
    if (positions == null && rawGps != null && rawGps !is JsonNull) return Update(error = invalidResponse, vehicles = ids)
    val forecasts = root["busPosition"] as? JsonObject
    val gpsRecords = positions.orEmpty().filter { (id, value) -> id in ids && value !is JsonNull }
    val fixes = gpsRecords.mapNotNull { (id, value) ->
        val gps = value as? JsonObject ?: return@mapNotNull null
        if (gps.text("onboardid") != id || gps.text("gprsid") != route.id) return@mapNotNull null
        val latitude = gps.text("latitude")?.toDoubleOrNull() ?: return@mapNotNull null
        val longitude = gps.text("longitude")?.toDoubleOrNull() ?: return@mapNotNull null
        val bounds = UjsCampusMap.bounds
        if (latitude !in bounds.southLat..bounds.northLat || longitude !in bounds.westLon..bounds.eastLon) return@mapNotNull null
        val stamp = gps.text("occurtime")?.takeIf { it.length == 19 } ?: return@mapNotNull null
        val time = try { Instant.parse(stamp.replace(' ', 'T') + "+08:00") }
            catch (_: IllegalArgumentException) { return@mapNotNull null }
        if (time - now > 15.seconds) return@mapNotNull null
        val nextIndex = gps.text("nextstopno")?.toIntOrNull()
        val next = nextIndex?.let { route.stations.getOrNull(it - 1) }
        val point = GeoPoint(latitude, longitude, CoordinateSystem.WGS84)
        val forecast = order?.let { (forecasts?.get(id) as? JsonObject)?.forecast(id, it) }
        Fix(time, BusVehicleSummary("${route.id}:$id", point, stamp.takeLast(8), next, nextStopIndex = nextIndex), forecast)
    }
    val error = when {
        fixes.size < gpsRecords.size -> invalidResponse
        order != null && fixes.any { it.forecast == null } -> DomainError.ParseFailure("到站预报数据异常")
        else -> null
    }
    return Update(fixes, error, ids, gpsRecords.keys.toSet())
}
