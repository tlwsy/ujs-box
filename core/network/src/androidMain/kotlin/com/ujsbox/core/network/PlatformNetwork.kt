package com.ujsbox.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.cookies.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

internal actual fun platformClient(cookies: CookiesStorage, isPublicConfig: Boolean): HttpClient = HttpClient(OkHttp) {
    followRedirects = !isPublicConfig
    install(HttpCookies) { storage = cookies }
    install(ContentNegotiation) { json() }
}

actual class NetworkPlatformContext(val context: Context)
actual fun createNetworkSignalProvider(context: NetworkPlatformContext): PlatformNetworkSignalProvider {
    val manager = context.context.getSystemService(ConnectivityManager::class.java)
    return object : PlatformNetworkSignalProvider {
        override fun currentSignal() = NetworkSignal(
            manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            manager.defaultProxy != null, manager.isActiveNetworkMetered
        )
    }
}
