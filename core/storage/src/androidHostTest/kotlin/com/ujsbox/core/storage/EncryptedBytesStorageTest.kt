package com.ujsbox.core.storage

import com.google.crypto.tink.*
import com.google.crypto.tink.aead.*
import okio.Buffer
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlin.test.*

class EncryptedBytesStorageTest {
    private fun key(): Aead {
        AeadConfig.register()
        return KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM).getPrimitive(Aead::class.java)
    }
    @Test fun ciphertextIsBoundToNamespace() = runBlocking {
        val key = key()
        val first = EncryptedMapSerializer(key, StorageNamespace.SCHOOL_AUTH)
        val bytes = Buffer().also { first.writeTo(mapOf("test-key" to "fixture-secret"), it) }.readByteArray()
        assertFalse(bytes.decodeToString().contains("fixture-secret"))
        assertEquals("fixture-secret", first.readFrom(Buffer().write(bytes))["test-key"])
        val other = EncryptedMapSerializer(key, StorageNamespace.BUS)
        assertFailsWith<GeneralSecurityException> { other.readFrom(Buffer().write(bytes)) }
        Unit
    }
    @Test fun firstAccessSuspendsCallerAndCancelledInitializationDoesNotWrite() = runBlocking {
        val dir = Files.createTempDirectory("ujs-store-test").toFile()
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val caller = Thread.currentThread()
        val entered = CompletableDeferred<Thread>()
        val release = CountDownLatch(1)
        val ns = StorageNamespace.SCHOOL_AUTH
        try {
            val store = EncryptedBytesStorage({
                assertNotSame(caller, Thread.currentThread())
                dir
            }, {
                entered.complete(Thread.currentThread())
                check(release.await(5, TimeUnit.SECONDS))
                key()
            }, owner)
            assertFalse(entered.isCompleted)
            val writing = launch(start = CoroutineStart.UNDISPATCHED) {
                store.write(ns, "test-key", "cancelled")
            }
            assertNotSame(caller, withTimeout(5_000) { entered.await() })
            assertFalse(writing.isCompleted)
            writing.cancel()
            release.countDown()
            withTimeout(5_000) { writing.join() }
            assertTrue(writing.isCancelled)
            assertNull(store.read(ns, "test-key"))
            store.write(ns, "test-key", "fixture")
            assertEquals("fixture", store.read(ns, "test-key"))
            store.delete(ns, "test-key")
            assertNull(store.read(ns, "test-key"))
        } finally {
            release.countDown()
            owner.coroutineContext.job.cancelAndJoin()
            dir.deleteRecursively()
        }
    }

    @Test fun reopenDatastoreAndClearOnlyOneNamespace() = runBlocking {
        val key = key()
        val dir = Files.createTempDirectory("ujs-store-test").toFile()
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val first = EncryptedBytesStorage({ dir }, { key }, scope)
            first.write(StorageNamespace.SCHOOL_AUTH, "test-key", "synthetic-value")
            first.write(StorageNamespace.QUZHI, "test-key", "unrelated")
            assertFalse(dir.resolve("school_auth.bin").readBytes().decodeToString().contains("synthetic-value"))
            scope.coroutineContext.job.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val next = EncryptedBytesStorage({ dir }, { key }, scope)
            assertEquals("synthetic-value", next.read(StorageNamespace.SCHOOL_AUTH, "test-key"))
            next.clear(StorageNamespace.SCHOOL_AUTH)
            assertNull(next.read(StorageNamespace.SCHOOL_AUTH, "test-key"))
            assertEquals("unrelated", next.read(StorageNamespace.QUZHI, "test-key"))
        } finally { scope.coroutineContext.job.cancelAndJoin(); dir.deleteRecursively() }
    }
}
