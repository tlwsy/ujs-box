import SwiftUI
@preconcurrency import UJSBoxShared

struct GradesHeaderBarView: View {
    let gradesState: GradesUiState
    let isSearchOpen: Bool
    let onOpenScopePicker: () -> Void
    let onToggleCustomGpaMode: () -> Void
    let onToggleSearch: () -> Void
    let onOpenControls: () -> Void
    let onRefreshGrades: () -> Void

    private var isCustom: Bool { gradesState.isCustomGpaMode }

    var body: some View {
        HStack(spacing: UjsSpacing.sm) {
            Button(action: onOpenScopePicker) {
                HStack(spacing: UjsSpacing.xs) {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        HStack(spacing: UjsSpacing.xs) {
                            Text(gradesState.selectedScopeLabel)
                                .font(.headline)
                                .monospacedDigit()
                                .foregroundStyle(.primary)
                                .lineLimit(1)

                            if gradesState.isRefreshing || gradesState.isOfflineCached {
                                Text(gradesState.isRefreshing ? "同步中" : "本地")
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(gradesState.isRefreshing ? Color.accentColor : .secondary)
                                    .padding(.horizontal, UjsSpacing.xs)
                                    .background(
                                        gradesState.isRefreshing ? Color.accentColor.opacity(0.14) : UjsSemanticColors.surfaceTertiary,
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            }
                        }

                        Text(
                            gradesState.totalAllGradesCount > 0
                                ? "范围内 \(gradesState.totalCountInScope) 门 · \(gradesAttemptPolicyShortLabel(gradesState.attemptPolicy))"
                                : "独立于课表学期"
                        )
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    }

                    Image(systemName: "chevron.down")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, UjsSpacing.md)
                .padding(.vertical, UjsSpacing.xs)
                .frame(minHeight: UjsTouchTarget.minimum)
                .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("选择成绩统计范围")

            Spacer(minLength: UjsSpacing.xs)

            Button(action: onToggleSearch) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle((isSearchOpen || !gradesState.searchQuery.isEmpty) ? Color.accentColor : .primary)
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .accessibilityLabel("搜索成绩")

            Menu {
                Button("统计口径、筛选与排序", systemImage: "slider.horizontal.3", action: onOpenControls)
                Button(isCustom ? "退出自定义算分" : "自定义计算 GPA",
                       systemImage: "plus.forwardslash.minus", action: onToggleCustomGpaMode)
            } label: {
                Image(systemName: gradesState.hasActiveControlsOverride || isCustom ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .accessibilityLabel("算分、筛选与排序")

            Button(action: onRefreshGrades) {
                if gradesState.isRefreshing || gradesState.isLoading {
                    ProgressView()
                        .controlSize(.small)
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                } else {
                    Image(systemName: "arrow.clockwise")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
            }
            .disabled(gradesState.isRefreshing || gradesState.isLoading)
            .accessibilityLabel("刷新本科成绩")
        }
        .padding(.horizontal, UjsSpacing.lg)
        .padding(.top, UjsSpacing.xs)
    }
}

struct GradesPaneView: View {
    let gradesState: GradesUiState
    let isSearchOpen: Bool
    let onOpenControls: () -> Void
    let onOpenAuthSheet: () -> Void
    let onEvent: (AcademicUiEvent) -> Void

    @State private var selectionTrigger = 0
    @Namespace private var customBarNamespace

    var body: some View {
        let contentView = Group {
            if gradesState.isLoading {
                UjsLoadingSkeletonView()
            } else if let conflict = gradesState.vpnConflict {
                UjsVpnConflictStateView(
                    error: conflict,
                    onRetry: { onEvent(AcademicUiEventRetryGradesAfterVpnConflict.shared) },
                    onIgnoreAndContinue: { onEvent(AcademicUiEventIgnoreGradesVpnConflictAndRetry.shared) }
                )
            } else if let err = gradesState.error {
                if case .authExpired = onEnum(of: err) {
                    VStack(spacing: UjsSpacing.md) {
                        UjsErrorStateView(error: err, retryLabel: "去登录统一身份认证") {
                            onOpenAuthSheet()
                        }
                        Button {
                            onEvent(AcademicUiEventRefreshGrades.shared)
                        } label: {
                            Text("重试同步成绩")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                    }
                } else {
                    UjsErrorStateView(error: err) {
                        onEvent(AcademicUiEventRefreshGrades.shared)
                    }
                }
            } else if gradesState.totalAllGradesCount == 0 {
                ScrollView {
                    UjsEmptyStateView(
                        systemImage: "graduationcap",
                        title: "暂无已取得成绩",
                        description: "点击下方按钮同步本科至今全部成绩与学业情况分类，同步后支持离线查看与 GPA 计算。",
                        actionTitle: "同步本科成绩"
                    ) {
                        onEvent(AcademicUiEventRefreshGrades.shared)
                    }
                }
            } else {
                gradesContentBody
            }
        }

        contentView
            .sensoryFeedback(.selection, trigger: selectionTrigger)
            .ujsBottomBar {
                if gradesState.isCustomGpaMode {
                    UjsGlassContainer(spacing: UjsSpacing.sm) {
                        HStack(spacing: UjsSpacing.sm) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.sm) {
                                    Text("自定义 GPA")
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(.secondary)
                                    Text(formatGradesGpa(gradesState.customSummary.gpa?.doubleValue))
                                        .font(.title3.weight(.bold))
                                        .monospacedDigit()
                                        .foregroundStyle(Color.accentColor)
                                }
                                Text("已选 \(gradesState.customSummary.countedCourseCount) 门 · 共 \(formatGradesCredit(gradesState.customSummary.totalCredits)) 学分")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.vertical, UjsSpacing.sm)
                            .ujsGlassSurface(cornerRadius: nil, interactive: false)
                            .ujsGlassEffectID("grades-custom-summary", in: customBarNamespace)

                            Button {
                                onEvent(AcademicUiEventSetCustomGpaMode(enabled: false))
                                selectionTrigger += 1
                            } label: {
                                Text("完成")
                                    .font(.subheadline.weight(.semibold))
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: true)
                            .ujsGlassEffectID("grades-custom-done", in: customBarNamespace)
                        }
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.xs)
                }
            }
    }

    private var gradesContentBody: some View {
        let searchBinding = Binding<String>(
            get: { gradesState.searchQuery },
            set: { onEvent(AcademicUiEventSetGradeSearchQuery(query: $0)) }
        )

        return VStack(spacing: UjsSpacing.xs) {
            if isSearchOpen || !gradesState.searchQuery.isEmpty {
                HStack(spacing: UjsSpacing.sm) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                    TextField("搜索课程名、课程号或课程性质", text: searchBinding)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    if !gradesState.searchQuery.isEmpty {
                        Button {
                            onEvent(AcademicUiEventSetGradeSearchQuery(query: ""))
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("清空搜索")
                    }
                }
                .padding(.horizontal, UjsSpacing.md)
                .frame(minHeight: UjsTouchTarget.minimum)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
                .padding(.horizontal, UjsSpacing.lg)
            }

            if let notice = gradesState.inlineNotice, !notice.isEmpty {
                let syncLabel = formatGradesSyncTimestamp(gradesState.cachedAtEpochMillis?.int64Value)
                let copy = (gradesState.isOfflineCached ? syncLabel.map { "\(notice)（\($0)同步）" } : nil) ?? notice
                HStack {
                    Text(copy)
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                    Spacer()
                }
                .padding(.horizontal, UjsSpacing.md)
                .padding(.vertical, UjsSpacing.sm)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
                .padding(.horizontal, UjsSpacing.lg)
            }

            if gradesState.isCustomGpaMode {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: UjsSpacing.sm) {
                        presetChipButton("全选", preset: .selectAll)
                        presetChipButton("清空（单选）", preset: .clearAll)
                        presetChipButton("去除其他", preset: .excludeOther)
                        presetChipButton("去除其他+校选", preset: .excludeOtherAndSchoolElective)
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                }
                .padding(.vertical, UjsSpacing.xs)
            }

            ScrollView {
                LazyVStack(alignment: .leading, spacing: UjsSpacing.md) {
                    GradesGpaOverviewCardView(
                        scopeLabel: gradesState.selectedScopeLabel,
                        summary: gradesState.autoSummary,
                        attemptPolicy: gradesState.attemptPolicy,
                        auditSource: gradesState.auditSource,
                        isCustomGpaMode: gradesState.isCustomGpaMode,
                        onOpenControls: onOpenControls,
                        onToggleCustomMode: {
                            onEvent(AcademicUiEventSetCustomGpaMode(enabled: !gradesState.isCustomGpaMode))
                            selectionTrigger += 1
                        }
                    )

                    if gradesState.filterPreset != .all || !gradesState.searchQuery.isEmpty {
                        HStack {
                            Text("当前筛选：\(gradesFilterPresetLabel(gradesState.filterPreset)) · 显示 \(gradesState.filteredCount)/\(gradesState.totalCountInScope) 门")
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                            Spacer()
                            Button("重置") {
                                onEvent(AcademicUiEventSetGradeFilterPreset(preset: .all))
                                onEvent(AcademicUiEventSetGradeSearchQuery(query: ""))
                            }
                            .font(.footnote.weight(.semibold))
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }

                    if gradesState.groupedItems.isEmpty {
                        UjsEmptyStateView(
                            systemImage: "magnifyingglass",
                            title: "没有符合条件的成绩",
                            description: "可以清空搜索关键词或恢复为全部课程筛选。",
                            actionTitle: "重置筛选"
                        ) {
                            onEvent(AcademicUiEventSetGradeFilterPreset(preset: .all))
                            onEvent(AcademicUiEventSetGradeSearchQuery(query: ""))
                        }
                    } else {
                        ForEach(gradesState.groupedItems, id: \.groupKey) { group in
                            HStack(alignment: .firstTextBaseline) {
                                Text(group.termLabel)
                                    .font(.subheadline.weight(.semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(.primary)
                                Spacer()
                                Text("\(group.items.count)门 · \(formatGradesCredit(group.summary.totalCredits))学分 · GPA \(formatGradesGpa(group.summary.gpa?.doubleValue))")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.top, UjsSpacing.xs)

                            ForEach(group.items, id: \.recordKey) { row in
                                GradeRowCardView(
                                    row: row,
                                    isCustomGpaMode: gradesState.isCustomGpaMode,
                                    showTermInRow: gradesState.sortMode != .termDesc,
                                    onToggleSelect: {
                                        onEvent(AcademicUiEventToggleCustomGpaCourse(recordKey: row.recordKey))
                                        selectionTrigger += 1
                                    }
                                )
                            }
                        }
                    }
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.top, UjsSpacing.sm)
                .padding(.bottom, gradesState.isCustomGpaMode ? UjsSpacing.xxxl * 3 : UjsSpacing.xxl)
            }
        }
    }

    private func presetChipButton(_ title: String, preset: CustomGpaPreset) -> some View {
        Button {
            onEvent(AcademicUiEventApplyCustomGpaPreset(preset: preset))
            selectionTrigger += 1
        } label: {
            Text(title)
                .font(.footnote.weight(.medium))
                .foregroundStyle(.primary)
                .padding(.horizontal, UjsSpacing.md)
                .frame(minHeight: UjsTouchTarget.minimum)
                .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
        }
        .buttonStyle(.plain)
    }
}

private struct GradesGpaOverviewCardView: View {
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

private struct GradeRowCardView: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    private var rowLayout: AnyLayout {
        typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: UjsSpacing.sm))
            : AnyLayout(HStackLayout(spacing: UjsSpacing.md))
    }

    let row: DisplayedGradeItem
    let isCustomGpaMode: Bool
    let showTermInRow: Bool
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
            if isCustomGpaMode && row.isSelectedForCustomGpa {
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

private func formatWeightedAverage(_ average: Double?) -> String {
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

private func formatGradesSyncTimestamp(_ epochMillis: Int64?) -> String? {
    guard let epochMillis, epochMillis > 0 else { return nil }
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "zh_CN")
    formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
    formatter.dateFormat = "M月d日 HH:mm"
    return formatter.string(from: Date(timeIntervalSince1970: Double(epochMillis) / 1000.0))
}
