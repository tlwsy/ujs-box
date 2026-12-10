package com.ujsbox.core.network

import com.ujsbox.core.common.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PublicConfigTest {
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
