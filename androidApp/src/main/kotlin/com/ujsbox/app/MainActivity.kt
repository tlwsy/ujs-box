package com.ujsbox.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.RootModels
import com.ujsbox.app.ui.UjsBoxRootScreen
import com.ujsbox.app.widget.TimetableWidgetStore
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.library.LibraryUiEvent
import com.ujsbox.feature.library.LibraryViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.shared.AppContainer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var deepLinkHost by mutableStateOf<String?>(null)
    private var deepLinkNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Restored navigation may have moved on from the original launch intent.
        if (savedInstanceState == null) consumeDeepLink(intent)

        val app = application as UjsBoxApplication
        val container = app.container
        val factory = SharedViewModelFactory(container)
        val provider = ViewModelProvider(this, factory)

        val academicViewModel = provider[AcademicViewModel::class.java]
        val emptyClassroomViewModel = provider[EmptyClassroomViewModel::class.java]
        val libraryViewModel = provider[LibraryViewModel::class.java]
        val hubViewModel = provider[CampusHubViewModel::class.java]
        val mailViewModel = provider[MailViewModel::class.java]
        val volunteerViewModel = provider[VolunteerViewModel::class.java]
        val portalViewModel = provider[PortalViewModel::class.java]
        val pangguaiViewModel = provider[PangguaiViewModel::class.java]
        val quzhiViewModel = provider[QuzhiViewModel::class.java]
        val busViewModel = provider[BusViewModel::class.java]
        val campusAuthViewModel = provider[CampusAuthViewModel::class.java]

        // A plan can change after leaving Life, even while the activity is stopped.
        lifecycleScope.launch {
            pangguaiViewModel.reminderPlan.collect(app.pangguaiAlarms::reconcile)
        }
        lifecycleScope.launch {
            academicViewModel.reminderPlan.collect(app.academicAlarms::reconcile)
        }
        lifecycleScope.launch {
            libraryViewModel.reminderPlan.collect(app.libraryAlarms::reconcile)
        }
        lifecycleScope.launch {
            combine(academicViewModel.widgetSnapshot, academicViewModel.reminderPlan) { snapshot, plan ->
                snapshot to plan.ready
            }.collect { (snapshot, ready) ->
                TimetableWidgetStore.sync(app, snapshot, ready)
            }
        }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                // Alarm access is a Settings toggle, not a runtime permission with a result callback.
                val plan = pangguaiViewModel.reminderPlan.value
                if (plan.alerts.isNotEmpty()) app.pangguaiAlarms.reconcile(plan)
                academicViewModel.onEvent(AcademicUiEvent.RefreshTimeOutputs)
                val academicPlan = academicViewModel.reminderPlan.value
                if (academicPlan.ready && academicPlan.alerts.isNotEmpty()) {
                    app.academicAlarms.reconcile(academicPlan)
                }
                libraryViewModel.onEvent(LibraryUiEvent.RefreshReminderPlan)
                val libraryPlan = libraryViewModel.reminderPlan.value
                if (libraryPlan.ready && libraryPlan.alerts.isNotEmpty()) {
                    app.libraryAlarms.reconcile(libraryPlan)
                }
            }
        })

        val models = RootModels(
            diagnosticLogStore = container.diagnosticLogStore,
            remoteConfigStore = container.remoteConfigStore,
            campusSessionClient = container.campusSessionClient,
            campusAuthViewModel = campusAuthViewModel,
            academicViewModel = academicViewModel,
            emptyClassroomViewModel = emptyClassroomViewModel,
            libraryViewModel = libraryViewModel,
            hubViewModel = hubViewModel,
            mailViewModel = mailViewModel,
            volunteerViewModel = volunteerViewModel,
            portalViewModel = portalViewModel,
            pangguaiViewModel = pangguaiViewModel,
            quzhiViewModel = quzhiViewModel,
            busViewModel = busViewModel,
        )
        setContent {
            UjsBoxTheme {
                UjsBoxRootScreen(
                    models = models,
                    initialRouteHost = deepLinkHost,
                    routeNonce = deepLinkNonce,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeDeepLink(intent)
    }

    private fun consumeDeepLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (!data.scheme.equals("ujsbox", ignoreCase = true)) return
        val host = data.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return
        deepLinkHost = host
        deepLinkNonce += 1
    }
}

private class SharedViewModelFactory(
    private val container: AppContainer,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
        AcademicViewModel::class.java -> container.makeAcademicViewModel() as T
        EmptyClassroomViewModel::class.java -> container.makeEmptyClassroomViewModel() as T
        LibraryViewModel::class.java -> container.makeLibraryViewModel() as T
        CampusHubViewModel::class.java -> container.makeCampusHubViewModel() as T
        MailViewModel::class.java -> container.makeMailViewModel() as T
        VolunteerViewModel::class.java -> container.makeVolunteerViewModel() as T
        PortalViewModel::class.java -> container.makePortalViewModel() as T
        PangguaiViewModel::class.java -> container.makePangguaiViewModel() as T
        QuzhiViewModel::class.java -> container.makeQuzhiViewModel() as T
        BusViewModel::class.java -> container.makeBusViewModel() as T
        CampusAuthViewModel::class.java -> container.makeCampusAuthViewModel() as T
        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
