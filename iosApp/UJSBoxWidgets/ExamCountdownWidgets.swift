import SwiftUI
import WidgetKit

private enum ExamWidgetTokens {
    static let examTint = Color.red
    static let pillHighlightForeground = Color.white
    static let cardCornerRadius: CGFloat = 16
    static let smallCornerRadius: CGFloat = 8
}

// MARK: - Timeline Entry & Provider

struct ExamCountdownWidgetEntry: TimelineEntry, Sendable {
    let date: Date
    let snapshot: ExamCountdownWidgetSnapshotDTO?
}

struct ExamCountdownWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> ExamCountdownWidgetEntry {
        ExamCountdownWidgetEntry(date: .now, snapshot: Self.sampleSnapshot)
    }

    func getSnapshot(in context: Context, completion: @escaping (ExamCountdownWidgetEntry) -> Void) {
        if context.isPreview {
            completion(ExamCountdownWidgetEntry(date: .now, snapshot: ExamCountdownWidgetBridge.loadSnapshot() ?? Self.sampleSnapshot))
            return
        }
        completion(ExamCountdownWidgetEntry(date: .now, snapshot: ExamCountdownWidgetBridge.loadSnapshot()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ExamCountdownWidgetEntry>) -> Void) {
        let now = Date.now
        guard let snapshot = ExamCountdownWidgetBridge.loadSnapshot() else {
            let entry = ExamCountdownWidgetEntry(date: now, snapshot: nil)
            completion(Timeline(entries: [entry], policy: .after(now.addingTimeInterval(3600))))
            return
        }
        let dates = ExamCountdownWidgetBridge.timelineTransitionDates(for: snapshot, startingAt: now)
        let entries = dates.map { ExamCountdownWidgetEntry(date: $0, snapshot: snapshot) }
        let reloadDate = TimetableWidgetBridge.nextShanghaiMidnight(after: now)
        completion(Timeline(entries: entries, policy: .after(reloadDate)))
    }

    private static var sampleSnapshot: ExamCountdownWidgetSnapshotDTO {
        let now = Int64(Date.now.timeIntervalSince1970)
        return ExamCountdownWidgetSnapshotDTO(
            schemaVersion: 1,
            generatedAtEpochSeconds: now,
            termLabel: "2026-2027 第一学期",
            weekStatusLabel: "第 17 周",
            upcomingExams: [
                ExamCountdownWidgetExamDTO(
                    examId: "sample-1",
                    courseName: "高等数学",
                    examTimeText: "2026-12-30 08:30-10:30",
                    dateIso: "2026-12-30",
                    startText: "08:30",
                    endText: "10:30",
                    startEpochSeconds: now + 3 * 86_400 + 7_200,
                    endEpochSeconds: now + 3 * 86_400 + 14_400,
                    location: "三江楼 201",
                    seatNumber: "18",
                    termLabel: "2026-2027 第一学期",
                    isTimeParsed: true
                ),
                ExamCountdownWidgetExamDTO(
                    examId: "sample-2",
                    courseName: "大学物理",
                    examTimeText: "2027-01-03 14:00-16:00",
                    dateIso: "2027-01-03",
                    startText: "14:00",
                    endText: "16:00",
                    startEpochSeconds: now + 7 * 86_400 + 7_200,
                    endEpochSeconds: now + 7 * 86_400 + 14_400,
                    location: "三山楼 305",
                    seatNumber: "09",
                    termLabel: "2026-2027 第一学期",
                    isTimeParsed: true
                ),
            ],
            unscheduledExamCount: 0,
            fallbackNextCourse: nil,
            fallbackNextCourseDayLabel: nil,
            holidayCountdown: ExamCountdownWidgetHolidayDTO(
                title: "距本学期结束",
                subtitle: "2027-01-17",
                targetDateIso: "2027-01-17",
                daysRemaining: 22
            )
        )
    }
}

// MARK: - Widget Definition

struct ExamCountdownWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: ExamCountdownWidgetBridge.examWidgetKind, provider: ExamCountdownWidgetProvider()) { entry in
            ExamCountdownWidgetView(entry: entry)
                .containerBackground(.fill.tertiary, for: .widget)
                .widgetURL(deepLinkURL(for: entry))
        }
        .configurationDisplayName("考试倒计时")
        .description("显示下一场考试倒计时、考场与座位号，考完自动切换；无考试时显示下节课或假期倒计时。")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular, .accessoryInline])
    }

    private func deepLinkURL(for entry: ExamCountdownWidgetEntry) -> URL? {
        guard let snapshot = entry.snapshot else {
            return URL(string: "ujsbox://academic?tab=exams")
        }
        let resolved = ExamCountdownWidgetBridge.resolve(snapshot: snapshot, at: entry.date)
        if resolved.nextExam != nil || resolved.unscheduledExamCount > 0 {
            return URL(string: "ujsbox://academic?tab=exams")
        }
        return URL(string: "ujsbox://academic")
    }
}

// MARK: - Views

private struct ExamCountdownWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: ExamCountdownWidgetEntry

    private var resolution: ExamWidgetResolution? {
        guard let snapshot = entry.snapshot else { return nil }
        return ExamCountdownWidgetBridge.resolve(snapshot: snapshot, at: entry.date)
    }

    var body: some View {
        switch family {
        case .accessoryInline:
            inlineView
        case .accessoryRectangular:
            rectangularView
        case .systemSmall:
            smallView
        case .systemLarge:
            largeView
        default:
            mediumView
        }
    }

    @ViewBuilder
    private var inlineView: some View {
        if let res = resolution, let next = res.nextExam {
            Label("\(next.exam.courseName) · \(next.countdownText)", systemImage: "checklist")
                .monospacedDigit()
        } else if let res = resolution, let course = res.fallbackCourse {
            Label("\(res.fallbackCourseDayLabel ?? "下节") \(course.startText) \(course.displayTitle)", systemImage: "calendar")
                .monospacedDigit()
        } else if let res = resolution, let days = res.holidayDaysRemaining {
            Label("\(res.holidayTitle ?? "倒计时") \(days) 天", systemImage: "sun.max")
                .monospacedDigit()
        } else {
            Label("UJS Box 考试倒计时", systemImage: "checklist")
        }
    }

    @ViewBuilder
    private var rectangularView: some View {
        if let res = resolution, let next = res.nextExam {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 4) {
                    Text(next.phase == .ongoing ? "正在考试" : "考试倒计时")
                        .font(.caption2.weight(.semibold))
                    if let range = next.liveTimerRange {
                        Text(timerInterval: range, countsDown: true)
                            .font(.caption2.weight(.semibold))
                            .monospacedDigit()
                    } else {
                        Text(next.countdownText)
                            .font(.caption2.weight(.semibold))
                            .monospacedDigit()
                    }
                }
                .foregroundStyle(.secondary)
                .lineLimit(1)

                Text(next.exam.courseName)
                    .font(.headline)
                    .lineLimit(1)

                Text(formatExamLocationSeat(next.exam))
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else if let res = resolution, let course = res.fallbackCourse {
            VStack(alignment: .leading, spacing: 4) {
                Text("\(res.fallbackCourseDayLabel ?? "下节")课程 · \(course.startText)")
                    .font(.caption2.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                Text(course.displayTitle)
                    .font(.headline)
                    .lineLimit(1)
                Text(course.room.isEmpty ? "地点待定" : course.room)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else if let res = resolution {
            VStack(alignment: .leading, spacing: 4) {
                Text(res.holidayTitle ?? "暂无待考")
                    .font(.headline)
                if let days = res.holidayDaysRemaining {
                    Text("还有 \(days) 天")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                } else {
                    Text(res.weekStatusLabel)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Text("考试倒计时")
                    .font(.headline)
                Text("打开 UJS Box 同步教务")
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
                if let next = res.nextExam {
                    ExamWidgetPill(
                        text: next.phase == .ongoing ? "正在考试" : "考试倒计时",
                        highlighted: next.phase == .ongoing
                    )

                    if let range = next.liveTimerRange {
                        Text(timerInterval: range, countsDown: true)
                            .font(.title3.weight(.bold))
                            .monospacedDigit()
                            .foregroundStyle(next.phase == .ongoing ? ExamWidgetTokens.examTint : Color.accentColor)
                            .lineLimit(1)
                    } else {
                        Text(next.countdownText)
                            .font(.title3.weight(.bold))
                            .monospacedDigit()
                            .foregroundStyle(Color.accentColor)
                            .lineLimit(1)
                    }

                    Text(next.exam.courseName)
                        .font(.headline)
                        .lineLimit(2)

                    Spacer(minLength: 0)

                    Text(formatExamLocationSeat(next.exam))
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                } else if let course = res.fallbackCourse {
                    ExamWidgetPill(text: "\(res.fallbackCourseDayLabel ?? "下节")课程", highlighted: false)
                    Text(course.displayTitle)
                        .font(.headline)
                        .lineLimit(2)
                    Text("\(course.startText)-\(course.endText)")
                        .font(.caption.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(Color.accentColor)
                    Spacer(minLength: 0)
                    Text(course.room.isEmpty ? "地点待定" : course.room)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                } else {
                    ExamWidgetPill(text: res.holidayTitle ?? "暂无待考", highlighted: false)
                    Spacer(minLength: 0)
                    if let days = res.holidayDaysRemaining {
                        Text("\(days) 天")
                            .font(.title.weight(.bold))
                            .monospacedDigit()
                            .foregroundStyle(Color.accentColor)
                    }
                    Text(res.holidaySubtitle ?? res.weekStatusLabel)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            emptyView
        }
    }

    @ViewBuilder
    private var mediumView: some View {
        if let res = resolution {
            VStack(alignment: .leading, spacing: 8) {
                if let next = res.nextExam {
                    HStack(spacing: 8) {
                        ExamWidgetPill(
                            text: next.phase == .ongoing ? "正在考试" : "下一场考试",
                            highlighted: next.phase == .ongoing
                        )
                        Text("剩 \(res.remainingExams.count) 场" + (res.unscheduledExamCount > 0 ? " · \(res.unscheduledExamCount) 场待定" : ""))
                            .font(.caption2)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer(minLength: 0)
                    }

                    HStack(alignment: .center, spacing: 12) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(next.exam.courseName)
                                .font(.headline)
                                .lineLimit(1)
                            Text(formatExamClock(next.exam))
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            Text(formatExamLocationSeat(next.exam))
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 0)
                        VStack(alignment: .trailing, spacing: 4) {
                            if let range = next.liveTimerRange {
                                Text(next.phase == .ongoing ? "距结束" : "距开考")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                Text(timerInterval: range, countsDown: true)
                                    .font(.headline.weight(.bold))
                                    .monospacedDigit()
                                    .foregroundStyle(next.phase == .ongoing ? ExamWidgetTokens.examTint : Color.accentColor)
                            } else {
                                Text(next.countdownText)
                                    .font(.subheadline.weight(.bold))
                                    .monospacedDigit()
                                    .foregroundStyle(Color.accentColor)
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(
                            (next.phase == .ongoing ? ExamWidgetTokens.examTint : Color.accentColor).opacity(0.14),
                            in: RoundedRectangle(cornerRadius: ExamWidgetTokens.smallCornerRadius, style: .continuous)
                        )
                    }
                    Spacer(minLength: 0)
                } else if let course = res.fallbackCourse {
                    HStack(spacing: 8) {
                        ExamWidgetPill(text: "暂无待考 · \(res.fallbackCourseDayLabel ?? "下节")课程", highlighted: false)
                        Spacer(minLength: 0)
                        if let days = res.holidayDaysRemaining {
                            Text("\(res.holidayTitle ?? "学期") \(days) 天")
                                .font(.caption2.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(Color.accentColor)
                        }
                    }
                    Spacer(minLength: 0)
                    Text(course.displayTitle)
                        .font(.headline)
                        .lineLimit(1)
                    Text("\(course.startText)-\(course.endText) · \(course.room.isEmpty ? "地点待定" : course.room)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                } else {
                    HStack(spacing: 8) {
                        ExamWidgetPill(text: res.holidayTitle ?? "暂无待考", highlighted: false)
                        Text(res.weekStatusLabel)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                        Spacer(minLength: 0)
                    }
                    Spacer(minLength: 0)
                    if let days = res.holidayDaysRemaining {
                        Text("\(res.holidayTitle ?? "倒计时")还有 \(days) 天")
                            .font(.title3.weight(.bold))
                            .monospacedDigit()
                    } else {
                        Text(res.holidaySubtitle ?? "当前学期暂无待考科目")
                            .font(.headline)
                    }
                    if res.unscheduledExamCount > 0 {
                        Text("另有 \(res.unscheduledExamCount) 场考试时间待定，轻触查看")
                            .font(.caption2)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            emptyView
        }
    }

    @ViewBuilder
    private var largeView: some View {
        if let res = resolution {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    ExamWidgetPill(
                        text: res.nextExam?.phase == .ongoing ? "正在考试" : (res.nextExam != nil ? "考试倒计时" : (res.holidayTitle ?? "暂无待考")),
                        highlighted: res.nextExam?.phase == .ongoing
                    )
                    Text(res.termLabel.isEmpty ? res.weekStatusLabel : res.termLabel)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                }

                if let next = res.nextExam {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(next.exam.courseName)
                                .font(.headline)
                                .lineLimit(1)
                            Spacer(minLength: 8)
                            if let range = next.liveTimerRange {
                                Text(timerInterval: range, countsDown: true)
                                    .font(.subheadline.weight(.bold))
                                    .monospacedDigit()
                                    .foregroundStyle(next.phase == .ongoing ? ExamWidgetTokens.examTint : Color.accentColor)
                            } else {
                                Text(next.countdownText)
                                    .font(.subheadline.weight(.bold))
                                    .monospacedDigit()
                                    .foregroundStyle(Color.accentColor)
                            }
                        }
                        Text("\(formatExamClock(next.exam)) · \(formatExamLocationSeat(next.exam))")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        (next.phase == .ongoing ? ExamWidgetTokens.examTint : Color.accentColor).opacity(0.14),
                        in: RoundedRectangle(cornerRadius: ExamWidgetTokens.cardCornerRadius, style: .continuous)
                    )

                    let subsequent = Array(res.remainingExams.dropFirst().prefix(3))
                    if !subsequent.isEmpty {
                        VStack(spacing: 8) {
                            ForEach(subsequent) { exam in
                                HStack(spacing: 8) {
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(exam.courseName)
                                            .font(.subheadline.weight(.semibold))
                                            .lineLimit(1)
                                        Text("\(formatExamClock(exam)) · \(formatExamLocationSeat(exam))")
                                            .font(.caption2)
                                            .monospacedDigit()
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer(minLength: 0)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(
                                    Color.secondary.opacity(0.10),
                                    in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                                )
                            }
                        }
                    }

                    Spacer(minLength: 0)

                    let overflow = max(0, res.remainingExams.count - 1 - subsequent.count)
                    if overflow > 0 || res.unscheduledExamCount > 0 {
                        let tail = [
                            overflow > 0 ? "其余 \(overflow) 场" : nil,
                            res.unscheduledExamCount > 0 ? "\(res.unscheduledExamCount) 场时间待定" : nil,
                        ].compactMap { $0 }.joined(separator: " · ")
                        Text("\(tail) · 轻触查看全部考试")
                            .font(.caption2)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                } else if let course = res.fallbackCourse {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("\(res.fallbackCourseDayLabel ?? "下节")课程")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Color.accentColor)
                        Text(course.displayTitle)
                            .font(.headline)
                            .lineLimit(2)
                        Text("\(course.startText)-\(course.endText) · \(course.room.isEmpty ? "地点待定" : course.room)")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        Color.secondary.opacity(0.10),
                        in: RoundedRectangle(cornerRadius: ExamWidgetTokens.cardCornerRadius, style: .continuous)
                    )

                    Spacer(minLength: 0)

                    if let days = res.holidayDaysRemaining {
                        Text("\(res.holidayTitle ?? "学期倒计时")还有 \(days) 天 · \(res.weekStatusLabel)")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                } else {
                    Spacer(minLength: 0)
                    if let days = res.holidayDaysRemaining {
                        Text("\(days) 天")
                            .font(.largeTitle.weight(.bold))
                            .monospacedDigit()
                            .foregroundStyle(Color.accentColor)
                    }
                    Text(res.holidaySubtitle ?? "当前学期暂无待考科目")
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                    if res.unscheduledExamCount > 0 {
                        Text("另有 \(res.unscheduledExamCount) 场考试时间待定，轻触查看")
                            .font(.caption2)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            emptyView
        }
    }

    private var emptyView: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label("考试倒计时", systemImage: "checklist")
                .font(.headline)
                .foregroundStyle(Color.accentColor)
            Text("打开应用同步教务后，自动展示下一场考试倒计时与考场座位；无考试时显示下节课或假期倒计时。")
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(3)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
    }
}

private struct ExamWidgetPill: View {
    let text: String
    let highlighted: Bool

    var body: some View {
        Text(text)
            .font(.caption2.weight(.semibold))
            .foregroundStyle(highlighted ? ExamWidgetTokens.pillHighlightForeground : Color.accentColor)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(
                highlighted ? ExamWidgetTokens.examTint : Color.accentColor.opacity(0.14),
                in: Capsule()
            )
            .lineLimit(1)
    }
}

private func formatExamClock(_ exam: ExamCountdownWidgetExamDTO) -> String {
    if let date = exam.dateIso, let start = exam.startText, let end = exam.endText,
       !date.isEmpty, !start.isEmpty, !end.isEmpty {
        return "\(date) \(start)-\(end)"
    }
    return exam.examTimeText.isEmpty ? "时间待定" : exam.examTimeText
}

private func formatExamLocationSeat(_ exam: ExamCountdownWidgetExamDTO) -> String {
    let loc = exam.location.isEmpty ? "地点待定" : exam.location
    return exam.seatNumber.isEmpty ? loc : "\(loc) · 座位 \(exam.seatNumber)"
}
