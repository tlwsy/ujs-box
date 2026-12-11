import SwiftUI
import WebKit
@preconcurrency import UJSBoxShared

struct RootTabView: View {
    @Environment(UjsSession.self) private var session
    @State private var showDebugSheet = false
    @State private var showAuthSheet = false
    @State private var hasObservedCacheScope = false
    @State private var previousCacheScope: String?

    var body: some View {
        @Bindable var bindableSession = session

        TabView(selection: $bindableSession.selectedTab) {
            NavigationStack {
                AcademicTabView()
                    .navigationTitle("课表")
                    .toolbar {
                        authToolbarItem
                        debugToolbarItem
                    }
            }
            .tabItem {
                Label("课表", systemImage: "calendar")
            }
            .tag(UjsSession.AppTab.academic)

            NavigationStack {
                PortalTabView()
                    .navigationTitle("门户")
                    .toolbar {
                        authToolbarItem
                        debugToolbarItem
                    }
            }
            .tabItem {
                Label("门户", systemImage: "square.grid.2x2")
            }
            .tag(UjsSession.AppTab.portal)

            NavigationStack {
                LifeTabView()
                    .navigationTitle("生活")
                    .toolbar { debugToolbarItem }
            }
            .tabItem {
                Label("生活", systemImage: "drop.fill")
            }
            .tag(UjsSession.AppTab.life)

            NavigationStack {
                BusTabView()
                    .navigationTitle("公交")
                    .toolbar { debugToolbarItem }
            }
            .tabItem {
                Label("公交", systemImage: "bus")
            }
            .tag(UjsSession.AppTab.bus)
        }
        .task {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
        }
        .task {
            for await nextScope in session.container.campusSessionClient.cacheScope {
                let scopeChanged = hasObservedCacheScope && previousCacheScope != nextScope
                let signedOutAtLaunch = !hasObservedCacheScope && nextScope == nil
                if scopeChanged || signedOutAtLaunch {
                    session.portalViewModel.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
                    await WKWebsiteDataStore.default().removeData(
                        ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                        modifiedSince: .distantPast
                    )
                }
                hasObservedCacheScope = true
                previousCacheScope = nextScope
            }
        }
        .sheet(isPresented: $showAuthSheet) {
            CampusAuthSheetView()
                .environment(session)
        }
        #if DEBUG
        .sheet(isPresented: $showDebugSheet) {
            DebugPresetSheetView(onOpenAuthSheet: {
                showDebugSheet = false
                showAuthSheet = true
            })
            .environment(session)
        }
        #endif
    }

    @ToolbarContentBuilder
    private var authToolbarItem: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("校内账号", systemImage: "person") {
                showAuthSheet = true
            }
        }
    }

    @ToolbarContentBuilder
    private var debugToolbarItem: some ToolbarContent {
        #if DEBUG
        ToolbarItem(placement: .topBarTrailing) {
            Button("调试状态", systemImage: "slider.horizontal.3") {
                showDebugSheet = true
            }
        }
        #endif
    }
}

#if DEBUG
private struct DebugPresetSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session
    @State private var maintenanceStates: [ModuleId: Bool] = [:]
    let onOpenAuthSheet: () -> Void

    var body: some View {
        NavigationStack {
            Form {
                Section("校内认证 (CampusAuth)") {
                    presetRow(items: [
                        ("SignedOut", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .signedOut)) }),
                        ("SigningIn", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .signingIn)) }),
                        ("Captcha", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .captchaRequired)) }),
                        ("WebLogin", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .webLoginRequired)) }),
                        ("Authenticated", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .authenticated)) }),
                        ("VPN冲突", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .vpnConflict)) }),
                        ("Error", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .error)) }),
                    ])
                    Button(action: onOpenAuthSheet) {
                        Text("打开校内登录面板")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    }
                }

                Section("课表 (Academic)") {
                    presetRow(items: [
                        ("Loading", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .loading)) }),
                        ("Empty", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .empty)) }),
                        ("Error", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .error)) }),
                        ("VPN冲突", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .vpnConflict)) }),
                        ("Content", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .content)) }),
                    ])
                }

                Section("门户 (Portal)") {
                    presetRow(items: [
                        ("Loading", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .loading)) }),
                        ("Empty", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .empty)) }),
                        ("Error", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .error)) }),
                        ("VPN冲突", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .vpnConflict)) }),
                        ("Content", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .content)) }),
                    ])
                }

                Section("趣智控水 (Quzhi)") {
                    presetRow(items: [
                        ("Loading", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .loading)) }),
                        ("Idle", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .idle)) }),
                        ("Starting", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .starting)) }),
                        ("Dispensing", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .dispensing)) }),
                        ("Stopping", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .stopping)) }),
                        ("Reconciling", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .reconciling)) }),
                        ("Settled", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .settled)) }),
                        ("BLE权限", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .blePermission)) }),
                        ("Error", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .error)) }),
                        ("Maintenance", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .maintenance)) }),
                    ])
                }

                Section("胖乖洗衣 (Pangguai)") {
                    presetRow(items: [
                        ("Loading", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .loading)) }),
                        ("Empty", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .empty)) }),
                        ("Error", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .error)) }),
                        ("Content", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content)) }),
                    ])
                }

                Section("实时公交 (Bus)") {
                    presetRow(items: [
                        ("Loading", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .loading)) }),
                        ("Empty", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .empty)) }),
                        ("Error", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .error)) }),
                        ("Content", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .content)) }),
                    ])
                }

                Section("远程熔断 Maintenance 切换") {
                    maintenanceToggle(moduleId: .quzhi, label: "趣智饮水维护态")
                    maintenanceToggle(moduleId: .pangguai, label: "胖乖洗衣维护态")
                    maintenanceToggle(moduleId: .bus, label: "实时公交维护态")
                }
            }
            .navigationTitle("Phase 3 调试面板")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }

    private func presetRow(items: [(String, () -> Void)]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: UjsSpacing.sm) {
                ForEach(items, id: \.0) { title, action in
                    Button(action: action) {
                        Text(title)
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(.vertical, UjsSpacing.xs)
        }
    }

    private func maintenanceToggle(moduleId: ModuleId, label: String) -> some View {
        Toggle(label, isOn: Binding(
            get: { maintenanceStates[moduleId] ?? false },
            set: { enabled in
                maintenanceStates[moduleId] = enabled
                let override: ModuleAvailability? = enabled
                    ? ModuleAvailabilityMaintenance(
                        notice: MaintenanceNotice(
                            title: "\(moduleId.displayName)维护中",
                            message: "上游接口适配升级中，请暂时使用原版官方入口。",
                            originalServiceUrl: "https://www.ujs.edu.cn/"
                        )
                    )
                    : nil
                session.container.remoteConfigStore.setModuleAvailabilityOverride(
                    moduleId: moduleId,
                    availability: override
                )
            }
        ))
    }
}
#endif
