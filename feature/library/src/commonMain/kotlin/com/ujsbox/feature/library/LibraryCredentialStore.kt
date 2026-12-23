package com.ujsbox.feature.library

import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace

internal const val LIBRARY_AUTH_REASON = "需要图书馆授权，请在微信「江苏大学图书馆」公众号中使用座位服务。"

// This build has no registered vendor OAuth grant. Only remember the status of a successful
// service response, never accept another client's headers, cookies or exported session.
internal class LibraryCredentialStore(private val secure: SecureStorage) {
    private val key = "library.access.status.v1"

    fun previousAccess(): String? = secure.read(StorageNamespace.LIBRARY, key)
    fun verified(info: LibrarySessionInfo) {
        secure.write(StorageNamespace.LIBRARY, key, info.expiresAtEpochMillis?.toString() ?: "verified")
    }
    fun expired() = secure.write(StorageNamespace.LIBRARY, key, "expired")
    fun clear() = secure.clear(StorageNamespace.LIBRARY)
}

internal fun libraryImportError(empty: Boolean) = if (empty) "输入为空。$LIBRARY_AUTH_REASON"
    else "无法导入外部登录凭据。$LIBRARY_AUTH_REASON"
