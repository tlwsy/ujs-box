package com.ujsbox.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.AppContentCatalog
import com.ujsbox.core.common.AppDocument
import com.ujsbox.shared.AppReleaseInfo
import com.ujsbox.shared.AppUpdateStatus
import com.ujsbox.shared.AppUpdateViewModel

@Suppress("FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AboutUjsBoxSheet(
    appUpdate: AppUpdateViewModel,
    onOpenFeedback: () -> Unit,
    onOpenGuide: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val updateState by appUpdate.state.collectAsStateWithLifecycle()
    var openDocument by remember { mutableStateOf<AppDocument?>(null) }
    var showLicenses by remember { mutableStateOf(false) }
    var dialogRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            AboutHeaderRow()
            AboutComplianceCard(
                updateStatus = updateState.status,
                hasUnreadUpdateBadge = updateState.hasUnreadUpdateBadge,
                onCheckUpdate = {
                    val current = updateState.status
                    if (current is AppUpdateStatus.UpdateAvailable) {
                        dialogRelease = current.releaseInfo
                    } else if (current != AppUpdateStatus.Checking) {
                        appUpdate.checkManually(
                            currentVersion = BuildConfig.VERSION_NAME,
                            nowEpochMillis = System.currentTimeMillis(),
                        )
                    }
                },
                onOpenPrivacy = { openDocument = AppContentCatalog.privacyPolicy },
                onOpenTerms = { openDocument = AppContentCatalog.termsOfService },
                onOpenLicenses = { showLicenses = true },
            )
            AboutCommunityCard(
                onOpenFeedback = {
                    onDismiss()
                    onOpenFeedback()
                },
                onOpenGuide = {
                    onDismiss()
                    onOpenGuide()
                },
            )
        }
    }

    openDocument?.let { document ->
        LegalDocumentSheet(document = document, onDismiss = { openDocument = null })
    }
    if (showLicenses) {
        OpenSourceLicensesSheet(onDismiss = { showLicenses = false })
    }
    dialogRelease?.let { release ->
        AppUpdateDialog(
            release = release,
            currentVersion = BuildConfig.VERSION_NAME,
            onIgnore = appUpdate::ignoreVersion,
            onDismiss = { dialogRelease = null },
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun AboutHeaderRow() {
    val about = AppContentCatalog.about
    val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val brandIconRes = if (isDarkSurface) {
        R.drawable.app_brand_icon_dark
    } else {
        R.drawable.app_brand_icon_light
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Surface(
            shape = UjsRadius.cardShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(
                width = Dp.Hairline,
                color = MaterialTheme.colorScheme.outlineVariant,
            ),
            modifier = Modifier.size(UjsTouchTarget.waterPrimary),
        ) {
            Image(
                painter = painterResource(brandIconRes),
                contentDescription = about.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(UjsTouchTarget.waterPrimary),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text(about.name, style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${about.developer}",
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = about.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun AboutComplianceCard(
    updateStatus: AppUpdateStatus,
    hasUnreadUpdateBadge: Boolean,
    onCheckUpdate: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenTerms: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val updateSubtitle = when (updateStatus) {
        AppUpdateStatus.Idle -> "检查是否有新版本"
        AppUpdateStatus.Checking -> "正在检查更新…"
        AppUpdateStatus.UpToDate -> "已是最新版本"
        is AppUpdateStatus.UpdateAvailable -> "发现新版本 v${updateStatus.releaseInfo.version}"
        is AppUpdateStatus.Failed -> updateStatus.message
    }
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            AboutActionRow(
                title = "检查更新",
                detail = updateSubtitle,
                showGreenDot = hasUnreadUpdateBadge,
                dotColor = semantic.onSuccessContainer,
                onClick = onCheckUpdate,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            AboutActionRow(
                title = AppContentCatalog.privacyPolicy.title,
                detail = "本地加密存储、零凭据上传与第三方清单",
                onClick = onOpenPrivacy,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            AboutActionRow(
                title = AppContentCatalog.termsOfService.title,
                detail = "非官方定位、官方数据为准与使用风险说明",
                onClick = onOpenTerms,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            AboutActionRow(
                title = AppContentCatalog.openSourceLicenses.title,
                detail = "GPL-3.0 附加例外与第三方组件许可",
                onClick = onOpenLicenses,
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun AboutCommunityCard(
    onOpenFeedback: () -> Unit,
    onOpenGuide: () -> Unit,
) {
    val context = LocalContext.current
    val about = AppContentCatalog.about
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text("鸣谢", style = MaterialTheme.typography.titleSmall)
            about.acknowledgements.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            OutlinedButton(
                onClick = { openExternalHttpsUrl(context, about.repositoryUrl) },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("查看开源仓库（GitHub）")
            }
            OutlinedButton(
                onClick = onOpenFeedback,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("应用内意见反馈")
            }
            OutlinedButton(
                onClick = { openExternalHttpsUrl(context, about.issuesUrl) },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("前往 GitHub Issues")
            }
            OutlinedButton(
                onClick = onOpenGuide,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("查看新手引导与账号说明")
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun AboutActionRow(
    title: String,
    detail: String,
    showGreenDot: Boolean = false,
    dotColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (showGreenDot) {
                    Box(
                        modifier = Modifier
                            .size(UjsSpacing.sm)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
            }
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null)
    }
}
