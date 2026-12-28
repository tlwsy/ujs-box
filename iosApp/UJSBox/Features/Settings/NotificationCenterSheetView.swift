import SwiftUI
import UIKit
import UserNotifications
@preconcurrency import UJSBoxShared

struct SettingsNotificationCenterSheetView: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    let uxPrefs: AppUxPreferencesState

    @State private var authorizationStatus: UNAuthorizationStatus = .authorized

    private var academicContent: AcademicUiStateContent? {
        guard let state = dashboard.academic, case .content(let content) = onEnum(of: state) else { return nil }
        return content
    }

    private var cardContent: CardUiStateContent? {
        guard let state = dashboard.cardState, case .content(let content) = onEnum(of: state) else { return nil }
        return content
    }

    private var activeLaundryCount: Int {
        guard let state = dashboard.laundry, case .content(let content) = onEnum(of: state) else { return 0 }
        return content.devices.filter { $0.reminder != nil }.count
    }

    var body: some View {
        NavigationStack {
            List {
                if authorizationStatus == .denied {
                    Section {
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            Label("系统通知已关闭", systemImage: "bell.slash")
                                .font(.headline)
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                            Text("开启系统通知权限后，课前、出分、洗衣和取件提醒才能正常送达。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            if let url = URL(string: UIApplication.openSettingsURLString) {
                                Button("前往系统设置") { openURL(url) }
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                        }
                    }
                }

                Section {
                    Toggle(isOn: Binding(
                        get: { uxPrefs.dndEnabled },
                        set: { session.appUxPreferencesViewModel.setDndEnabled(enabled: $0) }
                    )) {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("免打扰时段")
                            Text(uxPrefs.dndEnabled
                                 ? "每日 \(formatHour(uxPrefs.dndStartHour))–\(formatHour(uxPrefs.dndEndHour)) 静默后台出分等非紧急通知"
                                 : "未开启，全天正常提醒")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)

                    if uxPrefs.dndEnabled {
                        let presets: [SettingsDndPreset] = [
                            SettingsDndPreset(start: 22, end: 7),
                            SettingsDndPreset(start: 23, end: 7),
                            SettingsDndPreset(start: 0, end: 7),
                            SettingsDndPreset(start: 23, end: 8),
                        ]
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: UjsSpacing.sm) {
                                ForEach(presets) { preset in
                                    let selected = uxPrefs.dndStartHour == preset.start && uxPrefs.dndEndHour == preset.end
                                    Button {
                                        session.appUxPreferencesViewModel.setDndWindow(startHour: preset.start, endHour: preset.end)
                                    } label: {
                                        Text("\(formatHour(preset.start))–\(formatHour(preset.end))")
                                            .font(.footnote)
                                            .monospacedDigit()
                                            .frame(minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .tint(selected ? .accentColor : .secondary)
                                    .buttonBorderShape(.capsule)
                                }
                            }
                        }
                    }
                } header: {
                    Text("免打扰")
                }

                Section("提醒矩阵") {
                    if let content = academicContent {
                        Toggle(isOn: Binding(
                            get: { content.reminderSettings.enabled || content.reminderSettings.eveningDigestEnabled },
                            set: { enabled in
                                if enabled { requestNotificationPermissionIfNeeded() }
                                let r = content.reminderSettings
                                session.academicViewModel.onEvent(event: AcademicUiEventUpdateReminderSettings(
                                    settings: CourseReminderSettings(
                                        enabled: enabled,
                                        leadMinutes: r.leadMinutes,
                                        onlyFirstClassOfDay: r.onlyFirstClassOfDay,
                                        eveningDigestEnabled: enabled ? r.eveningDigestEnabled : false,
                                        eveningDigestHour: r.eveningDigestHour
                                    )
                                ))
                            }
                        )) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text("课前与晚间课表提醒")
                                Text(timetableDetail(content.reminderSettings))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)

                        Toggle(isOn: Binding(
                            get: { content.gradesState.gradeWatch.settings.enabled },
                            set: { enabled in
                                if enabled { requestNotificationPermissionIfNeeded() }
                                let s = content.gradesState.gradeWatch.settings
                                session.academicViewModel.onEvent(event: AcademicUiEventUpdateGradeWatchSettings(
                                    settings: GradeWatchSettings(
                                        enabled: enabled,
                                        cadence: s.cadence,
                                        showScoreInNotification: s.showScoreInNotification,
                                        quietHoursEnabled: s.quietHoursEnabled
                                    )
                                ))
                            }
                        )) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text("出分提醒")
                                Text(gradeWatchDetail(content.gradesState.gradeWatch))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    } else {
                        jumpRow(title: "课表与出分提醒", detail: "登录校内账号后配置") {
                            dismiss()
                            session.open(.academic)
                        }
                    }

                    if let content = cardContent {
                        Toggle(isOn: Binding(
                            get: { content.alertsEnabled || content.electricity.alertsEnabled },
                            set: { enabled in
                                session.cardViewModel.onEvent(event: CardUiEventSetBalanceAlert(
                                    enabled: enabled,
                                    thresholdFen: content.lowBalanceThresholdFen
                                ))
                                session.cardViewModel.onEvent(event: CardUiEventSetElectricityAlert(
                                    enabled: enabled,
                                    thresholdKwh: content.electricity.lowElectricityThresholdKwh
                                ))
                            }
                        )) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text("校园卡低余额 / 宿舍低电量预警")
                                Text(cardAlertDetail(content))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    } else {
                        jumpRow(title: "校园卡低余额 / 宿舍低电量预警", detail: "授权校园一卡通后配置") {
                            dismiss()
                            session.open(.services, route: .card)
                        }
                    }

                    jumpRow(
                        title: "胖乖洗衣结束提醒",
                        detail: activeLaundryCount > 0 ? "\(activeLaundryCount) 台设备正在计时" : "在洗衣页按设备开启"
                    ) {
                        dismiss()
                        session.open(.services, route: .laundry)
                    }

                    jumpRow(title: "驿站滞留与取件提醒", detail: parcelDetail) {
                        dismiss()
                        session.open(.services, route: .parcel)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("通知与提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .task {
                await refreshAuthorizationStatus()
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active {
                    Task { await refreshAuthorizationStatus() }
                }
            }
        }
    }

    private func refreshAuthorizationStatus() async {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        authorizationStatus = settings.authorizationStatus
    }

    private func requestNotificationPermissionIfNeeded() {
        guard authorizationStatus == .notDetermined else { return }
        Task {
            _ = await AcademicNotifications.requestPermission()
            await refreshAuthorizationStatus()
        }
    }

    private func jumpRow(title: String, detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(title).foregroundStyle(.primary)
                    Text(detail).font(.caption).monospacedDigit().foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "chevron.forward").font(.caption).foregroundStyle(.secondary)
            }
            .frame(minHeight: UjsTouchTarget.minimum)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func timetableDetail(_ r: CourseReminderSettings) -> String {
        if r.enabled && r.eveningDigestEnabled { return "课前 \(r.leadMinutes) 分钟 + 晚间预告" }
        if r.enabled { return "课前 \(r.leadMinutes) 分钟" }
        if r.eveningDigestEnabled { return "仅晚间明日预告" }
        return "已关闭"
    }

    private func gradeWatchDetail(_ watch: GradeWatchUiState) -> String {
        guard watch.settings.enabled else { return "已关闭" }
        switch watch.status.phase {
        case .sessionExpired: return "已暂停 · 需重新登录"
        case .evaluationBlocked: return "已暂停 · 需先完成评教"
        case .vpnConflict: return "已暂停 · 检查校园网或 VPN"
        case .error: return "上次检查失败"
        case .active: return "已开启 · 每 \(watch.recommendedIntervalMinutes) 分钟检查"
        case .disabled: return "已开启"
        }
    }

    private func cardAlertDetail(_ content: CardUiStateContent) -> String {
        let balanceOn = content.alertsEnabled
        let elecOn = content.electricity.alertsEnabled
        if balanceOn && elecOn { return "余额与电费预警均已开启" }
        if balanceOn { return "仅低余额预警" }
        if elecOn { return "仅低电量预警" }
        return "已关闭"
    }

    private var parcelDetail: String {
        if let parcel = dashboard.parcel {
            if parcel.overdueCount > 0 { return "\(parcel.overdueCount) 件包裹滞留预警" }
            if parcel.pendingCount > 0 { return "\(parcel.pendingCount) 件待取" }
        }
        return "在驿站页配置滞留提醒"
    }

    private func formatHour(_ hour: Int32) -> String {
        let clamped = max(0, min(23, Int(hour)))
        return String(format: "%02d:00", clamped)
    }
}

private struct SettingsDndPreset: Identifiable, Sendable {
    let start: Int32
    let end: Int32
    var id: String { "\(start)-\(end)" }
}
