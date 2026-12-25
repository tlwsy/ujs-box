import SwiftUI
@preconcurrency import UJSBoxShared

struct ParcelIdentityPaneView: View {
    let state: ParcelUiStateContent
    let scenePhase: ScenePhase
    let onEvent: (ParcelUiEvent) -> Void
    let onOpenTaobaoAuth: (Bool) -> Void
    let onConfirmLogout: () -> Void

    var body: some View {
        let isChallenge = state.nativeIdentityPhase == .riskControlFallback
        VStack(spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                Text("淘宝身份码")
                    .font(.headline)
                Spacer(minLength: 0)
                if state.hasNativeSession {
                    Button {
                        onEvent(ParcelUiEventRefreshNativeIdentity.shared)
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(state.isLoggingOutOfficialSession)
                    .accessibilityLabel("刷新身份码")
                }

                if state.hasNativeSession || state.hasOfficialSessionHint ||
                    state.nativeIdentityPhase == .ready {
                    Button {
                        onConfirmLogout()
                    } label: {
                        Image(systemName: "rectangle.portrait.and.arrow.right")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(state.isLoggingOutOfficialSession)
                    .accessibilityLabel("退出淘宝官方登录")
                }
            }
            .padding(.horizontal, UjsSpacing.lg)

            if let statusText = identityAlertBanner(state) {
                Text(statusText)
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(identityBannerColor(state))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.md)
                    .padding(.vertical, UjsSpacing.sm)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )
                    .padding(.horizontal, UjsSpacing.lg)
            }

            ZStack {
                if state.isLoggingOutOfficialSession {
                    UjsLoadingSkeletonView(count: 2)
                } else {
                    ParcelNativeIdentityCard(
                        phase: state.nativeIdentityPhase,
                        message: state.nativeIdentityMessage,
                        identity: state.nativeIdentity,
                        onRefresh: {
                            onEvent(ParcelUiEventRefreshNativeIdentity.shared)
                        },
                        onExpandBarcode: {
                            onEvent(ParcelUiEventToggleNativeCodeExpanded.shared)
                        },
                        onOpenTaobaoAuth: {
                            onOpenTaobaoAuth(isChallenge)
                        }
                    )
                }

                // Prevent dynamic identity codes from leaking in app-switcher snapshots or lock screen.
                if scenePhase != .active && state.nativeIdentity.isRenderable {
                    VStack(spacing: UjsSpacing.sm) {
                        Image(systemName: "lock.shield")
                            .font(.largeTitle)
                            .foregroundStyle(.secondary)
                        Text("已隐藏动态身份码")
                            .font(.headline)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(.ultraThinMaterial)
                }
            }
            .privacySensitive()
            .background(Color(.systemBackground))
            .clipShape(RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.bottom, UjsSpacing.md)
        }
    }

    private func identityAlertBanner(_ state: ParcelUiStateContent) -> String? {
        if state.isLoggingOutOfficialSession { return "正在退出…" }
        switch state.nativeIdentityPhase {
        case .expired: return "已过期"
        case .riskControlFallback: return "需安全验证"
        case .errorFallback: return "加载失败"
        case .ready, .loginRequired, .idle, .loading: return nil
        }
    }

    private func identityBannerColor(_ state: ParcelUiStateContent) -> Color {
        switch state.nativeIdentityPhase {
        case .ready: return .accentColor
        case .expired, .riskControlFallback: return UjsSemanticColors.warningTint
        case .errorFallback: return UjsSemanticColors.dangerTint
        case .loginRequired: return .primary
        case .idle, .loading: return .secondary
        }
    }
}
