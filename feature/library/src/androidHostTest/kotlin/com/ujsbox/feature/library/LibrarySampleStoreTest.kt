package com.ujsbox.feature.library

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import kotlinx.serialization.json.*
import kotlin.test.*

class LibrarySampleStoreTest {
    @Test fun perHallThrottleBoundedBufferAndStrictFields() {
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        try {
            val store = LibrarySampleStore(cache)
            fun samples() = Json.parseToJsonElement(requireNotNull(
                cache.read(StorageNamespace.LIBRARY, "library.crowding.samples.v1"))).jsonArray
            val original = LibraryFixtures.overview(0L).summary
            store.append(original)
            store.append(original.copy(updatedAtEpochMillis = 899_999L))
            assertEquals(5, samples().size)
            assertEquals(4, samples().first().jsonObject.getValue("weekday").jsonPrimitive.int)
            assertEquals(8, samples().first().jsonObject.getValue("hourOfDay").jsonPrimitive.int)
            store.append(original.copy(updatedAtEpochMillis = 900_000L))
            assertEquals(10, samples().size)
            val many = List(500) { original.halls.first().copy(libId = it + 1) }
            store.append(LibraryCachedOverview(many, 1_800_000L))
            val result = samples()
            assertEquals(500, result.size)
            assertTrue(result.all { it.jsonObject.getValue("timestampEpochMillis").jsonPrimitive.long == 1_800_000L })
            val allowed = setOf("timestampEpochMillis", "libId", "seatsTotal", "seatsUsed", "seatsAvailable", "weekday", "hourOfDay")
            assertTrue(result.all { it.jsonObject.keys == allowed })
        } finally { cache.close() }
    }
}
