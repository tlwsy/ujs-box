import SwiftUI
@preconcurrency import UJSBoxShared

private let academicNotePrivacyHint = "备忘会同步显示在桌面小组件与提醒中，请勿填写密码或个人隐私凭据。"

private enum CustomRepeatMode: String, CaseIterable, Identifiable {
    case weekly = "按教学周重复"
    case singleDate = "仅单次日期"
    var id: String { rawValue }
}

// MARK: - Custom Course / Event Editor

struct CustomCourseEditorSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let editingEntry: CustomCourseEntry?
    let defaultWeek: Int32
    let courses: [CourseBlockSummary]
    let overlay: TimetableOverlayStoreData
    let termConfig: TermCalendarConfig
    let onSave: (CustomCourseEntry) -> Void
    let onDelete: ((String) -> Void)?

    @State private var title = ""
    @State private var room = ""
    @State private var teacher = ""
    @State private var note = ""
    @State private var selectedToneIndex: Int?
    @State private var repeatMode: CustomRepeatMode = .weekly
    @State private var weekday: Int = 1
    @State private var specificDateIso = ""
    @State private var allWeeks = false
    @State private var selectedWeeks: Set<Int> = []
    @State private var showExtendedWeeks = false
    @State private var firstPeriod: Int = 1
    @State private var periodCount: Int = 2
    @State private var useCustomClock = false
    @State private var startClockText = "14:00"
    @State private var endClockText = "15:30"
    @State private var validationError: String?

    private let weekColumns = Array(repeating: GridItem(.flexible(), spacing: UjsSpacing.xs), count: 5)

    var body: some View {
        let maxSpan = max(1, 12 - firstPeriod)
        let clampedCount = min(maxSpan, max(1, periodCount))
        let currentMonth = UjsClassSchedule.shared.currentShanghaiMonth()
        let previewSlot = UjsClassSchedule.shared.slotForCourse(
            firstPeriod: Int32(firstPeriod),
            periodCount: Int32(clampedCount),
            room: room,
            month: currentMonth
        )
        let previewStagger = UjsClassSchedule.shared.staggerBadge(
            firstPeriod: Int32(firstPeriod),
            room: room
        )
        let conflicts = computeConflicts(clampedCount: clampedCount)
        let todayIso = TimetableWidgetBridge.shanghaiDateComponents(for: .now).dateIso
        let tomorrowIso = TimetableWidgetBridge.shanghaiDateComponents(for: .now.addingTimeInterval(86400)).dateIso

        NavigationStack {
            Form {
                Section("基本信息") {
                    TextField("课程或日程名称（必填）", text: $title)
                        .frame(minHeight: UjsTouchTarget.minimum)
                    TextField("地点 / 教室（填江大楼栋自动错峰）", text: $room)
                        .frame(minHeight: UjsTouchTarget.minimum)
                    TextField("教师 / 联系人（选填）", text: $teacher)
                        .frame(minHeight: UjsTouchTarget.minimum)
                }

                Section("排期方式") {
                    Picker("重复模式", selection: $repeatMode) {
                        ForEach(CustomRepeatMode.allCases) { mode in
                            Text(mode.rawValue).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)

                    if repeatMode == .weekly {
                        Picker("星期", selection: $weekday) {
                            ForEach(1...7, id: \.self) { day in
                                Text("周\(academicWeekdayName(Int32(day)))").tag(day)
                            }
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: UjsSpacing.sm) {
                                Button {
                                    allWeeks = true
                                    selectedWeeks = Set(1...20)
                                    validationError = nil
                                } label: {
                                    Text("全部周")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .tint(allWeeks ? .accentColor : .secondary)

                                Button {
                                    allWeeks = false
                                    selectedWeeks = [Int(defaultWeek)]
                                    validationError = nil
                                } label: {
                                    Text("仅第\(defaultWeek)周")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .tint(!allWeeks && selectedWeeks == [Int(defaultWeek)] ? .accentColor : .secondary)

                                Button {
                                    allWeeks = false
                                    selectedWeeks = Set(stride(from: 1, through: 19, by: 2))
                                    validationError = nil
                                } label: {
                                    Text("单周")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .tint(!allWeeks && selectedWeeks == Set(stride(from: 1, through: 19, by: 2)) ? .accentColor : .secondary)

                                Button {
                                    allWeeks = false
                                    selectedWeeks = Set(stride(from: 2, through: 20, by: 2))
                                    validationError = nil
                                } label: {
                                    Text("双周")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .tint(!allWeeks && selectedWeeks == Set(stride(from: 2, through: 20, by: 2)) ? .accentColor : .secondary)
                            }
                            .font(.caption)
                            .monospacedDigit()
                        }

                        let maxWeek = showExtendedWeeks ? 30 : 20
                        LazyVGrid(columns: weekColumns, spacing: UjsSpacing.xs) {
                            ForEach(1...maxWeek, id: \.self) { week in
                                let chosen = allWeeks || selectedWeeks.contains(week)
                                Button {
                                    validationError = nil
                                    if allWeeks {
                                        allWeeks = false
                                        selectedWeeks = Set(1...20).subtracting([week])
                                    } else if selectedWeeks.contains(week) {
                                        selectedWeeks.remove(week)
                                    } else {
                                        selectedWeeks.insert(week)
                                    }
                                } label: {
                                    Text("\(week)")
                                        .font(.caption.weight(chosen ? .semibold : .regular))
                                        .monospacedDigit()
                                        .foregroundStyle(chosen ? Color.white : .primary)
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                        .background(
                                            chosen ? Color.accentColor : UjsSemanticColors.surfaceSecondary,
                                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, UjsSpacing.xs)

                        if !showExtendedWeeks {
                            Button("展开第 21–30 周") {
                                showExtendedWeeks = true
                            }
                            .monospacedDigit()
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    } else {
                        TextField("YYYY-MM-DD", text: $specificDateIso)
                            .monospacedDigit()
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .frame(minHeight: UjsTouchTarget.minimum)

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: UjsSpacing.sm) {
                                Button {
                                    specificDateIso = todayIso
                                    validationError = nil
                                } label: {
                                    Text("今天 (\(todayIso))")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                Button {
                                    specificDateIso = tomorrowIso
                                    validationError = nil
                                } label: {
                                    Text("明天 (\(tomorrowIso))")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                            }
                            .font(.caption)
                            .monospacedDigit()
                        }
                    }
                }

                Section {
                    Stepper(value: $firstPeriod, in: 1...11) {
                        Text("起始节次：第 \(firstPeriod) 节")
                            .monospacedDigit()
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .onChange(of: firstPeriod) { _, nextFirst in
                        let allowed = max(1, 12 - nextFirst)
                        if periodCount > allowed {
                            periodCount = allowed
                        }
                    }

                    let spanChoices = [1, 2, 3, 4].filter { $0 <= maxSpan }
                    Picker("持续节数", selection: Binding(
                        get: { clampedCount },
                        set: { periodCount = $0 }
                    )) {
                        ForEach(spanChoices, id: \.self) { count in
                            Text("\(count) 节").tag(count)
                        }
                    }
                    .pickerStyle(.segmented)

                    Toggle("自定义精确起止时间", isOn: $useCustomClock)
                        .frame(minHeight: UjsTouchTarget.minimum)

                    if useCustomClock {
                        HStack(spacing: UjsSpacing.md) {
                            TextField("开始 HH:mm", text: $startClockText)
                                .monospacedDigit()
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .frame(minHeight: UjsTouchTarget.minimum)
                            Text("–")
                                .foregroundStyle(.secondary)
                            TextField("结束 HH:mm", text: $endClockText)
                                .monospacedDigit()
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    } else if let previewSlot {
                        let staggerText = previewStagger.map { " · 错峰 \($0)" } ?? ""
                        LabeledContent("江大作息预览") {
                            Text("\(previewSlot.startText)–\(previewSlot.endText)\(staggerText)")
                                .monospacedDigit()
                                .foregroundStyle(.tint)
                        }
                    }
                } header: {
                    Text("节次与时钟")
                }

                Section {
                    ToneDotPickerRow(selectedToneIndex: $selectedToneIndex)
                } header: {
                    Text("卡片配色")
                }

                Section {
                    TextField("随堂备忘（如：带实验报告）", text: $note, axis: .vertical)
                        .lineLimit(2...4)
                } header: {
                    Text("备忘")
                } footer: {
                    Text(academicNotePrivacyHint)
                }

                if !conflicts.isEmpty {
                    Section {
                        Label {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text("时段存在重课提示（仍可保存）")
                                    .font(.subheadline.weight(.semibold))
                                Text("与以下日程重叠：\(conflicts.joined(separator: "、"))")
                                    .font(.footnote)
                            }
                        } icon: {
                            Image(systemName: "exclamationmark.triangle")
                        }
                        .foregroundStyle(UjsSemanticColors.warningTint)
                    }
                }

                if let validationError {
                    Section {
                        Text(validationError)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                }

                if let editingEntry, let onDelete {
                    Section {
                        Button("删除该自定义日程", role: .destructive) {
                            onDelete(editingEntry.id)
                            dismiss()
                        }
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .navigationTitle(editingEntry == nil ? "添加自定义日程" : "编辑自定义日程")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { saveEntry(clampedCount: clampedCount) }
                }
            }
            .onAppear(perform: loadInitialDraft)
        }
    }

    private func loadInitialDraft() {
        let today = TimetableWidgetBridge.shanghaiDateComponents(for: .now)
        if let entry = editingEntry {
            title = entry.title
            room = entry.room
            teacher = entry.teacher
            note = entry.note ?? ""
            selectedToneIndex = entry.toneIndex.map { Int($0.int32Value) }
            if let specific = entry.specificDateIso {
                repeatMode = .singleDate
                specificDateIso = specific
                allWeeks = false
                selectedWeeks = []
            } else {
                repeatMode = .weekly
                specificDateIso = today.dateIso
                let weeks = entry.weeks.map { Int($0.int32Value) }
                allWeeks = weeks.isEmpty
                selectedWeeks = weeks.isEmpty ? Set(1...20) : Set(weeks)
                showExtendedWeeks = (weeks.max() ?? 0) > 20
            }
            weekday = Int(entry.weekday)
            firstPeriod = max(1, min(11, Int(entry.firstPeriod)))
            periodCount = max(1, min(12 - firstPeriod, Int(entry.periodCount)))
            if let start = entry.customStartMinute?.int32Value,
               let end = entry.customEndMinute?.int32Value {
                useCustomClock = true
                startClockText = formatMinuteClock(Int(start))
                endClockText = formatMinuteClock(Int(end))
            }
        } else {
            weekday = today.weekday
            specificDateIso = today.dateIso
            allWeeks = false
            selectedWeeks = [max(1, min(30, Int(defaultWeek)))]
            showExtendedWeeks = defaultWeek > 20
        }
    }

    private func computeConflicts(clampedCount: Int) -> [String] {
        let cleanDate = repeatMode == .singleDate
            ? parseStrictShanghaiIso(specificDateIso.trimmingCharacters(in: .whitespacesAndNewlines))
            : nil
        if repeatMode == .singleDate && cleanDate == nil {
            return []
        }
        if repeatMode == .weekly && !allWeeks && selectedWeeks.isEmpty {
            return []
        }
        let kotlinWeeks: [KotlinInt] = (repeatMode == .singleDate || allWeeks)
            ? []
            : selectedWeeks.sorted().map { KotlinInt(int: Int32($0)) }
        return TimetableMerger.shared.findScheduleConflicts(
            courses: courses,
            overlay: overlay,
            termConfig: termConfig,
            weekday: Int32(weekday),
            firstPeriod: Int32(firstPeriod),
            periodCount: Int32(clampedCount),
            weeks: kotlinWeeks,
            specificDateIso: cleanDate,
            excludeCustomCourseId: editingEntry?.id.isEmpty == false ? editingEntry?.id : nil,
            excludeTargetCourseKey: nil,
            targetWeekForOverride: nil
        )
    }

    private func saveEntry(clampedCount: Int) {
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanTitle.isEmpty else {
            validationError = "请输入课程或日程名称"
            return
        }
        var finalSpecificDate: String?
        var finalWeekday = weekday
        if repeatMode == .singleDate {
            let trimmedDate = specificDateIso.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let validated = parseStrictShanghaiIso(trimmedDate),
                  let resolvedWeekday = shanghaiWeekday(forIso: validated) else {
                validationError = "日期格式无效，请使用 YYYY-MM-DD"
                return
            }
            finalSpecificDate = validated
            finalWeekday = resolvedWeekday
        } else if !allWeeks && selectedWeeks.isEmpty {
            validationError = "请至少选择一个生效教学周，或点击「全部周」"
            return
        }

        var startMin: KotlinInt?
        var endMin: KotlinInt?
        if useCustomClock {
            guard let s = parseClockMinutes(startClockText),
                  let e = parseClockMinutes(endClockText),
                  s < e else {
                validationError = "请输入合法的起止时间（HH:mm），且结束时间需晚于开始时间"
                return
            }
            startMin = KotlinInt(int: Int32(s))
            endMin = KotlinInt(int: Int32(e))
        }

        let kotlinWeeks: [KotlinInt] = (finalSpecificDate != nil || allWeeks)
            ? []
            : selectedWeeks.sorted().map { KotlinInt(int: Int32($0)) }
        let trimmedNote = note.trimmingCharacters(in: .whitespacesAndNewlines)

        let entry = CustomCourseEntry(
            id: editingEntry?.id ?? "",
            title: String(cleanTitle.prefix(80)),
            room: String(room.trimmingCharacters(in: .whitespacesAndNewlines).prefix(80)),
            weekday: Int32(finalWeekday),
            firstPeriod: Int32(firstPeriod),
            periodCount: Int32(clampedCount),
            weeks: kotlinWeeks,
            specificDateIso: finalSpecificDate,
            customStartMinute: startMin,
            customEndMinute: endMin,
            note: trimmedNote.isEmpty ? nil : String(trimmedNote.prefix(300)),
            toneIndex: selectedToneIndex.map { KotlinInt(int: Int32($0)) },
            teacher: String(teacher.trimmingCharacters(in: .whitespacesAndNewlines).prefix(80))
        )
        onSave(entry)
        dismiss()
    }
}

// MARK: - Single-Week Temporary Override Editor

struct SingleWeekOverrideSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let item: RenderedCourseItem
    let targetWeek: Int32
    let courses: [CourseBlockSummary]
    let overlay: TimetableOverlayStoreData
    let termConfig: TermCalendarConfig
    let onSave: (CourseOverrideRule) -> Void
    let onClearWeek: (String, Int32) -> Void

    @State private var isCancelled = false
    @State private var customRoom = ""
    @State private var note = ""
    @State private var enableReschedule = false
    @State private var targetWeekday: Int = 1
    @State private var targetFirstPeriod: Int = 1
    @State private var targetPeriodCount: Int = 2

    private var targetKey: String { item.targetCourseKey ?? "" }

    private var existingWeekRule: CourseOverrideRule? {
        overlay.courseOverrides.first { rule in
            rule.targetCourseKey == targetKey && rule.applyWeek?.int32Value == targetWeek
        }
    }

    private var originalCourse: CourseBlockSummary? {
        courses.first { TimetableOverlayKeys.shared.courseKey(course: $0) == targetKey }
    }

    var body: some View {
        let baseWeekday = Int(originalCourse?.weekday ?? item.course.weekday)
        let baseFirst = Int(originalCourse?.firstPeriod ?? item.course.firstPeriod)
        let baseCount = Int(originalCourse?.periodCount ?? item.course.periodCount)
        let maxSpan = max(1, 12 - targetFirstPeriod)
        let clampedCount = min(maxSpan, max(1, targetPeriodCount))
        let previewRoom = customRoom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? item.originalRoom
            : customRoom.trimmingCharacters(in: .whitespacesAndNewlines)
        let currentMonth = UjsClassSchedule.shared.currentShanghaiMonth()
        let previewSlot = UjsClassSchedule.shared.slotForCourse(
            firstPeriod: Int32(targetFirstPeriod),
            periodCount: Int32(clampedCount),
            room: previewRoom,
            month: currentMonth
        )
        let previewStagger = UjsClassSchedule.shared.staggerBadge(
            firstPeriod: Int32(targetFirstPeriod),
            room: previewRoom
        )
        let conflicts: [String] = (!enableReschedule || isCancelled || targetKey.isEmpty) ? [] : TimetableMerger.shared.findScheduleConflicts(
            courses: courses,
            overlay: overlay,
            termConfig: termConfig,
            weekday: Int32(targetWeekday),
            firstPeriod: Int32(targetFirstPeriod),
            periodCount: Int32(clampedCount),
            weeks: [],
            specificDateIso: nil,
            excludeCustomCourseId: nil,
            excludeTargetCourseKey: targetKey,
            targetWeekForOverride: KotlinInt(int: targetWeek)
        )

        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(item.originalTitle)
                            .font(.headline)
                        Text("原排课：\(formatAcademicPeriodRange(Int32(baseWeekday), firstPeriod: Int32(baseFirst), periodCount: Int32(baseCount))) · \(item.originalRoom.isEmpty ? "地点待定" : item.originalRoom)")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }

                Section {
                    Toggle("标记第 \(targetWeek) 周停课", isOn: $isCancelled)
                        .frame(minHeight: UjsTouchTarget.minimum)
                } footer: {
                    Text("仅影响第 \(targetWeek) 周；桌面小组件与课前提醒将自动跳过该节课。")
                }

                if !isCancelled {
                    Section("临时教室") {
                        TextField("留空保持默认（\(item.originalRoom.isEmpty ? "地点待定" : item.originalRoom)）", text: $customRoom)
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    Section {
                        Toggle("临时调换星期或节次", isOn: $enableReschedule)
                            .frame(minHeight: UjsTouchTarget.minimum)

                        if enableReschedule {
                            Picker("调至星期", selection: $targetWeekday) {
                                ForEach(1...7, id: \.self) { day in
                                    Text("周\(academicWeekdayName(Int32(day)))").tag(day)
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)

                            Stepper(value: $targetFirstPeriod, in: 1...11) {
                                Text("调至起始节次：第 \(targetFirstPeriod) 节")
                                    .monospacedDigit()
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .onChange(of: targetFirstPeriod) { _, nextFirst in
                                let allowed = max(1, 12 - nextFirst)
                                if targetPeriodCount > allowed {
                                    targetPeriodCount = allowed
                                }
                            }

                            let spanChoices = [1, 2, 3, 4].filter { $0 <= maxSpan }
                            Picker("持续节数", selection: Binding(
                                get: { clampedCount },
                                set: { targetPeriodCount = $0 }
                            )) {
                                ForEach(spanChoices, id: \.self) { count in
                                    Text("\(count) 节").tag(count)
                                }
                            }
                            .pickerStyle(.segmented)

                            if let previewSlot {
                                let staggerText = previewStagger.map { " · 错峰 \($0)" } ?? ""
                                LabeledContent("调课后时间") {
                                    Text("\(previewSlot.startText)–\(previewSlot.endText)\(staggerText)")
                                        .monospacedDigit()
                                        .foregroundStyle(.tint)
                                }
                            }
                        }
                    } header: {
                        Text("单周调课")
                    }
                }

                Section {
                    TextField("本周随堂备忘（如：带实验报告 / 群通知换线上）", text: $note, axis: .vertical)
                        .lineLimit(2...4)
                } header: {
                    Text("本周备忘")
                } footer: {
                    Text(academicNotePrivacyHint)
                }

                if !conflicts.isEmpty {
                    Section {
                        Label {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text("调课目标时段存在重课提示（仍可保存）")
                                    .font(.subheadline.weight(.semibold))
                                Text("重叠课程：\(conflicts.joined(separator: "、"))")
                                    .font(.footnote)
                            }
                        } icon: {
                            Image(systemName: "exclamationmark.triangle")
                        }
                        .foregroundStyle(UjsSemanticColors.warningTint)
                    }
                }

                if existingWeekRule != nil, !targetKey.isEmpty {
                    Section {
                        Button("恢复第 \(targetWeek) 周默认", role: .destructive) {
                            onClearWeek(targetKey, targetWeek)
                            dismiss()
                        }
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .navigationTitle("第 \(targetWeek) 周临时调整")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        guard !targetKey.isEmpty else {
                            dismiss()
                            return
                        }
                        let trimmedRoom = customRoom.trimmingCharacters(in: .whitespacesAndNewlines)
                        let trimmedNote = note.trimmingCharacters(in: .whitespacesAndNewlines)
                        let movedWeekday: KotlinInt? = (!isCancelled && enableReschedule && targetWeekday != baseWeekday)
                            ? KotlinInt(int: Int32(targetWeekday))
                            : nil
                        let movedFirst: KotlinInt? = (!isCancelled && enableReschedule && targetFirstPeriod != baseFirst)
                            ? KotlinInt(int: Int32(targetFirstPeriod))
                            : nil
                        let movedCount: KotlinInt? = (!isCancelled && enableReschedule && clampedCount != baseCount)
                            ? KotlinInt(int: Int32(clampedCount))
                            : nil

                        // Preserve unmodified aliasTitle / customToneIndex from any existing single-week rule.
                        let rule = CourseOverrideRule(
                            targetCourseKey: targetKey,
                            applyWeek: KotlinInt(int: targetWeek),
                            aliasTitle: existingWeekRule?.aliasTitle,
                            customRoom: (isCancelled || trimmedRoom.isEmpty) ? nil : String(trimmedRoom.prefix(80)),
                            customToneIndex: existingWeekRule?.customToneIndex,
                            note: trimmedNote.isEmpty ? nil : String(trimmedNote.prefix(300)),
                            isCancelled: isCancelled,
                            rescheduledWeekday: movedWeekday,
                            rescheduledFirstPeriod: movedFirst,
                            rescheduledPeriodCount: movedCount
                        )
                        onSave(rule)
                        dismiss()
                    }
                }
            }
            .onAppear {
                let rule = existingWeekRule
                isCancelled = rule?.isCancelled ?? false
                customRoom = rule?.customRoom ?? ""
                note = rule?.note ?? ""
                enableReschedule = rule?.rescheduledWeekday != nil ||
                    rule?.rescheduledFirstPeriod != nil ||
                    rule?.rescheduledPeriodCount != nil
                targetWeekday = Int(rule?.rescheduledWeekday?.int32Value ?? Int32(baseWeekday))
                targetFirstPeriod = max(1, min(11, Int(rule?.rescheduledFirstPeriod?.int32Value ?? Int32(baseFirst))))
                targetPeriodCount = max(1, min(12 - targetFirstPeriod, Int(rule?.rescheduledPeriodCount?.int32Value ?? Int32(baseCount))))
            }
        }
    }
}

// MARK: - Whole-Course Alias & Color Override Editor

struct CourseStyleOverrideSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let item: RenderedCourseItem
    let overlay: TimetableOverlayStoreData
    let onSave: (CourseOverrideRule) -> Void
    let onClearWholeCourse: (String) -> Void

    @State private var aliasTitle = ""
    @State private var selectedToneIndex: Int?
    @State private var courseNote = ""

    private var targetKey: String { item.targetCourseKey ?? "" }

    private var existingWholeRule: CourseOverrideRule? {
        overlay.courseOverrides.first { rule in
            rule.targetCourseKey == targetKey && rule.applyWeek == nil
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("留空使用默认（\(item.originalTitle)）", text: $aliasTitle)
                        .frame(minHeight: UjsTouchTarget.minimum)
                } header: {
                    Text("自定义课程简称")
                } footer: {
                    Text("原教务课名：\(item.originalTitle)，刷新教务后仍保留此设置。")
                }

                Section("卡片配色") {
                    ToneDotPickerRow(selectedToneIndex: $selectedToneIndex)
                }

                Section {
                    TextField("整门课默认备注（如：平时分占 40%）", text: $courseNote, axis: .vertical)
                        .lineLimit(2...4)
                } header: {
                    Text("整课默认备注")
                } footer: {
                    Text(academicNotePrivacyHint)
                }

                if existingWholeRule != nil, !targetKey.isEmpty {
                    Section {
                        Button("恢复整课默认", role: .destructive) {
                            onClearWholeCourse(targetKey)
                            dismiss()
                        }
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .navigationTitle("简称与配色")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        guard !targetKey.isEmpty else {
                            dismiss()
                            return
                        }
                        let trimmedAlias = aliasTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                        let trimmedNote = courseNote.trimmingCharacters(in: .whitespacesAndNewlines)
                        let rule = CourseOverrideRule(
                            targetCourseKey: targetKey,
                            applyWeek: nil,
                            aliasTitle: trimmedAlias.isEmpty ? nil : String(trimmedAlias.prefix(80)),
                            customRoom: existingWholeRule?.customRoom,
                            customToneIndex: selectedToneIndex.map { KotlinInt(int: Int32($0)) },
                            note: trimmedNote.isEmpty ? nil : String(trimmedNote.prefix(300)),
                            isCancelled: existingWholeRule?.isCancelled ?? false,
                            rescheduledWeekday: existingWholeRule?.rescheduledWeekday,
                            rescheduledFirstPeriod: existingWholeRule?.rescheduledFirstPeriod,
                            rescheduledPeriodCount: existingWholeRule?.rescheduledPeriodCount
                        )
                        onSave(rule)
                        dismiss()
                    }
                }
            }
            .onAppear {
                aliasTitle = existingWholeRule?.aliasTitle ?? ""
                selectedToneIndex = existingWholeRule?.customToneIndex.map { Int($0.int32Value) }
                courseNote = existingWholeRule?.note ?? ""
            }
        }
    }
}

// MARK: - Holiday Swap Manager

struct HolidaySwapManagerSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let effectiveSwaps: [HolidaySwapRule]
    let customSwaps: [HolidaySwapRule]
    let onSaveSwap: (HolidaySwapRule) -> Void
    let onDeleteSwap: (String) -> Void

    @State private var dateIso = ""
    @State private var isFollowWeekday = false
    @State private var targetWeekday: Int = 1
    @State private var targetWeekText = ""
    @State private var labelText = ""
    @State private var validationError: String?

    var body: some View {
        let customDates = Set(customSwaps.map(\.dateIso))

        NavigationStack {
            Form {
                Section {
                    if effectiveSwaps.isEmpty {
                        Text("当前学期暂无调休规则，可在下方添加放假或周末补班映射。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(effectiveSwaps, id: \.dateIso) { rule in
                            let isCustom = customDates.contains(rule.dateIso)
                            HStack(spacing: UjsSpacing.sm) {
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    HStack(spacing: UjsSpacing.sm) {
                                        Text(rule.dateIso)
                                            .font(.subheadline.weight(.semibold))
                                            .monospacedDigit()
                                        Text(rule.label.isEmpty ? (rule.kind == .dayOff ? "休" : "调") : rule.label)
                                            .font(.caption2.weight(.semibold))
                                            .foregroundStyle(rule.kind == .dayOff ? UjsSemanticColors.warningTint : Color.accentColor)
                                            .padding(.horizontal, UjsSpacing.xs)
                                            .background(
                                                (rule.kind == .dayOff ? UjsSemanticColors.warningTint : Color.accentColor).opacity(0.14),
                                                in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                            )
                                        if !isCustom {
                                            Text("内置")
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                        }
                                    }
                                    Text(swapRuleDescription(rule))
                                        .font(.caption)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if isCustom {
                                    Button(role: .destructive) {
                                        onDeleteSwap(rule.dateIso)
                                    } label: {
                                        Image(systemName: "trash")
                                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.plain)
                                    .foregroundStyle(UjsSemanticColors.dangerTint)
                                    .accessibilityLabel("删除调休规则")
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                } header: {
                    Text("已生效调休规则")
                } footer: {
                    Text("调休规则会同步作用于课表网格、今日摘要、桌面与锁屏小组件及课前提醒。")
                }

                Section("新增或覆盖规则") {
                    TextField("生效日期（YYYY-MM-DD）", text: $dateIso)
                        .monospacedDigit()
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .frame(minHeight: UjsTouchTarget.minimum)

                    Picker("调休类型", selection: $isFollowWeekday) {
                        Text("放假停课（休）").tag(false)
                        Text("补班换课（调）").tag(true)
                    }
                    .pickerStyle(.segmented)

                    if isFollowWeekday {
                        Picker("按哪一天课表上课", selection: $targetWeekday) {
                            ForEach(1...7, id: \.self) { day in
                                Text("周\(academicWeekdayName(Int32(day)))").tag(day)
                            }
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)

                        TextField("指定来源教学周（选填，1–30）", text: $targetWeekText)
                            .monospacedDigit()
                            .keyboardType(.numberPad)
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    TextField(isFollowWeekday ? "标签（如：国庆调休）" : "标签（如：国庆休）", text: $labelText)
                        .frame(minHeight: UjsTouchTarget.minimum)

                    if let validationError {
                        Text(validationError)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }

                    Button("保存调休规则") {
                        saveSwapRule()
                    }
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
            }
            .navigationTitle("法定节假日与调休")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .onAppear {
                if dateIso.isEmpty {
                    dateIso = TimetableWidgetBridge.shanghaiDateComponents(for: .now).dateIso
                }
            }
        }
    }

    private func swapRuleDescription(_ rule: HolidaySwapRule) -> String {
        if rule.kind == .dayOff {
            return "当日放假停课"
        }
        let weekPart = rule.targetWeek.map { "第 \($0.int32Value) 周 " } ?? ""
        let dayPart = rule.targetWeekday.map { "周\(academicWeekdayName($0.int32Value))" } ?? ""
        return "按 \(weekPart)\(dayPart)课表上课"
    }

    private func saveSwapRule() {
        let trimmedDate = dateIso.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let validated = parseStrictShanghaiIso(trimmedDate) else {
            validationError = "请输入有效日期，格式为 YYYY-MM-DD"
            return
        }
        var parsedWeek: KotlinInt?
        if isFollowWeekday {
            let trimmedWeek = targetWeekText.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmedWeek.isEmpty {
                guard let weekInt = Int(trimmedWeek), (1...30).contains(weekInt) else {
                    validationError = "来源教学周须在 1–30 之间"
                    return
                }
                parsedWeek = KotlinInt(int: Int32(weekInt))
            }
        }
        let rule = HolidaySwapRule(
            dateIso: validated,
            kind: isFollowWeekday ? .followWeekday : .dayOff,
            targetWeek: parsedWeek,
            targetWeekday: isFollowWeekday ? KotlinInt(int: Int32(targetWeekday)) : nil,
            label: String(labelText.trimmingCharacters(in: .whitespacesAndNewlines).prefix(80))
        )
        onSaveSwap(rule)
        labelText = ""
        targetWeekText = ""
        validationError = nil
    }
}

// MARK: - Shared Picker Components & Helpers

private struct ToneDotPickerRow: View {
    @Binding var selectedToneIndex: Int?

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack {
                Text("配色方案")
                    .font(.subheadline)
                Spacer()
                Button("自动") {
                    selectedToneIndex = nil
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(selectedToneIndex == nil ? Color.accentColor : .secondary)
                .frame(minHeight: UjsTouchTarget.minimum)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: UjsSpacing.sm) {
                    ForEach(0..<UjsSemanticColors.courseTones.count, id: \.self) { index in
                        let chosen = selectedToneIndex == index
                        Button {
                            selectedToneIndex = index
                        } label: {
                            ZStack {
                                Circle()
                                    .fill(UjsSemanticColors.courseTones[index])
                                    .frame(width: UjsSpacing.xxxl, height: UjsSpacing.xxxl)
                                    .overlay {
                                        Circle()
                                            .strokeBorder(
                                                chosen ? UjsSemanticColors.courseAccents[index] : Color.secondary.opacity(0.3),
                                                lineWidth: chosen ? 2 : 1
                                            )
                                    }
                                if chosen {
                                    Image(systemName: "checkmark")
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(UjsSemanticColors.courseAccents[index])
                                }
                            }
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("配色 \(index + 1)")
                    }
                }
            }
        }
    }
}

private func parseStrictShanghaiIso(_ raw: String) -> String? {
    guard raw.count == 10 else { return nil }
    let parts = raw.split(separator: "-")
    guard parts.count == 3,
          let year = Int(parts[0]),
          let month = Int(parts[1]),
          let day = Int(parts[2]),
          year > 0 else {
        return nil
    }
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
    var comps = DateComponents()
    comps.calendar = calendar
    comps.timeZone = calendar.timeZone
    comps.year = year
    comps.month = month
    comps.day = day
    comps.hour = 12
    guard let date = calendar.date(from: comps) else { return nil }
    let roundTrip = TimetableWidgetBridge.shanghaiDateComponents(for: date).dateIso
    return roundTrip == raw ? raw : nil
}

private func shanghaiWeekday(forIso iso: String) -> Int? {
    let parts = iso.split(separator: "-")
    guard parts.count == 3,
          let year = Int(parts[0]),
          let month = Int(parts[1]),
          let day = Int(parts[2]) else {
        return nil
    }
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
    var comps = DateComponents()
    comps.calendar = calendar
    comps.timeZone = calendar.timeZone
    comps.year = year
    comps.month = month
    comps.day = day
    comps.hour = 12
    guard let date = calendar.date(from: comps) else { return nil }
    return TimetableWidgetBridge.shanghaiDateComponents(for: date).weekday
}

private func parseClockMinutes(_ raw: String) -> Int? {
    let normalized = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "：", with: ":")
    let parts = normalized.split(separator: ":")
    guard parts.count == 2,
          let hour = Int(parts[0]),
          let minute = Int(parts[1]),
          (0...23).contains(hour),
          (0...59).contains(minute) else {
        return nil
    }
    return hour * 60 + minute
}

private func formatMinuteClock(_ totalMinutes: Int) -> String {
    let clamped = max(0, min(1439, totalMinutes))
    return String(format: "%02d:%02d", clamped / 60, clamped % 60)
}
