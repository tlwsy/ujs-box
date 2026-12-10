package com.ujsbox.core.network

import io.ktor.http.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.*

enum class NetworkNamespace { SCHOOL_AUTH, ACADEMIC, PORTAL, PANGGUAI, QUZHI, BUS, REMOTE_CONFIG }
class IsolatedHttpClient internal constructor(val namespace: NetworkNamespace, val client: HttpClient, val cookies: CookiesStorage) {
    fun close() { client.close() }
}
class HttpClientFactory {
    fun createClient(namespace: NetworkNamespace): IsolatedHttpClient {
        val isPublicConfig = namespace == NetworkNamespace.REMOTE_CONFIG
        val cookies = if (isPublicConfig) NoConfigCookies() else AcceptAllCookiesStorage()
        return IsolatedHttpClient(namespace, platformClient(cookies, isPublicConfig), cookies)
    }
}
private class NoConfigCookies : CookiesStorage {
    override suspend fun get(requestUrl: Url): List<Cookie> = emptyList()
    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) = Unit
    override fun close() = Unit
}
internal expect fun platformClient(cookies: CookiesStorage, isPublicConfig: Boolean): HttpClient
data class NetworkSignal(val hasActiveVpnTransport: Boolean, val hasSystemProxy: Boolean, val isMetered: Boolean)
interface PlatformNetworkSignalProvider { fun currentSignal(): NetworkSignal }
expect class NetworkPlatformContext
expect fun createNetworkSignalProvider(context: NetworkPlatformContext): PlatformNetworkSignalProvider
