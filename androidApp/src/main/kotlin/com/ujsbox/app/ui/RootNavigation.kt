package com.ujsbox.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.ujsbox.app.R
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.portal.CampusService
import com.ujsbox.feature.portal.PortalUiEvent
import com.ujsbox.feature.quzhi.BathUiEvent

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
    return tabs.firstOrNull { it.id == SERVICES_TAB_ID }?.let { RootRoute(it, page) }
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
        models.hubViewModel.search("")
    }

    fun openRoute(route: RootRoute, canViewRecords: Boolean) {
        closePage(canViewRecords)
        selectedId = route.tab.id
        if (route.page == null) route.tab.onDeepLink(this)
        page = route.page
    }

    fun openAcademic(tab: AcademicTab) {
        models.academicViewModel.onEvent(AcademicUiEvent.SelectTab(tab))
        if (tab == AcademicTab.TIMETABLE) models.academicViewModel.onEvent(AcademicUiEvent.JumpToToday)
        selectedId = ACADEMIC_TAB_ID
    }

    fun closePage(canViewRecords: Boolean) {
        requestedScanner = null
        if (page == ServicePage.WEB || page == ServicePage.PORTAL) {
            models.portalViewModel.onEvent(PortalUiEvent.DismissLaunchPlan)
        }
        if (page == ServicePage.MAIL) {
            models.mailViewModel.discardDraft()
            models.mailViewModel.closeMessage()
        }
        if (page == ServicePage.VOLUNTEER && canViewRecords) models.volunteerViewModel.selectActivity("")
        if (page == ServicePage.BATH) {
            models.bathViewModel.onEvent(BathUiEvent.CancelDryerCode)
        }
        if (page == ServicePage.CARD) {
            models.cardViewModel.onEvent(CardUiEvent.ClosePaymentCode)
            // Always cancel any in-flight StartWebAuth job, even before webAuthPlan is emitted.
            models.cardViewModel.webAuthPlan.value?.let { models.cardLaunchGuard.markAuthPlanSettled(it) }
            models.cardViewModel.onEvent(CardUiEvent.CancelWebAuth)
            models.cardViewModel.rechargeLaunchPlan.value?.let { activePlan ->
                val (didSettle, capturedOrderId) = models.cardLaunchGuard.settleRecharge(activePlan)
                if (didSettle) {
                    models.cardViewModel.onEvent(CardUiEvent.OnRechargeReturned(activePlan.kind, capturedOrderId))
                }
            }
        }
        page = null
    }

    fun navigateUp(canViewRecords: Boolean) {
        val inbox = models.mailViewModel.state.value
        if (page == ServicePage.MAIL && (inbox.detail != null || inbox.detailLoading)) {
            models.mailViewModel.closeMessage()
        } else {
            closePage(canViewRecords)
        }
    }

    fun openPortalService(serviceId: String) {
        models.portalViewModel.onEvent(PortalUiEvent.OpenService(serviceId))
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
