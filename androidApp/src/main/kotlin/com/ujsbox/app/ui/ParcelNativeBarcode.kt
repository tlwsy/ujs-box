package com.ujsbox.app.ui

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.parcel.NativeIdentityCodeState
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class RenderedIdentityCodes(
    val barcode: ImageBitmap?,
    val qrCode: ImageBitmap?,
)

private fun encodeMatrixToBitmap(
    value: String,
    format: BarcodeFormat,
    width: Int,
    height: Int,
    inkColor: Int,
    paperColor: Int,
): ImageBitmap? = runCatching {
    val hints = mapOf(EncodeHintType.MARGIN to if (format == BarcodeFormat.CODE_128) 2 else 1)
    val matrix = MultiFormatWriter().encode(value, format, width, height, hints)
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h) { index ->
        val x = index % w
        val y = index / w
        if (matrix.get(x, y)) inkColor else paperColor
    }
    Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}.getOrNull()

@Composable
private fun rememberRenderedIdentityCodes(
    identity: NativeIdentityCodeState,
): RenderedIdentityCodes {
    val semantic = LocalUjsSemanticColors.current
    val inkColor = semantic.scanSurfaceInk.toArgb()
    val paperColor = semantic.scanSurfaceBackground.toArgb()
    val safeCode = if (identity.isRenderable) identity.codeValue else ""

    val rendered by produceState(
        initialValue = RenderedIdentityCodes(null, null),
        key1 = safeCode,
        key2 = inkColor,
        key3 = paperColor,
    ) {
        if (safeCode.isBlank()) {
            value = RenderedIdentityCodes(null, null)
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val barcode = encodeMatrixToBitmap(
                value = safeCode,
                format = BarcodeFormat.CODE_128,
                width = 960,
                height = 280,
                inkColor = inkColor,
                paperColor = paperColor,
            )
            val qr = encodeMatrixToBitmap(
                value = safeCode,
                format = BarcodeFormat.QR_CODE,
                width = 480,
                height = 480,
                inkColor = inkColor,
                paperColor = paperColor,
            )
            RenderedIdentityCodes(barcode, qr)
        }
    }
    return rendered
}

@Composable
internal fun ParcelNativeIdentityCard(
    phase: ParcelNativeIdentityPhase,
    message: String?,
    identity: NativeIdentityCodeState,
    onRefresh: () -> Unit,
    onExpandBarcode: () -> Unit,
    onOpenTaobaoAuth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current

    when {
        phase == ParcelNativeIdentityPhase.LOADING && !identity.isRenderable -> {
            Box(modifier = modifier.fillMaxSize().padding(UjsSpacing.lg)) {
                UjsLoadingSkeleton(itemCount = 2)
            }
        }

        phase == ParcelNativeIdentityPhase.READY && identity.isRenderable -> {
            val rendered = rememberRenderedIdentityCodes(identity)
            val totalSeconds = identity.refreshIntervalSeconds.coerceAtLeast(1)
            val progress = (identity.remainingSeconds.toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)

            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Surface(
                        color = semantic.successContainer,
                        contentColor = semantic.onSuccessContainer,
                        shape = UjsRadius.capsuleShape,
                    ) {
                        Text(
                            text = "淘宝动态身份码",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "${identity.remainingSeconds}s 后自动换码",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )

                // Optical high-speed scanners require pure white quiet-zone paper and crisp black bars.
                Surface(
                    color = semantic.scanSurfaceBackground,
                    contentColor = semantic.scanSurfaceInk,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(UjsSpacing.lg),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        val barcode = rendered.barcode
                        if (barcode != null) {
                            Image(
                                bitmap = barcode,
                                contentDescription = stringResource(R.string.cd_expand_identity_barcode),
                                contentScale = ContentScale.FillWidth,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(UjsSpacing.xxxl * 3 + UjsSpacing.lg)
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = "横屏放大条形码",
                                        onClick = onExpandBarcode,
                                    ),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(UjsSpacing.xxxl * 3),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("正在生成条形码…", style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Text(
                            text = "点击条形码可横屏放大 · 适配驿站高拍仪扫码出库",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.scanSurfaceInk.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center,
                        )

                        HorizontalDivider(color = semantic.scanSurfaceInk.copy(alpha = 0.12f))

                        val qr = rendered.qrCode
                        if (qr != null) {
                            Image(
                                bitmap = qr,
                                contentDescription = "菜鸟驿站动态二维码",
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier
                                    .width(UjsSpacing.xxxl * 5 + UjsSpacing.md)
                                    .aspectRatio(1f),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    FilledTonalButton(
                        onClick = onExpandBarcode,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_qr_code_scanner),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text("横屏放大条码", modifier = Modifier.padding(start = UjsSpacing.xs))
                    }
                    OutlinedButton(
                        onClick = onRefresh,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text("立即换码", modifier = Modifier.padding(start = UjsSpacing.xs))
                    }
                }
            }
        }

        else -> {
            val title = when (phase) {
                ParcelNativeIdentityPhase.EXPIRED -> "动态身份码已过期"
                ParcelNativeIdentityPhase.LOGIN_REQUIRED -> "登录淘宝获取动态身份码"
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK -> "需要完成淘宝安全验证"
                else -> "动态身份码加载失败"
            }
            val desc = message ?: when (phase) {
                ParcelNativeIdentityPhase.EXPIRED -> "为避免扫出失效码，已自动隐藏旧码。请点击下方刷新重新获取。"
                ParcelNativeIdentityPhase.LOGIN_REQUIRED -> "登录后将自动关闭登录页，在应用内纯原生展示淘宝动态身份码并自动同步待取包裹。"
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK -> "请完成一次官方安全验证，完成后将自动关闭验证页并恢复原生身份码。"
                else -> "网络或官方接口暂时异常，请重试获取；若持续失败可尝试重新授权登录。"
            }
            val primaryLabel = when (phase) {
                ParcelNativeIdentityPhase.LOGIN_REQUIRED -> "前往淘宝授权登录"
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK -> "前往安全验证"
                else -> "重新获取身份码"
            }
            val primaryAction = when (phase) {
                ParcelNativeIdentityPhase.LOGIN_REQUIRED,
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK,
                -> onOpenTaobaoAuth
                else -> onRefresh
            }
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_qr_code_scanner,
                    title = title,
                    description = desc,
                    actionLabel = primaryLabel,
                    onAction = primaryAction,
                )
                if (phase == ParcelNativeIdentityPhase.ERROR_FALLBACK) {
                    Spacer(Modifier.height(UjsSpacing.md))
                    OutlinedButton(
                        onClick = onOpenTaobaoAuth,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重新授权淘宝登录")
                    }
                }
            }
        }
    }
}

@Composable
internal fun ParcelFullscreenBarcodeDialog(
    identity: NativeIdentityCodeState,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(identity.isRenderable) {
        if (!identity.isRenderable) onDismiss()
    }
    if (!identity.isRenderable) return
    val semantic = LocalUjsSemanticColors.current
    val rendered = rememberRenderedIdentityCodes(identity)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(dialogWindow) {
            if (!BuildConfig.DEBUG) {
                dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            val previousBrightness = dialogWindow?.attributes?.screenBrightness
            if (dialogWindow != null) {
                val attrs = dialogWindow.attributes
                attrs.screenBrightness = 1.0f
                dialogWindow.attributes = attrs
            }
            onDispose {
                if (!BuildConfig.DEBUG) {
                    dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                if (dialogWindow != null && previousBrightness != null) {
                    val attrs = dialogWindow.attributes
                    attrs.screenBrightness = previousBrightness
                    dialogWindow.attributes = attrs
                }
            }
        }

        Surface(
            color = semantic.scanSurfaceBackground,
            contentColor = semantic.scanSurfaceInk,
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    role = Role.Button,
                    onClickLabel = "关闭横屏条形码",
                    onClick = onDismiss,
                ),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val barcode = rendered.barcode
                if (barcode != null) {
                    Image(
                        bitmap = barcode,
                        contentDescription = stringResource(R.string.cd_expand_identity_barcode),
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(0.92f)
                            .height(UjsSpacing.xxxl * 5)
                            .graphicsLayer {
                                rotationZ = 90f
                                scaleX = 1.35f
                                scaleY = 1.35f
                            },
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xxl),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = UjsRadius.capsuleShape,
                    ) {
                        Text(
                            text = "${identity.remainingSeconds}s 后换码 · 点击空白退出",
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.cd_close),
                            tint = semantic.scanSurfaceInk,
                        )
                    }
                }
            }
        }
    }
}
