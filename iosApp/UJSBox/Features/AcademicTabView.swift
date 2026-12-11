import SwiftUI
@preconcurrency import UJSBoxShared

private struct SelectedCourseItem: Identifiable {
    let course: CourseBlockSummary
    var id: String { course.courseId }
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
            CourseDetailSheetView(course: item.course)
                .presentationDetents([.medium])
        }
    }
}

private struct AcademicContentListView: View {
    let content: AcademicUiStateContent
    let onSelectCourse: (CourseBlockSummary) -> Void
    let onSelectTab: (AcademicTab) -> Void
    let onSelectTerm: (Int32, String) -> Void
    let onRefresh: () -> Void
    let onPreviousWeek: () -> Void
    let onJumpToday: () -> Void
    let onNextWeek: () -> Void

    @State private var selectedTab: AcademicTab = .timetable

    var body: some View {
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

                Button(action: onRefresh) {
                    Image(systemName: "arrow.clockwise")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("刷新教务数据")
            }
            .padding(.horizontal, UjsSpacing.lg)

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
                timetableBody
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
                        .disabled(content.selectedWeek <= 1)

                        Text("第 \(content.selectedWeek) 周")
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.vertical, UjsSpacing.md)
                            .ujsGlassSurface()

                        Button(action: onJumpToday) {
                            Text("本周")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)

                        Button(action: onNextWeek) {
                            Image(systemName: "chevron.right")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("下一周")
                        .ujsGlassButton(prominent: false)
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
    private var timetableBody: some View {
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
        } else {
            ScrollView {
                LazyVStack(spacing: UjsSpacing.md) {
                    ForEach(Array(visibleCourses.enumerated()), id: \.offset) { index, course in
                        let tone = UjsSemanticColors.courseTones[index % UjsSemanticColors.courseTones.count]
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
                                    Text("周\(weekdayName(course.weekday)) · 第\(course.firstPeriod)-\(course.firstPeriod + course.periodCount - 1)节")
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

private struct CourseDetailSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let course: CourseBlockSummary

    var body: some View {
        NavigationStack {
            Form {
                Section("课程详情") {
                    LabeledContent("课程", value: course.title)
                    LabeledContent("地点", value: course.room.isEmpty ? "待定" : course.room)
                    LabeledContent("时间") {
                        Text("周\(weekdayName(course.weekday)) 第\(course.firstPeriod)-\(course.firstPeriod + course.periodCount - 1)节")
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
