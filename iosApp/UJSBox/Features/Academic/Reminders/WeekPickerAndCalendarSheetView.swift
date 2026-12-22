import SwiftUI
@preconcurrency import UJSBoxShared

struct WeekPickerAndCalendarSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let selectedWeek: Int32
    let currentRealWeek: Int32?
    let calendarState: CalendarCalibrationState?
    let selectedTerm: AcademicTerm
    let onSelectWeek: (Int32) -> Void
    let onJumpToday: () -> Void
    let onSelectTerm: (Int32, String) -> Void
    let onCalibrateCurrentWeek: (Int32) -> Void
    let onSetStartMonday: (String) -> Void
    let onResetCalendar: () -> Void

    @State private var showExtendedWeeks = false
    @State private var calibrateWeekDraft: Int = 1
    @State private var startDateDraft = ""
    @State private var showAdvancedDate = false

    private let gridColumns = Array(repeating: GridItem(.flexible(), spacing: UjsSpacing.sm), count: 5)

    var body: some View {
        let totalWeeks = min(30, max(20, Int(calendarState?.totalWeeks ?? 20)))
        let visibleWeekCount = (showExtendedWeeks || Int(selectedWeek) > totalWeeks) ? 30 : totalWeeks

        NavigationStack {
            Form {
                Section {
                    LazyVGrid(columns: gridColumns, spacing: UjsSpacing.sm) {
                        ForEach(1...visibleWeekCount, id: \.self) { week in
                            let isSelected = Int32(week) == selectedWeek
                            let isReal = Int32(week) == currentRealWeek
                            Button {
                                onSelectWeek(Int32(week))
                                dismiss()
                            } label: {
                                VStack(spacing: UjsSpacing.xs) {
                                    Text("第\(week)周")
                                        .font(.caption.weight(isSelected || isReal ? .semibold : .regular))
                                        .monospacedDigit()
                                    if isReal {
                                        Text("本周")
                                            .font(.caption2)
                                    }
                                }
                                .foregroundStyle(
                                    isSelected
                                        ? Color.white
                                        : (isReal ? Color.accentColor : .primary)
                                )
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                .background(
                                    isSelected
                                        ? Color.accentColor
                                        : (isReal ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary),
                                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)

                    if !showExtendedWeeks && visibleWeekCount < 30 {
                        Button("展开第 \(totalWeeks + 1)–30 周") {
                            showExtendedWeeks = true
                        }
                        .monospacedDigit()
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("快速切换周次")
                } footer: {
                    Text(academicCalendarSummary(calendarState))
                        .monospacedDigit()
                }

                Section("学年学期") {
                    ForEach(curatedAcademicTermOptions) { option in
                        let isCurrent = option.year == selectedTerm.academicYear && option.code == selectedTerm.semesterCode
                        Button {
                            onSelectTerm(option.year, option.code)
                            dismiss()
                        } label: {
                            HStack {
                                Text(option.label)
                                    .monospacedDigit()
                                    .foregroundStyle(.primary)
                                Spacer()
                                if isCurrent {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(.tint)
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                }

                Section {
                    LabeledContent("第 1 周周一") {
                        Text(calendarState?.firstMondayIso ?? "待确定")
                            .monospacedDigit()
                    }
                    LabeledContent("校历来源", value: academicCalendarSourceLabel(calendarState?.source))

                    Stepper(value: $calibrateWeekDraft, in: 1...30) {
                        Text("设今天所在周为：第 \(calibrateWeekDraft) 周")
                            .monospacedDigit()
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)

                    Button("应用当前周校准") {
                        onCalibrateCurrentWeek(Int32(calibrateWeekDraft))
                        dismiss()
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)

                    DisclosureGroup("按开学首周一日期校准", isExpanded: $showAdvancedDate) {
                        TextField("YYYY-MM-DD", text: $startDateDraft)
                            .monospacedDigit()
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .frame(minHeight: UjsTouchTarget.minimum)
                        Button("保存首周一日期") {
                            onSetStartMonday(startDateDraft.trimmingCharacters(in: .whitespacesAndNewlines))
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    if calendarState?.source == .userCalibrated {
                        Button("恢复默认校历", role: .destructive) {
                            onResetCalendar()
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("校历校准")
                }
            }
            .navigationTitle("周次与校历")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(currentRealWeek.map { "回第 \($0) 周" } ?? "推荐周") {
                        onJumpToday()
                        dismiss()
                    }
                    .monospacedDigit()
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .onAppear {
                calibrateWeekDraft = Int(currentRealWeek ?? selectedWeek)
                startDateDraft = calendarState?.firstMondayIso ?? ""
            }
        }
    }
}
