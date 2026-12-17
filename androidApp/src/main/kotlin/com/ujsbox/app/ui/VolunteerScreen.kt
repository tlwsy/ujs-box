package com.ujsbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.volunteer.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VolunteerScreen(viewModel: VolunteerViewModel, onLogin: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val summary = state.summary
    val error = campusErrorForDisplay(state.error, showingCache = summary?.fromCache == true)
    val refresh = { viewModel.refresh(false) }
    val focus = LocalFocusManager.current
    var editingGoal by remember(viewModel) { mutableStateOf(false) }
    if (summary == null) {
        LaunchedEffect(Unit) { editingGoal = false }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            when {
                state.loading -> UjsLoadingSkeleton()
                error != null -> CampusRecordError(error, onLogin, viewModel::refresh)
                else -> CampusRecordLogin(onLogin)
            }
        }
        return
    }

    PullToRefreshBox(state.refreshing, refresh, Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(vertical = UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            if (summary.fromCache) item { CampusCacheLabel(summary.lastSyncedAtMillis) }
            if (error != null) item { CampusRecordError(error, onLogin, viewModel::refresh) }
            item {
                VolunteerHero(summary, state.refreshing, refresh) {
                    focus.clearFocus()
                    editingGoal = true
                }
            }
            if (summary.activityCount == 0) {
                item { UjsEmptyStateView(R.drawable.ic_volunteer_activism, "暂无志愿活动", "活动认定后，时长和明细会显示在这里。") }
            } else {
                item { VolunteerDistribution(summary) }
                item { CampusRecordSearch(state.query, "搜索活动名称", viewModel::search) }
                item { VolunteerFilters(state, summary, viewModel) }
                item {
                    val subtotal = state.filteredSubtotal
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg).padding(top = UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("活动明细 · ${subtotal.activityCount} 项", Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium.tabularNumbers())
                        Text("合计 ${subtotal.totalHours} 小时", style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (state.activities.isEmpty()) item {
                    UjsEmptyStateView(R.drawable.ic_search, "没有匹配的活动", "试试其他关键词、级别或学年。",
                        actionLabel = "清除筛选", onAction = {
                            viewModel.search("")
                            viewModel.selectYear("")
                            viewModel.selectLevel("")
                        })
                }
                items(state.activities, key = { it.id }) { activity ->
                    VolunteerRow(activity) {
                        focus.clearFocus()
                        viewModel.selectActivity(activity.id)
                    }
                }
            }
        }
    }
    state.selected?.let { activity ->
        ModalBottomSheet(onDismissRequest = { viewModel.selectActivity("") }, shape = UjsRadius.sheetShape) {
            VolunteerInfo(activity)
        }
    }
    if (editingGoal) {
        VolunteerGoalDialog(summary.goalHours, onDismiss = { editingGoal = false }) {
            viewModel.updateGoal(it)
            editingGoal = false
        }
    }
}

@Composable
private fun VolunteerHero(summary: VolunteerSummary, refreshing: Boolean, refresh: () -> Unit, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg), UjsRadius.cardShape,
        color = colors.surfaceContainer) {
        Column(Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("累计已认定时长", Modifier.weight(1f), style = type.titleMedium)
                TextButton(onClick = edit, enabled = !summary.fromCache, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                    Text("目标 ${summary.goalHours}h", style = type.labelLarge.tabularNumbers())
                    Spacer(Modifier.width(UjsSpacing.xs))
                    Icon(painterResource(R.drawable.ic_edit), "编辑目标", Modifier.size(UjsSpacing.lg))
                }
                IconButton(onClick = refresh, enabled = !refreshing, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                    Icon(painterResource(R.drawable.ic_refresh), "刷新志愿记录")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(summary.totalHours, Modifier.alignByBaseline().weight(1f, fill = false), color = colors.primary,
                    style = type.displayLarge.tabularNumbers(), fontWeight = FontWeight.SemiBold)
                Text("小时", Modifier.alignByBaseline(), style = type.titleMedium)
            }
            LinearProgressIndicator(progress = { summary.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            val percent = summary.totalCentiHours.toLong() * 100 / summary.targetCentiHours.coerceAtLeast(1)
            Text("$percent% · ${if (summary.progress >= 1f) "已达目标" else "目标进度"}",
                style = type.titleSmall.tabularNumbers(), color = colors.primary)
            val levels = summary.byLevel.joinToString("  ·  ") { "${it.label} ${it.totalHours}h" }
            Text("共 ${summary.activityCount} 项活动" + if (levels.isBlank()) "" else "  ·  $levels",
                style = type.bodyMedium.tabularNumbers(), color = colors.onSurfaceVariant)
            if (summary.unparsedCount > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(UjsSpacing.xl), tint = colors.error)
                    Text("${summary.unparsedCount} 条时长待核对，未计入合计", color = colors.error,
                        style = type.labelLarge.tabularNumbers())
                }
            }
        }
    }
}

@Composable
private fun VolunteerFilters(state: VolunteerUiState, summary: VolunteerSummary, viewModel: VolunteerViewModel) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        VolunteerFilterMenu("全部级别", state.level, summary.byLevel.map { it.label }, viewModel::selectLevel)
        VolunteerFilterMenu("全部学年", state.year, summary.byAcademicYear.map { it.label }, viewModel::selectYear)
        if (state.level.isNotEmpty() || state.year.isNotEmpty()) {
            TextButton(onClick = {
                viewModel.selectLevel("")
                viewModel.selectYear("")
            }, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("重置筛选") }
        }
    }
}

@Composable
private fun VolunteerFilterMenu(all: String, selected: String, options: List<String>, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected.isNotEmpty(), onClick = { expanded = true },
            label = { Text(selected.ifEmpty { all }, style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
            trailingIcon = { Icon(painterResource(R.drawable.ic_expand_more), null) },
            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum), shape = UjsRadius.capsuleShape,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (listOf("") + options).forEach { value ->
                DropdownMenuItem(
                    text = { Text(value.ifEmpty { all }, style = MaterialTheme.typography.bodyLarge.tabularNumbers()) },
                    onClick = { expanded = false; select(value) },
                )
            }
        }
    }
}

@Composable
private fun VolunteerDistribution(summary: VolunteerSummary) {
    var expanded by remember { mutableStateOf(true) }
    var group by remember { mutableIntStateOf(0) }
    val type = MaterialTheme.typography
    Surface(Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg), UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = UjsTouchTarget.minimum)
                .padding(horizontal = UjsSpacing.lg), verticalAlignment = Alignment.CenterVertically) {
                Text("全部活动统计", Modifier.weight(1f), style = type.titleMedium)
                Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                    if (expanded) "收起统计" else "展开统计")
            }
            if (expanded) {
                Column(Modifier.padding(horizontal = UjsSpacing.lg).padding(bottom = UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                        listOf("按学年", "按学期", "按级别").forEachIndexed { index, label ->
                            FilterChip(group == index, { group = index }, { Text(label) },
                                modifier = Modifier.heightIn(min = UjsTouchTarget.minimum), shape = UjsRadius.capsuleShape)
                        }
                    }
                    val groups = when (group) {
                        0 -> summary.byAcademicYear
                        1 -> summary.byTerm
                        else -> summary.byLevel
                    }
                    groups.forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                                Text(entry.label, Modifier.weight(1f), style = type.bodyMedium.tabularNumbers())
                                Text("${entry.totalHours}h · ${entry.activityCount} 项", style = type.labelLarge.tabularNumbers())
                            }
                            LinearProgressIndicator(
                                progress = { entry.totalCentiHours.toFloat() / summary.totalCentiHours.coerceAtLeast(1) },
                                modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VolunteerRow(activity: VolunteerActivity, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val recognized = activity.hourStatus == VolunteerHourStatus.RECOGNIZED
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg)
        .heightIn(min = UjsTouchTarget.minimum), shape = UjsRadius.cardShape, color = colors.surfaceContainerLow) {
        Row(Modifier.padding(UjsSpacing.lg), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(activity.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val dates = listOf(activity.startDate, activity.endDate).filter { it.isNotBlank() }.distinct()
                Text(dates.joinToString(" 至 ").ifBlank { "日期未标注" }, style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = colors.onSurfaceVariant)
                Text(activity.levelLabel, style = MaterialTheme.typography.labelMedium, color = colors.secondary)
            }
            Text(if (recognized) "${activity.hours} h" else "待核对",
                Modifier.background(if (recognized) colors.secondaryContainer else colors.errorContainer, UjsRadius.smallShape)
                    .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                color = if (recognized) colors.onSecondaryContainer else colors.onErrorContainer,
                style = MaterialTheme.typography.titleSmall.tabularNumbers())
        }
    }
}

@Composable
private fun VolunteerInfo(activity: VolunteerActivity) {
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
        Text(activity.title, style = type.titleLarge)
        Text(listOf(activity.levelLabel, activity.academicYearLabel, activity.termLabel).distinct().joinToString(" · "),
            style = type.bodyMedium.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        Text("开始日期　${activity.startDate.ifBlank { "日期未标注" }}", style = type.bodyLarge.tabularNumbers())
        Text("结束日期　${activity.endDate.ifBlank { "日期未标注" }}", style = type.bodyLarge.tabularNumbers())
        Text("原始时长　${activity.rawDuration.ifBlank { "未填写" }}", style = type.bodyLarge.tabularNumbers())
        if (activity.hourStatus == VolunteerHourStatus.RECOGNIZED) {
            Text("已认定 ${activity.hours} 小时", style = type.titleMedium.tabularNumbers(), color = MaterialTheme.colorScheme.primary)
            Text("按原始单位换算为小时，每项保留到百分之一小时后累加。", style = type.bodyMedium)
        } else {
            Text("待核对：无法识别原始时长，未计入统计。请向活动组织方核实。", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun VolunteerGoalDialog(initial: String, onDismiss: () -> Unit, save: (String) -> Unit) {
    var input by remember { mutableStateOf(initial) }
    val normalized = input.removeSuffix(".")
    val valid = normalized.toBigDecimalOrNull()?.movePointRight(2)?.let { it.signum() > 0 && it <= Int.MAX_VALUE.toBigDecimal() } == true
    val submit = { if (valid) save(normalized) }
    AlertDialog(onDismissRequest = onDismiss, shape = UjsRadius.cardShape, title = { Text("志愿服务目标") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    listOf("20", "40", "60").forEach { hours ->
                        FilterChip(input.toDoubleOrNull() == hours.toDouble(), { input = hours },
                            { Text("${hours}h", style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum), shape = UjsRadius.capsuleShape)
                    }
                }
                OutlinedTextField(value = input, onValueChange = {
                    val value = it.replace(',', '.')
                    if (value.matches(Regex("[0-9]{0,8}(\\.[0-9]{0,2})?"))) input = value
                }, label = { Text("目标时长（小时）") }, singleLine = true, isError = !valid,
                    supportingText = { Text(if (valid) "可自定义，最多两位小数" else "请输入有效的正数") },
                    textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }))
            }
        },
        confirmButton = { TextButton(onClick = submit, enabled = valid, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("取消") } })
}

// Common shell controls for the two campus record lists. All filtering and retries belong to KMP.
@Composable
internal fun CampusRecordSearch(query: String, hint: String, change: (String) -> Unit,
                                enabled: Boolean = true, submit: () -> Unit = {}) {
    val focus = LocalFocusManager.current
    TextField(value = query, onValueChange = change, enabled = enabled, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg),
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { change("") }, enabled = enabled, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                Icon(painterResource(R.drawable.ic_close), "清除搜索")
            }
        }, shape = UjsRadius.capsuleShape,
        colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); submit() }))
}

@Composable
internal fun CampusRecordLogin(onLogin: () -> Unit) {
    UjsEmptyStateView(R.drawable.ic_lock, "登录校园账号", "通过江苏大学统一身份认证后即可查看。",
        actionLabel = "去登录", onAction = onLogin)
}

internal fun campusErrorForDisplay(error: DomainError?, showingCache: Boolean): DomainError? =
    if (showingCache && (error == DomainError.NetworkUnavailable || error == DomainError.Timeout)) null else error

@Composable
internal fun CampusRecordError(error: DomainError, onLogin: () -> Unit, refresh: (Boolean) -> Unit) {
    when (error) {
        is DomainError.AuthExpired -> CampusRecordLogin(onLogin)
        is DomainError.VpnConflict -> UjsVpnConflictStateView(error, { refresh(false) }, { refresh(true) })
        else -> UjsErrorStateView(
            if (error is DomainError.HttpFailure) DomainError.Unknown("服务暂时不可用，请稍后重试。") else error,
            onRetry = { refresh(false) },
        )
    }
}

@Composable
internal fun CampusCacheLabel(millis: Long) {
    val synced = if (millis > 0) Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) else ""
    Text(if (synced.isBlank()) "正在显示离线缓存" else "离线缓存 · 上次同步 $synced",
        Modifier.padding(horizontal = UjsSpacing.lg), color = MaterialTheme.colorScheme.tertiary,
        style = MaterialTheme.typography.labelLarge.tabularNumbers())
}
