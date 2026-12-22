package com.ujsbox.app.ui

import com.ujsbox.app.ui.academic.timetable.AcademicScreen

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DiagnosticLogLevel
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.CampusService
import com.ujsbox.feature.portal.PortalUiEvent
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel
import com.ujsbox.schoolauth.CampusAuthSessionState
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
    TODAY(R.string.tab_today, R.drawable.ic_dashboard),
    ACADEMIC(R.string.tab_academic, R.drawable.ic_calendar_today),
    SERVICES(R.string.tab_services, R.drawable.ic_apps),
    ME(R.string.tab_me, R.drawable.ic_person),
}

private enum class ServicePage(val titleRes: Int, val key: String? = null) {
    MAIL(R.string.service_mail, "mail"),
    VOLUNTEER(R.string.service_volunteer, "volunteer"),
    WATER(R.string.service_water, "water"),
    LAUNDRY(R.string.service_laundry, "laundry"),
    BUS(R.string.tab_bus, "bus"),
    PORTAL(R.string.tab_portal),
    WEB(R.string.tab_portal);

    companion object {
        fun fromKey(key: String): ServicePage? = entries.firstOrNull { it.key == key }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UjsBoxRootScreen(
    diagnosticLogStore: DiagnosticLogStore,
    remoteConfigStore: RemoteConfigStore,
    campusSessionClient: CampusSessionClient,
    campusAuthViewModel: CampusAuthViewModel,
    academicViewModel: AcademicViewModel,
    hubViewModel: CampusHubViewModel,
    mailViewModel: MailViewModel,
    volunteerViewModel: VolunteerViewModel,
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
    val tabState = rememberSaveableStateHolder()
    var selectedTab by rememberSaveable { mutableStateOf(RootDestination.TODAY) }
    var page by rememberSaveable { mutableStateOf<ServicePage?>(null) }
    // A scanner request is a one-shot user action, never a saved route or a deep link.
    var requestedScanner by remember { mutableStateOf<ServicePage?>(null) }
    var titleUnlockTaps by remember(selectedTab, page) { mutableIntStateOf(0) }
    var showDevSheet by remember { mutableStateOf(false) }
    var showAuthSheet by remember { mutableStateOf(false) }
    var hasLocalCampusScope by remember { mutableStateOf(false) }
    val authState by campusAuthViewModel.state.collectAsStateWithLifecycle()
    val session by campusSessionClient.sessionState.collectAsStateWithLifecycle()
    val offlineAccess by campusSessionClient.offlineAccess.collectAsStateWithLifecycle()
    val signedIn = hasLocalCampusScope && session == CampusAuthSessionState.Authenticated &&
        authState is CampusAuthUiState.Authenticated && !offlineAccess
    // A retained timetable profile alone does not authorize access to private campus records.
    val offline = offlineAccess && session != CampusAuthSessionState.Expired
    val canViewRecords = signedIn || offline

    fun openAcademic(tab: AcademicTab) {
        academicViewModel.onEvent(AcademicUiEvent.SelectTab(tab))
        if (tab == AcademicTab.TIMETABLE) academicViewModel.onEvent(AcademicUiEvent.JumpToToday)
        selectedTab = RootDestination.ACADEMIC
    }

    fun closePage() {
        requestedScanner = null
        if (page == ServicePage.WEB || page == ServicePage.PORTAL) {
            portalViewModel.onEvent(PortalUiEvent.DismissLaunchPlan)
        }
        if (page == ServicePage.MAIL) {
            mailViewModel.discardDraft()
            mailViewModel.closeMessage()
        }
        if (page == ServicePage.VOLUNTEER && canViewRecords) volunteerViewModel.selectActivity("")
        page = null
    }

    fun navigateUp() {
        val inbox = mailViewModel.state.value
        if (page == ServicePage.MAIL && (inbox.detail != null || inbox.detailLoading)) {
            mailViewModel.closeMessage()
        } else {
            closePage()
        }
    }

    fun openService(service: CampusService) {
        if (service.web) {
            // Only the registry supplies portal IDs. Never forward an external URI into the WebView.
            portalViewModel.onEvent(PortalUiEvent.OpenService(service.key))
            page = ServicePage.WEB
        } else {
            page = ServicePage.fromKey(service.key)
        }
    }

    LaunchedEffect(initialRouteHost, routeNonce) {
        val host = initialRouteHost ?: return@LaunchedEffect
        val target = ServicePage.fromKey(if (host == "life") "water" else host)
        val tab = when (host) {
            "today" -> RootDestination.TODAY
            "academic", "schedule" -> RootDestination.ACADEMIC
            "portal", "services" -> RootDestination.SERVICES
            "me" -> RootDestination.ME
            else -> if (target != null) RootDestination.SERVICES else return@LaunchedEffect
        }
        closePage()
        showAuthSheet = false
        showDevSheet = false
        if (host == "services" || host == "portal") hubViewModel.search("")
        if (tab == RootDestination.ACADEMIC) openAcademic(AcademicTab.TIMETABLE) else selectedTab = tab
        page = target
    }

    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = page != null) { events ->
        val startPage = page
        val animate = ValueAnimator.areAnimatorsEnabled()
        try {
            events.collect { event -> if (animate) backProgress = event.progress }
            if (page == startPage) navigateUp()
        } finally {
            backProgress = 0f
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
            hasLocalCampusScope = false
            clearAndroidCampusWebViewSession()
        }
    }

    Scaffold(
        modifier = Modifier.graphicsLayer {
            scaleX = 1f - 0.05f * backProgress
            scaleY = scaleX
        },
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            if (page != ServicePage.BUS) TopAppBar(
                navigationIcon = {
                    if (page != null) {
                        IconButton(onClick = ::navigateUp, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.cd_back))
                        }
                    }
                },
                title = {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = UjsTouchTarget.minimum, minHeight = UjsTouchTarget.minimum)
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
                        Text(stringResource(page?.titleRes ?: selectedTab.labelRes))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                actions = {
                    if (page == null && selectedTab == RootDestination.TODAY) {
                        TodayScanMenu { target ->
                            requestedScanner = target
                            page = target
                        }
                    }
                    if (page == ServicePage.WATER || page == ServicePage.LAUNDRY) {
                        val toLaundry = page == ServicePage.WATER
                        FilledTonalButton(
                            onClick = { page = if (toLaundry) ServicePage.LAUNDRY else ServicePage.WATER },
                            modifier = Modifier.padding(end = UjsSpacing.sm).defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Icon(painterResource(if (toLaundry) R.drawable.ic_local_laundry_service else R.drawable.ic_water_drop),
                                null, Modifier.size(UjsSpacing.xl))
                            Text(if (toLaundry) "洗衣" else "饮水", Modifier.padding(start = UjsSpacing.sm))
                        }
                    }
                    if ((page == null && selectedTab != RootDestination.ME) || page == ServicePage.PORTAL ||
                        page == ServicePage.WEB || (offline && (page == ServicePage.MAIL || page == ServicePage.VOLUNTEER))) {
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
                                    text = if (offline) "离线" else if (signedIn) "已连接" else authBadgeText(authState),
                                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (page == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                RootDestination.entries.forEach { destination ->
                    val label = stringResource(destination.labelRes)
                    NavigationBarItem(
                        selected = selectedTab == destination,
                        onClick = { selectedTab = destination },
                        icon = {
                            Icon(
                                painter = painterResource(destination.iconRes),
                                contentDescription = null,
                            )
                        },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            if (page == ServicePage.BUS) Modifier.fillMaxSize()
            else Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(),
        ) {
            when (val destination = page) {
                ServicePage.WATER -> QuzhiWaterPane(quzhiViewModel, requestedScanner == ServicePage.WATER) {
                    requestedScanner = null
                }
                ServicePage.LAUNDRY -> Column(Modifier.fillMaxSize()) {
                    WaterOrderNotice(quzhiViewModel) { page = ServicePage.WATER }
                    Box(Modifier.weight(1f)) {
                        PangguaiLaundryPane(pangguaiViewModel, requestedScanner == ServicePage.LAUNDRY) {
                            requestedScanner = null
                        }
                    }
                }
                ServicePage.BUS -> BusScreen(busViewModel, onBack = ::navigateUp)
                ServicePage.PORTAL, ServicePage.WEB -> PortalScreen(
                    viewModel = portalViewModel,
                    campusSessionClient = campusSessionClient,
                    onDismissService = if (destination == ServicePage.WEB) ::closePage else null,
                )
                ServicePage.MAIL, ServicePage.VOLUNTEER -> {
                    val login = { showAuthSheet = true }
                    if (!canViewRecords) {
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_person,
                            title = "登录江苏大学统一身份认证",
                            description = "登录后即可使用校园邮箱和志愿服务。",
                            actionLabel = "去登录",
                            onAction = login,
                        )
                    } else if (destination == ServicePage.MAIL) {
                        MailScreen(mailViewModel, login)
                    } else {
                        VolunteerScreen(volunteerViewModel, login)
                    }
                }
                null -> tabState.SaveableStateProvider(selectedTab.name) {
                    when (selectedTab) {
                        RootDestination.TODAY -> TodayDashboardScreen(
                            hub = hubViewModel,
                            signedIn = signedIn,
                            offline = offline,
                            academic = academicViewModel,
                            volunteer = volunteerViewModel,
                            mail = mailViewModel,
                            water = quzhiViewModel,
                            laundry = pangguaiViewModel,
                            bus = busViewModel,
                            onLogin = { showAuthSheet = true },
                            onReconnect = { campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
                            onAcademic = { openAcademic(AcademicTab.TIMETABLE) },
                            onOpen = ::openService,
                            onNative = { page = ServicePage.fromKey(it) },
                            onCustomize = { selectedTab = RootDestination.ME },
                        )
                        RootDestination.ACADEMIC -> AcademicScreen(
                            viewModel = academicViewModel,
                            hasLocalCampusScope = hasLocalCampusScope,
                            onOpenAuthSheet = { showAuthSheet = true },
                        )
                        RootDestination.SERVICES -> ServicesHubScreen(
                            hub = hubViewModel,
                            badges = serviceBadges(canViewRecords, volunteerViewModel, mailViewModel, quzhiViewModel, pangguaiViewModel),
                            onOpen = ::openService,
                            onPortal = { page = ServicePage.PORTAL },
                        )
                        RootDestination.ME -> MeScreen(
                            hub = hubViewModel,
                            auth = authState,
                            signedIn = signedIn,
                            offline = offline,
                            academic = academicViewModel,
                            volunteer = volunteerViewModel,
                            mail = mailViewModel,
                            water = quzhiViewModel,
                            laundry = pangguaiViewModel,
                            onLogin = { showAuthSheet = true },
                            onGrades = { openAcademic(AcademicTab.GRADES) },
                            onNative = { page = ServicePage.fromKey(it) },
                            onDiagnostics = if (developerModeEnabled) ({ showDevSheet = true }) else null,
                        )
                    }
                }
            }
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

@Composable
private fun TodayScanMenu(onSelect: (ServicePage) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(UjsTouchTarget.minimum)) {
            Icon(painterResource(R.drawable.ic_qr_code_scanner), "扫一扫")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("扫码绑定饮水机") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_water_drop), null) },
                onClick = { expanded = false; onSelect(ServicePage.WATER) },
            )
            DropdownMenuItem(
                text = { Text("扫码添加洗衣机") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_local_laundry_service), null) },
                onClick = { expanded = false; onSelect(ServicePage.LAUNDRY) },
            )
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
    is CampusAuthUiState.Authenticated -> "验证中"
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
