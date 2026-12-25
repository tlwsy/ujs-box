import SwiftUI
@preconcurrency import UJSBoxShared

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
        guard let validated = AcademicTimeFormatters.parseStrictShanghaiIso(trimmedDate) else {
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
