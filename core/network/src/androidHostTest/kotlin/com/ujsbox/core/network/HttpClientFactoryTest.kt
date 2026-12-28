package com.ujsbox.core.network

import io.ktor.client.engine.okhttp.OkHttpConfig
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.Cookie
import io.ktor.http.Url
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import kotlin.test.*

class HttpClientFactoryTest {
    private val factory = HttpClientFactory()

    @Test fun redirectAndReplayPoliciesReachTheEngine() = runBlocking {
        val singleUse = setOf(NetworkNamespace.REMOTE_CONFIG, NetworkNamespace.QUZHI, NetworkNamespace.PANGGUAI, NetworkNamespace.FEEDBACK,
            NetworkNamespace.QUZHI_LOGISTICS, NetworkNamespace.LIBRARY, NetworkNamespace.CARD)
        for (namespace in NetworkNamespace.entries) {
            val isolated = factory.createClient(namespace)
            try {
                val client = isolated.client
                assertNull(client.pluginOrNull(HttpRedirect), namespace.name)
                lateinit var settings: OkHttpClient
                lateinit var captured: RequestBody
                // Append a terminal interceptor after the real replay guard. No sockets are opened.
                (client.engine.config as OkHttpConfig).config {
                    settings = build()
                    addInterceptor { chain ->
                        captured = requireNotNull(chain.request().body)
                        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                            .code(200).message("OK").body("".toResponseBody()).build()
                    }
                }
                client.post("https://example.invalid/") { setBody("fixture".encodeToByteArray()) }
                assertFalse(settings.followRedirects, namespace.name)
                assertFalse(settings.followSslRedirects, namespace.name)
                assertNull(settings.cache, namespace.name)
                assertEquals(namespace !in singleUse, settings.retryOnConnectionFailure, namespace.name)
                assertEquals(namespace in singleUse, captured.isOneShot(), namespace.name)
                assertEquals(7L, captured.contentLength())
                assertEquals("fixture", Buffer().also { captured.writeTo(it) }.readUtf8())
            } finally {
                isolated.close()
            }
        }
    }

    @Test fun cookieStoresAreIndependentAndCookielessNamespacesIgnoreInjectedStorage() = runBlocking {
        val url = Url("https://example.invalid/")
        val cookieless = setOf(NetworkNamespace.REMOTE_CONFIG, NetworkNamespace.QUZHI_LOGISTICS,
            NetworkNamespace.FEEDBACK, NetworkNamespace.LIBRARY)
        val clients = NetworkNamespace.entries.map { factory.createClient(it) }
        try {
            assertEquals(clients.size, clients.map { it.cookies }.toSet().size)
            for ((namespace, client) in NetworkNamespace.entries.zip(clients)) {
                client.cookies.addCookie(url, Cookie("scope", namespace.name))
                val custom = AcceptAllCookiesStorage()
                val injected = factory.createClient(namespace, custom)
                try {
                    if (namespace in cookieless) assertNotSame(custom, injected.cookies)
                    else assertSame(custom, injected.cookies)
                } finally {
                    injected.close()
                }
            }
            for (client in clients) {
                val expected = if (client.namespace in cookieless) emptyList() else listOf(client.namespace.name)
                assertEquals(expected, client.cookies.get(url).map { it.value }, client.namespace.name)
            }
        } finally {
            clients.forEach { it.close() }
        }
    }
}
