import SwiftUI
@preconcurrency import UJSBoxShared

struct AcademicSingleWeekOverrideSheetView: View {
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
                    AcademicToneDotPickerRow(selectedToneIndex: $selectedToneIndex)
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
