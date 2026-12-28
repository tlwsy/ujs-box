package com.ujsbox.core.storage

import app.cash.sqldelight.db.SqlDriver
import com.ujsbox.core.storage.db.UjsBoxCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class StorageNamespace { SCHOOL_AUTH, ACADEMIC, PORTAL, VOLUNTEER, MAIL, CARD, PANGGUAI, QUZHI, BUS, REMOTE_CONFIG, LIBRARY, PARCEL, QUZHI_LOGISTICS, FEEDBACK }
interface SecureStorage {
    @Throws(Exception::class)
    suspend fun read(namespace: StorageNamespace, key: String): String?
    @Throws(Exception::class)
    suspend fun write(namespace: StorageNamespace, key: String, value: String)
    @Throws(Exception::class)
    suspend fun clear(namespace: StorageNamespace)
    @Throws(Exception::class)
    suspend fun delete(namespace: StorageNamespace, key: String)
}
/** Test double only. Production callers must supply a system-backed store. */
class InMemorySecureStorage : SecureStorage {
    private val values = MutableStateFlow(emptyMap<Pair<StorageNamespace,String>,String>())
    override suspend fun read(namespace: StorageNamespace, key: String) = values.value[namespace to key]
    override suspend fun write(namespace: StorageNamespace, key: String, value: String) { values.update { it + ((namespace to key) to value) } }
    override suspend fun delete(namespace: StorageNamespace, key: String) { values.update { it - (namespace to key) } }
    override suspend fun clear(namespace: StorageNamespace) { values.update { data -> data.filterKeys { it.first != namespace } } }
}
interface PlatformSecureStorageFactory { fun create(): SecureStorage }
/** Fail closed until the platform provides Keychain or Keystore-backed storage. */
object UnconfiguredSecureStorage : SecureStorage {
    private fun unavailable(): Nothing = throw IllegalStateException("Platform secure storage is not configured")
    override suspend fun read(namespace: StorageNamespace, key: String): String? = unavailable()
    override suspend fun write(namespace: StorageNamespace, key: String, value: String): Unit = unavailable()
    override suspend fun delete(namespace: StorageNamespace, key: String): Unit = unavailable()
    override suspend fun clear(namespace: StorageNamespace): Unit = unavailable()
}
expect class DatabaseDriverFactory { fun createDriver(): SqlDriver; fun createSecureStorage(): SecureStorage }
/** Only non-secret cache records belong here. Credentials use SecureStorage. */
class NamespacedCacheStore(private val driver: SqlDriver) {
    fun close() { driver.close() }
    private val queries = UjsBoxCache(driver).ujsBoxCacheQueries
    fun read(namespace: StorageNamespace, key: String): String? = queries.selectByKey(namespace.name, key).executeAsOneOrNull()
    private val retired = MutableStateFlow(false)
    fun write(namespace: StorageNamespace, key: String, value: String) = transaction {
        check(!retired.value) { "Cache retired after data wipe" }
        queries.upsertEntry(namespace.name, key, value)
    }

    /** After a full wipe, stale view models must never repopulate the database. */
    @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)
    @kotlin.native.HiddenFromObjC
    fun retireAndClear() {
        retired.value = true
        transaction { StorageNamespace.entries.forEach(::clear) }
    }
    fun clear(namespace: StorageNamespace) = queries.deleteByNamespace(namespace.name)
    fun delete(namespace: StorageNamespace, key: String) = queries.deleteByKey(namespace.name, key)
    fun transaction(block: () -> Unit) = queries.transaction { block() }
}
