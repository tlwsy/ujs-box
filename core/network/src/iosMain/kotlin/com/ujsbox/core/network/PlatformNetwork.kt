package com.ujsbox.core.network

import kotlinx.cinterop.*
import platform.posix.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.cookies.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json

internal actual fun platformClient(cookies: CookiesStorage, disableRedirects: Boolean): HttpClient = HttpClient(Darwin) {
    followRedirects = !disableRedirects
    install(io.ktor.client.plugins.HttpTimeout) {
        connectTimeoutMillis = 8_000
        requestTimeoutMillis = 15_000
        socketTimeoutMillis = 15_000
    }
    install(HttpCookies) { storage = cookies }
    install(ContentNegotiation) { json() }
    engine { configureSession { setHTTPShouldSetCookies(false); setHTTPCookieStorage(null) } }
}

actual class NetworkPlatformContext
// A visible tunnel is only a weak hint for the campus reachability probe.
@OptIn(ExperimentalForeignApi::class)
actual fun createNetworkSignalProvider(context: NetworkPlatformContext): PlatformNetworkSignalProvider = object : PlatformNetworkSignalProvider {
    override fun currentSignal(): NetworkSignal = memScoped {
        val head = alloc<CPointerVar<ifaddrs>>()
        val tunnel = if (getifaddrs(head.ptr) != 0) false else try {
            generateSequence(head.value) { it.pointed.ifa_next }.any {
                it.pointed.ifa_name?.toKString()?.startsWith("utun") == true
            }
        } finally { freeifaddrs(head.value) }
        NetworkSignal(tunnel, false, false)
    }
}
