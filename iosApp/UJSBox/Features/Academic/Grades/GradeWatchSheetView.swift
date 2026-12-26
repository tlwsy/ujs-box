import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct GradeWatchSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var requestingPermission = false
    @State private var permissionIssue: AcademicNotifications.Issue?
    @State private var notificationsDenied = false

    let watchState: GradeWatchUiState
    let isRefreshing: Bool
    let onUpdateSettings: (GradeWatchSettings) -> Void
    let onCheckNow: () -> Void
    let onOpenAuthSheet: () -> Void

    private var settings: GradeWatchSettings { watchState.settings }
    private var status: GradeWatchStatus { watchState.status }

    private func makeSettings(
        enabled: Bool? = nil,
        cadence: GradeWatchCadence? = nil,
        showScoreInNotification: Bool? = nil,
        quietHoursEnabled: Bool? = nil
    ) -> GradeWatchSettings {
        GradeWatchSettings(
            enabled: enabled ?? settings.enabled,
            cadence: cadence ?? settings.cadence,
            showScoreInNotification: showScoreInNotification ?? settings.showScoreInNotification,
            quietHoursEnabled: quietHoursEnabled ?? settings.quietHoursEnabled
        )
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("开启出分自动提醒", isOn: Binding(
                        get: { settings.enabled },
                        set: { enabled in
                            applyUpdate(makeSettings(enabled: enabled))
                        }
                    ))
                    .disabled(requestingPermission)
                    .frame(minHeight: UjsTouchTarget.minimum)
                } header: {
                    Text("本地出分检测")
                } footer: {
                    Text("仅在本机使用你的教务会话定期比对新成绩，不上传账号密码；首次开启会自动以当前成绩建立本地基线，不会对历史成绩重复刷屏。")
                }

                if settings.enabled || status.phase == .sessionExpired {
                    Section("当前监控状态") {
                        LabeledContent("状态") {
                            Text(phaseTitle)
                                .foregroundStyle(phaseColor)
                                .fontWeight(.semibold)
                        }

                        LabeledContent("生效频率") {
                            Text(formatInterval(Int(watchState.recommendedIntervalMinutes)))
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }

                        if let lastChecked = formatGradesSyncTimestamp(status.lastCheckedAtEpochMillis?.int64Value) {
                            LabeledContent("上次检测") {
                                Text(lastChecked)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }

                        if let nextCheck = formatGradesSyncTimestamp(status.nextRecommendedCheckAtEpochMillis?.int64Value),
                           status.phase == .active {
                            LabeledContent("预计下次") {
                                Text(nextCheck)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }

                        Text(phaseDescription)
                            .font(.footnote)
                            .foregroundStyle(.secondary)

                        if status.phase == .sessionExpired {
                            Button {
                                dismiss()
                                onOpenAuthSheet()
                            } label: {
                                Label("去重新登录统一身份认证", systemImage: "person.badge.key")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: true)
                        } else if settings.enabled {
                            Button {
                                onCheckNow()
                            } label: {
                                Label(isRefreshing ? "正在检测…" : "立即检测一次", systemImage: "arrow.clockwise")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .disabled(isRefreshing)
                            .ujsGlassButton(prominent: false)
                        }
                    }
                }

                if settings.enabled {
                    Section {
                        Picker("检测频率", selection: Binding(
                            get: { settings.cadence },
                            set: { onUpdateSettings(makeSettings(cadence: $0)) }
                        )) {
                            Text("智能（推荐）").tag(GradeWatchCadence.smart)
                            Text("30 分钟").tag(GradeWatchCadence.minutes30)
                            Text("1 小时").tag(GradeWatchCadence.hours1)
                            Text("3 小时").tag(GradeWatchCadence.hours3)
                            Text("6 小时").tag(GradeWatchCadence.hours6)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)

                        Toggle("通知中显示具体分数", isOn: Binding(
                            get: { settings.showScoreInNotification },
                            set: { onUpdateSettings(makeSettings(showScoreInNotification: $0)) }
                        ))
                        .frame(minHeight: UjsTouchTarget.minimum)

                        Toggle("夜间免打扰（23:00–07:00）", isOn: Binding(
                            get: { settings.quietHoursEnabled },
                            set: { onUpdateSettings(makeSettings(quietHoursEnabled: $0)) }
                        ))
                        .frame(minHeight: UjsTouchTarget.minimum)
                    } header: {
                        Text("频率与隐私")
                    } footer: {
                        Text("智能模式在考试周与出分高峰每 1 小时检测、平时每 6 小时检测，避免给教务系统造成压力。默认不在锁屏通知展示分数以保护隐私；iOS 后台刷新由系统按电量与使用习惯动态调度。")
                    }

                    if notificationsDenied || permissionIssue != nil {
                        Section("通知权限") {
                            HStack(spacing: UjsSpacing.sm) {
                                Image(systemName: "bell.slash")
                                    .foregroundStyle(UjsSemanticColors.warningTint)
                                    .accessibilityHidden(true)
                                Text("系统通知未开启，后台出分提醒无法送达。")
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                                Spacer(minLength: 0)
                                Button("去设置") {
                                    if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                                        openURL(url)
                                    }
                                }
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                        }
                    }
                }
            }
            .navigationTitle("出分提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .task {
                let authorized = await AcademicNotifications.isAuthorized()
                notificationsDenied = settings.enabled && !authorized
            }
        }
    }

    private var phaseTitle: String {
        switch status.phase {
        case .disabled:
            return "已关闭"
        case .active:
            return status.isPeakSeason ? "监控中 · 考试周" : "监控中"
        case .sessionExpired:
            return "登录已失效 · 已暂停"
        case .evaluationBlocked:
            return "待评教 · 保留基线"
        case .vpnConflict:
            return "网络 / VPN 冲突"
        case .error:
            return "上次检测异常"
        }
    }

    private var phaseColor: Color {
        switch status.phase {
        case .sessionExpired:
            return UjsSemanticColors.dangerTint
        case .evaluationBlocked, .vpnConflict, .error:
            return UjsSemanticColors.warningTint
        case .active:
            return Color.accentColor
        case .disabled:
            return .secondary
        }
    }

    private var phaseDescription: String {
        switch status.phase {
        case .sessionExpired:
            return "教务登录已失效，后台已停止检测，不会误报“暂无新成绩”。重新登录后自动恢复监控。"
        case .evaluationBlocked:
            return "教务系统提示存在未完成的教学质量评价，已保留本地基线，评教完成后自动恢复比对。"
        case .vpnConflict:
            return "上次检测遇到校园网或 VPN 冲突，本地基线不受影响，稍后将按计划重试。"
        case .error:
            if let message = status.lastErrorMessage, !message.isEmpty {
                return message
            }
            return "上次检测暂未成功，本地基线不受影响，稍后自动重试。"
        case .active:
            return status.baselineInitialized
                ? "本地基线已就绪，只对新发布或更新的成绩推送一次提醒。"
                : "待首次同步完成后自动建立本地基线。"
        case .disabled:
            return "开启后将在后台克制检测新发布成绩。"
        }
    }

    private func formatInterval(_ minutes: Int) -> String {
        if minutes < 60 { return "每 \(minutes) 分钟" }
        if minutes % 60 == 0 { return "每 \(minutes / 60) 小时" }
        return "每 \(minutes) 分钟"
    }

    private func applyUpdate(_ next: GradeWatchSettings) {
        permissionIssue = nil
        let turningOn = next.enabled && !settings.enabled
        guard turningOn else {
            onUpdateSettings(next)
            return
        }
        requestingPermission = true
        Task {
            let issue = await AcademicNotifications.requestPermission()
            requestingPermission = false
            permissionIssue = issue
            notificationsDenied = issue == .denied
            onUpdateSettings(next)
        }
    }
}
