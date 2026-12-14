package com.ujsbox.shared

import com.ujsbox.core.network.HttpClientFactory
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.feature.bus.BusLiveActivitySnapshot
import com.ujsbox.feature.bus.DefaultBusRepository
import io.ktor.client.plugins.cookies.ConstantCookiesStorage

/** For background intents: never bootstrap AppContainer, SQLite, Keychain, or device location. */
object BusLiveActivityBridge {
    suspend fun fetchSnapshot(lineId: String, boardingStop: String? = null): BusLiveActivitySnapshot =
        fetchAndClose(HttpClientFactory().createClient(NetworkNamespace.BUS, ConstantCookiesStorage()), lineId, boardingStop)

    internal suspend fun fetchAndClose(base: IsolatedHttpClient, lineId: String, boardingStop: String?): BusLiveActivitySnapshot {
        try {
            val transport = IsolatedHttpClient(base.namespace, base.client.config { followRedirects = false }, base.cookies)
            try {
                return DefaultBusRepository.fetchCampusLiveActivitySnapshot(transport, lineId, boardingStop)
            } finally {
                transport.close()
            }
        } finally {
            base.close()
        }
    }
}
