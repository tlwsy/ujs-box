package com.ujsbox.core.network

import io.ktor.http.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.*

enum class NetworkNamespace { SCHOOL_AUTH, ACADEMIC, PORTAL, VOLUNTEER, MAIL, CARD, PANGGUAI, QUZHI, BUS, REMOTE_CONFIG }
class IsolatedHttpClient constructor(val namespace: NetworkNamespace, val client: HttpClient, val cookies: CookiesStorage) {
    fun close() { client.close() }
}
class HttpClientFactory {
    fun createClient(namespace: NetworkNamespace, cookiesStorage: CookiesStorage? = null): IsolatedHttpClient {
        val isPublicConfig = namespace == NetworkNamespace.REMOTE_CONFIG
        val cookies = if (isPublicConfig) NoConfigCookies() else cookiesStorage ?: AcceptAllCookiesStorage()
        val disableRedirects = isPublicConfig || namespace in setOf(
            NetworkNamespace.SCHOOL_AUTH, NetworkNamespace.VOLUNTEER, NetworkNamespace.MAIL, NetworkNamespace.CARD, NetworkNamespace.PANGGUAI
        )
        return IsolatedHttpClient(namespace, platformClient(cookies, disableRedirects,
            disableReplay = namespace == NetworkNamespace.PANGGUAI || namespace == NetworkNamespace.CARD), cookies)
    }
}
private class NoConfigCookies : CookiesStorage {
    override suspend fun get(requestUrl: Url): List<Cookie> = emptyList()
    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) = Unit
    override fun close() = Unit
}
internal expect fun platformClient(cookies: CookiesStorage, disableRedirects: Boolean, disableReplay: Boolean): HttpClient
data class NetworkSignal(val hasActiveVpnTransport: Boolean, val hasSystemProxy: Boolean, val isMetered: Boolean)
interface PlatformNetworkSignalProvider { fun currentSignal(): NetworkSignal }
expect class NetworkPlatformContext
expect fun createNetworkSignalProvider(context: NetworkPlatformContext): PlatformNetworkSignalProvider
