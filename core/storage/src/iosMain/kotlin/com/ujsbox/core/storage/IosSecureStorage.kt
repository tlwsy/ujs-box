@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.ujsbox.core.storage

import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreFoundation.*
import platform.Security.*

internal class IosSecureStorage : SecureStorage {
    // CFType callbacks retain each inserted string/data until the query is released.
    private fun <T> dictionary(block: (CFMutableDictionaryRef) -> T): T {
        val dict = checkNotNull(CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr))
        return try { block(dict) } finally { CFRelease(dict) }
    }
    private fun string(dict: CFMutableDictionaryRef, key: CFStringRef?, value: String) {
        val ref = checkNotNull(CFStringCreateWithCString(null, value, kCFStringEncodingUTF8))
        try { CFDictionarySetValue(dict, key, ref) } finally { CFRelease(ref) }
    }
    private fun <T> query(namespace: StorageNamespace, key: String?, block: (CFMutableDictionaryRef) -> T): T = dictionary { q ->
        CFDictionarySetValue(q, kSecClass, kSecClassGenericPassword)
        string(q, kSecAttrService, "com.ujsbox.secure.${namespace.name.lowercase()}")
        if (key != null) {
            require('\u0000' !in key)
            string(q, kSecAttrAccount, key)
        }
        block(q)
    }
    private fun checked(status: Int) { check(status == errSecSuccess) { "Keychain unavailable ($status)" } }
    override suspend fun read(namespace: StorageNamespace, key: String): String? =
        withContext(Dispatchers.Default) { readKeychain(namespace, key) }

    private fun readKeychain(namespace: StorageNamespace, key: String): String? = query(namespace, key) { q -> memScoped {
        CFDictionarySetValue(q, kSecReturnData, kCFBooleanTrue)
        CFDictionarySetValue(q, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(q, result.ptr)
        if (status == errSecItemNotFound) return@memScoped null
        checked(status)
        val data: CFDataRef = checkNotNull(result.value).reinterpret()
        try {
            val length = CFDataGetLength(data).toInt()
            if (length == 0) "" else CFDataGetBytePtr(data)!!.reinterpret<ByteVar>().readBytes(length).decodeToString()
        } finally { CFRelease(data) }
    } }
    override suspend fun write(namespace: StorageNamespace, key: String, value: String) =
        withContext(Dispatchers.Default) { writeKeychain(namespace, key, value) }

    private fun writeKeychain(namespace: StorageNamespace, key: String, value: String) = query(namespace, key) { q ->
        val bytes = value.encodeToByteArray()
        val data = checkNotNull(bytes.usePinned { CFDataCreate(null, if (bytes.isEmpty()) null else it.addressOf(0).reinterpret(), bytes.size.toLong()) })
        try {
            dictionary { changes ->
                CFDictionarySetValue(changes, kSecValueData, data)
                CFDictionarySetValue(changes, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                val status = SecItemUpdate(q, changes)
                if (status == errSecItemNotFound) {
                    query(namespace, key) { add ->
                        CFDictionarySetValue(add, kSecValueData, data)
                        CFDictionarySetValue(add, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                        val added = SecItemAdd(add, null)
                        checked(if (added == errSecDuplicateItem) SecItemUpdate(q, changes) else added)
                    }
                } else checked(status)
            }
        } finally { CFRelease(data) }
    }
    private fun remove(namespace: StorageNamespace, key: String?) = query(namespace, key) { q ->
        val status = SecItemDelete(q)
        if (status != errSecItemNotFound) checked(status)
    }
    override suspend fun delete(namespace: StorageNamespace, key: String) = withContext(Dispatchers.Default) { remove(namespace, key) }
    override suspend fun clear(namespace: StorageNamespace) = withContext(Dispatchers.Default) { remove(namespace, null) }
}
