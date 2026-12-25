import SwiftUI
@preconcurrency import UJSBoxShared

struct AcademicTermOption: Identifiable {
    let year: Int32
    let code: String
    let label: String
    var id: String { "\(year)-\(code)" }
}

let curatedAcademicTermOptions: [AcademicTermOption] = [
    AcademicTermOption(year: 2026, code: "3", label: "2026-2027 第一学期"),
    AcademicTermOption(year: 2026, code: "12", label: "2026-2027 第二学期"),
    AcademicTermOption(year: 2025, code: "3", label: "2025-2026 第一学期"),
    AcademicTermOption(year: 2025, code: "12", label: "2025-2026 第二学期"),
    AcademicTermOption(year: 2024, code: "3", label: "2024-2025 第一学期"),
    AcademicTermOption(year: 2024, code: "12", label: "2024-2025 第二学期"),
]


struct AcademicDetailBadgePill: View {
    let text: String
    let highlighted: Bool
    var tint: Color = .accentColor

    var body: some View {
        Text(text)
            .font(.caption.weight(.medium))
            .monospacedDigit()
            .foregroundStyle(highlighted ? tint : .secondary)
            .padding(.horizontal, UjsSpacing.sm)
            .padding(.vertical, UjsSpacing.xs)
            .background(
                highlighted ? tint.opacity(0.14) : UjsSemanticColors.surfaceSecondary,
                in: Capsule()
            )
    }
}

struct CourseWeeksMatrixView: View {
    let activeWeeks: Set<Int>
    let selectedWeek: Int

    private let columns = Array(repeating: GridItem(.flexible(), spacing: UjsSpacing.xs), count: 10)

    var body: some View {
        let totalCells = min(30, max(20, activeWeeks.max() ?? 20))
        LazyVGrid(columns: columns, spacing: UjsSpacing.xs) {
            ForEach(1...totalCells, id: \.self) { week in
                let isActive = activeWeeks.contains(week)
                let isViewing = week == selectedWeek
                Text("\(week)")
                    .font(.caption2.weight(isViewing ? .semibold : .regular))
                    .monospacedDigit()
                    .foregroundStyle(
                        isActive && isViewing
                            ? Color.white
                            : (isActive ? Color.accentColor : .secondary)
                    )
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, UjsSpacing.xs)
                    .background(
                        isActive && isViewing
                            ? Color.accentColor
                            : (isActive ? Color.accentColor.opacity(0.16) : UjsSemanticColors.surfaceSecondary),
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )
                    .overlay {
                        if !isActive && isViewing {
                            RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                .strokeBorder(Color.accentColor, lineWidth: 1)
                        }
                    }
            }
        }
        .padding(.vertical, UjsSpacing.xs)
    }
}


func formatAcademicCredit(_ credit: Double?) -> String? {
    guard let credit, credit.isFinite, credit >= 0 else { return nil }
    let roundedInt = credit.rounded()
    if abs(credit - roundedInt) < 1e-4 {
        return String(Int(roundedInt))
    }
    let tenths = (credit * 10.0).rounded() / 10.0
    if abs(credit - tenths) < 1e-4 {
        return String(format: "%.1f", credit)
    }
    return String(format: "%.2f", credit)
}

func academicCalendarSummary(_ state: CalendarCalibrationState?) -> String {
    guard let state else { return "按上海时区同步江苏大学教学周" }
    switch onEnum(of: state.status) {
    case .inTerm(let value):
        return "当前为第 \(value.week) 周 · 开学首周 \(state.firstMondayIso)"
    case .beforeTerm(let value):
        return "距离开学还有 \(value.daysUntilStart) 天 · 首周一 \(state.firstMondayIso)"
    case .afterTerm(let value):
        return "本学期（共 \(value.lastWeek) 周）已结束"
    }
}

func academicCalendarSourceLabel(_ source: CalendarSource?) -> String {
    guard let source else { return "默认" }
    switch source {
    case .userCalibrated: return "手动校准"
    case .verifiedBundled: return "江大已核验校历"
    case .estimatedFallback: return "估算日期（可校准）"
    }
}

func formatAcademicPeriodRange(_ weekday: Int32, firstPeriod: Int32, periodCount: Int32) -> String {
    if periodCount <= 1 {
        return "周\(academicWeekdayName(weekday)) · 第\(firstPeriod)节"
    }
    return "周\(academicWeekdayName(weekday)) · 第\(firstPeriod)-\(firstPeriod + periodCount - 1)节"
}

func academicWeekdayName(_ weekday: Int32) -> String {
    switch weekday {
    case 1: return "一"
    case 2: return "二"
    case 3: return "三"
    case 4: return "四"
    case 5: return "五"
    case 6: return "六"
    case 7: return "日"
    default: return "\(weekday)"
    }
}

func findCourseTransitions(
    target: CourseBlockSummary,
    selectedWeek: Int32,
    allCourses: [CourseBlockSummary],
    month: Int32
) -> [String] {
    let sameDay = allCourses
        .filter { course in
            course.weekday == target.weekday &&
                (course.weeks.isEmpty || course.weeks.contains { $0.int32Value == selectedWeek })
        }
        .sorted { $0.firstPeriod < $1.firstPeriod }

    guard let index = sameDay.firstIndex(where: {
        $0.courseId == target.courseId &&
            $0.firstPeriod == target.firstPeriod &&
            $0.periodCount == target.periodCount
    }) else {
        return []
    }

    var lines: [String] = []
    if index > 0 {
        let prev = sameDay[index - 1]
        if let hint = UjsClassSchedule.shared.transitionBetween(previous: prev, next: target, month: month),
           hint.isCrossBuilding {
            lines.append("上一节 → 本节：\(hint.label)")
        }
    }
    if index + 1 < sameDay.count {
        let next = sameDay[index + 1]
        if let hint = UjsClassSchedule.shared.transitionBetween(previous: target, next: next, month: month),
           hint.isCrossBuilding {
            lines.append("本节 → 下一节：\(hint.label)")
        }
    }
    return lines
}

let academicNotePrivacyHint = "备忘会同步显示在桌面小组件与提醒中，请勿填写密码或个人隐私凭据。"


struct AcademicToneDotPickerRow: View {
    @Binding var selectedToneIndex: Int?

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack {
                Text("配色方案")
                    .font(.subheadline)
                Spacer()
                Button("自动") {
                    selectedToneIndex = nil
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(selectedToneIndex == nil ? Color.accentColor : .secondary)
                .frame(minHeight: UjsTouchTarget.minimum)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: UjsSpacing.sm) {
                    ForEach(0..<UjsSemanticColors.courseTones.count, id: \.self) { index in
                        let chosen = selectedToneIndex == index
                        Button {
                            selectedToneIndex = index
                        } label: {
                            ZStack {
                                Circle()
                                    .fill(UjsSemanticColors.courseTones[index])
                                    .frame(width: UjsSpacing.xxxl, height: UjsSpacing.xxxl)
                                    .overlay {
                                        Circle()
                                            .strokeBorder(
                                                chosen ? UjsSemanticColors.courseAccents[index] : Color.secondary.opacity(0.3),
                                                lineWidth: chosen ? 2 : 1
                                            )
                                    }
                                if chosen {
                                    Image(systemName: "checkmark")
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(UjsSemanticColors.courseAccents[index])
                                }
                            }
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("配色 \(index + 1)")
                    }
                }
            }
        }
    }
}

enum AcademicTimeFormatters {
    static func parseStrictShanghaiIso(_ raw: String) -> String? {
        guard raw.count == 10 else { return nil }
        let parts = raw.split(separator: "-")
        guard parts.count == 3,
              let year = Int(parts[0]),
              let month = Int(parts[1]),
              let day = Int(parts[2]),
              year > 0 else {
            return nil
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
        var comps = DateComponents()
        comps.calendar = calendar
        comps.timeZone = calendar.timeZone
        comps.year = year
        comps.month = month
        comps.day = day
        comps.hour = 12
        guard let date = calendar.date(from: comps) else { return nil }
        let roundTrip = TimetableWidgetBridge.shanghaiDateComponents(for: date).dateIso
        return roundTrip == raw ? raw : nil
    }

    static func shanghaiWeekday(forIso iso: String) -> Int? {
        let parts = iso.split(separator: "-")
        guard parts.count == 3,
              let year = Int(parts[0]),
              let month = Int(parts[1]),
              let day = Int(parts[2]) else {
            return nil
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
        var comps = DateComponents()
        comps.calendar = calendar
        comps.timeZone = calendar.timeZone
        comps.year = year
        comps.month = month
        comps.day = day
        comps.hour = 12
        guard let date = calendar.date(from: comps) else { return nil }
        return TimetableWidgetBridge.shanghaiDateComponents(for: date).weekday
    }

    static func parseClockMinutes(_ raw: String) -> Int? {
        let normalized = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "：", with: ":")
        let parts = normalized.split(separator: ":")
        guard parts.count == 2,
              let hour = Int(parts[0]),
              let minute = Int(parts[1]),
              (0...23).contains(hour),
              (0...59).contains(minute) else {
            return nil
        }
        return hour * 60 + minute
    }

    static func formatMinuteClock(_ totalMinutes: Int) -> String {
        let clamped = max(0, min(1439, totalMinutes))
        return String(format: "%02d:%02d", clamped / 60, clamped % 60)
    }
}
