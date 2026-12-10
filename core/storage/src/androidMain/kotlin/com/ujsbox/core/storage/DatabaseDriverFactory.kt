package com.ujsbox.core.storage

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.ujsbox.core.storage.db.UjsBoxCache

actual class DatabaseDriverFactory(private val context: android.content.Context) {
    actual fun createSecureStorage(): SecureStorage = AndroidSecureStorage(context.applicationContext)
    actual fun createDriver(): SqlDriver = AndroidSqliteDriver(UjsBoxCache.Schema, context.applicationContext, "ujsbox-cache.db")
}
