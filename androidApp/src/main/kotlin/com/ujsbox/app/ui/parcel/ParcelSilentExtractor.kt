package com.ujsbox.app.ui.parcel

import android.annotation.SuppressLint
import android.net.http.SslError
import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import com.ujsbox.feature.parcel.ParcelNavigationDecision
import com.ujsbox.feature.parcel.ParcelProjectionScripts
import com.ujsbox.feature.parcel.ParcelSilentExtractFailure
import com.ujsbox.feature.parcel.ParcelWebPolicy
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Headless isolated WebView fallback that executes in-origin `lib-mtop` calls when direct HTTP MTOP
 * hits WAF/baxia checks. Never displays a webpage to the user; reports parsed JSON directly to ViewModel.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ParcelSilentExtractorEffect(
    identityToken: Long,
    parcelsToken: Long,
    waybillToken: Long = 0L,
    waybillQuery: String = "",
    onIdentityResult: (Long, String?, ParcelSilentExtractFailure?) -> Unit,
    onParcelsResult: (Long, String?, ParcelSilentExtractFailure?) -> Unit,
    onWaybillResult: (Long, String?, ParcelSilentExtractFailure?) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    val multiProfileSupported = remember { isParcelIsolatedProfileSupported() }
    val latestIdentityResult by rememberUpdatedState(onIdentityResult)
    val latestParcelsResult by rememberUpdatedState(onParcelsResult)
    val latestWaybillResult by rememberUpdatedState(onWaybillResult)
    val latestWaybillQuery by rememberUpdatedState(waybillQuery)

    suspend fun runSilentExtract(startScript: String, pollScript: String): Pair<String?, ParcelSilentExtractFailure?> {
        if (!multiProfileSupported) return null to ParcelSilentExtractFailure.NETWORK_ERROR
        return withContext(Dispatchers.Main.immediate) {
            var pageLoaded = false
            var redirectFailure: ParcelSilentExtractFailure? = null
            var loadFailed = false

            val webView = WebView(context).apply {
                val isolated = this
                WebViewCompat.setProfile(isolated, PARCEL_WEB_PROFILE)
                ProfileStore.getInstance().getOrCreateProfile(PARCEL_WEB_PROFILE).cookieManager.apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(isolated, true)
                }
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest?) { request?.deny() }
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val candidate = request?.url?.toString().orEmpty()
                        return ParcelWebPolicy.classifyNavigation(candidate) == ParcelNavigationDecision.BLOCK_EXTERNAL
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        val target = url.orEmpty()
                        if (ParcelWebPolicy.isAuthOrChallengeUrl(target)) {
                            redirectFailure = if (target.contains("punish", true) ||
                                target.contains("verify", true) || target.contains("baxia", true)
                            ) {
                                ParcelSilentExtractFailure.RISK_CONTROL
                            } else {
                                ParcelSilentExtractFailure.LOGIN_REQUIRED
                            }
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        val target = url.orEmpty()
                        if (!ParcelWebPolicy.isAuthOrChallengeUrl(target) &&
                            ParcelWebPolicy.isAllowedNavigationUrl(target)
                        ) {
                            pageLoaded = true
                        }
                    }

                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                        handler?.cancel()
                        val failing = error?.url.orEmpty()
                        if (failing.isBlank() ||
                            failing.contains("pages-fast.m.taobao.com", ignoreCase = true) ||
                            failing.contains("pages.m.taobao.com", ignoreCase = true) ||
                            failing.contains("h5api.m.taobao.com", ignoreCase = true)
                        ) {
                            loadFailed = true
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) loadFailed = true
                    }
                }
            }
            ParcelWebSessionCoordinator.register(webView)
            try {
                webView.loadUrl(ParcelWebPolicy.TAOBAO_IDENTITY_URL)
                val waitStart = SystemClock.elapsedRealtime()
                while (!pageLoaded && redirectFailure == null && !loadFailed &&
                    SystemClock.elapsedRealtime() - waitStart < 15_000L
                ) {
                    delay(200L)
                }
                redirectFailure?.let { return@withContext null to it }
                if (loadFailed || !pageLoaded) return@withContext null to ParcelSilentExtractFailure.NETWORK_ERROR

                webView.evaluateJavascript(startScript, null)
                val pollStart = SystemClock.elapsedRealtime()
                while (SystemClock.elapsedRealtime() - pollStart < 15_000L) {
                    delay(350L)
                    redirectFailure?.let { return@withContext null to it }
                    val raw = suspendCancellableCoroutine<String?> { cont ->
                        webView.evaluateJavascript(pollScript) { result ->
                            if (cont.isActive) cont.resume(result)
                        }
                    }
                    val parsed = parseSilentExtractEnvelope(raw)
                    if (parsed != null) {
                        val (status, payloadJson) = parsed
                        if (status == "ok") return@withContext payloadJson to null
                        if (status == "error") return@withContext null to ParcelSilentExtractFailure.NETWORK_ERROR
                    }
                }
                null to ParcelSilentExtractFailure.NETWORK_ERROR
            } finally {
                ParcelWebSessionCoordinator.unregister(webView)
                runCatching {
                    webView.stopLoading()
                    webView.webChromeClient = null
                    webView.webViewClient = WebViewClient()
                    webView.destroy()
                }
            }
        }
    }

    LaunchedEffect(identityToken) {
        if (identityToken == 0L) return@LaunchedEffect
        val (payload, failure) = runSilentExtract(
            ParcelProjectionScripts.START_SILENT_IDENTITY_EXTRACT_SCRIPT,
            ParcelProjectionScripts.POLL_SILENT_IDENTITY_SCRIPT,
        )
        latestIdentityResult(identityToken, payload, failure)
    }

    LaunchedEffect(parcelsToken) {
        if (parcelsToken == 0L) return@LaunchedEffect
        val (payload, failure) = runSilentExtract(
            ParcelProjectionScripts.START_SILENT_PARCELS_EXTRACT_SCRIPT,
            ParcelProjectionScripts.POLL_SILENT_PARCELS_SCRIPT,
        )
        latestParcelsResult(parcelsToken, payload, failure)
    }

    LaunchedEffect(waybillToken) {
        if (waybillToken == 0L) return@LaunchedEffect
        val (payload, failure) = runSilentExtract(
            ParcelProjectionScripts.buildSilentWaybillExtractScript(latestWaybillQuery),
            ParcelProjectionScripts.POLL_SILENT_WAYBILL_SCRIPT,
        )
        latestWaybillResult(waybillToken, payload, failure)
    }
}

private fun parseSilentExtractEnvelope(rawEvaluation: String?): Pair<String, String?>? {
    if (rawEvaluation.isNullOrBlank() || rawEvaluation == "null" || rawEvaluation == "\"\"") return null
    return runCatching {
        val decoded = JSONTokener(rawEvaluation).nextValue()
        val jsonText = when (decoded) {
            is String -> decoded
            is JSONObject -> decoded.toString()
            else -> return null
        }
        if (jsonText.isBlank()) return null
        val obj = JSONObject(jsonText)
        val status = obj.optString("status")
        if (status == "pending" || status.isBlank()) return null
        val payload = obj.optJSONObject("payload")?.toString()
        status to payload
    }.getOrNull()
}
