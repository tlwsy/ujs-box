package com.ujsbox.app.ui

import android.content.Context
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.schoolauth.CampusAuthViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal data class AcademicDeepLinkTarget(
    val tab: AcademicTab = AcademicTab.TIMETABLE,
    val highlightKey: String? = null,
    val focusHighlight: Boolean = false,
    val openReauth: Boolean = false,
)

private const val DEV_PREFS_NAME = "ujs_dev_prefs"
// Only Debug inherits the old developer switch. An upgrade must not opt Release into diagnostics.
private val panelVisibilityKey = if (BuildConfig.DEBUG) "developer_mode_enabled" else "diagnostics_entry_enabled"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UjsBoxRootScreen(
    models: RootModels,
    initialRouteHost: String? = null,
    academicDeepLink: AcademicDeepLinkTarget? = null,
    routeNonce: Int = 0,
    tabs: List<RootTab> = rootTabs,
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
    val onLogin = { showAuthSheet = true }

    fun setPanelVisible(enabled: Boolean) {
        developerModeEnabled = enabled
        devPrefs.edit().putBoolean(panelVisibilityKey, enabled).apply()
        showDevSheet = enabled
    }

    LaunchedEffect(initialRouteHost, academicDeepLink, routeNonce) {
        val route = initialRouteHost?.let { resolveRootRoute(it, tabs) } ?: return@LaunchedEffect
        navigation.openRoute(route, access.canViewRecords)
        showDevSheet = false
        if (route.tab.id == ACADEMIC_TAB_ID && academicDeepLink != null) {
            navigation.openAcademic(academicDeepLink.tab)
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
    ) {
        val page = navigation.page
        if (page != null) {
            ServiceDestination(page, models, navigation, access, onLogin)
        } else {
            tabState.SaveableStateProvider(selectedTab.id) {
                val scope = RootTabScope(
                    models, access, navigation, onLogin,
                    onDiagnostics = if (developerModeEnabled) ({ showDevSheet = true }) else null,
                )
                selectedTab.content(scope)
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
                campusSessionClient = models.campusSessionClient,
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
            ).Sheet()
        }
    }
}
