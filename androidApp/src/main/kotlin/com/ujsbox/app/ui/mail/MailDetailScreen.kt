package com.ujsbox.app.ui.mail

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.app.ui.CampusRecordError
import com.ujsbox.feature.mail.*
import java.io.ByteArrayInputStream

@Composable
internal fun MailDetailScreen(
    detail: MailDetail,
    state: MailUiState,
    viewModel: MailViewModel,
    onLogin: () -> Unit,
    requestDelete: (String) -> Unit,
    allowsWebmail: Boolean = true,
) {
    val mail = detail.envelope
    key(mail.mailId) {
        state.download?.let { SaveMailFile(it, viewModel) }
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // Bound the independently scrollable header so a long recipient list cannot hide the body.
                val headerLimit = maxHeight / 2
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = headerLimit).verticalScroll(rememberScrollState())) {
                        state.error?.let { CampusRecordError(it, onLogin, viewModel::refresh) }
                        MailHeader(detail, state, viewModel)
                    }
                    if (state.busy || state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    MailBody(detail, Modifier.fillMaxWidth().weight(1f))
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = UjsSpacing.xs),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.toggleRead(mail.mailId) }, enabled = state.canOperate,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text(mail.readAction) }
                    MailStar(mail, state.canOperate) { viewModel.toggleStar(mail.mailId) }
                    IconButton(onClick = { requestDelete(mail.mailId) }, enabled = state.canOperate,
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Icon(painterResource(R.drawable.ic_delete), "删除邮件")
                    }
                    TextButton(onClick = { viewModel.compose(true) }, enabled = allowsWebmail && state.canOperate,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("回复") }
                }
            }
        }
    }
}

@Composable
private fun SaveMailFile(file: MailFile, model: MailViewModel) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val type = remember(file) {
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(type)) { uri ->
        if (uri == null) model.cancelDownload(file)
        else scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(file.copyBytes()) }
                }
                model.finishDownload(file, true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { model.finishDownload(file, false) }
        }
    }
    var launched by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(file) {
        if (!launched) {
            launched = true
            try { saver.launch(file.name) }
            catch (_: ActivityNotFoundException) { model.finishDownload(file, false) }
        }
    }
}

@Composable
private fun MailHeader(detail: MailDetail, state: MailUiState, model: MailViewModel) {
    val mail = detail.envelope
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var expanded by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        UjsRadius.cardShape, color = colors.surfaceContainerLow) {
        Column(Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            SelectionContainer {
                Text(mail.displaySubject, Modifier.semantics { heading() }, style = type.titleLarge)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Box(Modifier.size(UjsTouchTarget.minimum).background(colors.secondaryContainer, UjsRadius.capsuleShape),
                    contentAlignment = Alignment.Center) {
                    val sender = mail.displaySender.trim()
                    Text(sender.substring(0, sender.offsetByCodePoints(0, 1)).uppercase(),
                        style = type.titleMedium, color = colors.onSecondaryContainer)
                }
                SelectionContainer(Modifier.weight(1f)) {
                    Column {
                        Text(mail.displaySender, style = type.titleMedium)
                        if (mail.senderAddress.isNotBlank() && mail.senderAddress != mail.displaySender) {
                            Text(mail.senderAddress, style = type.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (detail.recipients.isNotEmpty() || detail.ccRecipients.isNotEmpty()) {
                    IconToggleButton(checked = expanded, onCheckedChange = { expanded = it },
                        modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                            if (expanded) "收起收件人和抄送" else "展开收件人和抄送")
                    }
                }
            }
            if (expanded) SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    if (detail.recipients.isNotEmpty()) Text("收件人：${detail.recipients.joinToString("、")}", style = type.bodyMedium)
                    if (detail.ccRecipients.isNotEmpty()) Text("抄送：${detail.ccRecipients.joinToString("、")}", style = type.bodyMedium)
                }
            }
            Text(listOf(mail.formattedTime(full = true), detail.sizeLabel).filter { it.isNotBlank() }.joinToString(" · "),
                style = type.bodySmall.tabularNumbers(), color = colors.onSurfaceVariant)
            if (detail.attachments.isNotEmpty() || mail.hasAttachment) {
                HorizontalDivider()
                if (detail.attachments.isEmpty()) Text("这封邮件包含附件", style = type.bodyMedium)
                detail.attachments.forEach { file ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                        Icon(painterResource(R.drawable.ic_attach_file), "附件", Modifier.size(UjsSpacing.xl))
                        Text(file.name.ifBlank { "未命名附件" }, Modifier.weight(1f), style = type.bodyMedium)
                        Text(file.sizeLabel, style = type.labelMedium.tabularNumbers(), color = colors.onSurfaceVariant)
                        TextButton(onClick = { model.downloadFile(file) }, enabled = file.downloadable && state.canOperate,
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                            Text(when {
                                !file.downloadable -> "暂不可用"
                                state.downloading === file -> "下载中…"
                                else -> "下载"
                            })
                        }
                    }
                }
            }
        }
    }
}

private fun Color.cssRgb() = "#" + Integer.toHexString(toArgb()).takeLast(6).padStart(6, '0')

@Composable
private fun MailBody(detail: MailDetail, modifier: Modifier) {
    var failed by remember(detail.sanitizedHtmlBody) { mutableStateOf(false) }
    if (failed || detail.sanitizedHtmlBody.isBlank() || detail.plainTextFallback.isBlank()) {
        Column(modifier.verticalScroll(rememberScrollState()).padding(UjsSpacing.lg)) {
            if (failed) Text("富文本未能显示，已切换为纯文本。", color = MaterialTheme.colorScheme.tertiary)
            SelectionContainer { Text(detail.plainTextFallback.ifBlank { "这封邮件没有文字正文。" }) }
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    val background = colors.surface
    val foreground = colors.onSurface
    val link = colors.primary
    val zoom = (LocalDensity.current.fontScale * 100).toInt()
    val html = remember(detail.sanitizedHtmlBody, background, foreground, link) {
        // Retain the sanitizer's CSP and text nodes. Insert only theme values into its existing head.
        val style = """<style>
            :root { color-scheme: ${if (background.luminance() < 0.5f) "dark" else "light"}; }
            body { background: ${background.cssRgb()}; color: ${foreground.cssRgb()}; margin: 1rem;
                   word-break: break-word; overflow-wrap: anywhere; }
            * { max-width: 100%; } a { color: ${link.cssRgb()}; }
        </style>"""
        detail.sanitizedHtmlBody.replaceFirst("</head>", "$style</head>")
    }
    key(html, zoom) {
        AndroidView(modifier = modifier, factory = { context ->
            WebView(context).apply {
                restrictMailWebView()
                settings.blockNetworkLoads = true
                settings.blockNetworkImage = true
                settings.loadsImagesAutomatically = false
                settings.textZoom = zoom
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                setBackgroundColor(background.toArgb())
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        if (request.isForMainFrame && request.hasGesture() && !request.isRedirect &&
                            request.method == "GET" && url.scheme?.lowercase() in setOf("http", "https") &&
                            !url.host.isNullOrBlank() && url.userInfo == null) {
                            openMailLink(view, url)
                        }
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.isForMainFrame && request.url.scheme in setOf("data", "about")) return null
                        return blockedMailRequest()
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) failed = true
                    }
                }
                // No campus origin, cookies, referrer, storage or network in the reader.
                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        }, onRelease = ::releaseMailWebView)
    }
}

internal fun openMailLink(view: View, url: Uri) {
    val intent = Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE).apply {
        selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
    }
    try {
        view.context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(view.context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(view.context, "系统阻止了此链接", Toast.LENGTH_SHORT).show()
    }
}

@Suppress("DEPRECATION")
private fun WebView.restrictMailWebView() {
    isSaveEnabled = false
    isSaveFromParentEnabled = false
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
    }
    settings.apply {
        javaScriptEnabled = false
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        allowFileAccess = false
        allowContentAccess = false
        allowFileAccessFromFileURLs = false
        allowUniversalAccessFromFileURLs = false
        domStorageEnabled = false
        databaseEnabled = false
        saveFormData = false
        setGeolocationEnabled(false)
        cacheMode = WebSettings.LOAD_NO_CACHE
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    }
    webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = true
    }
    setDownloadListener { _, _, _, _, _ ->
        Toast.makeText(context, "此页面不支持下载文件", Toast.LENGTH_SHORT).show()
    }
}

private fun blockedMailRequest() = WebResourceResponse(
    "text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)),
)

private fun releaseMailWebView(view: WebView) {
    view.stopLoading()
    view.settings.javaScriptEnabled = false
    view.settings.blockNetworkLoads = true
    view.webChromeClient = null
    view.clearHistory()
    view.clearFormData()
    view.removeAllViews()
    view.destroy()
}
