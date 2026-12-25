import SwiftUI
@preconcurrency import UJSBoxShared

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
                    AcademicToneDotPickerRow(selectedToneIndex: $selectedToneIndex)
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
                startClockText = AcademicTimeFormatters.formatMinuteClock(Int(start))
                endClockText = AcademicTimeFormatters.formatMinuteClock(Int(end))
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
            ? AcademicTimeFormatters.parseStrictShanghaiIso(specificDateIso.trimmingCharacters(in: .whitespacesAndNewlines))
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
            guard let validated = AcademicTimeFormatters.parseStrictShanghaiIso(trimmedDate),
                  let resolvedWeekday = AcademicTimeFormatters.shanghaiWeekday(forIso: validated) else {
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
            guard let s = AcademicTimeFormatters.parseClockMinutes(startClockText),
                  let e = AcademicTimeFormatters.parseClockMinutes(endClockText),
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
