import SwiftUI
import WidgetKit

// MARK: - Timeline Entry & Provider

struct TimetableWidgetEntry: TimelineEntry, Sendable {
    let date: Date
    let snapshot: TimetableWidgetSnapshotDTO?
}

struct TimetableWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> TimetableWidgetEntry {
        TimetableWidgetEntry(date: .now, snapshot: Self.sampleSnapshot)
    }

    func getSnapshot(in context: Context, completion: @escaping (TimetableWidgetEntry) -> Void) {
        if context.isPreview {
            completion(TimetableWidgetEntry(date: .now, snapshot: TimetableWidgetBridge.loadSnapshot() ?? Self.sampleSnapshot))
            return
        }
        completion(TimetableWidgetEntry(date: .now, snapshot: TimetableWidgetBridge.loadSnapshot()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<TimetableWidgetEntry>) -> Void) {
        let now = Date.now
        guard let snapshot = TimetableWidgetBridge.loadSnapshot() else {
            let entry = TimetableWidgetEntry(date: now, snapshot: nil)
            completion(Timeline(entries: [entry], policy: .after(now.addingTimeInterval(3600))))
            return
        }

        let dates = TimetableWidgetBridge.timelineTransitionDates(for: snapshot, startingAt: now)
        let entries = dates.map { TimetableWidgetEntry(date: $0, snapshot: snapshot) }
        let reloadDate = TimetableWidgetBridge.nextShanghaiMidnight(after: now)
        completion(Timeline(entries: entries, policy: .after(reloadDate)))
    }

    private static var sampleSnapshot: TimetableWidgetSnapshotDTO {
        let now = Int64(Date.now.timeIntervalSince1970)
        return TimetableWidgetSnapshotDTO(
            schemaVersion: 1,
            generatedAtEpochSeconds: now,
            termLabel: "2026-2027 第一学期",
            currentWeek: 16,
            weekStatusLabel: "第 16 周",
            todayDateIso: TimetableWidgetBridge.shanghaiDateComponents(for: .now).dateIso,
            todayWeekday: TimetableWidgetBridge.shanghaiDateComponents(for: .now).weekday,
            todayHolidayBadge: nil,
            tomorrowDateIso: TimetableWidgetBridge.shanghaiDateComponents(for: .now.addingTimeInterval(86400)).dateIso,
            tomorrowWeekday: TimetableWidgetBridge.shanghaiDateComponents(for: .now.addingTimeInterval(86400)).weekday,
            tomorrowHolidayBadge: nil,
            todayItems: [
                TimetableWidgetCourseDTO(
                    courseId: "preview-1",
                    displayTitle: "高等数学",
                    fullTitle: "高等数学(上)",
                    room: "三江楼 201",
                    periodLabel: "第1-2节",
                    firstPeriod: 1,
                    periodCount: 2,
                    startEpochSeconds: now + 900,
                    endEpochSeconds: now + 6900,
                    startText: "08:00",
                    endText: "09:40",
                    staggerBadge: nil,
                    transitionHintLabel: nil,
                    toneIndex: 0,
                    isExam: false,
                    isCancelled: false,
                    note: nil
                ),
                TimetableWidgetCourseDTO(
                    courseId: "preview-2",
                    displayTitle: "大学物理",
                    fullTitle: "大学物理（理论）",
                    room: "三山楼 305",
                    periodLabel: "第3-4节",
                    firstPeriod: 3,
                    periodCount: 2,
                    startEpochSeconds: now + 9300,
                    endEpochSeconds: now + 15300,
                    startText: "10:20",
                    endText: "12:00",
                    staggerBadge: "+20分",
                    transitionHintLabel: "三江楼 → 三山楼 · 间隔 40 分钟",
                    toneIndex: 3,
                    isExam: false,
                    isCancelled: false,
                    note: nil
                ),
            ],
            tomorrowPreviewItems: [],
            weekCompactItems: [
                TimetableWidgetWeekMiniDTO(courseId: "w1", weekday: 1, firstPeriod: 1, periodCount: 2, displayTitle: "高等数学", room: "三江楼 201", startText: "08:00", toneIndex: 0, isExam: false),
                TimetableWidgetWeekMiniDTO(courseId: "w2", weekday: 1, firstPeriod: 3, periodCount: 2, displayTitle: "大学物理", room: "三山楼 305", startText: "10:20", toneIndex: 3, isExam: false),
                TimetableWidgetWeekMiniDTO(courseId: "w3", weekday: 2, firstPeriod: 3, periodCount: 2, displayTitle: "思想道德", room: "讲堂群 102", startText: "10:20", toneIndex: 5, isExam: false),
                TimetableWidgetWeekMiniDTO(courseId: "w4", weekday: 3, firstPeriod: 5, periodCount: 2, displayTitle: "大学英语", room: "主楼 206", startText: "14:00", toneIndex: 1, isExam: false),
                TimetableWidgetWeekMiniDTO(courseId: "w5", weekday: 4, firstPeriod: 1, periodCount: 2, displayTitle: "工程材料", room: "三山楼 510", startText: "08:00", toneIndex: 2, isExam: false),
            ]
        )
    }
}

// MARK: - Today & Lock Screen Widget

struct TimetableTodayWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: TimetableWidgetBridge.todayWidgetKind, provider: TimetableWidgetProvider()) { entry in
            TimetableTodayWidgetView(entry: entry)
                .containerBackground(.fill.tertiary, for: .widget)
                .widgetURL(URL(string: "ujsbox://academic"))
        }
        .configurationDisplayName("今日课表")
        .description("实时显示江大错峰开课时间、教室与晚间明日预告，支持锁屏与桌面。")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular, .accessoryInline])
    }
}

// MARK: - Weekly Overview Widget

struct TimetableWeekWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: TimetableWidgetBridge.weekWidgetKind, provider: TimetableWidgetProvider()) { entry in
            TimetableWeekWidgetView(entry: entry)
                .containerBackground(.fill.tertiary, for: .widget)
                .widgetURL(URL(string: "ujsbox://academic"))
        }
        .configurationDisplayName("本周课表概览")
        .description("一屏速览今日安排与本周课程分布。")
        .supportedFamilies([.systemLarge])
    }
}

// MARK: - Today Widget Views

private struct TimetableTodayWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: TimetableWidgetEntry

    var body: some View {
        switch family {
        case .accessoryInline:
            inlineView
        case .accessoryRectangular:
            rectangularView
        case .systemSmall:
            smallView
        default:
            mediumView
        }
    }

    private var resolution: TimetableWidgetDayResolution? {
        guard let snapshot = entry.snapshot else { return nil }
        return TimetableWidgetBridge.resolveDay(snapshot: snapshot, at: entry.date)
    }

    @ViewBuilder
    private var inlineView: some View {
        if let res = resolution, let focus = res.focusItem {
            let prefix = res.mode == .tomorrowPreview ? "明 " : ""
            let roomText = focus.room.isEmpty ? "" : " · \(focus.room)"
            Label("\(prefix)\(focus.startText) \(focus.displayTitle)\(roomText)", systemImage: "calendar")
        } else if let res = resolution {
            Label(res.statusBadge, systemImage: "calendar")
        } else {
            Label("UJS Box 课表", systemImage: "calendar")
        }
    }

    @ViewBuilder
    private var rectangularView: some View {
        if let res = resolution, let focus = res.focusItem {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 4) {
                    Text(res.statusBadge)
                        .font(.caption2.weight(.semibold))
                    Text("\(focus.startText)-\(focus.endText)")
                        .font(.caption2)
                        .monospacedDigit()
                    if let badge = focus.staggerBadge, !badge.isEmpty {
                        Text(badge)
                            .font(.caption2.weight(.medium))
                            .monospacedDigit()
                    }
                }
                .foregroundStyle(.secondary)
                .lineLimit(1)

                Text(focus.displayTitle)
                    .font(.headline)
                    .lineLimit(1)

                Text(focus.room.isEmpty ? "地点待定" : focus.room)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else if let res = resolution {
            VStack(alignment: .leading, spacing: 4) {
                Text(res.statusBadge)
                    .font(.headline)
                Text(res.headerSubtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Text("UJS Box 课表")
                    .font(.headline)
                Text("打开应用同步课表")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder
    private var smallView: some View {
        if let res = resolution {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 4) {
                    WidgetStatusPill(text: res.statusBadge, highlighted: res.mode == .ongoing)
                    Spacer(minLength: 4)
                    if let holiday = res.holidayBadge, !holiday.isEmpty {
                        Text(holiday)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(Color.accentColor)
                            .lineLimit(1)
                    }
                }

                if let focus = res.focusItem {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(focus.displayTitle)
                            .font(.headline)
                            .lineLimit(2)

                        Text(focus.room.isEmpty ? "地点待定" : focus.room)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)

                        HStack(spacing: 4) {
                            Text("\(focus.startText)-\(focus.endText)")
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(widgetAccentColor(for: focus.toneIndex))
                            if let badge = focus.staggerBadge, !badge.isEmpty {
                                Text(badge)
                                    .font(.caption2.weight(.medium))
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .lineLimit(1)
                    }

                    Spacer(minLength: 0)

                    if let countdownRange = liveCountdownRange(for: focus, mode: res.mode, at: entry.date) {
                        HStack(spacing: 4) {
                            Text(res.mode == .ongoing ? "距下课" : "距上课")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                            Text(timerInterval: countdownRange, countsDown: true)
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(Color.accentColor)
                        }
                        .lineLimit(1)
                    } else {
                        Text(res.headerSubtitle)
                            .font(.caption2)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                } else {
                    Spacer(minLength: 0)
                    Text(emptyMessage(for: res.mode))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                    Text(res.headerSubtitle)
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            emptySyncView
        }
    }

    @ViewBuilder
    private var mediumView: some View {
        if let res = resolution {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    WidgetStatusPill(text: res.statusBadge, highlighted: res.mode == .ongoing)
                    Text(res.headerSubtitle)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    if let holiday = res.holidayBadge, !holiday.isEmpty {
                        Text(holiday)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(Color.accentColor)
                            .lineLimit(1)
                    }
                }

                if res.listItems.isEmpty {
                    Spacer(minLength: 0)
                    Text(emptyMessage(for: res.mode))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                    Spacer(minLength: 0)
                } else {
                    VStack(spacing: 8) {
                        ForEach(Array(res.listItems.prefix(2).enumerated()), id: \.element.id) { index, item in
                            WidgetCourseRowView(
                                item: item,
                                isOngoingHighlight: index == 0 && res.mode == .ongoing,
                                showTransition: index == 0
                            )
                        }
                    }
                    if res.listItems.count > 2 {
                        Text("还有 \(res.listItems.count - 2) 节课程 · 轻触展开完整课表")
                            .font(.caption2)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            emptySyncView
        }
    }

    private var emptySyncView: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label("UJS Box 课表", systemImage: "calendar")
                .font(.headline)
                .foregroundStyle(Color.accentColor)
            Text("打开应用同步江大课表后，抬手即可查看错峰开课时间、教室与明日预告。")
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(3)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
    }
}

// MARK: - Large Week Overview Widget View

private struct TimetableWeekWidgetView: View {
    let entry: TimetableWidgetEntry

    var body: some View {
        if let snapshot = entry.snapshot {
            let res = TimetableWidgetBridge.resolveDay(snapshot: snapshot, at: entry.date)
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    WidgetStatusPill(text: res.statusBadge, highlighted: res.mode == .ongoing)
                    Text(res.headerSubtitle)
                        .font(.caption.weight(.medium))
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    Text(snapshot.termLabel)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                if res.listItems.isEmpty {
                    Text(emptyMessage(for: res.mode))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.vertical, 8)
                } else {
                    VStack(spacing: 8) {
                        ForEach(Array(res.listItems.prefix(2).enumerated()), id: \.element.id) { index, item in
                            WidgetCourseRowView(
                                item: item,
                                isOngoingHighlight: index == 0 && res.mode == .ongoing,
                                showTransition: index == 0
                            )
                        }
                    }
                }

                Divider()

                WidgetMiniWeekGrid(
                    items: snapshot.weekCompactItems,
                    highlightWeekday: res.highlightWeekday
                )
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            VStack(alignment: .leading, spacing: 8) {
                Label("UJS Box 本周课表", systemImage: "calendar")
                    .font(.headline)
                    .foregroundStyle(Color.accentColor)
                Text("打开应用完成登录并同步课表后，此处将自动展示本周课程分布与今日错峰日程。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
        }
    }
}

private struct WidgetMiniWeekGrid: View {
    let items: [TimetableWidgetWeekMiniDTO]
    let highlightWeekday: Int

    private let weekdayNames = ["", "一", "二", "三", "四", "五", "六", "日"]

    var body: some View {
        let grouped = Dictionary(grouping: items, by: \.weekday)
        let hasWeekend = !(grouped[6] ?? []).isEmpty || !(grouped[7] ?? []).isEmpty || highlightWeekday >= 6
        let days = hasWeekend ? Array(1...7) : Array(1...5)

        HStack(alignment: .top, spacing: 4) {
            ForEach(days, id: \.self) { day in
                let dayItems = (grouped[day] ?? []).prefix(4)
                let isToday = day == highlightWeekday
                VStack(alignment: .leading, spacing: 4) {
                    Text("周\(weekdayNames[day])")
                        .font(.caption2.weight(isToday ? .bold : .medium))
                        .foregroundStyle(isToday ? Color.accentColor : .secondary)
                        .frame(maxWidth: .infinity, alignment: .center)

                    if dayItems.isEmpty {
                        Text("无课")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                            .frame(maxWidth: .infinity, alignment: .center)
                            .padding(.top, 8)
                    } else {
                        ForEach(Array(dayItems), id: \.id) { item in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(item.displayTitle)
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                Text(item.startText)
                                    .font(.caption2)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(4)
                            .background(
                                widgetAccentColor(for: item.toneIndex).opacity(0.14),
                                in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                            )
                        }
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            }
        }
    }
}

// MARK: - Shared Widget Building Blocks

private struct WidgetStatusPill: View {
    let text: String
    let highlighted: Bool

    var body: some View {
        Text(text)
            .font(.caption2.weight(.semibold))
            .foregroundStyle(highlighted ? Color.white : Color.accentColor)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(
                highlighted ? Color.accentColor : Color.accentColor.opacity(0.14),
                in: Capsule()
            )
            .lineLimit(1)
    }
}

private struct WidgetCourseRowView: View {
    let item: TimetableWidgetCourseDTO
    let isOngoingHighlight: Bool
    let showTransition: Bool

    var body: some View {
        let accent = widgetAccentColor(for: item.toneIndex)
        HStack(spacing: 8) {
            Capsule()
                .fill(accent)
                .frame(width: 4)

            VStack(alignment: .leading, spacing: 4) {
                Text(item.startText)
                    .font(.caption.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(.primary)
                Text(item.staggerBadge ?? item.endText)
                    .font(.caption2)
                    .monospacedDigit()
                    .foregroundStyle(item.staggerBadge != nil ? accent : .secondary)
            }
            .frame(width: 44, alignment: .leading)

            VStack(alignment: .leading, spacing: 4) {
                Text(item.displayTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                Text(
                    [
                        item.room.isEmpty ? "地点待定" : item.room,
                        showTransition ? item.transitionHintLabel : nil,
                    ]
                    .compactMap { $0 }
                    .filter { !$0.isEmpty }
                    .joined(separator: " · ")
                )
                .font(.caption2)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 8)
        .background(
            isOngoingHighlight ? accent.opacity(0.16) : Color.secondary.opacity(0.10),
            in: RoundedRectangle(cornerRadius: 8, style: .continuous)
        )
    }
}

private func liveCountdownRange(
    for item: TimetableWidgetCourseDTO,
    mode: TimetableWidgetDisplayMode,
    at date: Date
) -> ClosedRange<Date>? {
    let start = Date(timeIntervalSince1970: TimeInterval(item.startEpochSeconds))
    let end = Date(timeIntervalSince1970: TimeInterval(item.endEpochSeconds))
    if mode == .ongoing, end > date {
        return min(start, date)...end
    }
    if mode == .upcoming, start > date, start.timeIntervalSince(date) <= 3 * 3600 {
        return date...start
    }
    return nil
}

private func emptyMessage(for mode: TimetableWidgetDisplayMode) -> String {
    switch mode {
    case .staleNeedSync:
        return "课表快照已跨天，轻触打开 UJS Box 自动更新今日排课。"
    case .allFinished:
        return "今日课程已全部结束，好好休息。"
    default:
        return "今日无课，享受自由时间。"
    }
}

private func widgetAccentColor(for toneIndex: Int) -> Color {
    let palette: [Color] = [
        .blue,
        .teal,
        .indigo,
        .green,
        .orange,
        .purple,
        .cyan,
        .pink,
    ]
    let idx = abs(toneIndex) % palette.count
    return palette[idx]
}
