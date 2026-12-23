package com.ujsbox.feature.library

import com.ujsbox.core.common.DomainError
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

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
        """unauthenticated|unauthorized|expired|未登录|未授权|登录失效|过期|\b(?:40001|401|403)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun user(raw: String): JsonObject {
        val root = try {
            Json.parseToJsonElement(raw) as? JsonObject ?: invalid()
        } catch (_: SerializationException) { invalid() }
        val errors = root.value("errors")
        if (errors != null && (errors !is JsonArray || errors.isNotEmpty())) {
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
        val current = sequenceOf(
            reserve?.value("current"), auth.value("current"), reserve,
            reserve?.value("prereserve", "preReserve"), auth.value("prereserve", "preReserve"),
        ).mapNotNull { node ->
            when (node) {
                is JsonArray -> node.firstOrNull() as? JsonObject
                is JsonObject -> node
                else -> null
            }
        }.firstNotNullOfOrNull { reservation(it.obj("current") ?: it, halls) }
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

    private fun reservation(row: JsonObject, halls: List<LibraryHallSummary>): LibraryReservationSummary? {
        val id = row.number("lib_id", "libId")?.takeIf { it > 0 } ?: return null
        val name = row.text("lib_name", "libName") ?: halls.find { it.libId == id }?.name ?: "图书馆"
        return LibraryReservationSummary(
            id, name, row.text("seat_key", "seatKey"), row.text("seat_name", "seatName"),
            row.text("status_text", "statusText", "status") ?: "已预约",
            row.text("deadline_text", "deadlineText", "deadline"), row.text("time_text", "timeText", "time"),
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
