package com.ujsbox.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.ViewModel
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.ui.academic.timetable.AcademicScreen
import com.ujsbox.app.ui.dashboard.TodayDashboardScreen
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthViewModel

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
    private val models: RootModels,
    val access: CampusAccess,
    val navigation: RootNavigation,
    val onLogin: () -> Unit,
    val onDiagnostics: (() -> Unit)?,
) {
    fun <T : ViewModel> get(modelClass: Class<T>): T = models.get(modelClass)

    inline fun <reified T : ViewModel> viewModel(): T = get(T::class.java)
}

// One registration supplies the navigation item, URL aliases, actions and screen dependencies.
internal val rootTabs = listOf(
    RootTab(
        "today", R.string.tab_today, R.drawable.ic_dashboard,
        actions = { navigation -> UnifiedScanAction(navigation::openUnifiedScanner) },
    ) {
        val campusAuthViewModel = viewModel<CampusAuthViewModel>()
        TodayDashboardScreen(
            hub = viewModel<CampusHubViewModel>(),
            signedIn = access.signedIn,
            offline = access.offline,
            academic = viewModel<AcademicViewModel>(),
            study = viewModel<EmptyClassroomViewModel>(),
            volunteer = viewModel<VolunteerViewModel>(),
            mail = viewModel<MailViewModel>(),
            water = viewModel<QuzhiViewModel>(),
            bath = viewModel<BathViewModel>(),
            laundry = viewModel<PangguaiViewModel>(),
            bus = viewModel<BusViewModel>(),
            parcel = viewModel<ParcelViewModel>(),
            card = viewModel<CardViewModel>(),
            onLogin = onLogin,
            onReconnect = { campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
            onAcademic = { navigation.openAcademic(AcademicTab.TIMETABLE) },
            onOpen = navigation::openService,
            onNative = navigation::openNative,
        )
    },
    RootTab(
        ACADEMIC_TAB_ID, R.string.tab_academic, R.drawable.ic_calendar_today,
        aliases = setOf("schedule"),
        onDeepLink = { it.openAcademic(AcademicTab.TIMETABLE) },
    ) {
        AcademicScreen(
            viewModel = viewModel<AcademicViewModel>(),
            hasLocalCampusScope = access.hasLocalCampusScope,
            onOpenAuthSheet = onLogin,
            onOpenEvaluationPortal = { navigation.openPortalService("jwxt") },
        )
    },
    RootTab(
        SERVICES_TAB_ID, R.string.tab_services, R.drawable.ic_apps,
        aliases = setOf("portal"),
        onDeepLink = { it.clearServiceSearch() },
        actions = { navigation -> UnifiedScanAction(navigation::openUnifiedScanner) },
    ) {
        ServicesHubScreen(
            hub = viewModel<CampusHubViewModel>(),
            badges = serviceBadges(
                access.canViewRecords, viewModel<VolunteerViewModel>(), viewModel<MailViewModel>(),
                viewModel<QuzhiViewModel>(), viewModel<PangguaiViewModel>(),
                viewModel<EmptyClassroomViewModel>(), viewModel<ParcelViewModel>(), viewModel<CardViewModel>(),
                viewModel<BathViewModel>(),
            ),
            onOpen = navigation::openService,
            onPortal = { navigation.page = ServicePage.PORTAL },
        )
    },
    RootTab(ME_TAB_ID, R.string.tab_me, R.drawable.ic_person, showAccount = false) {
        MeScreen(
            hub = viewModel<CampusHubViewModel>(),
            auth = access.authState,
            signedIn = access.signedIn,
            offline = access.offline,
            academic = viewModel<AcademicViewModel>(),
            volunteer = viewModel<VolunteerViewModel>(),
            mail = viewModel<MailViewModel>(),
            water = viewModel<QuzhiViewModel>(),
            laundry = viewModel<PangguaiViewModel>(),
            feedback = viewModel<FeedbackViewModel>(),
            onLogin = onLogin,
            onGrades = { navigation.openAcademic(AcademicTab.GRADES) },
            onNative = navigation::openNative,
            onDiagnostics = onDiagnostics,
        )
    },
)

@Composable
private fun UnifiedScanAction(onOpenScanner: () -> Unit) {
    IconButton(onClick = onOpenScanner, modifier = Modifier.size(UjsTouchTarget.minimum)) {
        Icon(painterResource(R.drawable.ic_qr_code_scanner), "扫一扫")
    }
}
