package com.ujsbox.app.design

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.ujsbox.app.R
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.MaintenanceNotice

/**
 * Translates shared domain errors into readable user copy without exposing raw stacks.
 */
fun DomainError.toReadableMessage(): String = when (this) {
    DomainError.NetworkUnavailable -> "当前网络连接不可用，请检查校园网或移动数据。"
    DomainError.Timeout -> "请求响应超时，请稍后再试。"
    is DomainError.HttpFailure -> when (statusCode) {
        401, 403 -> "当前登录状态可能已失效，请重新登录后重试。"
        in 500..599 -> "学校或服务方系统当前繁忙，请稍后重试。"
        else -> "服务暂时不可用，请稍后重试。"
    }
    is DomainError.ParseFailure -> userMessage.ifBlank { "数据解析失败，请稍后重试。" }
    is DomainError.AuthExpired -> userMessage.ifBlank {
        "校内认证已过期，可能是你在其他设备或网页登录后导致本机下线，本地数据未丢失。"
    }
    is DomainError.VpnConflict -> userMessage.ifBlank { "检测到当前系统网络或 VPN 可能影响校内服务访问。" }
    DomainError.BluetoothOff -> "当前未开启蓝牙，请在弱网环境下开启蓝牙后重试。"
    DomainError.BluetoothPermissionDenied -> "尚未获得蓝牙权限，请前往系统设置授予权限。"
    is DomainError.Unknown -> userMessage.ifBlank { "发生未知问题，请稍后重试。" }
}

private val freshnessZone: java.time.ZoneId = java.time.ZoneId.of("Asia/Shanghai")
private val freshnessSameDayFormatter: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")
private val freshnessOtherDayFormatter: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("M/d HH:mm")

fun formatCacheFreshness(epochMillis: Long?, nowEpochMillis: Long = System.currentTimeMillis()): String? {
    val valid = epochMillis?.takeIf { it > 0L } ?: return null
    val synced = java.time.Instant.ofEpochMilli(valid).atZone(freshnessZone)
    val now = java.time.Instant.ofEpochMilli(nowEpochMillis).atZone(freshnessZone)
    val formatted = if (synced.toLocalDate() == now.toLocalDate()) {
        synced.format(freshnessSameDayFormatter)
    } else {
        synced.format(freshnessOtherDayFormatter)
    }
    return "同步于 $formatted"
}

@Composable
fun UjsLoadingSkeleton(
    modifier: Modifier = Modifier,
    itemCount: Int = 3,
) {
    val context = LocalContext.current
    val animationsEnabled = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) != 0f
        }.getOrDefault(true)
    }
    val pulseAlpha = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "skeletonPulse")
        val animated by transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "skeletonAlpha",
        )
        animated
    } else {
        1f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "正在加载" }
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        repeat(itemCount) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(UjsSpacing.lg)
                            .graphicsLayer { alpha = pulseAlpha }
                            .clip(UjsRadius.smallShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .height(UjsSpacing.md)
                            .graphicsLayer { alpha = pulseAlpha }
                            .clip(UjsRadius.smallShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer),
                    )
                }
            }
        }
    }
}

@Composable
fun UjsEmptyStateView(
    @DrawableRes iconRes: Int,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    StateCardScaffold(
        iconRes = iconRes,
        iconTint = MaterialTheme.colorScheme.primary,
        title = title,
        description = description,
        modifier = modifier,
    ) {
        if (actionLabel != null && onAction != null) {
            Button(
                onClick = onAction,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun UjsErrorStateView(
    error: DomainError,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String = "重试",
    messageOverride: String? = null,
    showRetry: Boolean = true,
) {
    StateCardScaffold(
        iconRes = R.drawable.ic_warning,
        iconTint = MaterialTheme.colorScheme.error,
        title = when (error) {
            DomainError.NetworkUnavailable -> "网络未连接"
            DomainError.Timeout -> "连接超时"
            is DomainError.AuthExpired -> "需要重新登录"
            is DomainError.ParseFailure -> "暂时无法读取数据"
            DomainError.BluetoothOff, DomainError.BluetoothPermissionDenied -> "蓝牙暂不可用"
            else -> "暂时无法加载"
        },
        description = messageOverride?.takeIf { it.isNotBlank() } ?: error.toReadableMessage(),
        modifier = modifier,
    ) {
        if (showRetry) {
            Button(
                onClick = onRetry,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(retryLabel)
            }
        }
    }
}

@Composable
fun UjsVpnConflictStateView(
    error: DomainError.VpnConflict,
    onRetry: () -> Unit,
    onIgnoreAndContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StateCardScaffold(
        iconRes = R.drawable.ic_warning,
        iconTint = MaterialTheme.colorScheme.tertiary,
        title = "疑似 VPN 或网络环境冲突",
        description = "${error.toReadableMessage()} 请尝试关闭代理/VPN 或将校内域名加入分流白名单后重试。",
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Button(
                onClick = onRetry,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("重试")
            }
            if (error.canIgnore) {
                OutlinedButton(
                    onClick = onIgnoreAndContinue,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("忽略并继续尝试")
                }
            }
        }
    }
}

@Composable
fun UjsMaintenanceStateView(
    notice: MaintenanceNotice,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    StateCardScaffold(
        iconRes = R.drawable.ic_build,
        iconTint = MaterialTheme.colorScheme.secondary,
        title = notice.title.ifBlank { "服务维护中" },
        description = notice.message.ifBlank { "当前第三方接入暂时关闭，请使用原版服务。" },
        modifier = modifier,
    ) {
        val url = notice.originalServiceUrl
        if (!url.isNullOrBlank()) {
            Button(
                onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "未找到可打开此服务的应用", Toast.LENGTH_SHORT).show()
                    } catch (_: SecurityException) {
                        Toast.makeText(context, "系统限制了跳转，请直接打开原版应用", Toast.LENGTH_SHORT).show()
                    }
                },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_open_in_new),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text("前往原版服务")
                }
            }
        }
    }
}

@Composable
private fun StateCardScaffold(
    @DrawableRes iconRes: Int,
    iconTint: androidx.compose.ui.graphics.Color,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(UjsSpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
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
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Surface(shape = UjsRadius.capsuleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.padding(UjsSpacing.md).size(UjsSpacing.xxl),
                    )
                }
                Text(
                    text = title,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(UjsSpacing.xs))
                actions()
            }
        }
    }
}
