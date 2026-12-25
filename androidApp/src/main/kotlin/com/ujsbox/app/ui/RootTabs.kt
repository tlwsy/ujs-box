package com.ujsbox.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.ui.academic.timetable.AcademicScreen
import com.ujsbox.app.ui.dashboard.TodayDashboardScreen
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.schoolauth.CampusAuthUiEvent

// IDs also serve as canonical hosts and saved-state keys. Only cross-tab targets need constants.
internal const val ACADEMIC_TAB_ID = "academic"
internal const val SERVICES_TAB_ID = "services"
internal const val ME_TAB_ID = "me"

internal class RootTab(
    val id: String,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int,
    val aliases: Set<String> = emptySet(),
    val showAccount: Boolean = true,
    val onDeepLink: (RootNavigation) -> Unit = {},
    val actions: @Composable (RootNavigation) -> Unit = {},
    val content: @Composable RootTabScope.() -> Unit,
)

internal class RootTabScope(
    val models: RootModels,
    val access: CampusAccess,
    val navigation: RootNavigation,
    val onLogin: () -> Unit,
    val onDiagnostics: (() -> Unit)?,
)

// One registration supplies the navigation item, URL aliases, actions and screen dependencies.
internal val rootTabs = listOf(
    RootTab(
        "today", R.string.tab_today, R.drawable.ic_dashboard,
        actions = { navigation -> TodayScanMenu(navigation::scan) },
    ) {
        TodayDashboardScreen(
            hub = models.hubViewModel,
            signedIn = access.signedIn,
            offline = access.offline,
            academic = models.academicViewModel,
            study = models.emptyClassroomViewModel,
            volunteer = models.volunteerViewModel,
            mail = models.mailViewModel,
            water = models.quzhiViewModel,
            bath = models.bathViewModel,
            laundry = models.pangguaiViewModel,
            bus = models.busViewModel,
            parcel = models.parcelViewModel,
            card = models.cardViewModel,
            onLogin = onLogin,
            onReconnect = { models.campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
            onAcademic = { navigation.openAcademic(AcademicTab.TIMETABLE) },
            onOpen = navigation::openService,
            onNative = navigation::openNative,
            onCustomize = { navigation.selectedId = ME_TAB_ID },
        )
    },
    RootTab(
        ACADEMIC_TAB_ID, R.string.tab_academic, R.drawable.ic_calendar_today,
        aliases = setOf("schedule"),
        onDeepLink = { it.openAcademic(AcademicTab.TIMETABLE) },
    ) {
        AcademicScreen(
            viewModel = models.academicViewModel,
            hasLocalCampusScope = access.hasLocalCampusScope,
            onOpenAuthSheet = onLogin,
            onOpenEvaluationPortal = { navigation.openPortalService("jwxt") },
        )
    },
    RootTab(
        SERVICES_TAB_ID, R.string.tab_services, R.drawable.ic_apps,
        aliases = setOf("portal"),
        onDeepLink = { it.clearServiceSearch() },
    ) {
        ServicesHubScreen(
            hub = models.hubViewModel,
            badges = serviceBadges(
                access.canViewRecords, models.volunteerViewModel, models.mailViewModel,
                models.quzhiViewModel, models.pangguaiViewModel,
                models.emptyClassroomViewModel, models.parcelViewModel, models.cardViewModel,
                models.bathViewModel,
            ),
            onOpen = navigation::openService,
            onPortal = { navigation.page = ServicePage.PORTAL },
        )
    },
    RootTab(ME_TAB_ID, R.string.tab_me, R.drawable.ic_person, showAccount = false) {
        MeScreen(
            hub = models.hubViewModel,
            auth = access.authState,
            signedIn = access.signedIn,
            offline = access.offline,
            academic = models.academicViewModel,
            volunteer = models.volunteerViewModel,
            mail = models.mailViewModel,
            water = models.quzhiViewModel,
            laundry = models.pangguaiViewModel,
            onLogin = onLogin,
            onGrades = { navigation.openAcademic(AcademicTab.GRADES) },
            onNative = navigation::openNative,
            onDiagnostics = onDiagnostics,
        )
    },
)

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
