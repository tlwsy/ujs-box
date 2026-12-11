package com.ujsbox.app.ui

import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.annotation.DrawableRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusUiEvent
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    remoteConfigStore: RemoteConfigStore,
    campusSessionClient: CampusSessionClient,
    campusAuthViewModel: CampusAuthViewModel,
    academicViewModel: AcademicViewModel,
    portalViewModel: PortalViewModel,
    pangguaiViewModel: PangguaiViewModel,
    quzhiViewModel: QuzhiViewModel,
    busViewModel: BusViewModel,
) {
    var selectedTab by rememberSaveable { mutableStateOf(RootDestination.ACADEMIC) }
    var showDebugSheet by remember { mutableStateOf(false) }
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
                title = { Text(stringResource(selectedTab.labelRes)) },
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
                    if (BuildConfig.DEBUG) {
                        IconButton(
                            onClick = { showDebugSheet = true },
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

    if (BuildConfig.DEBUG && showDebugSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDebugSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            DebugStateSwitcherSheet(
                remoteConfigStore = remoteConfigStore,
                campusAuthViewModel = campusAuthViewModel,
                academicViewModel = academicViewModel,
                portalViewModel = portalViewModel,
                pangguaiViewModel = pangguaiViewModel,
                quzhiViewModel = quzhiViewModel,
                busViewModel = busViewModel,
                onOpenAuthSheet = {
                    showDebugSheet = false
                    showAuthSheet = true
                },
            )
        }
    }
}

@Composable
private fun DebugStateSwitcherSheet(
    remoteConfigStore: RemoteConfigStore,
    campusAuthViewModel: CampusAuthViewModel,
    academicViewModel: AcademicViewModel,
    portalViewModel: PortalViewModel,
    pangguaiViewModel: PangguaiViewModel,
    quzhiViewModel: QuzhiViewModel,
    busViewModel: BusViewModel,
    onOpenAuthSheet: () -> Unit,
) {
    val snapshot by remoteConfigStore.snapshot.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
    ) {
        Text(
            text = "Phase 3 调试状态验证面板",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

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
        PresetSection("实时公交 (Bus)", BusPreset.entries.map { it.name }) { name ->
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
