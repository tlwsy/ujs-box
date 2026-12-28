package com.ujsbox.core.storage

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.core.okio.OkioSerializer
import okio.BufferedSource
import okio.BufferedSink
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import java.io.File
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

internal class EncryptedMapSerializer(private val aead: Aead, namespace: StorageNamespace) : OkioSerializer<Map<String, String>> {
    private val associatedData = namespace.name.encodeToByteArray()
    override val defaultValue = emptyMap<String, String>()
    override suspend fun readFrom(source: BufferedSource): Map<String, String> =
        Json.decodeFromString(aead.decrypt(source.readByteArray(), associatedData).decodeToString())
    override suspend fun writeTo(t: Map<String, String>, sink: BufferedSink) {
        sink.write(aead.encrypt(Json.encodeToString(t).encodeToByteArray(), associatedData))
    }
}

internal class EncryptedBytesStorage(
    private val directory: () -> File, private val aead: () -> Aead,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
) : SecureStorage {
    private val stores = StorageNamespace.entries.associateWith { namespace -> lazy {
        DataStoreFactory.create(OkioStorage(FileSystem.SYSTEM, EncryptedMapSerializer(aead(), namespace)) {
            File(directory(), "${namespace.name.lowercase()}.bin").toOkioPath()
        }, scope = scope)
    } }
    override suspend fun read(namespace: StorageNamespace, key: String): String? = withContext(Dispatchers.IO) {
        stores.getValue(namespace).value.data.first()[key]
    }
    private suspend fun update(namespace: StorageNamespace, transform: (Map<String, String>) -> Map<String, String>) {
        withContext(Dispatchers.IO) {
            val store = stores.getValue(namespace).value
            ensureActive()
            store.updateData { transform(it) }
        }
    }
    override suspend fun write(namespace: StorageNamespace, key: String, value: String) = update(namespace) { it + (key to value) }
    override suspend fun delete(namespace: StorageNamespace, key: String) = update(namespace) { it - key }
    override suspend fun clear(namespace: StorageNamespace) = update(namespace) { emptyMap() }
}

internal fun allowSoftwareKeystore(isDebuggable: Boolean, isEmulator: Boolean): Boolean = isDebuggable && isEmulator

internal fun isAndroidEmulator(
    fingerprint: String = Build.FINGERPRINT,
    hardware: String = Build.HARDWARE,
    product: String = Build.PRODUCT,
    model: String = Build.MODEL,
): Boolean = fingerprint.startsWith("generic", ignoreCase = true) ||
    fingerprint.contains("emulator", ignoreCase = true) ||
    fingerprint.contains("sdk_gphone", ignoreCase = true) ||
    hardware.contains("goldfish", ignoreCase = true) ||
    hardware.contains("ranchu", ignoreCase = true) ||
    product.contains("sdk_gphone", ignoreCase = true) ||
    product.contains("emulator", ignoreCase = true) ||
    model.contains("Emulator", ignoreCase = true) ||
    model.contains("Android SDK built for", ignoreCase = true)

// One DataStore owner per file per process, including during container recreation.
internal object AndroidSecureStorage {
    private var instance: SecureStorage? = null
    @Synchronized operator fun invoke(context: Context): SecureStorage = instance ?: run {
        val primitive = lazy { createPrimitive(context) }
        EncryptedBytesStorage({ File(context.noBackupFilesDir, "ujsbox_secure") }, { primitive.value }).also { instance = it }
    }

    @Suppress("DEPRECATION")
    private fun createPrimitive(context: Context): Aead {
        AeadConfig.register()
        val alias = "ujsbox_master_key"
        val uri = "android-keystore://$alias"
        // Establish and check the master key before the manager can create a keyset.
        AndroidKeystoreKmsClient.getOrGenerateNewAeadKey(uri)
        val master = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null) as SecretKey
        val info = SecretKeyFactory.getInstance(master.algorithm, "AndroidKeyStore").getKeySpec(master, KeyInfo::class.java) as KeyInfo
        val hasHardwareSecurity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, KeyProperties.SECURITY_LEVEL_STRONGBOX -> true
                else -> false
            }
        } else {
            info.isInsideSecureHardware
        }
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        check(hasHardwareSecurity || allowSoftwareKeystore(isDebuggable, isAndroidEmulator())) {
            "Hardware-backed secure storage is unavailable"
        }
        val manager = AndroidKeysetManager.Builder().withSharedPref(context, "keyset", "ujsbox_secure_keys")
            .withMasterKeyUri(uri).withKeyTemplate(KeyTemplates.get("AES256_GCM")).build()
        check(manager.isUsingKeystore) { "Secure keyset unavailable" }
        return manager.keysetHandle.getPrimitive(Aead::class.java)
    }
}
