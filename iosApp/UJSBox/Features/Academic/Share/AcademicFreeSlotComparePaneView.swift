import SwiftUI
@preconcurrency import UJSBoxShared

private struct CellSelectionKey: Equatable {
    let weekday: Int32
    let period: Int32
}


struct AcademicFreeSlotComparePaneView: View {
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
                .disabled(friends.count >= academicMaxSavedFriendsCount && !showImportSection)
            } header: {
                Text("已导入好友（\(friends.count)/\(academicMaxSavedFriendsCount)）")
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
