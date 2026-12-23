import SwiftUI
@preconcurrency import UJSBoxShared

enum LibraryDateFormatting {
    private static let campusTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current

    static func dateTimeText(_ epochMillis: KotlinLong?) -> String? {
        guard let epochMillis else { return nil }
        return dateTimeText(epochMillis.int64Value)
    }

    static func dateTimeText(_ epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "M月d日 HH:mm"
        return formatter.string(from: date)
    }
}

private struct ReservationTargetSnapshot: Equatable {
    let libId: Int32
    let seatKey: String?
    let phase: LibraryReservationPhase
    let deadlineEpochMillis: Int64?
}

private extension LibraryReservationSummary {
    var targetSnapshot: ReservationTargetSnapshot {
        ReservationTargetSnapshot(
            libId: libId,
            seatKey: seatKey,
            phase: phase,
            deadlineEpochMillis: deadlineEpochMillis?.int64Value
        )
    }
}

private enum PendingLibraryConfirm: Identifiable {
    case reserve(libId: Int32, seatKey: String, hallName: String, seatDisplayName: String, quickFavorite: Bool)
    case cancel(ReservationTargetSnapshot)
    case away(LibraryAwayKind, ReservationTargetSnapshot)
    case release(ReservationTargetSnapshot)

    var id: String {
        switch self {
        case .reserve(let libId, let seatKey, _, _, let quick): "reserve_\(libId)_\(seatKey)_\(quick)"
        case .cancel: "cancel"
        case .away(let kind, _): "away_\(kind)"
        case .release: "release"
        }
    }
}

private func isPendingConfirmValid(_ confirm: PendingLibraryConfirm, in content: LibraryUiStateContent?) -> Bool {
    guard let content, !content.fromCache, !content.isRefreshing else { return false }
    if case .submitting = onEnum(of: content.mutationState) { return false }
    switch confirm {
    case .reserve(let libId, let seatKey, _, _, let quickFavorite):
        guard content.currentReservation == nil else { return false }
        if quickFavorite {
            return content.favoriteSeats.contains { $0.libId == libId && $0.seatKey == seatKey }
        }
        guard let mapState = content.seatMapState,
              case .content(let map) = onEnum(of: mapState),
              !map.fromCache,
              !map.isRefreshing,
              map.hall.libId == libId,
              map.hall.isOpen else { return false }
        return map.layout.seats.contains {
            $0.key == seatKey && $0.cellKind == .seat && $0.seatStatus == .available
        }
    case .cancel(let target):
        guard let res = content.currentReservation else { return false }
        return res.canCancel && res.targetSnapshot == target
    case .away(_, let target):
        guard let res = content.currentReservation else { return false }
        return res.canHoldAway && res.targetSnapshot == target
    case .release(let target):
        guard let res = content.currentReservation else { return false }
        return res.canRelease && res.targetSnapshot == target
    }
}

private func libraryCrowdingTint(_ level: LibraryCrowdingLevel) -> Color {
    switch level {
    case .relaxed: UjsSemanticColors.successTint
    case .moderate: Color.accentColor
    case .crowded: UjsSemanticColors.warningTint
    case .full: UjsSemanticColors.dangerTint
    case .closed: Color.secondary
    }
}

private func seatStatusLabel(_ status: LibrarySeatStatus) -> String {
    switch status {
    case .available: "空闲"
    case .occupied: "已占"
    case .away: "暂离"
    case .booked: "已约"
    case .mySeat: "我的"
    case .unavailable: "不可用"
    }
}

private func seatStatusMarker(_ status: LibrarySeatStatus) -> String {
    switch status {
    case .available: "空"
    case .occupied: "占"
    case .away: "离"
    case .booked: "约"
    case .mySeat: "我"
    case .unavailable: "×"
    }
}

private func seatStatusTint(_ status: LibrarySeatStatus) -> Color {
    switch status {
    case .available: UjsSemanticColors.successTint
    case .occupied: Color.secondary
    case .away: UjsSemanticColors.warningTint
    case .booked: Color.indigo
    case .mySeat: Color.accentColor
    case .unavailable: Color.secondary
    }
}

private func reservationPhaseLabel(_ phase: LibraryReservationPhase, awayKind: LibraryAwayKind?) -> String {
    switch phase {
    case .pendingCheckin: "待签到"
    case .prereserved: "次日已预选"
    case .checkedIn: "使用中（已签到）"
    case .away:
        switch awayKind {
        case .meal: "用餐暂离（60分钟）"
        case .regular: "普通暂离（30分钟）"
        case nil: "暂离保留中"
        }
    case .unknown: "状态待核实"
    }
}

private func mutationActionLabel(_ action: LibraryMutationAction) -> String {
    switch action {
    case .reserveSeat: "正在提交选座…"
    case .cancelReservation: "正在取消预约…"
    case .holdSeatAway: "正在申请暂离…"
    case .releaseSeat: "正在退座释放…"
    }
}

struct LibrarySeatView: View {
    @Environment(UjsSession.self) private var session
    let onOpenLibraryPortal: () -> Void

    @State private var state: LibraryUiState = LibraryUiStateLoading.shared
    @State private var pendingConfirm: PendingLibraryConfirm?
    @State private var reserveMode: LibraryReserveMode = .today

    private var contentState: LibraryUiStateContent? {
        if case .content(let value) = onEnum(of: state) {
            return value
        }
        return nil
    }

    private var activeSeatMap: LibrarySeatMapUiState? {
        contentState?.seatMapState
    }

    var body: some View {
        Group {
            switch onEnum(of: state) {
            case .loading:
                ScrollView {
                    UjsLoadingSkeletonView(count: 4)
                }
                .background(UjsSemanticColors.surfaceGrouped)

            case .maintenance(let value):
                VStack(spacing: UjsSpacing.md) {
                    UjsMaintenanceStateView(notice: value.notice)
                    Button("清除本地图书馆缓存") {
                        session.libraryViewModel.onEvent(event: LibraryUiEventClearSession.shared)
                    }
                    .font(.footnote)
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(UjsSemanticColors.surfaceGrouped)

            case .authRequired(let value):
                LibraryAuthRequiredCardView(
                    state: value,
                    onRefresh: { session.libraryViewModel.onEvent(event: LibraryUiEventRefresh.shared) },
                    onClearLocal: { session.libraryViewModel.onEvent(event: LibraryUiEventClearSession.shared) },
                    onOpenLibraryPortal: onOpenLibraryPortal
                )

            case .empty(let value):
                VStack(spacing: UjsSpacing.md) {
                    let updated = LibraryDateFormatting.dateTimeText(value.updatedAtEpochMillis)
                    if updated != nil || value.fromCache {
                        let parts: [String] = [
                            updated.map { "更新于 \($0)" },
                            value.fromCache ? "离线缓存" : nil
                        ].compactMap { $0 }
                        Text(parts.joined(separator: " · "))
                            .font(.footnote.weight(.medium))
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.md)
                            .background(
                                UjsSemanticColors.surfaceSecondary,
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.top, UjsSpacing.md)
                    }
                    UjsEmptyStateView(
                        systemImage: "books.vertical",
                        title: value.title,
                        description: value.message,
                        actionTitle: "重新查询"
                    ) {
                        session.libraryViewModel.onEvent(event: LibraryUiEventRefresh.shared)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(UjsSemanticColors.surfaceGrouped)

            case .error(let value):
                UjsErrorStateView(
                    error: value.error,
                    retryLabel: "重试",
                    messageOverride: value.message,
                    showRetry: value.canRetry
                ) {
                    session.libraryViewModel.onEvent(event: LibraryUiEventRetry.shared)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(UjsSemanticColors.surfaceGrouped)

            case .content(let value):
                LibraryContentScrollView(
                    content: value,
                    reminderIssue: session.libraryNotifications.issue,
                    onEvent: { session.libraryViewModel.onEvent(event: $0) },
                    onRequestCancel: {
                        guard let res = value.currentReservation, res.canCancel, !value.isRefreshing else { return }
                        if case .submitting = onEnum(of: value.mutationState) { return }
                        pendingConfirm = .cancel(res.targetSnapshot)
                    },
                    onRequestAway: { kind in
                        guard let res = value.currentReservation, res.canHoldAway, !value.isRefreshing else { return }
                        if case .submitting = onEnum(of: value.mutationState) { return }
                        pendingConfirm = .away(kind, res.targetSnapshot)
                    },
                    onRequestRelease: {
                        guard let res = value.currentReservation, res.canRelease, !value.isRefreshing else { return }
                        if case .submitting = onEnum(of: value.mutationState) { return }
                        pendingConfirm = .release(res.targetSnapshot)
                    },
                    onRequestQuickReserve: { fav in
                        guard !value.fromCache, !value.isRefreshing, value.currentReservation == nil else { return }
                        if case .submitting = onEnum(of: value.mutationState) { return }
                        reserveMode = .today
                        pendingConfirm = .reserve(
                            libId: fav.libId,
                            seatKey: fav.seatKey,
                            hallName: fav.libName,
                            seatDisplayName: fav.seatName.isEmpty ? "常用座位" : fav.seatName,
                            quickFavorite: true
                        )
                    },
                    onToggleReminderEnabled: { enabled in
                        if enabled && !session.isFixtureSession {
                            Task { await session.libraryNotifications.requestPermissionAndRetry() }
                        }
                        session.libraryViewModel.onEvent(
                            event: LibraryUiEventUpdateReminderSettings(
                                enabled: enabled,
                                leadMinutesBeforeDeadline: value.reminderSettings.leadMinutesBeforeDeadline
                            )
                        )
                    }
                )
            }
        }
        .task {
            for await next in session.libraryViewModel.state {
                guard !Task.isCancelled else { return }
                state = next
                if let pending = pendingConfirm {
                    let nextContent: LibraryUiStateContent? = {
                        if case .content(let value) = onEnum(of: next) { return value }
                        return nil
                    }()
                    if !isPendingConfirmValid(pending, in: nextContent) {
                        pendingConfirm = nil
                    }
                }
            }
        }
        .task {
            session.libraryViewModel.onEvent(event: LibraryUiEventLoadInitial.shared)
        }
        .sheet(
            isPresented: Binding(
                get: { activeSeatMap != nil },
                set: { presented in
                    if !presented {
                        session.libraryViewModel.onEvent(event: LibraryUiEventCloseHallSeatMap.shared)
                    }
                }
            )
        ) {
            if let seatMap = activeSeatMap, let content = contentState {
                let isBusy: Bool = {
                    if content.isRefreshing { return true }
                    if case .submitting = onEnum(of: content.mutationState) { return true }
                    return false
                }()
                LibrarySeatMapSheetView(
                    seatMapState: seatMap,
                    hasActiveReservation: content.currentReservation != nil,
                    favoriteSeats: content.favoriteSeats,
                    isSubmitting: isBusy,
                    mutationState: content.mutationState,
                    onRefresh: { session.libraryViewModel.onEvent(event: LibraryUiEventRefreshSeatMap.shared) },
                    onSelectSeat: { key in session.libraryViewModel.onEvent(event: LibraryUiEventSelectSeat(seatKey: key)) },
                    onToggleFavoriteSeat: { libId, seatKey in
                        session.libraryViewModel.onEvent(
                            event: LibraryUiEventToggleFavoriteSeat(libId: libId, seatKey: seatKey)
                        )
                    },
                    onRequestReserveSeat: { hall, seat, mode in
                        guard let latest = contentState,
                              isPendingConfirmValid(
                                .reserve(
                                    libId: hall.libId,
                                    seatKey: seat.key,
                                    hallName: hall.name,
                                    seatDisplayName: seat.name,
                                    quickFavorite: false
                                ),
                                in: latest
                              ) else { return }
                        if latest.reminderSettings.enabled && !session.isFixtureSession {
                            Task { await session.libraryNotifications.requestPermissionAndRetry() }
                        }
                        session.libraryViewModel.onEvent(
                            event: LibraryUiEventReserveSeat(
                                libId: hall.libId,
                                seatKey: seat.key,
                                mode: mode
                            )
                        )
                    },
                    onDismissFeedback: {
                        session.libraryViewModel.onEvent(event: LibraryUiEventDismissMutationFeedback.shared)
                    },
                    onClose: { session.libraryViewModel.onEvent(event: LibraryUiEventCloseHallSeatMap.shared) }
                )
            }
        }
        .sheet(item: $pendingConfirm) { confirm in
            LibraryConfirmActionSheet(
                confirm: confirm,
                reserveMode: $reserveMode,
                confirmEnabled: isPendingConfirmValid(confirm, in: contentState),
                onConfirm: {
                    guard let latest = contentState, isPendingConfirmValid(confirm, in: latest) else {
                        pendingConfirm = nil
                        return
                    }
                    switch confirm {
                    case .reserve(let libId, let seatKey, _, _, let quickFavorite):
                        if latest.reminderSettings.enabled && !session.isFixtureSession {
                            Task { await session.libraryNotifications.requestPermissionAndRetry() }
                        }
                        if quickFavorite {
                            session.libraryViewModel.onEvent(
                                event: LibraryUiEventQuickReserveFavoriteSeat(
                                    libId: libId,
                                    seatKey: seatKey,
                                    mode: reserveMode
                                )
                            )
                        } else {
                            session.libraryViewModel.onEvent(
                                event: LibraryUiEventReserveSeat(
                                    libId: libId,
                                    seatKey: seatKey,
                                    mode: reserveMode
                                )
                            )
                        }
                    case .cancel:
                        session.libraryViewModel.onEvent(event: LibraryUiEventCancelReservation.shared)
                    case .away(let kind, _):
                        if latest.reminderSettings.enabled && !session.isFixtureSession {
                            Task { await session.libraryNotifications.requestPermissionAndRetry() }
                        }
                        session.libraryViewModel.onEvent(event: LibraryUiEventHoldSeatAway(awayKind: kind))
                    case .release:
                        session.libraryViewModel.onEvent(event: LibraryUiEventReleaseSeat.shared)
                    }
                    pendingConfirm = nil
                },
                onCancel: { pendingConfirm = nil }
            )
        }
    }
}

private struct LibraryConfirmActionSheet: View {
    let confirm: PendingLibraryConfirm
    @Binding var reserveMode: LibraryReserveMode
    let confirmEnabled: Bool
    let onConfirm: () -> Void
    let onCancel: () -> Void

    private var titleText: String {
        switch confirm {
        case .reserve: "确认预约座位"
        case .cancel: "确认取消预约"
        case .away(let kind, _): kind == .meal ? "确认申请用餐暂离" : "确认申请普通暂离"
        case .release: "确认退座释放"
        }
    }

    private var bodyText: String {
        switch confirm {
        case .reserve(_, _, let hallName, let seatDisplay, _):
            return "场馆：\(hallName)\n座位：\(seatDisplay)\n签到与保留截止时间以图书馆服务端返回为准，请按时到馆刷闸机或扫码签到；次日预选参考时段为 20:00–24:00。"
        case .cancel:
            return "取消后座位将立即释放给其他读者。是否继续取消本次预约？"
        case .away(let kind, _):
            if kind == .meal {
                return "用餐暂离参考保留 60 分钟（参考时段 11:30–14:00、17:00–18:30）。每日最多暂离 5 次且间隔 ≥ 20 分钟，实际规则与截止时间以服务端为准。"
            }
            return "普通暂离参考保留 30 分钟。每日最多暂离 5 次且间隔 ≥ 20 分钟，请在服务端截止时间前返回扫码/入座。"
        case .release:
            return "退座后当前座位将立即释放，避免离馆未退导致违规占座。确认现在退座？"
        }
    }

    private var confirmButtonText: String {
        switch confirm {
        case .reserve: reserveMode == .today ? "确认当日选座" : "确认次日预选"
        case .cancel: "确认取消"
        case .away(let kind, _): kind == .meal ? "确认用餐暂离" : "确认普通暂离"
        case .release: "确认退座"
        }
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                Text(bodyText)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                if case .reserve = confirm {
                    Picker("预约模式", selection: $reserveMode) {
                        Text("当日选座").tag(LibraryReserveMode.today)
                        Text("次日预选 (20:00–24:00)").tag(LibraryReserveMode.prereserve)
                    }
                    .pickerStyle(.segmented)
                }

                Spacer(minLength: 0)

                HStack(spacing: UjsSpacing.md) {
                    Button("取消", action: onCancel)
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    Button(confirmButtonText, action: onConfirm)
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        .disabled(!confirmEnabled)
                }
            }
            .privacySensitive()
            .padding(UjsSpacing.lg)
            .navigationTitle(titleText)
            .navigationBarTitleDisplayMode(.inline)
        }
        .presentationDetents([.medium])
    }
}

private struct LibraryMutationBannerView: View {
    let mutationState: LibraryMutationState
    let onDismiss: () -> Void

    var body: some View {
        switch onEnum(of: mutationState) {
        case .idle:
            EmptyView()
        case .submitting(let value):
            HStack(spacing: UjsSpacing.sm) {
                ProgressView()
                Text(mutationActionLabel(value.action))
                    .font(.footnote.weight(.medium))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(UjsSpacing.md)
            .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
        case .succeeded(let value):
            HStack(spacing: UjsSpacing.sm) {
                Image(systemName: "checkmark.circle")
                    .foregroundStyle(UjsSemanticColors.successTint)
                Text(value.message)
                    .font(.footnote)
                Spacer(minLength: 0)
                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.semibold))
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("关闭提示")
            }
            .padding(.leading, UjsSpacing.md)
            .background(UjsSemanticColors.successTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
        case .failed(let value):
            let isNetworkError: Bool = {
                if case .networkOrServer = onEnum(of: value.error) { return true }
                return false
            }()
            HStack(alignment: .top, spacing: UjsSpacing.sm) {
                Image(systemName: "exclamationmark.triangle")
                    .foregroundStyle(UjsSemanticColors.dangerTint)
                    .padding(.top, UjsSpacing.xs)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(value.error.message)
                        .font(.footnote)
                    if isNetworkError {
                        Text("请先下拉刷新核对当前预约状态，切勿重复提交。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.semibold))
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("关闭错误提示")
            }
            .padding(.leading, UjsSpacing.md)
            .padding(.vertical, UjsSpacing.xs)
            .background(UjsSemanticColors.dangerTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
        }
    }
}

private struct LibraryAuthRequiredCardView: View {
    let state: LibraryUiStateAuthRequired
    let onRefresh: () -> Void
    let onClearLocal: () -> Void
    let onOpenLibraryPortal: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    HStack(spacing: UjsSpacing.md) {
                        Image(systemName: state.isExpired ? "exclamationmark.triangle" : "books.vertical")
                            .font(.title2)
                            .foregroundStyle(state.isExpired ? UjsSemanticColors.warningTint : Color.accentColor)
                            .frame(width: UjsTouchTarget.minimum, height: UjsTouchTarget.minimum)
                            .background(UjsSemanticColors.surfaceSecondary, in: Circle())
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(state.isExpired ? "图书馆座位授权已过期" : "图书馆座位（我去图书馆）")
                                .font(.headline)
                            Text("独立第三方服务 · 不共享校内统一身份认证")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }

                    Divider()

                    if let reason = state.reason, !reason.isEmpty {
                        Text(reason)
                            .font(.subheadline)
                    }
                    if let err = state.authError, !err.isEmpty {
                        Text(err)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                    Text("请前往微信「江苏大学图书馆」公众号「微服务 → 我要找座」查看或预约座位。本应用不提供粘贴微信凭据或自动抢座功能。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)

                    HStack(spacing: UjsSpacing.sm) {
                        Button(action: onOpenLibraryPortal) {
                            Label("打开校内图书馆", systemImage: "arrow.up.right")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)

                        Button(action: onRefresh) {
                            Label("重新检查", systemImage: "arrow.clockwise")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }

                    if state.lastCachedSummary != nil {
                        Button("清除历史缓存", action: onClearLocal)
                            .font(.footnote)
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.lg)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

                if let cached = state.lastCachedSummary {
                    LibraryHistoricalCachedCard(cached: cached)
                }
            }
            .padding(UjsSpacing.lg)
        }
        .background(UjsSemanticColors.surfaceGrouped)
        .refreshable { onRefresh() }
    }
}

private struct LibraryHistoricalCachedCard: View {
    let cached: LibraryCachedOverview

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Text("历史缓存参考（非实时数据）")
                .font(.subheadline.weight(.semibold))
            Text("记录于 \(LibraryDateFormatting.dateTimeText(cached.updatedAtEpochMillis)) · 仅匿名场馆统计，不含个人预约状态")
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
            ForEach(cached.halls.prefix(5), id: \.libId) { hall in
                HStack {
                    Text(hall.name)
                        .font(.footnote)
                        .lineLimit(1)
                    Spacer(minLength: UjsSpacing.sm)
                    Text(hall.isOpen ? "余 \(hall.seatsAvailable)/\(hall.seatsTotal) · \(hall.crowding.label)" : "已闭馆")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct LibraryContentScrollView: View {
    let content: LibraryUiStateContent
    let reminderIssue: LibraryNotifications.Issue?
    let onEvent: (LibraryUiEvent) -> Void
    let onRequestCancel: () -> Void
    let onRequestAway: (LibraryAwayKind) -> Void
    let onRequestRelease: () -> Void
    let onRequestQuickReserve: (FavoriteLibrarySeat) -> Void
    let onToggleReminderEnabled: (Bool) -> Void

    private var isBusy: Bool {
        if content.isRefreshing { return true }
        if case .submitting = onEnum(of: content.mutationState) { return true }
        return false
    }

    private var hasActiveFilter: Bool {
        !content.selectedFloor.isEmpty || content.onlyOpenHalls || !content.searchQuery.isEmpty
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: UjsSpacing.md) {
                if content.isRefreshing {
                    HStack(spacing: UjsSpacing.sm) {
                        ProgressView()
                        Text("正在刷新图书馆余量…")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, UjsSpacing.xs)
                }

                LibraryMutationBannerView(mutationState: content.mutationState) {
                    onEvent(LibraryUiEventDismissMutationFeedback.shared)
                }

                // Overall crowding & seat availability card
                LibraryOverviewHeroCard(content: content)

                // Current reservation lifecycle card
                if content.currentReservation != nil || content.fromCache {
                    LibraryReservationRowCard(
                        reservation: content.currentReservation,
                        fromCache: content.fromCache,
                        isSubmitting: isBusy,
                        onRequestCancel: onRequestCancel,
                        onRequestAway: onRequestAway,
                        onRequestRelease: onRequestRelease
                    )
                }

                // Favorite seats quick reserve card
                if !content.favoriteSeats.isEmpty {
                    LibraryFavoriteSeatsCardView(
                        favoriteSeats: content.favoriteSeats,
                        canQuickReserve: !content.fromCache && content.currentReservation == nil && !isBusy,
                        onQuickReserve: onRequestQuickReserve,
                        onRemove: { seat in
                            onEvent(LibraryUiEventToggleFavoriteSeat(libId: seat.libId, seatKey: seat.seatKey))
                        }
                    )
                }

                // Reminder settings card
                LibraryReminderSettingsCardView(
                    settings: content.reminderSettings,
                    reminderIssue: reminderIssue,
                    onToggleEnabled: onToggleReminderEnabled,
                    onSelectLeadMinutes: { mins in
                        onEvent(
                            LibraryUiEventUpdateReminderSettings(
                                enabled: content.reminderSettings.enabled,
                                leadMinutesBeforeDeadline: Int32(mins)
                            )
                        )
                    }
                )

                // Filter controls card
                LibraryFilterCard(
                    content: content,
                    hasActiveFilter: hasActiveFilter,
                    onEvent: onEvent
                )

                if content.halls.isEmpty {
                    VStack(spacing: UjsSpacing.md) {
                        Image(systemName: "magnifyingglass")
                            .font(.title2)
                            .foregroundStyle(.secondary)
                        Text("当前筛选下暂无场馆")
                            .font(.headline)
                        Text("可切换楼层、取消“仅看开放场馆”或清空搜索词。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Button("重置筛选") {
                            onEvent(LibraryUiEventClearFilters.shared)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(UjsSpacing.lg)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                } else {
                    ForEach(content.halls, id: \.libId) { hall in
                        let isFav = content.favoriteHallIds.contains(KotlinInt(int: hall.libId))
                        LibraryHallRowCard(
                            hall: hall,
                            isFavorite: isFav,
                            onOpenSeatMap: { onEvent(LibraryUiEventOpenHallSeatMap(libId: hall.libId)) },
                            onToggleFavorite: { onEvent(LibraryUiEventToggleFavoriteHall(libId: hall.libId)) }
                        )
                    }
                }

                Button("清除本地图书馆数据与会话") {
                    onEvent(LibraryUiEventClearSession.shared)
                }
                .font(.footnote)
                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .padding(UjsSpacing.lg)
        }
        .background(UjsSemanticColors.surfaceGrouped)
        .refreshable {
            onEvent(LibraryUiEventRefresh.shared)
        }
    }
}

private struct LibraryOverviewHeroCard: View {
    let content: LibraryUiStateContent

    var body: some View {
        let tint = libraryCrowdingTint(content.overallCrowding.level)
        let metaParts: [String] = [
            content.dataSourceLabel,
            LibraryDateFormatting.dateTimeText(content.updatedAtEpochMillis).map { "更新于 \($0)" },
            content.fromCache ? "离线缓存" : nil
        ].compactMap { $0 }

        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("可预约余量 \(content.totalAvailableSeats) / \(content.totalReservedSeats) 座")
                        .font(.title3.bold())
                        .monospacedDigit()
                    Text("开放场馆 \(content.openHallCount) / \(content.allHallCount) 个")
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: UjsSpacing.sm)
                Text(content.overallCrowding.label)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(tint)
                    .padding(.horizontal, UjsSpacing.md)
                    .padding(.vertical, UjsSpacing.xs)
                    .background(tint.opacity(0.14), in: Capsule())
            }

            Text(metaParts.joined(separator: " · "))
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)

            Text(content.crowdingDisclaimer)
                .font(.caption)
                .foregroundStyle(.secondary)

            if content.sessionInfo.isExpiringSoon {
                let exp = LibraryDateFormatting.dateTimeText(content.sessionInfo.expiresAtEpochMillis)
                Label(
                    exp.map { "授权即将过期（预计 \($0)）" } ?? "授权即将过期，请及时刷新",
                    systemImage: "exclamationmark.triangle"
                )
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(UjsSemanticColors.warningTint)
            }

            if let warning = content.inlineWarning, !warning.isEmpty {
                Label(warning, systemImage: "exclamationmark.triangle")
                    .font(.caption)
                    .foregroundStyle(UjsSemanticColors.warningTint)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct LibraryReservationRowCard: View {
    let reservation: LibraryReservationSummary?
    let fromCache: Bool
    let isSubmitting: Bool
    let onRequestCancel: () -> Void
    let onRequestAway: (LibraryAwayKind) -> Void
    let onRequestRelease: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack {
                Text("我的当前预约")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                Spacer()
                if let reservation {
                    Text(reservationPhaseLabel(reservation.phase, awayKind: reservation.awayKind))
                        .font(.caption.weight(.medium))
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(UjsSemanticColors.surfaceTertiary, in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
                }
            }
            if let reservation {
                Text(reservation.summary)
                    .font(.headline)
                    .monospacedDigit()
                let formattedDeadline = LibraryDateFormatting.dateTimeText(reservation.deadlineEpochMillis)
                    ?? reservation.deadlineText.flatMap { $0.isEmpty ? nil : $0 }
                let extra: [String] = [
                    reservation.timeText.flatMap { $0.isEmpty ? nil : $0 },
                    formattedDeadline.map { "截止 \($0)" }
                ].compactMap { $0 }
                if !extra.isEmpty {
                    Text(extra.joined(separator: " · "))
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                if reservation.phase == .pendingCheckin || reservation.phase == .prereserved || reservation.phase == .away {
                    Text("请本人到馆刷闸机或扫阅览室二维码完成签到/返回，完成后下拉刷新核对。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                if reservation.canCancel || reservation.canHoldAway || reservation.canRelease {
                    ScrollView(.horizontal) {
                        HStack(spacing: UjsSpacing.sm) {
                            if reservation.canCancel {
                                Button("取消预约", action: onRequestCancel)
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                    .disabled(isSubmitting)
                            }
                            if reservation.canHoldAway {
                                Button("普通暂离 (30分)") { onRequestAway(.regular) }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                    .disabled(isSubmitting)
                                Button("用餐暂离 (60分)") { onRequestAway(.meal) }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                    .disabled(isSubmitting)
                            }
                            if reservation.canRelease {
                                Button("退座释放", action: onRequestRelease)
                                    .buttonStyle(.borderedProminent)
                                    .buttonBorderShape(.capsule)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                    .disabled(isSubmitting)
                            }
                        }
                    }
                    .scrollIndicators(.hidden)
                }
            } else if fromCache {
                Text("离线缓存不包含本人预约记录，请在线刷新后核实。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .privacySensitive()
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct LibraryFavoriteSeatsCardView: View {
    let favoriteSeats: [FavoriteLibrarySeat]
    let canQuickReserve: Bool
    let onQuickReserve: (FavoriteLibrarySeat) -> Void
    let onRemove: (FavoriteLibrarySeat) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Text("常用座位（单次确认选座）")
                .font(.subheadline.weight(.semibold))
            ForEach(favoriteSeats, id: \.uniqueSeatId) { seat in
                HStack(spacing: UjsSpacing.sm) {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("\(seat.libName) · \(seat.seatName.isEmpty ? "常用座位" : seat.seatName)")
                            .font(.subheadline)
                            .monospacedDigit()
                            .lineLimit(1)
                        let tags = [
                            seat.floor.isEmpty ? nil : seat.floor,
                            seat.hasPower ? "电源" : nil,
                            seat.nearWindow ? "靠窗" : nil
                        ].compactMap { $0 }
                        if !tags.isEmpty {
                            Text(tags.joined(separator: " · "))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    Spacer(minLength: 0)
                    Button("选座") { onQuickReserve(seat) }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .frame(minHeight: UjsTouchTarget.minimum)
                        .disabled(!canQuickReserve)
                    Button { onRemove(seat) } label: {
                        Image(systemName: "star.fill")
                            .foregroundStyle(Color.accentColor)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("取消收藏常用座位")
                }
            }
        }
        .privacySensitive()
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct LibraryReminderSettingsCardView: View {
    let settings: LibraryReminderSettings
    let reminderIssue: LibraryNotifications.Issue?
    let onToggleEnabled: (Bool) -> Void
    let onSelectLeadMinutes: (Int) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Toggle(
                isOn: Binding(
                    get: { settings.enabled },
                    set: { onToggleEnabled($0) }
                )
            ) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("到馆签到与暂离返回提醒")
                        .font(.subheadline.weight(.semibold))
                    Text("本机本地通知提醒，避免超时触发违约。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            if settings.enabled {
                ScrollView(.horizontal) {
                    HStack(spacing: UjsSpacing.sm) {
                        ForEach([5, 10, 15, 20, 25], id: \.self) { mins in
                            LibraryFilterPill(
                                title: "提前 \(mins) 分钟",
                                selected: Int(settings.leadMinutesBeforeDeadline) == mins
                            ) {
                                onSelectLeadMinutes(mins)
                            }
                        }
                    }
                }
                .scrollIndicators(.hidden)
                if settings.leadMinutesBeforeDeadline > 5 {
                    Text("将在截止前 \(settings.leadMinutesBeforeDeadline) 分钟提醒，并在截止前 5 分钟追加最后提醒。")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                if let reminderIssue {
                    let message: String = {
                        switch reminderIssue {
                        case .denied: "系统通知权限未开启，签到提醒当前无法送达，请在系统设置中允许通知。"
                        case .authorizationFailed: "通知权限请求失败，请稍后重试或前往系统设置检查。"
                        case .schedulingFailed: "本地提醒调度失败，请下拉刷新或重新切换提醒开关。"
                        }
                    }()
                    Label(message, systemImage: "exclamationmark.triangle")
                        .font(.caption)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct LibraryFilterCard: View {
    let content: LibraryUiStateContent
    let hasActiveFilter: Bool
    let onEvent: (LibraryUiEvent) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            if !content.availableFloors.isEmpty {
                ScrollView(.horizontal) {
                    HStack(spacing: UjsSpacing.sm) {
                        LibraryFilterPill(title: "全部楼层", selected: content.selectedFloor.isEmpty) {
                            onEvent(LibraryUiEventSelectFloor(floor: ""))
                        }
                        ForEach(content.availableFloors, id: \.self) { floor in
                            LibraryFilterPill(title: floor, selected: content.selectedFloor == floor) {
                                onEvent(LibraryUiEventSelectFloor(floor: floor))
                            }
                        }
                    }
                }
                .scrollIndicators(.hidden)
            }

            HStack(spacing: UjsSpacing.sm) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(.secondary)
                TextField(
                    "搜索场馆或阅览室",
                    text: Binding(
                        get: { content.searchQuery },
                        set: { onEvent(LibraryUiEventUpdateSearchQuery(query: $0)) }
                    )
                )
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                if !content.searchQuery.isEmpty {
                    Button {
                        onEvent(LibraryUiEventUpdateSearchQuery(query: ""))
                    } label: {
                        Image(systemName: "xmark")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("清空搜索")
                }
            }
            .padding(.horizontal, UjsSpacing.md)
            .frame(minHeight: UjsTouchTarget.minimum)
            .background(UjsSemanticColors.surfaceSecondary, in: Capsule())

            HStack(spacing: UjsSpacing.sm) {
                LibraryFilterPill(title: "仅看开放场馆", selected: content.onlyOpenHalls) {
                    onEvent(LibraryUiEventToggleOnlyOpenHalls(enabled: !content.onlyOpenHalls))
                }
                if hasActiveFilter {
                    Button("重置筛选") {
                        onEvent(LibraryUiEventClearFilters.shared)
                    }
                    .font(.subheadline.weight(.medium))
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                Spacer(minLength: 0)
            }
        }
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct LibraryFilterPill: View {
    let title: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(selected ? .semibold : .regular))
                .monospacedDigit()
                .padding(.horizontal, UjsSpacing.md)
                .frame(minHeight: UjsTouchTarget.minimum)
                .foregroundStyle(selected ? Color.accentColor : Color.primary)
                .background(
                    selected ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary,
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
    }
}

private struct LibraryHallRowCard: View {
    let hall: LibraryHallSummary
    let isFavorite: Bool
    let onOpenSeatMap: () -> Void
    let onToggleFavorite: () -> Void

    private var metaParts: [String] {
        var list: [String] = []
        if !hall.floor.isEmpty { list.append(hall.floor) }
        if hall.isOpen {
            if let pct = hall.crowding.reservedOccupancyPercent {
                list.append("预约区占用 \(pct.intValue)%")
            }
            list.append("已占 \(hall.seatsUsed)")
            if hall.seatsLeave > 0 { list.append("暂离 \(hall.seatsLeave)") }
        }
        list.append("点此打开座位图")
        return list
    }

    var body: some View {
        let tint = libraryCrowdingTint(hall.crowding.level)
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .top, spacing: UjsSpacing.sm) {
                Button(action: onOpenSeatMap) {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        HStack(spacing: UjsSpacing.sm) {
                            Text(hall.name)
                                .font(.headline)
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Text(hall.crowding.label)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(tint)
                                .padding(.horizontal, UjsSpacing.sm)
                                .padding(.vertical, UjsSpacing.xs)
                                .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
                        }
                        Text(hall.isOpen ? "剩余 \(hall.seatsAvailable) 座 · 预约总座 \(hall.seatsTotal)" : "当前闭馆")
                            .font(.subheadline)
                            .monospacedDigit()
                            .foregroundStyle(hall.isOpen ? Color.primary : Color.secondary)
                        Text(metaParts.joined(separator: " · "))
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                Button(action: onToggleFavorite) {
                    Image(systemName: isFavorite ? "star.fill" : "star")
                        .font(.body)
                        .foregroundStyle(isFavorite ? Color.accentColor : Color.secondary)
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isFavorite ? "取消收藏\(hall.name)" : "收藏\(hall.name)")
            }
        }
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct LibrarySeatMapSheetView: View {
    let seatMapState: LibrarySeatMapUiState
    let hasActiveReservation: Bool
    let favoriteSeats: [FavoriteLibrarySeat]
    let isSubmitting: Bool
    let mutationState: LibraryMutationState
    let onRefresh: () -> Void
    let onSelectSeat: (String?) -> Void
    let onToggleFavoriteSeat: (Int32, String) -> Void
    let onRequestReserveSeat: (LibraryHallSummary, LibrarySeatCell, LibraryReserveMode) -> Void
    let onDismissFeedback: () -> Void
    let onClose: () -> Void

    @State private var pendingSeatReserve: (hall: LibraryHallSummary, seat: LibrarySeatCell)?
    @State private var reserveMode: LibraryReserveMode = .today

    private var hall: LibraryHallSummary {
        switch onEnum(of: seatMapState) {
        case .loading(let value): value.hall
        case .error(let value): value.hall
        case .content(let value): value.hall
        }
    }

    private var canRefresh: Bool {
        if case .error(let value) = onEnum(of: seatMapState) {
            return value.canRetry
        }
        return true
    }

    private var isPendingSeatReserveValid: Bool {
        guard let pending = pendingSeatReserve,
              !isSubmitting,
              !hasActiveReservation,
              case .content(let map) = onEnum(of: seatMapState),
              !map.fromCache,
              !map.isRefreshing,
              map.hall.libId == pending.hall.libId,
              map.hall.isOpen else { return false }
        return map.layout.seats.contains {
            $0.key == pending.seat.key && $0.cellKind == .seat && $0.seatStatus == .available
        }
    }

    var body: some View {
        NavigationStack {
            Group {
                switch onEnum(of: seatMapState) {
                case .loading:
                    ScrollView { UjsLoadingSkeletonView(count: 3) }
                case .error(let value):
                    UjsErrorStateView(
                        error: value.error,
                        retryLabel: "重试加载座位图",
                        messageOverride: value.message,
                        showRetry: value.canRetry,
                        onRetry: onRefresh
                    )
                case .content(let value):
                    LibrarySeatMapContentBody(
                        content: value,
                        hasActiveReservation: hasActiveReservation,
                        favoriteSeats: favoriteSeats,
                        isSubmitting: isSubmitting,
                        mutationState: mutationState,
                        onSelectSeat: onSelectSeat,
                        onToggleFavoriteSeat: onToggleFavoriteSeat,
                        onRequestReserveSeat: { hall, seat in
                            guard !isSubmitting, !hasActiveReservation, !value.fromCache, !value.isRefreshing else { return }
                            reserveMode = .today
                            pendingSeatReserve = (hall, seat)
                        },
                        onDismissFeedback: onDismissFeedback
                    )
                }
            }
            .onChange(of: isPendingSeatReserveValid) { _, valid in
                if !valid { pendingSeatReserve = nil }
            }
            .background(UjsSemanticColors.surfaceGrouped)
            .navigationTitle(hall.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("关闭", action: onClose)
                }
                if canRefresh {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("刷新", systemImage: "arrow.clockwise", action: onRefresh)
                    }
                }
            }
            .sheet(
                isPresented: Binding(
                    get: { pendingSeatReserve != nil },
                    set: { if !$0 { pendingSeatReserve = nil } }
                )
            ) {
                if let pending = pendingSeatReserve {
                    let display = pending.seat.name.isEmpty
                        ? "第 \(Int(pending.seat.y) + 1) 排 \(Int(pending.seat.x) + 1) 列"
                        : pending.seat.name
                    LibraryConfirmActionSheet(
                        confirm: .reserve(
                            libId: pending.hall.libId,
                            seatKey: pending.seat.key,
                            hallName: pending.hall.name,
                            seatDisplayName: display,
                            quickFavorite: false
                        ),
                        reserveMode: $reserveMode,
                        confirmEnabled: isPendingSeatReserveValid,
                        onConfirm: {
                            guard isPendingSeatReserveValid else {
                                pendingSeatReserve = nil
                                return
                            }
                            onRequestReserveSeat(pending.hall, pending.seat, reserveMode)
                            pendingSeatReserve = nil
                        },
                        onCancel: { pendingSeatReserve = nil }
                    )
                }
            }
        }
        .presentationDetents([.large])
    }
}

private extension FavoriteLibrarySeat {
    var uniqueSeatId: String { "\(libId)_\(seatKey)" }
}

private struct LibrarySeatMapContentBody: View {
    let content: LibrarySeatMapUiStateContent
    let hasActiveReservation: Bool
    let favoriteSeats: [FavoriteLibrarySeat]
    let isSubmitting: Bool
    let mutationState: LibraryMutationState
    let onSelectSeat: (String?) -> Void
    let onToggleFavoriteSeat: (Int32, String) -> Void
    let onRequestReserveSeat: (LibraryHallSummary, LibrarySeatCell) -> Void
    let onDismissFeedback: () -> Void

    private var selectedSeat: LibrarySeatCell? {
        guard let key = content.selectedSeatKey else { return nil }
        return content.layout.seats.first { $0.key == key && $0.cellKind == .seat }
    }

    var body: some View {
        let mapMeta: [String] = [
            "座位图更新于 \(LibraryDateFormatting.dateTimeText(content.updatedAtEpochMillis))",
            content.fromCache ? "离线缓存（不含本人高亮，暂不可选座）" : nil,
            "\(content.layout.rows) 行 × \(content.layout.cols) 列"
        ].compactMap { $0 }

        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                LibraryMutationBannerView(mutationState: mutationState, onDismiss: onDismissFeedback)

                if content.isRefreshing {
                    HStack(spacing: UjsSpacing.sm) {
                        ProgressView()
                        Text("正在刷新座位图…")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }

                Text(mapMeta.joined(separator: " · "))
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)

                // Legend with dual color + symbol coding
                ScrollView(.horizontal) {
                    HStack(spacing: UjsSpacing.sm) {
                        ForEach([
                            LibrarySeatStatus.available,
                            LibrarySeatStatus.occupied,
                            LibrarySeatStatus.away,
                            LibrarySeatStatus.booked,
                            LibrarySeatStatus.mySeat,
                            LibrarySeatStatus.unavailable
                        ], id: \.self) { status in
                            let tint = seatStatusTint(status)
                            Text("\(seatStatusMarker(status)) \(seatStatusLabel(status))")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(tint)
                                .padding(.horizontal, UjsSpacing.sm)
                                .padding(.vertical, UjsSpacing.xs)
                                .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
                        }
                    }
                }
                .scrollIndicators(.hidden)

                // 2D bounded scrollable grid (gracefully degrades for sparse huge layouts)
                let nonAisle = content.layout.seats.filter { $0.cellKind != .aisle && $0.x >= 0 && $0.y >= 0 }
                if let minRow = nonAisle.map({ Int($0.y) }).min(),
                   let maxRow = nonAisle.map({ Int($0.y) }).max(),
                   let minCol = nonAisle.map({ Int($0.x) }).min(),
                   let maxCol = nonAisle.map({ Int($0.x) }).max() {
                    if (maxRow - minRow + 1) <= 60 && (maxCol - minCol + 1) <= 60 {
                        let lookup = Dictionary(
                            nonAisle.map { ("\($0.y)_\($0.x)", $0) },
                            uniquingKeysWith: { first, _ in first }
                        )
                        ScrollView(.horizontal) {
                            LazyVStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                ForEach(minRow...maxRow, id: \.self) { row in
                                    HStack(spacing: UjsSpacing.xs) {
                                        ForEach(minCol...maxCol, id: \.self) { col in
                                            let cell = lookup["\(row)_\(col)"]
                                            LibrarySeatGridCellView(
                                                cell: cell,
                                                selected: cell != nil && cell?.cellKind == .seat && cell?.key == content.selectedSeatKey
                                            ) {
                                                if let cell, cell.cellKind == .seat {
                                                    onSelectSeat(cell.key == content.selectedSeatKey ? nil : cell.key)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            .padding(UjsSpacing.md)
                        }
                        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    } else {
                        let seatCells = nonAisle.filter { $0.cellKind == .seat }
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            Text("场馆布局跨度较大，已自动切换为紧凑座位列表（共 \(seatCells.count) 座）。")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: UjsTouchTarget.minimum), spacing: UjsSpacing.xs)],
                                spacing: UjsSpacing.xs
                            ) {
                                ForEach(Array(seatCells.prefix(300)), id: \.key) { cell in
                                    LibrarySeatGridCellView(
                                        cell: cell,
                                        selected: cell.key == content.selectedSeatKey
                                    ) {
                                        onSelectSeat(cell.key == content.selectedSeatKey ? nil : cell.key)
                                    }
                                }
                            }
                        }
                        .padding(UjsSpacing.md)
                        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    }
                } else {
                    Text("当前场馆暂无可展示的座位坐标。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(UjsSpacing.md)
                        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                }

                if let seat = selectedSeat {
                    let seatDisplayName = seat.name.isEmpty ? "第 \(Int(seat.y) + 1) 排 \(Int(seat.x) + 1) 列" : seat.name
                    let isFavSeat = favoriteSeats.contains { $0.libId == content.hall.libId && $0.seatKey == seat.key }
                    let canReserve = content.hall.isOpen && seat.seatStatus == .available && !hasActiveReservation

                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        HStack {
                            Text("座位 \(seatDisplayName) · \(seatStatusLabel(seat.seatStatus))")
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                            Spacer()
                            Button("取消选中") { onSelectSeat(nil) }
                                .font(.footnote)
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        let attrs = [
                            seat.hasPower ? "带电源插座" : nil,
                            seat.nearWindow ? "靠窗" : nil
                        ].compactMap { $0 }
                        Text(attrs.isEmpty ? "常规座位" : attrs.joined(separator: " · "))
                            .font(.footnote)
                            .foregroundStyle(.secondary)

                        if content.fromCache {
                            Text("离线缓存座位图不支持选座或收藏，请先点击右上角在线刷新。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else {
                            HStack(spacing: UjsSpacing.sm) {
                                Button {
                                    onRequestReserveSeat(content.hall, seat)
                                } label: {
                                    Text(
                                        hasActiveReservation ? "已有生效预约"
                                        : !content.hall.isOpen ? "场馆已闭馆"
                                        : seat.seatStatus != .available ? "该座位不可选"
                                        : "预约此座"
                                    )
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.borderedProminent)
                                .buttonBorderShape(.capsule)
                                .disabled(!canReserve || isSubmitting)

                                Button {
                                    onToggleFavoriteSeat(content.hall.libId, seat.key)
                                } label: {
                                    Label(isFavSeat ? "取消常用座位" : "收藏常用座位", systemImage: isFavSeat ? "star.fill" : "star")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .buttonBorderShape(.capsule)
                                .disabled(isSubmitting)
                            }
                        }
                    }
                    .privacySensitive()
                    .padding(UjsSpacing.md)
                    .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                } else {
                    Text("点击任意座位可查看详情、收藏常用座位或单次确认预约。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .padding(UjsSpacing.lg)
        }
    }
}

private struct LibrarySeatGridCellView: View {
    let cell: LibrarySeatCell?
    let selected: Bool
    let onTap: () -> Void

    var body: some View {
        if let cell, cell.cellKind == .seat {
            let tint = seatStatusTint(cell.seatStatus)
            let marker = seatStatusMarker(cell.seatStatus) + (cell.hasPower ? "⚡" : "")
            Button(action: onTap) {
                VStack(spacing: 0) {
                    Text(cell.name.isEmpty ? seatStatusMarker(cell.seatStatus) : cell.name)
                        .font(.caption2.weight(.medium))
                        .monospacedDigit()
                        .lineLimit(1)
                    Text(marker)
                        .font(.caption2)
                        .lineLimit(1)
                }
                .frame(width: UjsTouchTarget.minimum, height: UjsTouchTarget.minimum)
                .foregroundStyle(tint)
                .background(
                    cell.seatStatus == .mySeat ? tint.opacity(0.26) : tint.opacity(0.14),
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        .strokeBorder(
                            selected ? Color.accentColor : (cell.seatStatus == .mySeat ? tint : Color.clear),
                            lineWidth: 2
                        )
                )
            }
            .buttonStyle(.plain)
            .privacySensitive(cell.seatStatus == .mySeat)
            .accessibilityLabel("\(cell.name.isEmpty ? "第 \(Int(cell.y) + 1) 排 \(Int(cell.x) + 1) 列" : cell.name)，\(seatStatusLabel(cell.seatStatus))\(cell.hasPower ? "，有电源" : "")\(cell.nearWindow ? "，靠窗" : "")")
        } else if let cell, cell.cellKind != .aisle {
            let label: String = {
                switch cell.cellKind {
                case .desk: "桌"
                case .wall: "墙"
                default: "·"
                }
            }()
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .frame(width: UjsTouchTarget.minimum, height: UjsTouchTarget.minimum)
                .background(UjsSemanticColors.surfaceTertiary, in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
        } else {
            Color.clear
                .frame(width: UjsTouchTarget.minimum, height: UjsTouchTarget.minimum)
        }
    }
}
