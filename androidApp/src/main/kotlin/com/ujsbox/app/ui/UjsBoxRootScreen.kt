package com.ujsbox.app.ui

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.AndroidCrashReporter
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.ui.scan.UnifiedScanPresentation
import com.ujsbox.app.ui.scan.UnifiedScanTimetableSheet
import com.ujsbox.app.ui.scan.UnifiedScanUnknownSheet
import com.ujsbox.app.ui.scan.dispatchUnifiedScan
import com.ujsbox.core.common.CrashReport
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.feedback.FeedbackUiEvent
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.shared.AppDataWipeResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal data class AcademicDeepLinkTarget(
    val tab: AcademicTab = AcademicTab.TIMETABLE,
    val highlightKey: String? = null,
    val focusHighlight: Boolean = false,
    val openReauth: Boolean = false,
)

internal data class CardDeepLinkTarget(
    val section: com.ujsbox.feature.card.CardSection? = null,
    val openPaymentCode: Boolean = false,
)

private const val DEV_PREFS_NAME = "ujs_dev_prefs"
// Only Debug inherits the old developer switch. An upgrade must not opt Release into diagnostics.
private val panelVisibilityKey = if (BuildConfig.DEBUG) "developer_mode_enabled" else "diagnostics_entry_enabled"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UjsBoxRootScreen(
    models: RootModels,
    crashReporter: AndroidCrashReporter? = null,
    initialRouteHost: String? = null,
    academicDeepLink: AcademicDeepLinkTarget? = null,
    feedbackDeepLinkId: String? = null,
    cardDeepLink: CardDeepLinkTarget? = null,
    routeNonce: Int = 0,
    tabs: List<RootTab> = rootTabs,
    dynamicColorEnabled: Boolean = true,
    onSetDynamicColor: (Boolean) -> Unit = {},
    onWipeAllData: suspend () -> AppDataWipeResult = { models.wipeAllLocalData() },
    postWipeWarning: String? = null,
    onDismissPostWipeWarning: () -> Unit = {},
) {
    val context = LocalContext.current
    val devPrefs = remember(context) {
        context.getSharedPreferences(DEV_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var developerModeEnabled by remember(devPrefs) {
        mutableStateOf(devPrefs.getBoolean(panelVisibilityKey, BuildConfig.DEBUG))
    }
    val tabState = rememberSaveableStateHolder()
    val navigation = rememberSaveable(models, saver = RootNavigation.saver(models)) {
        RootNavigation(models, tabs.first().id)
    }
    val selectedTab = tabs.firstOrNull { it.id == navigation.selectedId } ?: tabs.first()
    val campusAuthViewModel = models.viewModel<CampusAuthViewModel>()
    val access = observeCampusAccess(campusAuthViewModel, models.campusSessionClient)
    var showDevSheet by remember { mutableStateOf(false) }
    var showAuthSheet by remember { mutableStateOf(false) }
    var promptDismissedForSession by remember { mutableStateOf(false) }
    var lastAutoOpenedChallengeKey by remember { mutableStateOf<String?>(null) }
    var inspectedCrash by remember { mutableStateOf<CrashReport?>(null) }
    var scanPresentation by remember { mutableStateOf<UnifiedScanPresentation?>(null) }
    var pendingTimetableImport by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val pendingCrash = crashReporter?.unacknowledgedCrash?.collectAsStateWithLifecycle()?.value
    val updateState by models.appUpdateViewModel.state.collectAsStateWithLifecycle()
    val onLogin = { showAuthSheet = true }
    val onTriggerAutoLogin: () -> Unit = {
        lastAutoOpenedChallengeKey = null
        if (interactiveChallengeKey(access.authState) != null) {
            lastAutoOpenedChallengeKey = interactiveChallengeKey(access.authState)
            showAuthSheet = true
        } else {
            campusAuthViewModel.onEvent(CampusAuthUiEvent.TriggerAutoLogin)
        }
    }

    LaunchedEffect(access.autoLogin.shouldPromptSetup) {
        if (!access.autoLogin.shouldPromptSetup) {
            promptDismissedForSession = false
        }
    }

    val hasCrashModal = crashReporter != null && (pendingCrash != null || inspectedCrash != null)
    val pendingCredentialSave = if (!hasCrashModal && postWipeWarning == null) {
        resolvePendingCredentialSave(access.authState, access.autoLogin)
    } else {
        null
    }
    val showAutoLoginPrompt = !hasCrashModal &&
        postWipeWarning == null &&
        pendingCredentialSave == null &&
        !promptDismissedForSession &&
        shouldPresentAutoLoginPrompt(access.authState, access.autoLogin)

    val challengeKey = interactiveChallengeKey(access.authState)
    LaunchedEffect(challengeKey, showAutoLoginPrompt, pendingCredentialSave) {
        if (challengeKey == null) {
            lastAutoOpenedChallengeKey = null
        } else if (!showAutoLoginPrompt && pendingCredentialSave == null && challengeKey != lastAutoOpenedChallengeKey) {
            lastAutoOpenedChallengeKey = challengeKey
            showAuthSheet = true
        }
    }

    LaunchedEffect(pendingTimetableImport) {
        val (shareCode, nicknameOverride) = pendingTimetableImport ?: return@LaunchedEffect
        val academicVm = models.viewModel<AcademicViewModel>()
        withTimeoutOrNull(4_000L) {
            academicVm.state.first { it !is AcademicUiState.Loading }
        }
        academicVm.onEvent(
            AcademicUiEvent.ImportFriendTimetable(
                shareCode = shareCode,
                nicknameOverride = nicknameOverride,
            )
        )
        pendingTimetableImport = null
    }

    fun setPanelVisible(enabled: Boolean) {
        developerModeEnabled = enabled
        devPrefs.edit { putBoolean(panelVisibilityKey, enabled) }
        showDevSheet = enabled
    }

    LaunchedEffect(initialRouteHost, academicDeepLink, feedbackDeepLinkId, cardDeepLink, routeNonce) {
        if (initialRouteHost == "scan") {
            showDevSheet = false
            showAuthSheet = false
            scanPresentation = null
            navigation.openUnifiedScanner()
            return@LaunchedEffect
        }
        val route = initialRouteHost?.let { resolveRootRoute(it, tabs) } ?: return@LaunchedEffect
        navigation.openRoute(route, access.canViewRecords)
        showDevSheet = false
        if (route.page == ServicePage.FEEDBACK) {
            showAuthSheet = false
            val feedbackVm = models.viewModel<FeedbackViewModel>()
            val targetId = feedbackDeepLinkId
            if (!targetId.isNullOrBlank()) {
                feedbackVm.onEvent(FeedbackUiEvent.OpenDetail(targetId))
            } else {
                feedbackVm.onEvent(FeedbackUiEvent.CloseDetail)
            }
        } else if (route.page == ServicePage.CARD && cardDeepLink != null) {
            val cardVm = models.viewModel<com.ujsbox.feature.card.CardViewModel>()
            cardDeepLink.section?.let { cardVm.onEvent(com.ujsbox.feature.card.CardUiEvent.SelectSection(it)) }
            if (cardDeepLink.openPaymentCode) {
                navigation.openCardPaymentCode(access.canViewRecords)
            }
            showAuthSheet = false
        } else if (route.tab.id == ACADEMIC_TAB_ID && academicDeepLink != null) {
            navigation.openAcademic(academicDeepLink.tab, access.canViewRecords)
            showAuthSheet = academicDeepLink.openReauth
            if (academicDeepLink.tab == AcademicTab.GRADES && academicDeepLink.focusHighlight) {
                val academicVm = models.viewModel<AcademicViewModel>()
                val readyState = withTimeoutOrNull(4_000L) {
                    academicVm.state.first { s ->
                        (s as? AcademicUiState.Content)?.gradesState?.gradeWatch?.ready == true
                    }
                }
                if (readyState != null) {
                    academicVm.onEvent(AcademicUiEvent.FocusHighlightedGrade(academicDeepLink.highlightKey))
                }
            }
        } else {
            showAuthSheet = false
        }
    }

    RootScaffold(
        tabs = tabs,
        selectedTab = selectedTab,
        navigation = navigation,
        access = access,
        developerModeEnabled = developerModeEnabled,
        onUnlock = { setPanelVisible(true) },
        onLogin = onLogin,
        hasUpdateBadge = updateState.hasUnreadUpdateBadge,
    ) {
        val page = navigation.page
        if (page != null) {
            ServiceDestination(page, models, navigation, access, onLogin)
        } else {
            tabState.SaveableStateProvider(selectedTab.id) {
                val scope = RootTabScope(
                    models = models,
                    access = access,
                    navigation = navigation,
                    onLogin = onLogin,
                    onTriggerAutoLogin = onTriggerAutoLogin,
                    onDiagnostics = if (developerModeEnabled) ({ showDevSheet = true }) else null,
                    dynamicColorEnabled = dynamicColorEnabled,
                    onSetDynamicColor = onSetDynamicColor,
                    onClearCaches = {
                        models.clearNonEssentialCaches()
                        context.getSharedPreferences(
                            "${com.ujsbox.core.storage.StorageNamespace.BUS.name}.maplibre",
                            Context.MODE_PRIVATE,
                        ).edit { clear() }
                    },
                    onWipeAllData = onWipeAllData,
                )
                selectedTab.content(scope)
            }
        }
    }

    if (navigation.showUnifiedScanner) {
        QrScannerDialog(
            title = "扫一扫",
            onScanned = { rawContent ->
                dispatchUnifiedScan(
                    rawContent = rawContent,
                    context = context,
                    models = models,
                    navigation = navigation,
                    canViewRecords = access.canViewRecords,
                    onPresent = { scanPresentation = it },
                )
            },
            onDismiss = navigation::dismissUnifiedScanner,
        )
    }

    when (val presentation = scanPresentation) {
        is UnifiedScanPresentation.UnknownResult -> UnifiedScanUnknownSheet(
            route = presentation.route,
            onRescan = {
                scanPresentation = null
                navigation.openUnifiedScanner()
            },
            onDismiss = { scanPresentation = null },
        )
        is UnifiedScanPresentation.TimetableImport -> UnifiedScanTimetableSheet(
            route = presentation.route,
            requiresLogin = !access.hasLocalCampusScope,
            onLogin = {
                scanPresentation = null
                showAuthSheet = true
            },
            onImport = { nicknameOverride ->
                scanPresentation = null
                navigation.openAcademic(AcademicTab.TIMETABLE, access.canViewRecords)
                pendingTimetableImport = presentation.route.rawContent to nicknameOverride
            },
            onDismiss = { scanPresentation = null },
        )
        null -> Unit
    }

    if (showAuthSheet) {
        DisposableEffect(campusAuthViewModel) {
            onDispose { campusAuthViewModel.clearPendingLoginRetry() }
        }
        ModalBottomSheet(
            onDismissRequest = { showAuthSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            CampusAuthSheet(
                viewModel = campusAuthViewModel,
                campusSessionClient = models.campusSessionClient,
                diagnostics = models.diagnosticLogStore,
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
                models = models,
                onOpenAuthSheet = {
                    showDevSheet = false
                    showAuthSheet = true
                },
                crashReporter = crashReporter,
            ).Sheet()
        }
    }

    if (crashReporter != null && pendingCrash != null && inspectedCrash == null) {
        AlertDialog(
            onDismissRequest = { crashReporter.acknowledge(pendingCrash.id) },
            title = { Text("上次运行发生异常退出") },
            text = {
                Text("已捕获脱敏崩溃信息（${pendingCrash.title}），不含学号、密码、Cookie 或支付串。可查看详情或直接提交 GitHub Issue 协助排查。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        crashReporter.acknowledge(pendingCrash.id)
                        openCrashIssueUrl(context, crashReporter.githubIssueUrl(pendingCrash))
                    },
                ) {
                    Text("提交 Issue")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        crashReporter.acknowledge(pendingCrash.id)
                        inspectedCrash = pendingCrash
                    },
                ) {
                    Text("查看详情")
                }
            },
        )
    }

    if (crashReporter != null && inspectedCrash != null) {
        CrashReportDetailDialog(
            report = inspectedCrash!!,
            crashReporter = crashReporter,
            onDismiss = { inspectedCrash = null },
        )
    }

    pendingCredentialSave?.let { pending ->
        key(pending.promptId) {
            CampusPendingCredentialSaveDialog(
                pending = pending,
                isBusy = access.autoLogin.isAutoLoggingIn,
                onConfirm = { promptId, enableAutoLogin ->
                    campusAuthViewModel.onEvent(
                        CampusAuthUiEvent.ConfirmPendingAutoLoginSave(
                            promptId = promptId,
                            enableAutoLogin = enableAutoLogin,
                        ),
                    )
                },
                onDiscard = { promptId ->
                    campusAuthViewModel.onEvent(
                        CampusAuthUiEvent.DiscardPendingAutoLoginSave(promptId = promptId),
                    )
                },
            )
        }
    }

    if (showAutoLoginPrompt) {
        CampusAutoLoginPromptDialog(
            prefillStudentId = resolvePrefillStudentId(access.authState),
            isAuthenticated = access.authState is CampusAuthUiState.Authenticated,
            isBusy = access.autoLogin.isAutoLoggingIn,
            authError = (access.authState as? CampusAuthUiState.Error)?.error,
            onSaveCredentials = { studentId, password, enableAutoLogin, triggerLoginIfNeeded ->
                campusAuthViewModel.onEvent(
                    CampusAuthUiEvent.SaveAutoLoginCredentials(
                        studentId = studentId,
                        password = password,
                        enableAutoLogin = enableAutoLogin,
                        triggerLoginIfNeeded = triggerLoginIfNeeded,
                    ),
                )
            },
            onDismissPrompt = {
                promptDismissedForSession = true
                campusAuthViewModel.onEvent(CampusAuthUiEvent.DismissAutoLoginPrompt)
            },
        )
    }

    if (postWipeWarning != null) {
        AlertDialog(
            onDismissRequest = onDismissPostWipeWarning,
            shape = UjsRadius.cardShape,
            title = { Text("部分网页缓存未完全确认清理") },
            text = { Text(postWipeWarning) },
            confirmButton = {
                TextButton(onClick = onDismissPostWipeWarning) {
                    Text("知道了")
                }
            },
        )
    }
}
