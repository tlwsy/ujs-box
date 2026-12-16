import SwiftUI
@preconcurrency import UJSBoxShared

struct VolunteerView: View {
    let model: VolunteerViewModel
    let onLogin: () -> Void

    @State private var state: VolunteerUiState?
    @State private var editingGoal = false

    var body: some View {
        List {
            if let state, !state.loading {
                if let error = campusErrorForDisplay(state.error, showingCache: state.summary?.fromCache == true) {
                    VolunteerIssue(error: error, onLogin: onLogin) { model.refresh(ignore: $0) }
                }
                if let summary = state.summary {
                    VolunteerOverview(summary: summary) { editingGoal = true }
                    if summary.activityCount > 0 {
                        VolunteerFilters(state: state, summary: summary, model: model)
                        VolunteerDistribution(summary: summary)
                        activities(state)
                    } else {
                        UjsEmptyStateView(systemImage: "heart.text.square", title: "还没有志愿活动",
                                          description: "活动认定后，可在这里查看时长和明细。")
                    }
                } else if state.error == nil {
                    UjsEmptyStateView(systemImage: "person.crop.circle", title: "登录后查看志愿时长",
                                      description: "使用江苏大学统一身份认证同步活动记录。",
                                      actionTitle: "登录", onAction: onLogin)
                }
            } else {
                UjsLoadingSkeletonView().accessibilityLabel("正在加载志愿记录")
            }
        }
        .listStyle(.insetGrouped)
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle("志愿服务时长")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if state?.refreshing == true {
                    ProgressView().accessibilityLabel("正在同步志愿记录")
                } else if state?.summary != nil {
                    Button("刷新", systemImage: "arrow.clockwise") { model.refresh(ignore: false) }
                }
            }
        }
        .refreshable { await refresh() }
        .sheet(isPresented: $editingGoal) {
            if let summary = state?.summary {
                VolunteerGoalEditor(hours: summary.goalHours) { model.updateGoal(hours: $0) }
            }
        }
        .sheet(isPresented: Binding(get: { state?.selected != nil }, set: { presented in
            if !presented { model.selectActivity(id: "") }
        })) {
            if let activity = state?.selected { VolunteerDetail(activity: activity) }
        }
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                state = next
                if next.summary == nil { editingGoal = false }
            }
        }
        .onDisappear {
            if state?.selected != nil { model.selectActivity(id: "") }
        }
    }

    private func refresh() async {
        guard let state, state.summary != nil, !state.refreshing else { return }
        model.refresh(ignore: false)
        for await next in model.state {
            if Task.isCancelled || !next.refreshing { return }
        }
    }

    private func activities(_ state: VolunteerUiState) -> some View {
        let subtotal = state.filteredSubtotal
        return Section {
            if state.activities.isEmpty {
                UjsEmptyStateView(systemImage: "magnifyingglass", title: "没有符合条件的活动",
                                  description: "试试其他关键词、学年或级别。", actionTitle: "清除筛选") {
                    model.search(query: "")
                    model.selectYear(year: "")
                    model.selectLevel(level: "")
                }
            }
            ForEach(state.activities, id: \.id) { activity in
                Button { model.selectActivity(id: activity.id) } label: {
                    VolunteerRow(activity: activity)
                }
                .buttonStyle(.plain)
                .accessibilityHint("查看活动详情及核算说明")
            }
        } header: {
            Text("活动明细 · \(subtotal.activityCount) 项 · \(subtotal.totalHours) 小时").monospacedDigit()
        }
    }
}

func campusErrorForDisplay(_ error: DomainError?, showingCache: Bool) -> DomainError? {
    guard showingCache, let error else { return error }
    switch onEnum(of: error) {
    case .networkUnavailable, .timeout: return nil
    default: return error
    }
}

private struct VolunteerIssue: View {
    let error: DomainError
    let onLogin: () -> Void
    let refresh: (Bool) -> Void

    var body: some View {
        switch onEnum(of: error) {
        case .authExpired:
            UjsErrorStateView(error: error, retryLabel: "重新登录", onRetry: onLogin)
        case .vpnConflict(let conflict):
            UjsVpnConflictStateView(error: conflict, onRetry: { refresh(false) }, onIgnoreAndContinue: { refresh(true) })
        default:
            UjsErrorStateView(error: error) { refresh(false) }
        }
    }
}

private struct VolunteerOverview: View {
    let summary: VolunteerSummary
    let editGoal: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            ViewThatFits(in: .horizontal) {
                HStack { title; Spacer(); goal }
                VStack(alignment: .leading) { title; goal }
            }
            Text("\(summary.totalHours) 小时").font(.largeTitle.bold()).monospacedDigit()
            ProgressView(value: min(summary.progress, 1))
                .tint(summary.progress >= 1 ? UjsSemanticColors.successTint : Color.accentColor)
                .accessibilityHidden(true)
            HStack {
                Text(Double(summary.progress), format: .percent.precision(.fractionLength(0...1)))
                Text(summary.progress >= 1 ? "已达目标" : "目标进度")
            }
            .font(.subheadline.weight(.medium)).monospacedDigit()
            .accessibilityElement(children: .combine)
            Text((["共 \(summary.activityCount) 项活动"] + summary.byLevel.map {
                "\($0.label) \($0.totalHours) 小时"
            }).joined(separator: " · "))
            .font(.footnote).foregroundStyle(.secondary).monospacedDigit()
            if summary.unparsedCount > 0 {
                Label {
                    Text("\(summary.unparsedCount) 条时长待核对，未计入总时长")
                } icon: {
                    Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(UjsSemanticColors.warningTint)
                }
                .font(.subheadline).monospacedDigit()
            }
            if summary.fromCache {
                Label("离线记录", systemImage: "internaldrive")
                    .font(.subheadline.weight(.medium))
                if summary.lastSyncedAtMillis > 0 {
                    let date = Date(timeIntervalSince1970: Double(summary.lastSyncedAtMillis) / 1000)
                    Text("上次同步：\(date.formatted(date: .abbreviated, time: .shortened))")
                        .font(.caption).foregroundStyle(.secondary).monospacedDigit()
                }
            }
        }
        .padding(.vertical, UjsSpacing.sm)
    }

    private var title: some View { Text("累计已认定志愿时长").font(.headline) }
    private var goal: some View {
        Button(action: editGoal) {
            Label("目标 \(summary.goalHours) 小时", systemImage: "pencil")
                .font(.subheadline).monospacedDigit().frame(minHeight: UjsTouchTarget.minimum)
        }
        .buttonStyle(.borderless).accessibilityHint("修改目标时长")
    }
}

private struct VolunteerFilters: View {
    let state: VolunteerUiState
    let summary: VolunteerSummary
    let model: VolunteerViewModel

    var body: some View {
        VStack(spacing: UjsSpacing.sm) {
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
                TextField("搜索活动名称", text: Binding(get: { state.query }, set: { model.search(query: $0) }))
                    .submitLabel(.done).autocorrectionDisabled()
                if !state.query.isEmpty {
                    Button { model.search(query: "") } label: {
                        Image(systemName: "xmark.circle.fill")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.borderless).accessibilityLabel("清除搜索")
                }
            }
            .frame(minHeight: UjsTouchTarget.minimum)
            ScrollView(.horizontal) {
                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.sm) {
                        Menu {
                            Picker("学年", selection: Binding(get: { state.year }, set: { model.selectYear(year: $0) })) {
                                Text("全部学年").tag("")
                                ForEach(summary.byAcademicYear, id: \.label) { group in
                                    Text(group.label).tag(group.label)
                                }
                            }
                        } label: {
                            Label(state.year.isEmpty ? "全部学年" : state.year, systemImage: "calendar")
                                .padding(.horizontal, UjsSpacing.md).frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassSurface(interactive: true)
                        ForEach([""] + summary.byLevel.map(\.label), id: \.self) { level in
                            let selected = state.level == level
                            Button { model.selectLevel(level: level) } label: {
                                HStack(spacing: UjsSpacing.xs) {
                                    if selected { Image(systemName: "checkmark") }
                                    Text(level.isEmpty ? "全部" : level)
                                }
                                .padding(.horizontal, UjsSpacing.md).frame(minHeight: UjsTouchTarget.minimum)
                                .contentShape(Capsule())
                            }
                            .buttonStyle(.plain)
                            .foregroundStyle(selected ? Color.accentColor : Color.primary)
                            .ujsGlassSurface(interactive: true)
                            .accessibilityAddTraits(selected ? .isSelected : [])
                        }
                    }
                    .font(.subheadline.weight(.medium))
                }
                .padding(.vertical, UjsSpacing.xs)
            }
            .scrollIndicators(.hidden)
        }
    }
}

private struct VolunteerDistribution: View {
    private enum Grouping: String, CaseIterable { case year = "学年", term = "学期", level = "级别" }
    @State private var grouping = Grouping.year
    @State private var expanded = true
    let summary: VolunteerSummary

    private var groups: [VolunteerGroupSubtotal] {
        switch grouping {
        case .year: summary.byAcademicYear
        case .term: summary.byTerm
        case .level: summary.byLevel
        }
    }

    var body: some View {
        DisclosureGroup("全部活动统计", isExpanded: $expanded) {
            Picker("统计方式", selection: $grouping) {
                ForEach(Grouping.allCases, id: \.self) { key in Text(key.rawValue).tag(key) }
            }
            .pickerStyle(.segmented).frame(minHeight: UjsTouchTarget.minimum)
            ForEach(groups, id: \.label) { group in
                let fraction = Double(group.totalCentiHours) / Double(max(1, summary.totalCentiHours))
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    LabeledContent(group.label, value: "\(group.totalHours) 小时 · \(group.activityCount) 项")
                    ProgressView(value: fraction).accessibilityLabel("时长占比")
                }
                .font(.subheadline).monospacedDigit().accessibilityElement(children: .combine)
            }
        }
    }
}

private struct VolunteerRow: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let activity: VolunteerActivity

    private var dates: String {
        switch (activity.startDate.isEmpty, activity.endDate.isEmpty) {
        case (true, true): "日期未标注"
        case (true, false): "截至 \(activity.endDate)"
        case (false, true): "开始于 \(activity.startDate)"
        case (false, false): "\(activity.startDate) 至 \(activity.endDate)"
        }
    }

    var body: some View {
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout())
        layout {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(activity.title).font(.headline)
                Text(dates).font(.caption).foregroundStyle(.secondary)
                Text(activity.levelLabel).font(.caption.weight(.medium))
                    .padding(.horizontal, UjsSpacing.sm).padding(.vertical, UjsSpacing.xs)
                    .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(activity.hourStatus == .unparsed ? "待核对" : "\(activity.hours) 小时")
                .font(.subheadline.weight(.semibold)).layoutPriority(1)
                .padding(UjsSpacing.sm)
                .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.small))
        }
        .frame(minHeight: UjsTouchTarget.minimum).monospacedDigit().contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

private struct VolunteerDetail: View {
    @Environment(\.dismiss) private var dismiss
    let activity: VolunteerActivity

    var body: some View {
        NavigationStack {
            List {
                Text(activity.title).font(.title3.bold()).textSelection(.enabled)
                Section {
                    LabeledContent("开始日期", value: activity.startDate.isEmpty ? "日期未标注" : activity.startDate)
                    LabeledContent("结束日期", value: activity.endDate.isEmpty ? "日期未标注" : activity.endDate)
                    LabeledContent("活动级别", value: activity.levelLabel)
                    LabeledContent("学年", value: activity.academicYearLabel)
                    LabeledContent("学期", value: activity.termLabel)
                }
                Section {
                    LabeledContent("原始时长", value: activity.rawDuration.isEmpty ? "未填写" : activity.rawDuration)
                    LabeledContent("标准时长", value: activity.hourStatus == .unparsed ? "待核对" : "\(activity.hours) 小时")
                } footer: {
                    Text(activity.hourStatus == .unparsed ? "原始时长无法识别，未计入总时长。请向活动负责人核对。" : "每项时长统一换算为小时，四舍五入至百分之一小时后累计。")
                }
            }
            .monospacedDigit().navigationTitle("活动详情").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct VolunteerGoalEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var draft: String
    let save: (String) -> Void

    init(hours: String, save: @escaping (String) -> Void) {
        _draft = State(initialValue: hours)
        self.save = save
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("常用目标") {
                    HStack {
                        ForEach([20, 40, 60], id: \.self) { hours in
                            Button { draft = String(hours) } label: {
                                Text("\(hours) 小时").frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.borderless)
                        }
                    }
                }
                Section("自定义目标（小时）") {
                    TextField("请输入大于零的时长", text: $draft).keyboardType(.decimalPad)
                }
            }
            .monospacedDigit().navigationTitle("志愿服务目标").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        save(draft.replacingOccurrences(of: ",", with: "."))
                        dismiss()
                    }
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
