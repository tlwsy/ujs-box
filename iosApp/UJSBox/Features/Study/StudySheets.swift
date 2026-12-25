import SwiftUI
@preconcurrency import UJSBoxShared

struct StudyDatePickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var date: Date
    let onConfirm: (String) -> Void

    init(currentIso: String, onConfirm: @escaping (String) -> Void) {
        _date = State(initialValue: StudyDateFormatting.parseIsoDate(currentIso) ?? Date())
        self.onConfirm = onConfirm
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: UjsSpacing.lg) {
                DatePicker("选择日期", selection: $date, displayedComponents: .date)
                    .datePickerStyle(.graphical)
                    .environment(\.timeZone, StudyDateFormatting.campusTimeZone)
                    .environment(\.calendar, StudyDateFormatting.campusCalendar)
                    .padding(.horizontal, UjsSpacing.lg)
                Spacer(minLength: 0)
            }
            .navigationTitle("选择查询日期")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("确定") {
                        onConfirm(StudyDateFormatting.formatIsoDate(date))
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

struct StudyPeriodPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let selectedPeriods: Set<Int>
    let month: Int32
    let onToggle: (Int) -> Void

    private let columns = [GridItem(.adaptive(minimum: 120), spacing: UjsSpacing.sm)]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    Text("至少保留 1 节，可自由组合任意节次。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    LazyVGrid(columns: columns, spacing: UjsSpacing.sm) {
                        ForEach(1...11, id: \.self) { period in
                            let slot = UjsClassSchedule.shared.slotForCourse(
                                firstPeriod: Int32(period),
                                periodCount: 1,
                                room: "",
                                month: month
                            )
                            let title = slot.map { "第\(period)节 (\($0.startText))" } ?? "第\(period)节"
                            let selected = selectedPeriods.contains(period)
                            Button {
                                onToggle(period)
                            } label: {
                                Text(title)
                                    .font(.subheadline.weight(selected ? .semibold : .regular))
                                    .monospacedDigit()
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    .foregroundStyle(selected ? Color.accentColor : Color.primary)
                                    .background(
                                        selected ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceSecondary,
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle("选择自习节次")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
