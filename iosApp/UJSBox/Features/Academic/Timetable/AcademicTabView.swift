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
    @State private var showGradeWatchSheet = false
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
                        onOpenGradeWatch: { showGradeWatchSheet = true },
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
                        onOpenEvaluationPortal: {
                            session.portalViewModel.onEvent(event: PortalUiEventOpenService(serviceId: "jwxt"))
                        },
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
            AcademicOverlappingCoursesSheetView(items: slot.items) { chosen in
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
                AcademicSingleWeekOverrideSheetView(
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
        .sheet(isPresented: $showGradeWatchSheet) {
            if let currentContent = activeContent {
                let gs = currentContent.gradesState
                GradeWatchSheetView(
                    watchState: gs.gradeWatch,
                    isRefreshing: gs.isRefreshing || gs.isLoading,
                    onUpdateSettings: { settings in
                        session.academicViewModel.onEvent(event: AcademicUiEventUpdateGradeWatchSettings(settings: settings))
                    },
                    onCheckNow: {
                        session.academicViewModel.onEvent(event: AcademicUiEventCheckGradeWatchNow.shared)
                    },
                    onOpenAuthSheet: onOpenAuthSheet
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
