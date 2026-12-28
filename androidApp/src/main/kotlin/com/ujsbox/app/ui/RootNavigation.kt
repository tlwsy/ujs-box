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
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.feedback.FeedbackUiEvent
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.CampusActionTarget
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
        private set
    var requestedScanner by mutableStateOf<ServicePage?>(null)
        private set
    var showUnifiedScanner by mutableStateOf(false)
        private set
    var pendingLoginPromptPage by mutableStateOf<ServicePage?>(null)
        private set
    var pendingCardPaymentCode by mutableStateOf(false)
        private set

    fun openUnifiedScanner() {
        showUnifiedScanner = true
    }

    fun dismissUnifiedScanner() {
        showUnifiedScanner = false
    }

    fun openCardPaymentCode(canViewRecords: Boolean = false) {
        cleanupBeforeNavigating(targetPage = ServicePage.CARD, canViewRecords = canViewRecords)
        val card = models.viewModel<CardViewModel>()
        card.onEvent(CardUiEvent.SelectSection(CardSection.OVERVIEW))
        pendingCardPaymentCode = true
        page = ServicePage.CARD
    }

    fun consumeCardPaymentCode() {
        pendingCardPaymentCode = false
    }

    fun openQuickAction(target: CampusActionTarget, canViewRecords: Boolean) {
        when (target) {
            CampusActionTarget.SCAN -> openUnifiedScanner()
            CampusActionTarget.CARD_PAYMENT_CODE -> openCardPaymentCode(canViewRecords)
            CampusActionTarget.CARD_ELECTRICITY -> {
                cleanupBeforeNavigating(targetPage = ServicePage.CARD, canViewRecords = canViewRecords)
                val card = models.viewModel<CardViewModel>()
                card.onEvent(CardUiEvent.ClosePaymentCode)
                card.onEvent(CardUiEvent.SelectSection(CardSection.ELECTRICITY))
                page = ServicePage.CARD
            }
            CampusActionTarget.CARD_BILLS -> {
                cleanupBeforeNavigating(targetPage = ServicePage.CARD, canViewRecords = canViewRecords)
                val card = models.viewModel<CardViewModel>()
                card.onEvent(CardUiEvent.ClosePaymentCode)
                card.onEvent(CardUiEvent.SelectSection(CardSection.BILLS))
                page = ServicePage.CARD
            }
            CampusActionTarget.PARCEL_IDENTITY_CODE -> {
                cleanupBeforeNavigating(targetPage = ServicePage.PARCEL, canViewRecords = canViewRecords)
                models.viewModel<ParcelViewModel>().onEvent(ParcelUiEvent.SelectTab(ParcelTab.IDENTITY_CODE))
                page = ServicePage.PARCEL
            }
            CampusActionTarget.PARCEL_PICKUP_CODES -> {
                cleanupBeforeNavigating(targetPage = ServicePage.PARCEL, canViewRecords = canViewRecords)
                models.viewModel<ParcelViewModel>().onEvent(ParcelUiEvent.SelectTab(ParcelTab.PICKUP_CODES))
                page = ServicePage.PARCEL
            }
            CampusActionTarget.ACADEMIC_TIMETABLE -> openAcademic(AcademicTab.TIMETABLE, canViewRecords)
            CampusActionTarget.ACADEMIC_GRADES -> openAcademic(AcademicTab.GRADES, canViewRecords)
            CampusActionTarget.ACADEMIC_EXAMS -> openAcademic(AcademicTab.EXAMS, canViewRecords)
            CampusActionTarget.WATER_CONTROL -> openNative("water", canViewRecords)
            CampusActionTarget.BATH_CODE -> openNative("bath", canViewRecords)
            CampusActionTarget.LAUNDRY_REMINDER -> openNative("laundry", canViewRecords)
            CampusActionTarget.STUDY_CLASSROOM -> openNative("study", canViewRecords)
            CampusActionTarget.BUS_MAP -> openNative("bus", canViewRecords)
            CampusActionTarget.MAIL_INBOX -> openNative("mail", canViewRecords)
            CampusActionTarget.VOLUNTEER_HOURS -> openNative("volunteer", canViewRecords)
            CampusActionTarget.ACCOUNT_CENTER, CampusActionTarget.SETTINGS -> {
                closePage(canViewRecords)
                selectedId = ME_TAB_ID
            }
        }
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

    fun scan(target: ServicePage, canViewRecords: Boolean = false) {
        cleanupBeforeNavigating(targetPage = target, canViewRecords = canViewRecords)
        requestedScanner = target
        page = target
    }

    fun consumeScan() {
        requestedScanner = null
    }

    fun openNative(key: String, canViewRecords: Boolean = false) {
        val target = ServicePage.fromKey(key)
        cleanupBeforeNavigating(targetPage = target, canViewRecords = canViewRecords)
        page = target
    }

    fun openPortal(canViewRecords: Boolean = false) {
        cleanupBeforeNavigating(targetPage = ServicePage.PORTAL, canViewRecords = canViewRecords)
        page = ServicePage.PORTAL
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

    fun openAcademic(tab: AcademicTab, canViewRecords: Boolean = false) {
        closePage(canViewRecords)
        val academic = models.viewModel<AcademicViewModel>()
        academic.onEvent(AcademicUiEvent.SelectTab(tab))
        if (tab == AcademicTab.TIMETABLE) academic.onEvent(AcademicUiEvent.JumpToToday)
        selectedId = ACADEMIC_TAB_ID
    }

    private fun cleanupBeforeNavigating(targetPage: ServicePage?, canViewRecords: Boolean) {
        requestedScanner = null
        showUnifiedScanner = false
        pendingLoginPromptPage = null
        pendingCardPaymentCode = false
        val previous = page
        if ((previous == ServicePage.WEB || previous == ServicePage.PORTAL) &&
            targetPage != ServicePage.WEB && targetPage != ServicePage.PORTAL
        ) {
            models.viewModel<PortalViewModel>().onEvent(PortalUiEvent.DismissLaunchPlan)
        }
        if (previous == ServicePage.MAIL && targetPage != ServicePage.MAIL) {
            val mail = models.viewModel<MailViewModel>()
            mail.discardDraft()
            mail.closeMessage()
        }
        if (previous == ServicePage.VOLUNTEER && targetPage != ServicePage.VOLUNTEER && canViewRecords) {
            models.viewModel<VolunteerViewModel>().selectActivity("")
        }
        if (previous == ServicePage.BATH && targetPage != ServicePage.BATH) {
            models.viewModel<BathViewModel>().onEvent(BathUiEvent.CancelDryerCode)
        }
        if (previous == ServicePage.FEEDBACK && targetPage != ServicePage.FEEDBACK) {
            models.viewModel<FeedbackViewModel>().onEvent(FeedbackUiEvent.CloseDetail)
        }
        if (previous == ServicePage.CARD && targetPage != ServicePage.CARD) {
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
    }

    fun closePage(canViewRecords: Boolean) {
        cleanupBeforeNavigating(targetPage = null, canViewRecords = canViewRecords)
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

    fun openPortalService(serviceId: String, canViewRecords: Boolean = false) {
        cleanupBeforeNavigating(targetPage = ServicePage.WEB, canViewRecords = canViewRecords)
        models.viewModel<PortalViewModel>().onEvent(PortalUiEvent.OpenService(serviceId))
        page = ServicePage.WEB
    }

    fun openService(service: CampusService, canViewRecords: Boolean = false) {
        if (service.web) {
            // Only the registry supplies portal IDs. Never forward an external URI into the WebView.
            openPortalService(service.key, canViewRecords)
        } else {
            openNative(service.key, canViewRecords)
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
