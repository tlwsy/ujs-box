package com.ujsbox.core.network

import com.ujsbox.core.common.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** sourceUrls are bundled configuration endpoints supplied by the composition root. */
class PublicConfigDataSource(private val transport: IsolatedHttpClient) : RemoteConfigDataSource {
    init { require(transport.namespace == NetworkNamespace.REMOTE_CONFIG) }
    override suspend fun fetch(sourceUrls: List<String>, previousSourceUrl: String?, etag: String?): RemoteConfigFetchResult {
        var failure: DomainError = DomainError.NetworkUnavailable
        for (source in sourceUrls) {
            val url = publicEndpoint(source) ?: continue
            val validator = etag?.takeIf { source == previousSourceUrl && it.none { c -> c < ' ' || c == 127.toChar() } }
            val result = try {
                withTimeoutOrNull(10_000L) {
                    val response = transport.client.get(url) {
                        if (validator != null) header(HttpHeaders.IfNoneMatch, validator)
                    }
                    when {
                        response.status == HttpStatusCode.NotModified && validator != null -> RemoteConfigFetchResult.NotModified
                        response.status == HttpStatusCode.OK -> RemoteConfigFetchResult.Updated(response.bodyAsText(), source, response.headers[HttpHeaders.ETag])
                        else -> RemoteConfigFetchResult.Failed(DomainError.HttpFailure(response.status.value, "Configuration service unavailable"))
                    }
                } ?: RemoteConfigFetchResult.Failed(DomainError.Timeout)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (timeout: HttpRequestTimeoutException) { RemoteConfigFetchResult.Failed(DomainError.Timeout) }
            catch (failure: Exception) { RemoteConfigFetchResult.Failed(DomainError.NetworkUnavailable) }
            if (result !is RemoteConfigFetchResult.Failed) return result
            failure = result.error
        }
        return RemoteConfigFetchResult.Failed(failure)
    }
}

private fun publicEndpoint(source: String): Url? = try {
    val authority = source.removePrefix("https://").takeWhile { it !in "/?#" }
    require(source.startsWith("https://") && authority.isNotEmpty())
    require(source.none { it.isISOControl() || it.isWhitespace() || it == '\\' })
    Url(source).also {
        require(it.host.isNotBlank() && it.user == null && it.password == null)
        require(it.parameters.names().isEmpty() && it.fragment.isEmpty())
    }
} catch (_: IllegalArgumentException) {
    null
}
