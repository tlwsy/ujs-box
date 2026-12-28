package com.ujsbox.feature.library

import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

// Composition-root port only. No UI event can create a grant or supply an HTTP header.
internal fun interface LibrarySessionProvider {
    fun authorizedSession(): LibraryAuthorization?
}

@Serializable
internal data class LibraryAuthorization(val token: String, val expiresAtEpochMillis: Long? = null) {
    init {
        require(token.length in 1..8192 && token.all { (it.isLetterOrDigit() && it.code < 128) || it in "-._~+/=" })
    }

    fun checkExpiry() {
        if (expiresAtEpochMillis != null && expiresAtEpochMillis <= Clock.System.now().toEpochMilliseconds()) {
            libraryExpired()
        }
    }

    override fun toString() = "LibraryAuthorization([REDACTED])"
}

internal const val LIBRARY_AUTH_REASON = "需要图书馆授权，请在微信「江苏大学图书馆」公众号中使用座位服务。"

internal class LibraryCredentialStore(private val secure: SecureStorage, private val provider: LibrarySessionProvider?) {
    private val key = "library.access.status.v1"
    private val grantKey = "library.authorization.v1"
    private var initialized = false
    private var revoked = false

    // Called only while holding the repository storage lock. No silent renewal after logout/expiry.
    suspend fun authorization(): LibraryAuthorization? {
        if (provider == null || revoked) return null
        val status = previousAccess()
        if (status == "expired") return null
        if (status?.toLongOrNull()?.let { it <= Clock.System.now().toEpochMilliseconds() } == true) libraryExpired()
        val stored = secure.read(StorageNamespace.LIBRARY, grantKey)
        val grant = when {
            stored != null -> Json.decodeFromString<LibraryAuthorization>(stored)
            initialized -> return null
            else -> provider.authorizedSession()
        }
        initialized = true
        grant?.checkExpiry()
        if (stored == null && grant != null) {
            secure.write(StorageNamespace.LIBRARY, grantKey, Json.encodeToString(grant))
        }
        return grant
    }

    suspend fun previousAccess(): String? = secure.read(StorageNamespace.LIBRARY, key)
    suspend fun verified(info: LibrarySessionInfo) {
        secure.write(StorageNamespace.LIBRARY, key, info.expiresAtEpochMillis?.toString() ?: "verified")
    }
    suspend fun expired() {
        revoked = true
        try { secure.delete(StorageNamespace.LIBRARY, grantKey) }
        finally { secure.write(StorageNamespace.LIBRARY, key, "expired") }
    }

    suspend fun clear() {
        revoked = true
        secure.clear(StorageNamespace.LIBRARY)
    }
}

internal fun libraryImportError(empty: Boolean) = if (empty) "输入为空。$LIBRARY_AUTH_REASON"
    else "无法导入外部登录凭据。$LIBRARY_AUTH_REASON"
