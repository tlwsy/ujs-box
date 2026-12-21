package com.ujsbox.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.cookies.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.RequestBody
import okio.BufferedSink

// A retryable HTTP response can trigger a follow-up even if connection recovery is disabled.
private class OneShotBody(private val source: RequestBody) : RequestBody() {
    override fun isOneShot() = true
    override fun contentType() = source.contentType()
    override fun contentLength() = source.contentLength()
    override fun writeTo(sink: BufferedSink) = source.writeTo(sink)
}

internal actual fun platformClient(cookies: CookiesStorage, disableRedirects: Boolean, disableReplay: Boolean): HttpClient = HttpClient(OkHttp) {
    followRedirects = !disableRedirects
    if (disableReplay) engine {
        config {
            retryOnConnectionFailure(false)
            followRedirects(false)
            followSslRedirects(false)
            addInterceptor { chain ->
                val request = chain.request()
                val body = request.body
                if (body == null || body.isOneShot()) chain.proceed(request)
                else chain.proceed(request.newBuilder().method(request.method, OneShotBody(body)).build())
            }
        }
    }
    install(io.ktor.client.plugins.HttpTimeout) {
        connectTimeoutMillis = 8_000
        requestTimeoutMillis = 15_000
        socketTimeoutMillis = 15_000
    }
    install(HttpCookies) { storage = cookies }
    install(ContentNegotiation) { json() }
}

actual class NetworkPlatformContext(val context: Context)
actual fun createNetworkSignalProvider(context: NetworkPlatformContext): PlatformNetworkSignalProvider {
    val manager = context.context.getSystemService(ConnectivityManager::class.java)
    return object : PlatformNetworkSignalProvider {
        override fun currentSignal() = NetworkSignal(
            manager?.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            manager?.defaultProxy != null, manager?.isActiveNetworkMetered == true
        )
    }
}
