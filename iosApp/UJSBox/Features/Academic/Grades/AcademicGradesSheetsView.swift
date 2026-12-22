import SwiftUI
@preconcurrency import UJSBoxShared

struct GradesScopePickerSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let selectedScope: GradesScope
    let availableScopes: [GradesScopeOption]
    let onSelectScope: (GradesScope) -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(Array(availableScopes.enumerated()), id: \.offset) { _, option in
                        let isSelected = isSameGradesScope(option.scope, selectedScope)
                        let isSubTerm: Bool = {
                            if case .term = onEnum(of: option.scope) { return true }
                            return false
                        }()
                        Button {
                            onSelectScope(option.scope)
                            dismiss()
                        } label: {
                            HStack {
                                Text(option.label)
                                    .font(isSubTerm ? .subheadline : .headline)
                                    .monospacedDigit()
                                    .foregroundStyle(.primary)
                                    .padding(.leading, isSubTerm ? UjsSpacing.lg : 0)
                                Spacer()
                                Text("\(option.courseCount) 门")
                                    .font(.footnote)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                                if isSelected {
                                    Image(systemName: "checkmark")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                } footer: {
                    Text("成绩统计范围完全独立于课表与考试当前学期，默认汇总本科阶段至今全部已取得成绩。")
                }
            }
            .navigationTitle("选择成绩统计范围")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}

struct GradesControlSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let attemptPolicy: GpaAttemptPolicy
    let filterPreset: GradeFilterPreset
    let sortMode: GradeSortMode
    let onSelectAttemptPolicy: (GpaAttemptPolicy) -> Void
    let onSelectFilterPreset: (GradeFilterPreset) -> Void
    let onSelectSortMode: (GradeSortMode) -> Void
    let onResetAll: () -> Void

    private let allFilterPresets: [GradeFilterPreset] = [
        .all,
        .excludeOther,
        .excludeOtherAndSchoolElective,
        .onlyOther,
        .onlySchoolElective,
        .onlyFailed,
    ]

    var body: some View {
        let policyBinding = Binding<GpaAttemptPolicy>(
            get: { attemptPolicy },
            set: { onSelectAttemptPolicy($0) }
        )
        let sortBinding = Binding<GradeSortMode>(
            get: { sortMode },
            set: { onSelectSortMode($0) }
        )

        return NavigationStack {
            Form {
                Section {
                    Picker("去重口径", selection: policyBinding) {
                        Text("首考").tag(GpaAttemptPolicy.firstAttempt)
                        Text("最高成绩").tag(GpaAttemptPolicy.highestGrade)
                        Text("全部记录").tag(GpaAttemptPolicy.allAttempts)
                    }
                    .pickerStyle(.segmented)
                } header: {
                    Text("重修 / 补考去重口径")
                } footer: {
                    switch attemptPolicy {
                    case .firstAttempt:
                        Text("默认保研口径：同一课程存在补考/重修时仅计入首次考试成绩。")
                    case .highestGrade:
                        Text("同一课程存在多次考试记录时，取最高绩点计入，避免重复累加学分。")
                    case .allAttempts:
                        Text("不做同课去重，范围内所有有效绩点记录均按原样加权。")
                    }
                }

                Section("课程列表筛选") {
                    ForEach(allFilterPresets, id: \.self) { preset in
                        Button {
                            onSelectFilterPreset(preset)
                        } label: {
                            HStack {
                                Text(gradesFilterPresetLabel(preset))
                                    .foregroundStyle(.primary)
                                Spacer()
                                if preset == filterPreset {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                }

                Section("排序方式") {
                    Picker("排序方式", selection: sortBinding) {
                        Text("按学期倒序").tag(GradeSortMode.termDesc)
                        Text("绩点高到低").tag(GradeSortMode.gradePointDesc)
                        Text("学分高到低").tag(GradeSortMode.creditDesc)
                    }
                    .pickerStyle(.segmented)
                }

                Section {
                    Button("恢复默认设置", role: .destructive) {
                        onResetAll()
                    }
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
            }
            .navigationTitle("成绩口径、筛选与排序")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

private func isSameGradesScope(_ lhs: GradesScope, _ rhs: GradesScope) -> Bool {
    switch (onEnum(of: lhs), onEnum(of: rhs)) {
    case (.all, .all):
        return true
    case (.academicYear(let a), .academicYear(let b)):
        return a.year == b.year
    case (.term(let a), .term(let b)):
        return a.year == b.year && a.semesterCode == b.semesterCode
    default:
        return false
    }
}

func gradesAttemptPolicyShortLabel(_ policy: GpaAttemptPolicy) -> String {
    switch policy {
    case .firstAttempt: return "首考口径"
    case .highestGrade: return "最高成绩"
    case .allAttempts: return "全部记录"
    }
}

func gradesFilterPresetLabel(_ preset: GradeFilterPreset) -> String {
    switch preset {
    case .all: return "全部课程"
    case .excludeOther: return "去除其他"
    case .excludeOtherAndSchoolElective: return "去除其他及校选"
    case .onlyOther: return "仅其他课程"
    case .onlySchoolElective: return "仅校选课"
    case .onlyFailed: return "仅不及格"
    }
}

func formatGradesGpa(_ gpa: Double?) -> String {
    guard let gpa, gpa.isFinite else { return "--" }
    return String(format: "%.3f", gpa)
}

func formatWeightedAverage(_ average: Double?) -> String {
    guard let average, average.isFinite else { return "—" }
    return String(format: "%.2f", average)
}

func formatGradesCredit(_ credits: Double) -> String {
    guard credits.isFinite else { return "0" }
    let rounded = Int64(credits.rounded())
    if abs(credits - Double(rounded)) < 1e-6 {
        return "\(rounded)"
    }
    return String(format: "%.1f", credits)
}

func formatGradesSyncTimestamp(_ epochMillis: Int64?) -> String? {
    guard let epochMillis, epochMillis > 0 else { return nil }
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "zh_CN")
    formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
    formatter.dateFormat = "M月d日 HH:mm"
    return formatter.string(from: Date(timeIntervalSince1970: Double(epochMillis) / 1000.0))
}
