package com.ujsbox.schoolauth

import io.ktor.http.*

data class WrdWebVpnConfig(val gatewayHost: String = "webvpn.ujs.edu.cn", val key: String = "wrdvpnisthebest!", val iv: String = "wrdvpnisthebest!")
class WrdWebVpnUrlRewriter(private val config: WrdWebVpnConfig = WrdWebVpnConfig()) : WebVpnUrlRewriter {
    private val aes = Aes128Core(config.key.encodeToByteArray())
    private val iv = config.iv.encodeToByteArray().also { require(it.size == 16) }
    private val gateway = config.gatewayHost.lowercase().also { require(validHost(it)) }
    override fun rewrite(campusUrl: String): String {
        val url = Url(campusUrl)
        require(url.protocol in listOf(URLProtocol.HTTP, URLProtocol.HTTPS) && url.user == null && url.password == null)
        if (url.host.equals(gateway, true)) return campusUrl
        require(validHost(url.host))
        val segment = url.protocol.name + if (url.port == url.protocol.defaultPort) "" else "-${url.port}"
        val tail = campusUrl.substringAfter("://").dropWhile { it !in "/?#" }
        val payload = iv.toHexString() + aes.cfb(url.host.lowercase().encodeToByteArray(), iv).toHexString()
        return "https://$gateway/$segment/$payload$tail"
    }
    fun restore(webVpnUrl: String): String? {
        val match = Regex("^https://${Regex.escape(gateway)}/(https?)(?:-([0-9]{1,5}))?/([0-9a-f]+)([/?#].*)?$", RegexOption.IGNORE_CASE)
            .matchEntire(webVpnUrl) ?: return null
        val (scheme, port, payload, tail) = match.destructured
        if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
        if (!payload.startsWith(iv.toHexString(), true) || payload.length !in 34..538 || payload.length % 2 != 0) return null
        val host = aes.cfb(payload.substring(32).hexToByteArray(), iv, true).decodeToString()
        if (!validHost(host)) return null
        return "$scheme://$host${if (port.isEmpty()) "" else ":$port"}$tail"
    }
    private fun validHost(host: String) = host.length in 1..253 && host.split('.').all { label ->
        label.matches(Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?"))
    }
}
