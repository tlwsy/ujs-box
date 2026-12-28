package com.ujsbox.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.AcademicDeepLinkTarget
import com.ujsbox.app.ui.CardDeepLinkTarget
import com.ujsbox.app.ui.RootModels
import com.ujsbox.app.ui.UjsBoxRootScreen
import com.ujsbox.app.ui.settings.ANDROID_UX_PREFS_NAME
import com.ujsbox.app.ui.settings.KEY_DYNAMIC_COLOR
import com.ujsbox.app.widget.ExamCountdownWidgetStore
import com.ujsbox.app.widget.ParcelWidgetStore
import com.ujsbox.app.widget.TimetableWidgetStore
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.feedback.FeedbackUiEvent
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.AppAppearanceMode
import com.ujsbox.feature.portal.AppUxPreferencesViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var deepLinkHost by mutableStateOf<String?>(null)
    private var deepLinkParcelTab by mutableStateOf<ParcelTab?>(null)
    private var deepLinkAcademic by mutableStateOf<AcademicDeepLinkTarget?>(null)
    private var deepLinkFeedbackId by mutableStateOf<String?>(null)
    private var deepLinkCard by mutableStateOf<CardDeepLinkTarget?>(null)
    private var deepLinkNonce by mutableIntStateOf(0)
    private var parcelViewModelRef: ParcelViewModel? = null
    private var unregisterFeedbackNetworkCallback: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Restored navigation may have moved on from the original launch intent.
        if (savedInstanceState == null) consumeDeepLink(intent)

        val app = application as UjsBoxApplication
        val boundEpoch = app.containerEpoch.value
        val activeContainer = app.container
        activeContainer.triggerRemoteConfigRefresh()
        activeContainer.appUpdateViewModel.checkOnLaunchIfDue(
            currentVersion = BuildConfig.VERSION_NAME,
            nowEpochMillis = System.currentTimeMillis(),
        )
        val models = RootModels.forOwner(this, activeContainer)
        lifecycleScope.launch {
            app.containerEpoch.collect { epoch ->
                if (epoch != boundEpoch) {
                    unregisterFeedbackNetworkCallback?.invoke()
                    unregisterFeedbackNetworkCallback = null
                    viewModelStore.clear()
                    recreate()
                }
            }
        }

        val academicViewModel = models.viewModel<AcademicViewModel>()
        val pangguaiViewModel = models.viewModel<PangguaiViewModel>()
        val parcelViewModel = models.viewModel<ParcelViewModel>()
        val feedbackViewModel = models.viewModel<FeedbackViewModel>()
        parcelViewModelRef = parcelViewModel
        deepLinkParcelTab?.let { tab ->
            parcelViewModel.onEvent(ParcelUiEvent.SelectTab(tab))
            deepLinkParcelTab = null
        }

        // A plan can change after leaving Life, even while the activity is stopped.
        lifecycleScope.launch {
            pangguaiViewModel.reminderPlan.collect(app.pangguaiAlarms::reconcile)
        }
        lifecycleScope.launch {
            academicViewModel.reminderPlan.collect(app.academicAlarms::reconcile)
        }
        lifecycleScope.launch {
            parcelViewModel.reminderPlan.collect(app.parcelAlarms::reconcile)
        }
        lifecycleScope.launch {
            combine(academicViewModel.widgetSnapshot, academicViewModel.reminderPlan) { snapshot, plan ->
                snapshot to plan.ready
            }.collect { (snapshot, ready) ->
                TimetableWidgetStore.sync(app, snapshot, ready)
            }
        }
        lifecycleScope.launch {
            combine(academicViewModel.examWidgetSnapshot, academicViewModel.reminderPlan) { snapshot, plan ->
                snapshot to plan.ready
            }.collect { (snapshot, ready) ->
                ExamCountdownWidgetStore.sync(app, snapshot, ready)
            }
        }
        lifecycleScope.launch {
            activeContainer.gradeReleaseMonitor.state.collect { watchState ->
                GradeWatchBridge.reconcileSchedule(app, watchState)
            }
        }
        lifecycleScope.launch {
            activeContainer.feedbackReplyMonitor.state.collect { watchState ->
                FeedbackWatchBridge.reconcileSchedule(app, watchState)
            }
        }
        lifecycleScope.launch {
            var observedScope = false
            var lastScope: String? = null
            activeContainer.campusSessionClient.cacheScope.collect { scope ->
                val changed = observedScope && lastScope != scope
                val signedOutAtLaunch = !observedScope && scope == null
                observedScope = true
                lastScope = scope
                if (changed || signedOutAtLaunch) {
                    GradeWatchBridge.clearDeliveredNotifications(app)
                }
            }
        }
        lifecycleScope.launch {
            parcelViewModel.widgetSnapshot.collect { snapshot ->
                ParcelWidgetStore.sync(app, snapshot)
            }
        }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                unregisterFeedbackNetworkCallback?.invoke()
                unregisterFeedbackNetworkCallback = FeedbackWatchBridge.registerNetworkRestoreCallback(app) {
                    feedbackViewModel.onEvent(FeedbackUiEvent.NetworkRestored)
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                unregisterFeedbackNetworkCallback?.invoke()
                unregisterFeedbackNetworkCallback = null
            }

            override fun onResume(owner: LifecycleOwner) {
                // Alarm access is a Settings toggle, not a runtime permission with a result callback.
                val plan = pangguaiViewModel.reminderPlan.value
                if (plan.alerts.isNotEmpty()) app.pangguaiAlarms.reconcile(plan)
                academicViewModel.onEvent(AcademicUiEvent.RefreshTimeOutputs)
                academicViewModel.onEvent(AcademicUiEvent.SyncGradeWatchOnForeground)
                parcelViewModel.onEvent(ParcelUiEvent.Refresh)
                feedbackViewModel.onEvent(FeedbackUiEvent.LoadInitial)
                activeContainer.appUpdateViewModel.checkOnLaunchIfDue(
                    currentVersion = BuildConfig.VERSION_NAME,
                    nowEpochMillis = System.currentTimeMillis(),
                )
                val academicPlan = academicViewModel.reminderPlan.value
                if (academicPlan.ready && academicPlan.alerts.isNotEmpty()) {
                    app.academicAlarms.reconcile(academicPlan)
                }
                val parcelPlan = parcelViewModel.reminderPlan.value
                if (parcelPlan.ready && parcelPlan.alerts.isNotEmpty()) {
                    app.parcelAlarms.reconcile(parcelPlan)
                }
            }
        })

        setContent {
            val uxPrefsVm = models.viewModel<AppUxPreferencesViewModel>()
            val uxState by uxPrefsVm.state.collectAsStateWithLifecycle()
            val androidUxPrefs = remember { getSharedPreferences(ANDROID_UX_PREFS_NAME, Context.MODE_PRIVATE) }
            var dynamicColorEnabled by remember {
                mutableStateOf(androidUxPrefs.getBoolean(KEY_DYNAMIC_COLOR, true))
            }
            val darkTheme = when (uxState.appearanceMode) {
                AppAppearanceMode.SYSTEM -> isSystemInDarkTheme()
                AppAppearanceMode.LIGHT -> false
                AppAppearanceMode.DARK -> true
            }
            val postWipeWarning by app.postWipeWarning.collectAsStateWithLifecycle()
            UjsBoxTheme(darkTheme = darkTheme, dynamicColor = dynamicColorEnabled) {
                UjsBoxRootScreen(
                    models = models,
                    crashReporter = app.crashReporter,
                    initialRouteHost = deepLinkHost,
                    academicDeepLink = deepLinkAcademic,
                    feedbackDeepLinkId = deepLinkFeedbackId,
                    cardDeepLink = deepLinkCard,
                    routeNonce = deepLinkNonce,
                    dynamicColorEnabled = dynamicColorEnabled,
                    onSetDynamicColor = { enabled ->
                        dynamicColorEnabled = enabled
                        androidUxPrefs.edit { putBoolean(KEY_DYNAMIC_COLOR, enabled) }
                    },
                    onWipeAllData = { app.executeFullWipe() },
                    postWipeWarning = postWipeWarning,
                    onDismissPostWipeWarning = app::dismissPostWipeWarning,
                )
            }
        }
    }

    override fun onDestroy() {
        unregisterFeedbackNetworkCallback?.invoke()
        unregisterFeedbackNetworkCallback = null
        super.onDestroy()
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
        if (host == "parcel") {
            val targetTab = when (data.getQueryParameter("tab")?.lowercase()) {
                "identity" -> ParcelTab.IDENTITY_CODE
                "pickup" -> ParcelTab.PICKUP_CODES
                else -> null
            }
            if (targetTab != null) {
                val vm = parcelViewModelRef
                if (vm != null) {
                    vm.onEvent(ParcelUiEvent.SelectTab(targetTab))
                } else {
                    deepLinkParcelTab = targetTab
                }
            }
        }
        if (host == "card") {
            val tab = when (data.getQueryParameter("tab")?.lowercase()) {
                "electricity" -> CardSection.ELECTRICITY
                "bills" -> CardSection.BILLS
                "overview" -> CardSection.OVERVIEW
                else -> null
            }
            val openPaycode = data.getQueryParameter("action")?.lowercase() in setOf("paycode", "code")
            deepLinkCard = CardDeepLinkTarget(section = tab, openPaymentCode = openPaycode)
        } else {
            deepLinkCard = null
        }
        if (host == "academic" || host == "schedule") {
            val tab = when (data.getQueryParameter("tab")?.lowercase()) {
                "grades" -> AcademicTab.GRADES
                "exams" -> AcademicTab.EXAMS
                "timetable" -> AcademicTab.TIMETABLE
                else -> AcademicTab.TIMETABLE
            }
            val rawHighlight = data.getQueryParameter("highlight")?.takeIf { it.isNotBlank() }
            val reauth = data.getQueryParameter("reauth") in setOf("1", "true")
            deepLinkAcademic = AcademicDeepLinkTarget(
                tab = tab,
                highlightKey = rawHighlight?.takeUnless { it.equals("unseen", ignoreCase = true) },
                focusHighlight = rawHighlight != null,
                openReauth = reauth,
            )
        } else {
            deepLinkAcademic = null
        }
        deepLinkFeedbackId = if (host == "feedback") {
            data.getQueryParameter("id")?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        deepLinkHost = host
        deepLinkNonce += 1
    }
}
