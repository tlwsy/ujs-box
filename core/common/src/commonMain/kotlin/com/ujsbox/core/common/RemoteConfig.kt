package com.ujsbox.core.common

import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

data class ModuleFlagConfig(val moduleId: ModuleId, val availability: ModuleAvailability)
data class RemoteConfigSnapshot(val modules: List<ModuleFlagConfig>)
object BundledDefaultConfig {
    val snapshot = RemoteConfigSnapshot(ModuleId.entries.map { ModuleFlagConfig(it, ModuleAvailability.Active) })
}
sealed interface RemoteConfigFetchResult {
    data class Updated(val rawJson: String, val sourceUrl: String, val etag: String?) : RemoteConfigFetchResult
    data object NotModified : RemoteConfigFetchResult
    data class Failed(val error: DomainError) : RemoteConfigFetchResult
}
/** Try trusted public configuration endpoints in order. Send a validator only to its issuing URL. */
interface RemoteConfigDataSource {
    suspend fun fetch(sourceUrls: List<String>, previousSourceUrl: String?, etag: String?): RemoteConfigFetchResult
}
@Serializable private data class ConfigDocument(val modules: List<Flag>)
@Serializable private data class Flag(val key: String, val active: Boolean, val title: String = "", val message: String = "", val originalServiceUrl: String? = null)

/** Configuration events are dispatched on the app's main thread. Invalid documents leave the last snapshot intact. */
class RemoteConfigStore {
    private var base = BundledDefaultConfig.snapshot
    private val overrides = mutableMapOf<ModuleId, ModuleAvailability>()
    private val current = MutableStateFlow(base)
    val snapshot = current.asStateFlow()
    private val flags = ModuleId.entries.associateWith { MutableStateFlow<ModuleAvailability>(ModuleAvailability.Active) }
    fun availabilityFor(moduleId: ModuleId): StateFlow<ModuleAvailability> = flags.getValue(moduleId).asStateFlow()
    fun applyJson(rawJson: String): DomainError? {
        val flags = try { Json.decodeFromString<ConfigDocument>(rawJson).modules }
        catch (e: SerializationException) { return DomainError.ParseFailure("配置格式不正确") }
        val known = ModuleId.entries.associateBy { it.key }
        if (flags.any { it.key !in known || (it.originalServiceUrl != null && !it.originalServiceUrl.startsWith("https://")) } ||
            flags.distinctBy { it.key }.size != flags.size) return DomainError.ParseFailure("配置包含无效模块或地址")
        val byKey = flags.associateBy { it.key }
        base = RemoteConfigSnapshot(ModuleId.entries.map { id ->
            val flag = byKey[id.key]
            ModuleFlagConfig(id, if (flag == null || flag.active) ModuleAvailability.Active
                else ModuleAvailability.Maintenance(MaintenanceNotice(flag.title, flag.message, flag.originalServiceUrl)))
        })
        publish()
        return null
    }
    fun setModuleAvailabilityOverride(moduleId: ModuleId, availability: ModuleAvailability?) {
        if (availability == null) overrides.remove(moduleId) else overrides[moduleId] = availability
        publish()
    }
    fun resetToBundledDefaults() {
        overrides.clear()
        base = BundledDefaultConfig.snapshot
        publish()
    }
    private fun publish() {
        val effective = base.modules.map { it.copy(availability = overrides[it.moduleId] ?: it.availability) }
        current.value = RemoteConfigSnapshot(effective)
        effective.forEach { flags.getValue(it.moduleId).value = it.availability }
    }
}
