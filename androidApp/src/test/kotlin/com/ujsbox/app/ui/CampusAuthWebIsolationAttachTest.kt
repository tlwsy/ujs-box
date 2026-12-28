package com.ujsbox.app.ui

import android.app.Application
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class CampusAuthWebIsolationAttachTest {
    @Test
    fun attachExceptionIsCaughtBySessionHandleAndReturnsFalse() = runBlocking {
        var runtimeAttachCalls = 0
        val engine = CampusAuthWebIsolationEngine(
            object : CampusAuthProfileStoreGateway {
                override fun probeMultiProfileSupport() = CampusAuthMultiProfileSupport.SUPPORTED
                override fun allProfileNames() = emptyList<String>()
                override fun getOrCreateProfile(name: String) = object : CampusAuthProfileRuntime {
                    override val name: String = name
                    override val cookieManager: CookieManager
                        get() = error("unused")

                    override fun attach(webView: WebView): Boolean {
                        runtimeAttachCalls += 1
                        throw IllegalStateException("setProfile failed")
                    }

                    override suspend fun clearCookies() = true
                    override fun clearWebStorage() = true
                }

                override fun deleteProfile(name: String) = true
            },
        )

        val acquired = engine.acquireSession()
        assertTrue(acquired is CampusAuthWebSessionAcquisition.Ready)
        val handle = (acquired as CampusAuthWebSessionAcquisition.Ready).handle
        val webView = WebView(ApplicationProvider.getApplicationContext())
        try {
            assertFalse(handle.attach(webView))
            assertEquals(0, runtimeAttachCalls)
            assertTrue(handle.clearState())
            assertFalse(handle.attach(webView))
            assertEquals(1, runtimeAttachCalls)
        } finally {
            webView.destroy()
            assertTrue(handle.cleanup())
        }
    }
}
