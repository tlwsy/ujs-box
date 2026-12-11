package com.ujsbox.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DiagnosticLogLevel
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.pangguai.PangguaiPreset
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.portal.PortalPreset
import com.ujsbox.feature.portal.PortalUiEvent
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterPreset
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.schoolauth.CampusAuthPreset
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusSessionClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DEV_PREFS_NAME = "ujs_dev_prefs"
private const val DEV_MODE_ENABLED_KEY = "developer_mode_enabled"

private enum class RootDestination(
    val labelRes: Int,
    @DrawableRes val iconRes: Int,
) {
    ACADEMIC(R.string.tab_academic, R.drawable.ic_calendar_today),
    PORTAL(R.string.tab_portal, R.drawable.ic_apps),
    LIFE(R.string.tab_life, R.drawable.ic_water_drop),
    BUS(R.string.tab_bus, R.drawable.ic_directions_bus),
}

private enum class DeveloperTab(val label: String) {
    LOGS("运行日志"),
    BUS_CATALOG("公交标注"),
    PRESETS("状态与熔断"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UjsBoxRootScreen(
    diagnosticLogStore: DiagnosticLogStore,
    remoteConfigStore: RemoteConfigStore,
    campusSessionClient: CampusSessionClient,
    campusAuthViewModel: CampusAuthViewModel,
    academicViewModel: AcademicViewModel,
    portalViewModel: PortalViewModel,
    pangguaiViewModel: PangguaiViewModel,
    quzhiViewModel: QuzhiViewModel,
    busViewModel: BusViewModel,
) {
    val context = LocalContext.current
    val devPrefs = remember(context) {
        context.getSharedPreferences(DEV_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var developerModeEnabled by remember {
        mutableStateOf(devPrefs.getBoolean(DEV_MODE_ENABLED_KEY, true))
    }
    var titleUnlockTaps by remember { mutableIntStateOf(0) }
    var selectedTab by rememberSaveable { mutableStateOf(RootDestination.ACADEMIC) }
    var showDevSheet by remember { mutableStateOf(false) }
    var showAuthSheet by remember { mutableStateOf(false) }
    val authState by campusAuthViewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession)
    }

    LaunchedEffect(campusSessionClient) {
        var observed = false
        var previousScope: String? = null
        try {
            withContext(Dispatchers.Default) { campusSessionClient.cacheScope }.collect { nextScope ->
                val scopeChanged = observed && previousScope != nextScope
                val signedOutAtLaunch = !observed && nextScope == null
                if (scopeChanged || signedOutAtLaunch) {
                    clearAndroidCampusWebViewSession()
                }
                observed = true
                previousScope = nextScope
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            clearAndroidCampusWebViewSession()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                            .clickable(enabled = !developerModeEnabled) {
                                val next = titleUnlockTaps + 1
                                if (next >= 5) {
                                    titleUnlockTaps = 0
                                    developerModeEnabled = true
                                    devPrefs.edit().putBoolean(DEV_MODE_ENABLED_KEY, true).apply()
                                    showDevSheet = true
                                } else {
                                    titleUnlockTaps = next
                                }
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(stringResource(selectedTab.labelRes))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                actions = {
                    if (selectedTab == RootDestination.ACADEMIC || selectedTab == RootDestination.PORTAL) {
                        FilledTonalButton(
                            onClick = { showAuthSheet = true },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .padding(end = UjsSpacing.xs)
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_person),
                                    contentDescription = stringResource(R.string.cd_campus_account),
                                    modifier = Modifier.size(UjsSpacing.lg),
                                )
                                Text(
                                    text = authBadgeText(authState),
                                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                )
                            }
                        }
                    }
                    if (developerModeEnabled) {
                        IconButton(
                            onClick = { showDevSheet = true },
                            modifier = Modifier.defaultMinSize(
                                minWidth = UjsTouchTarget.minimum,
                                minHeight = UjsTouchTarget.minimum,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_tune),
                                contentDescription = stringResource(R.string.cd_debug_panel),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                RootDestination.entries.forEach { destination ->
                    val label = stringResource(destination.labelRes)
                    NavigationBarItem(
                        selected = selectedTab == destination,
                        onClick = { selectedTab = destination },
                        icon = {
                            Icon(
                                painter = painterResource(destination.iconRes),
                                contentDescription = label,
                            )
                        },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .imePadding()

        when (selectedTab) {
            RootDestination.ACADEMIC -> AcademicScreen(academicViewModel, contentModifier)
            RootDestination.PORTAL -> PortalScreen(portalViewModel, campusSessionClient, contentModifier)
            RootDestination.LIFE -> LifeServicesScreen(quzhiViewModel, pangguaiViewModel, contentModifier)
            RootDestination.BUS -> BusScreen(busViewModel, contentModifier)
        }
    }

    if (showAuthSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAuthSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            CampusAuthSheet(
                viewModel = campusAuthViewModel,
                campusSessionClient = campusSessionClient,
            )
        }
    }

    if (developerModeEnabled && showDevSheet) {
        ModalBottomSheet(
            onDismissRequest = {
                busViewModel.onEvent(BusUiEvent.ClearCatalogFeedback)
                showDevSheet = false
            },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            DeveloperModeSheet(
                developerModeEnabled = developerModeEnabled,
                onToggleDeveloperMode = { enabled ->
                    developerModeEnabled = enabled
                    devPrefs.edit().putBoolean(DEV_MODE_ENABLED_KEY, enabled).apply()
                    if (!enabled) {
                        showDevSheet = false
                    }
                },
                diagnosticLogStore = diagnosticLogStore,
                remoteConfigStore = remoteConfigStore,
                campusAuthViewModel = campusAuthViewModel,
                academicViewModel = academicViewModel,
                portalViewModel = portalViewModel,
                pangguaiViewModel = pangguaiViewModel,
                quzhiViewModel = quzhiViewModel,
                busViewModel = busViewModel,
                onOpenAuthSheet = {
                    showDevSheet = false
                    showAuthSheet = true
                },
            )
        }
    }
}

@Composable
private fun DeveloperModeSheet(
    developerModeEnabled: Boolean,
    onToggleDeveloperMode: (Boolean) -> Unit,
    diagnosticLogStore: DiagnosticLogStore,
    remoteConfigStore: RemoteConfigStore,
    campusAuthViewModel: CampusAuthViewModel,
    academicViewModel: AcademicViewModel,
    portalViewModel: PortalViewModel,
    pangguaiViewModel: PangguaiViewModel,
    quzhiViewModel: QuzhiViewModel,
    busViewModel: BusViewModel,
    onOpenAuthSheet: () -> Unit,
) {
    val context = LocalContext.current
    val logEntries by diagnosticLogStore.entries.collectAsStateWithLifecycle()
    val busState by busViewModel.state.collectAsStateWithLifecycle()
    val catalogFeedback by busViewModel.catalogFeedback.collectAsStateWithLifecycle()
    val snapshot by remoteConfigStore.snapshot.collectAsStateWithLifecycle()

    var activeTab by rememberSaveable { mutableStateOf(DeveloperTab.LOGS) }
    var clipboardFeedback by remember { mutableStateOf<String?>(null) }
    var busJsonInput by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text(
                text = "开发者模式",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "用于查看脱敏运行日志、导入桌面网页标注的公交线路 JSON，以及切换状态预览。",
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
                    FilledTonalButton(
                        onClick = { campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("校验校内会话")
                    }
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    OutlinedButton(
                        onClick = {
                            val exported = diagnosticLogStore.exportText()
                            if (exported.isBlank()) {
                                clipboardFeedback = "当前暂无可复制日志"
                            } else {
                                copyPlainText(context, "UJSBoxDiagnostics", exported)
                                clipboardFeedback = "已复制 ${logEntries.size} 条脱敏运行日志"
                            }
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(
                            text = "复制全部 (${logEntries.size})",
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            diagnosticLogStore.clear()
                            clipboardFeedback = "已清空内存诊断日志"
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("清空日志")
                    }
                }

                clipboardFeedback?.let { feedback ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(UjsSpacing.md),
                        )
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "安全脱敏策略：仅记录请求方法、通道、域名路径、HTTP 状态及解析键名，严禁保存 Cookie、密码、票据、学号或正文隐私数据。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }

                if (logEntries.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "暂无运行日志。点击上方快捷按钮或切换到各页面触发请求后，将实时显示在这里。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(UjsSpacing.lg),
                        )
                    }
                } else {
                    val semantic = LocalUjsSemanticColors.current
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                        logEntries.asReversed().forEach { entry ->
                            val levelColor = when (entry.level) {
                                DiagnosticLogLevel.ERROR -> MaterialTheme.colorScheme.error
                                DiagnosticLogLevel.WARN -> semantic.onWarningContainer
                                DiagnosticLogLevel.INFO -> MaterialTheme.colorScheme.primary
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(UjsSpacing.md),
                                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "[${entry.level.name}] ${entry.tag}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = levelColor,
                                        )
                                        Text(
                                            text = formatLogTimestamp(entry.timestampEpochMillis),
                                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = entry.message,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            DeveloperTab.BUS_CATALOG -> {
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
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = UjsSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = "显示开发者模式入口",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "当前默认开放；关闭后将隐藏顶部按钮，连续点击页面标题 5 次可重新打开。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = developerModeEnabled,
                            onCheckedChange = onToggleDeveloperMode,
                        )
                    }
                }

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
                PresetSection("胖乖洗衣 (Pangguai)", PangguaiPreset.entries.map { it.name }) { name ->
                    pangguaiViewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.valueOf(name)))
                }
                PresetSection("校内公交 (Bus)", BusPreset.entries.map { it.name }) { name ->
                    busViewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.valueOf(name)))
                }

                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    Text(
                        text = "远程熔断 Maintenance 切换",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    listOf(ModuleId.QUZHI, ModuleId.PANGGUAI, ModuleId.BUS).forEach { moduleId ->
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

private fun formatLogTimestamp(epochMillis: Long): String = runCatching {
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(epochMillis))
}.getOrDefault("--:--:--")

private fun copyPlainText(context: Context, label: String, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun readClipboardPlainText(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

private fun authBadgeText(state: CampusAuthUiState): String = when (state) {
    is CampusAuthUiState.SignedOut -> "登录"
    is CampusAuthUiState.SigningIn -> "登录中"
    is CampusAuthUiState.CaptchaRequired -> "验证"
    is CampusAuthUiState.WebLoginRequired -> "验证"
    is CampusAuthUiState.Authenticated -> state.studentId
    is CampusAuthUiState.VpnConflict -> "冲突"
    is CampusAuthUiState.Error -> "重连"
}

private fun clearAndroidCampusWebViewSession() {
    runCatching {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteAllData()
    }
}
