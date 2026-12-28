package com.ujsbox.core.network

import com.ujsbox.core.common.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PublicConfigTest {
    @Test fun invalidEndpointsCannotReceiveValidatorsAnd304RequiresMatchingSource() = runBlocking {
        val endpoint = "https://config.example.org/flags"
        var hits = 0
        val mock = MockEngine { request ->
            hits++
            assertEquals(endpoint, request.url.toString())
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            respond("", HttpStatusCode.NotModified)
        }
        val client = IsolatedHttpClient(NetworkNamespace.REMOTE_CONFIG, HttpClient(mock), AcceptAllCookiesStorage())
        try {
            val fetcher = PublicConfigDataSource(client)
            val urls = listOf("http://example.org", "https:///unknown", "https://user@example.org",
                "https://example.org/?id=1", "https://example.org/#fragment", endpoint)
            assertIs<RemoteConfigFetchResult.Failed>(fetcher.fetch(urls, null, null))
            assertEquals(RemoteConfigFetchResult.NotModified, fetcher.fetch(urls, endpoint, "v1"))
            assertEquals(2, hits)
        } finally { client.close() }
    }

    @Test fun validatorStaysWithItsOriginWhenFallingBack() = runBlocking {
        val validators = mutableListOf<String?>()
        val mock = MockEngine { request ->
            validators += request.headers[HttpHeaders.IfNoneMatch]
            if (request.url.host == "first.invalid") respond("", HttpStatusCode.ServiceUnavailable)
            else respond("{}", headers = headersOf(HttpHeaders.ETag, "new"))
        }
        val client = IsolatedHttpClient(NetworkNamespace.REMOTE_CONFIG, HttpClient(mock), AcceptAllCookiesStorage())
        try {
            val first = "https://first.invalid/config"
            val second = "https://second.invalid/config"
            val result = PublicConfigDataSource(client).fetch(listOf(first, second), first, "previous")
            assertEquals(listOf("previous", null), validators)
            assertEquals(RemoteConfigFetchResult.Updated("{}", second, "new"), result)
        } finally { client.close() }
    }
}
