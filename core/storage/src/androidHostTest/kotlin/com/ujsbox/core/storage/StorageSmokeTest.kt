package com.ujsbox.core.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.storage.db.UjsBoxCache
import kotlin.test.*

class StorageSmokeTest {
    @Test fun sqliteIsolationAndUpsert() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            UjsBoxCache.Schema.create(driver)
            val cache = NamespacedCacheStore(driver)
            cache.write(StorageNamespace.ACADEMIC, "key", "a")
            cache.write(StorageNamespace.BUS, "key", "b")
            cache.write(StorageNamespace.BUS, "key", "updated")
            cache.clear(StorageNamespace.ACADEMIC)
            assertNull(cache.read(StorageNamespace.ACADEMIC, "key"))
            assertEquals("updated", cache.read(StorageNamespace.BUS, "key"))
        } finally { driver.close() }
    }
    @Test fun secureNamespaceIsolation() = kotlinx.coroutines.runBlocking {
        val store = InMemorySecureStorage()
        store.write(StorageNamespace.SCHOOL_AUTH, "k", "a")
        store.write(StorageNamespace.QUZHI, "k", "b")
        store.clear(StorageNamespace.QUZHI)
        assertEquals("a", store.read(StorageNamespace.SCHOOL_AUTH, "k"))
        assertNull(store.read(StorageNamespace.QUZHI, "k"))
    }
}
