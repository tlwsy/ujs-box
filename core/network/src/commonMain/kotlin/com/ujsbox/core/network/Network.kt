package com.ujsbox.core.network

import io.ktor.http.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.*

enum class NetworkNamespace { SCHOOL_AUTH, ACADEMIC, PORTAL, VOLUNTEER, MAIL, CARD, PANGGUAI, QUZHI, BUS, REMOTE_CONFIG, LIBRARY, PARCEL, QUZHI_LOGISTICS, FEEDBACK }
class IsolatedHttpClient constructor(val namespace: NetworkNamespace, val client: HttpClient, val cookies: CookiesStorage) {
    fun close() { client.close() }
}
class HttpClientFactory {
    fun createClient(namespace: NetworkNamespace, cookiesStorage: CookiesStorage? = null): IsolatedHttpClient {
        val isPublicConfig = namespace == NetworkNamespace.REMOTE_CONFIG
        val cookies = when {
            isPublicConfig -> NoConfigCookies()
            namespace in setOf(NetworkNamespace.LIBRARY, NetworkNamespace.QUZHI_LOGISTICS, NetworkNamespace.FEEDBACK) -> ConstantCookiesStorage()
            else -> cookiesStorage ?: AcceptAllCookiesStorage()
        }
        val disableReplay = isPublicConfig || namespace == NetworkNamespace.PANGGUAI ||
            namespace == NetworkNamespace.QUZHI ||
            namespace == NetworkNamespace.FEEDBACK ||
            namespace == NetworkNamespace.QUZHI_LOGISTICS ||
            namespace == NetworkNamespace.LIBRARY ||
            namespace == NetworkNamespace.CARD
        // All namespaces, including BUS, must validate any redirect at the protocol layer.
        val client = platformClient(cookies, disableRedirects = true, disableReplay = disableReplay)
        return IsolatedHttpClient(namespace, client, cookies)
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
