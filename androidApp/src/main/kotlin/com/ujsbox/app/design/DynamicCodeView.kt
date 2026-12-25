package com.ujsbox.app.design

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.ujsbox.app.R
import com.ujsbox.core.common.DomainError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reusable dynamic code presentation state shared by campus payment codes and pickup identity codes.
 * Sensitive code values are never logged or persisted to disk.
 */
sealed interface UjsDynamicCodeState {
    data object Hidden : UjsDynamicCodeState
    data class Loading(val message: String = "正在获取动态码…") : UjsDynamicCodeState
    data class Ready(
        val codeValue: String,
        val subtitle: String? = null,
        val remainingSeconds: Int,
        val totalSeconds: Int,
    ) : UjsDynamicCodeState {
        override fun toString() = "UjsDynamicCodeState.Ready([REDACTED])"
    }
    data class Expired(val reason: String) : UjsDynamicCodeState
    data class Error(val error: DomainError) : UjsDynamicCodeState
}

enum class DynamicCodeZoomMode { NONE, BARCODE, QR }

private const val BOOSTED_SCREEN_BRIGHTNESS = 0.95f
private const val BARCODE_WIDTH_PX = 900
private const val BARCODE_HEIGHT_PX = 240
private const val QR_SIZE_PX = 640

/**
 * Shared secure full-screen dialog for displaying short-lived dynamic barcodes and QR codes.
 * Enforces FLAG_SECURE, foreground-only rendering, generation-bound bitmaps, brightness boost + restore,
 * and zero persistence. Callers should keep foreground/background state syncing on a persistent page or root scope.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UjsDynamicCodeDialog(
    title: String,
    state: UjsDynamicCodeState,
    securityHint: String,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    headerContent: @Composable (ColumnScope.() -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        val activityWindow = remember(context) { context.findActivity()?.window }
        val semantic = LocalUjsSemanticColors.current

        var isForeground by remember {
            mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        var zoomMode by remember { mutableStateOf(DynamicCodeZoomMode.NONE) }
        var bitmapGeneration by remember { mutableLongStateOf(0L) }
        var barcodeBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
        var qrBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

        // Keep both the dialog window and host activity window secured against screenshots/recents.
        DisposableEffect(dialogWindow, activityWindow) {
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val hostWindow = activityWindow
            val addedSecureToHost = hostWindow != null &&
                (hostWindow.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) == 0
            if (addedSecureToHost) {
                hostWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            onDispose {
                if (addedSecureToHost) {
                    hostWindow.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }

        // Boost screen brightness while foregrounded and always restore original brightness on pause/dispose.
        DisposableEffect(dialogWindow, activityWindow, isForeground) {
            val targetWindow = dialogWindow ?: activityWindow
            val previousBrightness = targetWindow?.attributes?.screenBrightness
                ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            if (isForeground && targetWindow != null) {
                val attrs = targetWindow.attributes
                attrs.screenBrightness = maxOf(previousBrightness, BOOSTED_SCREEN_BRIGHTNESS)
                targetWindow.attributes = attrs
            }
            onDispose {
                if (targetWindow != null) {
                    val attrs = targetWindow.attributes
                    attrs.screenBrightness = previousBrightness
                    targetWindow.attributes = attrs
                }
            }
        }

        // Clear rendered bitmaps immediately when backgrounded so stale or sensitive images never linger.
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        isForeground = true
                    }
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                        isForeground = false
                        bitmapGeneration += 1L
                        zoomMode = DynamicCodeZoomMode.NONE
                        barcodeBitmap = null
                        qrBitmap = null
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                bitmapGeneration += 1L
                barcodeBitmap = null
                qrBitmap = null
            }
        }

        val activeCode = (state as? UjsDynamicCodeState.Ready)?.takeIf {
            isForeground && it.remainingSeconds > 0 && it.codeValue.isNotBlank()
        }
        val latestActivePayload by rememberUpdatedState(activeCode?.codeValue)
        val latestForeground by rememberUpdatedState(isForeground)
        val fgColor = semantic.scanCodeForeground.toArgb()
        val bgColor = semantic.scanCodeBackground.toArgb()

        // Bind async bitmap rendering to a monotonic generation so late results for expired/old codes are dropped.
        LaunchedEffect(activeCode?.codeValue, isForeground, fgColor, bgColor) {
            bitmapGeneration += 1L
            val targetGeneration = bitmapGeneration
            val payload = activeCode?.codeValue
            barcodeBitmap = null
            qrBitmap = null
            if (payload.isNullOrBlank() || !isForeground) {
                zoomMode = DynamicCodeZoomMode.NONE
                return@LaunchedEffect
            }
            val (renderedBarcode, renderedQr) = withContext(Dispatchers.Default) {
                val bar = renderDynamicCodeBitmap(
                    payload = payload,
                    format = BarcodeFormat.CODE_128,
                    width = BARCODE_WIDTH_PX,
                    height = BARCODE_HEIGHT_PX,
                    foregroundArgb = fgColor,
                    backgroundArgb = bgColor,
                )?.asImageBitmap()
                val qr = renderDynamicCodeBitmap(
                    payload = payload,
                    format = BarcodeFormat.QR_CODE,
                    width = QR_SIZE_PX,
                    height = QR_SIZE_PX,
                    foregroundArgb = fgColor,
                    backgroundArgb = bgColor,
                )?.asImageBitmap()
                bar to qr
            }
            if (targetGeneration == bitmapGeneration &&
                latestForeground &&
                latestActivePayload == payload
            ) {
                barcodeBitmap = renderedBarcode
                qrBitmap = renderedQr
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    title = { Text(title, style = MaterialTheme.typography.titleMedium) },
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.cd_close),
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onRefresh,
                            enabled = isForeground && state !is UjsDynamicCodeState.Loading,
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.cd_refresh),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                headerContent?.invoke(this)

                if (!isForeground) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.xxl),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lock),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(UjsSpacing.xxxl),
                            )
                            Text("已隐藏动态码", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "返回前台后将自动重新获取有效动态码。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    when (state) {
                        UjsDynamicCodeState.Hidden, is UjsDynamicCodeState.Loading -> {
                            val message = (state as? UjsDynamicCodeState.Loading)?.message ?: "正在获取动态码…"
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(UjsSpacing.lg),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                                ) {
                                    UjsLoadingSkeleton(itemCount = 2)
                                    Text(
                                        text = message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        is UjsDynamicCodeState.Expired -> {
                            UjsEmptyStateView(
                                iconRes = R.drawable.ic_refresh,
                                title = "动态码已失效",
                                description = state.reason.ifBlank { "当前动态码已过期，为保障安全已清除旧码，请点击刷新获取新码。" },
                                actionLabel = "重新获取",
                                onAction = onRefresh,
                            )
                        }

                        is UjsDynamicCodeState.Error -> {
                            UjsErrorStateView(
                                error = state.error,
                                onRetry = onRefresh,
                                retryLabel = "重新获取",
                            )
                        }

                        is UjsDynamicCodeState.Ready -> {
                            if (activeCode == null) {
                                UjsEmptyStateView(
                                    iconRes = R.drawable.ic_refresh,
                                    title = "动态码已失效",
                                    description = "正在刷新新的动态码。",
                                    actionLabel = "立即刷新",
                                    onAction = onRefresh,
                                )
                            } else {
                                DynamicCodeSurfaceCard(
                                    state = activeCode,
                                    barcodeBitmap = barcodeBitmap,
                                    qrBitmap = qrBitmap,
                                    zoomMode = zoomMode,
                                    onToggleZoom = { target ->
                                        zoomMode = if (zoomMode == target) DynamicCodeZoomMode.NONE else target
                                    },
                                    onRefresh = onRefresh,
                                )
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(UjsSpacing.md),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lock),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text(
                            text = securityHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DynamicCodeSurfaceCard(
    state: UjsDynamicCodeState.Ready,
    barcodeBitmap: ImageBitmap?,
    qrBitmap: ImageBitmap?,
    zoomMode: DynamicCodeZoomMode,
    onToggleZoom: (DynamicCodeZoomMode) -> Unit,
    onRefresh: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val total = state.totalSeconds.coerceAtLeast(1)
    val progress = (state.remainingSeconds.toFloat() / total.toFloat()).coerceIn(0f, 1f)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            state.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(UjsRadius.cardShape)
                    .background(semantic.scanCodeBackground)
                    .padding(UjsSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
            ) {
                if (zoomMode != DynamicCodeZoomMode.QR) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (zoomMode == DynamicCodeZoomMode.BARCODE) UjsSpacing.xxxl * 4 else UjsSpacing.xxxl * 3)
                            .clickable { onToggleZoom(DynamicCodeZoomMode.BARCODE) }
                            .semantics { contentDescription = "动态条形码，点击放大或还原" },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (barcodeBitmap != null) {
                            Image(
                                bitmap = barcodeBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                text = "条形码生成中…",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.scanCodeForeground,
                            )
                        }
                    }
                }

                if (zoomMode != DynamicCodeZoomMode.BARCODE) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (zoomMode == DynamicCodeZoomMode.QR) 0.92f else 0.68f)
                            .aspectRatio(1f)
                            .clickable { onToggleZoom(DynamicCodeZoomMode.QR) }
                            .semantics { contentDescription = "动态二维码，点击放大或还原" },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qrBitmap != null) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                text = "二维码生成中…",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.scanCodeForeground,
                            )
                        }
                    }
                }

                Text(
                    text = if (zoomMode == DynamicCodeZoomMode.NONE) "轻触条形码或二维码可放大展示" else "再次轻触恢复双码展示",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.scanCodeForeground,
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "有效倒计时",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${state.remainingSeconds} 秒后自动刷新",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedButton(
                onClick = onRefresh,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Spacer(modifier = Modifier.size(UjsSpacing.sm))
                Text("手动刷新动态码")
            }
        }
    }
}

private fun renderDynamicCodeBitmap(
    payload: String,
    format: BarcodeFormat,
    width: Int,
    height: Int,
    foregroundArgb: Int,
    backgroundArgb: Int,
): Bitmap? = runCatching {
    val hints = mutableMapOf<EncodeHintType, Any>(
        EncodeHintType.MARGIN to if (format == BarcodeFormat.QR_CODE) 2 else 8,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    if (format == BarcodeFormat.QR_CODE) {
        hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
    }
    val matrix = MultiFormatWriter().encode(payload, format, width, height, hints)
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) {
        val offset = y * matrix.width
        for (x in 0 until matrix.width) {
            pixels[offset + x] = if (matrix.get(x, y)) foregroundArgb else backgroundArgb
        }
    }
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
    }
}.getOrNull()

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
