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

private struct CellSelectionKey: Equatable {
    let weekday: Int32
    let period: Int32
}

private let maxSavedFriendsCount = 4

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

private struct AcademicShareCodePaneView: View {
    let content: AcademicUiStateContent
    let termConfig: TermCalendarConfig

    @State private var nickname = ""
    @State private var busyOnly = true
    @State private var shareCode = ""
    @State private var qrImage: UIImage?
    @State private var copyFeedback: String?

    private var shareTaskKey: String {
        "\(nickname)-\(busyOnly)-\(content.selectedTerm.academicYear)-\(content.selectedTerm.semesterCode)-\(content.courses.count)-\(content.overlay.customCourses.count)-\(content.overlay.courseOverrides.count)"
    }

    var body: some View {
        let modeLabel = busyOnly ? "仅忙闲空课" : "完整课表"
        let displayNickname = nickname.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? "同学"
            : nickname.trimmingCharacters(in: .whitespacesAndNewlines)
        let shareMessage = "【UJS Box 课表分享 · \(modeLabel)】\(displayNickname) 的课表（复制整段到 UJS Box 共同空课即可导入）：\n\(shareCode)"

        Form {
            Section {
                TextField("显示昵称（选填，默认“同学”）", text: $nickname)
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .onChange(of: nickname) { _, next in
                        if next.count > 24 {
                            nickname = String(next.prefix(24))
                        }
                    }

                Toggle("隐私仅看空课模式（推荐）", isOn: $busyOnly)
                    .frame(minHeight: UjsTouchTarget.minimum)
            } header: {
                Text("分享隐私设置")
            } footer: {
                Text(busyOnly
                    ? "彻底剔除课程名称、教室、教师与备注，仅保留占用节次；严禁填写学号等私人信息。"
                    : "完整模式包含课名与教室，仍严格不含学号、教师、成绩、学分与个人备注；分享码仅编码不加密。")
            }

            if shareCode.isEmpty {
                Section {
                    Text("当前课表日程超出单条分享码容量上限，建议开启「隐私仅看空课模式」或精简自定义日程后重试。")
                        .font(.footnote)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                }
            } else {
                Section {
                    if let qrImage {
                        VStack(spacing: UjsSpacing.sm) {
                            Image(uiImage: qrImage)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 200, height: 200)
                                .clipShape(RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                            Text("本机离线生成 · 好友在「共同空课」扫码或粘贴口令即可导入")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, UjsSpacing.sm)
                    } else {
                        Text("分享码较长（\(shareCode.count) 字符），已省略二维码，请直接复制口令发送给好友。")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }

                    Text(shareCode)
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                } header: {
                    Text("课表分享码")
                }

                if let copyFeedback {
                    Section {
                        Text(copyFeedback)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.successTint)
                    }
                }

                Section {
                    Button {
                        UIPasteboard.general.string = shareCode
                        copyFeedback = "已复制课表分享码，可直接发给微信 / QQ 好友。"
                    } label: {
                        Label("复制分享码", systemImage: "doc.on.doc")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    ShareLink(item: shareMessage, subject: Text("UJS Box 课表分享")) {
                        Label("通过系统面板分享口令", systemImage: "square.and.arrow.up")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
        }
        .task(id: shareTaskKey) {
            await Task.yield()
            let code = TimetableShareCodec.shared.encode(
                nickname: nickname,
                term: content.selectedTerm,
                termLabel: content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel,
                courses: content.courses,
                termConfig: termConfig,
                overlay: content.overlay,
                privacyMode: busyOnly ? .busyOnly : .full
            )
            shareCode = code
            qrImage = Self.makeQrImage(from: code)
        }
    }

    private static func makeQrImage(from text: String) -> UIImage? {
        guard !text.isEmpty, text.count <= 2200, let data = text.data(using: .utf8) else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        let context = CIContext()
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        let raw = UIImage(cgImage: cgImage)
        let quietZone: CGFloat = UjsSpacing.md
        let targetSize = CGSize(width: raw.size.width + quietZone * 2, height: raw.size.height + quietZone * 2)
        let renderer = UIGraphicsImageRenderer(size: targetSize)
        return renderer.image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(origin: .zero, size: targetSize))
            ctx.cgContext.interpolationQuality = .none
            raw.draw(in: CGRect(x: quietZone, y: quietZone, width: raw.size.width, height: raw.size.height))
        }
    }
}

private struct AcademicFreeSlotComparePaneView: View {
    let content: AcademicUiStateContent
    let termConfig: TermCalendarConfig
    let onImportFriend: (String, String?) -> Void
    let onRenameFriend: (String, String) -> Void
    let onRemoveFriend: (String) -> Void

    @State private var compareWeek: Int32
    @State private var excludedFriendIds: Set<String> = []
    @State private var showImportSection = false
    @State private var showQrScanner = false
    @State private var shareCodeDraft = ""
    @State private var nicknameOverrideDraft = ""
    @State private var matrix: WeekFreeSlotMatrix?
    @State private var selectedCellKey: CellSelectionKey?
    @State private var renamingFriend: SharedTimetable?
    @State private var renameDraft = ""

    init(
        content: AcademicUiStateContent,
        termConfig: TermCalendarConfig,
        onImportFriend: @escaping (String, String?) -> Void,
        onRenameFriend: @escaping (String, String) -> Void,
        onRemoveFriend: @escaping (String) -> Void
    ) {
        self.content = content
        self.termConfig = termConfig
        self.onImportFriend = onImportFriend
        self.onRenameFriend = onRenameFriend
        self.onRemoveFriend = onRemoveFriend
        let clamped = min(30, max(1, content.selectedWeek))
        self._compareWeek = State(initialValue: clamped)
    }

    private var activeFriendIds: [String] {
        content.friendTimetables
            .map(\.id)
            .filter { !excludedFriendIds.contains($0) }
    }

    private var matrixTaskKey: String {
        let friendSig = content.friendTimetables.map { "\($0.id):\($0.nickname):\($0.slots.count)" }.joined(separator: ",")
        let activeSig = activeFriendIds.joined(separator: ",")
        return "\(compareWeek)|\(friendSig)|\(activeSig)|\(content.courses.count)|\(content.overlay.customCourses.count)|\(content.overlay.courseOverrides.count)"
    }

    private var decodePreview: ShareDecodeResult? {
        let trimmed = shareCodeDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        return TimetableShareCodec.shared.decode(rawInput: trimmed)
    }

    var body: some View {
        let friends = content.friendTimetables

        Form {
            Section {
                if friends.isEmpty {
                    Text("尚未导入好友课表。点击下方「导入好友课表」粘贴 UJSKB1 口令或扫码，即可查看全员共同空闲时段。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(friends, id: \.id) { friend in
                        let included = !excludedFriendIds.contains(friend.id)
                        let modeTag = friend.privacyMode == .busyOnly ? "仅忙闲" : "完整"
                        HStack(spacing: UjsSpacing.sm) {
                            Button {
                                if included {
                                    excludedFriendIds.insert(friend.id)
                                } else {
                                    excludedFriendIds.remove(friend.id)
                                }
                            } label: {
                                HStack(spacing: UjsSpacing.sm) {
                                    Image(systemName: included ? "checkmark" : "person.2")
                                        .foregroundStyle(included ? Color.accentColor : .secondary)
                                        .frame(width: UjsSpacing.xl)
                                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                        Text(friend.nickname)
                                            .font(.subheadline.weight(.medium))
                                            .foregroundStyle(.primary)
                                        Text("\(modeTag) · \(friend.termLabel)")
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                }
                                .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.plain)

                            Button {
                                renamingFriend = friend
                                renameDraft = friend.nickname
                            } label: {
                                Image(systemName: "pencil")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("重命名 \(friend.nickname)")

                            Button(role: .destructive) {
                                excludedFriendIds.remove(friend.id)
                                onRemoveFriend(friend.id)
                            } label: {
                                Image(systemName: "trash")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("移除 \(friend.nickname)")
                        }
                    }
                }

                Button {
                    showImportSection.toggle()
                } label: {
                    Label(showImportSection ? "收起导入表单" : "导入好友课表", systemImage: "plus")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .disabled(friends.count >= maxSavedFriendsCount && !showImportSection)
            } header: {
                Text("已导入好友（\(friends.count)/\(maxSavedFriendsCount)）")
                    .monospacedDigit()
            }

            if showImportSection {
                Section("导入好友口令或扫码") {
                    TextField("粘贴 UJSKB1:... 分享码或整段聊天文本", text: $shareCodeDraft, axis: .vertical)
                        .lineLimit(2...4)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()

                    HStack(spacing: UjsSpacing.sm) {
                        Button("粘贴剪贴板") {
                            if let text = UIPasteboard.general.string, !text.isEmpty {
                                shareCodeDraft = text
                            }
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .frame(minHeight: UjsTouchTarget.minimum)

                        Button {
                            showQrScanner = true
                        } label: {
                            Label("扫码导入", systemImage: "qrcode.viewfinder")
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    if let preview = decodePreview {
                        switch onEnum(of: preview) {
                        case .success(let value):
                            let table = value.timetable
                            let modeLabel = table.privacyMode == .busyOnly ? "仅忙闲隐私模式" : "完整课表模式"
                            Text("识别成功：\(table.nickname) · \(table.termLabel) · \(modeLabel)（\(table.slots.count) 槽）")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(UjsSemanticColors.successTint)

                            TextField("自定义备注名（留空沿用「\(table.nickname)」）", text: $nicknameOverrideDraft)
                                .frame(minHeight: UjsTouchTarget.minimum)
                                .onChange(of: nicknameOverrideDraft) { _, next in
                                    if next.count > 24 {
                                        nicknameOverrideDraft = String(next.prefix(24))
                                    }
                                }

                            Button("确认导入并对比空课") {
                                let trimmedOverride = nicknameOverrideDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                                onImportFriend(shareCodeDraft, trimmedOverride.isEmpty ? nil : trimmedOverride)
                                shareCodeDraft = ""
                                nicknameOverrideDraft = ""
                                showImportSection = false
                            }
                            .buttonStyle(.borderedProminent)
                            .buttonBorderShape(.capsule)
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)

                        case .failure(let failure):
                            Text(failure.message)
                                .font(.caption)
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                        }
                    }
                }
            }

            Section {
                HStack {
                    Button {
                        if compareWeek > 1 { compareWeek -= 1 }
                    } label: {
                        Image(systemName: "chevron.left")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.borderless)
                    .disabled(compareWeek <= 1)

                    Spacer()
                    VStack(spacing: UjsSpacing.xs) {
                        Text("第 \(compareWeek) 周共同空课")
                            .font(.headline)
                            .monospacedDigit()
                        if let matrix {
                            Text("参与对比 \(matrix.participants.count) 人 · 全员共空 \(matrix.totalAllFreeSlots) 节")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                    Spacer()

                    Button {
                        if compareWeek < 30 { compareWeek += 1 }
                    } label: {
                        Image(systemName: "chevron.right")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.borderless)
                    .disabled(compareWeek >= 30)
                }

                if let matrix, !matrix.commonFreeBlocks.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: UjsSpacing.xs) {
                            ForEach(Array(matrix.commonFreeBlocks.prefix(10).enumerated()), id: \.offset) { _, block in
                                Text("\(block.dayLabel) \(block.periodLabel)")
                                    .font(.caption.weight(.medium))
                                    .monospacedDigit()
                                    .foregroundStyle(UjsSemanticColors.successTint)
                                    .padding(.horizontal, UjsSpacing.md)
                                    .padding(.vertical, UjsSpacing.xs)
                                    .background(
                                        UjsSemanticColors.successTint.opacity(0.14),
                                        in: Capsule()
                                    )
                            }
                        }
                        .padding(.vertical, UjsSpacing.xs)
                    }
                }

                if let matrix, let key = selectedCellKey,
                   let day = matrix.days.first(where: { $0.weekday == key.weekday }),
                   let cell = day.cells.first(where: { $0.period == key.period }) {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        HStack {
                            Text("\(day.dayLabel)（\(day.dateLabel)）第 \(cell.period) 节")
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                            Spacer()
                            Text(cell.isAllFree ? "全员空闲" : "\(cell.busyCount)/\(cell.totalParticipants) 人有课")
                                .font(.caption.weight(.medium))
                                .monospacedDigit()
                                .foregroundStyle(cell.isAllFree ? UjsSemanticColors.successTint : Color.accentColor)
                        }
                        if !cell.freeNames.isEmpty {
                            Text("空闲：\(cell.freeNames.joined(separator: "、"))")
                                .font(.caption)
                                .foregroundStyle(.primary)
                        }
                        ForEach(Array(cell.busyDetails.enumerated()), id: \.offset) { _, detail in
                            let detailText: String = {
                                if let title = detail.title {
                                    if let room = detail.room, !room.isEmpty {
                                        return "\(title) · \(room)"
                                    }
                                    return title
                                }
                                return "有课（仅忙闲模式）"
                            }()
                            Text("\(detail.nickname)：\(detailText)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }

                if let matrix {
                    ScrollView(.horizontal, showsIndicators: true) {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            HStack(spacing: UjsSpacing.xs) {
                                Color.clear
                                    .frame(width: UjsSpacing.xxl, height: UjsSpacing.xl)
                                ForEach(matrix.days, id: \.weekday) { day in
                                    VStack(spacing: UjsSpacing.xs) {
                                        Text(day.dayLabel)
                                            .font(.caption2.weight(.medium))
                                        Text(day.dateLabel)
                                            .font(.caption2)
                                            .monospacedDigit()
                                            .foregroundStyle(.secondary)
                                    }
                                    .frame(width: UjsTouchTarget.minimum)
                                }
                            }

                            ForEach(Int32(1)...Int32(11), id: \.self) { period in
                                HStack(spacing: UjsSpacing.xs) {
                                    Text("\(period)")
                                        .font(.caption2)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                        .frame(width: UjsSpacing.xxl)

                                    ForEach(matrix.days, id: \.weekday) { day in
                                        let cell = day.cells.first(where: { $0.period == period })
                                        let isSelected = selectedCellKey == CellSelectionKey(weekday: day.weekday, period: period)
                                        Button {
                                            selectedCellKey = CellSelectionKey(weekday: day.weekday, period: period)
                                        } label: {
                                            Text(cellLabel(for: cell))
                                                .font(.caption2.weight(cell?.isAllFree == true ? .semibold : .regular))
                                                .monospacedDigit()
                                                .foregroundStyle(cellForeground(for: cell))
                                                .frame(width: UjsTouchTarget.minimum, height: UjsTouchTarget.minimum)
                                                .background(
                                                    cellBackground(for: cell),
                                                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                                )
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                                        .stroke(isSelected ? Color.accentColor : Color.clear, lineWidth: 2)
                                                )
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                        .padding(.vertical, UjsSpacing.xs)
                    }
                }
            } header: {
                Text("7×11 节次空课矩阵（点击任意格子查看详情）")
            }
        }
        .task(id: matrixTaskKey) {
            await Task.yield()
            let activeIds = activeFriendIds
            matrix = FreeSlotComparator.shared.compareWeek(
                selfNickname: "我",
                courses: content.courses,
                termConfig: termConfig,
                overlay: content.overlay,
                exams: content.exams,
                displayPrefs: content.displayPrefs,
                friends: activeIds.isEmpty ? [] : content.friendTimetables,
                week: compareWeek,
                selectedFriendIds: activeIds
            )
        }
        .sheet(isPresented: $showQrScanner) {
            UjsQrScannerSheetView(
                title: "扫描好友课表码",
                hint: "将镜头对准好友分享的 UJS Box 课表二维码，或点击右上角从相册识别二维码截图。"
            ) { raw in
                shareCodeDraft = raw
            }
        }
        .alert(
            "修改好友备注名",
            isPresented: Binding(
                get: { renamingFriend != nil },
                set: { if !$0 { renamingFriend = nil } }
            )
        ) {
            TextField("备注名", text: $renameDraft)
            Button("取消", role: .cancel) { renamingFriend = nil }
            Button("保存") {
                if let target = renamingFriend {
                    let trimmed = renameDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !trimmed.isEmpty {
                        onRenameFriend(target.id, String(trimmed.prefix(24)))
                    }
                }
                renamingFriend = nil
            }
        }
    }

    private func cellLabel(for cell: PeriodFreeSlotCell?) -> String {
        guard let cell else { return "-" }
        return cell.isAllFree ? "空" : "\(cell.busyCount)忙"
    }

    private func cellBackground(for cell: PeriodFreeSlotCell?) -> Color {
        guard let cell else { return UjsSemanticColors.surfaceSecondary }
        if cell.isAllFree {
            return UjsSemanticColors.successTint.opacity(0.18)
        }
        if cell.busyCount < cell.totalParticipants {
            return UjsSemanticColors.surfaceSecondary
        }
        return UjsSemanticColors.surfaceTertiary
    }

    private func cellForeground(for cell: PeriodFreeSlotCell?) -> Color {
        guard let cell else { return .secondary }
        if cell.isAllFree {
            return UjsSemanticColors.successTint
        }
        if cell.busyCount < cell.totalParticipants {
            return .primary
        }
        return .secondary
    }
}
