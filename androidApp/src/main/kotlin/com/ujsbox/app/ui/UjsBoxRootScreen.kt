package com.ujsbox.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DiagnosticLogLevel
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.CampusSessionDiagnosticsUiState
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val DEV_PREFS_NAME = "ujs_dev_prefs"
// Only Debug inherits the old developer switch. An upgrade must not opt Release into diagnostics.
private val panelVisibilityKey = if (BuildConfig.DEBUG) "developer_mode_enabled" else "diagnostics_entry_enabled"
private const val UNLOCK_TAPS = 5
private const val UNLOCK_TAP_TIMEOUT_MS = 1_500L

private enum class RootDestination(
    val labelRes: Int,
    @DrawableRes val iconRes: Int,
) {
    ACADEMIC(R.string.tab_academic, R.drawable.ic_calendar_today),
    PORTAL(R.string.tab_portal, R.drawable.ic_apps),
    LIFE(R.string.tab_life, R.drawable.ic_water_drop),
    BUS(R.string.tab_bus, R.drawable.ic_directions_bus),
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
    initialRouteHost: String? = null,
    routeNonce: Int = 0,
) {
    val context = LocalContext.current
    val devPrefs = remember(context) {
        context.getSharedPreferences(DEV_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var developerModeEnabled by remember(devPrefs) {
        mutableStateOf(devPrefs.getBoolean(panelVisibilityKey, BuildConfig.DEBUG))
    }
    var selectedTab by rememberSaveable { mutableStateOf(RootDestination.ACADEMIC) }
    var titleUnlockTaps by remember(selectedTab) { mutableIntStateOf(0) }
    var showDevSheet by remember { mutableStateOf(false) }
    var showAuthSheet by remember { mutableStateOf(false) }
    var hasLocalCampusScope by remember { mutableStateOf(false) }
    val authState by campusAuthViewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(initialRouteHost, routeNonce) {
        when (initialRouteHost?.lowercase()) {
            "academic", "schedule" -> selectedTab = RootDestination.ACADEMIC
            "portal" -> selectedTab = RootDestination.PORTAL
            "life", "water" -> selectedTab = RootDestination.LIFE
            "bus" -> selectedTab = RootDestination.BUS
        }
    }

    fun setPanelVisible(enabled: Boolean) {
        developerModeEnabled = enabled
        devPrefs.edit().putBoolean(panelVisibilityKey, enabled).apply()
        showDevSheet = enabled
    }

    if (titleUnlockTaps > 0) {
        LaunchedEffect(titleUnlockTaps) {
            delay(UNLOCK_TAP_TIMEOUT_MS)
            titleUnlockTaps = 0
        }
    }

    LaunchedEffect(Unit) {
        campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession)
    }

    LaunchedEffect(campusSessionClient) {
        var observed = false
        var previousScope: String? = null
        try {
            withContext(Dispatchers.Default) { campusSessionClient.cacheScope }.collect { nextScope ->
                hasLocalCampusScope = nextScope != null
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
                                if (next >= UNLOCK_TAPS) {
                                    titleUnlockTaps = 0
                                    setPanelVisible(true)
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
                                contentDescription = stringResource(
                                    if (BuildConfig.DEBUG) R.string.cd_debug_panel else R.string.cd_diagnostics_panel,
                                ),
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
            RootDestination.ACADEMIC -> AcademicScreen(
                viewModel = academicViewModel,
                modifier = contentModifier,
                hasLocalCampusScope = hasLocalCampusScope,
                onOpenAuthSheet = { showAuthSheet = true },
            )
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
            onDismissRequest = { showDevSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            DeveloperPanel(
                developerModeEnabled = developerModeEnabled,
                onToggleDeveloperMode = ::setPanelVisible,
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
            ).Sheet()
        }
    }
}

// The debug and release source sets each supply their own Content. Preferences only control visibility.
internal class DeveloperPanel(
    val developerModeEnabled: Boolean,
    val onToggleDeveloperMode: (Boolean) -> Unit,
    val diagnosticLogStore: DiagnosticLogStore,
    val remoteConfigStore: RemoteConfigStore,
    val campusAuthViewModel: CampusAuthViewModel,
    val academicViewModel: AcademicViewModel,
    val portalViewModel: PortalViewModel,
    val pangguaiViewModel: PangguaiViewModel,
    val quzhiViewModel: QuzhiViewModel,
    val busViewModel: BusViewModel,
    val onOpenAuthSheet: () -> Unit,
) {
    @Composable
    fun Sheet() {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Content()
        }
    }
}

@Composable
internal fun PanelVisibilitySwitch(visible: Boolean, onChange: (Boolean) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = visible, role = Role.Switch, onValueChange = onChange)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = if (BuildConfig.DEBUG) "显示开发者模式入口" else "显示诊断入口",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "关闭后，连续点击页面标题 $UNLOCK_TAPS 次可重新打开。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = visible, onCheckedChange = null)
        }
    }
}

@Composable
internal fun CheckSessionButton(campusAuthViewModel: CampusAuthViewModel) {
    FilledTonalButton(
        onClick = { campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
        shape = UjsRadius.capsuleShape,
        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Text("校验校内会话")
    }
}

@Composable
internal fun DiagnosticLogs(diagnosticLogStore: DiagnosticLogStore) {
    val context = LocalContext.current
    val logEntries by diagnosticLogStore.entries.collectAsStateWithLifecycle()
    var clipboardFeedback by remember { mutableStateOf<String?>(null) }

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
            text = "仅复制脱敏运行日志，不包含上方的校园会话诊断。",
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
                text = "暂无运行日志。校验会话或使用校园服务后，日志会显示在这里。",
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

@Composable
internal fun CampusSessionDiagnosticsCard(campusAuthViewModel: CampusAuthViewModel) {
    val diagnostics by campusAuthViewModel.sessionDiagnostics.collectAsStateWithLifecycle()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text("校园会话诊断", style = MaterialTheme.typography.titleSmall)
            when (val state = diagnostics) {
                CampusSessionDiagnosticsUiState.Loading -> Text(
                    text = "正在读取本地诊断记录…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CampusSessionDiagnosticsUiState.Empty -> Row(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_person),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text(
                        text = "暂无校园会话记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                CampusSessionDiagnosticsUiState.Error -> Text(
                    text = "无法读取本地诊断记录，请稍后重新打开面板。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                is CampusSessionDiagnosticsUiState.Content -> {
                    SessionDiagnosticRow("会话状态", state.statusText)
                    SessionDiagnosticRow("最近统一认证成功", formatSessionTimestamp(state.lastVerifiedAtMillis))
                    SessionDiagnosticRow("上次服务端更新认证 Cookie", formatSessionTimestamp(state.lastCookieUpdateAtMillis))
                    SessionDiagnosticRow("本地凭据剩余时间", state.localLifetimeText)
                    SessionDiagnosticRow("最近失败", state.lastFailureText.ifBlank { "无记录" })
                    if (state.lastFailureText.isNotBlank() || state.lastFailureAtMillis != 0L) {
                        SessionDiagnosticRow("失败时间", formatSessionTimestamp(state.lastFailureAtMillis))
                    }
                    Text(
                        text = "Cookie 更新时间不含本地导入。本地凭据剩余时间不代表服务端有效期。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionDiagnosticRow(label: String, value: String) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = UjsSpacing.sm),
        )
        Text(value, style = MaterialTheme.typography.bodySmall.tabularNumbers())
    }
}

private fun formatSessionTimestamp(epochMillis: Long): String {
    if (epochMillis == 0L) return "无记录"
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(epochMillis))
}

private fun formatLogTimestamp(epochMillis: Long): String = runCatching {
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(epochMillis))
}.getOrDefault("--:--:--")

internal fun copyPlainText(context: Context, label: String, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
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
