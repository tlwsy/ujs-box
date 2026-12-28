package com.ujsbox.app.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget

@Composable
internal fun TodayFirstRunCard(
    onLogin: () -> Unit,
    onOpenGuide: () -> Unit,
    onSkip: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenNative: (String) -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_school),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text("开始使用 UJS Box", style = MaterialTheme.typography.titleMedium)
                }
                TextButton(
                    onClick = onSkip,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("跳过")
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                OnboardingTierRow(
                    icon = R.drawable.ic_person,
                    title = "1. 先绑统一身份认证",
                    detail = "一次登录同步课表、成绩、校园卡/电费、空教室、邮箱与志愿",
                )
                OnboardingTierRow(
                    icon = R.drawable.ic_apps,
                    title = "2. 生活服务按需单独登录",
                    detail = "趣智饮水/洗浴、胖乖洗衣、驿站取件各自独立；公交免登录",
                )
                OnboardingTierRow(
                    icon = R.drawable.ic_lock,
                    title = "凭据仅加密存本机",
                    detail = "客户端直连官方服务，不上传账号密码与会话 Cookie",
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Button(
                    onClick = onLogin,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("登录校内账号")
                }
                OutlinedButton(
                    onClick = onOpenGuide,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("账号说明")
                }
            }
            SignedOutQuickStrip(onOpenScan = onOpenScan, onOpenNative = onOpenNative)
        }
    }
}

@Composable
internal fun TodaySignedOutCard(
    onLogin: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenNative: (String) -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_person),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text("登录校内账号", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "登录后同步今日课程、成绩、校园卡余额与电费、空教室、邮箱和志愿时长。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Button(
                    onClick = onLogin,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("去登录")
                }
                OutlinedButton(
                    onClick = onOpenGuide,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("新手引导")
                }
            }
            SignedOutQuickStrip(onOpenScan = onOpenScan, onOpenNative = onOpenNative)
        }
    }
}

@Composable
private fun SignedOutQuickStrip(
    onOpenScan: () -> Unit,
    onOpenNative: (String) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
    ) {
        AssistChip(
            onClick = onOpenScan,
            label = { Text("扫一扫") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_qr_code_scanner), null, Modifier.size(UjsSpacing.lg)) },
            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
        )
        AssistChip(
            onClick = { onOpenNative("bus") },
            label = { Text("实时公交") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_directions_bus), null, Modifier.size(UjsSpacing.lg)) },
            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
        )
        AssistChip(
            onClick = { onOpenNative("parcel") },
            label = { Text("驿站取件") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_inventory_2), null, Modifier.size(UjsSpacing.lg)) },
            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
        )
        AssistChip(
            onClick = { onOpenNative("water") },
            label = { Text("趣智饮水") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_water_drop), null, Modifier.size(UjsSpacing.lg)) },
            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OnboardingGuideSheet(
    campusStatus: String,
    campusSignedIn: Boolean,
    waterStatus: String,
    laundryStatus: String,
    parcelStatus: String,
    onLoginCampus: () -> Unit,
    onOpenService: (String) -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            Text("账号绑定指南", style = MaterialTheme.typography.titleLarge)

            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    Text("校内服务 · 统一身份认证（推荐优先）", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "课表、成绩、考试、校园卡与电费、空教室、校园邮箱、志愿时长共用同一套校内会话。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    GuideAccountRow(
                        icon = R.drawable.ic_school,
                        title = "江苏大学统一身份认证",
                        status = campusStatus,
                        onClick = {
                            onDismiss()
                            onLoginCampus()
                        },
                    )
                }
            }

            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text("生活服务 · 各自独立按需登录", style = MaterialTheme.typography.titleSmall)
                    GuideAccountRow(
                        icon = R.drawable.ic_water_drop,
                        title = "趣智饮水 / 洗浴热水",
                        status = waterStatus,
                        onClick = {
                            onDismiss()
                            onOpenService("water")
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    GuideAccountRow(
                        icon = R.drawable.ic_local_laundry_service,
                        title = "胖乖洗衣",
                        status = laundryStatus,
                        onClick = {
                            onDismiss()
                            onOpenService("laundry")
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    GuideAccountRow(
                        icon = R.drawable.ic_inventory_2,
                        title = "驿站取件",
                        status = parcelStatus,
                        onClick = {
                            onDismiss()
                            onOpenService("parcel")
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    GuideAccountRow(
                        icon = R.drawable.ic_directions_bus,
                        title = "实时公交",
                        status = "免登录",
                        onClick = {
                            onDismiss()
                            onOpenService("bus")
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = {
                        onSkip()
                        onDismiss()
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("跳过引导")
                }
                Button(
                    onClick = {
                        if (campusSignedIn) {
                            onSkip()
                            onDismiss()
                        } else {
                            onDismiss()
                            onLoginCampus()
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (campusSignedIn) "完成" else "去登录校内账号")
                }
            }
        }
    }
}

@Composable
private fun OnboardingTierRow(
    @DrawableRes icon: Int,
    title: String,
    detail: String,
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = UjsSpacing.xs / 2).size(UjsSpacing.lg),
        )
        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs / 2)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GuideAccountRow(
    @DrawableRes icon: Int,
    title: String,
    status: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UjsTouchTarget.minimum)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = UjsSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(UjsSpacing.xl))
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(painterResource(R.drawable.ic_chevron_right), null, modifier = Modifier.size(UjsSpacing.lg))
    }
}
