import SwiftUI
@preconcurrency import UJSBoxShared

private struct WebLoginPresentation: Identifiable {
    let id: String
    let challenge: CampusAuthUiStateWebLoginRequired

    init(challenge: CampusAuthUiStateWebLoginRequired) {
        self.id = "\(challenge.loginUrl)-\(challenge.viaWebVpn)"
        self.challenge = challenge
    }
}

struct CampusAuthSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session

    @State private var uiState: CampusAuthUiState?
    @State private var activeWebLogin: WebLoginPresentation?
    @State private var feedbackTrigger = 0

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: UjsSpacing.lg) {
                    networkModePicker

                    if let current = uiState {
                        switch onEnum(of: current) {
                        case .signedOut(let signedOut):
                            signedOutSection(signedOut)
                        case .signingIn(let signingIn):
                            signingInSection(signingIn)
                        case .captchaRequired(let challenge):
                            captchaSection(challenge)
                        case .webLoginRequired(let page):
                            webLoginSection(page)
                        case .authenticated(let auth):
                            authenticatedSection(auth)
                        case .vpnConflict(let conflict):
                            UjsVpnConflictStateView(
                                error: conflict.error,
                                onRetry: {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRetryAfterVpnConflict.shared)
                                },
                                onIgnoreAndContinue: {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventIgnoreVpnConflictAndRetry.shared)
                                }
                            )
                        case .error(let err):
                            VStack(spacing: UjsSpacing.md) {
                                UjsErrorStateView(error: err.error, retryLabel: "重新打开网页认证登录") {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(
                                        event: CampusAuthUiEventOpenWebLogin(
                                            studentId: "",
                                            rememberAccount: true
                                        )
                                    )
                                }
                                Button {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                                } label: {
                                    Text("重试会话检查")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .buttonBorderShape(.capsule)
                            }
                        }
                    } else {
                        UjsLoadingSkeletonView(count: 2)
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle("江苏大学统一身份认证")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .task {
            for await next in session.campusAuthViewModel.state {
                uiState = next
                syncPresentation(for: next)
            }
        }
        .fullScreenCover(item: $activeWebLogin) { item in
            CampusInteractiveWebLoginSheet(
                challenge: item.challenge,
                campusSessionClient: session.container.campusSessionClient,
                diagnosticLogStore: session.container.diagnosticLogStore,
                onComplete: { landingUrl, capturedCookies in
                    activeWebLogin = nil
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventCompleteWebLogin(
                            studentId: item.challenge.studentId.trimmingCharacters(in: .whitespacesAndNewlines),
                            rememberAccount: true,
                            viaWebVpn: item.challenge.viaWebVpn,
                            landingUrl: landingUrl,
                            cookies: capturedCookies
                        )
                    )
                },
                onCancel: {
                    activeWebLogin = nil
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventCancelWebLogin.shared)
                }
            )
        }
        .sensoryFeedback(.impact(weight: .light), trigger: feedbackTrigger)
    }

    private var networkModePicker: some View {
        let currentMode = activeMode(from: uiState)
        return Picker(
            "网络通道",
            selection: Binding(
                get: { currentMode },
                set: { newMode in
                    guard newMode != currentMode else { return }
                    feedbackTrigger += 1
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventSelectNetworkMode(mode: newMode))
                }
            )
        ) {
            Text("自动切换").tag(CampusNetworkMode.auto)
            Text("校内直连").tag(CampusNetworkMode.campusDirect)
            Text("WebVPN").tag(CampusNetworkMode.webvpn)
        }
        .pickerStyle(.segmented)
    }

    @ViewBuilder
    private func signedOutSection(_ signedOut: CampusAuthUiStateSignedOut) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            if let notice = signedOut.noticeMessage, !notice.isEmpty {
                Text(notice)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
            }

            Text("江苏大学统一身份认证采用滑动验证，请在官方网页中完成登录与滑块验证，成功后自动同步会话。")
                .font(.body)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(
                    event: CampusAuthUiEventOpenWebLogin(
                        studentId: "",
                        rememberAccount: true
                    )
                )
            } label: {
                Text("打开统一身份认证网页登录")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)

            Label("凭据仅通过系统 Keychain 加密存于本机，直连学校 CAS/WebVPN，零第三方上传。", systemImage: "lock")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .padding(UjsSpacing.md)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
        }
    }

    private func signingInSection(_ signingIn: CampusAuthUiStateSigningIn) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack(spacing: UjsSpacing.md) {
                ProgressView()
                Text("正在连接 \(modeLabel(signingIn.networkMode))...")
                    .font(.headline)
            }
            if !signingIn.studentId.isEmpty {
                Text("学号：\(signingIn.studentId)")
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func webLoginSection(_ page: CampusAuthUiStateWebLoginRequired) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Text(page.message.isEmpty ? "请在官方统一身份认证页面中完成滑块验证与登录。" : page.message)
                .font(.body)

            Button {
                feedbackTrigger += 1
                activeWebLogin = WebLoginPresentation(challenge: page)
            } label: {
                Text("打开官方滑动验证页")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventCancelWebLogin.shared)
            } label: {
                Text("取消")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func captchaSection(_ challenge: CampusAuthUiStateCaptchaRequired) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Text(challenge.message.isEmpty ? "统一身份认证需要交互验证，请在官方认证页面完成登录。" : challenge.message)
                .font(.body)

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(
                    event: CampusAuthUiEventOpenWebLogin(
                        studentId: "",
                        rememberAccount: true
                    )
                )
            } label: {
                Text("打开统一身份认证网页登录")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func authenticatedSection(_ auth: CampusAuthUiStateAuthenticated) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                Label("已连接江苏大学统一身份认证", systemImage: "checkmark.seal.fill")
                    .font(.headline)
                    .foregroundStyle(UjsSemanticColors.successTint)

                Text("账号：\(auth.studentId)")
                    .font(.body)
                    .monospacedDigit()

                Text("当前网络通道：\(modeLabel(auth.networkMode))")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(
                UjsSemanticColors.successTint.opacity(0.14),
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
            } label: {
                Text("刷新会话状态")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)

            Button(role: .destructive) {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventSignOut.shared)
            } label: {
                Text("退出校内登录")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .tint(UjsSemanticColors.dangerTint)
            .buttonBorderShape(.capsule)

            Text("退出将清除校内凭据、Cookie 与本机课表绑定（切换校内账号前请先退出），不影响第三方生活服务。")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    private func syncPresentation(for state: CampusAuthUiState) {
        switch onEnum(of: state) {
        case .webLoginRequired(let page):
            activeWebLogin = WebLoginPresentation(challenge: page)
        default:
            activeWebLogin = nil
        }
    }

    private func activeMode(from state: CampusAuthUiState?) -> CampusNetworkMode {
        guard let state else { return .auto }
        switch onEnum(of: state) {
        case .signedOut(let v): return v.networkMode
        case .signingIn(let v): return v.networkMode
        case .captchaRequired(let v): return v.networkMode
        case .webLoginRequired(let v): return v.networkMode
        case .authenticated(let v): return v.networkMode
        case .vpnConflict(let v): return v.networkMode
        case .error(let v): return v.networkMode
        }
    }

    private func modeLabel(_ mode: CampusNetworkMode) -> String {
        switch mode {
        case .auto: return "自动切换"
        case .campusDirect: return "校内直连"
        case .webvpn: return "WebVPN"
        }
    }
}

struct CampusConnectionIssue: View {
    @Environment(UjsSession.self) private var session
    let conflict: DomainErrorVpnConflict

    var body: some View {
        UjsVpnConflictStateView(error: conflict, onRetry: {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRetryAfterVpnConflict.shared)
        }, onIgnoreAndContinue: {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventIgnoreVpnConflictAndRetry.shared)
        })
    }
}
