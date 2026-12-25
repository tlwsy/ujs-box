package com.ujsbox.feature.library

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import kotlin.time.Clock

class LibraryEndpointConfig(val graphqlUrl: String = "https://wechat.v2.traceint.com/index.php/graphql/") {
    init {
        val url = Url(graphqlUrl)
        require(url.protocol == URLProtocol.HTTPS && url.host.isNotBlank() && url.user == null && url.password == null &&
            url.parameters.isEmpty() && url.fragment.isEmpty() && graphqlUrl.none { it.isWhitespace() || it == '\\' })
    }
}

private const val RESERVATION_FIELDS = "lib_id lib_name seat_key seat_name status deadline time"

private fun indexQuery(authorized: Boolean): String {
    val fields = if (authorized) "$RESERVATION_FIELDS phase deadline_epoch_millis away_kind" else RESERVATION_FIELDS
    return """query index {
  userAuth {
    reserve {
      libs { lib_id lib_name lib_floor is_open lib_rt { seats_total seats_used seats_booking seats_has seats_leave } }
      current { $fields }
      prereserve { $fields }
    }
  }
}"""
}

private const val LAYOUT = """query libLayout(${'$'}libId: Int!) {
  userAuth {
    reserve {
      libLayout(libId: ${'$'}libId) {
        rows cols seats { key name x y type status power window }
      }
    }
  }
}"""

internal class TraceintApiClient(
    private val http: IsolatedHttpClient,
    private val diagnostics: DiagnosticLogStore?,
    private val authorization: LibraryAuthorization? = null,
) {
    init {
        require(http.namespace == NetworkNamespace.LIBRARY && http.cookies is ConstantCookiesStorage)
    }

    private val endpoint = LibraryEndpointConfig()

    suspend fun overview(): LibraryOverview {
        val body = request("index", indexQuery(authorization != null), buildJsonObject {})
        val now = Clock.System.now().toEpochMilliseconds()
        val result = TraceintParser.overview(body, now)
        val expiry = listOfNotNull(result.sessionInfo.expiresAtEpochMillis, authorization?.expiresAtEpochMillis)
            .minOrNull() ?: return result
        if (expiry <= now) libraryExpired()
        return result.copy(sessionInfo = LibrarySessionInfo(expiry, expiry - now <= 900_000L))
    }

    suspend fun layout(libId: Int, mine: String?): LibrarySeatLayout {
        require(libId > 0)
        val body = request("libLayout", LAYOUT, buildJsonObject { put("libId", libId) })
        return TraceintParser.layout(body, libId, mine)
    }

    suspend fun reserveSeat(libId: Int, seatKey: String, mode: LibraryReserveMode) {
        require(libId > 0 && seatKey.isNotBlank())
        val operation = if (mode == LibraryReserveMode.TODAY) Mutation.RESERVE else Mutation.PRERESERVE
        mutate(operation, buildJsonObject {
            put("libId", libId)
            put("key", seatKey)
        })
    }

    suspend fun cancelReservation(reservation: LibraryReservationSummary) {
        require(reservation.canCancel)
        mutate(if (reservation.phase == LibraryReservationPhase.PRERESERVED) Mutation.CANCEL_PRE else Mutation.CANCEL)
    }

    suspend fun holdSeatAway(awayKind: LibraryAwayKind) {
        mutate(Mutation.LEAVE, buildJsonObject { put("kind", awayKind.name) })
    }

    suspend fun releaseSeat() = mutate(Mutation.RELEASE)

    // Fixed schema assumptions for the provider adapter. No account IDs, dynamic documents or retry variants.
    private enum class Mutation(val operation: String, val group: String, val field: String) {
        RESERVE("reserveSeat", "reserve", "reserueSeat"),
        PRERESERVE("prereserveSeat", "prereserve", "save"),
        CANCEL("cancelReservation", "reserve", "cancel"),
        CANCEL_PRE("cancelPrereservation", "prereserve", "cancel"),
        LEAVE("holdSeatAway", "reserve", "leave"),
        RELEASE("releaseSeat", "reserve", "release"),
    }

    private suspend fun mutate(mutation: Mutation, variables: JsonObject = buildJsonObject {}) {
        if (authorization == null) libraryExpired()
        val (parameters, arguments) = when (mutation) {
            Mutation.RESERVE, Mutation.PRERESERVE ->
                "(\$libId: Int!, \$key: String!)" to "(libId: \$libId, key: \$key)"
            Mutation.LEAVE -> "(\$kind: String!)" to "(kind: \$kind)"
            else -> "" to ""
        }
        val document = "mutation ${mutation.operation}$parameters { userAuth { ${mutation.group} { ${mutation.field}$arguments } } }"
        val body = request(mutation.operation, document, variables)
        TraceintParser.mutation(body, mutation.group, mutation.field)
    }

    private suspend fun request(operation: String, document: String, variables: JsonObject): String {
        val payload = buildJsonObject {
            put("operationName", operation)
            put("query", document)
            put("variables", variables)
        }
        try {
            authorization?.checkExpiry()
            val response = http.client.post(endpoint.graphqlUrl) {
                expectSuccess = false
                contentType(ContentType.Application.Json)
                header(HttpHeaders.CacheControl, "no-store")
                authorization?.let { bearerAuth(it.token) }
                setBody(payload.toString())
            }
            val code = response.status.value
            diagnostics?.record("Library", "$operation status=$code")
            if (code == 401 || code == 403) libraryExpired()
            if (code !in 200..299) throw LibraryFailure(DomainError.HttpFailure(code, "图书馆服务暂不可用"))
            return response.bodyAsText()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: LibraryFailure) {
            throw failure
        } catch (failure: Exception) {
            throw LibraryFailure(when (failure) {
                is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException -> DomainError.Timeout
                else -> DomainError.NetworkUnavailable
            })
        }
    }
}
