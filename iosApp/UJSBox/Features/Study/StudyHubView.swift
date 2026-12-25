import SwiftUI
@preconcurrency import UJSBoxShared

struct StudyHubView: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    let onLogin: () -> Void

    @State private var state: EmptyClassroomUiState = EmptyClassroomUiStateLoading.shared
    @State private var showDateSheet = false
    @State private var showPeriodSheet = false

    private var activeFilter: EmptyClassroomFilterState? {
        switch onEnum(of: state) {
        case .content(let value): value.filter
        case .empty(let value): value.filter
        case .error(let value): value.filter
        case .vpnConflict(let value): value.filter
        case .loading: nil
        }
    }

    var body: some View {
        Group {
            if !dashboard.hasCampusAccess {
                UjsEmptyStateView(
                    systemImage: "person.crop.circle",
                    title: "登录江苏大学统一身份认证",
                    description: "登录后可查询各教学楼空闲教室与课表联动自习推荐。",
                    actionTitle: "去登录",
                    onAction: onLogin
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(UjsSemanticColors.surfaceGrouped)
            } else {
                classroomsContent
                    .id(dashboard.activeScope)
            }
        }
        .task {
            for await next in session.emptyClassroomViewModel.state {
                guard !Task.isCancelled else { return }
                state = next
            }
        }
        .task(id: dashboard.activeScope) {
            guard dashboard.hasCampusAccess else { return }
            session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventLoadInitial.shared)
        }
        .sheet(isPresented: $showDateSheet) {
            if let filter = activeFilter {
                StudyDatePickerSheet(currentIso: filter.selectedDateIso) { pickedIso in
                    session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventSelectDate(dateIso: pickedIso))
                }
            }
        }
        .sheet(isPresented: $showPeriodSheet) {
            if let filter = activeFilter {
                StudyPeriodPickerSheet(
                    selectedPeriods: Set(filter.selectedPeriods.map(\.intValue)),
                    month: StudyDateFormatting.monthOf(filter.selectedDateIso)
                ) { period in
                    session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventTogglePeriod(period: Int32(period)))
                }
            }
        }
    }

    @ViewBuilder
    private var classroomsContent: some View {
        switch onEnum(of: state) {
        case .loading:
            ScrollView {
                UjsLoadingSkeletonView(count: 4)
            }
            .background(UjsSemanticColors.surfaceGrouped)
        case .error(let value):
            let isAuth: Bool = {
                if case .authExpired = onEnum(of: value.error) { return true }
                return false
            }()
            UjsErrorStateView(
                error: value.error,
                retryLabel: isAuth ? "重新登录" : "重试",
                messageOverride: value.message,
                showRetry: isAuth || value.canRetry,
                onRetry: {
                    if isAuth {
                        onLogin()
                    } else {
                        session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventRetry.shared)
                    }
                }
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(UjsSemanticColors.surfaceGrouped)
        case .vpnConflict(let value):
            UjsVpnConflictStateView(
                error: value.error,
                onRetry: {
                    session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventRetryAfterVpnConflict.shared)
                },
                onIgnoreAndContinue: {
                    session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventIgnoreVpnConflictAndRetry.shared)
                }
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(UjsSemanticColors.surfaceGrouped)
        case .empty(let value):
            let hasLocalFilter = !value.filter.selectedBuildingId.isEmpty
                || value.filter.onlyFavoriteBuildings
                || !value.filter.searchQuery.isEmpty
                || value.filter.minCapacity != nil
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    StudyFilterCard(
                        filter: value.filter,
                        onEvent: { session.emptyClassroomViewModel.onEvent(event: $0) },
                        onPickDate: { showDateSheet = true },
                        onPickPeriods: { showPeriodSheet = true }
                    )
                    if let recommendation = value.recommendation {
                        StudyRecommendationCard(
                            recommendation: recommendation,
                            filter: value.filter,
                            onEvent: { session.emptyClassroomViewModel.onEvent(event: $0) },
                            onOpenTimetable: { session.open(.academic) }
                        )
                    }
                    let emptyUpdated = StudyDateFormatting.updatedClock(value.updatedAtEpochMillis)
                    if emptyUpdated != nil || value.fromCache {
                        let metaParts: [String] = [
                            StudyDateFormatting.relativeDateLabel(value.filter.selectedDateIso),
                            emptyUpdated.map { "更新于 \($0)" },
                            value.fromCache ? "离线缓存" : nil
                        ].compactMap { $0 }
                        Text(metaParts.joined(separator: " · "))
                            .font(.footnote.weight(.medium))
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.md)
                            .background(
                                UjsSemanticColors.surfaceSecondary,
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                    }
                    UjsEmptyStateView(
                        systemImage: "building.2",
                        title: value.title,
                        description: value.message,
                        actionTitle: hasLocalFilter ? "重置筛选" : "重新查询",
                        onAction: {
                            if hasLocalFilter {
                                session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventClearFilters.shared)
                            } else {
                                session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventRefresh.shared)
                            }
                        }
                    )
                }
                .padding(UjsSpacing.lg)
            }
            .background(UjsSemanticColors.surfaceGrouped)
            .refreshable {
                session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventRefresh.shared)
            }
        case .content(let value):
            ScrollView {
                LazyVStack(alignment: .leading, spacing: UjsSpacing.md) {
                    if value.isRefreshing {
                        HStack(spacing: UjsSpacing.sm) {
                            ProgressView()
                            Text("正在刷新空教室…")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, UjsSpacing.xs)
                    }
                    StudyFilterCard(
                        filter: value.filter,
                        onEvent: { session.emptyClassroomViewModel.onEvent(event: $0) },
                        onPickDate: { showDateSheet = true },
                        onPickPeriods: { showPeriodSheet = true }
                    )
                    if let recommendation = value.recommendation {
                        StudyRecommendationCard(
                            recommendation: recommendation,
                            filter: value.filter,
                            onEvent: { session.emptyClassroomViewModel.onEvent(event: $0) },
                            onOpenTimetable: { session.open(.academic) }
                        )
                    }
                    StudySourceCard(content: value)
                    ForEach(value.rooms, id: \.roomId) { room in
                        StudyEmptyClassroomRowCard(
                            room: room,
                            isFavoriteBuilding: value.filter.favoriteBuildingIds.contains(room.buildingId),
                            showCampus: value.filter.campuses.count > 1 && !room.campusName.isEmpty
                        ) {
                            session.emptyClassroomViewModel.onEvent(
                                event: EmptyClassroomUiEventToggleFavoriteBuilding(buildingId: room.buildingId)
                            )
                        }
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .background(UjsSemanticColors.surfaceGrouped)
            .refreshable {
                session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventRefresh.shared)
            }
        }
    }
}
