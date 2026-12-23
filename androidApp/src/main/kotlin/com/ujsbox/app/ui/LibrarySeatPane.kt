package com.ujsbox.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.AlarmIssue
import com.ujsbox.app.R
import com.ujsbox.app.UjsBoxApplication
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.library.FavoriteLibrarySeat
import com.ujsbox.feature.library.LibraryActionError
import com.ujsbox.feature.library.LibraryAwayKind
import com.ujsbox.feature.library.LibraryCachedOverview
import com.ujsbox.feature.library.LibraryCellKind
import com.ujsbox.feature.library.LibraryCrowdingLevel
import com.ujsbox.feature.library.LibraryHallSummary
import com.ujsbox.feature.library.LibraryMutationAction
import com.ujsbox.feature.library.LibraryMutationState
import com.ujsbox.feature.library.LibraryReminderSettings
import com.ujsbox.feature.library.LibraryReservationPhase
import com.ujsbox.feature.library.LibraryReservationSummary
import com.ujsbox.feature.library.LibraryReserveMode
import com.ujsbox.feature.library.LibrarySeatCell
import com.ujsbox.feature.library.LibrarySeatLayout
import com.ujsbox.feature.library.LibrarySeatMapUiState
import com.ujsbox.feature.library.LibrarySeatStatus
import com.ujsbox.feature.library.LibraryUiEvent
import com.ujsbox.feature.library.LibraryUiState
import com.ujsbox.feature.library.LibraryViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val libraryCampusZone: ZoneId = ZoneId.of("Asia/Shanghai")
private val libraryDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)

private data class ReservationTargetSnapshot(
    val libId: Int,
    val seatKey: String?,
    val phase: LibraryReservationPhase,
    val deadlineEpochMillis: Long?,
) {
    override fun toString() = "ReservationTargetSnapshot([REDACTED])"
}

private fun LibraryReservationSummary.toTargetSnapshot() = ReservationTargetSnapshot(
    libId = libId,
    seatKey = seatKey,
    phase = phase,
    deadlineEpochMillis = deadlineEpochMillis,
)

private sealed interface PendingLibraryConfirm {
    data class Reserve(
        val libId: Int,
        val seatKey: String,
        val hallName: String,
        val seatDisplayName: String,
        val quickFavorite: Boolean,
    ) : PendingLibraryConfirm {
        override fun toString() = "Reserve([REDACTED])"
    }

    data class Cancel(val target: ReservationTargetSnapshot) : PendingLibraryConfirm
    data class Away(val kind: LibraryAwayKind, val target: ReservationTargetSnapshot) : PendingLibraryConfirm
    data class Release(val target: ReservationTargetSnapshot) : PendingLibraryConfirm
}

private fun isPendingConfirmStillValid(
    confirm: PendingLibraryConfirm,
    content: LibraryUiState.Content?,
): Boolean {
    if (content == null || content.fromCache || content.isRefreshing || content.mutationState is LibraryMutationState.Submitting) {
        return false
    }
    return when (confirm) {
        is PendingLibraryConfirm.Reserve -> {
            if (content.currentReservation != null) return false
            if (confirm.quickFavorite) {
                content.favoriteSeats.any { it.libId == confirm.libId && it.seatKey == confirm.seatKey }
            } else {
                val map = content.seatMapState as? LibrarySeatMapUiState.Content ?: return false
                !map.fromCache &&
                    !map.isRefreshing &&
                    map.hall.libId == confirm.libId &&
                    map.hall.isOpen &&
                    map.layout.seats.any {
                        it.key == confirm.seatKey &&
                            it.cellKind == LibraryCellKind.SEAT &&
                            it.seatStatus == LibrarySeatStatus.AVAILABLE
                    }
            }
        }
        is PendingLibraryConfirm.Cancel -> {
            val res = content.currentReservation
            res != null && res.canCancel && res.toTargetSnapshot() == confirm.target
        }
        is PendingLibraryConfirm.Away -> {
            val res = content.currentReservation
            res != null && res.canHoldAway && res.toTargetSnapshot() == confirm.target
        }
        is PendingLibraryConfirm.Release -> {
            val res = content.currentReservation
            res != null && res.canRelease && res.toTargetSnapshot() == confirm.target
        }
    }
}

internal fun formatLibraryDateTime(epochMillis: Long?): String? = epochMillis?.let {
    Instant.ofEpochMilli(it).atZone(libraryCampusZone).format(libraryDateTimeFormatter)
}

@Composable
internal fun libraryCrowdingContainerColor(level: LibraryCrowdingLevel): Color = when (level) {
    LibraryCrowdingLevel.RELAXED -> MaterialTheme.colorScheme.primaryContainer
    LibraryCrowdingLevel.MODERATE -> MaterialTheme.colorScheme.secondaryContainer
    LibraryCrowdingLevel.CROWDED -> MaterialTheme.colorScheme.tertiaryContainer
    LibraryCrowdingLevel.FULL -> MaterialTheme.colorScheme.errorContainer
    LibraryCrowdingLevel.CLOSED -> MaterialTheme.colorScheme.surfaceContainerHigh
}

@Composable
internal fun libraryCrowdingContentColor(level: LibraryCrowdingLevel): Color = when (level) {
    LibraryCrowdingLevel.RELAXED -> MaterialTheme.colorScheme.onPrimaryContainer
    LibraryCrowdingLevel.MODERATE -> MaterialTheme.colorScheme.onSecondaryContainer
    LibraryCrowdingLevel.CROWDED -> MaterialTheme.colorScheme.onTertiaryContainer
    LibraryCrowdingLevel.FULL -> MaterialTheme.colorScheme.onErrorContainer
    LibraryCrowdingLevel.CLOSED -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun seatStatusLabel(status: LibrarySeatStatus): String = when (status) {
    LibrarySeatStatus.AVAILABLE -> "空闲"
    LibrarySeatStatus.OCCUPIED -> "已占"
    LibrarySeatStatus.AWAY -> "暂离"
    LibrarySeatStatus.BOOKED -> "已约"
    LibrarySeatStatus.MY_SEAT -> "我的"
    LibrarySeatStatus.UNAVAILABLE -> "不可用"
}

private fun seatStatusMarker(status: LibrarySeatStatus): String = when (status) {
    LibrarySeatStatus.AVAILABLE -> "空"
    LibrarySeatStatus.OCCUPIED -> "占"
    LibrarySeatStatus.AWAY -> "离"
    LibrarySeatStatus.BOOKED -> "约"
    LibrarySeatStatus.MY_SEAT -> "我"
    LibrarySeatStatus.UNAVAILABLE -> "×"
}

private fun reservationPhaseLabel(phase: LibraryReservationPhase, awayKind: LibraryAwayKind?): String = when (phase) {
    LibraryReservationPhase.PENDING_CHECKIN -> "待签到"
    LibraryReservationPhase.PRERESERVED -> "次日已预选"
    LibraryReservationPhase.CHECKED_IN -> "使用中（已签到）"
    LibraryReservationPhase.AWAY -> when (awayKind) {
        LibraryAwayKind.MEAL -> "用餐暂离（60分钟）"
        LibraryAwayKind.REGULAR -> "普通暂离（30分钟）"
        null -> "暂离保留中"
    }
    LibraryReservationPhase.UNKNOWN -> "状态待核实"
}

private fun mutationActionLabel(action: LibraryMutationAction): String = when (action) {
    LibraryMutationAction.RESERVE_SEAT -> "正在提交选座…"
    LibraryMutationAction.CANCEL_RESERVATION -> "正在取消预约…"
    LibraryMutationAction.HOLD_SEAT_AWAY -> "正在申请暂离…"
    LibraryMutationAction.RELEASE_SEAT -> "正在退座释放…"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySeatPane(
    viewModel: LibraryViewModel,
    onOpenLibraryPortal: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val libraryAlarms = remember(context) {
        (context.applicationContext as? UjsBoxApplication)?.libraryAlarms
    }
    val alarmIssueState = libraryAlarms?.issue?.collectAsStateWithLifecycle()
    var permissionDeniedNotice by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<PendingLibraryConfirm?>(null) }
    var reserveMode by remember { mutableStateOf(LibraryReserveMode.TODAY) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            permissionDeniedNotice = !granted
            if (granted) {
                libraryAlarms?.retry(viewModel.reminderPlan.value)
            }
        },
    )

    fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                permissionDeniedNotice = false
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.onEvent(LibraryUiEvent.LoadInitial)
    }

    // Automatically discard any pending confirmation if auth expires, maintenance starts,
    // a refresh/submission begins, or the target reservation/seat changes.
    LaunchedEffect(state, pendingConfirm) {
        val currentPending = pendingConfirm ?: return@LaunchedEffect
        val latestContent = state as? LibraryUiState.Content
        if (!isPendingConfirmStillValid(currentPending, latestContent)) {
            pendingConfirm = null
        }
    }

    val refreshing = (state as? LibraryUiState.Content)?.isRefreshing == true
    val pullRefreshEnabled = when (val current = state) {
        is LibraryUiState.Error -> current.canRetry
        is LibraryUiState.Maintenance -> false
        else -> true
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            if (pullRefreshEnabled) viewModel.onEvent(LibraryUiEvent.Refresh)
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        when (val current = state) {
            LibraryUiState.Loading -> UjsLoadingSkeleton(itemCount = 4)
            is LibraryUiState.Maintenance -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                UjsMaintenanceStateView(notice = current.notice)
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(
                        onClick = { viewModel.onEvent(LibraryUiEvent.ClearSession) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("清除本地图书馆缓存")
                    }
                }
            }
            is LibraryUiState.AuthRequired -> LibraryAuthRequiredView(
                state = current,
                onRefresh = { viewModel.onEvent(LibraryUiEvent.Refresh) },
                onClearLocal = { viewModel.onEvent(LibraryUiEvent.ClearSession) },
                onOpenLibraryPortal = onOpenLibraryPortal,
            )
            is LibraryUiState.Empty -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                val updated = formatLibraryDateTime(current.updatedAtEpochMillis)
                if (updated != null || current.fromCache) {
                    item(key = "empty_meta") {
                        val parts = buildList {
                            if (updated != null) add("更新于 $updated")
                            if (current.fromCache) add("离线缓存")
                        }
                        Surface(
                            shape = UjsRadius.cardShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = parts.joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(UjsSpacing.md),
                            )
                        }
                    }
                }
                item(key = "empty") {
                    UjsEmptyStateView(
                        iconRes = R.drawable.ic_local_library,
                        title = current.title,
                        description = current.message,
                        actionLabel = "重新查询",
                        onAction = { viewModel.onEvent(LibraryUiEvent.Refresh) },
                    )
                }
            }
            is LibraryUiState.Error -> UjsErrorStateView(
                error = current.error,
                retryLabel = "重试",
                messageOverride = current.message,
                showRetry = current.canRetry,
                onRetry = { viewModel.onEvent(LibraryUiEvent.Retry) },
            )
            is LibraryUiState.Content -> LibraryContentList(
                state = current,
                alarmIssue = alarmIssueState?.value ?: if (permissionDeniedNotice) AlarmIssue.NotificationsOff else null,
                onEvent = viewModel::onEvent,
                onRequestCancel = {
                    val target = current.currentReservation?.takeIf { it.canCancel }?.toTargetSnapshot()
                    if (target != null && !current.isRefreshing && current.mutationState !is LibraryMutationState.Submitting) {
                        pendingConfirm = PendingLibraryConfirm.Cancel(target)
                    }
                },
                onRequestAway = { kind ->
                    val target = current.currentReservation?.takeIf { it.canHoldAway }?.toTargetSnapshot()
                    if (target != null && !current.isRefreshing && current.mutationState !is LibraryMutationState.Submitting) {
                        pendingConfirm = PendingLibraryConfirm.Away(kind, target)
                    }
                },
                onRequestRelease = {
                    val target = current.currentReservation?.takeIf { it.canRelease }?.toTargetSnapshot()
                    if (target != null && !current.isRefreshing && current.mutationState !is LibraryMutationState.Submitting) {
                        pendingConfirm = PendingLibraryConfirm.Release(target)
                    }
                },
                onRequestQuickReserve = { fav ->
                    if (!current.fromCache && !current.isRefreshing && current.currentReservation == null &&
                        current.mutationState !is LibraryMutationState.Submitting) {
                        reserveMode = LibraryReserveMode.TODAY
                        pendingConfirm = PendingLibraryConfirm.Reserve(
                            libId = fav.libId,
                            seatKey = fav.seatKey,
                            hallName = fav.libName,
                            seatDisplayName = fav.seatName.ifBlank { "常用座位" },
                            quickFavorite = true,
                        )
                    }
                },
                onToggleReminderEnabled = { enabled ->
                    if (enabled) requestNotificationPermissionIfNeeded() else permissionDeniedNotice = false
                    viewModel.onEvent(
                        LibraryUiEvent.UpdateReminderSettings(
                            enabled = enabled,
                            leadMinutesBeforeDeadline = current.reminderSettings.leadMinutesBeforeDeadline,
                        ),
                    )
                },
            )
        }
    }

    val contentState = state as? LibraryUiState.Content
    val seatMap = contentState?.seatMapState
    if (seatMap != null) {
        val isSubmitting = contentState.mutationState is LibraryMutationState.Submitting || contentState.isRefreshing
        ModalBottomSheet(
            onDismissRequest = { viewModel.onEvent(LibraryUiEvent.CloseHallSeatMap) },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            LibrarySeatMapSheetContent(
                seatMapState = seatMap,
                hasActiveReservation = contentState.currentReservation != null,
                favoriteSeats = contentState.favoriteSeats,
                isSubmitting = isSubmitting,
                mutationState = contentState.mutationState,
                onRefresh = { viewModel.onEvent(LibraryUiEvent.RefreshSeatMap) },
                onSelectSeat = { key -> viewModel.onEvent(LibraryUiEvent.SelectSeat(key)) },
                onToggleFavoriteSeat = { libId, seatKey ->
                    viewModel.onEvent(LibraryUiEvent.ToggleFavoriteSeat(libId, seatKey))
                },
                onRequestReserveSeat = { hall, seat ->
                    if (!isSubmitting && contentState.currentReservation == null) {
                        reserveMode = LibraryReserveMode.TODAY
                        val displayName = seat.name.ifBlank { "第 ${seat.y + 1} 排 ${seat.x + 1} 列" }
                        pendingConfirm = PendingLibraryConfirm.Reserve(
                            libId = hall.libId,
                            seatKey = seat.key,
                            hallName = hall.name,
                            seatDisplayName = displayName,
                            quickFavorite = false,
                        )
                    }
                },
                onDismissFeedback = { viewModel.onEvent(LibraryUiEvent.DismissMutationFeedback) },
                onClose = { viewModel.onEvent(LibraryUiEvent.CloseHallSeatMap) },
            )
        }
    }

    pendingConfirm?.let { confirm ->
        val canSubmitConfirm = isPendingConfirmStillValid(confirm, contentState)
        LibraryActionConfirmationDialog(
            confirm = confirm,
            reserveMode = reserveMode,
            confirmEnabled = canSubmitConfirm,
            onChangeReserveMode = { reserveMode = it },
            onDismiss = { pendingConfirm = null },
            onConfirm = {
                val latestContent = viewModel.state.value as? LibraryUiState.Content
                if (!isPendingConfirmStillValid(confirm, latestContent)) {
                    pendingConfirm = null
                    return@LibraryActionConfirmationDialog
                }
                when (confirm) {
                    is PendingLibraryConfirm.Reserve -> {
                        if (latestContent?.reminderSettings?.enabled == true) {
                            requestNotificationPermissionIfNeeded()
                        }
                        if (confirm.quickFavorite) {
                            viewModel.onEvent(
                                LibraryUiEvent.QuickReserveFavoriteSeat(confirm.libId, confirm.seatKey, reserveMode),
                            )
                        } else {
                            viewModel.onEvent(
                                LibraryUiEvent.ReserveSeat(confirm.libId, confirm.seatKey, reserveMode),
                            )
                        }
                    }
                    is PendingLibraryConfirm.Cancel -> viewModel.onEvent(LibraryUiEvent.CancelReservation)
                    is PendingLibraryConfirm.Away -> {
                        if (latestContent?.reminderSettings?.enabled == true) {
                            requestNotificationPermissionIfNeeded()
                        }
                        viewModel.onEvent(LibraryUiEvent.HoldSeatAway(confirm.kind))
                    }
                    is PendingLibraryConfirm.Release -> viewModel.onEvent(LibraryUiEvent.ReleaseSeat)
                }
                pendingConfirm = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryActionConfirmationDialog(
    confirm: PendingLibraryConfirm,
    reserveMode: LibraryReserveMode,
    confirmEnabled: Boolean,
    onChangeReserveMode: (LibraryReserveMode) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val title: String
    val body: String
    val confirmLabel: String
    when (confirm) {
        is PendingLibraryConfirm.Reserve -> {
            title = "确认预约座位"
            body = "场馆：${confirm.hallName}\n座位：${confirm.seatDisplayName}\n签到与保留截止时间以图书馆服务端返回为准，请按时到馆刷闸机或扫码签到；次日预选参考时段为 20:00–24:00。"
            confirmLabel = if (reserveMode == LibraryReserveMode.TODAY) "确认当日选座" else "确认次日预选"
        }
        is PendingLibraryConfirm.Cancel -> {
            title = "确认取消预约"
            body = "取消后座位将立即释放给其他读者。是否继续取消本次预约？"
            confirmLabel = "确认取消"
        }
        is PendingLibraryConfirm.Away -> {
            val isMeal = confirm.kind == LibraryAwayKind.MEAL
            title = if (isMeal) "确认申请用餐暂离" else "确认申请普通暂离"
            body = if (isMeal) {
                "用餐暂离参考保留 60 分钟（参考时段 11:30–14:00、17:00–18:30）。每日最多暂离 5 次且间隔 ≥ 20 分钟，实际规则与截止时间以服务端为准。"
            } else {
                "普通暂离参考保留 30 分钟。每日最多暂离 5 次且间隔 ≥ 20 分钟，请在服务端截止时间前返回扫码/入座。"
            }
            confirmLabel = if (isMeal) "确认用餐暂离" else "确认普通暂离"
        }
        is PendingLibraryConfirm.Release -> {
            title = "确认退座释放"
            body = "退座后当前座位将立即释放，避免离馆未退导致违规占座。确认现在退座？"
            confirmLabel = "确认退座"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Text(body, style = MaterialTheme.typography.bodyMedium)
                if (confirm is PendingLibraryConfirm.Reserve) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        FilterChip(
                            selected = reserveMode == LibraryReserveMode.TODAY,
                            onClick = { onChangeReserveMode(LibraryReserveMode.TODAY) },
                            label = { Text("当日选座") },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                        FilterChip(
                            selected = reserveMode == LibraryReserveMode.PRERESERVE,
                            onClick = { onChangeReserveMode(LibraryReserveMode.PRERESERVE) },
                            label = { Text("次日预选 (20:00–24:00)") },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = confirmEnabled,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun LibraryMutationFeedbackBanner(
    mutationState: LibraryMutationState,
    onDismiss: () -> Unit,
) {
    when (mutationState) {
        LibraryMutationState.Idle -> Unit
        is LibraryMutationState.Submitting -> Surface(
            shape = UjsRadius.cardShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(
                    text = mutationActionLabel(mutationState.action),
                    style = MaterialTheme.typography.labelLarge,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        is LibraryMutationState.Succeeded -> Surface(
            shape = UjsRadius.cardShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check_circle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text(
                    text = mutationState.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f).padding(horizontal = UjsSpacing.sm),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.cd_close),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
        is LibraryMutationState.Failed -> {
            val needsRefreshHint = mutationState.error is LibraryActionError.NetworkOrServer
            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.sm, bottom = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_warning),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Column(
                        modifier = Modifier.weight(1f).padding(horizontal = UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = mutationState.error.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        if (needsRefreshHint) {
                            Text(
                                text = "请先下拉刷新核对当前预约状态，切勿重复提交。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.cd_close),
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryAuthRequiredView(
    state: LibraryUiState.AuthRequired,
    onRefresh: () -> Unit,
    onClearLocal: () -> Unit,
    onOpenLibraryPortal: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Surface(
            shape = UjsRadius.cardShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    Surface(
                        shape = UjsRadius.capsuleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Icon(
                            painter = painterResource(
                                if (state.isExpired) R.drawable.ic_warning else R.drawable.ic_local_library,
                            ),
                            contentDescription = null,
                            tint = if (state.isExpired) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(UjsSpacing.md).size(UjsSpacing.xxl),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Text(
                            text = if (state.isExpired) "图书馆座位授权已过期" else "图书馆座位（我去图书馆）",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "独立第三方服务 · 不共享校内统一身份认证",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                state.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                state.authError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = "请前往微信「江苏大学图书馆」公众号「微服务 → 我要找座」查看或预约座位。本应用不提供粘贴微信凭据或自动抢座功能。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Button(
                        onClick = onOpenLibraryPortal,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                        Text("打开校内图书馆", modifier = Modifier.padding(start = UjsSpacing.sm))
                    }
                    OutlinedButton(
                        onClick = onRefresh,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                        Text("重新检查", modifier = Modifier.padding(start = UjsSpacing.sm))
                    }
                    if (state.lastCachedSummary != null) {
                        TextButton(
                            onClick = onClearLocal,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("清除历史缓存")
                        }
                    }
                }
            }
        }

        state.lastCachedSummary?.let { cached ->
            HistoricalCachedOverviewCard(cached = cached)
        }
    }
}

@Composable
private fun HistoricalCachedOverviewCard(cached: LibraryCachedOverview) {
    val updated = formatLibraryDateTime(cached.updatedAtEpochMillis)
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "历史缓存参考（非实时数据）",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = listOfNotNull(
                    updated?.let { "记录于 $it" },
                    "仅匿名场馆统计，不含个人预约状态",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            cached.halls.take(5).forEach { hall ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = hall.name,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (hall.isOpen) "余 ${hall.seatsAvailable}/${hall.seatsTotal} · ${hall.crowding.label}" else "已闭馆",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryContentList(
    state: LibraryUiState.Content,
    alarmIssue: AlarmIssue?,
    onEvent: (LibraryUiEvent) -> Unit,
    onRequestCancel: () -> Unit,
    onRequestAway: (LibraryAwayKind) -> Unit,
    onRequestRelease: () -> Unit,
    onRequestQuickReserve: (FavoriteLibrarySeat) -> Unit,
    onToggleReminderEnabled: (Boolean) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val isBusy = state.mutationState is LibraryMutationState.Submitting || state.isRefreshing
    val hasActiveFilter = state.selectedFloor.isNotBlank() ||
        state.onlyOpenHalls ||
        state.searchQuery.isNotBlank()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = UjsSpacing.lg,
            end = UjsSpacing.lg,
            top = UjsSpacing.xs,
            bottom = UjsSpacing.xxl,
        ),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        if (state.isRefreshing) {
            item(key = "lib_progress") {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        if (state.mutationState != LibraryMutationState.Idle) {
            item(key = "lib_mutation_feedback") {
                LibraryMutationFeedbackBanner(
                    mutationState = state.mutationState,
                    onDismiss = { onEvent(LibraryUiEvent.DismissMutationFeedback) },
                )
            }
        }

        // Overall crowding & seat availability hero card.
        item(key = "lib_overview") {
            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text(
                                text = "可预约余量 ${state.totalAvailableSeats} / ${state.totalReservedSeats} 座",
                                style = MaterialTheme.typography.titleLarge.tabularNumbers(),
                            )
                            Text(
                                text = "开放场馆 ${state.openHallCount} / ${state.allHallCount} 个",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = UjsRadius.capsuleShape,
                            color = libraryCrowdingContainerColor(state.overallCrowding.level),
                        ) {
                            Text(
                                text = state.overallCrowding.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = libraryCrowdingContentColor(state.overallCrowding.level),
                                modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                            )
                        }
                    }

                    val metaParts = buildList {
                        add(state.dataSourceLabel)
                        formatLibraryDateTime(state.updatedAtEpochMillis)?.let { add("更新于 $it") }
                        if (state.fromCache) add("离线缓存")
                    }
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Text(
                        text = state.crowdingDisclaimer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (state.sessionInfo.isExpiringSoon) {
                        val exp = formatLibraryDateTime(state.sessionInfo.expiresAtEpochMillis)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text(
                                text = if (exp != null) "授权即将过期（预计 $exp）" else "授权即将过期，请及时刷新",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }

                    state.inlineWarning?.takeIf { it.isNotBlank() }?.let { warning ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text(
                                text = warning,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }
            }
        }

        // Current reservation status & lifecycle action card.
        if (state.currentReservation != null || state.fromCache) {
            item(key = "lib_reservation") {
                LibraryReservationCard(
                    reservation = state.currentReservation,
                    fromCache = state.fromCache,
                    isSubmitting = isBusy,
                    onRequestCancel = onRequestCancel,
                    onRequestAway = onRequestAway,
                    onRequestRelease = onRequestRelease,
                )
            }
        }

        // Favorite seats quick-reserve card.
        if (state.favoriteSeats.isNotEmpty()) {
            item(key = "lib_favorite_seats") {
                LibraryFavoriteSeatsCard(
                    favoriteSeats = state.favoriteSeats,
                    canQuickReserve = !state.fromCache && state.currentReservation == null && !isBusy,
                    onQuickReserve = onRequestQuickReserve,
                    onRemoveFavorite = { seat ->
                        onEvent(LibraryUiEvent.ToggleFavoriteSeat(seat.libId, seat.seatKey))
                    },
                )
            }
        }

        // Check-in & away return reminder settings card.
        item(key = "lib_reminder_settings") {
            LibraryReminderSettingsCard(
                settings = state.reminderSettings,
                alarmIssue = alarmIssue,
                onToggleEnabled = onToggleReminderEnabled,
                onSelectLeadMinutes = { mins ->
                    onEvent(LibraryUiEvent.UpdateReminderSettings(state.reminderSettings.enabled, mins))
                },
            )
        }

        // Filter bar (always preserved in Content even when filtered list is empty).
        item(key = "lib_filters") {
            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    if (state.availableFloors.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item(key = "floor_all") {
                                FilterChip(
                                    selected = state.selectedFloor.isBlank(),
                                    onClick = { onEvent(LibraryUiEvent.SelectFloor("")) },
                                    label = { Text("全部楼层") },
                                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                                )
                            }
                            items(state.availableFloors, key = { it }) { floor ->
                                FilterChip(
                                    selected = state.selectedFloor == floor,
                                    onClick = { onEvent(LibraryUiEvent.SelectFloor(floor)) },
                                    label = { Text(floor) },
                                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                                )
                            }
                        }
                    }

                    TextField(
                        value = state.searchQuery,
                        onValueChange = { onEvent(LibraryUiEvent.UpdateSearchQuery(it)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("搜索场馆或阅览室") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        onEvent(LibraryUiEvent.UpdateSearchQuery(""))
                                    },
                                    modifier = Modifier.size(UjsTouchTarget.minimum),
                                ) {
                                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_clear_search))
                                }
                            }
                        },
                        shape = UjsRadius.capsuleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        FilterChip(
                            selected = state.onlyOpenHalls,
                            onClick = { onEvent(LibraryUiEvent.ToggleOnlyOpenHalls(!state.onlyOpenHalls)) },
                            label = { Text("仅看开放场馆") },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                        if (hasActiveFilter) {
                            TextButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onEvent(LibraryUiEvent.ClearFilters)
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("重置筛选")
                            }
                        }
                    }
                }
            }
        }

        if (state.halls.isEmpty()) {
            item(key = "lib_filtered_empty") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_search,
                    title = "当前筛选下暂无场馆",
                    description = "可切换楼层、取消“仅看开放场馆”或清空搜索词。",
                    actionLabel = "重置筛选",
                    onAction = { onEvent(LibraryUiEvent.ClearFilters) },
                )
            }
        } else {
            items(state.halls, key = { it.libId }) { hall ->
                LibraryHallCard(
                    hall = hall,
                    isFavorite = hall.libId in state.favoriteHallIds,
                    onOpenSeatMap = { onEvent(LibraryUiEvent.OpenHallSeatMap(hall.libId)) },
                    onToggleFavorite = { onEvent(LibraryUiEvent.ToggleFavoriteHall(hall.libId)) },
                )
            }
        }

        item(key = "lib_clear_footer") {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = UjsSpacing.sm),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(
                    onClick = { onEvent(LibraryUiEvent.ClearSession) },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("清除本地图书馆数据与会话")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryReservationCard(
    reservation: LibraryReservationSummary?,
    fromCache: Boolean,
    isSubmitting: Boolean,
    onRequestCancel: () -> Unit,
    onRequestAway: (LibraryAwayKind) -> Unit,
    onRequestRelease: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = UjsRadius.cardShape,
        color = if (reservation != null) colors.secondaryContainer else colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "我的当前预约",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (reservation != null) colors.onSecondaryContainer else colors.onSurfaceVariant,
                )
                if (reservation != null) {
                    Surface(
                        shape = UjsRadius.smallShape,
                        color = colors.surfaceContainerHigh,
                    ) {
                        Text(
                            text = reservationPhaseLabel(reservation.phase, reservation.awayKind),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurface,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
            }
            if (reservation != null) {
                Text(
                    text = reservation.summary,
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    color = colors.onSecondaryContainer,
                )
                val formattedDeadline = formatLibraryDateTime(reservation.deadlineEpochMillis)
                    ?: reservation.deadlineText?.takeIf { it.isNotBlank() }
                val extra = listOfNotNull(
                    reservation.timeText?.takeIf { it.isNotBlank() },
                    formattedDeadline?.let { "截止 $it" },
                )
                if (extra.isNotEmpty()) {
                    Text(
                        text = extra.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = colors.onSecondaryContainer,
                    )
                }
                if (reservation.phase == LibraryReservationPhase.PENDING_CHECKIN ||
                    reservation.phase == LibraryReservationPhase.PRERESERVED ||
                    reservation.phase == LibraryReservationPhase.AWAY
                ) {
                    Text(
                        text = "请本人到馆刷闸机或扫阅览室二维码完成签到/返回，完成后下拉刷新核对。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSecondaryContainer,
                    )
                }
                if (reservation.canCancel || reservation.canHoldAway || reservation.canRelease) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        if (reservation.canCancel) {
                            OutlinedButton(
                                onClick = onRequestCancel,
                                enabled = !isSubmitting,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("取消预约")
                            }
                        }
                        if (reservation.canHoldAway) {
                            OutlinedButton(
                                onClick = { onRequestAway(LibraryAwayKind.REGULAR) },
                                enabled = !isSubmitting,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("普通暂离 (30分)")
                            }
                            OutlinedButton(
                                onClick = { onRequestAway(LibraryAwayKind.MEAL) },
                                enabled = !isSubmitting,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("用餐暂离 (60分)")
                            }
                        }
                        if (reservation.canRelease) {
                            Button(
                                onClick = onRequestRelease,
                                enabled = !isSubmitting,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("退座释放")
                            }
                        }
                    }
                }
            } else if (fromCache) {
                Text(
                    text = "离线缓存不包含本人预约记录，请在线刷新后核实。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LibraryFavoriteSeatsCard(
    favoriteSeats: List<FavoriteLibrarySeat>,
    canQuickReserve: Boolean,
    onQuickReserve: (FavoriteLibrarySeat) -> Unit,
    onRemoveFavorite: (FavoriteLibrarySeat) -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "常用座位（单次确认选座）",
                style = MaterialTheme.typography.titleSmall,
            )
            favoriteSeats.forEachIndexed { index, seat ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = "${seat.libName} · ${seat.seatName.ifBlank { "常用座位" }}",
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val tags = buildList {
                            if (seat.floor.isNotBlank()) add(seat.floor)
                            if (seat.hasPower) add("电源")
                            if (seat.nearWindow) add("靠窗")
                        }
                        if (tags.isNotEmpty()) {
                            Text(
                                text = tags.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onQuickReserve(seat) },
                        enabled = canQuickReserve,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("选座")
                    }
                    IconButton(
                        onClick = { onRemoveFavorite(seat) },
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_star),
                            contentDescription = "取消收藏常用座位",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryReminderSettingsCard(
    settings: LibraryReminderSettings,
    alarmIssue: AlarmIssue?,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectLeadMinutes: (Int) -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text("到馆签到与暂离返回提醒", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "本机本地通知提醒，避免超时未签到或未返座触发违约。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }
            if (settings.enabled) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    listOf(5, 10, 15, 20, 25).forEach { mins ->
                        FilterChip(
                            selected = settings.leadMinutesBeforeDeadline == mins,
                            onClick = { onSelectLeadMinutes(mins) },
                            label = { Text("提前 $mins 分钟", style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                    }
                }
                if (settings.leadMinutesBeforeDeadline > 5) {
                    Text(
                        text = "将在截止前 ${settings.leadMinutesBeforeDeadline} 分钟提醒，并在截止前 5 分钟追加最后提醒。",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (alarmIssue != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_warning),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                        Text(
                            text = when (alarmIssue) {
                                AlarmIssue.NotificationsOff -> "系统通知未开启或被拒绝，签到提醒当前无法送达，请在系统设置中允许通知。"
                                AlarmIssue.SchedulingFailed -> "本地提醒调度失败，请下拉刷新或重新切换提醒开关。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryHallCard(
    hall: LibraryHallSummary,
    isFavorite: Boolean,
    onOpenSeatMap: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpenSeatMap,
        shape = UjsRadius.cardShape,
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(
                start = UjsSpacing.lg,
                end = UjsSpacing.xs,
                top = UjsSpacing.sm,
                bottom = UjsSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Text(
                            text = hall.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = UjsRadius.smallShape,
                            color = libraryCrowdingContainerColor(hall.crowding.level),
                        ) {
                            Text(
                                text = hall.crowding.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = libraryCrowdingContentColor(hall.crowding.level),
                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                            )
                        }
                    }
                    val seatHeadline = if (hall.isOpen) {
                        "剩余 ${hall.seatsAvailable} 座 · 预约总座 ${hall.seatsTotal}"
                    } else {
                        "当前闭馆"
                    }
                    Text(
                        text = seatHeadline,
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = if (hall.isOpen) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
                IconToggleButton(
                    checked = isFavorite,
                    onCheckedChange = { onToggleFavorite() },
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        checkedContainerColor = colors.primaryContainer,
                        checkedContentColor = colors.onPrimaryContainer,
                    ),
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(if (isFavorite) R.drawable.ic_star else R.drawable.ic_star_outline),
                        contentDescription = if (isFavorite) "取消收藏${hall.name}" else "收藏${hall.name}",
                    )
                }
            }
            val meta = buildList {
                if (hall.floor.isNotBlank()) add(hall.floor)
                if (hall.isOpen) {
                    hall.crowding.reservedOccupancyPercent?.let { add("预约区占用 $it%") }
                    add("已占 ${hall.seatsUsed}")
                    if (hall.seatsLeave > 0) add("暂离 ${hall.seatsLeave}")
                }
                add("点此打开座位图")
            }
            Text(
                text = meta.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(end = UjsSpacing.md),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibrarySeatMapSheetContent(
    seatMapState: LibrarySeatMapUiState,
    hasActiveReservation: Boolean,
    favoriteSeats: List<FavoriteLibrarySeat>,
    isSubmitting: Boolean,
    mutationState: LibraryMutationState,
    onRefresh: () -> Unit,
    onSelectSeat: (String?) -> Unit,
    onToggleFavoriteSeat: (Int, String) -> Unit,
    onRequestReserveSeat: (LibraryHallSummary, LibrarySeatCell) -> Unit,
    onDismissFeedback: () -> Unit,
    onClose: () -> Unit,
) {
    val hall = when (seatMapState) {
        is LibrarySeatMapUiState.Loading -> seatMapState.hall
        is LibrarySeatMapUiState.Error -> seatMapState.hall
        is LibrarySeatMapUiState.Content -> seatMapState.hall
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = hall.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = listOfNotNull(
                        hall.floor.takeIf { it.isNotBlank() },
                        "座位图",
                        hall.crowding.label,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val canRefreshMap = (seatMapState as? LibrarySeatMapUiState.Error)?.canRetry != false
            if (canRefreshMap) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_close))
            }
        }

        if (mutationState != LibraryMutationState.Idle) {
            LibraryMutationFeedbackBanner(
                mutationState = mutationState,
                onDismiss = onDismissFeedback,
            )
        }

        when (seatMapState) {
            is LibrarySeatMapUiState.Loading -> UjsLoadingSkeleton(itemCount = 3)
            is LibrarySeatMapUiState.Error -> UjsErrorStateView(
                error = seatMapState.error,
                retryLabel = "重试加载座位图",
                messageOverride = seatMapState.message,
                showRetry = seatMapState.canRetry,
                onRetry = onRefresh,
            )
            is LibrarySeatMapUiState.Content -> {
                if (seatMapState.isRefreshing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val updated = formatLibraryDateTime(seatMapState.updatedAtEpochMillis)
                val mapMeta = buildList {
                    if (updated != null) add("座位图更新于 $updated")
                    if (seatMapState.fromCache) add("离线缓存（不含本人高亮，暂不可选座）")
                    add("${seatMapState.layout.rows} 行 × ${seatMapState.layout.cols} 列")
                }
                Text(
                    text = mapMeta.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Legend with dual color + symbol coding.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    listOf(
                        LibrarySeatStatus.AVAILABLE,
                        LibrarySeatStatus.OCCUPIED,
                        LibrarySeatStatus.AWAY,
                        LibrarySeatStatus.BOOKED,
                        LibrarySeatStatus.MY_SEAT,
                        LibrarySeatStatus.UNAVAILABLE,
                    ).forEach { status ->
                        SeatLegendChip(status = status)
                    }
                }

                SeatMapGrid(
                    layout = seatMapState.layout,
                    selectedSeatKey = seatMapState.selectedSeatKey,
                    onSelectSeat = onSelectSeat,
                )

                val selectedSeat = remember(seatMapState.layout, seatMapState.selectedSeatKey) {
                    seatMapState.selectedSeatKey?.let { key ->
                        seatMapState.layout.seats.firstOrNull { it.key == key && it.cellKind == LibraryCellKind.SEAT }
                    }
                }
                if (selectedSeat != null) {
                    val isFavSeat = favoriteSeats.any {
                        it.libId == hall.libId && it.seatKey == selectedSeat.key
                    }
                    SelectedSeatInspector(
                        hall = hall,
                        seat = selectedSeat,
                        fromCache = seatMapState.fromCache,
                        hasActiveReservation = hasActiveReservation,
                        isFavoriteSeat = isFavSeat,
                        isSubmitting = isSubmitting,
                        onReserve = { onRequestReserveSeat(hall, selectedSeat) },
                        onToggleFavorite = { onToggleFavoriteSeat(hall.libId, selectedSeat.key) },
                        onClear = { onSelectSeat(null) },
                    )
                } else {
                    Text(
                        text = "点击任意座位可查看详情、收藏常用座位或单次确认预约。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.size(UjsSpacing.lg))
    }
}

@Composable
private fun SeatLegendChip(status: LibrarySeatStatus) {
    val (bg, fg) = seatColors(status)
    Surface(
        shape = UjsRadius.smallShape,
        color = bg,
    ) {
        Text(
            text = "${seatStatusMarker(status)} ${seatStatusLabel(status)}",
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        )
    }
}

@Composable
private fun seatColors(status: LibrarySeatStatus): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when (status) {
        LibrarySeatStatus.AVAILABLE -> colors.primaryContainer to colors.onPrimaryContainer
        LibrarySeatStatus.OCCUPIED -> colors.surfaceContainerHigh to colors.onSurfaceVariant
        LibrarySeatStatus.AWAY -> colors.tertiaryContainer to colors.onTertiaryContainer
        LibrarySeatStatus.BOOKED -> colors.secondaryContainer to colors.onSecondaryContainer
        LibrarySeatStatus.MY_SEAT -> colors.primary to colors.onPrimary
        LibrarySeatStatus.UNAVAILABLE -> colors.surfaceContainer to colors.outline
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeatMapGrid(
    layout: LibrarySeatLayout,
    selectedSeatKey: String?,
    onSelectSeat: (String?) -> Unit,
) {
    val nonAisle = remember(layout) {
        layout.seats.filter { it.cellKind != LibraryCellKind.AISLE && it.x >= 0 && it.y >= 0 }
    }
    val bounds = remember(nonAisle) {
        if (nonAisle.isEmpty()) null else {
            val minRow = nonAisle.minOf { it.y }
            val maxRow = nonAisle.maxOf { it.y }
            val minCol = nonAisle.minOf { it.x }
            val maxCol = nonAisle.maxOf { it.x }
            intArrayOf(minRow, maxRow, minCol, maxCol)
        }
    }
    val canRender2D = bounds != null &&
        (bounds[1] - bounds[0] + 1) <= 60 &&
        (bounds[3] - bounds[2] + 1) <= 60

    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (bounds == null) {
            Text(
                text = "当前场馆暂无可展示的座位坐标。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(UjsSpacing.md),
            )
        } else if (!canRender2D) {
            val seatCells = remember(nonAisle) { nonAisle.filter { it.cellKind == LibraryCellKind.SEAT } }
            Column(
                modifier = Modifier.padding(UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Text(
                    text = "场馆布局跨度较大，已自动切换为紧凑座位列表（共 ${seatCells.size} 座）。",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    seatCells.take(300).forEach { cell ->
                        SeatGridCell(
                            cell = cell,
                            selected = cell.key == selectedSeatKey,
                            onSelect = { onSelectSeat(if (cell.key == selectedSeatKey) null else cell.key) },
                        )
                    }
                }
            }
        } else {
            val byCoord = remember(nonAisle) { nonAisle.associateBy { it.y to it.x } }
            Column(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                for (row in bounds[0]..bounds[1]) {
                    Row(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        for (col in bounds[2]..bounds[3]) {
                            val cell = byCoord[row to col]
                            SeatGridCell(
                                cell = cell,
                                selected = cell != null && cell.cellKind == LibraryCellKind.SEAT && cell.key == selectedSeatKey,
                                onSelect = {
                                    if (cell != null && cell.cellKind == LibraryCellKind.SEAT) {
                                        onSelectSeat(if (cell.key == selectedSeatKey) null else cell.key)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeatGridCell(
    cell: LibrarySeatCell?,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    if (cell == null || cell.cellKind == LibraryCellKind.AISLE) {
        Spacer(modifier = Modifier.size(UjsTouchTarget.minimum))
        return
    }
    if (cell.cellKind != LibraryCellKind.SEAT) {
        val label = when (cell.cellKind) {
            LibraryCellKind.DESK -> "桌"
            LibraryCellKind.WALL -> "墙"
            else -> "·"
        }
        Surface(
            shape = UjsRadius.smallShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(UjsTouchTarget.minimum),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    val (bg, fg) = seatColors(cell.seatStatus)
    val badge = buildString {
        append(seatStatusMarker(cell.seatStatus))
        if (cell.hasPower) append("⚡")
    }
    val cellDesc = buildList {
        add(cell.name.ifBlank { "第 ${cell.y + 1} 排 ${cell.x + 1} 列" })
        add(seatStatusLabel(cell.seatStatus))
        if (cell.hasPower) add("有电源")
        if (cell.nearWindow) add("靠窗")
    }.joinToString("，")

    Surface(
        onClick = onSelect,
        shape = UjsRadius.smallShape,
        color = bg,
        border = if (selected) BorderStroke(UjsSpacing.xs / 2, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .size(UjsTouchTarget.minimum)
            .semantics { contentDescription = cellDesc },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(UjsSpacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = cell.name.ifBlank { seatStatusMarker(cell.seatStatus) },
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedSeatInspector(
    hall: LibraryHallSummary,
    seat: LibrarySeatCell,
    fromCache: Boolean,
    hasActiveReservation: Boolean,
    isFavoriteSeat: Boolean,
    isSubmitting: Boolean,
    onReserve: () -> Unit,
    onToggleFavorite: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val seatDisplayName = seat.name.ifBlank { "第 ${seat.y + 1} 排 ${seat.x + 1} 列" }
                Text(
                    text = "座位 $seatDisplayName · ${seatStatusLabel(seat.seatStatus)}",
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                )
                TextButton(
                    onClick = onClear,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消选中")
                }
            }
            val attrs = buildList {
                if (seat.hasPower) add("带电源插座")
                if (seat.nearWindow) add("靠窗")
                if (isEmpty()) add("常规座位")
            }
            Text(
                text = attrs.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (fromCache) {
                Text(
                    text = "离线缓存座位图不支持选座或收藏，请先点击右上角在线刷新。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val canReserve = hall.isOpen && seat.seatStatus == LibrarySeatStatus.AVAILABLE && !hasActiveReservation
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Button(
                        onClick = onReserve,
                        enabled = canReserve && !isSubmitting,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(
                            when {
                                hasActiveReservation -> "已有生效预约"
                                !hall.isOpen -> "场馆已闭馆"
                                seat.seatStatus != LibrarySeatStatus.AVAILABLE -> "该座位不可选"
                                else -> "预约此座"
                            },
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleFavorite,
                        enabled = !isSubmitting,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(if (isFavoriteSeat) R.drawable.ic_star else R.drawable.ic_star_outline),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                        Text(
                            text = if (isFavoriteSeat) "取消常用座位" else "收藏常用座位",
                            modifier = Modifier.padding(start = UjsSpacing.xs),
                        )
                    }
                }
            }
        }
    }
}
