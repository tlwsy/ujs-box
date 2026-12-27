import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct DiagnosticsSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Binding var entryEnabled: Bool

    #if DEBUG
    static let title: LocalizedStringKey = "开发者模式"
    static let symbol = "slider.horizontal.3"
    let onOpenAuthSheet: () -> Void
    #else
    static let title: LocalizedStringKey = "运行诊断"
    static let symbol = "stethoscope"
    #endif

    var body: some View {
        NavigationStack {
            Group {
                #if DEBUG
                DeveloperDiagnosticsView(
                    entryEnabled: $entryEnabled,
                    onOpenAuthSheet: onOpenAuthSheet
                )
                #else
                DiagnosticsLogsFormView(entryEnabled: $entryEnabled)
                #endif
            }
            .navigationTitle(Self.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        dismiss()
                    }
                }
            }
        }
        .onChange(of: entryEnabled) { _, enabled in
            if !enabled { dismiss() }
        }
    }
}

struct DiagnosticsLogsFormView: View {
    @Environment(UjsSession.self) private var session
    #if !DEBUG
    @Binding var entryEnabled: Bool
    #endif
    @State private var logEntries: [DiagnosticLogEntry] = []
    @State private var clipboardFeedback: String?
    @State private var selectedCrash: CrashReport?
    private var crashReporter: UjsCrashReporter { UjsCrashReporter.shared }

    var body: some View {
        Form {
            #if DEBUG
            Section("快捷联调触发") {
                DeveloperPresetRow(items: [
                    ("刷新教务", { session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared) }),
                    ("校验校内会话", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared) }),
                    ("刷新门户", { session.portalViewModel.onEvent(event: PortalUiEventRefresh.shared) }),
                    ("刷新公交", { session.busViewModel.onEvent(event: BusUiEventRefresh.shared) }),
                ])
            }
            #else
            Section {
                Toggle("显示诊断入口", isOn: $entryEnabled)
            } footer: {
                Text("关闭后，长按「课表」或「服务」页左上角的账号图标 2 秒，可重新打开诊断入口。")
            }
            #endif

            Section("校园会话诊断") {
                CampusSessionDiagnosticsView()
                #if !DEBUG
                Button("校验校内会话") {
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                #endif
            }

            Section {
                if crashReporter.reports.isEmpty {
                    Text("暂无崩溃记录。发生异常退出后，下次启动会自动保存脱敏报告并显示在这里。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(crashReporter.reports, id: \.id) { report in
                        Button {
                            crashReporter.acknowledge(report)
                            selectedCrash = report
                        } label: {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                HStack(spacing: UjsSpacing.sm) {
                                    Text(report.title)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(UjsSemanticColors.dangerTint)
                                    Spacer()
                                    Text(report.source)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Text(CrashReportDetailSheetView.formatTimestamp(report.timestampEpochMillis))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                                if !report.summary.isEmpty {
                                    Text(report.summary)
                                        .font(.caption)
                                        .foregroundStyle(.primary)
                                        .lineLimit(2)
                                }
                            }
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                    }

                    Button(role: .destructive) {
                        crashReporter.clearAll()
                    } label: {
                        Text("清空崩溃记录")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                }
            } header: {
                Text("崩溃记录 (\(crashReporter.reports.count))")
                    .monospacedDigit()
            } footer: {
                Text("仅保存在本机并自动脱敏，点击可复制、分享或提交 GitHub Issue。")
            }

            Section {
                HStack(spacing: UjsSpacing.sm) {
                    Button {
                        let exported = session.container.diagnosticLogStore.exportText()
                        if exported.isEmpty {
                            clipboardFeedback = "当前暂无可复制日志"
                        } else {
                            UIPasteboard.general.string = exported
                            clipboardFeedback = "已复制 \(logEntries.count) 条脱敏运行日志"
                        }
                    } label: {
                        Text("复制全部 (\(logEntries.count))")
                            .monospacedDigit()
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)

                    Button(role: .destructive) {
                        session.container.diagnosticLogStore.clear()
                        clipboardFeedback = "已清空内存诊断日志"
                    } label: {
                        Text("清空日志")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                }

                if let clipboardFeedback {
                    Text(clipboardFeedback)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            } footer: {
                Text("仅复制脱敏运行日志，不包含上方的校园会话诊断。")
            }

            Section("脱敏运行日志") {
                if logEntries.isEmpty {
                    Text("暂无运行日志。校验校内会话或使用校园服务后，脱敏日志会显示在这里。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(logEntries.reversed(), id: \.id) { entry in
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            HStack {
                                Text("[\(entry.level.name)] \(entry.tag)")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(logLevelColor(entry.level))
                                Spacer()
                                Text(Self.formatLogTimestamp(entry.timestampEpochMillis))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            Text(entry.message)
                                .font(.caption.monospaced())
                                .foregroundStyle(.primary)
                                .textSelection(.enabled)
                        }
                        .padding(.vertical, UjsSpacing.xs)
                    }
                }
            }
        }
        .task {
            for await entries in session.container.diagnosticLogStore.entries {
                guard !Task.isCancelled else { return }
                logEntries = entries
            }
        }
        .sheet(item: Binding(
            get: { selectedCrash.map(CrashReportSheetItem.init) },
            set: { if $0 == nil { selectedCrash = nil } }
        )) { item in
            CrashReportDetailSheetView(report: item.report)
        }
    }

    private func logLevelColor(_ level: DiagnosticLogLevel) -> Color {
        if level == .error {
            return UjsSemanticColors.dangerTint
        } else if level == .warn {
            return UjsSemanticColors.warningTint
        }
        return Color.accentColor
    }

    private static func formatLogTimestamp(_ epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(epochMillis) / 1000.0)
        let components = Calendar.current.dateComponents([.hour, .minute, .second], from: date)
        return String(
            format: "%02d:%02d:%02d",
            components.hour ?? 0,
            components.minute ?? 0,
            components.second ?? 0
        )
    }
}

private struct CampusSessionDiagnosticsView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    @State private var uiState: CampusSessionDiagnosticsUiState = CampusSessionDiagnosticsUiStateLoading.shared

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            switch onEnum(of: uiState) {
            case .loading:
                Text("正在读取本地诊断记录…")
                    .foregroundStyle(.secondary)
            case .empty:
                Label("暂无校园会话记录", systemImage: "person.crop.circle")
                    .foregroundStyle(.secondary)
            case .error:
                Text("无法读取本地诊断记录，请稍后重新打开面板。")
                    .foregroundStyle(UjsSemanticColors.dangerTint)
            case .content(let content):
                LabeledContent("会话状态", value: content.statusText)
                LabeledContent("最近统一认证成功", value: Self.formatTimestamp(content.lastVerifiedAtMillis))
                LabeledContent("上次服务端更新认证 Cookie", value: Self.formatTimestamp(content.lastCookieUpdateAtMillis))
                LabeledContent("本地凭据剩余时间", value: content.localLifetimeText)
                LabeledContent("最近失败", value: content.lastFailureText.isEmpty ? "无记录" : content.lastFailureText)
                if !content.lastFailureText.isEmpty || content.lastFailureAtMillis != 0 {
                    LabeledContent("失败时间", value: Self.formatTimestamp(content.lastFailureAtMillis))
                }
                Text("Cookie 更新时间不含本地导入。本地凭据剩余时间不代表服务端有效期。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .font(.footnote)
        .monospacedDigit()
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            for await next in session.campusAuthViewModel.sessionDiagnostics {
                guard !Task.isCancelled else { return }
                uiState = next
            }
        }
    }

    private static func formatTimestamp(_ epochMillis: Int64) -> String {
        guard epochMillis != 0 else { return "无记录" }
        let date = Date(timeIntervalSince1970: Double(epochMillis) / 1000.0)
        return date.formatted(date: .numeric, time: .standard)
    }
}
