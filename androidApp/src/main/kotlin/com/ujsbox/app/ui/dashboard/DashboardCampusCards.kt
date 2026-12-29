package com.ujsbox.app.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.app.ui.card.formatKwh
import com.ujsbox.app.ui.card.formatYuanFromFen
import com.ujsbox.app.ui.study.formatStudyRelativeDateLabel
import com.ujsbox.app.ui.study.formatStudyUpdatedClock
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.CourseSlotKind
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.academic.ExamCountdownPresenter
import com.ujsbox.feature.academic.ExamCountdownWidgetSnapshot
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.TodaySchedulePhase
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.portal.DashboardCardDensity
import com.ujsbox.feature.volunteer.VolunteerViewModel

@Composable
internal fun DashboardCardView(
    label: String,
    icon: Int,
    onOpen: () -> Unit,
    warning: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum),
        shape = UjsRadius.cardShape,
        color = if (warning) colors.errorContainer else colors.surfaceContainerLow,
        contentColor = if (warning) colors.onErrorContainer else colors.onSurface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .combinedClickable(
                    role = Role.Button,
                    onClick = onOpen,
                    onLongClickLabel = if (onLongClick != null) "自定义今日页" else null,
                    onLongClick = onLongClick,
                )
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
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
internal fun DashboardCaption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CourseOverview(
    state: AcademicUiState,
    now: Long,
    viewModel: AcademicViewModel,
    density: DashboardCardDensity = DashboardCardDensity.COMPACT,
    onLongClick: (() -> Unit)? = null,
    onLogin: () -> Unit,
    onOpen: () -> Unit,
    examSnapshot: ExamCountdownWidgetSnapshot? = null,
    onOpenExams: () -> Unit = onOpen,
) {
    val data = state as? AcademicUiState.Content
    val week = data?.currentRealWeek?.let { " · 第 $it 周" }.orEmpty()
    DashboardCardView("今日课程$week", R.drawable.ic_calendar_today, onOpen, onLongClick = onLongClick) {
        when (state) {
            AcademicUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            AcademicUiState.Empty -> DashboardCaption("暂无课表，点此进入课表添加或同步课程。")
            is AcademicUiState.Content -> {
                val today = state.todaySummary
                if (today == null) DashboardCaption("暂无今日课程信息") else {
                    when (today.phase) {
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
                                    DashboardCaption(listOfNotNull(label, countdown).joinToString(" · "))
                                    Text(today.displayTitle.ifBlank { today.course?.title.orEmpty() }, style = MaterialTheme.typography.headlineSmall)
                                    Text(listOfNotNull(today.clockSlot?.let { "${it.startText}–${it.endText}" },
                                        today.course?.room?.takeIf { it.isNotBlank() }, today.staggerBadge).joinToString(" · "),
                                        style = MaterialTheme.typography.bodyMedium.tabularNumbers())
                                }
                            }
                        }
                    }
                    if (density == DashboardCardDensity.DETAILED && today.todayItems.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                        TodayScheduleFullList(
                            items = today.todayItems,
                            highlighted = today.renderedItem,
                        )
                    }
                }
                val nextUpcomingExam = examSnapshot?.let { ExamCountdownPresenter.nextExam(it, now) }
                if (nextUpcomingExam != null && !(today?.isExam == true && today.phase != TodaySchedulePhase.NO_CLASS_TODAY && today.phase != TodaySchedulePhase.FINISHED)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = UjsTouchTarget.minimum)
                            .combinedClickable(role = Role.Button, onClick = onOpenExams),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs / 2)) {
                            DashboardCaption("下一场考试 · ${nextUpcomingExam.countdownText}")
                            Text(
                                text = listOfNotNull(
                                    nextUpcomingExam.exam.courseName.takeIf { it.isNotBlank() },
                                    nextUpcomingExam.exam.location.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(UjsSpacing.lg))
                    }
                }
                if (state.needsReauth) LoginAction(onLogin)
                else if (state.isOfflineCached) {
                    val synced = formatCacheFreshness(state.cachedAtEpochMillis)
                    val label = listOfNotNull(
                        if (state.isRefreshing) "离线课表 · 正在同步" else "离线课表",
                        synced,
                    ).joinToString(" · ")
                    DashboardCaption(label)
                }
                state.inlineNotice?.takeIf { it.isNotBlank() }?.let { DashboardCaption(it) }
            }
            is AcademicUiState.Error -> DashboardIssue(state.error, onLogin) { viewModel.onEvent(AcademicUiEvent.Refresh) }
            is AcademicUiState.VpnConflict -> DashboardIssue(state.error, onLogin) { ignore ->
                viewModel.onEvent(if (ignore) AcademicUiEvent.IgnoreVpnConflictAndRetry else AcademicUiEvent.RetryAfterVpnConflict)
            }
        }
    }
}

@Composable
private fun TodayScheduleFullList(
    items: List<RenderedCourseItem>,
    highlighted: RenderedCourseItem?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
        DashboardCaption("今日共 ${items.size} 项安排")
        items.forEach { item ->
            val isFocused = highlighted != null && item == highlighted
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                val timeText = item.clockSlot?.let { "${it.startText}–${it.endText}" } ?: "全天"
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    color = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    val title = item.displayTitle.ifBlank { item.course.title }
                    Text(
                        text = if (item.kind == CourseSlotKind.EXAM) "考试 · $title" else title,
                        style = if (isFocused) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                        color = if (isFocused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        item.course.room.takeIf { it.isNotBlank() },
                        item.staggerBadge,
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun VolunteerOverview(
    viewModel: VolunteerViewModel,
    density: DashboardCardDensity = DashboardCardDensity.DETAILED,
    onLongClick: (() -> Unit)? = null,
    onLogin: () -> Unit,
    onOpen: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val headline by viewModel.headline.collectAsStateWithLifecycle()
    DashboardCardView("志愿时长", R.drawable.ic_volunteer_activism, onOpen, onLongClick = onLongClick) {
        val summary = state.summary
        when {
            summary != null -> {
                Text("${summary.totalHours} h", style = MaterialTheme.typography.headlineMedium.tabularNumbers())
                LinearProgressIndicator(progress = { summary.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                DashboardCaption("目标 ${summary.goalHours} h · ${summary.activityCount} 项")
                if (density == DashboardCardDensity.DETAILED) {
                    if (summary.unparsedCount > 0) DashboardCaption("${summary.unparsedCount} 项待核对")
                    if (summary.activityCount == 0) DashboardCaption("暂无活动记录")
                    headline.latestActivity?.let {
                        Text("最近活动：${it.title}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (summary.fromCache) DashboardCaption("本地缓存")
            }
            state.loading -> UjsLoadingSkeleton(itemCount = 1)
            state.error == null -> DashboardCaption("暂无志愿记录")
        }
        state.error?.let { DashboardIssue(it, onLogin, viewModel::refresh) }
    }
}

@Composable
internal fun MailOverview(
    viewModel: MailViewModel,
    density: DashboardCardDensity = DashboardCardDensity.DETAILED,
    onLongClick: (() -> Unit)? = null,
    onLogin: () -> Unit,
    onOpen: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val inbox by viewModel.headline.collectAsStateWithLifecycle()
    DashboardCardView("校园邮箱", R.drawable.ic_mail, onOpen, onLongClick = onLongClick) {
        when {
            inbox.available -> {
                Text("${inbox.totalUnread}", style = MaterialTheme.typography.headlineMedium.tabularNumbers())
                DashboardCaption(if (inbox.fromCache) "封未读 · 本地缓存" else "封未读")
                if (density == DashboardCardDensity.DETAILED) {
                    if (inbox.latestMessages.isEmpty()) DashboardCaption("暂无邮件摘要")
                    inbox.latestMessages.take(2).forEach { message ->
                        val sender = message.senderName.ifBlank { "未知发件人" }
                        val subject = message.subject.ifBlank { "无主题" }
                        Text("$sender · $subject", style = MaterialTheme.typography.bodySmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            state.loading -> UjsLoadingSkeleton(itemCount = 1)
            state.error == null -> DashboardCaption("暂无邮件")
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
internal fun DashboardIssue(error: DomainError, onLogin: () -> Unit, retry: (Boolean) -> Unit) {
    if (error is DomainError.AuthExpired) {
        DashboardCaption("校内登录已过期")
        val detail = error.userMessage.trim()
        if (detail.isNotEmpty() && detail != "会话已过期" && detail != "校内登录已过期") {
            DashboardCaption(detail)
        }
        LoginAction(onLogin)
        return
    }
    val message = when (error) {
        is DomainError.VpnConflict -> "请检查校园网、VPN 或代理设置。"
        else -> error.toReadableMessage()
    }
    DashboardCaption(message)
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
internal fun StudyOverview(
    viewModel: EmptyClassroomViewModel,
    todayDate: java.time.LocalDate,
    density: DashboardCardDensity = DashboardCardDensity.DETAILED,
    onLongClick: (() -> Unit)? = null,
    onLogin: () -> Unit,
    onOpen: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val headline by viewModel.headline.collectAsStateWithLifecycle()
    val periodSuffix = headline.periodSummary.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    DashboardCardView("去哪自习$periodSuffix", R.drawable.ic_local_library, onOpen, onLongClick = onLongClick) {
        when (val current = state) {
            EmptyClassroomUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            is EmptyClassroomUiState.Empty -> {
                Text(current.title, style = MaterialTheme.typography.titleMedium)
                if (density == DashboardCardDensity.DETAILED) {
                    current.recommendation?.takeIf { it.suggestedPeriods.isNotEmpty() }?.let { rec ->
                        Text(
                            text = rec.title,
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    DashboardCaption(current.message)
                }
                val emptyMeta = buildList {
                    add(formatStudyRelativeDateLabel(current.filter.selectedDateIso, todayDate))
                    if (density == DashboardCardDensity.DETAILED) {
                        formatStudyUpdatedClock(current.updatedAtEpochMillis)?.let { add("更新于 $it") }
                    }
                    if (current.fromCache) add("离线缓存")
                }
                if (emptyMeta.isNotEmpty()) DashboardCaption(emptyMeta.joinToString(" · "))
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
                if (density == DashboardCardDensity.DETAILED) {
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
                }
                val dateLabel = formatStudyRelativeDateLabel(current.filter.selectedDateIso, todayDate)
                val meta = buildList {
                    add(dateLabel)
                    if (density == DashboardCardDensity.DETAILED) {
                        formatStudyUpdatedClock(current.updatedAtEpochMillis)?.let { add("更新于 $it") }
                    }
                    if (current.fromCache) add("离线缓存")
                    if (current.isRefreshing) add("正在更新")
                }
                DashboardCaption(meta.joinToString(" · "))
            }
        }
    }
}

@Composable
internal fun CardOverview(
    viewModel: CardViewModel,
    density: DashboardCardDensity = DashboardCardDensity.DETAILED,
    onLongClick: (() -> Unit)? = null,
    onLogin: () -> Unit,
    onOpen: () -> Unit,
    onOpenPaymentCode: () -> Unit = onOpen,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val headline by viewModel.headline.collectAsStateWithLifecycle()
    val warning = headline.available && (headline.isLowBalance || headline.isLowElectricity)
    val lastSyncedMillis = (state as? CardUiState.Content)?.lastSyncedEpochMillis
    DashboardCardView("校园卡", R.drawable.ic_credit_card, onOpen, warning = warning, onLongClick = onLongClick) {
        when {
            headline.available -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = headline.balanceFen?.let { "¥ ${formatYuanFromFen(it)}" } ?: "—",
                        style = MaterialTheme.typography.headlineMedium.tabularNumbers(),
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = onOpenPaymentCode,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("付款码")
                    }
                }
                val details = buildList {
                    if (headline.isLowBalance) add("余额偏低")
                    if (density == DashboardCardDensity.DETAILED || headline.isLowElectricity) {
                        headline.remainingKwh?.let { kwh ->
                            val dormLabel = headline.boundDormTitle?.substringAfterLast(" · ") ?: "宿舍电费"
                            add("$dormLabel ${formatKwh(kwh)} kWh" + if (headline.isLowElectricity) " · 偏低" else "")
                        }
                    }
                    if (headline.fromCache) {
                        add(listOfNotNull("离线缓存", formatCacheFreshness(lastSyncedMillis)).joinToString(" · "))
                    }
                }.joinToString(" · ")
                if (details.isNotEmpty()) DashboardCaption(details)
            }
            state is CardUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            state is CardUiState.CardAuthRequired -> DashboardCaption("点击进入授权连接校园一卡通")
            state is CardUiState.Empty -> DashboardCaption((state as CardUiState.Empty).message.ifBlank { "当前账号下暂无可用校园卡" })
            state is CardUiState.Error -> DashboardIssue((state as CardUiState.Error).error, onLogin) {
                viewModel.onEvent(CardUiEvent.Refresh)
            }
            state is CardUiState.VpnConflict -> DashboardIssue((state as CardUiState.VpnConflict).error, onLogin) { ignore ->
                viewModel.onEvent(if (ignore) CardUiEvent.IgnoreVpnConflictAndRetry else CardUiEvent.RetryAfterVpnConflict)
            }
            else -> DashboardCaption("点击查看校园卡付款码、账单与宿舍电费")
        }
    }
}
