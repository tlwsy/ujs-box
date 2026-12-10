import SwiftUI
@preconcurrency import UJSBoxShared

private struct SelectedCourseItem: Identifiable {
    let course: CourseBlockSummary
    var id: String { course.courseId }
}

struct AcademicTabView: View {
    @Environment(UjsSession.self) private var session
    @State private var uiState: AcademicUiState?
    @State private var selectedCourse: SelectedCourseItem?
    @State private var weekChangeTrigger = 0

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .empty:
                    UjsEmptyStateView(
                        systemImage: "calendar",
                        title: "本周暂无课程",
                        description: "连接校内教务后将在此展示本周课表，当前可使用右上角调试按钮预览各状态。",
                        actionTitle: "加载示例课表"
                    ) {
                        session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .content))
                    }
                case .error(let err):
                    UjsErrorStateView(error: err.error) {
                        session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                    }
                case .vpnConflict(let conflict):
                    UjsVpnConflictStateView(
                        error: conflict.error,
                        onRetry: {
                            session.academicViewModel.onEvent(event: AcademicUiEventRetryAfterVpnConflict.shared)
                        },
                        onIgnoreAndContinue: {
                            session.academicViewModel.onEvent(event: AcademicUiEventIgnoreVpnConflictAndRetry.shared)
                        }
                    )
                case .content(let content):
                    AcademicContentListView(
                        content: content,
                        onSelectCourse: { selectedCourse = SelectedCourseItem(course: $0) },
                        onPreviousWeek: {
                            let target = max(1, Int(content.selectedWeek) - 1)
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectWeek(week: Int32(target)))
                            weekChangeTrigger += 1
                        },
                        onJumpToday: {
                            session.academicViewModel.onEvent(event: AcademicUiEventJumpToToday.shared)
                            weekChangeTrigger += 1
                        },
                        onNextWeek: {
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectWeek(week: content.selectedWeek + 1))
                            weekChangeTrigger += 1
                        }
                    )
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .task {
            for await next in session.academicViewModel.state {
                uiState = next
            }
        }
        .sensoryFeedback(.selection, trigger: weekChangeTrigger)
        .sheet(item: $selectedCourse) { item in
            CourseDetailSheetView(course: item.course)
                .presentationDetents([.medium])
        }
    }
}

private struct AcademicContentListView: View {
    let content: AcademicUiStateContent
    let onSelectCourse: (CourseBlockSummary) -> Void
    let onPreviousWeek: () -> Void
    let onJumpToday: () -> Void
    let onNextWeek: () -> Void

    var body: some View {
        ScrollView {
            LazyVStack(spacing: UjsSpacing.md) {
                ForEach(Array(content.courses.enumerated()), id: \.element.courseId) { index, course in
                    let tone = UjsSemanticColors.courseTones[index % UjsSemanticColors.courseTones.count]
                    Button {
                        onSelectCourse(course)
                    } label: {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(course.title)
                                .font(.headline)
                                .foregroundStyle(.primary)

                            HStack {
                                Text(course.room)
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("周\(weekdayName(course.weekday)) · 第\(course.firstPeriod)-\(course.firstPeriod + course.periodCount - 1)节")
                                    .font(.footnote)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                        .padding(UjsSpacing.lg)
                        .background(
                            tone,
                            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(UjsSpacing.lg)
        }
        .ujsBottomBar {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                HStack(spacing: UjsSpacing.md) {
                    Button(action: onPreviousWeek) {
                        Image(systemName: "chevron.left")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("上一周")
                    .ujsGlassButton(prominent: false)
                    .disabled(content.selectedWeek <= 1)

                    Text("第 \(content.selectedWeek) 周")
                        .font(.subheadline.weight(.semibold))
                        .monospacedDigit()
                        .padding(.horizontal, UjsSpacing.lg)
                        .padding(.vertical, UjsSpacing.md)
                        .ujsGlassSurface()

                    Button(action: onJumpToday) {
                        Text("本周")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)

                    Button(action: onNextWeek) {
                        Image(systemName: "chevron.right")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("下一周")
                    .ujsGlassButton(prominent: false)
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)
            }
        }
    }
}

private struct CourseDetailSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let course: CourseBlockSummary

    var body: some View {
        NavigationStack {
            Form {
                Section("课程详情") {
                    LabeledContent("课程", value: course.title)
                    LabeledContent("地点", value: course.room)
                    LabeledContent("时间") {
                        Text("周\(weekdayName(course.weekday)) 第\(course.firstPeriod)-\(course.firstPeriod + course.periodCount - 1)节")
                            .monospacedDigit()
                    }
                }
            }
            .navigationTitle("课程信息")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

private func weekdayName(_ weekday: Int32) -> String {
    switch weekday {
    case 1: return "一"
    case 2: return "二"
    case 3: return "三"
    case 4: return "四"
    case 5: return "五"
    case 6: return "六"
    case 7: return "日"
    default: return "\(weekday)"
    }
}
