package com.ujsbox.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.TestWebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.network.NetworkSignal
import com.ujsbox.core.network.PlatformNetworkSignalProvider
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.schoolauth.CampusHttpExecutor
import com.ujsbox.schoolauth.DefaultCampusAuthRepository
import com.ujsbox.schoolauth.DefaultCampusSessionClient
import com.ujsbox.schoolauth.VpnConflictProbe
import com.ujsbox.schoolauth.WrdWebVpnUrlRewriter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.HttpStatusCode
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class CampusWebViewLifecycleTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun newSessionClient(): DefaultCampusSessionClient {
        val rewriter = WrdWebVpnUrlRewriter()
        val storage = InMemorySecureStorage()
        val cookies = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH)
        val rawClient = HttpClient(MockEngine { respond("", HttpStatusCode.OK) }) {
            followRedirects = false
            install(HttpCookies) { this.storage = cookies }
        }
        val http = CampusHttpExecutor(
            httpClient = IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, rawClient, cookies),
            signalProvider = object : PlatformNetworkSignalProvider {
                override fun currentSignal() = NetworkSignal(
                    hasActiveVpnTransport = false,
                    hasSystemProxy = false,
                    isMetered = false,
                )
            },
            vpnProbe = VpnConflictProbe(),
            urlRewriter = rewriter,
        )
        val repo = DefaultCampusAuthRepository(http, cookies, storage)
        return DefaultCampusSessionClient(http, cookies, repo, rewriter)
    }

    private fun fakeRequest(url: String, mainFrame: Boolean): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame(): Boolean = mainFrame
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    private fun fakeRenderDetail(): RenderProcessGoneDetail = object : RenderProcessGoneDetail() {
        override fun didCrash(): Boolean = true
        override fun rendererPriorityAtExit(): Int = 0
    }

    private class TrackingWebView(
        context: Context,
        private val throwOnStopLoading: Boolean = false,
        private val throwOnClearHistory: Boolean = false,
    ) : WebView(context) {
        var clearCacheIncludeDisk: Boolean? = null
        var loadedUrls = mutableListOf<String>()
        var destroyed = false
        var stopped = false

        override fun stopLoading() {
            stopped = true
            if (throwOnStopLoading) throw IllegalStateException("stopLoading failed")
            super.stopLoading()
        }

        override fun clearHistory() {
            if (throwOnClearHistory) throw IllegalStateException("clearHistory failed")
            super.clearHistory()
        }

        override fun clearCache(includeDiskFiles: Boolean) {
            clearCacheIncludeDisk = includeDiskFiles
            super.clearCache(includeDiskFiles)
        }

        override fun loadUrl(url: String) {
            loadedUrls += url
            super.loadUrl(url)
        }

        override fun destroy() {
            destroyed = true
            super.destroy()
        }
    }

    @Test
    fun destroyActiveAndRenderGoneHelpersAlwaysDetachAndDestroyWithoutDiskCacheWipeOrAboutBlank() {
        val parent = FrameLayout(context)
        val activeView = TrackingWebView(context, throwOnStopLoading = true, throwOnClearHistory = true)
        parent.addView(activeView)

        destroyActiveCampusWebView(activeView)

        assertNull(activeView.parent)
        assertTrue(activeView.destroyed)
        assertEquals(false, activeView.clearCacheIncludeDisk)
        assertTrue(activeView.loadedUrls.isEmpty())

        val renderGoneView = TrackingWebView(context, throwOnStopLoading = true)
        parent.addView(renderGoneView)

        destroyRenderGoneCampusWebView(renderGoneView)

        assertNull(renderGoneView.parent)
        assertTrue(renderGoneView.destroyed)
        assertFalse(renderGoneView.stopped)
        assertNull(renderGoneView.clearCacheIncludeDisk)
        assertTrue(renderGoneView.loadedUrls.isEmpty())
    }

    @Test
    fun detachUnattachedHelperDisablesJsWithoutDestroyingViewReturnedToAndroidView() {
        val view = TrackingWebView(context)
        view.settings.javaScriptEnabled = true

        detachUnattachedCampusWebView(view)

        assertFalse(view.settings.javaScriptEnabled)
        assertTrue(view.stopped)
        assertFalse(view.destroyed)
        view.destroy()
    }

    @Test
    fun campusAuthWebViewClientHandlesSslHandshakeErrorAndRenderProcessGone() {
        val client = newSessionClient()
        val view = WebView(context)
        val staleView = WebView(context)
        val activeRef = AtomicReference<WebView?>(view)
        val sessionActive = AtomicBoolean(true)
        val submitGate = CampusAuthWebSubmitGate()
        var sslFailures = 0
        var activeRenderGone = 0
        var staleRenderGone = 0

        val dummyHandle = object : CampusAuthWebSessionHandle {
            override val isIsolatedProfile: Boolean = true
            override val cookieManager: CookieManager get() = error("unused")
            override fun attach(webView: WebView): Boolean = true
            override suspend fun clearState(): Boolean = true
            override suspend fun cleanup(): Boolean = true
        }

        val webViewClient = createCampusAuthWebViewClient(
            currentView = view,
            viaWebVpn = false,
            loginUrl = "https://pass.ujs.edu.cn/cas/login",
            campusSessionClient = client,
            webSession = dummyHandle,
            submitGate = submitGate,
            activeWebViewRef = activeRef,
            sessionActive = sessionActive,
            onNotice = { _, _ -> },
            onRecordWebVpnCasPath = {},
            snapshotValidatedCasPaths = { emptySet() },
            onAutoComplete = { _, _ -> },
            onSslFailure = {
                sslFailures += 1
                submitGate.blockSubmission()
            },
            onRenderGoneActive = {
                activeRenderGone += 1
                activeRef.set(null)
                sessionActive.set(false)
            },
            onRenderGoneStale = { staleRenderGone += 1 },
        )

        try {
            // Subresource SSL handshake error or non-SSL main-frame error must not terminate session
            webViewClient.onReceivedError(
                view,
                fakeRequest("https://pass.ujs.edu.cn/cas/asset.js", mainFrame = false),
                TestWebResourceError(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE),
            )
            webViewClient.onReceivedError(
                view,
                fakeRequest("https://pass.ujs.edu.cn/cas/login", mainFrame = true),
                TestWebResourceError(WebViewClient.ERROR_TIMEOUT),
            )
            assertEquals(0, sslFailures)

            // Main-frame SSL handshake failure must terminate and block submission while keeping cancel usable
            webViewClient.onReceivedError(
                view,
                fakeRequest("https://pass.ujs.edu.cn/cas/login", mainFrame = true),
                TestWebResourceError(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE),
            )
            assertEquals(1, sslFailures)
            assertTrue(submitGate.submitBlocked)
            assertFalse(submitGate.tryBeginSubmit())
            assertTrue(submitGate.tryCloseForCancel())

            // Stale view render crash only destroys stale view and returns true
            assertTrue(webViewClient.onRenderProcessGone(staleView, fakeRenderDetail()))
            assertEquals(1, staleRenderGone)
            assertEquals(0, activeRenderGone)

            // Active view render crash terminates active session and returns true
            assertTrue(webViewClient.onRenderProcessGone(view, fakeRenderDetail()))
            assertEquals(1, activeRenderGone)
        } finally {
            view.destroy()
            staleView.destroy()
        }
    }

    @Test
    fun portalWebViewClientHandlesSslHandshakeErrorAndRenderProcessGone() {
        val client = newSessionClient()
        val view = WebView(context)
        val staleView = WebView(context)
        val activeRef = AtomicReference<WebView?>(view)
        val sessionActive = AtomicBoolean(true)
        var sslFailures = 0
        var activeRenderGone = 0
        var staleRenderGone = 0

        val webViewClient = createPortalWebViewClient(
            currentView = view,
            viaWebVpn = false,
            campusSessionClient = client,
            activeWebViewRef = activeRef,
            sessionActive = sessionActive,
            onNotice = {},
            onSslFailure = { sslFailures += 1 },
            onRenderGoneActive = {
                activeRenderGone += 1
                activeRef.set(null)
                sessionActive.set(false)
            },
            onRenderGoneStale = { staleRenderGone += 1 },
        )

        try {
            webViewClient.onReceivedError(
                view,
                fakeRequest("https://ehall.ujs.edu.cn/app.js", mainFrame = false),
                TestWebResourceError(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE),
            )
            assertEquals(0, sslFailures)

            webViewClient.onReceivedError(
                view,
                fakeRequest("https://ehall.ujs.edu.cn/", mainFrame = true),
                TestWebResourceError(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE),
            )
            assertEquals(1, sslFailures)

            assertTrue(webViewClient.onRenderProcessGone(staleView, fakeRenderDetail()))
            assertEquals(1, staleRenderGone)
            assertEquals(0, activeRenderGone)

            assertTrue(webViewClient.onRenderProcessGone(view, fakeRenderDetail()))
            assertEquals(1, activeRenderGone)
        } finally {
            view.destroy()
            staleView.destroy()
        }
    }
}
