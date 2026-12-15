import SwiftUI
@preconcurrency import UJSBoxShared

private struct SelectedRenderedItem: Identifiable {
    let item: RenderedCourseItem
    var id: String { "\(item.origin.name)-\(item.course.courseId)-\(item.course.weekday)-\(item.course.firstPeriod)-\(item.kind.name)" }
}

private struct OverlappingSlotSelection: Identifiable {
    let id: String
    let items: [RenderedCourseItem]
}

private struct CustomCourseEditorSelection: Identifiable {
    let id = UUID()
    let editingEntry: CustomCourseEntry?
}

private struct SingleWeekOverrideSelection: Identifiable {
    let id = UUID()
    let item: RenderedCourseItem
    let targetWeek: Int32
}

private struct StyleOverrideSelection: Identifiable {
    let id = UUID()
    let item: RenderedCourseItem
}

struct AcademicTabView: View {
    var hasLocalCampusScope: Bool = true
    var onOpenAuthSheet: () -> Void = {}

    @Environment(UjsSession.self) private var session
    @State private var uiState: AcademicUiState?
    @State private var selectedItem: SelectedRenderedItem?
    @State private var overlappingSlot: OverlappingSlotSelection?
    @State private var customCourseEditor: CustomCourseEditorSelection?
    @State private var singleWeekEditor: SingleWeekOverrideSelection?
    @State private var styleEditor: StyleOverrideSelection?
    @State private var showHolidaySwaps = false
    @State private var ecosystemSheetTab: AcademicEcosystemTab?
    @State private var showWeekPicker = false
    @State private var showSettings = false
    @State private var showGradesScopePicker = false
    @State private var showGradesControls = false
    @State private var isGradesSearchOpen = false
    @State private var queuedSelectedItem: SelectedRenderedItem?
    @State private var queuedCustomCourseEditor: CustomCourseEditorSelection?
    @State private var queuedSingleWeekEditor: SingleWeekOverrideSelection?
    @State private var queuedStyleEditor: StyleOverrideSelection?
    @State private var queuedHolidaySwaps = false
    @State private var queuedEcosystemTab: AcademicEcosystemTab?
    @State private var weekChangeTrigger = 0
    @State private var nowEpochSeconds: Int64 = Int64(Date().timeIntervalSince1970)
    @State private var scheduledAlertCount: Int?

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .empty:
                    VStack(spacing: UjsSpacing.md) {
                        if hasLocalCampusScope {
                            UjsEmptyStateView(
                                systemImage: "calendar",
                                title: "当前学期暂无教务数据",
                                description: "可以刷新同步教务课表，或先手动添加课程与切换学年学期。",
                                actionTitle: "刷新教务数据"
                            ) {
                                session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                            }
                            Button {
                                customCourseEditor = CustomCourseEditorSelection(editingEntry: nil)
                            } label: {
                                Label("手动添加日程", systemImage: "plus")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: false)
                            Button {
                                showWeekPicker = true
                            } label: {
                                Label("切换学年学期", systemImage: "chevron.down")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: false)
                            Button {
                                session.academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .grades))
                            } label: {
                                Label("查看本科成绩", systemImage: "graduationcap")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: false)
                        } else {
                            UjsEmptyStateView(
                                systemImage: "calendar",
                                title: "尚未导入校内课表",
                                description: "登录江苏大学统一身份认证后可同步课表、成绩与考试；同步完成后支持离线直接查看。",
                                actionTitle: "登录统一身份认证"
                            ) {
                                onOpenAuthSheet()
                            }
                        }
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
                    if case .authExpired = onEnum(of: err.error) {
                        VStack(spacing: UjsSpacing.md) {
                            UjsErrorStateView(error: err.error, retryLabel: "去登录统一身份认证") {
                                onOpenAuthSheet()
                            }
                            Button {
                                session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                            } label: {
                                Text("重试同步")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: false)
                        }
                    } else {
                        UjsErrorStateView(error: err.error) {
                            session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                        }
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
                        nowEpochSeconds: nowEpochSeconds,
                        onSelectItem: { selectedItem = SelectedRenderedItem(item: $0) },
                        onSelectOverlap: { items in
                            let key = items.map { "\($0.origin.name)-\($0.course.courseId)-\($0.course.firstPeriod)" }.joined(separator: "-")
                            overlappingSlot = OverlappingSlotSelection(id: key, items: items)
                        },
                        onSelectTab: { tab in
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: tab))
                        },
                        onSelectWeek: { week in
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectWeek(week: week))
                            weekChangeTrigger += 1
                        },
                        onJumpToday: {
                            session.academicViewModel.onEvent(event: AcademicUiEventJumpToToday.shared)
                            weekChangeTrigger += 1
                        },
                        onOpenWeekPicker: { showWeekPicker = true },
                        onOpenGradesScopePicker: { showGradesScopePicker = true },
                        onOpenGradesControls: { showGradesControls = true },
                        isGradesSearchOpen: isGradesSearchOpen,
                        onToggleGradesSearch: {
                            if isGradesSearchOpen {
                                session.academicViewModel.onEvent(event: AcademicUiEventSetGradeSearchQuery(query: ""))
                            }
                            isGradesSearchOpen.toggle()
                        },
                        onOpenAddCustomCourse: { customCourseEditor = CustomCourseEditorSelection(editingEntry: nil) },
                        onOpenSettings: { showSettings = true },
                        onOpenAuthSheet: onOpenAuthSheet,
                        onRefresh: {
                            session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                        },
                        onEvent: { event in
                            session.academicViewModel.onEvent(event: event)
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
        .task {
            for await plan in session.academicViewModel.reminderPlan {
                scheduledAlertCount = plan.ready ? plan.alerts.count : nil
            }
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(60))
                guard !Task.isCancelled else { return }
                nowEpochSeconds = Int64(Date().timeIntervalSince1970)
            }
        }
        .sensoryFeedback(.selection, trigger: weekChangeTrigger)
        .sheet(item: $selectedItem, onDismiss: {
            if let pending = queuedSingleWeekEditor {
                queuedSingleWeekEditor = nil
                singleWeekEditor = pending
            } else if let pending = queuedStyleEditor {
                queuedStyleEditor = nil
                styleEditor = pending
            } else if let pending = queuedCustomCourseEditor {
                queuedCustomCourseEditor = nil
                customCourseEditor = pending
            }
        }) { selection in
            let currentContent = activeContent
            let overlay = currentContent?.overlay ?? emptyOverlayData
            CourseDetailSheetView(
                item: selection.item,
                selectedWeek: currentContent?.selectedWeek ?? 1,
                allCourses: currentContent?.courses ?? [],
                overlay: overlay,
                semesterLabel: currentContent?.termLabel.isEmpty == false ? (currentContent?.termLabel ?? "当前学期") : "当前学期",
                onOpenSingleWeekOverride: { target, week in
                    queuedSingleWeekEditor = SingleWeekOverrideSelection(item: target, targetWeek: week)
                    selectedItem = nil
                },
                onOpenStyleOverride: { target in
                    queuedStyleEditor = StyleOverrideSelection(item: target)
                    selectedItem = nil
                },
                onQuickUndoCancel: { target, week in
                    if let key = target.targetCourseKey {
                        if let weekRule = overlay.courseOverrides.first(where: { $0.targetCourseKey == key && $0.applyWeek?.int32Value == week }),
                           weekRule.isCancelled {
                            let updated = CourseOverrideRule(
                                targetCourseKey: weekRule.targetCourseKey,
                                applyWeek: weekRule.applyWeek,
                                aliasTitle: weekRule.aliasTitle,
                                customRoom: weekRule.customRoom,
                                customToneIndex: weekRule.customToneIndex,
                                note: weekRule.note,
                                isCancelled: false,
                                rescheduledWeekday: weekRule.rescheduledWeekday,
                                rescheduledFirstPeriod: weekRule.rescheduledFirstPeriod,
                                rescheduledPeriodCount: weekRule.rescheduledPeriodCount
                            )
                            session.academicViewModel.onEvent(event: AcademicUiEventUpsertCourseOverride(rule: updated))
                        }
                        if let wholeRule = overlay.courseOverrides.first(where: { $0.targetCourseKey == key && $0.applyWeek == nil }),
                           wholeRule.isCancelled {
                            let updated = CourseOverrideRule(
                                targetCourseKey: wholeRule.targetCourseKey,
                                applyWeek: nil,
                                aliasTitle: wholeRule.aliasTitle,
                                customRoom: wholeRule.customRoom,
                                customToneIndex: wholeRule.customToneIndex,
                                note: wholeRule.note,
                                isCancelled: false,
                                rescheduledWeekday: wholeRule.rescheduledWeekday,
                                rescheduledFirstPeriod: wholeRule.rescheduledFirstPeriod,
                                rescheduledPeriodCount: wholeRule.rescheduledPeriodCount
                            )
                            session.academicViewModel.onEvent(event: AcademicUiEventUpsertCourseOverride(rule: updated))
                        }
                    }
                    selectedItem = nil
                },
                onClearAllOverrides: { key in
                    session.academicViewModel.onEvent(event: AcademicUiEventClearCourseOverride(
                        targetCourseKey: key,
                        applyWeek: nil,
                        clearAllWeeks: true
                    ))
                    selectedItem = nil
                },
                onEditCustomCourse: { entry in
                    queuedCustomCourseEditor = CustomCourseEditorSelection(editingEntry: entry)
                    selectedItem = nil
                },
                onDeleteCustomCourse: { id in
                    session.academicViewModel.onEvent(event: AcademicUiEventDeleteCustomCourse(id: id))
                    selectedItem = nil
                }
            )
            .environment(session)
            .presentationDetents([.medium, .large])
        }
        .sheet(item: $overlappingSlot, onDismiss: {
            if let pending = queuedSelectedItem {
                queuedSelectedItem = nil
                selectedItem = pending
            }
        }) { slot in
            OverlappingCoursesSheetView(items: slot.items) { chosen in
                queuedSelectedItem = SelectedRenderedItem(item: chosen)
                overlappingSlot = nil
            }
            .presentationDetents([.medium])
        }
        .sheet(item: $customCourseEditor) { selection in
            let currentContent = activeContent
            CustomCourseEditorSheetView(
                editingEntry: selection.editingEntry,
                defaultWeek: currentContent?.selectedWeek ?? 1,
                courses: currentContent?.courses ?? [],
                overlay: currentContent?.overlay ?? emptyOverlayData,
                termConfig: resolvedTermConfig(for: currentContent),
                onSave: { entry in
                    session.academicViewModel.onEvent(event: AcademicUiEventSaveCustomCourse(entry: entry))
                },
                onDelete: selection.editingEntry == nil ? nil : { id in
                    session.academicViewModel.onEvent(event: AcademicUiEventDeleteCustomCourse(id: id))
                }
            )
            .presentationDetents([.large])
        }
        .sheet(item: $singleWeekEditor) { selection in
            if let currentContent = activeContent {
                SingleWeekOverrideSheetView(
                    item: selection.item,
                    targetWeek: selection.targetWeek,
                    courses: currentContent.courses,
                    overlay: currentContent.overlay,
                    termConfig: resolvedTermConfig(for: currentContent),
                    onSave: { rule in
                        session.academicViewModel.onEvent(event: AcademicUiEventUpsertCourseOverride(rule: rule))
                    },
                    onClearWeek: { key, week in
                        session.academicViewModel.onEvent(event: AcademicUiEventClearCourseOverride(
                            targetCourseKey: key,
                            applyWeek: KotlinInt(int: week),
                            clearAllWeeks: false
                        ))
                    }
                )
                .presentationDetents([.large])
            }
        }
        .sheet(item: $styleEditor) { selection in
            if let currentContent = activeContent {
                CourseStyleOverrideSheetView(
                    item: selection.item,
                    overlay: currentContent.overlay,
                    onSave: { rule in
                        session.academicViewModel.onEvent(event: AcademicUiEventUpsertCourseOverride(rule: rule))
                    },
                    onClearWholeCourse: { key in
                        session.academicViewModel.onEvent(event: AcademicUiEventClearCourseOverride(
                            targetCourseKey: key,
                            applyWeek: nil,
                            clearAllWeeks: false
                        ))
                    }
                )
                .presentationDetents([.medium, .large])
            }
        }
        .sheet(isPresented: $showHolidaySwaps) {
            if let currentContent = activeContent {
                HolidaySwapManagerSheetView(
                    effectiveSwaps: currentContent.effectiveHolidaySwaps,
                    customSwaps: currentContent.overlay.customHolidaySwaps,
                    onSaveSwap: { rule in
                        session.academicViewModel.onEvent(event: AcademicUiEventSaveHolidaySwap(rule: rule))
                    },
                    onDeleteSwap: { dateIso in
                        session.academicViewModel.onEvent(event: AcademicUiEventDeleteHolidaySwap(dateIso: dateIso))
                    }
                )
                .presentationDetents([.large])
            }
        }
        .sheet(isPresented: $showWeekPicker) {
            let currentContent = activeContent
            let defaultTerm = AcademicTerm(
                academicYear: 2026,
                semesterCode: "3",
                displayLabel: "2026-2027 第一学期"
            )
            WeekPickerAndCalendarSheetView(
                selectedWeek: currentContent?.selectedWeek ?? 1,
                currentRealWeek: currentContent?.currentRealWeek?.int32Value,
                calendarState: currentContent?.calendarState,
                selectedTerm: currentContent?.selectedTerm ?? defaultTerm,
                onSelectWeek: { week in
                    session.academicViewModel.onEvent(event: AcademicUiEventSelectWeek(week: week))
                    weekChangeTrigger += 1
                },
                onJumpToday: {
                    session.academicViewModel.onEvent(event: AcademicUiEventJumpToToday.shared)
                    weekChangeTrigger += 1
                },
                onSelectTerm: { year, code in
                    session.academicViewModel.onEvent(event: AcademicUiEventSelectTerm(year: year, semesterCode: code))
                },
                onCalibrateCurrentWeek: { week in
                    session.academicViewModel.onEvent(event: AcademicUiEventCalibrateCurrentWeek(week: week))
                    weekChangeTrigger += 1
                },
                onSetStartMonday: { iso in
                    session.academicViewModel.onEvent(event: AcademicUiEventSetSemesterStartDate(firstMondayIso: iso))
                },
                onResetCalendar: {
                    session.academicViewModel.onEvent(event: AcademicUiEventResetCalendarCalibration.shared)
                }
            )
            .presentationDetents([.large])
        }
        .sheet(isPresented: $showGradesScopePicker) {
            if let currentContent = activeContent {
                GradesScopePickerSheetView(
                    selectedScope: currentContent.gradesState.selectedScope,
                    availableScopes: currentContent.gradesState.availableScopes,
                    onSelectScope: { scope in
                        session.academicViewModel.onEvent(event: AcademicUiEventSelectGradesScope(scope: scope))
                    }
                )
                .presentationDetents([.medium, .large])
            }
        }
        .sheet(isPresented: $showGradesControls) {
            if let currentContent = activeContent {
                let gs = currentContent.gradesState
                GradesControlSheetView(
                    attemptPolicy: gs.attemptPolicy,
                    filterPreset: gs.filterPreset,
                    sortMode: gs.sortMode,
                    onSelectAttemptPolicy: { policy in
                        session.academicViewModel.onEvent(event: AcademicUiEventSetGpaAttemptPolicy(policy: policy))
                    },
                    onSelectFilterPreset: { preset in
                        session.academicViewModel.onEvent(event: AcademicUiEventSetGradeFilterPreset(preset: preset))
                    },
                    onSelectSortMode: { mode in
                        session.academicViewModel.onEvent(event: AcademicUiEventSetGradeSortMode(mode: mode))
                    },
                    onResetAll: {
                        session.academicViewModel.onEvent(event: AcademicUiEventSetGpaAttemptPolicy(policy: .firstAttempt))
                        session.academicViewModel.onEvent(event: AcademicUiEventSetGradeFilterPreset(preset: .all))
                        session.academicViewModel.onEvent(event: AcademicUiEventSetGradeSortMode(mode: .termDesc))
                    }
                )
                .presentationDetents([.medium, .large])
            }
        }
        .sheet(isPresented: $showSettings, onDismiss: {
            if queuedHolidaySwaps {
                queuedHolidaySwaps = false
                showHolidaySwaps = true
            } else if let pending = queuedEcosystemTab {
                queuedEcosystemTab = nil
                ecosystemSheetTab = pending
            }
        }) {
            if let currentContent = activeContent {
                TimetableSettingsSheetView(
                    prefs: currentContent.displayPrefs,
                    reminderSettings: currentContent.reminderSettings,
                    scheduledAlertCount: scheduledAlertCount,
                    effectiveHolidaySwapCount: currentContent.effectiveHolidaySwaps.count,
                    friendCount: currentContent.friendTimetables.count,
                    onUpdate: { prefs in
                        session.academicViewModel.onEvent(event: AcademicUiEventUpdateDisplayPrefs(prefs: prefs))
                    },
                    onToggleExamOverlay: { enabled in
                        session.academicViewModel.onEvent(event: AcademicUiEventToggleExamOverlay(enabled: enabled))
                    },
                    onOpenHolidaySwaps: {
                        queuedHolidaySwaps = true
                        showSettings = false
                    },
                    onOpenCalendarExport: {
                        queuedEcosystemTab = .calendar
                        showSettings = false
                    },
                    onOpenShareAndCompare: {
                        queuedEcosystemTab = currentContent.friendTimetables.isEmpty ? .share : .compare
                        showSettings = false
                    },
                    onUpdateReminders: { settings in
                        session.academicViewModel.onEvent(event: AcademicUiEventUpdateReminderSettings(settings: settings))
                    }
                )
                .environment(session)
                .presentationDetents([.medium, .large])
            }
        }
        .sheet(item: $ecosystemSheetTab) { tab in
            if let currentContent = activeContent {
                AcademicEcosystemSheetView(
                    content: currentContent,
                    initialTab: tab,
                    onImportFriend: { shareCode, nicknameOverride in
                        session.academicViewModel.onEvent(event: AcademicUiEventImportFriendTimetable(
                            shareCode: shareCode,
                            nicknameOverride: nicknameOverride
                        ))
                    },
                    onRenameFriend: { id, nickname in
                        session.academicViewModel.onEvent(event: AcademicUiEventRenameFriendTimetable(
                            id: id,
                            nickname: nickname
                        ))
                    },
                    onRemoveFriend: { id in
                        session.academicViewModel.onEvent(event: AcademicUiEventRemoveFriendTimetable(id: id))
                    }
                )
                .presentationDetents([.large])
            }
        }
    }

    private var activeContent: AcademicUiStateContent? {
        guard let current = uiState, case .content(let content) = onEnum(of: current) else {
            return nil
        }
        return content
    }

    private var emptyOverlayData: TimetableOverlayStoreData {
        TimetableOverlayStoreData(
            schemaVersion: 1,
            customCourses: [],
            courseOverrides: [],
            customHolidaySwaps: []
        )
    }

    private func resolvedTermConfig(for content: AcademicUiStateContent?) -> TermCalendarConfig {
        let term = content?.selectedTerm ?? AcademicTerm(
            academicYear: 2026,
            semesterCode: "3",
            displayLabel: "2026-2027 第一学期"
        )
        if let cal = content?.calendarState {
            return TermCalendarConfig(
                termKey: UjsAcademicCalendar.shared.termKeyFor(term: term),
                firstMondayIso: cal.firstMondayIso,
                totalWeeks: cal.totalWeeks,
                source: cal.source,
                holidaySwaps: content?.effectiveHolidaySwaps ?? []
            )
        }
        return UjsAcademicCalendar.shared.defaultConfigFor(term: term)
    }
}

private struct AcademicContentListView: View {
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
    let isGradesSearchOpen: Bool
    let onToggleGradesSearch: () -> Void
    let onOpenAddCustomCourse: () -> Void
    let onOpenSettings: () -> Void
    let onOpenAuthSheet: () -> Void
    let onRefresh: () -> Void
    let onEvent: (AcademicUiEvent) -> Void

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
        let baseContent = VStack(spacing: UjsSpacing.xs) {
            if content.activeTab == .grades {
                GradesHeaderBarView(
                    gradesState: content.gradesState,
                    isSearchOpen: isGradesSearchOpen,
                    onOpenScopePicker: onOpenGradesScopePicker,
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
            segmentedTabBar

            if content.activeTab == .timetable, let summary = content.todaySummary, summary.phase != .noClassToday {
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
            if content.activeTab == .timetable && !isViewingHomeWeek {
                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.sm) {
                        Button {
                            onSelectWeek(max(1, content.selectedWeek - 1))
                        } label: {
                            Image(systemName: "chevron.left")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("上一周")
                        .ujsGlassButton(prominent: false)
                        .ujsGlassEffectID("prev", in: weekBarNamespace)
                        .disabled(content.selectedWeek <= 1)

                        Button(action: onJumpToday) {
                            Text(content.currentRealWeek != nil ? "回本周 · 第 \(homeWeek) 周" : "回第 \(homeWeek) 周")
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)
                        .ujsGlassEffectID("today", in: weekBarNamespace)

                        Button {
                            onSelectWeek(min(30, content.selectedWeek + 1))
                        } label: {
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
        }
    }

    private var headerBar: some View {
        HStack(spacing: UjsSpacing.sm) {
            Button(action: onOpenWeekPicker) {
                HStack(spacing: UjsSpacing.xs) {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        HStack(spacing: UjsSpacing.xs) {
                            Text(content.activeTab == .timetable ? "第 \(content.selectedWeek) 周" : (content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel))
                                .font(.headline)
                                .monospacedDigit()
                                .foregroundStyle(.primary)
                                .lineLimit(1)

                            if content.activeTab == .timetable, content.currentRealWeek != nil {
                                Text(isViewingHomeWeek ? "本周" : "非本周")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(isViewingHomeWeek ? Color.accentColor : UjsSemanticColors.warningTint)
                                    .padding(.horizontal, UjsSpacing.xs)
                                    .background(
                                        (isViewingHomeWeek ? Color.accentColor : UjsSemanticColors.warningTint).opacity(0.14),
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }

                            if content.isRefreshing || content.isOfflineCached {
                                Text(content.isRefreshing ? "同步中" : "本地")
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(content.isRefreshing ? Color.accentColor : .secondary)
                                    .padding(.horizontal, UjsSpacing.xs)
                                    .background(
                                        content.isRefreshing ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary,
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                        }

                        if content.activeTab == .timetable {
                            let sub = [
                                content.renderedWeek?.monthLabel ?? "",
                                content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel,
                            ].filter { !$0.isEmpty }.joined(separator: " · ")
                            Text(sub)
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }

                    Image(systemName: "chevron.down")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, UjsSpacing.md)
                .padding(.vertical, UjsSpacing.xs)
                .frame(minHeight: UjsTouchTarget.minimum)
                .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("切换周次与校准校历")

            Spacer(minLength: UjsSpacing.xs)

            if content.activeTab == .timetable {
                Button(action: onOpenAddCustomCourse) {
                    Image(systemName: "plus")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("添加自定义课程或日程")

                Button {
                    isGridView.toggle()
                } label: {
                    Image(systemName: isGridView ? "list.bullet" : "square.grid.2x2")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel(isGridView ? "切换为列表课表" : "切换为网格课表")

                Button(action: onOpenSettings) {
                    Image(systemName: "slider.horizontal.3")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("课表显示设置")
            }

            Button(action: onRefresh) {
                if content.isRefreshing {
                    ProgressView()
                        .controlSize(.small)
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                } else {
                    Image(systemName: "arrow.clockwise")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
            }
            .disabled(content.isRefreshing)
            .accessibilityLabel(content.isRefreshing ? "正在同步教务数据" : "刷新教务数据")
        }
        .padding(.horizontal, UjsSpacing.lg)
        .padding(.top, UjsSpacing.xs)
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
                    Text("当前学期开学日期为自动估算，点此 1 秒校准本周")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Text("去校准")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tint)
                }
                .padding(.horizontal, UjsSpacing.md)
                .padding(.vertical, UjsSpacing.sm)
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

        if isGridView {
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
            onOpenAuthSheet: onOpenAuthSheet,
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

private struct TimetableWeekPageView: View {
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
                    .padding(.bottom, UjsSpacing.xxxl * 2)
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
                        .foregroundStyle(header.isToday ? Color.white : .primary)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(
                            header.isToday ? Color.accentColor : Color.clear,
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
            return tones[toneIndex]
        }()
        let titleText: String = {
            if isExam { return "[考] \(primary.displayTitle)" }
            if isCancelled { return "[停] \(primary.displayTitle)" }
            if isGhost { return "[非本周] \(primary.displayTitle)" }
            if primary.isRescheduled { return "[调] \(primary.displayTitle)" }
            return primary.displayTitle
        }()
        let secondaryLine: String = {
            if isExam {
                return [primary.course.room, primary.note ?? ""].filter { !$0.isEmpty }.joined(separator: " ")
            }
            return primary.course.room
        }()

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
                        .foregroundStyle(isExam ? UjsSemanticColors.examTint : (isGhost || isCancelled ? .secondary : .primary))
                        .lineLimit(span >= 2 ? 3 : 1)
                        .multilineTextAlignment(.leading)

                    if !secondaryLine.isEmpty {
                        Text(secondaryLine)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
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
                            .foregroundStyle(
                                isExam
                                    ? UjsSemanticColors.examTint
                                    : (primary.staggerBadge != nil && !isGhost && !isCancelled ? Color.accentColor : .secondary)
                            )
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
            .opacity(isCancelled ? 0.58 : (isGhost ? 0.75 : (primary.isPassedToday ? 0.62 : 1.0)))
        }
        .buttonStyle(.plain)
        .padding(.top, topOffset)
    }
}

private struct TimetableListPaneView: View {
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
                        ? "\(item.clockSlot!.startText)–\(item.clockSlot!.endText)"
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
            .opacity(isCancelled ? 0.62 : (item.isPassedToday && !isGhost ? 0.68 : 1.0))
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
