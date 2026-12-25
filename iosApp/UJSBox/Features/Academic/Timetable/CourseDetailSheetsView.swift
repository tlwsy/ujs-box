import SwiftUI
@preconcurrency import UJSBoxShared

struct CourseDetailSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session

    let item: RenderedCourseItem
    let selectedWeek: Int32
    let allCourses: [CourseBlockSummary]
    let overlay: TimetableOverlayStoreData
    let semesterLabel: String
    let onOpenSingleWeekOverride: (RenderedCourseItem, Int32) -> Void
    let onOpenStyleOverride: (RenderedCourseItem) -> Void
    let onQuickUndoCancel: (RenderedCourseItem, Int32) -> Void
    let onClearAllOverrides: (String) -> Void
    let onEditCustomCourse: (CustomCourseEntry) -> Void
    let onDeleteCustomCourse: (String) -> Void

    var body: some View {
        let course = item.course
        let targetWeek = item.effectiveSourceWeek?.int32Value ?? selectedWeek
        let customEntry = item.customCourseId.flatMap { id in
            overlay.customCourses.first { $0.id == id }
        }
        let usesExactCustomClock = customEntry?.customStartMinute != nil && customEntry?.customEndMinute != nil
        let month = UjsClassSchedule.shared.currentShanghaiMonth()
        let slot = item.clockSlot ?? UjsClassSchedule.shared.slotForCourse(
            firstPeriod: course.firstPeriod,
            periodCount: course.periodCount,
            room: course.room,
            month: month
        )
        let staggerBadge = item.staggerBadge
        let staggerExplanation: String? = (item.origin == .exam || usesExactCustomClock)
            ? nil
            : UjsClassSchedule.shared.staggerExplanation(
                firstPeriod: course.firstPeriod,
                periodCount: course.periodCount,
                room: course.room,
                month: month
            )
        let liveWindow: CourseLiveWindow? = (item.origin == .exam || item.kind == .cancelled)
            ? nil
            : UjsClassSchedule.shared.windowForCourseToday(
                course: course,
                nowEpochSeconds: Int64(Date().timeIntervalSince1970)
            )
        let isTracked = session.liveActivities.activeCourseId == course.courseId
        let isActiveThisWeek = item.kind == .active || item.kind == .exam
        let creditText = formatAcademicCredit(course.credit?.doubleValue)
        let transitions: [String] = (item.origin == .official && item.kind == .active)
            ? findCourseTransitions(
                target: course,
                selectedWeek: targetWeek,
                allCourses: allCourses,
                month: month
            )
            : []

        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        Text(item.origin == .exam ? (item.examItem?.courseName ?? course.title) : course.title)
                            .font(.title3.weight(.semibold))
                            .strikethrough(item.kind == .cancelled)
                            .foregroundStyle(.primary)

                        if item.origin == .official && item.originalTitle != course.title {
                            Text("原教务课名：\(item.originalTitle)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: UjsSpacing.sm) {
                                if item.origin == .exam {
                                    AcademicDetailBadgePill(text: "考试日程", highlighted: true, tint: UjsSemanticColors.examTint)
                                } else if item.kind == .cancelled {
                                    AcademicDetailBadgePill(text: "第 \(targetWeek) 周已停课", highlighted: true, tint: UjsSemanticColors.warningTint)
                                } else if item.origin == .custom {
                                    AcademicDetailBadgePill(
                                        text: customEntry?.specificDateIso.map { "单次日程 · \($0)" } ?? "自定义课程",
                                        highlighted: true
                                    )
                                } else {
                                    AcademicDetailBadgePill(
                                        text: isActiveThisWeek ? "第 \(targetWeek) 周上课" : "第 \(targetWeek) 周无课",
                                        highlighted: isActiveThisWeek
                                    )
                                }
                                if item.isRescheduled {
                                    AcademicDetailBadgePill(text: "已临时调课", highlighted: true, tint: UjsSemanticColors.warningTint)
                                }
                                if let creditText {
                                    AcademicDetailBadgePill(text: "\(creditText) 学分", highlighted: true)
                                }
                                if let staggerBadge {
                                    AcademicDetailBadgePill(text: "错峰 \(staggerBadge)", highlighted: true)
                                }
                            }
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }

                if item.origin == .exam, let exam = item.examItem {
                    Section("考试详情") {
                        LabeledContent("时间") {
                            Text(exam.examTimeText.isEmpty ? "时间待定" : exam.examTimeText)
                                .monospacedDigit()
                        }
                        LabeledContent("地点", value: exam.location.isEmpty ? "地点待定" : exam.location)
                        if !exam.seatNumber.isEmpty {
                            LabeledContent("座位号") {
                                Text(exam.seatNumber)
                                    .monospacedDigit()
                            }
                        }
                        if !exam.termLabel.isEmpty {
                            LabeledContent("学期") {
                                Text(exam.termLabel)
                                    .monospacedDigit()
                            }
                        }
                    }
                } else {
                    Section("课程详情") {
                        LabeledContent("地点", value: course.room.isEmpty ? "待定" : course.room)
                        if item.origin == .official && !item.originalRoom.isEmpty && item.originalRoom != course.room {
                            LabeledContent("原教务教室", value: item.originalRoom)
                        }
                        LabeledContent("时间") {
                            let periodText = formatAcademicPeriodRange(
                                course.weekday,
                                firstPeriod: course.firstPeriod,
                                periodCount: course.periodCount
                            )
                            let clockText = slot.map { " · \($0.startText)–\($0.endText)" } ?? ""
                            Text("\(periodText)\(clockText)")
                                .monospacedDigit()
                        }
                        if let creditText {
                            LabeledContent("学分") {
                                Text("\(creditText) 学分")
                                    .monospacedDigit()
                            }
                        }
                        if !course.teacher.isEmpty {
                            LabeledContent("教师", value: course.teacher)
                        }
                        if let specificDate = customEntry?.specificDateIso {
                            LabeledContent("日期") {
                                Text(specificDate)
                                    .monospacedDigit()
                            }
                        } else if !course.weeksLabel.isEmpty {
                            LabeledContent("周次") {
                                Text(course.weeksLabel)
                                    .monospacedDigit()
                            }
                        }
                    }
                }

                if let noteText = item.note, !noteText.isEmpty {
                    Section(item.origin == .exam ? "考场座位" : "随堂备忘") {
                        Text(noteText)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                    }
                }

                if let staggerExplanation {
                    Section("江大错峰作息说明") {
                        Label(staggerExplanation, systemImage: "clock")
                            .font(.subheadline)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }

                if !transitions.isEmpty {
                    Section("跨楼换乘提示") {
                        ForEach(transitions, id: \.self) { hint in
                            Label(hint, systemImage: "figure.walk")
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(UjsSemanticColors.warningTint)
                        }
                    }
                }

                if !course.weeks.isEmpty && item.origin != .exam {
                    Section("学期周次分布（共 \(Set(course.weeks.map { $0.int32Value }).count) 周）") {
                        CourseWeeksMatrixView(
                            activeWeeks: Set(course.weeks.map { Int($0.int32Value) }),
                            selectedWeek: Int(targetWeek)
                        )
                    }
                }

                switch item.origin {
                case .official:
                    Section {
                        if item.kind == .cancelled {
                            Button {
                                onQuickUndoCancel(item, targetWeek)
                                dismiss()
                            } label: {
                                Label("一键撤销第 \(targetWeek) 周停课", systemImage: "arrow.uturn.backward")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                        }

                        Button {
                            onOpenSingleWeekOverride(item, targetWeek)
                        } label: {
                            Label("第 \(targetWeek) 周临时调整（换教室 / 停课 / 调课 / 备忘）", systemImage: "calendar.badge.clock")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                        }

                        Button {
                            onOpenStyleOverride(item)
                        } label: {
                            Label("自定义简称、配色与整课备注", systemImage: "pencil")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                        }

                        if item.hasOverride, let key = item.targetCourseKey {
                            Button("恢复教务默认", role: .destructive) {
                                onClearAllOverrides(key)
                                dismiss()
                            }
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                    } header: {
                        Text("本地课表调整")
                    } footer: {
                        Text("所有调整保存在本地叠加层，重新同步教务数据不会丢失。")
                    }

                case .custom:
                    if let customEntry {
                        Section("自定义日程管理") {
                            Button {
                                onEditCustomCourse(customEntry)
                            } label: {
                                Label("编辑该日程", systemImage: "pencil")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                            }
                            Button("删除该日程", role: .destructive) {
                                onDeleteCustomCourse(customEntry.id)
                                dismiss()
                            }
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                    }

                case .exam:
                    Section {
                        Text("考试日程由教务考试安排自动投影，可在「课表设置 → 叠加显示考试周日程」中随时开启或关闭。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }

                if let liveWindow {
                    Section {
                        Button {
                            session.liveActivities.toggleCourseActivity(
                                window: liveWindow,
                                semesterLabel: semesterLabel,
                                timeRangeText: slot.map { "\($0.startText)-\($0.endText)" },
                                staggerBadge: staggerBadge,
                                transitionHint: transitions.first
                            )
                        } label: {
                            Label(
                                isTracked ? "结束课程灵动岛" : "发送到灵动岛（今日倒计时）",
                                systemImage: isTracked ? "pin.slash" : "pin"
                            )
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)

                        if let notice = session.liveActivities.courseActivityNotice {
                            Text(notice)
                                .font(.footnote)
                                .foregroundStyle(UjsSemanticColors.warningTint)
                        }
                    } header: {
                        Text("灵动岛实时倒计时")
                    } footer: {
                        Text("按今日江苏大学作息时间使用系统原生计时器在锁屏与灵动岛显示，无需后台轮询。")
                    }
                }
            }
            .navigationTitle(item.origin == .exam ? "考试信息" : "课程信息")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}


struct AcademicOverlappingCoursesSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let items: [RenderedCourseItem]
    let onChoose: (RenderedCourseItem) -> Void

    var body: some View {
        NavigationStack {
            List {
                ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                    let course = item.course
                    let isGhost = item.kind == .ghost
                    let isCancelled = item.kind == .cancelled
                    let isExam = item.kind == .exam
                    let creditText = formatAcademicCredit(course.credit?.doubleValue)
                    let badgeText: String = {
                        if isExam { return "考试" }
                        if isCancelled { return "已停课" }
                        if isGhost { return "非本周" }
                        if item.origin == .custom { return "自定义" }
                        if item.isRescheduled { return "已调课" }
                        return "本周"
                    }()
                    let badgeTint: Color = {
                        if isExam { return UjsSemanticColors.examTint }
                        if isCancelled { return UjsSemanticColors.warningTint }
                        if isGhost { return .secondary }
                        return .accentColor
                    }()
                    Button {
                        onChoose(item)
                    } label: {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            HStack(spacing: UjsSpacing.sm) {
                                Text(course.title)
                                    .font(.headline)
                                    .strikethrough(isCancelled)
                                    .foregroundStyle(isGhost || isCancelled ? .secondary : .primary)
                                    .lineLimit(1)
                                Spacer()
                                Text(badgeText)
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(badgeTint)
                                    .padding(.horizontal, UjsSpacing.sm)
                                    .padding(.vertical, UjsSpacing.xs)
                                    .background(
                                        isGhost ? UjsSemanticColors.surfaceSecondary : badgeTint.opacity(0.14),
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                            Text([
                                course.room.isEmpty ? "地点待定" : course.room,
                                item.clockSlot.map { "\($0.startText)–\($0.endText)" } ?? "",
                                item.staggerBadge.map { "错峰 \($0)" } ?? "",
                                item.note ?? "",
                                creditText.map { "\($0) 学分" } ?? "",
                                course.weeksLabel,
                            ].filter { !$0.isEmpty }.joined(separator: " · "))
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    }
                }
            }
            .navigationTitle("该时段日程（\(items.count)）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}
