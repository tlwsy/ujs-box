package com.ujsbox.core.storage

import app.cash.sqldelight.db.SqlDriver
import com.ujsbox.core.storage.db.UjsBoxCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class StorageNamespace { SCHOOL_AUTH, ACADEMIC, PORTAL, VOLUNTEER, MAIL, CARD, PANGGUAI, QUZHI, BUS, REMOTE_CONFIG, LIBRARY, PARCEL, QUZHI_LOGISTICS, FEEDBACK }
interface SecureStorage {
    fun read(namespace: StorageNamespace, key: String): String?
    fun write(namespace: StorageNamespace, key: String, value: String)
    fun clear(namespace: StorageNamespace)
    fun delete(namespace: StorageNamespace, key: String)
}
/** Test double only. Production callers must supply a system-backed store. */
class InMemorySecureStorage : SecureStorage {
    private val values = MutableStateFlow(emptyMap<Pair<StorageNamespace,String>,String>())
    override fun read(namespace: StorageNamespace, key: String) = values.value[namespace to key]
    override fun write(namespace: StorageNamespace, key: String, value: String) { values.update { it + ((namespace to key) to value) } }
    override fun delete(namespace: StorageNamespace, key: String) { values.update { it - (namespace to key) } }
    override fun clear(namespace: StorageNamespace) { values.update { data -> data.filterKeys { it.first != namespace } } }
}
interface PlatformSecureStorageFactory { fun create(): SecureStorage }
/** Fail closed until the platform provides Keychain or Keystore-backed storage. */
object UnconfiguredSecureStorage : SecureStorage {
    private fun unavailable(): Nothing = throw IllegalStateException("Platform secure storage is not configured")
    override fun read(namespace: StorageNamespace, key: String): String? = unavailable()
    override fun write(namespace: StorageNamespace, key: String, value: String): Unit = unavailable()
    override fun delete(namespace: StorageNamespace, key: String): Unit = unavailable()
    override fun clear(namespace: StorageNamespace): Unit = unavailable()
}
expect class DatabaseDriverFactory { fun createDriver(): SqlDriver; fun createSecureStorage(): SecureStorage }
/** Only non-secret cache records belong here. Credentials use SecureStorage. */
class NamespacedCacheStore(private val driver: SqlDriver) {
    fun close() { driver.close() }
    private val queries = UjsBoxCache(driver).ujsBoxCacheQueries
    fun read(namespace: StorageNamespace, key: String): String? = queries.selectByKey(namespace.name, key).executeAsOneOrNull()
    fun write(namespace: StorageNamespace, key: String, value: String) = queries.upsertEntry(namespace.name, key, value)
    fun clear(namespace: StorageNamespace) = queries.deleteByNamespace(namespace.name)
    fun delete(namespace: StorageNamespace, key: String) = queries.deleteByKey(namespace.name, key)
    fun transaction(block: () -> Unit) = queries.transaction { block() }
}
