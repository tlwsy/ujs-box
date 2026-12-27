package com.ujsbox.app.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.ui.mail.MailScreen
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.bus.BusDiagnostics
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.mail.MailPreset
import com.ujsbox.feature.mail.MailPreview
import com.ujsbox.feature.pangguai.PangguaiPreset
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.portal.PortalPreset
import com.ujsbox.feature.portal.PortalUiEvent
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.WaterPreset
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerPreset
import com.ujsbox.feature.volunteer.VolunteerPreview
import com.ujsbox.schoolauth.CampusAuthPreset
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthViewModel

private enum class DeveloperTab(val label: String) {
    LOGS("运行日志"),
    BUS_CATALOG("公交调试"),
    PRESETS("状态与熔断"),
}

@Composable
internal fun DeveloperPanel.Content() {
    val diagnosticLogStore = models.diagnosticLogStore
    val remoteConfigStore = models.remoteConfigStore
    val campusAuthViewModel = models.viewModel<CampusAuthViewModel>()
    val academicViewModel = models.viewModel<AcademicViewModel>()
    val portalViewModel = models.viewModel<PortalViewModel>()
    val pangguaiViewModel = models.viewModel<PangguaiViewModel>()
    val quzhiViewModel = models.viewModel<QuzhiViewModel>()
    val busViewModel = models.viewModel<BusViewModel>()
    val feedbackViewModel = models.viewModel<FeedbackViewModel>()

    DisposableEffect(busViewModel) {
        onDispose { busViewModel.onEvent(BusUiEvent.ClearCatalogFeedback) }
    }
    val context = LocalContext.current
    val busState by busViewModel.state.collectAsStateWithLifecycle()
    val catalogFeedback by busViewModel.catalogFeedback.collectAsStateWithLifecycle()
    val snapshot by remoteConfigStore.snapshot.collectAsStateWithLifecycle()

    var activeTab by rememberSaveable { mutableStateOf(DeveloperTab.LOGS) }
    var clipboardFeedback by remember { mutableStateOf<String?>(null) }
    var busJsonInput by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text(
            text = "开发者模式",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "查看会话、日志和公交定位快照，导入公交线路，或模拟业务状态与维护模式。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        DeveloperTab.entries.forEachIndexed { index, tab ->
            SegmentedButton(
                selected = activeTab == tab,
                onClick = { activeTab = tab },
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = DeveloperTab.entries.size,
                ),
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(tab.label)
            }
        }
    }

    when (activeTab) {
        DeveloperTab.LOGS -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                FilledTonalButton(
                    onClick = { academicViewModel.onEvent(AcademicUiEvent.Refresh) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("刷新教务")
                }
                CheckSessionButton(campusAuthViewModel)
                FilledTonalButton(
                    onClick = { portalViewModel.onEvent(PortalUiEvent.Refresh) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("刷新门户")
                }
                FilledTonalButton(
                    onClick = { busViewModel.onEvent(BusUiEvent.Refresh) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("刷新公交")
                }
            }

            CampusSessionDiagnosticsCard(campusAuthViewModel)

            CrashReportsCard(crashReporter)

            DiagnosticLogs(diagnosticLogStore)
        }

        DeveloperTab.BUS_CATALOG -> {
            val diagnostics by busViewModel.diagnostics.collectAsStateWithLifecycle()
            BusDiagnosticsCard(diagnostics)

            val isCustomActive = (busState as? BusUiState.Content)?.isCustomCatalog == true
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = if (isCustomActive) "当前生效：自定义标注线路" else "当前生效：内置默认校内目录",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "在桌面浏览器打开仓库内 tools/bus-route-editor/index.html 拖动标注各站点与沿路折线，点击「一键复制 JSON」后粘贴到下方导入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = {
                        val pasted = readClipboardPlainText(context)
                        if (pasted.isNullOrBlank()) {
                            clipboardFeedback = "剪贴板为空"
                        } else {
                            busJsonInput = pasted
                            clipboardFeedback = "已从剪贴板粘贴 JSON（${pasted.length} 字符）"
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("粘贴剪贴板")
                }
                OutlinedButton(
                    onClick = {
                        val current = busViewModel.exportActiveCatalogJson()
                        busJsonInput = current
                        clipboardFeedback = "已填入当前活动线路 JSON"
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("填入当前 JSON")
                }
                OutlinedButton(
                    onClick = {
                        val current = busViewModel.exportActiveCatalogJson()
                        copyPlainText(context, "UJSBoxBusCatalog", current)
                        clipboardFeedback = "已复制当前公交 JSON，可在桌面网页端导入修改"
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("复制当前 JSON")
                }
            }

            OutlinedTextField(
                value = busJsonInput,
                onValueChange = { busJsonInput = it },
                label = { Text("自定义公交线路 JSON（v1 格式）") },
                placeholder = { Text("{\"version\":1,\"coordinateSystem\":\"WGS84\",\"lines\":[...]}") },
                minLines = 6,
                maxLines = 8,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )

            val feedbackMessage = catalogFeedback ?: clipboardFeedback
            feedbackMessage?.let { feedback ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Button(
                    onClick = {
                        clipboardFeedback = null
                        busViewModel.onEvent(BusUiEvent.ImportCustomCatalog(busJsonInput))
                    },
                    enabled = busJsonInput.isNotBlank(),
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("导入并应用到地图")
                }
                OutlinedButton(
                    onClick = {
                        clipboardFeedback = null
                        busViewModel.onEvent(BusUiEvent.ResetCustomCatalog)
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("恢复内置默认")
                }
            }
        }

        DeveloperTab.PRESETS -> {
            CampusSampleEntries()
            PanelVisibilitySwitch(developerModeEnabled, onToggleDeveloperMode)

            PresetSection("校内认证 (CampusAuth)", CampusAuthPreset.entries.map { it.name }) { name ->
                campusAuthViewModel.onEvent(CampusAuthUiEvent.DebugSetState(CampusAuthPreset.valueOf(name)))
            }
            FilledTonalButton(
                onClick = onOpenAuthSheet,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("打开校内登录面板")
            }

            PresetSection("课表 (Academic)", AcademicPreset.entries.map { it.name }) { name ->
                academicViewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.valueOf(name)))
            }
            PresetSection("门户 (Portal)", PortalPreset.entries.map { it.name }) { name ->
                portalViewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.valueOf(name)))
            }
            PresetSection("趣智控水 (Quzhi)", WaterPreset.entries.map { it.name }) { name ->
                quzhiViewModel.onEvent(WaterSessionUiEvent.DebugSetState(WaterPreset.valueOf(name)))
            }
            PresetSection("胖乖生活 (Pangguai)", PangguaiPreset.entries.map { it.name }) { name ->
                pangguaiViewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.valueOf(name)))
            }
            PresetSection("校内公交 (Bus)", BusPreset.entries.map { it.name }) { name ->
                busViewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.valueOf(name)))
            }

            FeedbackRelayDebugCard(feedbackViewModel)

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "远程熔断 Maintenance 切换",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                listOf(ModuleId.QUZHI, ModuleId.PANGGUAI, ModuleId.BUS, ModuleId.FEEDBACK).forEach { moduleId ->
                    val isMaintenance = snapshot.modules
                        .firstOrNull { it.moduleId == moduleId }
                        ?.availability is ModuleAvailability.Maintenance
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${moduleId.displayName} 降级维护态",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = isMaintenance,
                            onCheckedChange = { enabled ->
                                val override = if (enabled) {
                                    ModuleAvailability.Maintenance(
                                        MaintenanceNotice(
                                            title = "${moduleId.displayName}维护中",
                                            message = "上游接口适配升级中，请暂时使用原版官方入口。",
                                            originalServiceUrl = "https://www.ujs.edu.cn/",
                                        )
                                    )
                                } else {
                                    null
                                }
                                remoteConfigStore.setModuleAvailabilityOverride(moduleId, override)
                            },
                        )
                    }
                }
            }
        }
    }
}

private enum class SampleService(val title: String) {
    VOLUNTEER("志愿时长"), MAIL("校园邮箱"),
}

private enum class SamplePreset(val label: String, val volunteer: VolunteerPreset, val mail: MailPreset) {
    CONTENT("内容", VolunteerPreset.CONTENT, MailPreset.CONTENT),
    LOADING("加载中", VolunteerPreset.LOADING, MailPreset.LOADING),
    EMPTY("空数据", VolunteerPreset.EMPTY, MailPreset.EMPTY),
    ERROR("错误", VolunteerPreset.ERROR, MailPreset.ERROR),
    VPN_CONFLICT("VPN 冲突", VolunteerPreset.VPN_CONFLICT, MailPreset.VPN_CONFLICT),
    OFFLINE("离线", VolunteerPreset.OFFLINE, MailPreset.OFFLINE),
}

@Composable
private fun CampusSampleEntries() {
    var opened by remember { mutableStateOf<SampleService?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text("独立示例 · 不影响真实账号", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            SampleService.entries.forEach { service ->
                FilledTonalButton(
                    onClick = { opened = service },
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) { Text(service.title) }
            }
        }
    }
    opened?.let { service ->
        key(service) { CampusSampleDialog(service) { opened = null } }
    }
}

@Composable
private fun CampusSampleDialog(service: SampleService, close: () -> Unit) {
    val volunteer = remember { if (service == SampleService.VOLUNTEER) VolunteerPreview() else null }
    val mail = remember { if (service == SampleService.MAIL) MailPreview() else null }
    var preset by remember { mutableStateOf(SamplePreset.CONTENT) }
    var expanded by remember { mutableStateOf(false) }
    fun select(next: SamplePreset) {
        volunteer?.select(next.volunteer)
        mail?.select(next.mail)
        preset = next
    }
    DisposableEffect(service) {
        select(SamplePreset.CONTENT)
        onDispose {
            volunteer?.close()
            mail?.close()
        }
    }
    val inbox = mail?.viewModel?.state?.collectAsStateWithLifecycle()?.value
    val reading = inbox?.detail != null || inbox?.detailLoading == true
    Dialog(
        onDismissRequest = { if (reading) mail.viewModel.closeMessage() else close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (reading) {
                        TextButton(onClick = { mail.viewModel.closeMessage() }) { Text("返回") }
                    }
                    Text("${service.title}示例", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Box {
                        TextButton(onClick = { expanded = true }) { Text("预设：${preset.label}") }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            SamplePreset.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    expanded = false
                                    select(option)
                                })
                            }
                        }
                    }
                    TextButton(onClick = close) { Text("关闭") }
                }
                // Keep pending confirmations and scroll state local to the selected preset.
                key(preset) {
                    if (volunteer != null) VolunteerScreen(volunteer.viewModel) { select(SamplePreset.CONTENT) }
                    if (mail != null) MailScreen(
                        viewModel = mail.viewModel,
                        onLogin = { select(SamplePreset.CONTENT) },
                        allowsWebmail = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun BusDiagnosticsCard(diagnostics: BusDiagnostics) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Text("公交页最近一次定位快照", style = MaterialTheme.typography.titleSmall)
            val detailStyle = MaterialTheme.typography.bodySmall.tabularNumbers()
            val detailColor = MaterialTheme.colorScheme.onSurfaceVariant
            if (diagnostics.lines.isEmpty()) {
                Text(
                    text = "暂无快照。请先打开公交页，等待车辆定位请求完成后再返回。",
                    style = detailStyle,
                    color = detailColor,
                )
            }
            diagnostics.lines.forEach { line ->
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "${line.lineNumber} · ${line.requestStatus}",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                    )
                    Text("请求时间：${line.requestTime}", style = detailStyle, color = detailColor)
                    Text(
                        text = "车辆 ${line.vehicleCount} · 有 GPS ${line.gpsCount} · 缺 GPS ${line.missingCount} · 无效 ${line.invalidCount}",
                        style = detailStyle,
                        color = detailColor,
                    )
                    Text(
                        text = "实时 ${line.liveCount} · 延迟 ${line.delayedCount} · 陈旧 ${line.staleCount} · 已过期 ${line.expiredCount}",
                        style = detailStyle,
                        color = detailColor,
                    )
                    Text(
                        text = "额外历史缓存：${line.cachedCount} 辆（不计入本次车辆数）",
                        style = detailStyle,
                        color = detailColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetSection(
    title: String,
    options: List<String>,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = false,
                    onClick = { onSelect(option) },
                    label = { Text(option) },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                )
            }
        }
    }
}

private fun readClipboardPlainText(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

@Composable
private fun FeedbackRelayDebugCard(feedbackViewModel: FeedbackViewModel) {
    val settings by feedbackViewModel.relaySettings.collectAsStateWithLifecycle()
    var input by rememberSaveable(settings.debugOverrideUrl) {
        mutableStateOf(settings.debugOverrideUrl.orEmpty())
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text("意见反馈中继调试覆盖", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "当前生效：${settings.effectiveBaseUrl ?: "未配置"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("调试中继地址") },
                placeholder = { Text("http://10.0.2.2:8787 或 https://...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Button(
                    onClick = { feedbackViewModel.setDebugRelayBaseUrl(input.trim().ifBlank { null }) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("应用地址")
                }
                OutlinedButton(
                    onClick = {
                        input = ""
                        feedbackViewModel.setDebugRelayBaseUrl(null)
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("清除覆盖")
                }
            }
        }
    }
}
