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

struct CourseDetailSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session

    let course: CourseBlockSummary
    let selectedWeek: Int32
    let allCourses: [CourseBlockSummary]
    let semesterLabel: String

    var body: some View {
        let month = UjsClassSchedule.shared.currentShanghaiMonth()
        let slot = UjsClassSchedule.shared.slotForCourse(
            firstPeriod: course.firstPeriod,
            periodCount: course.periodCount,
            room: course.room,
            month: month
        )
        let staggerBadge = UjsClassSchedule.shared.staggerBadge(
            firstPeriod: course.firstPeriod,
            room: course.room
        )
        let staggerExplanation = UjsClassSchedule.shared.staggerExplanation(
            firstPeriod: course.firstPeriod,
            periodCount: course.periodCount,
            room: course.room,
            month: month
        )
        let liveWindow = UjsClassSchedule.shared.windowForCourseToday(
            course: course,
            nowEpochSeconds: Int64(Date().timeIntervalSince1970)
        )
        let isTracked = session.liveActivities.activeCourseId == course.courseId
        let isActiveThisWeek = course.weeks.isEmpty || course.weeks.contains { $0.int32Value == selectedWeek }
        let creditText = formatAcademicCredit(course.credit?.doubleValue)
        let transitions = findCourseTransitions(
            target: course,
            selectedWeek: selectedWeek,
            allCourses: allCourses,
            month: month
        )

        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        Text(course.title)
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(.primary)

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: UjsSpacing.sm) {
                                DetailBadgePill(
                                    text: isActiveThisWeek ? "第 \(selectedWeek) 周上课" : "第 \(selectedWeek) 周无课",
                                    highlighted: isActiveThisWeek
                                )
                                if let creditText {
                                    DetailBadgePill(text: "\(creditText) 学分", highlighted: true)
                                }
                                if let staggerBadge {
                                    DetailBadgePill(text: "错峰 \(staggerBadge)", highlighted: true)
                                }
                            }
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }

                Section("课程详情") {
                    LabeledContent("地点", value: course.room.isEmpty ? "待定" : course.room)
                    LabeledContent("时间") {
                        let periodText = formatAcademicPeriodRange(
                            course.weekday,
                            firstPeriod: course.firstPeriod,
                            periodCount: course.periodCount
                        )
                        let clockText = slot.map { " · \($0.startText)–\($0.endText)" } ?? ""
                        Text("\(periodText)\(clockText)")
                            .monospacedDigit()
                    }
                    if let creditText {
                        LabeledContent("学分") {
                            Text("\(creditText) 学分")
                                .monospacedDigit()
                        }
                    }
                    if !course.teacher.isEmpty {
                        LabeledContent("教师", value: course.teacher)
                    }
                    if !course.weeksLabel.isEmpty {
                        LabeledContent("周次") {
                            Text(course.weeksLabel)
                                .monospacedDigit()
                        }
                    }
                }

                if let staggerExplanation {
                    Section("江大错峰作息说明") {
                        Label(staggerExplanation, systemImage: "clock")
                            .font(.subheadline)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }

                if !transitions.isEmpty {
                    Section("跨楼换乘提示") {
                        ForEach(transitions, id: \.self) { hint in
                            Label(hint, systemImage: "figure.walk")
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(UjsSemanticColors.warningTint)
                        }
                    }
                }

                if !course.weeks.isEmpty {
                    Section("学期周次分布（共 \(Set(course.weeks.map { $0.int32Value }).count) 周）") {
                        CourseWeeksMatrixView(
                            activeWeeks: Set(course.weeks.map { Int($0.int32Value) }),
                            selectedWeek: Int(selectedWeek)
                        )
                    }
                }

                if let liveWindow {
                    Section {
                        Button {
                            session.liveActivities.toggleCourseActivity(
                                window: liveWindow,
                                semesterLabel: semesterLabel,
                                timeRangeText: slot.map { "\($0.startText)-\($0.endText)" },
                                staggerBadge: staggerBadge,
                                transitionHint: transitions.first
                            )
                        } label: {
                            Label(
                                isTracked ? "结束课程灵动岛" : "发送到灵动岛（今日倒计时）",
                                systemImage: isTracked ? "pin.slash" : "pin"
                            )
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)

                        if let notice = session.liveActivities.courseActivityNotice {
                            Text(notice)
                                .font(.footnote)
                                .foregroundStyle(UjsSemanticColors.warningTint)
                        }
                    } header: {
                        Text("灵动岛实时倒计时")
                    } footer: {
                        Text("按今日江苏大学作息时间使用系统原生计时器在锁屏与灵动岛显示，无需后台轮询。")
                    }
                }
            }
            .navigationTitle("课程信息")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

private struct DetailBadgePill: View {
    let text: String
    let highlighted: Bool

    var body: some View {
        Text(text)
            .font(.caption.weight(.medium))
            .monospacedDigit()
            .foregroundStyle(highlighted ? Color.accentColor : .secondary)
            .padding(.horizontal, UjsSpacing.sm)
            .padding(.vertical, UjsSpacing.xs)
            .background(
                highlighted ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary,
                in: Capsule()
            )
    }
}

private struct CourseWeeksMatrixView: View {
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

struct OverlappingCoursesSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let items: [RenderedCourseItem]
    let onChoose: (CourseBlockSummary) -> Void

    var body: some View {
        NavigationStack {
            List {
                ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                    let course = item.course
                    let isGhost = item.kind == .ghost
                    let creditText = formatAcademicCredit(course.credit?.doubleValue)
                    Button {
                        onChoose(course)
                    } label: {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            HStack(spacing: UjsSpacing.sm) {
                                Text(course.title)
                                    .font(.headline)
                                    .foregroundStyle(isGhost ? .secondary : .primary)
                                    .lineLimit(1)
                                Spacer()
                                Text(isGhost ? "非本周" : "本周")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(isGhost ? .secondary : Color.accentColor)
                                    .padding(.horizontal, UjsSpacing.sm)
                                    .padding(.vertical, UjsSpacing.xs)
                                    .background(
                                        isGhost ? UjsSemanticColors.surfaceSecondary : Color.accentColor.opacity(0.14),
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                            Text([
                                course.room.isEmpty ? "地点待定" : course.room,
                                item.clockSlot.map { "\($0.startText)–\($0.endText)" } ?? "",
                                item.staggerBadge.map { "错峰 \($0)" } ?? "",
                                creditText.map { "\($0) 学分" } ?? "",
                                course.weeksLabel,
                            ].filter { !$0.isEmpty }.joined(separator: " · "))
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    }
                }
            }
            .navigationTitle("该时段课程（\(items.count)）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}

struct WeekPickerAndCalendarSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let selectedWeek: Int32
    let currentRealWeek: Int32?
    let calendarState: CalendarCalibrationState?
    let selectedTerm: AcademicTerm
    let onSelectWeek: (Int32) -> Void
    let onJumpToday: () -> Void
    let onSelectTerm: (Int32, String) -> Void
    let onCalibrateCurrentWeek: (Int32) -> Void
    let onSetStartMonday: (String) -> Void
    let onResetCalendar: () -> Void

    @State private var showExtendedWeeks = false
    @State private var calibrateWeekDraft: Int = 1
    @State private var startDateDraft = ""
    @State private var showAdvancedDate = false

    private let gridColumns = Array(repeating: GridItem(.flexible(), spacing: UjsSpacing.sm), count: 5)

    var body: some View {
        let totalWeeks = min(30, max(20, Int(calendarState?.totalWeeks ?? 20)))
        let visibleWeekCount = (showExtendedWeeks || Int(selectedWeek) > totalWeeks) ? 30 : totalWeeks

        NavigationStack {
            Form {
                Section {
                    LazyVGrid(columns: gridColumns, spacing: UjsSpacing.sm) {
                        ForEach(1...visibleWeekCount, id: \.self) { week in
                            let isSelected = Int32(week) == selectedWeek
                            let isReal = Int32(week) == currentRealWeek
                            Button {
                                onSelectWeek(Int32(week))
                                dismiss()
                            } label: {
                                VStack(spacing: UjsSpacing.xs) {
                                    Text("第\(week)周")
                                        .font(.caption.weight(isSelected || isReal ? .semibold : .regular))
                                        .monospacedDigit()
                                    if isReal {
                                        Text("本周")
                                            .font(.caption2)
                                    }
                                }
                                .foregroundStyle(
                                    isSelected
                                        ? Color.white
                                        : (isReal ? Color.accentColor : .primary)
                                )
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                .background(
                                    isSelected
                                        ? Color.accentColor
                                        : (isReal ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary),
                                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)

                    if !showExtendedWeeks && visibleWeekCount < 30 {
                        Button("展开第 \(totalWeeks + 1)–30 周") {
                            showExtendedWeeks = true
                        }
                        .monospacedDigit()
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("快速切换周次")
                } footer: {
                    Text(academicCalendarSummary(calendarState))
                        .monospacedDigit()
                }

                Section("学年学期") {
                    ForEach(curatedAcademicTermOptions) { option in
                        let isCurrent = option.year == selectedTerm.academicYear && option.code == selectedTerm.semesterCode
                        Button {
                            onSelectTerm(option.year, option.code)
                            dismiss()
                        } label: {
                            HStack {
                                Text(option.label)
                                    .monospacedDigit()
                                    .foregroundStyle(.primary)
                                Spacer()
                                if isCurrent {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(.tint)
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                }

                Section {
                    LabeledContent("第 1 周周一") {
                        Text(calendarState?.firstMondayIso ?? "待确定")
                            .monospacedDigit()
                    }
                    LabeledContent("校历来源", value: academicCalendarSourceLabel(calendarState?.source))

                    Stepper(value: $calibrateWeekDraft, in: 1...30) {
                        Text("设今天所在周为：第 \(calibrateWeekDraft) 周")
                            .monospacedDigit()
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)

                    Button("应用当前周校准") {
                        onCalibrateCurrentWeek(Int32(calibrateWeekDraft))
                        dismiss()
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)

                    DisclosureGroup("按开学首周一日期校准", isExpanded: $showAdvancedDate) {
                        TextField("YYYY-MM-DD", text: $startDateDraft)
                            .monospacedDigit()
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .frame(minHeight: UjsTouchTarget.minimum)
                        Button("保存首周一日期") {
                            onSetStartMonday(startDateDraft.trimmingCharacters(in: .whitespacesAndNewlines))
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    if calendarState?.source == .userCalibrated {
                        Button("恢复默认校历", role: .destructive) {
                            onResetCalendar()
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("校历校准")
                }
            }
            .navigationTitle("周次与校历")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(currentRealWeek.map { "回第 \($0) 周" } ?? "推荐周") {
                        onJumpToday()
                        dismiss()
                    }
                    .monospacedDigit()
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .onAppear {
                calibrateWeekDraft = Int(currentRealWeek ?? selectedWeek)
                startDateDraft = calendarState?.firstMondayIso ?? ""
            }
        }
    }
}

struct TimetableSettingsSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session
    @AppStorage("ujs_academic_auto_live_activity") private var autoSyncLiveActivity = false
    @State private var requestingPermission = false
    @State private var permissionIssue: AcademicNotifications.Issue?

    let prefs: TimetableDisplayPrefs
    let reminderSettings: CourseReminderSettings
    let scheduledAlertCount: Int?
    let onUpdate: (TimetableDisplayPrefs) -> Void
    let onUpdateReminders: (CourseReminderSettings) -> Void

    var body: some View {
        let remindersActive = reminderSettings.enabled || reminderSettings.eveningDigestEnabled
        let effectiveIssue = permissionIssue ?? session.academicNotifications.issue
        let containerStatus = TimetableWidgetBridge.containerStatus()

        NavigationStack {
            Form {
                Section {
                    Toggle("显示非本周课程（幽灵态）", isOn: Binding(
                        get: { prefs.showNonCurrentWeekCourses },
                        set: { value in
                            onUpdate(TimetableDisplayPrefs(
                                showNonCurrentWeekCourses: value,
                                gridDensity: prefs.gridDensity,
                                weekendDisplayMode: prefs.weekendDisplayMode,
                                eveningDisplayMode: prefs.eveningDisplayMode,
                                showClockTimeOnGrid: prefs.showClockTimeOnGrid
                            ))
                        }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)

                    Toggle("格子内显示江大精准开课时间", isOn: Binding(
                        get: { prefs.showClockTimeOnGrid },
                        set: { value in
                            onUpdate(TimetableDisplayPrefs(
                                showNonCurrentWeekCourses: prefs.showNonCurrentWeekCourses,
                                gridDensity: prefs.gridDensity,
                                weekendDisplayMode: prefs.weekendDisplayMode,
                                eveningDisplayMode: prefs.eveningDisplayMode,
                                showClockTimeOnGrid: value
                            ))
                        }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)
                } header: {
                    Text("内容展示")
                } footer: {
                    Text("开启非本周课程后，其他周次的排课将以低饱和虚线框标出，方便约时间或选课时确认整学期空位。")
                }

                Section("布局密度") {
                    Picker("网格行高", selection: Binding(
                        get: { prefs.gridDensity },
                        set: { density in
                            onUpdate(TimetableDisplayPrefs(
                                showNonCurrentWeekCourses: prefs.showNonCurrentWeekCourses,
                                gridDensity: density,
                                weekendDisplayMode: prefs.weekendDisplayMode,
                                eveningDisplayMode: prefs.eveningDisplayMode,
                                showClockTimeOnGrid: prefs.showClockTimeOnGrid
                            ))
                        }
                    )) {
                        Text("紧凑").tag(TimetableGridDensity.compact)
                        Text("标准").tag(TimetableGridDensity.standard)
                        Text("舒适").tag(TimetableGridDensity.comfortable)
                    }
                    .pickerStyle(.segmented)

                    Picker("周末列", selection: Binding(
                        get: { prefs.weekendDisplayMode },
                        set: { mode in
                            onUpdate(TimetableDisplayPrefs(
                                showNonCurrentWeekCourses: prefs.showNonCurrentWeekCourses,
                                gridDensity: prefs.gridDensity,
                                weekendDisplayMode: mode,
                                eveningDisplayMode: prefs.eveningDisplayMode,
                                showClockTimeOnGrid: prefs.showClockTimeOnGrid
                            ))
                        }
                    )) {
                        Text("智能").tag(WeekendDisplayMode.auto)
                        Text("始终").tag(WeekendDisplayMode.alwaysShow)
                        Text("无课隐藏").tag(WeekendDisplayMode.hideEmpty)
                    }
                    .pickerStyle(.segmented)

                    Picker("晚间节次（9–11节）", selection: Binding(
                        get: { prefs.eveningDisplayMode },
                        set: { mode in
                            onUpdate(TimetableDisplayPrefs(
                                showNonCurrentWeekCourses: prefs.showNonCurrentWeekCourses,
                                gridDensity: prefs.gridDensity,
                                weekendDisplayMode: prefs.weekendDisplayMode,
                                eveningDisplayMode: mode,
                                showClockTimeOnGrid: prefs.showClockTimeOnGrid
                            ))
                        }
                    )) {
                        Text("智能").tag(EveningDisplayMode.auto)
                        Text("始终").tag(EveningDisplayMode.alwaysShow)
                        Text("无课隐藏").tag(EveningDisplayMode.hideEmpty)
                    }
                    .pickerStyle(.segmented)
                }

                Section {
                    Toggle("课前自动提醒", isOn: Binding(
                        get: { reminderSettings.enabled },
                        set: { enabled in
                            applyReminderUpdate(CourseReminderSettings(
                                enabled: enabled,
                                leadMinutes: reminderSettings.leadMinutes,
                                onlyFirstClassOfDay: reminderSettings.onlyFirstClassOfDay,
                                eveningDigestEnabled: reminderSettings.eveningDigestEnabled,
                                eveningDigestHour: reminderSettings.eveningDigestHour
                            ))
                        }
                    ))
                    .disabled(requestingPermission)
                    .frame(minHeight: UjsTouchTarget.minimum)

                    if reminderSettings.enabled {
                        Picker("提前提醒", selection: Binding(
                            get: { Int(reminderSettings.leadMinutes) },
                            set: { minutes in
                                applyReminderUpdate(CourseReminderSettings(
                                    enabled: reminderSettings.enabled,
                                    leadMinutes: Int32(minutes),
                                    onlyFirstClassOfDay: reminderSettings.onlyFirstClassOfDay,
                                    eveningDigestEnabled: reminderSettings.eveningDigestEnabled,
                                    eveningDigestHour: reminderSettings.eveningDigestHour
                                ))
                            }
                        )) {
                            Text("10分").tag(10)
                            Text("15分").tag(15)
                            Text("20分").tag(20)
                            Text("30分").tag(30)
                        }
                        .pickerStyle(.segmented)

                        Toggle("仅提醒当日第一节课", isOn: Binding(
                            get: { reminderSettings.onlyFirstClassOfDay },
                            set: { onlyFirst in
                                applyReminderUpdate(CourseReminderSettings(
                                    enabled: reminderSettings.enabled,
                                    leadMinutes: reminderSettings.leadMinutes,
                                    onlyFirstClassOfDay: onlyFirst,
                                    eveningDigestEnabled: reminderSettings.eveningDigestEnabled,
                                    eveningDigestHour: reminderSettings.eveningDigestHour
                                ))
                            }
                        ))
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    Toggle("晚间明日课表预告", isOn: Binding(
                        get: { reminderSettings.eveningDigestEnabled },
                        set: { enabled in
                            applyReminderUpdate(CourseReminderSettings(
                                enabled: reminderSettings.enabled,
                                leadMinutes: reminderSettings.leadMinutes,
                                onlyFirstClassOfDay: reminderSettings.onlyFirstClassOfDay,
                                eveningDigestEnabled: enabled,
                                eveningDigestHour: reminderSettings.eveningDigestHour
                            ))
                        }
                    ))
                    .disabled(requestingPermission)
                    .frame(minHeight: UjsTouchTarget.minimum)

                    if reminderSettings.eveningDigestEnabled {
                        Picker("预告整点", selection: Binding(
                            get: { Int(reminderSettings.eveningDigestHour) },
                            set: { hour in
                                applyReminderUpdate(CourseReminderSettings(
                                    enabled: reminderSettings.enabled,
                                    leadMinutes: reminderSettings.leadMinutes,
                                    onlyFirstClassOfDay: reminderSettings.onlyFirstClassOfDay,
                                    eveningDigestEnabled: reminderSettings.eveningDigestEnabled,
                                    eveningDigestHour: Int32(hour)
                                ))
                            }
                        )) {
                            Text("20:00").tag(20)
                            Text("21:00").tag(21)
                            Text("22:00").tag(22)
                        }
                        .pickerStyle(.segmented)
                    }

                    if remindersActive, let scheduledAlertCount {
                        LabeledContent("已排本地通知") {
                            Text("\(scheduledAlertCount) 条")
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }

                    if let effectiveIssue {
                        AcademicNotificationNotice(issue: effectiveIssue) {
                            permissionIssue = nil
                            session.academicNotifications.retry()
                        }
                    }
                } header: {
                    Text("智能课前提醒")
                } footer: {
                    Text("按江大各教学楼错峰时间与调休规则在本地生成未来 7 天通知（最多 32 条），与胖乖洗衣提醒相互独立。")
                }

                Section {
                    Toggle("打开 App 自动同步今日课程灵动岛", isOn: $autoSyncLiveActivity)
                        .frame(minHeight: UjsTouchTarget.minimum)
                } header: {
                    Text("灵动岛与快捷指令")
                } footer: {
                    Text("可在系统「快捷指令 → 自动化」中新建每天早八前（如 07:30）触发「开启今日课程灵动岛」，无需后端即可每天晨间自动上岛。")
                }

                Section {
                    switch containerStatus {
                    case .available(let groupId, let source):
                        LabeledContent("共享容器状态") {
                            Text("已就绪 (\(source))")
                                .foregroundStyle(.secondary)
                        }
                        Text(groupId)
                            .font(.caption.monospaced())
                            .foregroundStyle(.secondary)
                    case .unavailable:
                        LabeledContent("共享容器状态") {
                            Text("未分配")
                                .foregroundStyle(UjsSemanticColors.warningTint)
                        }
                        Text("当前自签环境未签入共享 App Group 容器，桌面小组件已自动安全降级为空引导；课前通知与快捷指令灵动岛不受影响。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                } header: {
                    Text("桌面与锁屏小组件")
                } footer: {
                    Text("长按主屏幕或锁屏可添加「今日课表」（小/中号及锁屏）与「本周课表概览」（大号），全部复用同一扩展不增加 App ID 占用。")
                }
            }
            .navigationTitle("课表设置与提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }

    private func applyReminderUpdate(_ next: CourseReminderSettings) {
        permissionIssue = nil
        let turningOn = (next.enabled && !reminderSettings.enabled) ||
            (next.eveningDigestEnabled && !reminderSettings.eveningDigestEnabled)
        guard turningOn else {
            onUpdateReminders(next)
            return
        }
        requestingPermission = true
        Task {
            let issue = await AcademicNotifications.requestPermission()
            requestingPermission = false
            permissionIssue = issue
            onUpdateReminders(next)
        }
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

private func findCourseTransitions(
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
