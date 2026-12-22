import SwiftUI
@preconcurrency import UJSBoxShared

struct TimetableSettingsSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session
    @AppStorage("ujs_academic_auto_live_activity") private var autoSyncLiveActivity = false
    @State private var requestingPermission = false
    @State private var permissionIssue: AcademicNotifications.Issue?

    let prefs: TimetableDisplayPrefs
    let reminderSettings: CourseReminderSettings
    let scheduledAlertCount: Int?
    let effectiveHolidaySwapCount: Int
    let friendCount: Int
    let onUpdate: (TimetableDisplayPrefs) -> Void
    let onToggleExamOverlay: (Bool) -> Void
    let onOpenHolidaySwaps: () -> Void
    let onOpenCalendarExport: () -> Void
    let onOpenShareAndCompare: () -> Void
    let onUpdateReminders: (CourseReminderSettings) -> Void

    private func makePrefs(
        showNonCurrentWeekCourses: Bool? = nil,
        gridDensity: TimetableGridDensity? = nil,
        weekendDisplayMode: WeekendDisplayMode? = nil,
        eveningDisplayMode: EveningDisplayMode? = nil,
        showClockTimeOnGrid: Bool? = nil,
        showExamOverlay: Bool? = nil,
        hideCancelledCourses: Bool? = nil
    ) -> TimetableDisplayPrefs {
        TimetableDisplayPrefs(
            showNonCurrentWeekCourses: showNonCurrentWeekCourses ?? prefs.showNonCurrentWeekCourses,
            gridDensity: gridDensity ?? prefs.gridDensity,
            weekendDisplayMode: weekendDisplayMode ?? prefs.weekendDisplayMode,
            eveningDisplayMode: eveningDisplayMode ?? prefs.eveningDisplayMode,
            showClockTimeOnGrid: showClockTimeOnGrid ?? prefs.showClockTimeOnGrid,
            showExamOverlay: showExamOverlay ?? prefs.showExamOverlay,
            hideCancelledCourses: hideCancelledCourses ?? prefs.hideCancelledCourses
        )
    }

    var body: some View {
        let remindersActive = reminderSettings.enabled || reminderSettings.eveningDigestEnabled
        let effectiveIssue = permissionIssue ?? session.academicNotifications.issue
        let containerStatus = TimetableWidgetBridge.containerStatus()

        NavigationStack {
            Form {
                Section {
                    Toggle("显示非本周课程（幽灵态）", isOn: Binding(
                        get: { prefs.showNonCurrentWeekCourses },
                        set: { onUpdate(makePrefs(showNonCurrentWeekCourses: $0)) }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)

                    Toggle("格子内显示江大精准开课时间", isOn: Binding(
                        get: { prefs.showClockTimeOnGrid },
                        set: { onUpdate(makePrefs(showClockTimeOnGrid: $0)) }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)

                    Toggle("叠加显示考试周日程", isOn: Binding(
                        get: { prefs.showExamOverlay },
                        set: { onToggleExamOverlay($0) }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)

                    Toggle("隐藏已标记停课的课程", isOn: Binding(
                        get: { prefs.hideCancelledCourses },
                        set: { onUpdate(makePrefs(hideCancelledCourses: $0)) }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)

                    Button {
                        onOpenHolidaySwaps()
                    } label: {
                        LabeledContent("法定节假日与调休管理") {
                            Text(effectiveHolidaySwapCount > 0 ? "\(effectiveHolidaySwapCount) 条" : "配置")
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("内容展示与调休")
                } footer: {
                    Text("开启非本周课程将以低饱和虚线框标出其他周次；考试周日程将自动投影到课表、小组件与提醒。")
                }

                Section {
                    Button {
                        onOpenCalendarExport()
                    } label: {
                        LabeledContent("系统日历同步与 .ics 导出") {
                            Image(systemName: "calendar")
                                .foregroundStyle(.secondary)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    Button {
                        onOpenShareAndCompare()
                    } label: {
                        LabeledContent("课表分享与共同空课对比") {
                            Text(friendCount > 0 ? "\(friendCount) 位好友" : "配置")
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("日历导出与空课分享")
                } footer: {
                    Text("支持精确展开夏冬令时与错峰时间至 Apple 日历，或生成仅忙闲脱敏口令与好友一键查空课。")
                }

                Section("布局密度") {
                    Picker("网格行高", selection: Binding(
                        get: { prefs.gridDensity },
                        set: { onUpdate(makePrefs(gridDensity: $0)) }
                    )) {
                        Text("紧凑").tag(TimetableGridDensity.compact)
                        Text("标准").tag(TimetableGridDensity.standard)
                        Text("舒适").tag(TimetableGridDensity.comfortable)
                    }
                    .pickerStyle(.segmented)

                    Picker("周末列", selection: Binding(
                        get: { prefs.weekendDisplayMode },
                        set: { onUpdate(makePrefs(weekendDisplayMode: $0)) }
                    )) {
                        Text("智能").tag(WeekendDisplayMode.auto)
                        Text("始终").tag(WeekendDisplayMode.alwaysShow)
                        Text("无课隐藏").tag(WeekendDisplayMode.hideEmpty)
                    }
                    .pickerStyle(.segmented)

                    Picker("晚间节次（9–11节）", selection: Binding(
                        get: { prefs.eveningDisplayMode },
                        set: { onUpdate(makePrefs(eveningDisplayMode: $0)) }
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
