import SwiftUI
@preconcurrency import UJSBoxShared

private struct SelectedCourseItem: Identifiable {
    let course: CourseBlockSummary
    var id: String { "\(course.courseId)-\(course.weekday)-\(course.firstPeriod)" }
}

private struct OverlappingCourseSlot: Identifiable {
    let id: String
    let courses: [CourseBlockSummary]
}

private struct CourseGridSlot: Identifiable {
    let id: String
    let firstPeriod: Int
    let lastPeriod: Int
    let courses: [CourseBlockSummary]
}

private struct TermOption: Identifiable {
    let year: Int32
    let code: String
    let label: String
    var id: String { "\(year)-\(code)" }
}

private let curatedTermOptions: [TermOption] = [
    TermOption(year: 2026, code: "3", label: "2026-2027 第一学期"),
    TermOption(year: 2026, code: "12", label: "2026-2027 第二学期"),
    TermOption(year: 2025, code: "3", label: "2025-2026 第一学期"),
    TermOption(year: 2025, code: "12", label: "2025-2026 第二学期"),
    TermOption(year: 2024, code: "3", label: "2024-2025 第一学期"),
    TermOption(year: 2024, code: "12", label: "2024-2025 第二学期"),
]

struct AcademicTabView: View {
    @Environment(UjsSession.self) private var session
    @State private var uiState: AcademicUiState?
    @State private var selectedCourse: SelectedCourseItem?
    @State private var overlappingSlot: OverlappingCourseSlot?
    @State private var weekChangeTrigger = 0

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .empty:
                    VStack(spacing: UjsSpacing.md) {
                        UjsEmptyStateView(
                            systemImage: "calendar",
                            title: "当前学期暂无教务数据",
                            description: "请先登录校内统一身份认证后刷新教务数据（课表、成绩与考试安排）。",
                            actionTitle: "刷新教务数据"
                        ) {
                            session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                        }
                        Menu {
                            ForEach(curatedTermOptions) { option in
                                Button(option.label) {
                                    session.academicViewModel.onEvent(
                                        event: AcademicUiEventSelectTerm(year: option.year, semesterCode: option.code)
                                    )
                                }
                            }
                        } label: {
                            Label("切换学年学期", systemImage: "chevron.down")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                        #if DEBUG
                        Button {
                            session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .content))
                        } label: {
                            Text("加载示例课表")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                        #endif
                    }
                case .error(let err):
                    UjsErrorStateView(error: err.error) {
                        session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                    }
                case .vpnConflict(let conflict):
                    UjsVpnConflictStateView(
                        error: conflict.error,
                        onRetry: {
                            session.academicViewModel.onEvent(event: AcademicUiEventRetryAfterVpnConflict.shared)
                        },
                        onIgnoreAndContinue: {
                            session.academicViewModel.onEvent(event: AcademicUiEventIgnoreVpnConflictAndRetry.shared)
                        }
                    )
                case .content(let content):
                    AcademicContentListView(
                        content: content,
                        onSelectCourse: { selectedCourse = SelectedCourseItem(course: $0) },
                        onSelectOverlap: { courses in
                            let key = courses.map(\.courseId).joined(separator: "-")
                            overlappingSlot = OverlappingCourseSlot(id: key, courses: courses)
                        },
                        onSelectTab: { tab in
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: tab))
                        },
                        onSelectTerm: { year, code in
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectTerm(year: year, semesterCode: code))
                        },
                        onRefresh: {
                            session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                        },
                        onPreviousWeek: {
                            let target = max(1, min(30, Int(content.selectedWeek) - 1))
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectWeek(week: Int32(target)))
                            weekChangeTrigger += 1
                        },
                        onJumpToday: {
                            session.academicViewModel.onEvent(event: AcademicUiEventJumpToToday.shared)
                            weekChangeTrigger += 1
                        },
                        onNextWeek: {
                            let target = max(1, min(30, Int(content.selectedWeek) + 1))
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectWeek(week: Int32(target)))
                            weekChangeTrigger += 1
                        }
                    )
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .task {
            for await next in session.academicViewModel.state {
                uiState = next
            }
        }
        .sensoryFeedback(.selection, trigger: weekChangeTrigger)
        .sheet(item: $selectedCourse) { item in
            let semesterLabel: String = {
                if let current = uiState, case .content(let content) = onEnum(of: current) {
                    return content.termLabel
                }
                return "当前学期"
            }()
            CourseDetailSheetView(course: item.course, semesterLabel: semesterLabel)
                .environment(session)
                .presentationDetents([.medium, .large])
        }
        .sheet(item: $overlappingSlot) { slot in
            OverlappingCoursesSheetView(courses: slot.courses) { chosen in
                overlappingSlot = nil
                selectedCourse = SelectedCourseItem(course: chosen)
            }
            .presentationDetents([.medium])
        }
    }
}

private struct AcademicContentListView: View {
    let content: AcademicUiStateContent
    let onSelectCourse: (CourseBlockSummary) -> Void
    let onSelectOverlap: ([CourseBlockSummary]) -> Void
    let onSelectTab: (AcademicTab) -> Void
    let onSelectTerm: (Int32, String) -> Void
    let onRefresh: () -> Void
    let onPreviousWeek: () -> Void
    let onJumpToday: () -> Void
    let onNextWeek: () -> Void

    @AppStorage("ujs_academic_view_mode") private var isGridView = true
    @State private var selectedTab: AcademicTab = .timetable
    @Namespace private var weekBarNamespace

    var body: some View {
        let shanghaiMonth = UjsClassSchedule.shared.currentShanghaiMonth()
        let todayWindow = UjsClassSchedule.shared.todayCourseWindow(
            courses: content.courses,
            selectedWeek: content.selectedWeek,
            nowEpochSeconds: Int64(Date().timeIntervalSince1970)
        )

        let baseContent = VStack(spacing: UjsSpacing.sm) {
            Picker("教务视图", selection: $selectedTab) {
                Text("课表").tag(AcademicTab.timetable)
                Text("成绩").tag(AcademicTab.grades)
                Text("考试").tag(AcademicTab.exams)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.top, UjsSpacing.sm)

            HStack {
                Menu {
                    ForEach(curatedTermOptions) { option in
                        Button(option.label) {
                            onSelectTerm(option.year, option.code)
                        }
                    }
                } label: {
                    Label(content.termLabel.isEmpty ? "当前学期" : content.termLabel, systemImage: "chevron.down")
                        .font(.subheadline.weight(.medium))
                        .monospacedDigit()
                        .frame(minHeight: UjsTouchTarget.minimum)
                }

                Spacer()

                if content.activeTab == .timetable {
                    Button {
                        isGridView.toggle()
                    } label: {
                        Image(systemName: isGridView ? "list.bullet" : "square.grid.2x2")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel(isGridView ? "切换为列表课表" : "切换为网格课表")
                }

                Button(action: onRefresh) {
                    Image(systemName: "arrow.clockwise")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("刷新教务数据")
            }
            .padding(.horizontal, UjsSpacing.lg)

            if content.activeTab == .timetable, let todayWindow {
                let matchedCourse = content.courses.first { $0.courseId == todayWindow.courseId }
                let slot = matchedCourse.flatMap {
                    UjsClassSchedule.shared.slotForCourse(
                        firstPeriod: $0.firstPeriod,
                        periodCount: $0.periodCount,
                        room: $0.room,
                        month: shanghaiMonth
                    )
                }
                Button {
                    if let matchedCourse {
                        onSelectCourse(matchedCourse)
                    }
                } label: {
                    HStack(spacing: UjsSpacing.sm) {
                        Image(systemName: todayWindow.isOngoing ? "clock.fill" : "clock")
                            .foregroundStyle(.tint)
                        Text("\(todayWindow.isOngoing ? "正在上课" : "今日下节") · \(todayWindow.title)")
                            .font(.subheadline.weight(.medium))
                            .lineLimit(1)
                            .foregroundStyle(.primary)
                        Spacer()
                        if let slot {
                            Text(todayWindow.isOngoing ? "\(slot.endText) 下课" : "\(slot.startText) 开始")
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(.tint)
                        }
                    }
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
                }
                .buttonStyle(.plain)
                .disabled(matchedCourse == nil)
                .padding(.horizontal, UjsSpacing.lg)
            }

            if content.isOfflineCached || !(content.inlineNotice ?? "").isEmpty {
                HStack(spacing: UjsSpacing.sm) {
                    if content.isOfflineCached {
                        Text("离线缓存")
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, UjsSpacing.sm)
                            .padding(.vertical, UjsSpacing.xs)
                            .background(UjsSemanticColors.warningTint.opacity(0.18), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
                    }
                    Text(content.inlineNotice.flatMap { $0.isEmpty ? nil : $0 } ?? "当前优先展示本机已缓存的教务快照。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Spacer()
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
                .padding(.horizontal, UjsSpacing.lg)
            }

            switch content.activeTab {
            case .timetable:
                timetableBody(shanghaiMonth: shanghaiMonth)
            case .grades:
                gradesBody
            case .exams:
                examsBody
            }
        }
        .onAppear {
            selectedTab = content.activeTab
        }
        .onChange(of: content.activeTab) { _, next in
            if selectedTab != next {
                selectedTab = next
            }
        }
        .onChange(of: selectedTab) { _, next in
            if next != content.activeTab {
                onSelectTab(next)
            }
        }

        if content.activeTab == .timetable {
            baseContent.ujsBottomBar {
                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.md) {
                        Button(action: onPreviousWeek) {
                            Image(systemName: "chevron.left")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("上一周")
                        .ujsGlassButton(prominent: false)
                        .ujsGlassEffectID("prev", in: weekBarNamespace)
                        .disabled(content.selectedWeek <= 1)

                        Text("第 \(content.selectedWeek) 周")
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.vertical, UjsSpacing.md)
                            .ujsGlassSurface()
                            .ujsGlassEffectID("week", in: weekBarNamespace)

                        Button(action: onJumpToday) {
                            Text("本周")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)
                        .ujsGlassEffectID("today", in: weekBarNamespace)

                        Button(action: onNextWeek) {
                            Image(systemName: "chevron.right")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("下一周")
                        .ujsGlassButton(prominent: false)
                        .ujsGlassEffectID("next", in: weekBarNamespace)
                        .disabled(content.selectedWeek >= 30)
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                }
            }
        } else {
            baseContent
        }
    }

    @ViewBuilder
    private func timetableBody(shanghaiMonth: Int32) -> some View {
        let visibleCourses = content.courses.filter { course in
            course.weeks.isEmpty || course.weeks.contains { $0.intValue == Int(content.selectedWeek) }
        }
        if visibleCourses.isEmpty {
            ScrollView {
                UjsEmptyStateView(
                    systemImage: "calendar",
                    title: "第 \(content.selectedWeek) 周暂无课程",
                    description: "可切换其他周次查看完整课表，或点击刷新同步最新排课。",
                    actionTitle: "回到第 1 周",
                    onAction: onJumpToday
                )
            }
        } else if isGridView {
            TimetableGridView(
                visibleCourses: visibleCourses,
                shanghaiMonth: shanghaiMonth,
                onSelectCourse: onSelectCourse,
                onSelectOverlap: onSelectOverlap
            )
        } else {
            ScrollView {
                LazyVStack(spacing: UjsSpacing.md) {
                    ForEach(Array(visibleCourses.enumerated()), id: \.offset) { _, course in
                        let tone = UjsSemanticColors.courseTones[courseToneIndex(course.title, count: UjsSemanticColors.courseTones.count)]
                        let slot = UjsClassSchedule.shared.slotForCourse(
                            firstPeriod: course.firstPeriod,
                            periodCount: course.periodCount,
                            room: course.room,
                            month: shanghaiMonth
                        )
                        Button {
                            onSelectCourse(course)
                        } label: {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text(course.title)
                                    .font(.headline)
                                    .foregroundStyle(.primary)

                                HStack {
                                    Text(course.room.isEmpty ? "地点待定" : course.room)
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    let clock = slot.map { " · \($0.startText)–\($0.endText)" } ?? ""
                                    Text("\(formatPeriodRange(course.weekday, firstPeriod: course.firstPeriod, periodCount: course.periodCount))\(clock)")
                                        .font(.footnote)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                }

                                let meta = [course.teacher, course.weeksLabel].filter { !$0.isEmpty }.joined(separator: " · ")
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
                                tone,
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(UjsSpacing.lg)
            }
        }
    }

    @ViewBuilder
    private var gradesBody: some View {
        if content.grades.isEmpty {
            ScrollView {
                UjsEmptyStateView(
                    systemImage: "doc.text.magnifyingglass",
                    title: "当前学期暂无成绩记录",
                    description: "待教务系统发布成绩后，点击刷新即可同步与缓存。",
                    actionTitle: "刷新成绩",
                    onAction: onRefresh
                )
            }
        } else {
            List {
                ForEach(Array(content.grades.enumerated()), id: \.offset) { _, grade in
                    HStack {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(grade.courseName)
                                .font(.headline)
                            Text([grade.termLabel, String(format: "学分 %.1f", grade.credit)].filter { !$0.isEmpty }.joined(separator: " · "))
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        VStack(alignment: .trailing, spacing: UjsSpacing.xs) {
                            Text(grade.scoreText.isEmpty ? "-" : grade.scoreText)
                                .font(.headline)
                                .monospacedDigit()
                                .foregroundStyle(grade.isPassed ? Color.accentColor : UjsSemanticColors.dangerTint)
                            if let gp = grade.gradePoint?.doubleValue {
                                Text(String(format: "绩点 %.2f", gp))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
        }
    }

    @ViewBuilder
    private var examsBody: some View {
        if content.exams.isEmpty {
            ScrollView {
                UjsEmptyStateView(
                    systemImage: "checklist",
                    title: "当前学期暂无考试安排",
                    description: "考试日程公布后可通过刷新获取时间、地点与座位号。",
                    actionTitle: "刷新考试",
                    onAction: onRefresh
                )
            }
        } else {
            List(content.exams, id: \.examId) { exam in
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(exam.courseName)
                        .font(.headline)
                    Text(exam.examTimeText.isEmpty ? "时间待定" : exam.examTimeText)
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(.tint)
                    HStack {
                        Text(exam.location.isEmpty ? "地点待定" : exam.location)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        Spacer()
                        if !exam.seatNumber.isEmpty {
                            Text("座位 \(exam.seatNumber)")
                                .font(.footnote.weight(.medium))
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .frame(minHeight: UjsTouchTarget.minimum)
            }
        }
    }
}

private struct TimetableGridView: View {
    let visibleCourses: [CourseBlockSummary]
    let shanghaiMonth: Int32
    let onSelectCourse: (CourseBlockSummary) -> Void
    let onSelectOverlap: ([CourseBlockSummary]) -> Void

    private let periodHeight: CGFloat = UjsSpacing.xxxl * 2
    private let gutterWidth: CGFloat = UjsTouchTarget.minimum

    var body: some View {
        let todayWeekday = currentShanghaiWeekday()
        let showWeekend = visibleCourses.contains { $0.weekday >= 6 }
        let weekdays: [Int32] = showWeekend ? [1, 2, 3, 4, 5, 6, 7] : [1, 2, 3, 4, 5]

        VStack(spacing: UjsSpacing.xs) {
            HStack(spacing: UjsSpacing.xs) {
                Text("节次")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .frame(width: gutterWidth)

                ForEach(weekdays, id: \.self) { day in
                    let isToday = day == todayWeekday
                    Text("周\(weekdayName(day))")
                        .font(.caption.weight(isToday ? .semibold : .regular))
                        .foregroundStyle(isToday ? Color.accentColor : .secondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(
                            isToday ? Color.accentColor.opacity(0.14) : Color.clear,
                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        )
                }
            }
            .padding(.horizontal, UjsSpacing.sm)

            ScrollView {
                HStack(alignment: .top, spacing: UjsSpacing.xs) {
                    VStack(spacing: 0) {
                        ForEach(1...11, id: \.self) { period in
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

                    ForEach(weekdays, id: \.self) { day in
                        let isToday = day == todayWeekday
                        let slots = groupOverlappingCourses(visibleCourses.filter { $0.weekday == day })

                        ZStack(alignment: .topLeading) {
                            VStack(spacing: 0) {
                                ForEach(1...11, id: \.self) { _ in
                                    VStack(spacing: 0) {
                                        Divider().opacity(0.45)
                                        Spacer()
                                    }
                                    .frame(height: periodHeight)
                                }
                            }
                            .frame(maxWidth: .infinity)
                            .background(isToday ? Color.accentColor.opacity(0.06) : Color.clear)

                            ForEach(slots) { slot in
                                let primary = slot.courses[0]
                                let span = max(1, slot.lastPeriod - slot.firstPeriod + 1)
                                let tone = UjsSemanticColors.courseTones[
                                    courseToneIndex(primary.title, count: UjsSemanticColors.courseTones.count)
                                ]
                                Button {
                                    if slot.courses.count == 1 {
                                        onSelectCourse(primary)
                                    } else {
                                        onSelectOverlap(slot.courses)
                                    }
                                } label: {
                                    ZStack(alignment: .bottomTrailing) {
                                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                            Text(primary.title)
                                                .font(.caption2.weight(.semibold))
                                                .foregroundStyle(.primary)
                                                .lineLimit(span >= 2 ? 3 : 1)
                                                .multilineTextAlignment(.leading)

                                            if !primary.room.isEmpty {
                                                Text(primary.room)
                                                    .font(.caption2)
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(span >= 2 ? 2 : 1)
                                            }
                                            Spacer(minLength: 0)
                                        }
                                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

                                        if slot.courses.count > 1 {
                                            Text("+\(slot.courses.count - 1)")
                                                .font(.caption2.weight(.semibold))
                                                .monospacedDigit()
                                                .padding(.horizontal, UjsSpacing.xs)
                                                .background(
                                                    UjsSemanticColors.surfaceSecondary.opacity(0.85),
                                                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                                )
                                        }
                                    }
                                    .padding(UjsSpacing.xs)
                                    .frame(maxWidth: .infinity, height: CGFloat(span) * periodHeight - UjsSpacing.xs, alignment: .topLeading)
                                    .background(
                                        tone,
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                                }
                                .buttonStyle(.plain)
                                .padding(.top, CGFloat(slot.firstPeriod - 1) * periodHeight)
                            }
                        }
                        .frame(maxWidth: .infinity)
                    }
                }
                .padding(.horizontal, UjsSpacing.sm)
                .padding(.bottom, UjsSpacing.lg)
            }
        }
    }
}

private struct CourseDetailSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session
    let course: CourseBlockSummary
    let semesterLabel: String

    var body: some View {
        let month = UjsClassSchedule.shared.currentShanghaiMonth()
        let slot = UjsClassSchedule.shared.slotForCourse(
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

        NavigationStack {
            Form {
                Section("课程详情") {
                    LabeledContent("课程", value: course.title)
                    LabeledContent("地点", value: course.room.isEmpty ? "待定" : course.room)
                    LabeledContent("时间") {
                        let periodText = formatPeriodRange(
                            course.weekday,
                            firstPeriod: course.firstPeriod,
                            periodCount: course.periodCount
                        )
                        let clockText = slot.map { "（\($0.startText)–\($0.endText)）" } ?? ""
                        Text("\(periodText)\(clockText)")
                            .monospacedDigit()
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

                if let liveWindow {
                    Section {
                        Button {
                            session.liveActivities.toggleCourseActivity(
                                window: liveWindow,
                                semesterLabel: semesterLabel
                            )
                        } label: {
                            Label(
                                isTracked ? "结束课程灵动岛" : "发送到灵动岛（今日倒计时）",
                                systemImage: isTracked ? "pin.slash" : "pin"
                            )
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)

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

private struct OverlappingCoursesSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let courses: [CourseBlockSummary]
    let onChoose: (CourseBlockSummary) -> Void

    var body: some View {
        let month = UjsClassSchedule.shared.currentShanghaiMonth()
        NavigationStack {
            List {
                ForEach(Array(courses.enumerated()), id: \.offset) { _, course in
                    let slot = UjsClassSchedule.shared.slotForCourse(
                        firstPeriod: course.firstPeriod,
                        periodCount: course.periodCount,
                        room: course.room,
                        month: month
                    )
                    Button {
                        onChoose(course)
                    } label: {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(course.title)
                                .font(.headline)
                                .foregroundStyle(.primary)
                            Text([
                                course.room.isEmpty ? "地点待定" : course.room,
                                slot.map { "\($0.startText)–\($0.endText)" } ?? "",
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
            .navigationTitle("同时间段课程（\(courses.count)）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}

private func groupOverlappingCourses(_ courses: [CourseBlockSummary]) -> [CourseGridSlot] {
    let valid = courses
        .filter { $0.firstPeriod >= 1 && $0.firstPeriod <= 11 && $0.periodCount >= 1 }
        .sorted {
            if $0.firstPeriod != $1.firstPeriod {
                return $0.firstPeriod < $1.firstPeriod
            }
            return $0.periodCount < $1.periodCount
        }
    guard let first = valid.first else { return [] }

    var result: [CourseGridSlot] = []
    var currentStart = Int(first.firstPeriod)
    var currentEnd = min(11, currentStart + Int(first.periodCount) - 1)
    var bucket: [CourseBlockSummary] = [first]

    for course in valid.dropFirst() {
        let cStart = Int(course.firstPeriod)
        let cEnd = min(11, cStart + Int(course.periodCount) - 1)
        if cStart <= currentEnd {
            bucket.append(course)
            if cEnd > currentEnd { currentEnd = cEnd }
        } else {
            result.append(CourseGridSlot(
                id: "\(currentStart)-\(currentEnd)-\(bucket[0].courseId)",
                firstPeriod: currentStart,
                lastPeriod: currentEnd,
                courses: bucket
            ))
            currentStart = cStart
            currentEnd = cEnd
            bucket = [course]
        }
    }
    result.append(CourseGridSlot(
        id: "\(currentStart)-\(currentEnd)-\(bucket[0].courseId)",
        firstPeriod: currentStart,
        lastPeriod: currentEnd,
        courses: bucket
    ))
    return result
}

private func courseToneIndex(_ title: String, count: Int) -> Int {
    guard count > 0 else { return 0 }
    var acc: UInt32 = 0
    for byte in title.utf8 {
        acc = acc &* 31 &+ UInt32(byte)
    }
    return Int(acc % UInt32(count))
}

private func currentShanghaiWeekday() -> Int32 {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
    let sundayFirst = calendar.component(.weekday, from: Date())
    return Int32(sundayFirst == 1 ? 7 : sundayFirst - 1)
}

private func formatPeriodRange(_ weekday: Int32, firstPeriod: Int32, periodCount: Int32) -> String {
    if periodCount <= 1 {
        return "周\(weekdayName(weekday)) · 第\(firstPeriod)节"
    }
    return "周\(weekdayName(weekday)) · 第\(firstPeriod)-\(firstPeriod + periodCount - 1)节"
}

private func weekdayName(_ weekday: Int32) -> String {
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
