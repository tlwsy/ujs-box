import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

enum AcademicEcosystemTab: String, Identifiable, CaseIterable, Hashable {
    case calendar
    case share
    case compare

    var id: String { rawValue }

    var label: String {
        switch self {
        case .calendar: return "日历同步"
        case .share: return "分享课表"
        case .compare: return "共同空课"
        }
    }
}


let academicMaxSavedFriendsCount = 4


struct AcademicEcosystemSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let content: AcademicUiStateContent
    let initialTab: AcademicEcosystemTab
    let onImportFriend: (String, String?) -> Void
    let onRenameFriend: (String, String) -> Void
    let onRemoveFriend: (String) -> Void

    @State private var activeTab: AcademicEcosystemTab

    init(
        content: AcademicUiStateContent,
        initialTab: AcademicEcosystemTab,
        onImportFriend: @escaping (String, String?) -> Void,
        onRenameFriend: @escaping (String, String) -> Void,
        onRemoveFriend: @escaping (String) -> Void
    ) {
        self.content = content
        self.initialTab = initialTab
        self.onImportFriend = onImportFriend
        self.onRenameFriend = onRenameFriend
        self.onRemoveFriend = onRemoveFriend
        self._activeTab = State(initialValue: initialTab)
    }

    private var resolvedTermConfig: TermCalendarConfig? {
        guard let cal = content.calendarState else { return nil }
        return TermCalendarConfig(
            termKey: UjsAcademicCalendar.shared.termKeyFor(term: content.selectedTerm),
            firstMondayIso: cal.firstMondayIso,
            totalWeeks: cal.totalWeeks,
            source: cal.source,
            holidaySwaps: content.effectiveHolidaySwaps
        )
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("功能切换", selection: $activeTab) {
                    ForEach(AcademicEcosystemTab.allCases) { tab in
                        Text(tab.label).tag(tab)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)

                if let termConfig = resolvedTermConfig {
                    switch activeTab {
                    case .calendar:
                        AcademicCalendarExportPaneView(
                            content: content,
                            termConfig: termConfig
                        )
                    case .share:
                        AcademicShareCodePaneView(
                            content: content,
                            termConfig: termConfig
                        )
                    case .compare:
                        AcademicFreeSlotComparePaneView(
                            content: content,
                            termConfig: termConfig,
                            onImportFriend: onImportFriend,
                            onRenameFriend: onRenameFriend,
                            onRemoveFriend: onRemoveFriend
                        )
                    }
                } else {
                    ContentUnavailableView(
                        "校历尚未就绪",
                        systemImage: "calendar",
                        description: Text("请先刷新教务数据或校准本学期开学日期，再导出日历或分享空课。")
                    )
                }
            }
            .navigationTitle("日历同步与空课分享")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
        }
    }
}

private struct AcademicCalendarExportPaneView: View {
    let content: AcademicUiStateContent
    let termConfig: TermCalendarConfig

    @State private var includeExams = true
    @State private var reminderMinutes = 15
    @State private var exportResult: CalendarExportResult?
    @State private var icsFileURL: URL?
    @State private var isWorking = false
    @State private var feedbackMessage: String?
    @State private var feedbackIsError = false
    @State private var showSyncConfirm = false
    @State private var showClearConfirm = false
    @State private var syncMeta = AcademicCalendarBridge.readSyncMetadata()

    private var exportTaskKey: String {
        "\(content.selectedTerm.academicYear)-\(content.selectedTerm.semesterCode)-\(content.courses.count)-\(content.overlay.customCourses.count)-\(content.overlay.courseOverrides.count)-\(content.effectiveHolidaySwaps.count)-\(content.exams.count)-\(includeExams)-\(reminderMinutes)"
    }

    var body: some View {
        let readyEventsCount = exportResult?.events.count ?? 0
        let reminderLabel = reminderMinutes > 0 ? "提前 \(reminderMinutes) 分钟提醒" : "不设置提醒"

        Form {
            Section {
                LabeledContent("当前学期") {
                    Text(content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel)
                        .monospacedDigit()
                }
                LabeledContent("展开日程数") {
                    Text(exportResult == nil ? "计算中..." : "共 \(readyEventsCount) 条")
                        .monospacedDigit()
                        .foregroundStyle(.tint)
                }
                if syncMeta.hasDedicatedCalendar && syncMeta.lastSyncedCount > 0 {
                    LabeledContent("上次写入") {
                        Text("\(syncMeta.lastSyncedTerm ?? "已同步") · \(syncMeta.lastSyncedCount) 条")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }
            } header: {
                Text("全学期精确展开")
            } footer: {
                Text("按江大错峰作息、4 月 / 10 月夏冬令时切换、调休规则与单周调课逐日展开，杜绝重复日程错位。")
            }

            Section("导出设置") {
                Toggle("导出时包含考试周日程", isOn: $includeExams)
                    .frame(minHeight: UjsTouchTarget.minimum)

                Picker("日历提前提醒", selection: $reminderMinutes) {
                    Text("无提醒").tag(0)
                    Text("10分").tag(10)
                    Text("15分").tag(15)
                    Text("30分").tag(30)
                }
                .pickerStyle(.segmented)
            }

            if let feedbackMessage {
                Section {
                    Text(feedbackMessage)
                        .font(.footnote)
                        .foregroundStyle(feedbackIsError ? UjsSemanticColors.dangerTint : UjsSemanticColors.successTint)
                }
            }

            Section {
                if let icsFileURL, readyEventsCount > 0 {
                    ShareLink(
                        item: icsFileURL,
                        subject: Text("UJS Box 课表 · \(content.termLabel)")
                    ) {
                        Label("导出 .ics 日历文件（无需日历权限）", systemImage: "square.and.arrow.up")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(isWorking)
                } else {
                    Text(exportResult == nil ? "正在生成 .ics 文件..." : "当前学期没有可导出的有效日程。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Button {
                    showSyncConfirm = true
                } label: {
                    HStack {
                        Label("一键写入 Apple 日历「UJS Box 课表」", systemImage: "calendar")
                        Spacer()
                        if isWorking {
                            ProgressView()
                        }
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .disabled(readyEventsCount == 0 || isWorking)

                Button(role: .destructive) {
                    showClearConfirm = true
                } label: {
                    Label("一键清除已同步的「UJS Box 课表」", systemImage: "trash")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .disabled(isWorking)
            } header: {
                Text("导出与同步操作")
            } footer: {
                Text("隐私提示：导出的日历仅含课名、教室、时间与备注，不含学号、教师、成绩或凭据。若启用 iCloud 日历，写入的独立日历将随你的 Apple 账号同步。")
            }
        }
        .task(id: exportTaskKey) {
            await Task.yield()
            let reminderArg: KotlinInt? = reminderMinutes > 0 ? KotlinInt(int: Int32(reminderMinutes)) : nil
            let options = CalendarExportOptions(includeExams: includeExams, reminderMinutes: reminderArg)
            let generated = IcsCalendarExporter.shared.exportTerm(
                term: content.selectedTerm,
                termLabel: content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel,
                courses: content.courses,
                termConfig: termConfig,
                overlay: content.overlay,
                exams: content.exams,
                options: options,
                generatedAtEpochSeconds: Int64(Date().timeIntervalSince1970)
            )
            exportResult = generated
            icsFileURL = AcademicCalendarBridge.writeTemporaryIcsFile(result: generated)
        }
        .alert("确认同步至 Apple 日历", isPresented: $showSyncConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认写入") {
                guard let ready = exportResult else { return }
                Task { @MainActor in
                    isWorking = true
                    feedbackMessage = nil
                    let outcome = await AcademicCalendarBridge.syncToDedicatedCalendar(result: ready)
                    isWorking = false
                    syncMeta = AcademicCalendarBridge.readSyncMetadata()
                    switch outcome {
                    case .success(let synced, let failed, let calName):
                        feedbackIsError = failed > 0
                        feedbackMessage = failed == 0
                            ? "已将 \(synced) 条日程同步至独立日历「\(calName)」。"
                            : "已同步 \(synced) 条日程，另有 \(failed) 条写入失败。"
                    case .permissionDenied:
                        feedbackIsError = true
                        feedbackMessage = "未授予日历访问权限；你仍可直接导出 .ics 文件（无需日历权限），或前往系统设置开启权限。"
                    case .emptySchedule:
                        feedbackIsError = true
                        feedbackMessage = "当前学期没有可同步的有效课程或考试。"
                    case .failure(let message):
                        feedbackIsError = true
                        feedbackMessage = message
                    }
                }
            }
        } message: {
            Text("将在 Apple 日历创建或复用独立日历「UJS Box 课表」，清理其中旧日程后写入 \(readyEventsCount) 条日程（\(reminderLabel)），绝不修改你的其他个人日历。")
        }
        .alert("清除已同步的课表日历", isPresented: $showClearConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认清除", role: .destructive) {
                Task { @MainActor in
                    isWorking = true
                    feedbackMessage = nil
                    let outcome = await AcademicCalendarBridge.clearDedicatedCalendar()
                    isWorking = false
                    syncMeta = AcademicCalendarBridge.readSyncMetadata()
                    switch outcome {
                    case .success:
                        feedbackIsError = false
                        feedbackMessage = "已移除独立日历「UJS Box 课表」，你的个人主日历未受任何影响。"
                    case .permissionDenied:
                        feedbackIsError = true
                        feedbackMessage = "未授予日历访问权限，无法清理独立日历。"
                    case .nothingToClear:
                        feedbackIsError = false
                        feedbackMessage = "未在 Apple 日历中检测到「UJS Box 课表」。"
                    case .failure(let message):
                        feedbackIsError = true
                        feedbackMessage = message
                    }
                }
            }
        } message: {
            Text("仅删除本应用创建的独立日历「UJS Box 课表」及其中的课程日程，不会影响你的任何其他日历。")
        }
    }
}
