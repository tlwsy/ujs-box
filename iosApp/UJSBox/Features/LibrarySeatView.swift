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

struct LibrarySeatView: View {
    @Environment(UjsSession.self) private var session
    let onOpenLibraryPortal: () -> Void

    @State private var state: LibraryUiState = LibraryUiStateLoading.shared

    private var activeSeatMap: LibrarySeatMapUiState? {
        if case .content(let value) = onEnum(of: state) {
            return value.seatMapState
        }
        return nil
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
                LibraryContentScrollView(content: value) { event in
                    session.libraryViewModel.onEvent(event: event)
                }
            }
        }
        .task {
            for await next in session.libraryViewModel.state {
                guard !Task.isCancelled else { return }
                state = next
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
            if let seatMap = activeSeatMap {
                LibrarySeatMapSheetView(
                    seatMapState: seatMap,
                    onRefresh: { session.libraryViewModel.onEvent(event: LibraryUiEventRefreshSeatMap.shared) },
                    onSelectSeat: { key in session.libraryViewModel.onEvent(event: LibraryUiEventSelectSeat(seatKey: key)) },
                    onClose: { session.libraryViewModel.onEvent(event: LibraryUiEventCloseHallSeatMap.shared) }
                )
            }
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
    let onEvent: (LibraryUiEvent) -> Void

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

                // Overall crowding & seat availability card
                LibraryOverviewHeroCard(content: content)

                // Current reservation card
                if content.currentReservation != nil || content.fromCache {
                    LibraryReservationRowCard(
                        reservation: content.currentReservation,
                        fromCache: content.fromCache
                    )
                }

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

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("我的预约状态（只读）")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
            if let reservation {
                Text(reservation.summary)
                    .font(.headline)
                    .monospacedDigit()
                let extra: [String] = [
                    reservation.timeText.flatMap { $0.isEmpty ? nil : $0 },
                    reservation.deadlineText.flatMap { $0.isEmpty ? nil : "截止 \($0)" }
                ].compactMap { $0 }
                if !extra.isEmpty {
                    Text(extra.joined(separator: " · "))
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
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
        list.append("点此查看只读座位图")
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
    let onRefresh: () -> Void
    let onSelectSeat: (String?) -> Void
    let onClose: () -> Void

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
                        onSelectSeat: onSelectSeat
                    )
                }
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
        }
        .presentationDetents([.large])
    }
}

private struct LibrarySeatMapContentBody: View {
    let content: LibrarySeatMapUiStateContent
    let onSelectSeat: (String?) -> Void

    private var selectedSeat: LibrarySeatCell? {
        guard let key = content.selectedSeatKey else { return nil }
        return content.layout.seats.first { $0.key == key && $0.cellKind == .seat }
    }

    var body: some View {
        let mapMeta: [String] = [
            "座位图更新于 \(LibraryDateFormatting.dateTimeText(content.updatedAtEpochMillis))",
            content.fromCache ? "离线缓存（不含本人高亮）" : nil,
            "\(content.layout.rows) 行 × \(content.layout.cols) 列"
        ].compactMap { $0 }

        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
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
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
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
                        Text((attrs.isEmpty ? "常规座位" : attrs.joined(separator: " · ")) + " · 只读预览（M3 授权接入后开放选座）")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .privacySensitive()
                    .padding(UjsSpacing.md)
                    .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                } else {
                    Text("点击任意座位可查看只读详情。在线选座、暂离与退座将在 M3 正式授权后开放。")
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
