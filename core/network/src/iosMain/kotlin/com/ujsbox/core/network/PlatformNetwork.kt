@file:OptIn(ExperimentalForeignApi::class)

package com.ujsbox.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.cookies.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CFNetwork.CFNetworkCopySystemProxySettings
import platform.Foundation.*

internal actual fun platformClient(cookies: CookiesStorage, disableRedirects: Boolean, disableReplay: Boolean): HttpClient = HttpClient(Darwin) {
    followRedirects = !disableRedirects
    install(io.ktor.client.plugins.HttpTimeout) {
        connectTimeoutMillis = 8_000
        requestTimeoutMillis = 15_000
        socketTimeoutMillis = 15_000
    }
    install(HttpCookies) { storage = cookies }
    install(ContentNegotiation) { json() }
    engine {
        configureSession {
            setHTTPShouldSetCookies(false)
            setHTTPCookieStorage(null)
            if (disableReplay) setURLCredentialStorage(null)
            // Keep authenticated responses, including water commands, out of the shared NSURLCache.
            if (disableRedirects) setURLCache(null)
        }
    }
}

actual class NetworkPlatformContext

private val tunnelPrefixes = listOf("utun", "tun", "tap", "ppp", "ipsec")
private val proxyEnableKeys = listOf("HTTPEnable", "HTTPSEnable", "ProxyAutoConfigEnable", "SOCKSEnable")
private val proxyHostKeys = listOf("HTTPProxy", "HTTPSProxy")

private fun isTruthyFlag(value: Any?): Boolean = when (value) {
    is Boolean -> value
    is Number -> value.toDouble() != 0.0
    is NSNumber -> value.doubleValue != 0.0
    else -> false
}

actual fun createNetworkSignalProvider(context: NetworkPlatformContext): PlatformNetworkSignalProvider = object : PlatformNetworkSignalProvider {
    override fun currentSignal(): NetworkSignal {
        val cfDict = CFNetworkCopySystemProxySettings() ?: return NetworkSignal(false, false, false)
        val settings = CFBridgingRelease(cfDict) as? NSDictionary ?: return NetworkSignal(false, false, false)

        // Scoped tunnels and proxy settings are only weak hints for the campus reachability probe.
        val scoped = settings.objectForKey("__SCOPED__") as? NSDictionary
        val hasTunnel = scoped?.allKeys?.any { key ->
            val name = key.toString()
            tunnelPrefixes.any { prefix -> name.startsWith(prefix, ignoreCase = true) }
        } == true
        val hasProxy = proxyEnableKeys.any { isTruthyFlag(settings.objectForKey(it)) } ||
            proxyHostKeys.any { !(settings.objectForKey(it) as? String).isNullOrBlank() }

        return NetworkSignal(hasActiveVpnTransport = hasTunnel, hasSystemProxy = hasProxy, isMetered = false)
    }
}
