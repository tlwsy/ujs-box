import SwiftUI
@preconcurrency import UJSBoxShared

func formatGradesEvaluationTermsSummary(_ affectedTerms: [String]) -> String? {
    var seen = Set<String>()
    let clean = affectedTerms
        .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        .filter { !$0.isEmpty && seen.insert($0).inserted }
    guard !clean.isEmpty else { return nil }
    if clean.count <= 2 {
        return clean.joined(separator: "、")
    }
    return "\(clean.prefix(2).joined(separator: "、")) 等 \(clean.count) 个学期"
}

struct GradeWatchSessionExpiredCardView: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @Namespace private var actionNamespace

    let onOpenAuthSheet: () -> Void
    let onOpenWatchSettings: () -> Void

    private var actionLayout: AnyLayout {
        typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: UjsSpacing.sm))
            : AnyLayout(HStackLayout(spacing: UjsSpacing.sm))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .top, spacing: UjsSpacing.sm) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.subheadline)
                    .foregroundStyle(UjsSemanticColors.dangerTint)
                Text("出分提醒已暂停 · 教务会话已失效")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
            }
            Text("当前登录状态已过期，后台已停止检测新成绩。重新登录统一身份认证后将自动恢复出分提醒。")
                .font(.footnote)
                .foregroundStyle(.secondary)
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                actionLayout {
                    Button(action: onOpenAuthSheet) {
                        Text("去重新登录")
                            .font(.footnote.weight(.semibold))
                            .frame(maxWidth: typeSize.isAccessibilitySize ? .infinity : nil, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)
                    .ujsGlassEffectID("grade-watch-reauth", in: actionNamespace)

                    Button(action: onOpenWatchSettings) {
                        Text("提醒设置")
                            .font(.footnote.weight(.medium))
                            .frame(maxWidth: typeSize.isAccessibilitySize ? .infinity : nil, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)
                    .ujsGlassEffectID("grade-watch-settings", in: actionNamespace)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.dangerTint.opacity(0.12),
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .overlay {
            RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                .strokeBorder(UjsSemanticColors.dangerTint.opacity(0.28), lineWidth: 1)
        }
    }
}

struct NewGradesReleasedBannerView: View {
    let recentNewGrades: [GradeReleaseItem]
    let unseenCount: Int
    let onAcknowledge: () -> Void

    private var previewNames: String {
        var seen = Set<String>()
        return recentNewGrades
            .map(\.courseName)
            .filter { !$0.isEmpty && seen.insert($0).inserted }
            .prefix(2)
            .joined(separator: "、")
    }

    var body: some View {
        HStack(spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("新出分 \(unseenCount) 门课程")
                    .font(.subheadline.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(.primary)
                if !previewNames.isEmpty {
                    Text(unseenCount > 2 ? "\(previewNames) 等已高亮标出" : "\(previewNames) 已高亮标出")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 0)
            Button(action: onAcknowledge) {
                Text("知道了")
                    .font(.footnote.weight(.semibold))
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: false)
        }
        .padding(UjsSpacing.lg)
        .background(
            Color.accentColor.opacity(0.12),
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }
}

struct GradeEvaluationNoticeCardView: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @Namespace private var actionNamespace

    let notice: GradeEvaluationNotice
    let syncTimeLabel: String?
    let isRefreshing: Bool
    let onOpenEvaluationPortal: () -> Void
    let onRefreshGrades: () -> Void

    private var actionLayout: AnyLayout {
        typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: UjsSpacing.sm))
            : AnyLayout(HStackLayout(spacing: UjsSpacing.sm))
    }

    private var titleText: String {
        if let terms = formatGradesEvaluationTermsSummary(notice.affectedTerms) {
            return "\(terms) 尚未完成教学质量评价"
        }
        return "尚未完成教学质量评价"
    }

    private var descriptionText: String {
        if notice.preservedCachedGrades {
            if let syncTimeLabel {
                return "教务系统提示未完全评价，暂未开放对应成绩查询；已为你保留本地已有成绩（\(syncTimeLabel)同步）。请前往本科教务系统完成教学质量评价后再刷新查看。"
            }
            return "教务系统提示未完全评价，暂未开放对应成绩查询；已为你保留本地已有成绩。请前往本科教务系统完成教学质量评价后再刷新查看。"
        }
        if notice.queryBlocked {
            return "教务系统提示未完全评价，对应学期成绩暂未开放查询。请前往本科教务系统完成全部课程的教学质量评价后再刷新查看。"
        }
        return "教务系统提示存在未完全评价课程，可能会影响本学期成绩显示。请前往本科教务系统完成教学质量评价后再刷新查看。"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .top, spacing: UjsSpacing.sm) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.subheadline)
                    .foregroundStyle(UjsSemanticColors.warningTint)
                Text(titleText)
                    .font(.subheadline.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(.primary)
            }

            Text(descriptionText)
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(.secondary)

            UjsGlassContainer(spacing: UjsSpacing.sm) {
                actionLayout {
                    Button(action: onOpenEvaluationPortal) {
                        Label("前往教务评教", systemImage: "arrow.up.right.square")
                            .font(.footnote.weight(.semibold))
                            .frame(maxWidth: typeSize.isAccessibilitySize ? .infinity : nil, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)
                    .ujsGlassEffectID("eval-notice-open", in: actionNamespace)

                    Button(action: onRefreshGrades) {
                        Text(isRefreshing ? "刷新中" : "刷新成绩")
                            .font(.footnote.weight(.medium))
                            .frame(maxWidth: typeSize.isAccessibilitySize ? .infinity : nil, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)
                    .ujsGlassEffectID("eval-notice-refresh", in: actionNamespace)
                    .disabled(isRefreshing)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.warningTint.opacity(0.12),
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .overlay {
            RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                .strokeBorder(UjsSemanticColors.warningTint.opacity(0.28), lineWidth: 1)
        }
    }
}

struct GradesGpaOverviewCardView: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var comparing = false
    let scopeLabel: String
    let summary: AutoGpaSummary
    let attemptPolicy: GpaAttemptPolicy
    let auditSource: AuditClassificationSource
    let isCustomGpaMode: Bool
    let onOpenControls: () -> Void
    let onToggleCustomMode: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("成绩概览")
                        .font(.headline)
                        .foregroundStyle(.primary)
                    Text("统计范围：\(scopeLabel)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button(action: onOpenControls) {
                    HStack(spacing: UjsSpacing.xs) {
                        Text(gradesAttemptPolicyShortLabel(attemptPolicy))
                            .font(.caption.weight(.semibold))
                        Image(systemName: "chevron.down")
                            .font(.caption2.weight(.semibold))
                    }
                    .foregroundStyle(Color.accentColor)
                    .padding(.horizontal, UjsSpacing.md)
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .background(Color.accentColor.opacity(0.14), in: Capsule())
                }
                .buttonStyle(.plain)
            }

            let metrics = summary.allCourses
            let columns = typeSize >= .xxLarge ? 1 : 3
            LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: columns), spacing: UjsSpacing.md) {
                metric("平均绩点", value: formatGradesGpa(metrics.gpa?.doubleValue), highlighted: true)
                metric("加权均分", value: formatWeightedAverage(metrics.weightedAverage?.doubleValue))
                metric("已修学分", value: formatGradesCredit(summary.earnedCredits))
            }
            .privacySensitive()
            Text("""
                GPA 计入 \(metrics.countedCourseCount) 门 · \(formatGradesCredit(metrics.totalCredits)) 学分
                均分仅取其中 \(metrics.numericCourseCount) 条有效百分制成绩，按学分加权。
                已修学分按通过的课程去重，含「通过」「合格」。
                """)
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .privacySensitive()
            DisclosureGroup(isExpanded: $comparing) {
                comparison("全部已修", metrics)
                comparison("去除其他", summary.excludingOther)
                comparison("去除其他及校选", summary.excludingOtherAndSchoolElective)
            } label: {
                Text("对比 GPA 统计口径").font(.subheadline.weight(.medium))
                    .frame(minHeight: UjsTouchTarget.minimum)
            }

            if summary.allCourses.excludedNoGpaCount > 0 {
                Text("另有 \(summary.allCourses.excludedNoGpaCount) 门无绩点/两级制或 0 学分课程未纳入 GPA 计算")
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }

            if auditSource == .fallbackKeywordOnly {
                Text("暂未同步到学业情况计划外清单，「其他课程」当前按关键词兜底，可刷新或使用自定义算分微调。")
                    .font(.caption)
                    .foregroundStyle(UjsSemanticColors.warningTint)
                    .padding(.horizontal, UjsSpacing.md)
                    .padding(.vertical, UjsSpacing.sm)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        UjsSemanticColors.warningTint.opacity(0.12),
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )
            }

            Button(action: onToggleCustomMode) {
                Label(
                    isCustomGpaMode ? "退出自定义算分" : "自定义计算 GPA（单选 / 剔除课程）",
                    systemImage: isCustomGpaMode ? "xmark.circle" : "plus.forwardslash.minus"
                )
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: !isCustomGpaMode)
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func metric(_ name: String, value: String, highlighted: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text(name).font(.caption).foregroundStyle(.secondary)
            Text(value).font(.title2.bold()).monospacedDigit()
                .foregroundStyle(highlighted ? Color.accentColor : .primary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func comparison(_ title: String, _ value: GpaMetrics) -> some View {
        LabeledContent(title) {
            VStack(alignment: .trailing, spacing: UjsSpacing.xs) {
                Text(formatGradesGpa(value.gpa?.doubleValue)).font(.headline)
                Text("\(value.countedCourseCount) 门 · \(formatGradesCredit(value.totalCredits)) 学分").font(.caption)
            }
            .monospacedDigit()
        }
        .font(.subheadline)
        .padding(.vertical, UjsSpacing.sm)
    }
}

struct GradeRowCardView: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    private var rowLayout: AnyLayout {
        typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: UjsSpacing.sm))
            : AnyLayout(HStackLayout(spacing: UjsSpacing.md))
    }

    let row: DisplayedGradeItem
    let isCustomGpaMode: Bool
    let showTermInRow: Bool
    var isFocused: Bool = false
    let onToggleSelect: () -> Void

    var body: some View {
        let grade = row.item
        let rowBody = rowLayout {
            if isCustomGpaMode {
                Image(systemName: row.isSelectedForCustomGpa ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(
                        !row.isEligibleForGpa
                            ? Color.secondary.opacity(0.4)
                            : (row.isSelectedForCustomGpa ? Color.accentColor : .secondary)
                    )
            }

            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(grade.courseName)
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.leading)

                let tags = buildTags()
                if !tags.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: UjsSpacing.xs) {
                            ForEach(Array(tags.enumerated()), id: \.offset) { _, tag in
                                Text(tag.text)
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(tag.foreground)
                                    .padding(.horizontal, UjsSpacing.sm)
                                    .padding(.vertical, UjsSpacing.xs)
                                    .background(
                                        tag.background,
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                        }
                    }
                }

                let metaParts: [String] = [
                    showTermInRow ? grade.termLabel : "",
                    "学分 \(formatGradesCredit(grade.credit))",
                    row.isEligibleForGpa ? (row.statusNote ?? "") : "",
                ].filter { !$0.isEmpty }
                Text(metaParts.joined(separator: " · "))
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }

            if !typeSize.isAccessibilitySize { Spacer(minLength: UjsSpacing.xs) }

            VStack(alignment: typeSize.isAccessibilitySize ? .leading : .trailing, spacing: UjsSpacing.xs) {
                Text(grade.scoreText.isEmpty ? "—" : grade.scoreText)
                    .font(.title3.bold())
                    .monospacedDigit()
                    .foregroundStyle(grade.isPassed ? Color.accentColor : UjsSemanticColors.dangerTint)
                if let gp = grade.gradePoint?.doubleValue {
                    Text(String(format: "绩点 %.2f", gp))
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                } else {
                    Text("无绩点")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .overlay {
            if (isCustomGpaMode && row.isSelectedForCustomGpa) || row.isNewlyReleased || isFocused {
                RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    .strokeBorder(Color.accentColor, lineWidth: 1)
            }
        }
        .opacity(isCustomGpaMode && !row.isEligibleForGpa ? 0.55 : 1.0)

        if isCustomGpaMode && row.isEligibleForGpa {
            Button(action: onToggleSelect) {
                rowBody
            }
            .buttonStyle(.plain)
        } else {
            rowBody
        }
    }

    private func buildTags() -> [(text: String, foreground: Color, background: Color)] {
        let grade = row.item
        var result: [(String, Color, Color)] = []
        if row.isNewlyReleased {
            result.append(("新出分", Color.accentColor, Color.accentColor.opacity(0.16)))
        }
        if !grade.courseNature.isEmpty {
            result.append((grade.courseNature, .secondary, UjsSemanticColors.surfaceTertiary))
        }
        if !grade.courseCategory.isEmpty && grade.courseCategory != grade.courseNature {
            result.append((grade.courseCategory, .secondary, UjsSemanticColors.surfaceTertiary))
        }
        if row.effectiveIsOutsidePlanOther {
            result.append(("其他课程", UjsSemanticColors.warningTint, UjsSemanticColors.warningTint.opacity(0.14)))
        }
        if row.effectiveIsSchoolElective && !grade.courseNature.contains("校选") {
            result.append(("校选课", Color.accentColor, Color.accentColor.opacity(0.14)))
        }
        if GradeGpaCalculator.shared.isRetakeOrMakeup(examNature: grade.examNature) {
            result.append((grade.examNature, UjsSemanticColors.warningTint, UjsSemanticColors.warningTint.opacity(0.14)))
        }
        if !row.isEligibleForGpa {
            result.append((grade.isInvalidated ? "已作废" : "不计绩点", .secondary, UjsSemanticColors.surfaceTertiary))
        }
        return result
    }
}
