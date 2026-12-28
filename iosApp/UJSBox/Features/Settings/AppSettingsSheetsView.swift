import SwiftUI
@preconcurrency import UJSBoxShared

extension AppAppearanceMode {
    var displayLabel: String {
        switch self {
        case .system: return "跟随系统"
        case .light: return "浅色"
        case .dark: return "深色"
        }
    }

    var preferredColorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

struct SettingsAppearanceSheetView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    let currentMode: AppAppearanceMode

    var body: some View {
        NavigationStack {
            List {
                Section("外观模式") {
                    Picker("外观模式", selection: Binding(
                        get: { currentMode },
                        set: { session.appUxPreferencesViewModel.setAppearanceMode(mode: $0) }
                    )) {
                        Text("跟随系统").tag(AppAppearanceMode.system)
                        Text("浅色").tag(AppAppearanceMode.light)
                        Text("深色").tag(AppAppearanceMode.dark)
                    }
                    .pickerStyle(.segmented)
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("外观主题")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

struct SettingsDataAndCacheSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let onClearCaches: () -> Void
    let onResetDashboard: () -> Void
    let onReopenOnboarding: () -> Void

    @State private var feedback: String?

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        onClearCaches()
                        feedback = "已清理非凭据缓存与诊断日志"
                    } label: {
                        Label("清理非凭据缓存", systemImage: "trash")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("安全清理")
                } footer: {
                    Text("仅清理公交线路缓存、远程配置缓存与本地诊断日志；不会删除任何账号登录凭据、自定义课表或未结算控水订单。")
                }

                Section("偏好重置") {
                    Button {
                        onResetDashboard()
                        feedback = "今日页快捷栏与卡片已恢复默认"
                    } label: {
                        Label("恢复默认今日页布局", systemImage: "arrow.counterclockwise")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    Button {
                        onReopenOnboarding()
                        dismiss()
                    } label: {
                        Label("重新显示新手引导", systemImage: "sparkles")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }

                if let feedback {
                    Section {
                        Text(feedback)
                            .font(.footnote)
                            .foregroundStyle(.tint)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("数据与缓存")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

struct SettingsAboutSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let onOpenGuide: () -> Void

    private var appVersion: String {
        let short = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return "\(short) (\(build))"
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    LabeledContent("应用名称", value: "UJS Box")
                    LabeledContent("版本号", value: appVersion).monospacedDigit()
                }

                Section("隐私与免责声明") {
                    Text("本应用为非官方开源校园工具，所有认证与业务请求均由本机直连学校及第三方服务商，凭据仅加密存储在 iOS Keychain 中，不上传至任何自有服务器。数据以学校及服务方官方系统为准。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section {
                    if let repoURL = URL(string: "https://github.com/tlwsy/ujs-box") {
                        Button {
                            openURL(repoURL)
                        } label: {
                            Label("查看开源仓库（GitHub）", systemImage: "arrow.up.right.square")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                    Button {
                        dismiss()
                        onOpenGuide()
                    } label: {
                        Label("查看新手引导与账号说明", systemImage: "graduationcap")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("关于 UJS Box")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}
