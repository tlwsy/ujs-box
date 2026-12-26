import SwiftUI
@preconcurrency import UJSBoxShared

struct GradesHeaderBarView: View {
    let gradesState: GradesUiState
    let isSearchOpen: Bool
    let onOpenScopePicker: () -> Void
    var onOpenGradeWatch: () -> Void = {}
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

                            if gradesState.isRefreshing {
                                Text("同步中")
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(Color.accentColor)
                                    .padding(.horizontal, UjsSpacing.xs)
                                    .background(
                                        Color.accentColor.opacity(0.14),
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            } else if gradesState.evaluationNotice != nil {
                                Text("待评教")
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(UjsSemanticColors.warningTint)
                                    .padding(.horizontal, UjsSpacing.xs)
                                    .background(
                                        UjsSemanticColors.warningTint.opacity(0.14),
                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                    )
                            } else if gradesState.isOfflineCached {
                                Text("本地")
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, UjsSpacing.xs)
                                    .background(
                                        UjsSemanticColors.surfaceTertiary,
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

            let watch = gradesState.gradeWatch
            let watchExpired = watch.settings.enabled && watch.status.phase == .sessionExpired
            let hasUnreadNew = !watch.status.unseenNewGradeKeys.isEmpty
            Button(action: onOpenGradeWatch) {
                Image(systemName: watchExpired ? "bell.slash.fill" : (hasUnreadNew ? "bell.badge.fill" : (watch.settings.enabled ? "bell.fill" : "bell")))
                    .foregroundStyle(watchExpired ? UjsSemanticColors.dangerTint : ((watch.settings.enabled || hasUnreadNew) ? Color.accentColor : .primary))
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .accessibilityLabel("出分提醒设置")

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
    var onOpenGradeWatch: () -> Void = {}
    let onOpenAuthSheet: () -> Void
    let onOpenEvaluationPortal: () -> Void
    let onEvent: (AcademicUiEvent) -> Void

    @State private var selectionTrigger = 0
    @Namespace private var customBarNamespace
    @Namespace private var emptyEvalNamespace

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
                if let evalNotice = gradesState.evaluationNotice {
                    let termsSummary = formatGradesEvaluationTermsSummary(evalNotice.affectedTerms)
                    let description = termsSummary.map {
                        "教务系统提示「\($0)」尚未完全评价，当前暂未开放成绩查询。请先前往本科教务系统完成全部课程的教学质量评价，完成后再返回刷新查看成绩。"
                    } ?? "教务系统提示当前存在未完成的教学质量评价，成绩暂未开放查询。请先前往本科教务系统完成全部课程的教学质量评价，完成后再返回刷新查看成绩。"
                    ScrollView {
                        VStack(spacing: UjsSpacing.md) {
                            let watch = gradesState.gradeWatch
                            if watch.settings.enabled && watch.status.phase == .sessionExpired {
                                GradeWatchSessionExpiredCardView(
                                    onOpenAuthSheet: onOpenAuthSheet,
                                    onOpenWatchSettings: onOpenGradeWatch
                                )
                                .padding(.horizontal, UjsSpacing.lg)
                                .padding(.top, UjsSpacing.sm)
                            }
                            ContentUnavailableView {
                                Label("需先完成教学质量评价", systemImage: "exclamationmark.triangle")
                            } description: {
                                Text(description)
                                    .monospacedDigit()
                            } actions: {
                                UjsGlassContainer(spacing: UjsSpacing.sm) {
                                    VStack(spacing: UjsSpacing.sm) {
                                        Button(action: onOpenEvaluationPortal) {
                                            Label("前往教务系统评教", systemImage: "arrow.up.right.square")
                                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                        }
                                        .ujsGlassButton(prominent: true)
                                        .ujsGlassEffectID("empty-eval-open", in: emptyEvalNamespace)

                                        Button {
                                            onEvent(AcademicUiEventRefreshGrades.shared)
                                        } label: {
                                            Text("已完成，重新查询")
                                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                        }
                                        .ujsGlassButton(prominent: false)
                                        .ujsGlassEffectID("empty-eval-refresh", in: emptyEvalNamespace)
                                    }
                                }
                            }
                            .padding(UjsSpacing.lg)
                        }
                    }
                } else {
                    ScrollView {
                        VStack(spacing: UjsSpacing.md) {
                            let watch = gradesState.gradeWatch
                            if watch.settings.enabled && watch.status.phase == .sessionExpired {
                                GradeWatchSessionExpiredCardView(
                                    onOpenAuthSheet: onOpenAuthSheet,
                                    onOpenWatchSettings: onOpenGradeWatch
                                )
                                .padding(.horizontal, UjsSpacing.lg)
                                .padding(.top, UjsSpacing.sm)
                            }
                            UjsEmptyStateView(
                                systemImage: "graduationcap",
                                title: "暂无已取得成绩",
                                description: "点击下方按钮同步本科至今全部成绩与学业情况分类，同步后支持离线查看与 GPA 计算。",
                                actionTitle: "同步本科成绩"
                            ) {
                                onEvent(AcademicUiEventRefreshGrades.shared)
                            }
                        }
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

            ScrollViewReader { proxy in
                let scrollTrigger = "\(gradesState.gradeWatch.focusedRecordKey ?? "")|\(gradesState.groupedItems.flatMap { $0.items.map(\.recordKey) }.joined(separator: ","))"
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: UjsSpacing.md) {
                        let watch = gradesState.gradeWatch
                        if watch.settings.enabled && watch.status.phase == .sessionExpired {
                            GradeWatchSessionExpiredCardView(
                                onOpenAuthSheet: onOpenAuthSheet,
                                onOpenWatchSettings: onOpenGradeWatch
                            )
                        }

                        if !watch.status.unseenNewGradeKeys.isEmpty {
                            NewGradesReleasedBannerView(
                                recentNewGrades: watch.status.recentNewGrades,
                                unseenCount: watch.status.unseenNewGradeKeys.count,
                                onAcknowledge: {
                                    onEvent(AcademicUiEventAcknowledgeNewGrades.shared)
                                    selectionTrigger += 1
                                }
                            )
                        }

                        if let evalNotice = gradesState.evaluationNotice {
                            GradeEvaluationNoticeCardView(
                                notice: evalNotice,
                                syncTimeLabel: formatGradesSyncTimestamp(gradesState.cachedAtEpochMillis?.int64Value),
                                isRefreshing: gradesState.isRefreshing,
                                onOpenEvaluationPortal: onOpenEvaluationPortal,
                                onRefreshGrades: {
                                    onEvent(AcademicUiEventRefreshGrades.shared)
                                }
                            )
                        }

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
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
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
                                        isFocused: row.recordKey == watch.focusedRecordKey,
                                        onToggleSelect: {
                                            onEvent(AcademicUiEventToggleCustomGpaCourse(recordKey: row.recordKey))
                                            selectionTrigger += 1
                                        }
                                    )
                                    .id(row.recordKey)
                                }
                            }
                        }
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.top, UjsSpacing.sm)
                    .padding(.bottom, gradesState.isCustomGpaMode ? UjsSpacing.xxxl * 3 : UjsSpacing.xxl)
                }
                .onChange(of: scrollTrigger, initial: true) { _, _ in
                    guard let targetKey = gradesState.gradeWatch.focusedRecordKey,
                          !targetKey.isEmpty,
                          gradesState.groupedItems.contains(where: { group in
                              group.items.contains(where: { $0.recordKey == targetKey })
                          }) else {
                        return
                    }
                    withAnimation(.easeInOut(duration: 0.25)) {
                        proxy.scrollTo(targetKey, anchor: .center)
                    }
                }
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
