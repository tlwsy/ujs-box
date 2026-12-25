import SwiftUI
@preconcurrency import UJSBoxShared

struct StudyFilterCard: View {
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
