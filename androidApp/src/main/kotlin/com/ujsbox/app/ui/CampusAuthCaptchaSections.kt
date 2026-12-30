package com.ujsbox.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import kotlin.math.roundToInt

internal fun computeSliderMoveLength(
    pieceOffsetPx: Float,
    displayBackgroundWidthPx: Float,
): Int {
    if (displayBackgroundWidthPx <= 0f) return 0
    return ((pieceOffsetPx * 280f) / displayBackgroundWidthPx)
        .roundToInt()
        .coerceIn(0, 278)
}

private fun decodeValidSliderBitmap(bytes: ByteArray): Bitmap? = runCatching {
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }

@Composable
internal fun SliderCaptchaRequiredSection(
    challenge: CampusAuthUiState.SliderCaptchaRequired,
    onOpenWebLogin: () -> Unit,
    viewModel: CampusAuthViewModel,
) {
    var decodedPair by remember(challenge.challengeId) { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }
    var loadCompleted by remember(challenge.challengeId) { mutableStateOf(false) }

    LaunchedEffect(challenge.challengeId) {
        decodedPair = null
        loadCompleted = false
        val images = viewModel.loadSliderCaptchaImages()
        if (images != null && images.challengeId == challenge.challengeId) {
            val bg = decodeValidSliderBitmap(images.backgroundPng)
            val piece = decodeValidSliderBitmap(images.piecePng)
            if (bg != null && piece != null) {
                decodedPair = bg to piece
            }
        }
        loadCompleted = true
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            SliderCaptchaHeader(
                message = challenge.message,
                isVerifying = challenge.isVerifying,
                onRefresh = { viewModel.onEvent(CampusAuthUiEvent.RefreshSliderCaptcha) },
            )

            if (challenge.isVerifying) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            val pair = decodedPair
            if (pair != null) {
                SliderCaptchaInteractivePuzzle(
                    challengeId = challenge.challengeId,
                    isVerifying = challenge.isVerifying,
                    bgBitmap = pair.first,
                    pieceBitmap = pair.second,
                    onSubmitMove = { startId, moveLength ->
                        viewModel.onEvent(
                            CampusAuthUiEvent.SubmitSliderCaptcha(
                                challengeId = startId,
                                moveLength = moveLength,
                            ),
                        )
                    },
                )
            } else if (!loadCompleted) {
                UjsLoadingSkeleton(itemCount = 2)
            } else {
                Text(
                    text = "滑块图片加载失败，可点击刷新重试或改用官方网页登录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SliderCaptchaFooterActions(
                isVerifying = challenge.isVerifying,
                onCancel = { viewModel.onEvent(CampusAuthUiEvent.CancelSliderCaptcha) },
                onOpenWebLogin = onOpenWebLogin,
            )
        }
    }
}

@Composable
private fun SliderCaptchaHeader(
    message: String,
    isVerifying: Boolean,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = message.ifBlank { "请拖动滑块完成验证" },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            enabled = !isVerifying,
            onClick = onRefresh,
            modifier = Modifier.size(UjsTouchTarget.minimum),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh),
                contentDescription = "刷新滑块",
            )
        }
    }
}

@Composable
private fun SliderCaptchaInteractivePuzzle(
    challengeId: String,
    isVerifying: Boolean,
    bgBitmap: Bitmap,
    pieceBitmap: Bitmap,
    onSubmitMove: (challengeId: String, moveLength: Int) -> Unit,
) {
    var dragFraction by remember(challengeId) { mutableFloatStateOf(0f) }
    var isDragging by remember(challengeId) { mutableStateOf(false) }
    var canvasWidthPx by remember { mutableIntStateOf(0) }
    var gestureChallengeId by remember(challengeId) { mutableStateOf<String?>(null) }

    val density = LocalDensity.current
    val thumbSizeDp = UjsTouchTarget.minimum
    val thumbSizePx = with(density) { thumbSizeDp.toPx() }
    val interactive = !isVerifying && canvasWidthPx > 0

    val bgAspect = bgBitmap.width.toFloat() / bgBitmap.height.toFloat()
    val pieceWidthRatio = (pieceBitmap.width.toFloat() / bgBitmap.width.toFloat()).coerceIn(0.05f, 0.95f)
    val maxPieceOffsetPx = (canvasWidthPx * (1f - pieceWidthRatio)).coerceAtLeast(0f)
    val currentPieceOffsetPx = (dragFraction * maxPieceOffsetPx).coerceIn(0f, maxPieceOffsetPx)
    val maxThumbTravelPx = (canvasWidthPx - thumbSizePx).coerceAtLeast(1f)
    val currentThumbOffsetPx = (dragFraction * maxThumbTravelPx).coerceIn(0f, maxThumbTravelPx)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(bgAspect)
            .clip(UjsRadius.cardShape)
            .onSizeChanged { canvasWidthPx = it.width },
    ) {
        Image(
            bitmap = bgBitmap.asImageBitmap(),
            contentDescription = "滑块验证背景图",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Image(
            bitmap = pieceBitmap.asImageBitmap(),
            contentDescription = "滑块拼图",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(pieceWidthRatio)
                .offset { IntOffset(currentPieceOffsetPx.roundToInt(), 0) },
        )
    }

    SliderCaptchaTrack(
        isVerifying = isVerifying,
        interactive = interactive,
        isDragging = isDragging,
        dragFraction = dragFraction,
        currentThumbOffsetPx = currentThumbOffsetPx,
        thumbSizePx = thumbSizePx,
        modifier = Modifier.pointerInput(challengeId, interactive, maxThumbTravelPx, maxPieceOffsetPx) {
            if (!interactive) return@pointerInput
            detectHorizontalDragGestures(
                onDragStart = {
                    isDragging = true
                    gestureChallengeId = challengeId
                },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    if (maxPieceOffsetPx > 0f) {
                        val nextPiecePx = (dragFraction * maxPieceOffsetPx + dragAmount)
                            .coerceIn(0f, maxPieceOffsetPx)
                        dragFraction = (nextPiecePx / maxPieceOffsetPx).coerceIn(0f, 1f)
                    }
                },
                onDragEnd = {
                    isDragging = false
                    val startId = gestureChallengeId
                    gestureChallengeId = null
                    val finalPieceOffsetPx = (dragFraction * maxPieceOffsetPx).coerceIn(0f, maxPieceOffsetPx)
                    if (startId != null && canvasWidthPx > 0 && finalPieceOffsetPx >= 2f) {
                        onSubmitMove(
                            startId,
                            computeSliderMoveLength(finalPieceOffsetPx, canvasWidthPx.toFloat()),
                        )
                    } else {
                        dragFraction = 0f
                    }
                },
                onDragCancel = {
                    isDragging = false
                    gestureChallengeId = null
                    dragFraction = 0f
                },
            )
        },
    )
}

@Composable
private fun SliderCaptchaTrack(
    isVerifying: Boolean,
    interactive: Boolean,
    isDragging: Boolean,
    dragFraction: Float,
    currentThumbOffsetPx: Float,
    thumbSizePx: Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val thumbSizeDp = UjsTouchTarget.minimum
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(thumbSizeDp)
            .clip(UjsRadius.capsuleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(with(density) { (currentThumbOffsetPx + thumbSizePx / 2f).toDp() })
                .background(MaterialTheme.colorScheme.primaryContainer),
        )
        if (!isDragging && dragFraction == 0f) {
            Text(
                text = if (isVerifying) "正在校验…" else "向右拖动滑块拼合缺口",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Surface(
            color = if (interactive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (interactive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .offset { IntOffset(currentThumbOffsetPx.roundToInt(), 0) }
                .size(thumbSizeDp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = "拖动滑块",
                )
            }
        }
    }
}

@Composable
private fun SliderCaptchaFooterActions(
    isVerifying: Boolean,
    onCancel: () -> Unit,
    onOpenWebLogin: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        OutlinedButton(
            onClick = onCancel,
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("取消")
        }
        TextButton(
            enabled = !isVerifying,
            onClick = onOpenWebLogin,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("改用官方网页登录")
        }
    }
}

@Composable
internal fun CaptchaRequiredSection(
    challenge: CampusAuthUiState.CaptchaRequired,
    password: String,
    onPasswordChange: (String) -> Unit,
    passwordVisible: Boolean,
    onTogglePasswordVisible: () -> Unit,
    onHidePassword: () -> Unit,
    onSubmit: (password: String, captchaCode: String) -> Unit,
    onOpenWebLogin: () -> Unit,
    viewModel: CampusAuthViewModel,
) {
    var captchaBitmap by remember(challenge.captchaImageUrl) { mutableStateOf<Bitmap?>(null) }
    var captchaCode by remember(challenge) { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose {
            captchaCode = ""
        }
    }

    LaunchedEffect(challenge.captchaImageUrl) {
        captchaBitmap = viewModel.loadCaptchaImage()?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Text(
                text = challenge.message.ifBlank { "统一身份认证需要图形验证码，可输入验证码登录或直接打开官方网页登录。" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            captchaBitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "统一认证图形验证码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(UjsTouchTarget.minimum + UjsSpacing.lg),
                )
            }
            if (challenge.studentId.isNotBlank()) {
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    singleLine = true,
                    label = { Text("统一身份认证密码") },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(
                            onClick = onTogglePasswordVisible,
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                ),
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = captchaCode,
                    onValueChange = { captchaCode = it },
                    singleLine = true,
                    label = { Text("图形验证码") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = password.isNotEmpty() && captchaCode.trim().isNotEmpty(),
                    onClick = {
                        val secret = password
                        val code = captchaCode.trim()
                        onHidePassword()
                        captchaCode = ""
                        onSubmit(secret, code)
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("提交验证码登录")
                }
            }
            OutlinedButton(
                onClick = {
                    captchaCode = ""
                    onOpenWebLogin()
                },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("改用官方网页登录")
            }
        }
    }
}
