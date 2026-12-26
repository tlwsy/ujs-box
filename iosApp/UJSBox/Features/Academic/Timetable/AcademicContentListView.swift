import SwiftUI
@preconcurrency import UJSBoxShared

struct AcademicContentListView: View {
    let content: AcademicUiStateContent
    let nowEpochSeconds: Int64
    let onSelectItem: (RenderedCourseItem) -> Void
    let onSelectOverlap: ([RenderedCourseItem]) -> Void
    let onSelectTab: (AcademicTab) -> Void
    let onSelectWeek: (Int32) -> Void
    let onJumpToday: () -> Void
    let onOpenWeekPicker: () -> Void
    let onOpenGradesScopePicker: () -> Void
    let onOpenGradesControls: () -> Void
    let onOpenGradeWatch: () -> Void
    let isGradesSearchOpen: Bool
    let onToggleGradesSearch: () -> Void
    let onOpenAddCustomCourse: () -> Void
    let onOpenSettings: () -> Void
    let onOpenAuthSheet: () -> Void
    let onOpenEvaluationPortal: () -> Void
    let onRefresh: () -> Void
    let onEvent: (AcademicUiEvent) -> Void

    @Environment(UjsSession.self) private var session
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage("ujs_academic_view_mode") private var isGridView = true
    @State private var selectedTab: AcademicTab = .timetable
    @State private var pagerWeek: Int = 1
    @Namespace private var weekBarNamespace

    private var homeWeek: Int32 {
        if let real = content.currentRealWeek?.int32Value {
            return real
        }
        if let status = content.calendarState?.status {
            switch onEnum(of: status) {
            case .beforeTerm: return 1
            case .inTerm(let value): return value.week
            case .afterTerm(let value): return value.lastWeek
            }
        }
        return 1
    }

    private var isViewingHomeWeek: Bool {
        content.selectedWeek == homeWeek
    }

    private var derivedTermConfig: TermCalendarConfig {
        if let cal = content.calendarState {
            return TermCalendarConfig(
                termKey: UjsAcademicCalendar.shared.termKeyFor(term: content.selectedTerm),
                firstMondayIso: cal.firstMondayIso,
                totalWeeks: cal.totalWeeks,
                source: cal.source,
                holidaySwaps: content.effectiveHolidaySwaps
            )
        }
        return UjsAcademicCalendar.shared.defaultConfigFor(term: content.selectedTerm)
    }

    var body: some View {
        let baseContent = VStack(spacing: UjsSpacing.sm) {
            segmentedTabBar
            if content.activeTab == .grades {
                GradesHeaderBarView(
                    gradesState: content.gradesState,
                    isSearchOpen: isGradesSearchOpen,
                    onOpenScopePicker: onOpenGradesScopePicker,
                    onOpenGradeWatch: onOpenGradeWatch,
                    onToggleCustomGpaMode: {
                        onEvent(AcademicUiEventSetCustomGpaMode(enabled: !content.gradesState.isCustomGpaMode))
                    },
                    onToggleSearch: onToggleGradesSearch,
                    onOpenControls: onOpenGradesControls,
                    onRefreshGrades: {
                        onEvent(AcademicUiEventRefreshGrades.shared)
                    }
                )
            } else {
                headerBar
            }

            if content.activeTab == .timetable, isViewingHomeWeek, let summary = content.todaySummary, summary.phase != .noClassToday {
                TodayContextBannerView(summary: summary, onSelectItem: onSelectItem)
                    .padding(.horizontal, UjsSpacing.lg)
            }

            noticeStrip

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
            pagerWeek = Int(content.selectedWeek)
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
        .onChange(of: content.selectedWeek) { _, next in
            if pagerWeek != Int(next) {
                pagerWeek = Int(next)
            }
        }
        .onChange(of: pagerWeek) { _, next in
            if Int32(next) != content.selectedWeek {
                onSelectWeek(Int32(next))
            }
        }

        baseContent.ujsBottomBar {
            if content.activeTab == .timetable {
                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.sm) {
                        Button {
                            onSelectWeek(max(1, content.selectedWeek - 1))
                        } label: {
                            Image(systemName: "chevron.backward")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("上一周")
                        .ujsGlassButton(prominent: false)
                        .ujsGlassEffectID("prev", in: weekBarNamespace)
                        .disabled(content.selectedWeek <= 1)

                        if !typeSize.isAccessibilitySize {
                            Button(action: onOpenWeekPicker) {
                                Text("第 \(content.selectedWeek) 周")
                                    .font(.subheadline.bold()).monospacedDigit()
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton()
                            .ujsGlassEffectID("week", in: weekBarNamespace)
                            .accessibilityHint("选择周次与校历")
                        }

                        Button(action: onJumpToday) {
                            Text(content.currentRealWeek != nil ? "今天" : "回第 \(homeWeek) 周")
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)
                        .ujsGlassEffectID("today", in: weekBarNamespace)

                        Button {
                            onSelectWeek(min(30, content.selectedWeek + 1))
                        } label: {
                            Image(systemName: "chevron.forward")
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
        }
    }

    private var headerBar: some View {
        HStack(spacing: UjsSpacing.sm) {
            Button(action: onOpenWeekPicker) {
                HStack(spacing: UjsSpacing.xs) {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel)
                            .font(.headline).foregroundStyle(.primary).monospacedDigit()
                        if content.activeTab == .timetable {
                            let week = isViewingHomeWeek && content.currentRealWeek != nil ? "本周" : "第 \(content.selectedWeek) 周"
                            Text([content.renderedWeek?.monthLabel ?? "", week].filter { !$0.isEmpty }.joined(separator: " · "))
                                .font(.caption).foregroundStyle(.secondary).monospacedDigit()
                        }
                    }
                    Image(systemName: "chevron.down").font(.caption.bold()).foregroundStyle(.secondary)
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint("切换学期、周次与校准校历")
            Spacer(minLength: 0)
            if content.isOfflineCached && !content.isRefreshing {
                Image(systemName: "internaldrive").foregroundStyle(.secondary).accessibilityLabel("离线缓存")
            }
            if content.activeTab == .timetable {
                Menu {
                    Button("添加课程或日程", systemImage: "plus", action: onOpenAddCustomCourse)
                    if !typeSize.isAccessibilitySize {
                        Button(isGridView ? "列表课表" : "网格课表", systemImage: isGridView ? "list.bullet" : "square.grid.2x2") {
                            isGridView.toggle()
                        }
                    }
                    Button("课表设置与工具", systemImage: "slider.horizontal.3", action: onOpenSettings)
                } label: {
                    Image(systemName: "ellipsis.circle").font(.title3)
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("课表工具")
            }
            Button(action: onRefresh) {
                Group {
                    if content.isRefreshing { ProgressView().controlSize(.small) }
                    else { Image(systemName: "arrow.clockwise") }
                }
                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .disabled(content.isRefreshing)
            .accessibilityLabel(content.isRefreshing ? "正在同步教务数据" : "刷新教务数据")
        }
        .padding(.horizontal, UjsSpacing.lg)
    }

    private var segmentedTabBar: some View {
        Picker("教务视图", selection: $selectedTab) {
            Text("课表").tag(AcademicTab.timetable)
            Text("成绩").tag(AcademicTab.grades)
            Text("考试").tag(AcademicTab.exams)
        }
        .pickerStyle(.segmented)
        .padding(.horizontal, UjsSpacing.lg)
    }

    @ViewBuilder
    private var noticeStrip: some View {
        let noticeText = content.inlineNotice.flatMap { $0.isEmpty ? nil : $0 }
        let syncTimeLabel = Self.formatCachedSyncTimestamp(content.cachedAtEpochMillis?.int64Value)
        if content.needsReauth {
            let baseText = noticeText ?? "校内认证已过期，当前显示本地保存内容"
            let reauthCopy = syncTimeLabel.map { "\(baseText)（\($0)同步）" } ?? baseText
            HStack(spacing: UjsSpacing.sm) {
                Text(reauthCopy)
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button(action: onOpenAuthSheet) {
                    Text("去登录")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.tint)
                        .padding(.horizontal, UjsSpacing.sm)
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
            }
            .padding(.leading, UjsSpacing.md)
            .padding(.trailing, UjsSpacing.xs)
            .padding(.vertical, UjsSpacing.xs)
            .background(
                UjsSemanticColors.surfaceSecondary,
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
            .padding(.horizontal, UjsSpacing.lg)
        } else if let noticeText, content.activeTab != .grades {
            let noticeCopy = (content.isOfflineCached ? syncTimeLabel.map { "\(noticeText)（\($0)同步）" } : nil) ?? noticeText
            HStack(spacing: UjsSpacing.sm) {
                Text(noticeCopy)
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                Spacer()
            }
            .padding(.horizontal, UjsSpacing.md)
            .padding(.vertical, UjsSpacing.sm)
            .background(
                UjsSemanticColors.surfaceSecondary,
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
            .padding(.horizontal, UjsSpacing.lg)
        } else if content.activeTab == .timetable, content.calendarState?.source == .estimatedFallback {
            Button(action: onOpenWeekPicker) {
                HStack(spacing: UjsSpacing.sm) {
                    Text("当前开学日期为估算值，请校准本周")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Text("去校准")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tint)
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                .padding(.horizontal, UjsSpacing.md)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
            .buttonStyle(.plain)
            .padding(.horizontal, UjsSpacing.lg)
        }
    }

    private static func formatCachedSyncTimestamp(_ epochMillis: Int64?) -> String? {
        guard let epochMillis, epochMillis > 0 else { return nil }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
        formatter.dateFormat = "M月d日 HH:mm"
        return formatter.string(from: Date(timeIntervalSince1970: Double(epochMillis) / 1000.0))
    }

    @ViewBuilder
    private var timetableBody: some View {
        let currentMinute = UjsClassSchedule.shared.currentShanghaiMinuteOfDay(nowEpochSeconds: nowEpochSeconds)
        let ongoingItem = content.todaySummary?.phase == .ongoing ? content.todaySummary?.renderedItem : nil

        if isGridView && !typeSize.isAccessibilitySize {
            TabView(selection: $pagerWeek) {
                ForEach(1...30, id: \.self) { pageWeek in
                    let rendered = renderedTimetable(for: Int32(pageWeek))
                    TimetableWeekPageView(
                        rendered: rendered,
                        displayPrefs: content.displayPrefs,
                        ongoingItem: ongoingItem,
                        currentMinuteOfDay: currentMinute,
                        homeWeek: homeWeek,
                        onSelectItem: onSelectItem,
                        onSelectOverlap: onSelectOverlap,
                        onJumpToday: onJumpToday
                    )
                    .tag(pageWeek)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
        } else {
            let rendered = renderedTimetable(for: content.selectedWeek)
            TimetableListPaneView(
                rendered: rendered,
                homeWeek: homeWeek,
                onSelectItem: onSelectItem,
                onJumpToday: onJumpToday
            )
        }
    }

    private func renderedTimetable(for week: Int32) -> RenderedWeekTimetable {
        if week == content.selectedWeek, let preRendered = content.renderedWeek {
            return preRendered
        }
        return TimetableWeekProjector.shared.project(
            courses: content.courses,
            termConfig: derivedTermConfig,
            selectedWeek: week,
            displayPrefs: content.displayPrefs,
            nowEpochSeconds: nowEpochSeconds,
            overlay: content.overlay,
            exams: content.exams
        )
    }

    @ViewBuilder
    private var gradesBody: some View {
        GradesPaneView(
            gradesState: content.gradesState,
            isSearchOpen: isGradesSearchOpen,
            onOpenControls: onOpenGradesControls,
            onOpenGradeWatch: onOpenGradeWatch,
            onOpenAuthSheet: onOpenAuthSheet,
            onOpenEvaluationPortal: onOpenEvaluationPortal,
            onEvent: onEvent
        )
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
            let presented = ExamCountdownPresenter.shared.present(
                exams: content.exams,
                nowEpochSeconds: nowEpochSeconds
            )
            let nextActive = presented.first { $0.phase == .ongoing || $0.phase == .upcoming }
            let termLabel = content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel

            List {
                if let nextActive {
                    let isPinned = session.liveActivities.activeCourseId == "exam:\(nextActive.exam.examId)"
                    Section {
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            HStack {
                                Text(nextActive.phase == .ongoing ? "正在考试" : "下一场考试倒计时")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(UjsSemanticColors.examTint)
                                Spacer()
                                Text(nextActive.countdownText)
                                    .font(.headline.weight(.bold))
                                    .monospacedDigit()
                                    .foregroundStyle(UjsSemanticColors.examTint)
                            }
                            Text(nextActive.exam.courseName)
                                .font(.title3.weight(.bold))
                            let meta = [
                                nextActive.exam.examTimeText.isEmpty ? nil : nextActive.exam.examTimeText,
                                nextActive.exam.location.isEmpty ? nil : nextActive.exam.location,
                                nextActive.exam.seatNumber.isEmpty ? nil : "座位 \(nextActive.exam.seatNumber)",
                            ].compactMap { $0 }.joined(separator: " · ")
                            if !meta.isEmpty {
                                Text(meta)
                                    .font(.footnote)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            if nextActive.exam.isTimeParsed {
                                Button {
                                    session.liveActivities.toggleExamActivity(
                                        exam: nextActive.exam,
                                        semesterLabel: termLabel
                                    )
                                } label: {
                                    Label(
                                        isPinned ? "取消考试灵动岛" : "固定到灵动岛倒计时",
                                        systemImage: isPinned ? "bell.slash" : "platter.filled.top.and.arrow.up.iphone"
                                    )
                                    .font(.footnote.weight(.semibold))
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .ujsGlassButton(prominent: !isPinned)
                            }
                            if let notice = session.liveActivities.courseActivityNotice, !notice.isEmpty {
                                Text(notice)
                                    .font(.caption)
                                    .foregroundStyle(UjsSemanticColors.warningTint)
                            }
                        }
                        .padding(.vertical, UjsSpacing.xs)
                    }
                }

                Section("全部考试") {
                    ForEach(presented, id: \.exam.examId) { display in
                        let exam = display.exam
                        let isFinished = display.phase == .finished
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            HStack(alignment: .top, spacing: UjsSpacing.sm) {
                                Text(exam.courseName)
                                    .font(.headline)
                                Spacer(minLength: UjsSpacing.xs)
                                Text(display.countdownText)
                                    .font(.caption.weight(.semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(
                                        display.phase == .ongoing || display.phase == .upcoming
                                            ? UjsSemanticColors.examTint
                                            : .secondary
                                    )
                                    .padding(.horizontal, UjsSpacing.sm)
                                    .padding(.vertical, UjsSpacing.xs)
                                    .background(
                                        (display.phase == .ongoing || display.phase == .upcoming
                                            ? UjsSemanticColors.examTint.opacity(0.14)
                                            : UjsSemanticColors.surfaceTertiary),
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                            Label(exam.examTimeText.isEmpty ? "时间待定" : exam.examTimeText, systemImage: "clock")
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.tint)
                            HStack {
                                Label(exam.location.isEmpty ? "地点待定" : exam.location, systemImage: "mappin.and.ellipse")
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                                Spacer()
                                if !exam.seatNumber.isEmpty {
                                    Label("座位 \(exam.seatNumber)", systemImage: "chair")
                                        .font(.footnote.weight(.medium))
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                        .padding(.vertical, UjsSpacing.sm)
                        .opacity(isFinished ? 0.6 : 1.0)
                        .accessibilityElement(children: .combine)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .refreshable { await MainActor.run { onRefresh() } }
        }
    }
}

private struct TodayContextBannerView: View {
    let summary: TodayScheduleSummary
    let onSelectItem: (RenderedCourseItem) -> Void

    var body: some View {
        if summary.phase == .finished || summary.course == nil {
            HStack {
                Text("今日 \(summary.totalCountToday) 项日程已全部结束")
                    .font(.subheadline.weight(.medium))
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                Spacer()
                Text("好好休息")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            .padding(.horizontal, UjsSpacing.md)
            .background(
                UjsSemanticColors.surfaceSecondary,
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
        } else if let course = summary.course {
            let isOngoing = summary.phase == .ongoing
            let isExam = summary.isExam
            let statusText: String = {
                if isExam { return isOngoing ? "正在考试" : "今日考试" }
                return isOngoing ? "正在上课" : "下节"
            }()
            let titleText = summary.displayTitle.isEmpty ? course.title : summary.displayTitle
            let accentTint: Color = isExam ? UjsSemanticColors.examTint : .accentColor
            Button {
                if let item = summary.renderedItem {
                    onSelectItem(item)
                }
            } label: {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    HStack(spacing: UjsSpacing.sm) {
                        Image(systemName: isOngoing ? "clock.fill" : "clock")
                            .foregroundStyle(accentTint)
                        Text("\(statusText) · \(titleText)")
                            .font(.subheadline.weight(.medium))
                            .lineLimit(1)
                            .foregroundStyle(.primary)
                        if !course.room.isEmpty {
                            Text(course.room)
                                .font(.caption)
                                .lineLimit(1)
                                .foregroundStyle(.secondary)
                        }
                        Spacer(minLength: UjsSpacing.xs)
                        if let badge = summary.staggerBadge {
                            Text(badge)
                                .font(.caption2.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(accentTint)
                        }
                        if let slot = summary.clockSlot {
                            let clockLabel: String = {
                                if isExam { return isOngoing ? "\(slot.endText)结束" : "\(slot.startText)开考" }
                                return isOngoing ? "\(slot.endText)下课" : "\(slot.startText)上课"
                            }()
                            Text(clockLabel)
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(accentTint)
                        }
                    }

                    if let note = summary.note, !note.isEmpty {
                        Text(note)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(isExam ? UjsSemanticColors.examTint : .secondary)
                            .lineLimit(1)
                    } else if let transition = summary.transitionHint, transition.isCrossBuilding {
                        Text("跨楼换乘：\(transition.label)")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(UjsSemanticColors.warningTint)
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                .padding(.horizontal, UjsSpacing.md)
                .padding(.vertical, UjsSpacing.sm)
                .background(
                    isExam
                        ? UjsSemanticColors.examTint.opacity(0.14)
                        : (isOngoing ? Color.accentColor.opacity(0.12) : UjsSemanticColors.surfaceSecondary),
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
            .buttonStyle(.plain)
            .disabled(summary.renderedItem == nil)
        }
    }
}
