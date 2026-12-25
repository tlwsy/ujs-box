package com.ujsbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.app.ui.card.formatKwh
import com.ujsbox.app.ui.card.formatYuanFromFen
import com.ujsbox.app.ui.quzhi.formatCharge
import com.ujsbox.app.ui.quzhi.formatDuration
import com.ujsbox.app.ui.study.formatStudyRelativeDateLabel
import com.ujsbox.app.ui.study.formatStudyUpdatedClock
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.academic.TodaySchedulePhase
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
import com.ujsbox.feature.parcel.ParcelHeadlineSnapshot
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.CampusService
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterChannel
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
    laundry: PangguaiViewModel,
    bus: BusViewModel,
    parcel: ParcelViewModel,
    card: CardViewModel,
    onLogin: () -> Unit,
    onReconnect: () -> Unit,
    onAcademic: () -> Unit,
    onOpen: (CampusService) -> Unit,
    onNative: (String) -> Unit,
    onCustomize: () -> Unit,
) {
    val prefs by hub.state.collectAsStateWithLifecycle()
    val classes by academic.state.collectAsStateWithLifecycle()
    val studyState by study.state.collectAsStateWithLifecycle()
    val hours by volunteer.state.collectAsStateWithLifecycle()
    val inbox by mail.state.collectAsStateWithLifecycle()
    val session by water.state.collectAsStateWithLifecycle()
    val devices by laundry.state.collectAsStateWithLifecycle()
    val laundryAuth by laundry.authState.collectAsStateWithLifecycle()
    val routes by bus.state.collectAsStateWithLifecycle()
    val parcelHeadline by parcel.headline.collectAsStateWithLifecycle()
    val cardState by card.state.collectAsStateWithLifecycle()
    val canViewRecords = signedIn || offline
    val badges = serviceBadges(canViewRecords, volunteer, mail, water, laundry, study, parcel, card)
    val cards = prefs.cards.filter { it.visible }.map { it.key }
    val showBus = "bus" in cards
    val showStudy = "study" in cards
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
        if (linkedLaundry) laundry.onEvent(PangguaiUiEvent.Refresh)
        parcel.onEvent(ParcelUiEvent.Refresh)
        // Water orders are driven exclusively by the session controller, never by pulling this feed.
    }

    val list = rememberLazyListState()
    val warning = session is WaterSessionUiState.ReconcilingUnsettled || session is WaterSessionUiState.BlePermissionNeeded
    LaunchedEffect(warning) { if (warning) list.scrollToItem(0) }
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
                    IconButton(onClick = ::refresh, enabled = !refreshing, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_refresh), "刷新今日")
                    }
                }
            }
            item(key = "shortcuts") { ServiceShortcuts(prefs.shortcuts, onOpen, badges) }
            if (session.activeOrder()) {
                item(key = "water") { WaterActivity(session, warning) { onNative("water") } }
            }
            val active = (devices as? PangguaiUiState.Content)?.devices.takeIf { linkedLaundry }.orEmpty()
                .filter { it.reminder != null || it.canFollow }.sortedByDescending { it.reminder != null }
            if (active.isNotEmpty()) {
                item(key = "laundry") {
                    DashboardCardView("胖乖洗衣", R.drawable.ic_local_laundry_service, { onNative("laundry") }) {
                        active.forEach { device ->
                            val timer = device.reminder
                            val status = if (timer == null) device.statusText else {
                                val action = if (timer.isPickup) "取衣" else "排队"
                                val source = if (timer.manual) "手动" else "预计"
                                "$source$action · ${timer.countdownText}"
                            }
                            Text("${device.name} · $status", style = MaterialTheme.typography.titleMedium.tabularNumbers())
                        }
                        if ((devices as? PangguaiUiState.Content)?.isOfflineCached == true) Caption("上次记录 · 请核对设备状态")
                    }
                }
            }
            if (offline) {
                item(key = "offline") {
                    TextButton(onClick = onReconnect, modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum)) {
                        Text("正在显示离线缓存 · 重新连接")
                    }
                }
            } else if (!signedIn) {
                item(key = "login") {
                    DashboardCardView("江苏大学统一身份认证", R.drawable.ic_person, onLogin) {
                        Text("登录后同步课表、志愿时长和校园邮件。")
                        Text("去登录", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            // Pair only adjacent metrics; a user-defined card order always wins.
            val metricKeys = setOf("volunteer", "mail")
            cards.forEachIndexed { index, key ->
                when {
                    key == "bus" -> item(key = key) { BusOverview(routes, bus) { onNative("bus") } }
                    key == "parcel" -> item(key = key) {
                        ParcelOverview(
                            headline = parcelHeadline,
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
                    !canViewRecords -> Unit
                    key == "study" -> item(key = key) {
                        StudyOverview(study, todayDate, onLogin) { onNative("study") }
                    }
                    key == "academic" -> item(key = key) {
                        CourseOverview(classes, now.toEpochSecond(), academic, onLogin, onAcademic)
                    }
                    key == "card" -> item(key = key) {
                        CardOverview(card, onLogin) { onNative("card") }
                    }
                    key in metricKeys -> {
                        if (cards.getOrNull(index - 1) in metricKeys) return@forEachIndexed
                        val keys = cards.drop(index).takeWhile { it in metricKeys }
                        item(key = key) {
                            MetricRow(keys) { name ->
                                if (name == "mail") MailOverview(mail, onLogin) { onNative(name) }
                                else VolunteerOverview(volunteer, onLogin) { onNative(name) }
                            }
                        }
                    }
                }
            }
            if (cards.isEmpty()) {
                item(key = "customize") {
                    UjsEmptyStateView(R.drawable.ic_dashboard, "今日卡片已隐藏", "可在“我的”里重新开启卡片。",
                        actionLabel = "前往设置", onAction = onCustomize)
                }
            }
        }
    }
}

@Composable
private fun MetricRow(keys: List<String>, content: @Composable (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minWidth = UjsTouchTarget.minimum * 3 * LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (keys.size == 2 && maxWidth >= minWidth * 2 + UjsSpacing.md) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                keys.forEach { Box(Modifier.weight(1f).fillMaxHeight(), propagateMinConstraints = true) { content(it) } }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) { keys.forEach { content(it) } }
        }
    }
}

@Composable
private fun DashboardCardView(
    label: String,
    icon: Int,
    onOpen: () -> Unit,
    warning: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum),
        shape = UjsRadius.cardShape,
        color = if (warning) colors.errorContainer else colors.surfaceContainerLow,
        contentColor = if (warning) colors.onErrorContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Icon(painterResource(icon), null, Modifier.size(UjsSpacing.xl), tint = if (warning) colors.error else colors.primary)
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge.tabularNumbers())
                Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(UjsSpacing.xl))
            }
            content()
        }
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun WaterSessionUiState.activeOrder() = when (this) {
    is WaterSessionUiState.Starting, is WaterSessionUiState.Dispensing, is WaterSessionUiState.StoppingConfirming,
    is WaterSessionUiState.ReconcilingUnsettled, is WaterSessionUiState.BlePermissionNeeded -> true
    else -> false
}

@Composable
private fun WaterActivity(state: WaterSessionUiState, warning: Boolean, onOpen: () -> Unit) {
    val (session, status) = when (state) {
        is WaterSessionUiState.Starting -> state.session to "正在启动"
        is WaterSessionUiState.Dispensing -> state.session to "出水中"
        is WaterSessionUiState.StoppingConfirming -> state.session to "停水结算确认中"
        is WaterSessionUiState.ReconcilingUnsettled -> state.session to "订单未结算，请核对"
        is WaterSessionUiState.BlePermissionNeeded -> state.session to "蓝牙兜底需要处理"
        else -> return
    }
    val channel = if (session.channel == WaterChannel.CLOUD_4G) "4G 云端" else "BLE 弱网兜底"
    DashboardCardView("趣智饮水 · $status", R.drawable.ic_water_drop, onOpen, warning) {
        Text("${formatDuration(session.elapsedSeconds)} · ${formatCharge(session.chargeFen)}",
            style = MaterialTheme.typography.headlineSmall.tabularNumbers())
        Text("$channel · 设备 ${session.deviceId}", style = MaterialTheme.typography.bodyMedium.tabularNumbers())
        Text(when (state) {
            is WaterSessionUiState.BlePermissionNeeded -> state.reason.toReadableMessage()
            is WaterSessionUiState.ReconcilingUnsettled -> "进入控水页核对订单，等待结算回执。"
            is WaterSessionUiState.StoppingConfirming -> "等待设备或云端确认，请勿重复操作。"
            else -> "进入控制页停水，或按设备机身停止键。"
        }, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CourseOverview(
    state: AcademicUiState,
    now: Long,
    viewModel: AcademicViewModel,
    onLogin: () -> Unit,
    onOpen: () -> Unit,
) {
    val data = state as? AcademicUiState.Content
    val week = data?.currentRealWeek?.let { " · 第 $it 周" }.orEmpty()
    DashboardCardView("今日课程$week", R.drawable.ic_calendar_today, onOpen) {
        when (state) {
            AcademicUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            AcademicUiState.Empty -> Caption("暂无课表，点此进入课表添加或同步课程。")
            is AcademicUiState.Content -> {
                val today = state.todaySummary
                if (today == null) Caption("暂无今日课程信息") else when (today.phase) {
                    TodaySchedulePhase.NO_CLASS_TODAY -> Text("今天没有课程", style = MaterialTheme.typography.titleLarge)
                    TodaySchedulePhase.FINISHED -> Text("今日 ${today.totalCountToday} 项日程已结束",
                        style = MaterialTheme.typography.titleLarge.tabularNumbers())
                    else -> {
                        val ongoing = today.phase == TodaySchedulePhase.ONGOING
                        val kind = if (today.isExam) "考试" else "课程"
                        val label = if (ongoing) "$kind · 进行中" else if (today.isExam) "下一场考试" else "下一节课"
                        val countdown = today.liveWindow?.let {
                            val seconds = (if (ongoing) it.endEpochSeconds else it.startEpochSeconds) - now
                            val minutes = ((seconds + 59) / 60).coerceAtLeast(0L)
                            if (ongoing) "剩余 $minutes 分钟" else "$minutes 分钟后"
                        }
                        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                            Spacer(Modifier.fillMaxHeight().width(UjsSpacing.xs).background(MaterialTheme.colorScheme.primary, UjsRadius.capsuleShape))
                            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                Caption(listOfNotNull(label, countdown).joinToString(" · "))
                                Text(today.displayTitle.ifBlank { today.course?.title.orEmpty() }, style = MaterialTheme.typography.headlineSmall)
                                Text(listOfNotNull(today.clockSlot?.let { "${it.startText}–${it.endText}" },
                                    today.course?.room?.takeIf { it.isNotBlank() }, today.staggerBadge).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium.tabularNumbers())
                            }
                        }
                    }
                }
                if (state.needsReauth) LoginAction(onLogin)
                else if (state.isOfflineCached) Caption(if (state.isRefreshing) "本地课表 · 正在同步" else "本地课表")
                state.inlineNotice?.takeIf { it.isNotBlank() }?.let { Caption(it) }
            }
            is AcademicUiState.Error -> DashboardIssue(state.error, onLogin) { viewModel.onEvent(AcademicUiEvent.Refresh) }
            is AcademicUiState.VpnConflict -> DashboardIssue(state.error, onLogin) { ignore ->
                viewModel.onEvent(if (ignore) AcademicUiEvent.IgnoreVpnConflictAndRetry else AcademicUiEvent.RetryAfterVpnConflict)
            }
        }
    }
}

@Composable
private fun VolunteerOverview(viewModel: VolunteerViewModel, onLogin: () -> Unit, onOpen: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val headline by viewModel.headline.collectAsStateWithLifecycle()
    DashboardCardView("志愿时长", R.drawable.ic_volunteer_activism, onOpen) {
        val summary = state.summary
        when {
            summary != null -> {
                Text("${summary.totalHours} h", style = MaterialTheme.typography.headlineMedium.tabularNumbers())
                LinearProgressIndicator(progress = { summary.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Caption("目标 ${summary.goalHours} h · ${summary.activityCount} 项")
                if (summary.unparsedCount > 0) Caption("${summary.unparsedCount} 项待核对")
                if (summary.activityCount == 0) Caption("暂无活动记录")
                headline.latestActivity?.let {
                    Text("最近活动：${it.title}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (summary.fromCache) Caption("本地缓存")
            }
            state.loading -> UjsLoadingSkeleton(itemCount = 1)
            state.error == null -> Caption("暂无志愿记录")
        }
        state.error?.let { DashboardIssue(it, onLogin, viewModel::refresh) }
    }
}

@Composable
private fun MailOverview(viewModel: MailViewModel, onLogin: () -> Unit, onOpen: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val inbox by viewModel.headline.collectAsStateWithLifecycle()
    DashboardCardView("校园邮箱", R.drawable.ic_mail, onOpen) {
        when {
            inbox.available -> {
                Text("${inbox.totalUnread}", style = MaterialTheme.typography.headlineMedium.tabularNumbers())
                Caption(if (inbox.fromCache) "封未读 · 本地缓存" else "封未读")
                if (inbox.latestMessages.isEmpty()) Caption("暂无邮件摘要")
                inbox.latestMessages.take(2).forEach { message ->
                    val sender = message.senderName.ifBlank { "未知发件人" }
                    val subject = message.subject.ifBlank { "无主题" }
                    Text("$sender · $subject", style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            state.loading -> UjsLoadingSkeleton(itemCount = 1)
            state.error == null -> Caption("暂无邮件")
        }
        state.error?.let { error ->
            DashboardIssue(error, onLogin) { ignore ->
                if (ignore) viewModel.retryHeadlineIgnoringVpn() else viewModel.refreshHeadline()
            }
        }
    }
}

@Composable
private fun LoginAction(onLogin: () -> Unit) {
    TextButton(onClick = onLogin, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("重新登录") }
}

@Composable
private fun DashboardIssue(error: DomainError, onLogin: () -> Unit, retry: (Boolean) -> Unit) {
    if (error is DomainError.AuthExpired) {
        LoginAction(onLogin)
        return
    }
    val message = when (error) {
        is DomainError.VpnConflict -> "请检查校园网、VPN 或代理设置。"
        is DomainError.HttpFailure -> "服务暂不可用，请稍后重试。"
        else -> error.toReadableMessage()
    }
    Caption(message)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        TextButton(onClick = { retry(false) }, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("重试") }
        if (error is DomainError.VpnConflict && error.canIgnore) {
            TextButton(onClick = { retry(true) }, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                Text("忽略并继续尝试")
            }
        }
    }
}

@Composable
private fun StudyOverview(
    viewModel: EmptyClassroomViewModel,
    todayDate: java.time.LocalDate,
    onLogin: () -> Unit,
    onOpen: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val headline by viewModel.headline.collectAsStateWithLifecycle()
    val periodSuffix = headline.periodSummary.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    DashboardCardView("去哪自习$periodSuffix", R.drawable.ic_local_library, onOpen) {
        when (val current = state) {
            EmptyClassroomUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            is EmptyClassroomUiState.Empty -> {
                Text(current.title, style = MaterialTheme.typography.titleMedium)
                current.recommendation?.takeIf { it.suggestedPeriods.isNotEmpty() }?.let { rec ->
                    Text(
                        text = rec.title,
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Caption(current.message)
                val emptyMeta = buildList {
                    add(formatStudyRelativeDateLabel(current.filter.selectedDateIso, todayDate))
                    formatStudyUpdatedClock(current.updatedAtEpochMillis)?.let { add("更新于 $it") }
                    if (current.fromCache) add("离线缓存")
                }
                if (emptyMeta.isNotEmpty()) Caption(emptyMeta.joinToString(" · "))
            }
            is EmptyClassroomUiState.Error -> DashboardIssue(current.error, onLogin) {
                viewModel.onEvent(EmptyClassroomUiEvent.Retry)
            }
            is EmptyClassroomUiState.VpnConflict -> DashboardIssue(current.error, onLogin) { ignore ->
                viewModel.onEvent(
                    if (ignore) EmptyClassroomUiEvent.IgnoreVpnConflictAndRetry
                    else EmptyClassroomUiEvent.RetryAfterVpnConflict,
                )
            }
            is EmptyClassroomUiState.Content -> {
                val count = headline.availableCount ?: current.totalMatchedCount
                Text("$count 间空闲教室", style = MaterialTheme.typography.headlineSmall.tabularNumbers())
                val primaryHint = headline.recommendationHint?.takeIf { it.isNotBlank() }
                if (primaryHint != null) {
                    Text(
                        text = primaryHint,
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    headline.topBuildingHint?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium.tabularNumbers())
                    }
                }
                val dateLabel = formatStudyRelativeDateLabel(current.filter.selectedDateIso, todayDate)
                val meta = buildList {
                    add(dateLabel)
                    formatStudyUpdatedClock(current.updatedAtEpochMillis)?.let { add("更新于 $it") }
                    if (current.fromCache) add("离线缓存")
                    if (current.isRefreshing) add("正在更新")
                }
                Caption(meta.joinToString(" · "))
            }
        }
    }
}

@Composable
private fun CardOverview(viewModel: CardViewModel, onLogin: () -> Unit, onOpen: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val headline by viewModel.headline.collectAsStateWithLifecycle()
    val warning = headline.available && (headline.isLowBalance || headline.isLowElectricity)
    DashboardCardView("校园卡", R.drawable.ic_credit_card, onOpen, warning = warning) {
        when {
            headline.available -> {
                Text(
                    text = headline.balanceFen?.let { "¥ ${formatYuanFromFen(it)}" } ?: "—",
                    style = MaterialTheme.typography.headlineMedium.tabularNumbers(),
                )
                val details = buildList {
                    if (headline.isLowBalance) add("余额偏低")
                    headline.remainingKwh?.let { kwh ->
                        val dormLabel = headline.boundDormTitle?.substringAfterLast(" · ") ?: "宿舍电费"
                        add("$dormLabel ${formatKwh(kwh)} kWh" + if (headline.isLowElectricity) " · 偏低" else "")
                    }
                    if (headline.fromCache) add("本地缓存")
                }.joinToString(" · ")
                if (details.isNotEmpty()) Caption(details)
            }
            state is CardUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            state is CardUiState.CardAuthRequired -> Caption("点击进入授权连接校园一卡通")
            state is CardUiState.Empty -> Caption((state as CardUiState.Empty).message.ifBlank { "当前账号下暂无可用校园卡" })
            state is CardUiState.Error -> DashboardIssue((state as CardUiState.Error).error, onLogin) {
                viewModel.onEvent(CardUiEvent.Refresh)
            }
            state is CardUiState.VpnConflict -> DashboardIssue((state as CardUiState.VpnConflict).error, onLogin) { ignore ->
                viewModel.onEvent(if (ignore) CardUiEvent.IgnoreVpnConflictAndRetry else CardUiEvent.RetryAfterVpnConflict)
            }
            else -> Caption("点击查看校园卡付款码、账单与宿舍电费")
        }
    }
}

@Composable
private fun BusOverview(state: BusUiState, viewModel: BusViewModel, onOpen: () -> Unit) {
    DashboardCardView("实时公交", R.drawable.ic_directions_bus, onOpen) {
        when (state) {
            is BusUiState.Maintenance -> UjsMaintenanceStateView(state.notice)
            BusUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            BusUiState.Empty -> Caption("暂无线路，打开地图查看。")
            is BusUiState.Error -> DashboardIssue(state.error, onOpen) { viewModel.onEvent(BusUiEvent.Refresh) }
            is BusUiState.Content -> {
                val line = state.mapLines.firstOrNull()
                if (line == null) {
                    Caption(if (state.query.isBlank()) "暂无可用线路" else "当前筛选无线路，点此进入地图修改。")
                } else {
                    Text("${line.lineNumber} · ${line.directionLabel}", style = MaterialTheme.typography.titleMedium.tabularNumbers())
                    val live = !state.isOfflineCached && (line.liveVehicleCount > 0 || (line.vehicles.isEmpty() && line.isLiveTelemetry))
                    val arrival = if (live) listOfNotNull(line.stopsAway?.let { "距本站 $it 站" }, line.etaText).joinToString(" · ") else ""
                    if (arrival.isNotEmpty()) {
                        Text(arrival, style = MaterialTheme.typography.headlineSmall.tabularNumbers())
                        state.boardingStop?.let { Caption("上车站 · $it") }
                    } else {
                        Caption(when {
                            state.isOfflineCached -> "离线线路 · 暂无实时预报"
                            line.telemetryError != null -> "车辆定位暂不可用"
                            live && line.liveVehicleCount > 0 -> "${line.liveVehicleCount} 辆在线 · 打开地图查看"
                            else -> line.arrivalNotice ?: "打开地图查看车辆和到站预报"
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun ParcelOverview(
    headline: ParcelHeadlineSnapshot,
    onOpenPickup: () -> Unit,
    onOpenIdentity: () -> Unit,
) {
    DashboardCardView(
        label = "驿站取件",
        icon = R.drawable.ic_inventory_2,
        onOpen = onOpenPickup,
        warning = !headline.isMaintenance && headline.overdueCount > 0,
    ) {
        when {
            headline.isMaintenance -> Caption("维护中")
            headline.pendingCount == 0 && headline.inTransitCount == 0 -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = "暂无待取件",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = onOpenIdentity,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("身份码")
                    }
                }
            }
            headline.pendingCount == 0 && headline.inTransitCount > 0 -> {
                Text(
                    text = "${headline.inTransitCount} 件快递在途",
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                )
                headline.latestInTransit?.let { transit ->
                    val status = transit.transitStatusLabel.ifBlank { "运输中" }
                    val meta = listOfNotNull(
                        transit.courier.takeIf { it.isNotBlank() },
                        status,
                        transit.waybillNo.takeIf { it.isNotBlank() }?.let { "尾号 ${it.takeLast(4)}" },
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) Caption(meta)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    FilledTonalButton(
                        onClick = onOpenIdentity,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("身份码")
                    }
                }
            }
            else -> {
                val summaryParts = buildList {
                    add("${headline.pendingCount} 件待取")
                    if (headline.inTransitCount > 0) add("${headline.inTransitCount} 件在途")
                    if (headline.overdueCount > 0) add("${headline.overdueCount} 件滞留预警")
                }
                Text(
                    text = summaryParts.joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                )
                headline.latestParcel?.let { latest ->
                    Text(
                        text = latest.pickupCode,
                        style = MaterialTheme.typography.headlineSmall.tabularNumbers(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOf(latest.stationName, latest.courier, latest.shelfOrLocker)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (meta.isNotBlank()) Caption(meta)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    FilledTonalButton(
                        onClick = onOpenIdentity,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("身份码")
                    }
                }
            }
        }
    }
}
