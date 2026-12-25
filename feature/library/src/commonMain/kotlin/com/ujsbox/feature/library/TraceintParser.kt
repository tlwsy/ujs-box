package com.ujsbox.feature.library

import com.ujsbox.core.common.DomainError
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

internal class LibraryActionFailure(val reason: LibraryActionError) : Exception("Library action failed")

internal fun DomainError.actionError(): LibraryActionError = when (this) {
    is DomainError.AuthExpired -> LibraryActionError.SessionExpired(userMessage)
    else -> LibraryActionError.NetworkOrServer(this, "无法确认操作结果，请先刷新核对本人预约")
}

internal class LibraryFailure(val error: DomainError) : Exception("Library query failed")
internal fun libraryExpired(): Nothing = throw LibraryFailure(DomainError.AuthExpired("图书馆授权已失效，请重新授权"))
private fun invalid(): Nothing = throw LibraryFailure(DomainError.ParseFailure("无法识别图书馆座位数据"))

internal data class LibraryOverview(
    val summary: LibraryCachedOverview,
    val reservation: LibraryReservationSummary?,
    val sessionInfo: LibrarySessionInfo,
)

internal object TraceintParser {
    private fun JsonObject.value(vararg keys: String): JsonElement? =
        keys.firstNotNullOfOrNull { this[it]?.takeUnless { element -> element is JsonNull } }
    private fun JsonObject.obj(vararg keys: String) = value(*keys) as? JsonObject
    private fun JsonObject.text(vararg keys: String): String? =
        (value(*keys) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    private fun JsonObject.number(vararg keys: String) = text(*keys)?.toIntOrNull()
    private fun JsonObject.flag(vararg keys: String) = when (text(*keys)?.lowercase()) {
        "true", "1", "yes", "open" -> true
        "false", "0", "no", "closed" -> false
        else -> null
    }

    private val authError = Regex(
        """unauthenticated|unauthorized|forbidden|expired|未登录|未授权|请重新登录|登录失效|授权失效|会话失效|过期|\b(?:40001|401|403)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Only use provider text to classify results. Never return the raw text to UI or diagnostics.
    private val reasons = listOf(
        "blacklist|黑名单|违约限制|违约.*禁止" to LibraryActionError.BlacklistRestricted("账号处于违约限制期，请查看图书馆规定"),
        "away_limit|cooldown|暂离.*(次数|上限|间隔|频繁)|间隔不足|20\\s*分钟" to
            LibraryActionError.AwayLimitReached("暂离次数已达上限或间隔不足 20 分钟"),
        "already_has_reservation|已有.*预约|已经?选座|您已.*预约|重复预约|已有座位" to
            LibraryActionError.AlreadyHasReservation("已有生效预约，请先取消或退座"),
        "hall_closed|lib_closed|闭馆|未开放|场馆.*(关闭|未开)|阅览室.*未开" to LibraryActionError.HallClosed("场馆未开放或已闭馆"),
        "outside_booking_window|outside.*window|时段|时间段|不在.*时间|未到.*时间|预约时间已过" to
            LibraryActionError.OutsideBookingWindow("当前不在预约或用餐暂离时段"),
        "seat_already_taken|seat_taken|seat_occupied|被占|不可选|已被预约|座位.*(已占|已被|已选|不可用|已预约)" to
            LibraryActionError.SeatAlreadyTaken("座位已被占用或不可选"),
    ).map { (pattern, error) -> Regex(pattern, RegexOption.IGNORE_CASE) to error }

    private fun reject(text: String): Nothing {
        if (authError.containsMatchIn(text)) throw LibraryActionFailure(LibraryActionError.SessionExpired("图书馆授权已过期"))
        val reason = reasons.firstOrNull { it.first.containsMatchIn(text) }?.second
            ?: DomainError.Unknown("图书馆未确认操作").actionError()
        throw LibraryActionFailure(reason)
    }

    fun mutation(raw: String, group: String, field: String) {
        val auth = user(raw, write = true)
        val parent = auth.obj(group) ?: reject(auth.text("message", "msg", "status").orEmpty())
        val result = parent.value(field) ?: reject(parent.text("message", "msg", "status").orEmpty())
        if (result is JsonObject) {
            val status = result.text("status", "code")?.lowercase()
            val success = result.flag("success", "ok")
            if (success == true && (status == null || status in successCodes)) return
            if ("success" !in result && "ok" !in result && status in successCodes) return
            reject("$status ${result.text("message", "msg").orEmpty()}")
        }
        val text = (result as? JsonPrimitive)?.contentOrNull?.trim() ?: invalid()
        if (text.lowercase() !in successCodes) reject(text)
    }

    private val successCodes = setOf("true", "1", "ok", "success", "成功", "选座成功", "预约成功", "取消成功", "暂离成功", "退座成功")

    private fun user(raw: String, write: Boolean = false): JsonObject {
        val root = try {
            Json.parseToJsonElement(raw) as? JsonObject ?: invalid()
        } catch (_: SerializationException) { invalid() }
        val errors = root.value("errors")
        if (write && root.obj("data") == null && errors == null) {
            root.text("message", "msg", "status")?.let { reject(it) }
        }
        if (errors != null && (errors !is JsonArray || errors.isNotEmpty())) {
            if (write) reject(errors.toString())
            if (authError.containsMatchIn(errors.toString())) libraryExpired()
            invalid()
        }
        val data = root.obj("data") ?: if (root["data"] == JsonNull) libraryExpired() else invalid()
        return data.obj("userAuth", "user_auth") ?: libraryExpired()
    }

    fun overview(raw: String, now: Long): LibraryOverview {
        val auth = user(raw)
        val reserve = auth.obj("reserve")
        val libs = (reserve?.value("libs") ?: auth.value("libs")) as? JsonArray ?: invalid()
        if (libs.size > 500) invalid()
        val halls = libs.map { hall(it as? JsonObject ?: invalid()) }
        if (halls.distinctBy { it.libId }.size != halls.size) invalid()
        fun firstReservation(pre: Boolean, vararg nodes: JsonElement?) = nodes.firstNotNullOfOrNull { node ->
            val row = when (node) {
                is JsonArray -> node.firstOrNull() as? JsonObject
                is JsonObject -> node
                else -> null
            }
            row?.let { reservation(it.obj("current") ?: it, halls, pre) }
        }
        val current = firstReservation(false, reserve?.value("current"), auth.value("current"), reserve)
            ?: firstReservation(true, reserve?.value("prereserve", "preReserve"), auth.value("prereserve", "preReserve"))
        val expiry = auth.text("expiresAtEpochMillis", "expires_at_epoch_millis")?.toLongOrNull()
        if (expiry != null && expiry <= now) libraryExpired()
        return LibraryOverview(LibraryCachedOverview(halls, now), current,
            LibrarySessionInfo(expiry, expiry != null && expiry - now <= 900_000L))
    }

    private fun hall(row: JsonObject): LibraryHallSummary {
        val id = row.number("lib_id", "libId")?.takeIf { it > 0 } ?: invalid()
        val name = row.text("lib_name", "libName", "name") ?: invalid()
        val floor = row.text("lib_floor", "libFloor", "floor").orEmpty()
        val open = row.flag("is_open", "isOpen") ?: invalid()
        val rt = row.obj("lib_rt", "libRt") ?: row
        fun count(vararg keys: String): Int? {
            if (rt.value(*keys) == null) return null
            return rt.number(*keys)?.takeIf { it in 0..1_000_000 } ?: invalid()
        }
        val total = count("seats_total", "seatsTotal") ?: if (open) invalid() else 0
        val available = count("seats_has", "seatsHas", "seatsAvailable")
        val booked = count("seats_booking", "seatsBooking") ?: 0
        val used = count("seats_used", "seatsUsed") ?: when {
            available != null -> (total - available - booked).coerceAtLeast(0)
            !open || total == 0 -> 0
            else -> invalid()
        }
        val free = (available ?: total - used - booked).coerceIn(0, total)
        return LibraryHallSummary(id, name, floor, open && total > 0, total, used, booked, free,
            count("seats_leave", "seatsLeave") ?: 0, LibraryCrowdingEstimator.assess(open, total, free))
    }

    private fun deadlineMillis(text: String?): Long? {
        if (text == null) return null
        text.toLongOrNull()?.let { value ->
            return when (text.length) {
                10 -> value * 1000L
                13 -> value
                else -> null
            }
        }
        val iso = text.replace(' ', 'T')
        return try {
            Instant.parse(iso).toEpochMilliseconds()
        } catch (_: IllegalArgumentException) {
            try {
                LocalDateTime.parse(iso).toInstant(TimeZone.of("Asia/Shanghai")).toEpochMilliseconds()
            } catch (_: IllegalArgumentException) {
                null // No date or invalid timestamp. Never guess a deadline from HH:mm alone.
            }
        }
    }

    private fun reservation(row: JsonObject, halls: List<LibraryHallSummary>, pre: Boolean): LibraryReservationSummary? {
        val id = row.number("lib_id", "libId")?.takeIf { it > 0 } ?: return null
        val name = row.text("lib_name", "libName") ?: halls.find { it.libId == id }?.name ?: "图书馆"
        val status = row.text("status_text", "statusText", "status")
        val code = row.text("phase") ?: status
        val phase = when (code?.lowercase()) {
            "away", "leave", "暂离", "暂离中", "普通暂离", "用餐暂离" -> LibraryReservationPhase.AWAY
            "checked_in", "checkedin", "已签到", "使用中", "在座" -> LibraryReservationPhase.CHECKED_IN
            "prereserved", "prereserve", "预选", "已预选", "预预约" -> LibraryReservationPhase.PRERESERVED
            "pending_checkin", "pending", "reserved", "已预约", "待签到", "未签到" ->
                if (pre) LibraryReservationPhase.PRERESERVED else LibraryReservationPhase.PENDING_CHECKIN
            null -> if (pre) LibraryReservationPhase.PRERESERVED else LibraryReservationPhase.UNKNOWN
            else -> LibraryReservationPhase.UNKNOWN
        }
        val deadline = row.text("deadline_text", "deadlineText", "deadline")
        val epoch = row.text("deadlineEpochMillis", "deadline_epoch_millis")?.toLongOrNull()?.takeIf { it > 0 }
            ?: deadlineMillis(row.text("deadline")) ?: deadlineMillis(deadline)
        val away = if (phase == LibraryReservationPhase.AWAY) when (row.text("away_kind", "awayKind")?.lowercase() ?: status) {
            "regular", "普通暂离" -> LibraryAwayKind.REGULAR
            "meal", "用餐暂离" -> LibraryAwayKind.MEAL
            else -> null
        } else null
        return LibraryReservationSummary(
            id, name, row.text("seat_key", "seatKey"), row.text("seat_name", "seatName"),
            status ?: if (pre) "已预选" else "已预约", deadline, row.text("time_text", "timeText", "time"),
            phase, epoch, away,
        )
    }

    fun layout(raw: String, libId: Int, mySeat: String?): LibrarySeatLayout {
        val auth = user(raw)
        val grid = (auth.obj("reserve") ?: auth).obj("libLayout", "lib_layout") ?: invalid()
        if (grid.number("lib_id", "libId")?.let { it != libId } == true) invalid()
        val rows = grid.number("rows")?.takeIf { it in 1..1000 } ?: invalid()
        val cols = grid.number("cols")?.takeIf { it in 1..1000 } ?: invalid()
        val items = grid["seats"] as? JsonArray ?: invalid()
        if (items.isEmpty() || items.size > minOf(rows * cols, 30_000)) invalid()
        val cells = items.map { cell(it as? JsonObject ?: invalid(), mySeat) }
        if (cells.none { it.cellKind == LibraryCellKind.SEAT } ||
            cells.distinctBy { it.key }.size != cells.size || cells.distinctBy { it.x to it.y }.size != cells.size) invalid()
        val offset = if (cells.any { it.x == cols || it.y == rows }) 1 else 0
        return LibrarySeatLayout(libId, rows, cols, cells.map {
            val x = it.x - offset
            val y = it.y - offset
            if (x !in 0 until cols || y !in 0 until rows) invalid()
            it.copy(x = x, y = y)
        })
    }

    private fun cell(row: JsonObject, mine: String?): LibrarySeatCell {
        val x = row.number("x") ?: invalid()
        val y = row.number("y") ?: invalid()
        val kind = when (row.text("type", "cellKind", "cell_kind")?.lowercase()) {
            "seat", "1" -> LibraryCellKind.SEAT
            "aisle", "passage", "0" -> LibraryCellKind.AISLE
            "desk", "table", "2" -> LibraryCellKind.DESK
            "wall", "3" -> LibraryCellKind.WALL
            else -> LibraryCellKind.OTHER
        }
        val key = row.text("key", "seat_key", "seatKey") ?: if (kind == LibraryCellKind.SEAT) invalid() else "cell-$x-$y"
        val status = when {
            kind != LibraryCellKind.SEAT -> LibrarySeatStatus.UNAVAILABLE
            key == mine -> LibrarySeatStatus.MY_SEAT
            else -> when (row.text("status", "seatStatus", "seat_status")?.lowercase()) {
                "available", "free", "empty", "0" -> LibrarySeatStatus.AVAILABLE
                "occupied", "used", "1" -> LibrarySeatStatus.OCCUPIED
                "away", "leave", "2" -> LibrarySeatStatus.AWAY
                "booked", "reserved", "3" -> LibrarySeatStatus.BOOKED
                "my_seat", "mine" -> LibrarySeatStatus.MY_SEAT
                else -> LibrarySeatStatus.UNAVAILABLE
            }
        }
        return LibrarySeatCell(key, row.text("name", "seat_name", "seatName").orEmpty(), x, y, kind, status,
            row.flag("has_power", "hasPower", "power") == true, row.flag("near_window", "nearWindow", "window") == true)
    }
}
