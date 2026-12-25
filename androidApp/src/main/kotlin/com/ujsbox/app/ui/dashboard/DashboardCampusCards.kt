package com.ujsbox.app.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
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
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.academic.TodaySchedulePhase
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel

@Composable
internal fun DashboardCardView(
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
internal fun DashboardCaption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CourseOverview(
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
            AcademicUiState.Empty -> DashboardCaption("暂无课表，点此进入课表添加或同步课程。")
            is AcademicUiState.Content -> {
                val today = state.todaySummary
                if (today == null) DashboardCaption("暂无今日课程信息") else when (today.phase) {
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
                if (state.needsReauth) LoginAction(onLogin)
                else if (state.isOfflineCached) DashboardCaption(if (state.isRefreshing) "本地课表 · 正在同步" else "本地课表")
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
internal fun VolunteerOverview(viewModel: VolunteerViewModel, onLogin: () -> Unit, onOpen: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val headline by viewModel.headline.collectAsStateWithLifecycle()
    DashboardCardView("志愿时长", R.drawable.ic_volunteer_activism, onOpen) {
        val summary = state.summary
        when {
            summary != null -> {
                Text("${summary.totalHours} h", style = MaterialTheme.typography.headlineMedium.tabularNumbers())
                LinearProgressIndicator(progress = { summary.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                DashboardCaption("目标 ${summary.goalHours} h · ${summary.activityCount} 项")
                if (summary.unparsedCount > 0) DashboardCaption("${summary.unparsedCount} 项待核对")
                if (summary.activityCount == 0) DashboardCaption("暂无活动记录")
                headline.latestActivity?.let {
                    Text("最近活动：${it.title}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
internal fun MailOverview(viewModel: MailViewModel, onLogin: () -> Unit, onOpen: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val inbox by viewModel.headline.collectAsStateWithLifecycle()
    DashboardCardView("校园邮箱", R.drawable.ic_mail, onOpen) {
        when {
            inbox.available -> {
                Text("${inbox.totalUnread}", style = MaterialTheme.typography.headlineMedium.tabularNumbers())
                DashboardCaption(if (inbox.fromCache) "封未读 · 本地缓存" else "封未读")
                if (inbox.latestMessages.isEmpty()) DashboardCaption("暂无邮件摘要")
                inbox.latestMessages.take(2).forEach { message ->
                    val sender = message.senderName.ifBlank { "未知发件人" }
                    val subject = message.subject.ifBlank { "无主题" }
                    Text("$sender · $subject", style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        LoginAction(onLogin)
        return
    }
    val message = when (error) {
        is DomainError.VpnConflict -> "请检查校园网、VPN 或代理设置。"
        is DomainError.HttpFailure -> "服务暂不可用，请稍后重试。"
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
                DashboardCaption(current.message)
                val emptyMeta = buildList {
                    add(formatStudyRelativeDateLabel(current.filter.selectedDateIso, todayDate))
                    formatStudyUpdatedClock(current.updatedAtEpochMillis)?.let { add("更新于 $it") }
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
                DashboardCaption(meta.joinToString(" · "))
            }
        }
    }
}

@Composable
internal fun CardOverview(viewModel: CardViewModel, onLogin: () -> Unit, onOpen: () -> Unit) {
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
