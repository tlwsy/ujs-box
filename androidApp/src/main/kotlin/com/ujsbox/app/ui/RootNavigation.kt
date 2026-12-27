package com.ujsbox.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.ujsbox.app.R
import com.ujsbox.app.ui.card.CardLaunchGuardViewModel
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.feedback.FeedbackUiEvent
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.CampusService
import com.ujsbox.feature.portal.PortalUiEvent
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.BathUiEvent
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel

internal enum class ServicePage(val titleRes: Int, val key: String? = null) {
    MAIL(R.string.service_mail, "mail"),
    VOLUNTEER(R.string.service_volunteer, "volunteer"),
    WATER(R.string.service_water, "water"),
    BATH(R.string.service_bath, "bath"),
    LAUNDRY(R.string.service_laundry, "laundry"),
    PARCEL(R.string.service_parcel, "parcel"),
    CARD(R.string.service_card, "card"),
    BUS(R.string.tab_bus, "bus"),
    STUDY(R.string.service_study, "study"),
    FEEDBACK(R.string.service_feedback, "feedback"),
    PORTAL(R.string.tab_portal),
    WEB(R.string.tab_portal);

    companion object {
        fun fromKey(key: String): ServicePage? = entries.firstOrNull { it.key == key }
    }
}

internal data class RootRoute(val tab: RootTab, val page: ServicePage? = null)

internal fun resolveRootRoute(host: String, tabs: List<RootTab> = rootTabs): RootRoute? {
    tabs.firstOrNull { it.id == host || host in it.aliases }?.let { return RootRoute(it) }
    val page = ServicePage.fromKey(if (host == "life") "water" else host) ?: return null
    val targetTabId = if (page == ServicePage.FEEDBACK) ME_TAB_ID else SERVICES_TAB_ID
    return tabs.firstOrNull { it.id == targetTabId }?.let { RootRoute(it, page) }
        ?: tabs.firstOrNull { it.id == SERVICES_TAB_ID }?.let { RootRoute(it, page) }
}

internal class RootNavigation(
    private val models: RootModels,
    selectedId: String = rootTabs.first().id,
    page: ServicePage? = null,
) {
    var selectedId by mutableStateOf(selectedId)
    var page by mutableStateOf(page)
    var requestedScanner by mutableStateOf<ServicePage?>(null)
        private set
    var showUnifiedScanner by mutableStateOf(false)
        private set
    var pendingLoginPromptPage by mutableStateOf<ServicePage?>(null)
        private set

    fun openUnifiedScanner() {
        showUnifiedScanner = true
    }

    fun dismissUnifiedScanner() {
        showUnifiedScanner = false
    }

    fun openServiceFromScan(
        target: ServicePage,
        needsLoginPrompt: Boolean,
        canViewRecords: Boolean,
    ) {
        closePage(canViewRecords)
        pendingLoginPromptPage = target.takeIf { needsLoginPrompt }
        page = target
    }

    fun consumeLoginPrompt() {
        pendingLoginPromptPage = null
    }

    fun scan(target: ServicePage) {
        requestedScanner = target
        page = target
    }

    fun consumeScan() {
        requestedScanner = null
    }

    fun openNative(key: String) {
        page = ServicePage.fromKey(key)
    }

    fun clearServiceSearch() {
        models.viewModel<CampusHubViewModel>().search("")
    }

    fun openRoute(route: RootRoute, canViewRecords: Boolean) {
        closePage(canViewRecords)
        selectedId = route.tab.id
        if (route.page == null) route.tab.onDeepLink(this)
        page = route.page
    }

    fun openAcademic(tab: AcademicTab) {
        val academic = models.viewModel<AcademicViewModel>()
        academic.onEvent(AcademicUiEvent.SelectTab(tab))
        if (tab == AcademicTab.TIMETABLE) academic.onEvent(AcademicUiEvent.JumpToToday)
        selectedId = ACADEMIC_TAB_ID
    }

    fun closePage(canViewRecords: Boolean) {
        requestedScanner = null
        showUnifiedScanner = false
        pendingLoginPromptPage = null
        if (page == ServicePage.WEB || page == ServicePage.PORTAL) {
            models.viewModel<PortalViewModel>().onEvent(PortalUiEvent.DismissLaunchPlan)
        }
        if (page == ServicePage.MAIL) {
            val mail = models.viewModel<MailViewModel>()
            mail.discardDraft()
            mail.closeMessage()
        }
        if (page == ServicePage.VOLUNTEER && canViewRecords) {
            models.viewModel<VolunteerViewModel>().selectActivity("")
        }
        if (page == ServicePage.BATH) {
            models.viewModel<BathViewModel>().onEvent(BathUiEvent.CancelDryerCode)
        }
        if (page == ServicePage.FEEDBACK) {
            models.viewModel<FeedbackViewModel>().onEvent(FeedbackUiEvent.CloseDetail)
        }
        if (page == ServicePage.CARD) {
            val card = models.viewModel<CardViewModel>()
            val cardLaunchGuard = models.viewModel<CardLaunchGuardViewModel>()
            card.onEvent(CardUiEvent.ClosePaymentCode)
            // Always cancel any in-flight StartWebAuth job, even before webAuthPlan is emitted.
            card.webAuthPlan.value?.let { cardLaunchGuard.markAuthPlanSettled(it) }
            card.onEvent(CardUiEvent.CancelWebAuth)
            card.rechargeLaunchPlan.value?.let { activePlan ->
                val (didSettle, capturedOrderId) = cardLaunchGuard.settleRecharge(activePlan)
                if (didSettle) {
                    card.onEvent(CardUiEvent.OnRechargeReturned(activePlan.kind, capturedOrderId))
                }
            }
        }
        page = null
    }

    fun navigateUp(canViewRecords: Boolean) {
        if (page == ServicePage.FEEDBACK) {
            val feedback = models.viewModel<FeedbackViewModel>()
            if (feedback.detailState.value != null) {
                feedback.onEvent(FeedbackUiEvent.CloseDetail)
                return
            }
        }
        if (page == ServicePage.MAIL) {
            val mail = models.viewModel<MailViewModel>()
            val inbox = mail.state.value
            if (inbox.detail != null || inbox.detailLoading) {
                mail.closeMessage()
                return
            }
        }
        closePage(canViewRecords)
    }

    fun openPortalService(serviceId: String) {
        models.viewModel<PortalViewModel>().onEvent(PortalUiEvent.OpenService(serviceId))
        page = ServicePage.WEB
    }

    fun openService(service: CampusService) {
        if (service.web) {
            // Only the registry supplies portal IDs. Never forward an external URI into the WebView.
            openPortalService(service.key)
        } else {
            page = ServicePage.fromKey(service.key)
        }
    }

    companion object {
        // Scanner requests are one-shot user actions. Restoring a page never opens the camera.
        fun saver(models: RootModels) = listSaver<RootNavigation, String>(
            save = { listOf(it.selectedId, it.page?.name.orEmpty()) },
            restore = { (tabId, pageName) ->
                RootNavigation(models, tabId, ServicePage.entries.firstOrNull { it.name == pageName })
            },
        )
    }
}
