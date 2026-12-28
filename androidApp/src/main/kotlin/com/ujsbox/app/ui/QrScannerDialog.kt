package com.ujsbox.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScannerDialog(
    title: String,
    hint: String = "",
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestOnScanned by rememberUpdatedState(onScanned)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val delivered = remember { AtomicBoolean(false) }
    val closed = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            closed.set(true)
            delivered.set(true)
        }
    }

    val dismissSafely = {
        closed.set(true)
        delivered.set(true)
        onDismiss()
    }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasRequestedPermission by remember { mutableStateOf(false) }
    var cameraUnavailable by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted != hasCameraPermission) {
            hasCameraPermission = granted
            if (granted) cameraUnavailable = false
        }
    }

    val deliverScanOnce: (String) -> Unit = { raw ->
        val cleaned = raw.trim()
        if (cleaned.isNotEmpty() && !closed.get() && delivered.compareAndSet(false, true)) {
            latestOnScanned(cleaned)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasRequestedPermission = true
        hasCameraPermission = granted
        statusNotice = null
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            statusNotice = "识别中…"
            val decoded = withContext(Dispatchers.Default) {
                decodeQrFromUri(context, uri)
            }
            if (decoded != null) {
                statusNotice = null
                deliverScanOnce(decoded)
            } else {
                statusNotice = "未识别到二维码"
            }
        }
    }

    val launchGalleryPicker = {
        galleryLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Dialog(
        onDismissRequest = dismissSafely,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = dismissSafely,
                            modifier = Modifier.defaultMinSize(
                                minWidth = UjsTouchTarget.minimum,
                                minHeight = UjsTouchTarget.minimum,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.cd_close),
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(innerPadding),
            ) {
                if (hasCameraPermission && !cameraUnavailable) {
                    CameraQrPreview(
                        torchEnabled = torchEnabled,
                        onFlashAvailabilityChanged = { available ->
                            hasFlashUnit = available
                            if (!available) torchEnabled = false
                        },
                        onCodeDetected = { raw ->
                            if (!closed.get() && delivered.compareAndSet(false, true)) {
                                mainHandler.post {
                                    if (!closed.get()) latestOnScanned(raw)
                                }
                            }
                        },
                        onCameraUnavailable = {
                            cameraUnavailable = true
                            hasFlashUnit = false
                            torchEnabled = false
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Surface(
                        color = Color.Transparent,
                        shape = UjsRadius.cardShape,
                        border = BorderStroke(UjsSpacing.xs / 2, MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(UjsTouchTarget.minimum * 5),
                    ) {}
                } else {
                    ScannerFallbackCard(
                        hasCameraPermission = hasCameraPermission,
                        hasRequestedPermission = hasRequestedPermission,
                        cameraUnavailable = cameraUnavailable,
                        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        onOpenSettings = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    },
                                )
                            }
                        },
                        onPickImage = launchGalleryPicker,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(UjsSpacing.lg),
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(UjsSpacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    statusNotice?.let { note ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = UjsRadius.capsuleShape,
                        ) {
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                            )
                        }
                    }

                    if (hint.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = hint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(UjsSpacing.lg),
                            )
                        }
                    }

                    if (hasCameraPermission && !cameraUnavailable) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xl),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (hasFlashUnit) {
                                FilledTonalIconToggleButton(
                                    checked = torchEnabled,
                                    onCheckedChange = { torchEnabled = it },
                                    colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ),
                                    modifier = Modifier.size(UjsTouchTarget.waterPrimary),
                                ) {
                                    Icon(
                                        painter = painterResource(
                                            if (torchEnabled) R.drawable.ic_flashlight_on else R.drawable.ic_flashlight_off,
                                        ),
                                        contentDescription = stringResource(
                                            if (torchEnabled) R.string.cd_flashlight_off else R.string.cd_flashlight_on,
                                        ),
                                    )
                                }
                            }
                            FilledTonalIconButton(
                                onClick = launchGalleryPicker,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                ),
                                modifier = Modifier.size(UjsTouchTarget.waterPrimary),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_photo_library),
                                    contentDescription = stringResource(R.string.cd_pick_qr_image),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScannerFallbackCard(
    hasCameraPermission: Boolean,
    hasRequestedPermission: Boolean,
    cameraUnavailable: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onPickImage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_qr_code_scanner),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            )
            Text(
                text = if (!hasCameraPermission) "需要相机权限" else "相机不可用",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Button(
                onClick = onPickImage,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("从相册选择")
            }
            if (!hasCameraPermission && !cameraUnavailable) {
                OutlinedButton(
                    onClick = if (hasRequestedPermission) onOpenSettings else onRequestPermission,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (hasRequestedPermission) "前往系统设置" else "开启相机")
                }
            }
        }
    }
}

@Composable
private fun CameraQrPreview(
    torchEnabled: Boolean,
    onFlashAvailabilityChanged: (Boolean) -> Unit,
    onCodeDetected: (String) -> Unit,
    onCameraUnavailable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnDetected by rememberUpdatedState(onCodeDetected)
    val latestOnUnavailable by rememberUpdatedState(onCameraUnavailable)
    val latestOnFlashAvailability by rememberUpdatedState(onFlashAvailabilityChanged)
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    LaunchedEffect(boundCamera, torchEnabled) {
        val camera = boundCamera ?: return@LaunchedEffect
        if (camera.cameraInfo.hasFlashUnit()) {
            runCatching { camera.cameraControl.enableTorch(torchEnabled) }
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        var boundProvider: ProcessCameraProvider? = null
        var disposed = false
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            if (disposed) return@Runnable
            try {
                val cameraProvider = providerFuture.get()
                if (!cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    latestOnUnavailable()
                    return@Runnable
                }
                val preview = Preview.Builder().build().apply {
                    surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .apply {
                        setAnalyzer(analysisExecutor) { imageProxy ->
                            decodeCameraImageProxy(imageProxy)?.let(latestOnDetected)
                        }
                    }
                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
                boundProvider = cameraProvider
                boundCamera = camera
                latestOnFlashAvailability(camera.cameraInfo.hasFlashUnit())
            } catch (_: Exception) {
                latestOnUnavailable()
            }
        }
        providerFuture.addListener(listener, ContextCompat.getMainExecutor(context))

        onDispose {
            disposed = true
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            boundCamera = null
            runCatching { boundProvider?.unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier,
    )
}

private val SupportedBarcodeFormats = listOf(
    BarcodeFormat.QR_CODE,
    BarcodeFormat.DATA_MATRIX,
    BarcodeFormat.CODE_128,
    BarcodeFormat.CODE_39,
)

private fun decodeCameraImageProxy(imageProxy: ImageProxy): String? {
    try {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val width = imageProxy.width
        val height = imageProxy.height
        val rowStride = plane.rowStride
        if (width <= 0 || height <= 0 || rowStride < width ||
            (height - 1L) * rowStride + width > bytes.size
        ) {
            return null
        }
        val rotated = rotateLuminance(
            bytes = bytes,
            width = width,
            height = height,
            degrees = imageProxy.imageInfo.rotationDegrees,
            rowStride = rowStride,
        )
        val source = PlanarYUVLuminanceSource(
            rotated.bytes,
            rotated.rowStride,
            rotated.height,
            0,
            0,
            rotated.width,
            rotated.height,
            false,
        )
        return decodeZxingSource(source, tryHarder = false)
    } catch (_: Exception) {
        return null
    } finally {
        imageProxy.close()
    }
}

private fun decodeQrFromUri(context: Context, uri: Uri): String? {
    val decodedBitmap = try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        }
    } catch (_: Exception) {
        null
    } ?: return null

    if (decodedBitmap.width <= 0 || decodedBitmap.height <= 0) {
        decodedBitmap.recycle()
        return null
    }
    val maxSide = 1600
    val scale = minOf(1f, maxSide.toFloat() / maxOf(decodedBitmap.width, decodedBitmap.height))
    val scaled = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            decodedBitmap,
            (decodedBitmap.width * scale).toInt().coerceAtLeast(1),
            (decodedBitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        decodedBitmap
    }
    return try {
        val width = scaled.width
        val height = scaled.height
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        decodeZxingSource(RGBLuminanceSource(width, height, pixels), tryHarder = true)
    } catch (_: Exception) {
        null
    } finally {
        if (scaled !== decodedBitmap) {
            scaled.recycle()
        }
        decodedBitmap.recycle()
    }
}

private fun decodeZxingSource(source: LuminanceSource, tryHarder: Boolean): String? {
    val hints = mutableMapOf<DecodeHintType, Any>(
        DecodeHintType.POSSIBLE_FORMATS to SupportedBarcodeFormats,
    )
    if (tryHarder) {
        hints[DecodeHintType.TRY_HARDER] = true
    }
    val reader = MultiFormatReader().apply { setHints(hints) }
    try {
        val normal = BinaryBitmap(HybridBinarizer(source))
        runCatching { reader.decodeWithState(normal).text?.trim() }
            .getOrNull()
            ?.takeIf(String::isNotEmpty)
            ?.let { return it }

        val inverted = BinaryBitmap(HybridBinarizer(source.invert()))
        runCatching { reader.decodeWithState(inverted).text?.trim() }
            .getOrNull()
            ?.takeIf(String::isNotEmpty)
            ?.let { return it }

        val qrMultiReader = QRCodeMultiReader()
        for (bitmap in listOf(normal, inverted)) {
            val match = runCatching { qrMultiReader.decodeMultiple(bitmap, hints) }
                .getOrNull()
                ?.firstNotNullOfOrNull { it.text?.trim()?.takeIf(String::isNotEmpty) }
            if (match != null) return match
        }
        return null
    } finally {
        reader.reset()
    }
}

private class RotatedLuminance(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val rowStride: Int,
)

private fun rotateLuminance(
    bytes: ByteArray,
    width: Int,
    height: Int,
    degrees: Int,
    rowStride: Int,
): RotatedLuminance {
    val deg = ((degrees % 360) + 360) % 360
    if (deg != 90 && deg != 180 && deg != 270) {
        return RotatedLuminance(bytes, width, height, rowStride)
    }
    val out = ByteArray(width * height)
    when (deg) {
        90 -> {
            for (srcY in 0 until height) {
                val start = srcY * rowStride
                for (srcX in 0 until width) {
                    out[srcX * height + height - 1 - srcY] = bytes[start + srcX]
                }
            }
            return RotatedLuminance(out, height, width, height)
        }
        180 -> {
            for (srcY in 0 until height) {
                val start = srcY * rowStride
                val destination = (height - srcY) * width - 1
                for (srcX in 0 until width) {
                    out[destination - srcX] = bytes[start + srcX]
                }
            }
            return RotatedLuminance(out, width, height, width)
        }
        else -> {
            for (srcY in 0 until height) {
                val start = srcY * rowStride
                for (srcX in 0 until width) {
                    out[(width - 1 - srcX) * height + srcY] = bytes[start + srcX]
                }
            }
            return RotatedLuminance(out, height, width, height)
        }
    }
}
