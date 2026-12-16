import SwiftUI
@preconcurrency import UJSBoxShared

struct MeView: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dynamicTypeSize) private var typeSize
    let hub: CampusHubState?
    @Binding var autoSyncCourse: Bool
    let onLogin: () -> Void
    let onDiagnostics: (() -> Void)?
    @State private var editingCards = false
    @State private var editingGoal = false
    @State private var hours = ""

    var body: some View {
        List {
            Section {
                identity
                if let conflict = dashboard.authConflict {
                    CampusConnectionIssue(conflict: conflict)
                }
                if dashboard.hasCampusAccess {
                    assets
                    if let address = dashboard.mail?.accountAddress, !address.isEmpty {
                        LabeledContent("校园邮箱", value: address).privacySensitive()
                    }
                }
            }
            Section("生活账号") {
                account(.water, name: "趣智饮水", symbol: "drop", status: waterStatus)
                account(.laundry, name: "胖乖洗衣", symbol: "washer", status: laundryStatus)
            }
            Section("个性化") {
                Button { editingCards = true } label: {
                    Label("今日首页卡片管理", systemImage: "rectangle.grid.1x2")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .disabled(hub == nil)
                goal
                Toggle(isOn: $autoSyncCourse) {
                    Label("今日课程灵动岛自动同步", systemImage: "calendar.badge.clock")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
            if let onDiagnostics {
                Section("系统与诊断") {
                    Button(action: onDiagnostics) {
                        #if DEBUG
                        Label("开发者模式与运行日志", systemImage: "slider.horizontal.3")
                            .frame(minHeight: UjsTouchTarget.minimum)
                        #else
                        Label("运行诊断", systemImage: "stethoscope")
                            .frame(minHeight: UjsTouchTarget.minimum)
                        #endif
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .refreshable { await dashboard.refreshCampusBadges(using: session) }
        .sheet(isPresented: $editingCards) {
            if let hub { DashboardCardEditor(hub: hub) }
        }
        .alert("志愿目标时长", isPresented: $editingGoal) {
            TextField("小时", text: $hours).keyboardType(.decimalPad)
            Button("取消", role: .cancel) { hours = "" }
            Button("保存") {
                guard dashboard.connected else { return }
                session.volunteerViewModel.updateGoal(hours: hours.replacingOccurrences(of: ",", with: "."))
                hours = ""
            }
            .disabled(hours.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        } message: {
            Text("请输入大于零的小时数，例如 40 或 60.5。")
        }
        .onChange(of: dashboard.activeScope) { _, _ in
            editingGoal = false
            hours = ""
        }
    }

    private var identity: some View {
        Button(action: onLogin) {
            HStack(spacing: UjsSpacing.md) {
                Image(systemName: dashboard.connected ? "person.crop.circle.badge.checkmark" : "person.crop.circle")
                    .font(.largeTitle).foregroundStyle(.tint)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("江苏大学统一身份认证").font(.headline)
                    Text("\(dashboard.offline ? "离线模式" : dashboard.accountLabel) · \(dashboard.networkLabel)")
                        .font(.subheadline).monospacedDigit().foregroundStyle(.secondary).privacySensitive()
                    Text(dashboard.offline ? "仅显示缓存，下拉重试连接" : (dashboard.connected ? "管理登录与网络通道" : "登录后查看个人校园数据"))
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.forward").font(.caption).foregroundStyle(.secondary)
            }
            .frame(minHeight: UjsTouchTarget.minimum)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var assets: some View {
        let columns = typeSize.isAccessibilitySize ? 1 : 3
        let summary = dashboard.volunteer?.summary
        let grades = dashboard.grades
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: columns), spacing: UjsSpacing.md) {
            Button { session.paths[.me] = [.volunteer] } label: {
                asset("志愿（小时）", value: summary?.totalHours, cached: summary?.fromCache == true,
                      loading: dashboard.volunteerLoad.busy, failed: dashboard.volunteerLoad.error != nil)
            }
            Button {
                session.open(.academic)
                session.academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .grades))
            } label: {
                asset("GPA", value: grades?.autoSummary.allCourses.gpa.map { formatGradesGpa($0.doubleValue) },
                      cached: grades?.isOfflineCached == true, loading: grades?.isLoading == true,
                      failed: grades?.error != nil || grades?.vpnConflict != nil)
            }
            .accessibilityHint(grades?.selectedScopeLabel ?? "查看成绩")
            Button { session.paths[.me] = [.mail] } label: {
                asset("未读邮件", value: dashboard.mail.map { String($0.totalUnread) },
                      cached: dashboard.mail?.fromCache == true, loading: dashboard.mailLoad.busy,
                      failed: dashboard.mailLoad.error != nil)
            }
        }
        .buttonStyle(.borderless)
        .privacySensitive()
    }

    private func asset(_ title: String, value: String?, cached: Bool, loading: Bool, failed: Bool) -> some View {
        VStack(spacing: UjsSpacing.xs) {
            Text(value ?? (loading ? "…" : "—"))
                .font(.title3.bold()).monospacedDigit().foregroundStyle(.primary)
            Text(title).font(.caption).foregroundStyle(.secondary)
            if cached || failed {
                Text(cached ? "离线缓存" : "更新失败").font(.caption2).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
        .contentShape(Rectangle())
    }

    @ViewBuilder private var goal: some View {
        if dashboard.connected {
            if let summary = dashboard.volunteer?.summary {
                Button {
                    hours = summary.goalHours
                    editingGoal = true
                } label: {
                    LabeledContent("志愿目标时长", value: "\(summary.goalHours) 小时")
                        .monospacedDigit().frame(minHeight: UjsTouchTarget.minimum)
                }
            } else {
                NavigationLink(value: UjsSession.ServiceRoute.volunteer) {
                    Text("志愿目标时长").frame(minHeight: UjsTouchTarget.minimum)
                }
            }
            if let error = dashboard.volunteerLoad.error {
                DashboardIssue(error: error, onLogin: onLogin) { ignore in
                    session.volunteerViewModel.refresh(ignore: ignore)
                }
            }
        } else {
            Button(action: onLogin) {
                Text(dashboard.offline ? "恢复连接后可调整志愿目标" : "登录后设置志愿目标时长").frame(minHeight: UjsTouchTarget.minimum)
            }
        }
    }

    private func account(_ route: UjsSession.ServiceRoute, name: String, symbol: String, status: String) -> some View {
        NavigationLink(value: route) {
            LabeledContent {
                Text(status).font(.subheadline).monospacedDigit()
            } label: {
                Label(name, systemImage: symbol)
            }
            .frame(minHeight: UjsTouchTarget.minimum)
        }
    }

    private var waterStatus: String {
        if let badge = dashboard.badge(for: "water") { return badge }
        guard let account = dashboard.waterAccount else { return "正在读取" }
        switch onEnum(of: account) {
        case .signedIn: return "已登录"
        case .signedOut: return "未登录"
        case .smsCodeSent: return "待验证"
        case .error: return "账号异常 · 去检查"
        }
    }

    private var laundryStatus: String {
        if let badge = dashboard.badge(for: "laundry") { return badge }
        guard let account = dashboard.laundryAccount else { return "正在读取" }
        switch onEnum(of: account) {
        case .signedIn: return "已登录"
        case .signedOut: return "未登录"
        case .codeSent: return "待验证"
        case .error: return "账号异常 · 去检查"
        }
    }
}

private struct DashboardCardEditor: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    let hub: CampusHubState

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Label("进行中设备与待核对订单始终置顶", systemImage: "pin.fill")
                        .font(.subheadline).foregroundStyle(.secondary)
                    if hub.preferenceError {
                        Label("未能读写卡片设置，请稍后重试。", systemImage: "exclamationmark.triangle")
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                }
                Section("显示与排序") {
                    ForEach(hub.cards, id: \.key) { card in
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Toggle(card.title, isOn: Binding(get: { card.visible }, set: { next in
                                if next != card.visible { session.campusHubViewModel.toggleCard(key: card.key) }
                            }))
                            .frame(minHeight: UjsTouchTarget.minimum)
                            HStack(spacing: UjsSpacing.lg) {
                                move(card, up: true).disabled(card.key == hub.cards.first?.key)
                                move(card, up: false).disabled(card.key == hub.cards.last?.key)
                            }
                            .buttonStyle(.borderless)
                        }
                    }
                }
            }
            .navigationTitle("今日卡片")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
            }
        }
    }

    private func move(_ card: DashboardCard, up: Bool) -> some View {
        Button {
            session.campusHubViewModel.move(key: card.key, offset: up ? -1 : 1)
        } label: {
            Label(up ? "上移" : "下移", systemImage: up ? "arrow.up" : "arrow.down")
                .frame(minHeight: UjsTouchTarget.minimum)
        }
        .accessibilityLabel("\(up ? "上移" : "下移")\(card.title)")
    }
}
