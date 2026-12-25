package com.ujsbox.app.ui.bath

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val BATH_BOOSTED_BRIGHTNESS = 0.95f
private const val BATH_QR_SIZE_PX = 560

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BathFullScreenCodeDialog(
    title: String,
    subtitle: String,
    codeValue: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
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
        val activityWindow = remember(context) { context.findBathActivity()?.window }
        val semantic = LocalUjsSemanticColors.current

        var isForeground by remember {
            mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        var bitmapGeneration by remember { mutableLongStateOf(0L) }
        var qrBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

        DisposableEffect(dialogWindow, activityWindow) {
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val addedToHost = activityWindow != null &&
                (activityWindow.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) == 0
            if (addedToHost) activityWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose {
                if (addedToHost) activityWindow.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        DisposableEffect(dialogWindow, activityWindow, isForeground) {
            val targetWindow = dialogWindow ?: activityWindow
            val previousBrightness = targetWindow?.attributes?.screenBrightness
                ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            if (isForeground && targetWindow != null) {
                val attrs = targetWindow.attributes
                attrs.screenBrightness = maxOf(previousBrightness, BATH_BOOSTED_BRIGHTNESS)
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

        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> isForeground = true
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                        isForeground = false
                        bitmapGeneration += 1L
                        qrBitmap = null
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                bitmapGeneration += 1L
                qrBitmap = null
            }
        }

        val fgColor = semantic.scanCodeForeground.toArgb()
        val bgColor = semantic.scanCodeBackground.toArgb()

        LaunchedEffect(codeValue, isForeground, fgColor, bgColor) {
            bitmapGeneration += 1L
            val targetGeneration = bitmapGeneration
            qrBitmap = null
            if (!isForeground || codeValue.isBlank()) return@LaunchedEffect
            val rendered = withContext(Dispatchers.Default) {
                renderBathQrBitmap(codeValue, fgColor, bgColor)?.asImageBitmap()
            }
            if (targetGeneration == bitmapGeneration && isForeground) {
                qrBitmap = rendered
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
                            Text("已隐藏使用码", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "返回前台后继续展示当前有效使用码。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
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
                            Text(subtitle, style = MaterialTheme.typography.titleMedium)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(UjsRadius.cardShape)
                                    .background(semantic.scanCodeBackground)
                                    .padding(UjsSpacing.xl),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
                            ) {
                                Text(
                                    text = formatBathCodeGrouped(codeValue),
                                    style = MaterialTheme.typography.displaySmall.tabularNumbers().copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = semantic.scanCodeForeground,
                                    textAlign = TextAlign.Center,
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.64f)
                                        .aspectRatio(1f),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (qrBitmap != null) {
                                        Image(
                                            bitmap = qrBitmap!!,
                                            contentDescription = "使用码二维码",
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
                            OutlinedButton(
                                onClick = onCopy,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_content_copy),
                                    contentDescription = null,
                                    modifier = Modifier.size(UjsSpacing.xl),
                                )
                                Spacer(Modifier.size(UjsSpacing.sm))
                                Text("复制 8 位使用码")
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
                            text = "已开启防截屏保护与自动提亮，关闭或切换后台后将立即隐藏使用码并恢复原亮度。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun renderBathQrBitmap(payload: String, foregroundArgb: Int, backgroundArgb: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.MARGIN to 2,
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
    )
    val matrix = MultiFormatWriter().encode(payload, BarcodeFormat.QR_CODE, BATH_QR_SIZE_PX, BATH_QR_SIZE_PX, hints)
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

private tailrec fun Context.findBathActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findBathActivity()
    else -> null
}
