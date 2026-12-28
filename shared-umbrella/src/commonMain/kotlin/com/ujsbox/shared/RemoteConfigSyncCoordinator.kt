package com.ujsbox.shared

import com.ujsbox.core.common.*
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val RAW_CONFIG_ROOT = "https://raw.githubusercontent.com/tlwsy/ujs-box/master/config/"

data class RemoteConfigEndpointConfig(
    val primaryUrl: String?,
    val fallbackUrls: List<String> = listOf(RAW_CONFIG_ROOT + "remote-config.json"),
) {
    constructor(primaryUrl: String?) : this(primaryUrl, listOf(RAW_CONFIG_ROOT + "remote-config.json"))
}

@Serializable
private data class CachedConfig(val raw: String, val source: String, val etag: String?)

internal class RemoteConfigSyncCoordinator(
    private val cache: NamespacedCacheStore,
    private val store: RemoteConfigStore,
    private val source: RemoteConfigDataSource,
    config: RemoteConfigEndpointConfig,
) {
    private val namespace = StorageNamespace.REMOTE_CONFIG
    private val key = "flags.v1"
    private val urls = (listOfNotNull(config.primaryUrl) + config.fallbackUrls).filter(String::isNotBlank).distinct()
    private val mutex = Mutex()
    private var retired = false
    private fun load() = try {
        cache.read(namespace, key)?.let { Json.decodeFromString<CachedConfig>(it) }
            ?.takeIf { RemoteConfigStore().applyJson(it.raw) == null }
    } catch (_: Exception) {
        null // Corrupt or unavailable cache must never suppress an unconditional fetch.
    }

    init { load()?.let { store.applyJson(it.raw) } }

    suspend fun refresh() = mutex.withLock {
        if (retired) return@withLock
        try {
            val cached = load()
            val result = source.fetch(urls, cached?.source, cached?.etag)
            if (result is RemoteConfigFetchResult.Updated && result.sourceUrl in urls &&
                store.applyJson(result.rawJson) == null) {
                val snapshot = CachedConfig(result.rawJson, result.sourceUrl, result.etag)
                cache.write(namespace, key, Json.encodeToString(snapshot))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock // A failed refresh never replaces the last persisted snapshot.
        }
    }

    suspend fun retire() = mutex.withLock {
        retired = true
        store.resetToBundledDefaults()
    }
}
