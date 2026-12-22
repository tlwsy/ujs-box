import SwiftUI
@preconcurrency import UJSBoxShared

struct TimetableWeekPageView: View {
    let rendered: RenderedWeekTimetable
    let displayPrefs: TimetableDisplayPrefs
    let ongoingItem: RenderedCourseItem?
    let currentMinuteOfDay: Int32
    let homeWeek: Int32
    let onSelectItem: (RenderedCourseItem) -> Void
    let onSelectOverlap: ([RenderedCourseItem]) -> Void
    let onJumpToday: () -> Void

    private var periodHeight: CGFloat {
        switch displayPrefs.gridDensity {
        case .compact: return UjsTimetableMetrics.rowCompact
        case .standard: return UjsTimetableMetrics.rowStandard
        case .comfortable: return UjsTimetableMetrics.rowComfortable
        }
    }

    var body: some View {
        let visiblePeriods = min(11, max(8, Int(rendered.visiblePeriodCount)))
        let gutterMonth = rendered.days.first?.header.month ?? UjsClassSchedule.shared.currentShanghaiMonth()
        let hasAnySlots = rendered.days.contains { !$0.slots.isEmpty }

        VStack(spacing: 0) {
            TimetableDayHeaderRow(
                monthLabel: rendered.monthLabel,
                days: rendered.days,
                gutterWidth: UjsTimetableMetrics.gutterWidth
            )
            Divider().opacity(0.45)

            if !hasAnySlots {
                ScrollView {
                    UjsEmptyStateView(
                        systemImage: "calendar",
                        title: "第 \(rendered.week) 周暂无排课",
                        description: "可左右滑动切换周次，或在右上角设置中开启「显示非本周课程」查看整学期排课。",
                        actionTitle: rendered.week != homeWeek ? "回到第 \(homeWeek) 周" : nil,
                        onAction: rendered.week != homeWeek ? onJumpToday : nil
                    )
                }
            } else {
                ScrollView {
                    HStack(alignment: .top, spacing: UjsSpacing.xs) {
                        TimetablePeriodGutterView(
                            visiblePeriods: visiblePeriods,
                            shanghaiMonth: gutterMonth,
                            gutterWidth: UjsTimetableMetrics.gutterWidth,
                            periodHeight: periodHeight
                        )

                        ForEach(rendered.days, id: \.header.dateIso) { dayColumn in
                            TimetableDayColumnView(
                                dayColumn: dayColumn,
                                visiblePeriods: visiblePeriods,
                                periodHeight: periodHeight,
                                showClockTime: displayPrefs.showClockTimeOnGrid,
                                ongoingItem: ongoingItem,
                                currentMinuteOfDay: currentMinuteOfDay,
                                onSelectItem: onSelectItem,
                                onSelectOverlap: onSelectOverlap
                            )
                        }
                    }
                    .padding(.horizontal, UjsSpacing.sm)
                    .padding(.bottom, UjsSpacing.lg)
                }
            }
        }
    }
}

private struct TimetableDayHeaderRow: View {
    let monthLabel: String
    let days: [RenderedDayColumn]
    let gutterWidth: CGFloat

    var body: some View {
        HStack(spacing: UjsSpacing.xs) {
            Text(monthLabel)
                .font(.caption.weight(.medium))
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .frame(width: gutterWidth)

            ForEach(days, id: \.header.dateIso) { dayColumn in
                let header = dayColumn.header
                VStack(spacing: UjsSpacing.xs) {
                    Text("周\(academicWeekdayName(header.weekday))")
                        .font(.caption2.weight(header.isToday ? .semibold : .regular))
                        .foregroundStyle(header.isToday ? Color.accentColor : .secondary)

                    Text("\(header.dayOfMonth)")
                        .font(.caption.weight(header.isToday ? .semibold : .medium))
                        .monospacedDigit()
                        .foregroundStyle(.primary)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(
                            header.isToday ? Color.accentColor.opacity(0.16) : Color.clear,
                            in: Capsule()
                        )

                    if let badge = header.holidayBadge {
                        Text(badge)
                            .font(.caption2)
                            .foregroundStyle(header.isDayOff ? UjsSemanticColors.warningTint : Color.accentColor)
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.horizontal, UjsSpacing.sm)
        .padding(.vertical, UjsSpacing.xs)
    }
}

private struct TimetablePeriodGutterView: View {
    let visiblePeriods: Int
    let shanghaiMonth: Int32
    let gutterWidth: CGFloat
    let periodHeight: CGFloat

    var body: some View {
        VStack(spacing: 0) {
            ForEach(1...visiblePeriods, id: \.self) { period in
                VStack(spacing: UjsSpacing.xs) {
                    Text("\(period)")
                        .font(.caption.weight(.medium))
                        .monospacedDigit()
                    Text(UjsClassSchedule.shared.periodStartLabel(period: Int32(period), month: shanghaiMonth))
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                .frame(width: gutterWidth, height: periodHeight)
            }
        }
    }
}

private struct TimetableDayColumnView: View {
    let dayColumn: RenderedDayColumn
    let visiblePeriods: Int
    let periodHeight: CGFloat
    let showClockTime: Bool
    let ongoingItem: RenderedCourseItem?
    let currentMinuteOfDay: Int32
    let onSelectItem: (RenderedCourseItem) -> Void
    let onSelectOverlap: ([RenderedCourseItem]) -> Void

    var body: some View {
        let isToday = dayColumn.header.isToday
        let indicatorY = isToday
            ? computeCurrentTimeOffsetY(
                minuteOfDay: currentMinuteOfDay,
                visiblePeriods: visiblePeriods,
                periodHeight: periodHeight,
                month: dayColumn.header.month
            )
            : nil

        ZStack(alignment: .topLeading) {
            VStack(spacing: 0) {
                ForEach(0..<visiblePeriods, id: \.self) { index in
                    let isSessionBreak = index == 4 || index == 8
                    VStack(spacing: 0) {
                        Divider().opacity(isSessionBreak ? 0.75 : 0.35)
                        Spacer()
                    }
                    .frame(height: periodHeight)
                }
            }
            .frame(maxWidth: .infinity)
            .background(isToday ? Color.accentColor.opacity(0.06) : Color.clear)

            ForEach(dayColumn.slots, id: \.slotId) { slot in
                if Int(slot.firstPeriod) <= visiblePeriods {
                    TimetableSlotCardButton(
                        slot: slot,
                        visiblePeriods: visiblePeriods,
                        periodHeight: periodHeight,
                        showClockTime: showClockTime,
                        isOngoing: isToday &&
                            (slot.primary.kind == .active || slot.primary.kind == .exam) &&
                            ongoingItem != nil &&
                            slot.primary.origin == ongoingItem?.origin &&
                            slot.primary.course.courseId == ongoingItem?.course.courseId &&
                            slot.primary.course.firstPeriod == ongoingItem?.course.firstPeriod &&
                            slot.primary.course.weekday == ongoingItem?.course.weekday,
                        onSelectItem: onSelectItem,
                        onSelectOverlap: onSelectOverlap
                    )
                }
            }

            if let indicatorY {
                CurrentTimeLineView()
                    .padding(.top, max(0, indicatorY - UjsSpacing.xs))
            }
        }
        .frame(maxWidth: .infinity)
    }
}

private struct CurrentTimeLineView: View {
    var body: some View {
        HStack(spacing: 0) {
            Circle()
                .fill(UjsSemanticColors.currentTimeTint)
                .frame(width: UjsSpacing.sm, height: UjsSpacing.sm)
            Rectangle()
                .fill(UjsSemanticColors.currentTimeTint)
                .frame(height: 2)
        }
        .allowsHitTesting(false)
    }
}

private struct TimetableSlotCardButton: View {
    let slot: RenderedGridSlot
    let visiblePeriods: Int
    let periodHeight: CGFloat
    let showClockTime: Bool
    let isOngoing: Bool
    let onSelectItem: (RenderedCourseItem) -> Void
    let onSelectOverlap: ([RenderedCourseItem]) -> Void

    var body: some View {
        let primary = slot.primary
        let isGhost = primary.kind == .ghost
        let isCancelled = primary.kind == .cancelled
        let isExam = primary.kind == .exam
        let clampedLast = min(visiblePeriods, Int(slot.lastPeriod))
        let span = max(1, clampedLast - Int(slot.firstPeriod) + 1)
        let extraCount = slot.items.count - 1
        let cardHeight = CGFloat(span) * periodHeight - UjsSpacing.xs
        let topOffset = CGFloat(Int(slot.firstPeriod) - 1) * periodHeight
        let tones = UjsSemanticColors.courseTones
        let toneIndex = max(0, min(tones.count - 1, Int(primary.toneIndex)))
        let fillColor: Color = {
            if isExam { return UjsSemanticColors.examTint.opacity(0.16) }
            if isCancelled { return UjsSemanticColors.surfaceSecondary.opacity(0.58) }
            if isGhost { return UjsSemanticColors.surfaceSecondary.opacity(0.65) }
            return primary.isPassedToday ? tones[toneIndex].opacity(0.55) : tones[toneIndex]
        }()
        let titleText: String = {
            if isExam { return "[考] \(primary.displayTitle)" }
            if isCancelled { return "[停] \(primary.displayTitle)" }
            if isGhost { return "[非本周] \(primary.displayTitle)" }
            if primary.isRescheduled { return "[调] \(primary.displayTitle)" }
            return primary.displayTitle
        }()
        let secondaryLine = primary.course.room

        Button {
            if slot.items.count == 1 {
                onSelectItem(primary)
            } else {
                onSelectOverlap(slot.items)
            }
        } label: {
            ZStack(alignment: .bottomTrailing) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(titleText)
                        .font(.caption2.weight(isGhost || isCancelled ? .regular : .semibold))
                        .strikethrough(isCancelled)
                        .foregroundStyle(.primary)
                        .lineLimit(span >= 2 ? 3 : 1)
                        .multilineTextAlignment(.leading)

                    if !secondaryLine.isEmpty {
                        Text(secondaryLine)
                            .font(.caption2)
                            .foregroundStyle(.primary)
                            .lineLimit(span >= 2 ? 2 : 1)
                    }

                    Spacer(minLength: 0)

                    if showClockTime, let clockSlot = primary.clockSlot, (span >= 2 || primary.staggerBadge != nil || isExam) {
                        let timeText = [clockSlot.startText, primary.staggerBadge ?? ""]
                            .filter { !$0.isEmpty }
                            .joined(separator: " ")
                        Text(timeText)
                            .font(.caption2.weight(primary.staggerBadge != nil || isExam ? .semibold : .regular))
                            .monospacedDigit()
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

                if extraCount > 0 {
                    Text("+\(extraCount)")
                        .font(.caption2.weight(.semibold))
                        .monospacedDigit()
                        .padding(.horizontal, UjsSpacing.xs)
                        .background(
                            UjsSemanticColors.surfaceSecondary.opacity(0.9),
                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        )
                }
            }
            .padding(UjsSpacing.xs)
            .frame(maxWidth: .infinity, minHeight: cardHeight, maxHeight: cardHeight, alignment: .topLeading)
            .background(
                fillColor,
                in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
            )
            .overlay {
                if isOngoing {
                    RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        .strokeBorder(Color.accentColor, lineWidth: 2)
                } else if isExam {
                    RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        .strokeBorder(UjsSemanticColors.examTint.opacity(0.45), lineWidth: 1)
                } else if isGhost || isCancelled {
                    RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        .strokeBorder(Color.secondary.opacity(0.45), style: StrokeStyle(lineWidth: 1, dash: [5, 4]))
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityHint(extraCount > 0 ? "查看重叠日程" : "查看日程详情")
        }
        .buttonStyle(.plain)
        .padding(.top, topOffset)
    }
}

struct TimetableListPaneView: View {
    let rendered: RenderedWeekTimetable
    let homeWeek: Int32
    let onSelectItem: (RenderedCourseItem) -> Void
    let onJumpToday: () -> Void

    var body: some View {
        let nonEmptyDays = rendered.days.filter { col in
            col.slots.contains { !$0.items.isEmpty }
        }

        if nonEmptyDays.isEmpty {
            ScrollView {
                UjsEmptyStateView(
                    systemImage: "calendar",
                    title: "第 \(rendered.week) 周暂无排课",
                    description: "点击顶部周次可快速跳转其他教学周，或在设置中显示非本周课程。",
                    actionTitle: rendered.week != homeWeek ? "回到第 \(homeWeek) 周" : nil,
                    onAction: rendered.week != homeWeek ? onJumpToday : nil
                )
            }
        } else {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: UjsSpacing.md) {
                    ForEach(nonEmptyDays, id: \.header.dateIso) { dayColumn in
                        let header = dayColumn.header
                        HStack {
                            Text("周\(academicWeekdayName(header.weekday)) · \(header.month)月\(header.dayOfMonth)日\(header.isToday ? " · 今天" : "")")
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(header.isToday ? Color.accentColor : .secondary)
                            Spacer()
                            if let badge = header.holidayBadge {
                                Text(badge)
                                    .font(.caption)
                                    .foregroundStyle(.tint)
                            }
                        }
                        .padding(.top, UjsSpacing.xs)

                        let flatItems = dayColumn.slots.flatMap(\.items)
                        ForEach(Array(flatItems.enumerated()), id: \.offset) { _, item in
                            TimetableListCardRow(item: item, onSelectItem: onSelectItem)
                        }
                    }
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.top, UjsSpacing.md)
                .padding(.bottom, UjsSpacing.xxxl * 2)
            }
        }
    }
}

private struct TimetableListCardRow: View {
    let item: RenderedCourseItem
    let onSelectItem: (RenderedCourseItem) -> Void

    var body: some View {
        let course = item.course
        let isGhost = item.kind == .ghost
        let isCancelled = item.kind == .cancelled
        let isExam = item.kind == .exam
        let tones = UjsSemanticColors.courseTones
        let toneIndex = max(0, min(tones.count - 1, Int(item.toneIndex)))
        let creditText = formatAcademicCredit(course.credit?.doubleValue)
        let rightTag: String? = {
            if isExam { return "考试" }
            if isCancelled { return "已停课" }
            if isGhost { return "非本周" }
            if item.origin == .custom { return "自定义" }
            if item.isRescheduled { return "已调课" }
            return creditText.map { "\($0) 学分" }
        }()

        Button {
            onSelectItem(item)
        } label: {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                HStack {
                    Text(course.title)
                        .font(.headline)
                        .strikethrough(isCancelled)
                        .foregroundStyle(isExam ? UjsSemanticColors.examTint : (isGhost || isCancelled ? .secondary : .primary))
                    Spacer()
                    if let rightTag {
                        Text(rightTag)
                            .font(.caption.weight(.medium))
                            .monospacedDigit()
                            .foregroundStyle(isExam ? UjsSemanticColors.examTint : .secondary)
                    }
                }

                HStack {
                    Text(course.room.isEmpty ? "地点待定" : course.room)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                    let clock = item.clockSlot.map { " · \($0.startText)–\($0.endText)" } ?? ""
                    let stagger = item.staggerBadge.map { " (\($0))" } ?? ""
                    let timeLine = isExam && item.clockSlot != nil
                        ? (item.clockSlot.map { "\($0.startText)–\($0.endText)" } ?? "时间待定")
                        : "\(formatAcademicPeriodRange(course.weekday, firstPeriod: course.firstPeriod, periodCount: course.periodCount))\(clock)\(stagger)"
                    Text(timeLine)
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }

                let meta = [item.note ?? "", course.teacher, course.weeksLabel].filter { !$0.isEmpty }.joined(separator: " · ")
                if !meta.isEmpty {
                    Text(meta)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(
                isExam
                    ? UjsSemanticColors.examTint.opacity(0.14)
                    : (isGhost || isCancelled ? UjsSemanticColors.surfaceSecondary : tones[toneIndex]),
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
            .accessibilityElement(children: .combine)
        }
        .buttonStyle(.plain)
    }
}

private func computeCurrentTimeOffsetY(
    minuteOfDay: Int32,
    visiblePeriods: Int,
    periodHeight: CGFloat,
    month: Int32
) -> CGFloat? {
    var slots: [(Int, CourseClockSlot)] = []
    for period in 1...visiblePeriods {
        if let slot = UjsClassSchedule.shared.slotForCourse(
            firstPeriod: Int32(period),
            periodCount: 1,
            room: "",
            month: month
        ) {
            slots.append((period, slot))
        }
    }
    guard let first = slots.first?.1.startMinuteOfDay,
          let last = slots.last?.1.endMinuteOfDay,
          minuteOfDay >= first,
          minuteOfDay <= last else {
        return nil
    }

    for (index, entry) in slots.enumerated() {
        let (period, slot) = entry
        if minuteOfDay >= slot.startMinuteOfDay && minuteOfDay <= slot.endMinuteOfDay {
            let duration = max(1, slot.endMinuteOfDay - slot.startMinuteOfDay)
            let fraction = CGFloat(minuteOfDay - slot.startMinuteOfDay) / CGFloat(duration)
            return periodHeight * (CGFloat(period - 1) + fraction)
        }
        if index + 1 < slots.count {
            let nextSlot = slots[index + 1].1
            if minuteOfDay > slot.endMinuteOfDay && minuteOfDay < nextSlot.startMinuteOfDay {
                return periodHeight * CGFloat(period)
            }
        }
    }
    return nil
}
