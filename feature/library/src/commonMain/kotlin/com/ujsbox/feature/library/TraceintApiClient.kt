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

private const val INDEX = """query index {
  userAuth {
    reserve {
      libs { lib_id lib_name lib_floor is_open lib_rt { seats_total seats_used seats_booking seats_has seats_leave } }
      current { lib_id lib_name seat_key seat_name status deadline time }
      prereserve { lib_id lib_name seat_key seat_name status deadline time }
    }
  }
}"""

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
    private val endpoint: LibraryEndpointConfig = LibraryEndpointConfig(),
) {
    init {
        require(http.namespace == NetworkNamespace.LIBRARY && http.cookies is ConstantCookiesStorage)
    }

    suspend fun overview(): LibraryOverview {
        val body = request("index", INDEX, buildJsonObject {})
        return TraceintParser.overview(body, Clock.System.now().toEpochMilliseconds()).also {
            diagnostics?.record("Library", "index count=${it.summary.halls.size}")
        }
    }

    suspend fun layout(libId: Int, mine: String?): LibrarySeatLayout {
        require(libId > 0)
        val body = request("libLayout", LAYOUT, buildJsonObject { put("libId", libId) })
        return TraceintParser.layout(body, libId, mine).also {
            diagnostics?.record("Library", "libLayout count=${it.seats.size}")
        }
    }

    // Fixed read operations only. No caller-supplied headers, documents, URLs or account identifiers.
    private suspend fun request(operation: String, document: String, variables: JsonObject): String {
        val payload = buildJsonObject {
            put("operationName", operation)
            put("query", document)
            put("variables", variables)
        }
        try {
            val response = http.client.post(endpoint.graphqlUrl) {
                expectSuccess = false
                contentType(ContentType.Application.Json)
                header(HttpHeaders.CacheControl, "no-store")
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
