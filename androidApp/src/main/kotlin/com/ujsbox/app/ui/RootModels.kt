package com.ujsbox.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import com.ujsbox.app.ui.card.CardLaunchGuardViewModel
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.AppUxPreferencesViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.shared.AppAccountManagementCoordinator
import com.ujsbox.shared.AppContainer
import com.ujsbox.shared.AppDataWipeResult
import com.ujsbox.shared.AppUpdateViewModel
import com.ujsbox.shared.ScanRouter

/**
 * On-demand provider for Activity-scoped ViewModels and shared container stores.
 *
 * Tabs, service destinations, and diagnostic sheets request only the models they actually use
 * instead of receiving an eagerly constructed bag of every feature ViewModel from MainActivity.
 */
internal class RootModels private constructor(
    private val container: AppContainer,
    private val resolver: (Class<out ViewModel>) -> ViewModel,
) {
    val diagnosticLogStore: DiagnosticLogStore get() = container.diagnosticLogStore
    val remoteConfigStore: RemoteConfigStore get() = container.remoteConfigStore
    val campusSessionClient: CampusSessionClient get() = container.campusSessionClient
    val scanRouter: ScanRouter get() = container.scanRouter
    val appUpdateViewModel: AppUpdateViewModel get() = container.appUpdateViewModel
    val accountManagement: AppAccountManagementCoordinator get() = container.accountManagement

    fun clearNonEssentialCaches() = container.clearNonEssentialCaches()
    fun hasUnsettledWaterSession(): Boolean = container.hasUnsettledWaterSession()
    suspend fun wipeAllLocalData(): AppDataWipeResult = container.wipeAllLocalData()

    @Suppress("UNCHECKED_CAST")
    fun <T : ViewModel> get(modelClass: Class<T>): T = resolver(modelClass) as T

    inline fun <reified T : ViewModel> viewModel(): T = get(T::class.java)

    companion object {
        private val factories: Map<Class<out ViewModel>, (AppContainer) -> ViewModel> = mapOf(
            AcademicViewModel::class.java to { it.makeAcademicViewModel() },
            EmptyClassroomViewModel::class.java to { it.makeEmptyClassroomViewModel() },
            CampusHubViewModel::class.java to { it.makeCampusHubViewModel() },
            AppUxPreferencesViewModel::class.java to { it.makeAppUxPreferencesViewModel() },
            MailViewModel::class.java to { it.makeMailViewModel() },
            VolunteerViewModel::class.java to { it.makeVolunteerViewModel() },
            PortalViewModel::class.java to { it.makePortalViewModel() },
            PangguaiViewModel::class.java to { it.makePangguaiViewModel() },
            QuzhiViewModel::class.java to { it.makeQuzhiViewModel() },
            BathViewModel::class.java to { it.makeBathViewModel() },
            BusViewModel::class.java to { it.makeBusViewModel() },
            ParcelViewModel::class.java to { it.makeParcelViewModel() },
            CardViewModel::class.java to { it.makeCardViewModel() },
            FeedbackViewModel::class.java to { it.makeFeedbackViewModel() },
            CardLaunchGuardViewModel::class.java to { CardLaunchGuardViewModel() },
            CampusAuthViewModel::class.java to { it.makeCampusAuthViewModel() },
        )

        fun createViewModelFactory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val creator = factories[modelClass]
                        ?: throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                    return creator(container) as T
                }
            }

        fun forOwner(
            owner: ViewModelStoreOwner,
            container: AppContainer,
        ): RootModels {
            val provider = ViewModelProvider(owner, createViewModelFactory(container))
            return RootModels(container) { modelClass -> provider[modelClass] }
        }

        fun forContainer(
            container: AppContainer,
            overrides: Map<Class<out ViewModel>, ViewModel> = emptyMap(),
            onResolve: ((Class<out ViewModel>) -> Unit)? = null,
        ): RootModels {
            val cache = LinkedHashMap<Class<out ViewModel>, ViewModel>(overrides)
            val factory = createViewModelFactory(container)
            return RootModels(container) { modelClass ->
                onResolve?.invoke(modelClass)
                synchronized(cache) {
                    cache.getOrPut(modelClass) { factory.create(modelClass) }
                }
            }
        }
    }
}
