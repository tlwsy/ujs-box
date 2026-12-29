package com.ujsbox.app.ui.dashboard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.app.ui.ServiceShortcuts
import com.ujsbox.app.ui.TodayCampusSessionRecoveryCard
import com.ujsbox.app.ui.serviceBadges
import com.ujsbox.app.ui.settings.OnboardingGuideSheet
import com.ujsbox.app.ui.settings.TodayFirstRunCard
import com.ujsbox.app.ui.settings.TodaySignedOutCard
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiAuthState
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiUiState
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.AppUxPreferencesViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.CampusService
import com.ujsbox.feature.portal.DashboardCard
import com.ujsbox.feature.quzhi.BathUiEvent
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterSessionUiState
import com.ujsbox.feature.volunteer.VolunteerViewModel
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private val campusZone = ZoneId.of("Asia/Shanghai")
private val campusDate = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TodayDashboardScreen(
    hub: CampusHubViewModel,
    signedIn: Boolean,
    offline: Boolean,
    academic: AcademicViewModel,
    study: EmptyClassroomViewModel,
    volunteer: VolunteerViewModel,
    mail: MailViewModel,
    water: QuzhiViewModel,
    bath: BathViewModel,
    laundry: PangguaiViewModel,
    bus: BusViewModel,
    parcel: ParcelViewModel,
    card: CardViewModel,
    onLogin: () -> Unit,
    onReconnect: () -> Unit,
    onAcademic: () -> Unit,
    onOpen: (CampusService) -> Unit,
    onNative: (String) -> Unit,
    initialEditing: Boolean = false,
    uxPrefs: AppUxPreferencesViewModel? = null,
    onOpenExams: () -> Unit = onAcademic,
    onOpenPaymentCode: () -> Unit = { onNative("card") },
    onOpenScan: () -> Unit = {},
    autoLogin: CampusAutoLoginStatus = CampusAutoLoginStatus(),
    signedOutNotice: String? = null,
    hasLocalCampusScope: Boolean = false,
    onTriggerAutoLogin: () -> Unit = onLogin,
) {
    var editing by rememberSaveable(initialEditing) { mutableStateOf(initialEditing) }
    var showGuideSheet by remember { mutableStateOf(false) }
    BackHandler(enabled = editing) { editing = false }

    val prefs by hub.state.collectAsStateWithLifecycle()
    val uxState = uxPrefs?.state?.collectAsStateWithLifecycle()?.value
    val classes by academic.state.collectAsStateWithLifecycle()
    val examSnapshot by academic.examWidgetSnapshot.collectAsStateWithLifecycle()
    val studyState by study.state.collectAsStateWithLifecycle()
    val hours by volunteer.state.collectAsStateWithLifecycle()
    val inbox by mail.state.collectAsStateWithLifecycle()
    val session by water.state.collectAsStateWithLifecycle()
    val waterAccount by water.accountState.collectAsStateWithLifecycle()
    val devices by laundry.state.collectAsStateWithLifecycle()
    val laundryAuth by laundry.authState.collectAsStateWithLifecycle()
    val routes by bus.state.collectAsStateWithLifecycle()
    val parcelHeadline by parcel.headline.collectAsStateWithLifecycle()
    val bathHeadline by bath.headline.collectAsStateWithLifecycle()
    val cardState by card.state.collectAsStateWithLifecycle()
    val canViewRecords = signedIn || offline
    val badges = serviceBadges(canViewRecords, volunteer, mail, water, laundry, study, parcel, card, bath)
    val visibleCards = prefs.cards.filter { cardItem ->
        cardItem.visible && (
            canViewRecords ||
                !cardItem.requiresCampusAccess ||
                (cardItem.key == "academic" && hasLocalCampusScope)
            )
    }
    val allVisibleKeys = prefs.cards.filter { it.visible }.map { it.key }
    val showBus = "bus" in allVisibleKeys
    val showStudy = "study" in allVisibleKeys
    val showBath = "bath" in allVisibleKeys
    val linkedLaundry = laundryAuth == PangguaiAuthState.SignedIn && devices !is PangguaiUiState.Maintenance
    if (linkedLaundry) {
        LifecycleResumeEffect(laundry) {
            laundry.setMonitoring(true)
            onPauseOrDispose { laundry.setMonitoring(false) }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableStateOf(ZonedDateTime.now(campusZone)) }
    val todayDate = now.toLocalDate()
    LaunchedEffect(canViewRecords, showStudy, study) {
        if (canViewRecords && showStudy) study.onEvent(EmptyClassroomUiEvent.LoadInitial)
    }
    LaunchedEffect(showBath, bath) {
        if (showBath) bath.onEvent(BathUiEvent.LoadInitial)
    }
    LaunchedEffect(signedIn, showStudy, todayDate, study) {
        if (!signedIn || !showStudy) return@LaunchedEffect
        val activeFilter = when (val current = study.state.value) {
            is EmptyClassroomUiState.Content -> current.filter
            is EmptyClassroomUiState.Empty -> current.filter
            else -> null
        } ?: return@LaunchedEffect
        val parsed = runCatching { java.time.LocalDate.parse(activeFilter.selectedDateIso) }.getOrNull()
        if (parsed != null && parsed.isBefore(todayDate)) {
            study.onEvent(EmptyClassroomUiEvent.SelectQuickDay(0))
        }
    }
    LaunchedEffect(lifecycle, academic, canViewRecords, signedIn, showStudy, study) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val current = ZonedDateTime.now(campusZone)
                val window = (academic.state.value as? AcademicUiState.Content)?.todaySummary?.liveWindow
                val boundary = window?.let { if (it.isOngoing) it.endEpochSeconds + 1 else it.startEpochSeconds }
                if (canViewRecords && (now.toLocalDate() != current.toLocalDate() ||
                        (boundary != null && current.toEpochSecond() >= boundary))) {
                    academic.onEvent(AcademicUiEvent.RefreshTimeOutputs)
                    if (signedIn && showStudy && now.toLocalDate() != current.toLocalDate()) {
                        study.onEvent(EmptyClassroomUiEvent.SelectQuickDay(0))
                    } else if (signedIn && showStudy && boundary != null && current.toEpochSecond() >= boundary) {
                        val content = study.state.value as? EmptyClassroomUiState.Content
                        if (content?.filter?.selectedDateIso == current.toLocalDate().toString() &&
                            content.filter.activePresetId == "now") {
                            study.onEvent(EmptyClassroomUiEvent.SelectPreset("now"))
                        }
                    }
                }
                now = current
                val untilMinute = 60_000L - System.currentTimeMillis() % 60_000L
                val untilBoundary = boundary?.let { it * 1_000L - System.currentTimeMillis() }?.takeIf { it > 0 }
                delay(minOf(untilMinute, untilBoundary ?: untilMinute))
            }
        }
    }

    val syncing = signedIn && (classes == AcademicUiState.Loading ||
        (classes as? AcademicUiState.Content)?.isRefreshing == true ||
        (showStudy && (studyState == EmptyClassroomUiState.Loading ||
            (studyState as? EmptyClassroomUiState.Content)?.isRefreshing == true)) ||
        (cardState as? CardUiState.Content)?.isRefreshing == true ||
        hours.loading || hours.refreshing || inbox.loading || inbox.refreshing)
    val refreshing = syncing || (showBus && routes == BusUiState.Loading) ||
        (linkedLaundry && (devices as? PangguaiUiState.Content)?.isRefreshing == true)
    var manual by remember { mutableStateOf(false) }
    LaunchedEffect(manual, refreshing) {
        if (manual && !refreshing) {
            // Let collectors observe asynchronous refresh starts before dismissing the indicator.
            delay(300L)
            manual = false
        }
    }
    fun refresh() {
        if (refreshing || manual) return
        manual = true
        if (offline) onReconnect()
        if (signedIn) {
            academic.onEvent(AcademicUiEvent.Refresh)
            if (showStudy) study.onEvent(EmptyClassroomUiEvent.Refresh)
            volunteer.refresh(false)
            mail.refreshHeadline()
            card.onEvent(CardUiEvent.Refresh)
        }
        if (showBus && routes !is BusUiState.Maintenance) bus.onEvent(BusUiEvent.Refresh)
        if (showBath && !bathHeadline.isMaintenance) bath.onEvent(BathUiEvent.Refresh)
        if (linkedLaundry) laundry.onEvent(PangguaiUiEvent.Refresh)
        parcel.onEvent(ParcelUiEvent.Refresh)
        // Water orders are driven exclusively by the session controller, never by pulling this feed.
    }

    val list = rememberLazyListState()
    val warning = (session is WaterSessionUiState.ReconcilingUnsettled && !(session as WaterSessionUiState.ReconcilingUnsettled).isAutoReconciling) ||
        session is WaterSessionUiState.BlePermissionNeeded
    LaunchedEffect(warning) { if (warning) list.scrollToItem(0) }
    val activeLaundry = (devices as? PangguaiUiState.Content)?.devices.takeIf { linkedLaundry }.orEmpty()
        .filter { it.reminder != null || it.canFollow }.sortedByDescending { it.reminder != null }

    if (editing) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = UjsSpacing.lg, end = UjsSpacing.lg, top = UjsSpacing.xs, bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            // Active water/laundry and unsettled orders remain pinned at the top even while editing.
            if (session.activeOrder()) {
                item(key = "water") { WaterActivity(session, warning) { onNative("water") } }
            }
            if (activeLaundry.isNotEmpty()) {
                item(key = "laundry") {
                    LaundryActivityCard(
                        active = activeLaundry,
                        isOfflineCached = (devices as? PangguaiUiState.Content)?.isOfflineCached == true,
                        onOpen = { onNative("laundry") },
                    )
                }
            }
            item(key = "editor") {
                DashboardEditorContent(
                    prefs = prefs,
                    onAddShortcut = hub::addShortcut,
                    onRemoveShortcut = hub::removeShortcut,
                    onMoveShortcut = hub::moveShortcut,
                    onToggleCard = hub::toggleCard,
                    onMoveCard = hub::moveCard,
                    onSetCardDensity = hub::setCardDensity,
                    onReset = hub::resetDashboardPreferences,
                    onDone = { editing = false },
                )
            }
        }
        return
    }

    PullToRefreshBox(isRefreshing = manual, onRefresh = ::refresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = UjsSpacing.lg, end = UjsSpacing.lg, bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            item(key = "date") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val greeting = when (now.hour) {
                        in 5..11 -> "上午好"
                        in 12..17 -> "下午好"
                        else -> "晚上好"
                    }
                    Text(
                        "$greeting · ${now.format(campusDate)}", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    )
                    IconButton(onClick = { editing = true }, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_edit), "自定义今日页")
                    }
                    IconButton(onClick = ::refresh, enabled = !refreshing, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_refresh), "刷新今日")
                    }
                }
            }
            if (prefs.shortcuts.isNotEmpty()) {
                item(key = "shortcuts") { ServiceShortcuts(prefs.shortcuts, onOpen, badges) }
            }
            if (session.activeOrder()) {
                item(key = "water") { WaterActivity(session, warning) { onNative("water") } }
            }
            if (activeLaundry.isNotEmpty()) {
                item(key = "laundry") {
                    LaundryActivityCard(
                        active = activeLaundry,
                        isOfflineCached = (devices as? PangguaiUiState.Content)?.isOfflineCached == true,
                        onOpen = { onNative("laundry") },
                    )
                }
            }
            if (offline) {
                item(key = "offline") {
                    Surface(
                        onClick = onReconnect,
                        shape = UjsRadius.cardShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(UjsSpacing.xl),
                            )
                            Text(
                                text = "当前离线 · 展示本机缓存数据",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "重新连接",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            } else if (!signedIn) {
                item(key = "login") {
                    if (autoLogin.hasLoggedInBefore) {
                        TodayCampusSessionRecoveryCard(
                            autoLogin = autoLogin,
                            signedOutNotice = signedOutNotice,
                            onTriggerAutoLogin = onTriggerAutoLogin,
                            onLogin = onLogin,
                        )
                    } else if (uxState != null && !uxState.onboardingDismissed) {
                        TodayFirstRunCard(
                            onLogin = onLogin,
                            onOpenGuide = { showGuideSheet = true },
                            onSkip = { uxPrefs.dismissOnboarding() },
                            onOpenScan = onOpenScan,
                            onOpenNative = onNative,
                        )
                    } else {
                        TodaySignedOutCard(
                            onLogin = onLogin,
                            onOpenGuide = { showGuideSheet = true },
                            onOpenScan = onOpenScan,
                            onOpenNative = onNative,
                        )
                    }
                }
            }
            // Pair only adjacent metrics; a user-defined card order always wins.
            val metricKeys = setOf("volunteer", "mail")
            val enterEditMode = { editing = true }
            visibleCards.forEachIndexed { index, dashboardCard ->
                when (dashboardCard.key) {
                    "bus" -> item(key = dashboardCard.key) {
                        BusOverview(routes, bus, onLongClick = enterEditMode) { onNative("bus") }
                    }
                    "bath" -> item(key = dashboardCard.key) {
                        BathOverview(bathHeadline, onLongClick = enterEditMode) { onNative("bath") }
                    }
                    "parcel" -> item(key = dashboardCard.key) {
                        ParcelOverview(
                            headline = parcelHeadline,
                            onLongClick = enterEditMode,
                            onOpenPickup = {
                                parcel.onEvent(ParcelUiEvent.SelectTab(ParcelTab.PICKUP_CODES))
                                onNative("parcel")
                            },
                            onOpenIdentity = {
                                parcel.onEvent(ParcelUiEvent.SelectTab(ParcelTab.IDENTITY_CODE))
                                onNative("parcel")
                            },
                        )
                    }
                    "study" -> item(key = dashboardCard.key) {
                        StudyOverview(study, todayDate, dashboardCard.density, enterEditMode, onLogin) { onNative("study") }
                    }
                    "academic" -> item(key = dashboardCard.key) {
                        CourseOverview(
                            state = classes,
                            now = now.toEpochSecond(),
                            viewModel = academic,
                            density = dashboardCard.density,
                            onLongClick = enterEditMode,
                            onLogin = onLogin,
                            onOpen = onAcademic,
                            examSnapshot = examSnapshot,
                            onOpenExams = onOpenExams,
                        )
                    }
                    "card" -> item(key = dashboardCard.key) {
                        CardOverview(
                            viewModel = card,
                            density = dashboardCard.density,
                            onLongClick = enterEditMode,
                            onLogin = onLogin,
                            onOpen = { onNative("card") },
                            onOpenPaymentCode = onOpenPaymentCode,
                        )
                    }
                    in metricKeys -> {
                        if (visibleCards.getOrNull(index - 1)?.key in metricKeys) return@forEachIndexed
                        val pair = visibleCards.drop(index).takeWhile { it.key in metricKeys }
                        item(key = dashboardCard.key) {
                            MetricRow(pair) { metricCard ->
                                if (metricCard.key == "mail") {
                                    MailOverview(mail, metricCard.density, enterEditMode, onLogin) { onNative("mail") }
                                } else {
                                    VolunteerOverview(volunteer, metricCard.density, enterEditMode, onLogin) { onNative("volunteer") }
                                }
                            }
                        }
                    }
                }
            }
            if (visibleCards.isEmpty()) {
                item(key = "customize") {
                    UjsEmptyStateView(
                        iconRes = R.drawable.ic_dashboard,
                        title = "今日卡片已隐藏",
                        description = "可在此重新开启卡片或调整顺序。",
                        actionLabel = "自定义今日页",
                        onAction = { editing = true },
                    )
                }
            }
        }
    }

    if (showGuideSheet) {
        val waterStatus = when (waterAccount) {
            is QuzhiAccountState.SignedIn -> "已登录"
            is QuzhiAccountState.SmsCodeSent -> "待验证"
            is QuzhiAccountState.Error -> "需检查"
            QuzhiAccountState.SignedOut -> "未登录"
        }
        val laundryStatus = when (laundryAuth) {
            PangguaiAuthState.SignedIn -> "已登录"
            PangguaiAuthState.CodeSent -> "待验证"
            is PangguaiAuthState.Error -> "需检查"
            PangguaiAuthState.SignedOut -> "未登录"
        }
        val parcelStatus = when {
            parcelHeadline.pendingCount > 0 -> "${parcelHeadline.pendingCount} 件待取"
            parcelHeadline.inTransitCount > 0 -> "${parcelHeadline.inTransitCount} 件在途"
            else -> "独立授权"
        }
        OnboardingGuideSheet(
            campusStatus = if (signedIn) "已连接" else if (offline) "离线缓存" else "未登录",
            campusSignedIn = signedIn,
            waterStatus = waterStatus,
            laundryStatus = laundryStatus,
            parcelStatus = parcelStatus,
            onLoginCampus = onLogin,
            onOpenService = onNative,
            onSkip = { uxPrefs?.dismissOnboarding() },
            onDismiss = { showGuideSheet = false },
        )
    }
}

@Composable
private fun MetricRow(cards: List<DashboardCard>, content: @Composable (DashboardCard) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minWidth = UjsTouchTarget.minimum * 3 * LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (cards.size == 2 && maxWidth >= minWidth * 2 + UjsSpacing.md) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                cards.forEach { Box(Modifier.weight(1f).fillMaxHeight(), propagateMinConstraints = true) { content(it) } }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) { cards.forEach { content(it) } }
        }
    }
}
