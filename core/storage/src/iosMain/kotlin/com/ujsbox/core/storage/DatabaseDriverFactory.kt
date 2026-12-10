package com.ujsbox.core.storage

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.ujsbox.core.storage.db.UjsBoxCache

actual class DatabaseDriverFactory() {
    actual fun createDriver(): SqlDriver = NativeSqliteDriver(UjsBoxCache.Schema, "ujsbox-cache.db")
}
