package com.ujsbox.app.ui.bath

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.feature.quzhi.BathAccountStatus
import com.ujsbox.feature.quzhi.BathAlerts
import com.ujsbox.feature.quzhi.BathCodeStatus
import com.ujsbox.feature.quzhi.BathDryer
import com.ujsbox.feature.quzhi.BathLogistics
import com.ujsbox.feature.quzhi.BathProject

@Composable
internal fun BathLogisticsCodeCard(
    logistics: BathLogistics,
    alerts: BathAlerts,
    onLogin: () -> Unit,
    onSignOut: () -> Unit,
    onRefresh: () -> Unit,
    onSelectProject: (String) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onSetPrefix: () -> Unit,
    onSaveLocalPrefix: () -> Unit,
    onCopyCode: () -> Unit,
    onShowFullScreenCode: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val selectedProject = logistics.projects.firstOrNull { it.projectId == logistics.selectedProjectId }
    val freshCode = logistics.code.fullCode?.takeIf {
        isFreshDisplayableBathCode(logistics.account, logistics.code, logistics.busy)
    }
    val syncedText = formatBathSyncedTime(logistics.code.lastSyncedEpochMillis)
    val isLowBalance = alerts.alertsEnabled &&
        logistics.ledger.balanceFen != null &&
        logistics.ledger.balanceFen!! <= alerts.lowBalanceThresholdFen

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_shower),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xxl),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("洗浴使用码", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = buildString {
                            append("趣智后勤热水（独立账号）")
                            logistics.maskedPhone?.let { append(" · $it") }
                        },
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                BathAccountBadge(logistics.account)
            }

            if (logistics.busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (logistics.account == BathAccountStatus.SIGNED_IN && logistics.projects.isNotEmpty()) {
                BathProjectSelectorRow(
                    projects = logistics.projects,
                    selectedId = logistics.selectedProjectId,
                    enabled = !logistics.busy,
                    onSelect = onSelectProject,
                )
            }

            if (isLowBalance) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(UjsSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_warning),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text(
                            text = "${bathBalanceSourceLabel(logistics.ledger.balanceSource)}偏低（${formatBathYuanFromFen(logistics.ledger.balanceFen)}），低于提醒阈值 ${formatBathYuanFromFen(alerts.lowBalanceThresholdFen)}。",
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        )
                    }
                }
            }

            if (logistics.error != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = logistics.error!!.toReadableMessage(),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            when (logistics.account) {
                BathAccountStatus.SIGNED_OUT -> {
                    Text(
                        text = "登录趣智后勤热水账号后，可按洗浴分区查看或设置 8 位洗浴使用码，与校内账号及趣智校园完全隔离。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onLogin,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("登录趣智后勤热水")
                    }
                }

                BathAccountStatus.EXPIRED -> {
                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        shape = UjsRadius.smallShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "趣智后勤登录状态已失效，已自动清除本地可见使用码，请重新登录后获取最新使用码。",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(UjsSpacing.md),
                        )
                    }
                    Button(
                        onClick = onLogin,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重新登录趣智后勤")
                    }
                }

                BathAccountStatus.SIGNED_IN -> {
                    if (freshCode != null) {
                        BathActiveCodeDisplay(
                            code = freshCode,
                            caption = selectedProject?.label?.let { "$it · 实时同步" } ?: "实时同步",
                            syncedText = syncedText,
                            onCopy = onCopyCode,
                            onFullScreen = onShowFullScreenCode,
                        )
                    } else {
                        BathCodeStatusPlaceholder(
                            status = logistics.code.status,
                            suffix = logistics.code.suffix,
                            isFromCache = logistics.code.isFromCache,
                            syncedText = syncedText,
                            isLogistics = true,
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        when (logistics.code.status) {
                            BathCodeStatus.UNSET -> {
                                Button(
                                    onClick = onSetPrefix,
                                    enabled = !logistics.busy,
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("设置 5 位前缀")
                                }
                            }

                            BathCodeStatus.NEEDS_PREFIX -> {
                                if (!logistics.code.isFromCache && !logistics.code.suffix.isNullOrBlank()) {
                                    FilledTonalButton(
                                        onClick = onSaveLocalPrefix,
                                        enabled = !logistics.busy,
                                        shape = UjsRadius.capsuleShape,
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("补录已有前 5 位")
                                    }
                                }
                                OutlinedButton(
                                    onClick = onSetPrefix,
                                    enabled = !logistics.busy,
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("重设 5 位前缀")
                                }
                            }

                            BathCodeStatus.ENABLED, BathCodeStatus.DISABLED -> {
                                OutlinedButton(
                                    onClick = onSetPrefix,
                                    enabled = !logistics.busy,
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("修改前 5 位")
                                }
                            }

                            BathCodeStatus.CACHED_ENABLED, BathCodeStatus.UNKNOWN, BathCodeStatus.INVALID -> {
                                OutlinedButton(
                                    onClick = onRefresh,
                                    enabled = !logistics.busy,
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("刷新核对")
                                }
                            }
                        }
                    }

                    val canToggle = logistics.code.status in setOf(
                        BathCodeStatus.ENABLED,
                        BathCodeStatus.DISABLED,
                        BathCodeStatus.NEEDS_PREFIX,
                    )
                    if (canToggle) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("启用该分区洗浴使用码", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (logistics.code.status == BathCodeStatus.DISABLED) {
                                        "当前已停用，开启后方可在浴室输码用水"
                                    } else {
                                        "关闭后该分区使用码将暂时停用"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = logistics.code.status != BathCodeStatus.DISABLED,
                                enabled = !logistics.busy,
                                onCheckedChange = onToggleEnabled,
                                modifier = Modifier.semantics { contentDescription = "启用洗浴使用码" },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = onSignOut,
                            enabled = !logistics.busy,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("退出后勤账号")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BathDryerCodeCard(
    dryer: BathDryer,
    alerts: BathAlerts,
    onOpenQuzhiWater: () -> Unit,
    onRefresh: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenCandidateSheet: () -> Unit,
    onCopyCode: () -> Unit,
    onShowFullScreenCode: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val freshCode = dryer.code.fullCode?.takeIf {
        isFreshDisplayableBathCode(dryer.account, dryer.code, dryer.busy)
    }
    val syncedText = formatBathSyncedTime(dryer.code.lastSyncedEpochMillis)
    val isLowBalance = alerts.alertsEnabled &&
        dryer.ledger.balanceFen != null &&
        dryer.ledger.balanceFen!! <= alerts.lowBalanceThresholdFen
    val hasActiveCandidate = !dryer.candidate.isNullOrBlank() && dryer.candidateSeconds > 0
    val canOpenCandidate = dryer.account == BathAccountStatus.SIGNED_IN && !dryer.busy

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_water_drop),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(UjsSpacing.xxl),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("吹风机使用码", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "趣智校园体系 · 与胖乖吹风机及后勤账号独立",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                BathAccountBadge(dryer.account)
            }

            if (dryer.busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (isLowBalance) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "趣智校园钱包余额偏低（${formatBathYuanFromFen(dryer.ledger.balanceFen)}），低于提醒阈值 ${formatBathYuanFromFen(alerts.lowBalanceThresholdFen)}。",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            if (dryer.error != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = dryer.error!!.toReadableMessage(),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            when (dryer.account) {
                BathAccountStatus.SIGNED_OUT, BathAccountStatus.EXPIRED -> {
                    Text(
                        text = if (dryer.account == BathAccountStatus.EXPIRED) {
                            "趣智校园登录已失效，请前往趣智饮水重新登录后查看吹风机使用码（非胖乖账号）。"
                        } else {
                            "需登录趣智校园账号（与后勤热水账号独立）。已登录趣智饮水时会自动复用同一账号，区别于胖乖吹风机。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onOpenQuzhiWater,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("前往趣智饮水登录")
                    }
                }

                BathAccountStatus.SIGNED_IN -> {
                    if (freshCode != null) {
                        BathActiveCodeDisplay(
                            code = freshCode,
                            caption = "趣智校园吹风机 · 实时同步",
                            syncedText = syncedText,
                            onCopy = onCopyCode,
                            onFullScreen = onShowFullScreenCode,
                        )
                    } else {
                        BathCodeStatusPlaceholder(
                            status = dryer.code.status,
                            suffix = dryer.code.suffix,
                            isFromCache = dryer.code.isFromCache,
                            syncedText = syncedText,
                            isLogistics = false,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val remainLabel = dryer.remainTimes?.let { "今日剩余 $it 次" } ?: "今日剩余 — 次"
                        Text(
                            text = remainLabel,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = onOpenCandidateSheet,
                            enabled = canOpenCandidate,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(if (hasActiveCandidate) "查看候选码 (${dryer.candidateSeconds}s)" else "更换使用码")
                        }
                    }

                    dryer.resetWarning?.takeIf { it.isNotBlank() }?.let { warning ->
                        Text(
                            text = warning,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    val canToggle = dryer.code.status in setOf(BathCodeStatus.ENABLED, BathCodeStatus.DISABLED)
                    if (canToggle) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("启用吹风机使用码", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (dryer.code.status == BathCodeStatus.DISABLED) {
                                        "当前已停用，开启后方可在吹风机使用"
                                    } else {
                                        "仅控制趣智校园吹风机使用码"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = dryer.code.status == BathCodeStatus.ENABLED,
                                enabled = !dryer.busy,
                                onCheckedChange = onToggleEnabled,
                                modifier = Modifier.semantics { contentDescription = "启用吹风机使用码" },
                            )
                        }
                    }

                    if (dryer.code.status in setOf(BathCodeStatus.UNKNOWN, BathCodeStatus.CACHED_ENABLED, BathCodeStatus.INVALID)) {
                        OutlinedButton(
                            onClick = onRefresh,
                            enabled = !dryer.busy,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("刷新吹风机状态")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BathActiveCodeDisplay(
    code: String,
    caption: String,
    syncedText: String?,
    onCopy: () -> Unit,
    onFullScreen: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = formatBathCodeGrouped(code),
                style = MaterialTheme.typography.headlineLarge.tabularNumbers().copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = listOfNotNull(caption, syncedText?.let { "更新于 $it" }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                FilledTonalButton(
                    onClick = onFullScreen,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qr_code),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(Modifier.size(UjsSpacing.xs))
                    Text("亮屏放大")
                }
                OutlinedButton(
                    onClick = onCopy,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_content_copy),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(Modifier.size(UjsSpacing.xs))
                    Text("复制 8 位码")
                }
            }
        }
    }
}

@Composable
private fun BathCodeStatusPlaceholder(
    status: BathCodeStatus,
    suffix: String?,
    isFromCache: Boolean,
    syncedText: String?,
    isLogistics: Boolean,
) {
    val semantic = LocalUjsSemanticColors.current
    val isWarning = isFromCache || status == BathCodeStatus.INVALID || status == BathCodeStatus.CACHED_ENABLED
    val containerColor = if (isWarning) semantic.warningContainer else MaterialTheme.colorScheme.surfaceContainer
    val contentColor = if (isWarning) semantic.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant

    val message = when (status) {
        BathCodeStatus.UNKNOWN -> "暂未获取到最新使用码，请刷新同步。"
        BathCodeStatus.UNSET -> if (isLogistics) "当前洗浴分区尚未设置使用码，请先设置 5 位自定义前缀。" else "尚未生成吹风机使用码。"
        BathCodeStatus.DISABLED -> "使用码已停用，请先开启后再使用。"
        BathCodeStatus.NEEDS_PREFIX -> if (!isFromCache && !suffix.isNullOrBlank()) {
            "服务端仅返回后 3 位后缀 $suffix。为保障准确不捏造前 5 位，请补录你曾设置的 5 位前缀或直接重设。"
        } else {
            "缺少该分区前 5 位前缀，请联网刷新后再补录或重设。"
        }
        BathCodeStatus.CACHED_ENABLED -> "离线缓存状态：上次同步时使用码已开启，但弱网下无法确认最新码值，请联网刷新后使用。"
        BathCodeStatus.INVALID -> "使用码格式异常或回查未确认，请刷新核对。"
        BathCodeStatus.ENABLED -> "当前使用码为离线缓存或正在更新，请联网刷新核对后再使用。"
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(text = message, style = MaterialTheme.typography.bodyMedium)
            if (isFromCache || syncedText != null) {
                val meta = listOfNotNull(
                    if (isFromCache) "离线缓存" else null,
                    syncedText?.let { "上次同步 $it" },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(text = meta, style = MaterialTheme.typography.labelSmall.tabularNumbers())
                }
            }
        }
    }
}

@Composable
private fun BathProjectSelectorRow(
    projects: List<BathProject>,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = projects.firstOrNull { it.projectId == selectedId }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "洗浴分区",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(
                    text = selected?.label ?: "选择分区",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                projects.forEach { project ->
                    val current = project.projectId == selectedId
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = project.label,
                                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        trailingIcon = if (current) {
                            {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check_circle),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(UjsSpacing.xl),
                                )
                            }
                        } else null,
                        onClick = {
                            expanded = false
                            if (!current) onSelect(project.projectId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BathAccountBadge(status: BathAccountStatus) {
    val semantic = LocalUjsSemanticColors.current
    val (bg, fg) = when (status) {
        BathAccountStatus.SIGNED_IN -> semantic.successContainer to semantic.onSuccessContainer
        BathAccountStatus.EXPIRED -> semantic.warningContainer to semantic.onWarningContainer
        BathAccountStatus.SIGNED_OUT -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(color = bg, contentColor = fg, shape = UjsRadius.capsuleShape) {
        Text(
            text = bathAccountStatusLabel(status),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        )
    }
}
