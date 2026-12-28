import SwiftUI
@preconcurrency import UJSBoxShared

struct TodayFirstRunCardView: View {
    let onLogin: () -> Void
    let onOpenGuide: () -> Void
    let onSkip: () -> Void
    let onOpenScan: () -> Void
    let onOpenRoute: (UjsSession.ServiceRoute) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack {
                Label("开始使用 UJS Box", systemImage: "graduationcap")
                    .font(.headline)
                    .foregroundStyle(.tint)
                Spacer()
                Button("跳过", action: onSkip)
                    .font(.subheadline)
                    .frame(minHeight: UjsTouchTarget.minimum)
            }

            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                tierRow(
                    symbol: "person.crop.circle",
                    title: "1. 先绑统一身份认证",
                    detail: "一次登录同步课表、成绩、校园卡/电费、空教室、邮箱与志愿"
                )
                tierRow(
                    symbol: "square.grid.2x2",
                    title: "2. 生活服务按需单独登录",
                    detail: "趣智饮水/洗浴、胖乖洗衣、驿站取件各自独立；公交免登录"
                )
                tierRow(
                    symbol: "lock.shield",
                    title: "凭据仅加密存本机",
                    detail: "客户端直连官方服务，不上传账号密码与会话 Cookie"
                )
            }

            HStack(spacing: UjsSpacing.sm) {
                Button(action: onLogin) {
                    Text("登录校内账号")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)

                Button(action: onOpenGuide) {
                    Text("账号说明")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            }

            TodaySignedOutQuickStripView(onOpenScan: onOpenScan, onOpenRoute: onOpenRoute)
        }
        .dashboardCard()
    }

    private func tierRow(symbol: String, title: String, detail: String) -> some View {
        HStack(alignment: .top, spacing: UjsSpacing.sm) {
            Image(systemName: symbol)
                .foregroundStyle(.tint)
                .frame(width: UjsSpacing.xl)
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(detail).font(.footnote).foregroundStyle(.secondary)
            }
        }
    }
}

struct TodaySignedOutCardView: View {
    let onLogin: () -> Void
    let onOpenGuide: () -> Void
    let onOpenScan: () -> Void
    let onOpenRoute: (UjsSession.ServiceRoute) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Label("登录校内账号", systemImage: "person.crop.circle")
                .font(.headline)
            Text("登录后同步今日课程、成绩、校园卡余额与电费、空教室、邮箱和志愿时长。")
                .font(.subheadline)
                .foregroundStyle(.secondary)
            HStack(spacing: UjsSpacing.sm) {
                Button(action: onLogin) {
                    Text("登录校内账号")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)

                Button(action: onOpenGuide) {
                    Text("新手引导")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            }
            TodaySignedOutQuickStripView(onOpenScan: onOpenScan, onOpenRoute: onOpenRoute)
        }
        .dashboardCard()
    }
}

private struct TodaySignedOutQuickStripView: View {
    let onOpenScan: () -> Void
    let onOpenRoute: (UjsSession.ServiceRoute) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: UjsSpacing.sm) {
                Button(action: onOpenScan) {
                    Label("扫一扫", systemImage: "qrcode.viewfinder")
                        .font(.footnote.weight(.medium))
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)

                Button { onOpenRoute(.bus) } label: {
                    Label("实时公交", systemImage: "bus")
                        .font(.footnote.weight(.medium))
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)

                Button { onOpenRoute(.parcel) } label: {
                    Label("驿站取件", systemImage: "shippingbox")
                        .font(.footnote.weight(.medium))
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)

                Button { onOpenRoute(.water) } label: {
                    Label("趣智饮水", systemImage: "drop")
                        .font(.footnote.weight(.medium))
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
            }
        }
    }
}

struct OnboardingGuideSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let campusStatus: String
    let campusSignedIn: Bool
    let waterStatus: String
    let laundryStatus: String
    let parcelStatus: String
    let onLoginCampus: () -> Void
    let onOpenRoute: (UjsSession.ServiceRoute) -> Void
    let onSkip: () -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        dismiss()
                        onLoginCampus()
                    } label: {
                        LabeledContent {
                            Text(campusStatus).font(.subheadline).foregroundStyle(.secondary)
                        } label: {
                            Label("江苏大学统一身份认证", systemImage: "graduationcap")
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } header: {
                    Text("校内服务 · 统一身份认证（推荐优先）")
                } footer: {
                    Text("课表、成绩、考试、校园卡与电费、空教室、校园邮箱与志愿时长共用同一套校内会话。")
                }

                Section("生活服务 · 各自独立按需登录") {
                    routeRow(.water, title: "趣智饮水 / 洗浴热水", symbol: "drop", status: waterStatus)
                    routeRow(.laundry, title: "胖乖洗衣", symbol: "washer", status: laundryStatus)
                    routeRow(.parcel, title: "驿站取件", symbol: "shippingbox", status: parcelStatus)
                    routeRow(.bus, title: "实时公交", symbol: "bus", status: "免登录")
                }

                Section {
                    Label("账号与凭据仅加密存储在 iOS Keychain，客户端直连目标服务，零上传。", systemImage: "lock.shield")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("账号绑定指南")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("跳过引导") {
                        onSkip()
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(campusSignedIn ? "完成" : "去登录") {
                        if campusSignedIn {
                            onSkip()
                            dismiss()
                        } else {
                            dismiss()
                            onLoginCampus()
                        }
                    }
                }
            }
        }
    }

    private func routeRow(_ route: UjsSession.ServiceRoute, title: String, symbol: String, status: String) -> some View {
        Button {
            dismiss()
            onOpenRoute(route)
        } label: {
            LabeledContent {
                Text(status).font(.subheadline).foregroundStyle(.secondary)
            } label: {
                Label(title, systemImage: symbol)
            }
            .frame(minHeight: UjsTouchTarget.minimum)
        }
    }
}
