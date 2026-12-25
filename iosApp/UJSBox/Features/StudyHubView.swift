import SwiftUI
@preconcurrency import UJSBoxShared

enum StudyDateFormatting {
    static let campusTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current

    static var campusCalendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = campusTimeZone
        return calendar
    }

    static func todayIso(now: Date = Date()) -> String {
        formatIsoDate(now)
    }

    static func relativeDateLabel(_ dateIso: String, now: Date = Date()) -> String {
        guard let target = parseIsoDate(dateIso) else { return dateIso }
        let calendar = campusCalendar
        let startToday = calendar.startOfDay(for: now)
        let startTarget = calendar.startOfDay(for: target)
        let days = calendar.dateComponents([.day], from: startToday, to: startTarget).day
        switch days {
        case 0: return "今天"
        case 1: return "明天"
        case 2: return "后天"
        default: return shortMonthDay(dateIso)
        }
    }

    static func updatedClock(_ epochMillis: KotlinLong?) -> String? {
        guard let epochMillis else { return nil }
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis.int64Value) / 1000.0)
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: date)
    }

    static func shortMonthDay(_ dateIso: String) -> String {
        guard let date = parseIsoDate(dateIso) else { return dateIso }
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "M月d日"
        return formatter.string(from: date)
    }

    static func parseIsoDate(_ dateIso: String) -> Date? {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.date(from: dateIso)
    }

    static func formatIsoDate(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    static func monthOf(_ dateIso: String) -> Int32 {
        guard let date = parseIsoDate(dateIso) else {
            return UjsClassSchedule.shared.currentShanghaiMonth()
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = campusTimeZone
        return Int32(calendar.component(.month, from: date))
    }

    static func weekdayLabel(_ weekday: Int32) -> String {
        switch weekday {
        case 1: "周一"
        case 2: "周二"
        case 3: "周三"
        case 4: "周四"
        case 5: "周五"
        case 6: "周六"
        case 7: "周日"
        default: ""
        }
    }

    static func compactPeriods(_ periods: [KotlinInt]) -> String {
        let sorted = periods.map(\.intValue).sorted()
        guard let first = sorted.first else { return "未选节次" }
        var ranges: [String] = []
        var start = first
        var prev = first
        for value in sorted.dropFirst() {
            if value == prev + 1 {
                prev = value
            } else {
                ranges.append(start == prev ? "\(start)" : "\(start)-\(prev)")
                start = value
                prev = value
            }
        }
        ranges.append(start == prev ? "\(start)" : "\(start)-\(prev)")
        return "第 \(ranges.joined(separator: "、")) 节"
    }
}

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
                    ClassroomFilterCard(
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
                    ClassroomFilterCard(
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
                    ClassroomSourceCard(content: value)
                    ForEach(value.rooms, id: \.roomId) { room in
                        EmptyClassroomRowCard(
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

private struct ClassroomFilterCard: View {
    let filter: EmptyClassroomFilterState
    let onEvent: (EmptyClassroomUiEvent) -> Void
    let onPickDate: () -> Void
    let onPickPeriods: () -> Void

    private var hasActiveFilter: Bool {
        !filter.selectedBuildingId.isEmpty
            || filter.onlyFavoriteBuildings
            || !filter.searchQuery.isEmpty
            || filter.minCapacity != nil
    }

    private var sortedBuildings: [ClassroomFilterOption] {
        filter.buildings.sorted { lhs, rhs in
            let leftFav = filter.favoriteBuildingIds.contains(lhs.id)
            let rightFav = filter.favoriteBuildingIds.contains(rhs.id)
            if leftFav != rightFav { return leftFav }
            return false
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            // Row 1: Quick day chips + date picker button
            HStack(spacing: UjsSpacing.sm) {
                ForEach([(0, "今天"), (1, "明天"), (2, "后天")], id: \.0) { offset, label in
                    let selected = filter.dayOffsetOrCustom?.intValue == offset
                    FilterPillButton(title: label, selected: selected) {
                        onEvent(EmptyClassroomUiEventSelectQuickDay(dayOffset: Int32(offset)))
                    }
                }
                Spacer(minLength: 0)
                Button(action: onPickDate) {
                    Label(StudyDateFormatting.shortMonthDay(filter.selectedDateIso), systemImage: "calendar")
                        .font(.subheadline.weight(.medium))
                        .monospacedDigit()
                        .padding(.horizontal, UjsSpacing.md)
                        .frame(minHeight: UjsTouchTarget.minimum)
                        .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("选择查询日期")
            }

            // Calendar summary
            let weekBadge: String = {
                if filter.isHolidayDayOff { return "校历休息日" }
                if let week = filter.selectedWeek {
                    return "第 \(week.intValue) 周 · \(StudyDateFormatting.weekdayLabel(filter.selectedWeekday))"
                }
                return "非教学周 · \(StudyDateFormatting.weekdayLabel(filter.selectedWeekday))"
            }()
            let calendarNote = filter.calendarSource == .estimatedFallback ? " · 估算校历" : ""
            Text("\(filter.termLabel) · \(weekBadge)\(calendarNote) · \(StudyDateFormatting.compactPeriods(filter.selectedPeriods))")
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(.secondary)

            // Row 2: Period presets + custom picker
            ScrollView(.horizontal) {
                HStack(spacing: UjsSpacing.sm) {
                    ForEach(filter.presets, id: \.id) { preset in
                        FilterPillButton(
                            title: preset.label,
                            selected: filter.activePresetId == preset.id
                        ) {
                            onEvent(EmptyClassroomUiEventSelectPreset(presetId: preset.id))
                        }
                    }
                    FilterPillButton(
                        title: "自选节次",
                        systemImage: "slider.horizontal.3",
                        selected: filter.activePresetId == nil,
                        action: onPickPeriods
                    )
                }
            }
            .scrollIndicators(.hidden)

            // Row 3: Campus switcher when multiple campuses exist
            if filter.campuses.count > 1 {
                ScrollView(.horizontal) {
                    HStack(spacing: UjsSpacing.sm) {
                        FilterPillButton(title: "默认校区", selected: filter.selectedCampusId.isEmpty) {
                            onEvent(EmptyClassroomUiEventSelectCampus(campusId: ""))
                        }
                        ForEach(filter.campuses, id: \.id) { campus in
                            FilterPillButton(title: campus.name, selected: filter.selectedCampusId == campus.id) {
                                onEvent(EmptyClassroomUiEventSelectCampus(campusId: campus.id))
                            }
                        }
                    }
                }
                .scrollIndicators(.hidden)
            }

            // Row 4: Building chips
            if !filter.buildings.isEmpty {
                ScrollView(.horizontal) {
                    HStack(spacing: UjsSpacing.sm) {
                        FilterPillButton(title: "全部教学楼", selected: filter.selectedBuildingId.isEmpty) {
                            onEvent(EmptyClassroomUiEventSelectBuilding(buildingId: ""))
                        }
                        ForEach(sortedBuildings, id: \.id) { building in
                            let isFav = filter.favoriteBuildingIds.contains(building.id)
                            FilterPillButton(
                                title: building.name,
                                systemImage: isFav ? "star.fill" : nil,
                                selected: filter.selectedBuildingId == building.id
                            ) {
                                onEvent(EmptyClassroomUiEventSelectBuilding(buildingId: building.id))
                            }
                        }
                    }
                }
                .scrollIndicators(.hidden)
            }

            // Row 5: Inline search input
            HStack(spacing: UjsSpacing.sm) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(.secondary)
                TextField(
                    "搜索教室、教学楼或类型",
                    text: Binding(
                        get: { filter.searchQuery },
                        set: { onEvent(EmptyClassroomUiEventUpdateSearchQuery(query: $0)) }
                    )
                )
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                if !filter.searchQuery.isEmpty {
                    Button {
                        onEvent(EmptyClassroomUiEventUpdateSearchQuery(query: ""))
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

            // Row 6: Favorites only + capacity threshold + reset
            ScrollView(.horizontal) {
                HStack(spacing: UjsSpacing.sm) {
                    FilterPillButton(
                        title: "仅看收藏楼",
                        systemImage: filter.onlyFavoriteBuildings ? "star.fill" : "star",
                        selected: filter.onlyFavoriteBuildings
                    ) {
                        onEvent(EmptyClassroomUiEventToggleOnlyFavorites(enabled: !filter.onlyFavoriteBuildings))
                    }
                    FilterPillButton(title: "容量不限", selected: filter.minCapacity == nil) {
                        onEvent(EmptyClassroomUiEventSelectMinCapacity(minCapacity: nil))
                    }
                    FilterPillButton(title: "≥50座", selected: filter.minCapacity?.intValue == 50) {
                        onEvent(EmptyClassroomUiEventSelectMinCapacity(minCapacity: KotlinInt(int: 50)))
                    }
                    FilterPillButton(title: "≥100座", selected: filter.minCapacity?.intValue == 100) {
                        onEvent(EmptyClassroomUiEventSelectMinCapacity(minCapacity: KotlinInt(int: 100)))
                    }
                    if hasActiveFilter {
                        Button("重置筛选") {
                            onEvent(EmptyClassroomUiEventClearFilters.shared)
                        }
                        .font(.subheadline.weight(.medium))
                        .frame(minHeight: UjsTouchTarget.minimum)
                        .padding(.horizontal, UjsSpacing.sm)
                    }
                }
            }
            .scrollIndicators(.hidden)
        }
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct FilterPillButton: View {
    let title: String
    var systemImage: String? = nil
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: UjsSpacing.xs) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.caption.weight(.semibold))
                }
                Text(title)
                    .font(.subheadline.weight(selected ? .semibold : .regular))
                    .monospacedDigit()
            }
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

private struct ClassroomSourceCard: View {
    let content: EmptyClassroomUiStateContent

    var body: some View {
        let countText = content.totalMatchedCount == content.allFetchedCount
            ? "共 \(content.totalMatchedCount) 间空闲"
            : "匹配 \(content.totalMatchedCount) / \(content.allFetchedCount) 间"
        let updatedText = StudyDateFormatting.updatedClock(content.updatedAtEpochMillis)
        let parts: [String] = [
            countText,
            content.dataSourceLabel,
            updatedText.map { "更新于 \($0)" },
            content.fromCache ? "离线缓存" : nil
        ].compactMap { $0 }

        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text(parts.joined(separator: " · "))
                .font(.footnote.weight(.medium))
                .monospacedDigit()
            Text(content.disclaimerText)
                .font(.caption)
                .foregroundStyle(.secondary)
            if let warning = content.inlineWarning, !warning.isEmpty {
                Label(warning, systemImage: "exclamationmark.triangle")
                    .font(.caption)
                    .foregroundStyle(UjsSemanticColors.warningTint)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.md)
        .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct EmptyClassroomRowCard: View {
    let room: EmptyClassroomItem
    let isFavoriteBuilding: Bool
    let showCampus: Bool
    let onToggleFavorite: () -> Void

    private var metaParts: [String] {
        var list: [String] = []
        if !room.buildingName.isEmpty { list.append(room.buildingName) }
        if let floor = room.floor { list.append("\(floor.intValue)层") }
        if let capacity = room.capacity { list.append("\(capacity.intValue)座") }
        if let roomType = room.roomType, !roomType.isEmpty { list.append(roomType) }
        if showCampus { list.append(room.campusName) }
        return list
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .top, spacing: UjsSpacing.sm) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(room.name)
                        .font(.headline)
                        .monospacedDigit()
                    Text(room.availabilitySummary)
                        .font(.footnote.weight(.medium))
                        .monospacedDigit()
                        .foregroundStyle(room.isRemainingDayFree ? Color.accentColor : Color.secondary)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(
                            room.isRemainingDayFree ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary,
                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        )
                }
                Spacer(minLength: 0)
                Button(action: onToggleFavorite) {
                    Image(systemName: isFavoriteBuilding ? "star.fill" : "star")
                        .font(.body)
                        .foregroundStyle(isFavoriteBuilding ? Color.accentColor : Color.secondary)
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isFavoriteBuilding ? "取消收藏\(room.buildingName)" : "收藏\(room.buildingName)")
            }

            if !metaParts.isEmpty {
                Text(metaParts.joined(separator: " · "))
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct StudyDatePickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var date: Date
    let onConfirm: (String) -> Void

    init(currentIso: String, onConfirm: @escaping (String) -> Void) {
        _date = State(initialValue: StudyDateFormatting.parseIsoDate(currentIso) ?? Date())
        self.onConfirm = onConfirm
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: UjsSpacing.lg) {
                DatePicker("选择日期", selection: $date, displayedComponents: .date)
                    .datePickerStyle(.graphical)
                    .environment(\.timeZone, StudyDateFormatting.campusTimeZone)
                    .environment(\.calendar, StudyDateFormatting.campusCalendar)
                    .padding(.horizontal, UjsSpacing.lg)
                Spacer(minLength: 0)
            }
            .navigationTitle("选择查询日期")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("确定") {
                        onConfirm(StudyDateFormatting.formatIsoDate(date))
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct StudyPeriodPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let selectedPeriods: Set<Int>
    let month: Int32
    let onToggle: (Int) -> Void

    private let columns = [GridItem(.adaptive(minimum: 120), spacing: UjsSpacing.sm)]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    Text("至少保留 1 节，可自由组合任意节次。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    LazyVGrid(columns: columns, spacing: UjsSpacing.sm) {
                        ForEach(1...11, id: \.self) { period in
                            let slot = UjsClassSchedule.shared.slotForCourse(
                                firstPeriod: Int32(period),
                                periodCount: 1,
                                room: "",
                                month: month
                            )
                            let title = slot.map { "第\(period)节 (\($0.startText))" } ?? "第\(period)节"
                            let selected = selectedPeriods.contains(period)
                            Button {
                                onToggle(period)
                            } label: {
                                Text(title)
                                    .font(.subheadline.weight(selected ? .semibold : .regular))
                                    .monospacedDigit()
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    .foregroundStyle(selected ? Color.accentColor : Color.primary)
                                    .background(
                                        selected ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary,
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle("选择自习节次")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct StudyRecommendationCard: View {
    let recommendation: StudyRecommendation
    let filter: EmptyClassroomFilterState
    let onEvent: (EmptyClassroomUiEvent) -> Void
    let onOpenTimetable: () -> Void

    private var suggestedInts: [Int] {
        recommendation.suggestedPeriods.map(\.intValue)
    }

    private var selectedInts: [Int] {
        filter.selectedPeriods.map(\.intValue)
    }

    private var hasSuggestedGap: Bool {
        !suggestedInts.isEmpty
    }

    private var alreadyOnGapFilter: Bool {
        hasSuggestedGap
            && filter.selectedDateIso == recommendation.dateIso
            && selectedInts == suggestedInts
            && filter.selectedBuildingId.isEmpty
            && !filter.onlyFavoriteBuildings
            && filter.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && filter.minCapacity == nil
    }

    private var phaseBadgeLabel: String {
        if recommendation.anchorIsExam { return "考试锚点" }
        switch recommendation.phase {
        case .noClassToday: return "当天无课"
        case .dayFinished: return "今日已结束"
        case .noTimetable: return "未同步课表"
        case .beforeFirstClass: return hasSuggestedGap ? "课前空档" : "课表参考"
        case .betweenClasses: return hasSuggestedGap ? "课间空档" : "课表参考"
        case .afterClasses: return hasSuggestedGap ? "课后自习" : "课表参考"
        }
    }

    private var metaChips: [String] {
        var result: [String] = []
        if hasSuggestedGap {
            result.append("建议 \(StudyDateFormatting.compactPeriods(recommendation.suggestedPeriods))")
        }
        if let minutes = recommendation.gapMinutes?.intValue, minutes > 0 {
            result.append("课表空档 \(minutes) 分钟")
        }
        if let prev = recommendation.previousBuilding, !prev.isEmpty,
           let next = recommendation.anchorBuilding, !next.isEmpty,
           prev != next {
            result.append("跨楼 \(prev) → \(next)")
        }
        if recommendation.sameBuildingCount > 0, let next = recommendation.anchorBuilding, !next.isEmpty {
            result.append("\(next) 当前空闲 \(recommendation.sameBuildingCount) 间")
        }
        return result
    }

    var body: some View {
        let showGapAction = hasSuggestedGap && !alreadyOnGapFilter
        let anchorOptionId = recommendation.anchorBuildingOptionId
        let showBuildingAction = anchorOptionId != nil && filter.selectedBuildingId != anchorOptionId
        let showTimetableAction = recommendation.phase == .noTimetable

        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .center, spacing: UjsSpacing.sm) {
                Image(systemName: hasSuggestedGap ? "calendar.badge.clock" : "graduationcap")
                    .foregroundStyle(.tint)
                    .accessibilityHidden(true)
                Text(recommendation.title)
                    .font(.headline)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(phaseBadgeLabel)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(recommendation.anchorIsExam ? UjsSemanticColors.warningTint : Color.accentColor)
                    .padding(.horizontal, UjsSpacing.sm)
                    .padding(.vertical, UjsSpacing.xs)
                    .background(
                        (recommendation.anchorIsExam ? UjsSemanticColors.warningTint : Color.accentColor).opacity(0.14),
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )
            }

            if !recommendation.detail.isEmpty {
                Text(recommendation.detail)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }

            if !metaChips.isEmpty {
                ScrollView(.horizontal) {
                    HStack(spacing: UjsSpacing.sm) {
                        ForEach(metaChips, id: \.self) { label in
                            Text(label)
                                .font(.caption.weight(.medium))
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, UjsSpacing.sm)
                                .padding(.vertical, UjsSpacing.xs)
                                .background(
                                    UjsSemanticColors.surfaceSecondary,
                                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                )
                        }
                    }
                }
                .scrollIndicators(.hidden)
            }

            if showGapAction || showBuildingAction || showTimetableAction {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: UjsSpacing.sm) {
                        actionButtons(
                            showGapAction: showGapAction,
                            anchorOptionId: showBuildingAction ? anchorOptionId : nil,
                            showTimetableAction: showTimetableAction
                        )
                    }
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        actionButtons(
                            showGapAction: showGapAction,
                            anchorOptionId: showBuildingAction ? anchorOptionId : nil,
                            showTimetableAction: showTimetableAction
                        )
                    }
                }
            }

            if !recommendation.recommendedRooms.isEmpty {
                Divider()
                VStack(spacing: UjsSpacing.sm) {
                    ForEach(Array(recommendation.recommendedRooms.prefix(3)), id: \.room.roomId) { item in
                        StudyRecommendedRoomRow(
                            item: item,
                            fitsGapLabel: recommendation.phase == .afterClasses ? "覆盖完整空档" : "可连坐至上课前",
                            isFavoriteBuilding: filter.favoriteBuildingIds.contains(item.room.buildingId)
                        ) {
                            onEvent(EmptyClassroomUiEventToggleFavoriteBuilding(buildingId: item.room.buildingId))
                        }
                    }
                }
            }
        }
        .privacySensitive()
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    @ViewBuilder
    private func actionButtons(
        showGapAction: Bool,
        anchorOptionId: String?,
        showTimetableAction: Bool
    ) -> some View {
        if showGapAction {
            Button {
                onEvent(EmptyClassroomUiEventApplyScheduleGapFilter.shared)
            } label: {
                Text("按空档查空教室")
                    .font(.subheadline.weight(.medium))
                    .padding(.horizontal, UjsSpacing.md)
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
        }
        if let optionId = anchorOptionId {
            Button {
                onEvent(EmptyClassroomUiEventSelectBuilding(buildingId: optionId))
            } label: {
                Text("只看\(recommendation.anchorBuilding ?? "目标楼")")
                    .font(.subheadline.weight(.medium))
                    .padding(.horizontal, UjsSpacing.md)
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
        }
        if showTimetableAction {
            Button(action: onOpenTimetable) {
                Text("去课表页同步")
                    .font(.subheadline.weight(.medium))
                    .padding(.horizontal, UjsSpacing.md)
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
        }
    }
}

private struct StudyRecommendedRoomRow: View {
    let item: StudyRecommendedRoom
    let fitsGapLabel: String
    let isFavoriteBuilding: Bool
    let onToggleFavorite: () -> Void

    private var proximityLabel: String {
        switch item.proximity {
        case .sameBuilding: return "同楼"
        case .nearbyCluster: return "邻近片区"
        case .otherBuilding: return "连空兜底"
        }
    }

    private var proximityAccent: Color {
        switch item.proximity {
        case .sameBuilding: return Color.accentColor
        case .nearbyCluster: return UjsSemanticColors.successTint
        case .otherBuilding: return Color.secondary
        }
    }

    var body: some View {
        HStack(alignment: .center, spacing: UjsSpacing.sm) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                HStack(spacing: UjsSpacing.sm) {
                    Text(item.room.name)
                        .font(.subheadline.weight(.semibold))
                        .monospacedDigit()
                    Text(proximityLabel)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(proximityAccent)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(
                            proximityAccent.opacity(0.14),
                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        )
                    if item.fitsEntireGap {
                        Text(fitsGapLabel)
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(UjsSemanticColors.warningTint)
                            .padding(.horizontal, UjsSpacing.sm)
                            .padding(.vertical, UjsSpacing.xs)
                            .background(
                                UjsSemanticColors.warningTint.opacity(0.14),
                                in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                            )
                    }
                }
                let details = [item.reasonLabel, item.room.availabilitySummary]
                    .filter { !$0.isEmpty }
                    .joined(separator: " · ")
                Text(details)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Button(action: onToggleFavorite) {
                Image(systemName: isFavoriteBuilding ? "star.fill" : "star")
                    .font(.body)
                    .foregroundStyle(isFavoriteBuilding ? Color.accentColor : Color.secondary)
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isFavoriteBuilding ? "取消收藏\(item.room.buildingName)" : "收藏\(item.room.buildingName)")
        }
        .padding(.leading, UjsSpacing.md)
        .padding(.trailing, UjsSpacing.xs)
        .padding(.vertical, UjsSpacing.sm)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
        )
    }
}
