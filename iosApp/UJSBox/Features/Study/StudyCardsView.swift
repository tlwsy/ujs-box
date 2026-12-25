import SwiftUI
@preconcurrency import UJSBoxShared

struct StudySourceCard: View {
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

struct StudyEmptyClassroomRowCard: View {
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

struct StudyRecommendationCard: View {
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
