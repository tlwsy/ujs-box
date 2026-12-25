package com.ujsbox.app.ui.parcel

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelUiState

@Composable
internal fun ParcelIdentityTabPane(
    state: ParcelUiState.Content,
    onEvent: (ParcelUiEvent) -> Unit,
    onOpenTaobaoAuth: (Boolean) -> Unit,
    onConfirmLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current
    val isChallenge = state.nativeIdentityPhase == ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK

    Column(
        modifier = modifier.padding(horizontal = UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "淘宝身份码",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.weight(1f))
            if (state.hasNativeSession) {
                IconButton(
                    onClick = { onEvent(ParcelUiEvent.RefreshNativeIdentity) },
                    enabled = !state.isLoggingOutOfficialSession,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                }
            }
            if (state.hasNativeSession || state.hasOfficialSessionHint ||
                state.nativeIdentityPhase == ParcelNativeIdentityPhase.READY
            ) {
                IconButton(
                    onClick = onConfirmLogout,
                    enabled = !state.isLoggingOutOfficialSession,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_logout), stringResource(R.string.cd_logout_official))
                }
            }
        }

        val showBanner = state.isLoggingOutOfficialSession ||
            state.nativeIdentityPhase == ParcelNativeIdentityPhase.EXPIRED ||
            state.nativeIdentityPhase == ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK ||
            state.nativeIdentityPhase == ParcelNativeIdentityPhase.ERROR_FALLBACK
        if (showBanner) {
            val bannerText = when {
                state.isLoggingOutOfficialSession -> "正在退出…"
                state.nativeIdentityPhase == ParcelNativeIdentityPhase.EXPIRED -> "已过期"
                state.nativeIdentityPhase == ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK -> "需安全验证"
                else -> "加载失败"
            }
            val bannerBg = when (state.nativeIdentityPhase) {
                ParcelNativeIdentityPhase.EXPIRED,
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK,
                -> semantic.warningContainer
                ParcelNativeIdentityPhase.ERROR_FALLBACK -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val bannerFg = when (state.nativeIdentityPhase) {
                ParcelNativeIdentityPhase.EXPIRED,
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK,
                -> semantic.onWarningContainer
                ParcelNativeIdentityPhase.ERROR_FALLBACK -> MaterialTheme.colorScheme.onErrorContainer
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                color = bannerBg,
                contentColor = bannerFg,
                shape = UjsRadius.smallShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = bannerText,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = UjsRadius.cardShape,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = UjsSpacing.md),
        ) {
            if (state.isLoggingOutOfficialSession) {
                UjsLoadingSkeleton(itemCount = 2)
            } else {
                ParcelNativeIdentityCard(
                    phase = state.nativeIdentityPhase,
                    message = state.nativeIdentityMessage,
                    identity = state.nativeIdentity,
                    onRefresh = { onEvent(ParcelUiEvent.RefreshNativeIdentity) },
                    onExpandBarcode = { onEvent(ParcelUiEvent.ToggleNativeCodeExpanded) },
                    onOpenTaobaoAuth = { onOpenTaobaoAuth(isChallenge) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    if (state.nativeIdentity.isExpanded && state.nativeIdentity.isRenderable) {
        ParcelFullscreenBarcodeDialog(
            identity = state.nativeIdentity,
            onDismiss = { onEvent(ParcelUiEvent.ToggleNativeCodeExpanded) },
        )
    }
}

@Composable
internal fun ParcelWindowProtectionEffect(
    secureEnabled: Boolean,
    boostBrightness: Boolean,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val windowInfo = LocalWindowInfo.current
    var isResumed by remember { mutableStateOf(true) }
    var savedBrightness by remember(activity) { mutableStateOf<Float?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isResumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { isResumed = false }

    // Apply FLAG_SECURE only in release builds while a live identity code is shown so debug screen mirroring
    // (scrcpy / embedded emulator) stays visible. On Android 13+, still disable Recents snapshots.
    val enforceFlagSecure = secureEnabled && !BuildConfig.DEBUG
    val activeBright = boostBrightness && isResumed && windowInfo.isWindowFocused

    DisposableEffect(activity, enforceFlagSecure, secureEnabled) {
        val window = activity?.window
        if (window != null && enforceFlagSecure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (activity != null && secureEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(false)
        }
        onDispose {
            if (window != null && enforceFlagSecure) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            if (activity != null && secureEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.setRecentsScreenshotEnabled(true)
            }
        }
    }

    DisposableEffect(activity, activeBright) {
        val window = activity?.window
        if (window != null && activeBright) {
            val attrs = window.attributes
            if (savedBrightness == null) {
                savedBrightness = attrs.screenBrightness
            }
            attrs.screenBrightness = 1.0f
            window.attributes = attrs
        } else if (window != null && savedBrightness != null) {
            val attrs = window.attributes
            attrs.screenBrightness = savedBrightness!!
            window.attributes = attrs
            savedBrightness = null
        }
        onDispose {
            val currentWindow = activity?.window
            val restore = savedBrightness
            if (currentWindow != null && restore != null) {
                val attrs = currentWindow.attributes
                attrs.screenBrightness = restore
                currentWindow.attributes = attrs
                savedBrightness = null
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
