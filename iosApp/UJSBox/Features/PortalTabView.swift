import SwiftUI
@preconcurrency import UJSBoxShared

struct PortalTabView: View {
    @Environment(UjsSession.self) private var session
    @State private var uiState: PortalUiState?

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .empty:
                    UjsEmptyStateView(
                        systemImage: "square.grid.2x2",
                        title: "校内门户入口未加载",
                        description: "网上办事大厅、校园卡等服务入口将在接入统一身份认证后展示，当前可预览示例服务。",
                        actionTitle: "预览门户服务"
                    ) {
                        session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .content))
                    }
                case .error(let err):
                    UjsErrorStateView(error: err.error) {
                        session.portalViewModel.onEvent(event: PortalUiEventRefresh.shared)
                    }
                case .vpnConflict(let conflict):
                    UjsVpnConflictStateView(
                        error: conflict.error,
                        onRetry: {
                            session.portalViewModel.onEvent(event: PortalUiEventRetryAfterVpnConflict.shared)
                        },
                        onIgnoreAndContinue: {
                            session.portalViewModel.onEvent(event: PortalUiEventIgnoreVpnConflictAndRetry.shared)
                        }
                    )
                case .content(let content):
                    List(content.services, id: \.serviceId) { service in
                        HStack(spacing: UjsSpacing.md) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text(service.title)
                                    .font(.headline)
                                Text(service.subtitle)
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Image(systemName: "arrow.up.right.square")
                                .foregroundStyle(.tint)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .task {
            for await next in session.portalViewModel.state {
                uiState = next
            }
        }
    }
}
