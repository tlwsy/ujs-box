import SwiftUI
@preconcurrency import UJSBoxShared

struct ServicesHubView: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dynamicTypeSize) private var typeSize
    let hub: CampusHubState?
    var onLogin: (() -> Void)? = nil

    var body: some View {
        ScrollView {
            if let hub {
                VStack(alignment: .leading, spacing: UjsSpacing.xxl) {
                    if hub.preferenceError {
                        Label("未能读写本机偏好，请稍后重试置顶操作。", systemImage: "exclamationmark.triangle")
                            .font(.subheadline)
                            .foregroundStyle(UjsSemanticColors.warningTint)
                    }
                    if !hub.pinned.isEmpty && hub.query.isEmpty {
                        VStack(alignment: .leading, spacing: UjsSpacing.md) {
                            sectionTitle("常用置顶")
                            ServiceShortcuts(services: hub.pinned, pinned: hub.pinned)
                        }
                    }
                    if !hub.query.isEmpty && !hub.quickActions.isEmpty {
                        VStack(alignment: .leading, spacing: UjsSpacing.md) {
                            sectionTitle("直达功能")
                            VStack(spacing: 0) {
                                ForEach(Array(hub.quickActions.enumerated()), id: \.element.id) { index, action in
                                    if index > 0 { Divider() }
                                    Button {
                                        session.openQuickAction(action.target)
                                    } label: {
                                        quickActionRow(action)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, UjsSpacing.lg)
                            .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                        }
                    }
                    if hub.groups.isEmpty && hub.quickActions.isEmpty {
                        UjsEmptyStateView(
                            systemImage: "magnifyingglass",
                            title: "没有找到服务或功能",
                            description: "试试搜索“电费”“付款码”“成绩”或“控水”。",
                            actionTitle: "清除搜索"
                        ) {
                            session.campusHubViewModel.search(query: "")
                        }
                    } else {
                        ForEach(hub.groups, id: \.title) { group in
                            serviceGroup(group, pinned: hub.pinned)
                        }
                        if hub.query.isEmpty {
                            Text("长按服务可置顶到今日快捷栏。带箭头的校内网页在隔离窗口中打开，关闭后清除网页数据。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .padding(UjsSpacing.lg)
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .background(UjsSemanticColors.surfaceGrouped)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    session.openUnifiedScanner()
                } label: {
                    Label("扫一扫", systemImage: "qrcode.viewfinder")
                }
            }
        }
        .searchable(text: Binding(
            get: { hub?.query ?? "" },
            set: { session.campusHubViewModel.search(query: $0) }
        ), placement: .navigationBarDrawer(displayMode: .always), prompt: "搜索服务或功能（如电费、付款码、成绩）")
        .refreshable { await refreshServices() }
    }

    private func refreshServices() async {
        session.portalViewModel.onEvent(event: PortalUiEventRefresh.shared)
        await dashboard.refreshCampusBadges(using: session)
    }

    private func sectionTitle(_ title: String) -> some View {
        Text(title)
            .font(.title3.bold())
            .accessibilityAddTraits(.isHeader)
    }

    private func serviceGroup(_ group: CampusServiceGroup, pinned: [CampusService]) -> some View {
        let native = group.services.filter { !$0.web }
        let web = group.services.filter(\.web)
        let columns = typeSize.isAccessibilitySize || native.count == 1 ? 1 : 2
        return VStack(alignment: .leading, spacing: UjsSpacing.md) {
            sectionTitle(group.title)
            if !native.isEmpty {
                LazyVGrid(
                    columns: Array(repeating: GridItem(.flexible(), spacing: UjsSpacing.md, alignment: .top), count: columns),
                    spacing: UjsSpacing.md
                ) {
                    ForEach(native, id: \.key) { service in
                        let isPinned = pinned.contains { $0.key == service.key }
                        CampusServiceLink(service: service, isPinned: isPinned) {
                            nativeCard(service, isPinned: isPinned)
                        }
                    }
                }
            }
            if !web.isEmpty {
                VStack(spacing: 0) {
                    PortalStatusView(onLogin: onLogin)
                    ForEach(web, id: \.key) { service in
                        if service.key != web.first?.key { Divider() }
                        let isPinned = pinned.contains { $0.key == service.key }
                        CampusServiceLink(service: service, isPinned: isPinned) {
                            webRow(service, isPinned: isPinned)
                        }
                    }
                }
                .padding(.horizontal, UjsSpacing.lg)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            }
        }
    }

    private func nativeCard(_ service: CampusService, isPinned: Bool) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack {
                Image(systemName: service.hubSymbol)
                    .font(.title2)
                    .foregroundStyle(.tint)
                Spacer()
                if isPinned { pinIndicator }
                Image(systemName: "chevron.forward")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            Text(service.title).font(.headline)
            ServiceBadge(key: service.key)
            Text(service.subtitle).font(.subheadline).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
        .contentShape(Rectangle())
    }

    private func webRow(_ service: CampusService, isPinned: Bool) -> some View {
        HStack(spacing: UjsSpacing.md) {
            Image(systemName: service.hubSymbol)
                .foregroundStyle(.tint)
                .frame(width: UjsSpacing.xxl)
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(service.title).font(.body)
                Text(service.subtitle).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            if isPinned { pinIndicator }
            Image(systemName: "arrow.up.right")
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .frame(minHeight: UjsTouchTarget.minimum)
        .padding(.vertical, UjsSpacing.sm)
        .contentShape(Rectangle())
    }

    private var pinIndicator: some View {
        Image(systemName: "pin.fill").font(.caption).foregroundStyle(.tint)
    }

    private func quickActionRow(_ action: CampusQuickAction) -> some View {
        HStack(spacing: UjsSpacing.md) {
            Image(systemName: action.target.hubSymbol)
                .foregroundStyle(.tint)
                .frame(width: UjsSpacing.xxl)
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(action.title).font(.body)
                Text(action.subtitle).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.forward")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .frame(minHeight: UjsTouchTarget.minimum)
        .padding(.vertical, UjsSpacing.sm)
        .contentShape(Rectangle())
    }
}

private extension CampusActionTarget {
    var hubSymbol: String {
        switch self {
        case .scan: return "qrcode.viewfinder"
        case .cardPaymentCode: return "qrcode"
        case .cardElectricity: return "bolt.fill"
        case .cardBills: return "creditcard"
        case .parcelIdentityCode: return "qrcode"
        case .parcelPickupCodes: return "shippingbox"
        case .academicTimetable, .academicExams: return "calendar"
        case .academicGrades: return "graduationcap"
        case .waterControl: return "drop"
        case .bathCode: return "shower"
        case .laundryReminder: return "washer"
        case .studyClassroom: return "studentdesk"
        case .busMap: return "bus"
        case .mailInbox: return "envelope"
        case .volunteerHours: return "heart"
        case .accountCenter: return "person.crop.circle"
        case .settings: return "slider.horizontal.3"
        }
    }
}

struct ServiceShortcuts: View {
    let services: [CampusService]
    let pinned: [CampusService]
    @Namespace private var shortcuts

    var body: some View {
        ScrollView(.horizontal) {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                HStack(spacing: UjsSpacing.sm) {
                    ForEach(services, id: \.key) { service in
                        let isPinned = pinned.contains { $0.key == service.key }
                        CampusServiceLink(service: service, isPinned: isPinned) {
                            HStack(spacing: UjsSpacing.sm) {
                                Label(service.title, systemImage: service.hubSymbol)
                                if service.web {
                                    Image(systemName: "arrow.up.right")
                                } else {
                                    ServiceBadge(key: service.key)
                                }
                            }
                            .font(.subheadline.weight(.medium))
                            .padding(.horizontal, UjsSpacing.lg)
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .ujsGlassSurface(interactive: true)
                            .ujsGlassEffectID(service.key, in: shortcuts)
                        }
                    }
                }
            }
        }
        .scrollIndicators(.hidden)
    }
}

private struct ServiceBadge: View {
    @Environment(DashboardSnapshot.self) private var dashboard
    let key: String

    var body: some View {
        if let value = dashboard.badge(for: key) {
            Text(value)
                .font(.caption.bold())
                .monospacedDigit()
                .foregroundStyle(
                    (key == "water" && dashboard.waterActivity?.warning == true)
                        ? UjsSemanticColors.dangerTint
                        : (key == "bath" && dashboard.bath?.isLowBalance == true
                            ? UjsSemanticColors.warningTint
                            : Color.accentColor)
                )
                .privacySensitive()
        }
    }
}

private struct CampusServiceLink<Content: View>: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    let service: CampusService
    let isPinned: Bool
    @ViewBuilder let label: () -> Content

    var body: some View {
        Group {
            if service.web {
                Button {
                    session.portalViewModel.onEvent(event: PortalUiEventOpenService(serviceId: service.key))
                } label: { label() }
            } else if let route = UjsSession.ServiceRoute(rawValue: service.key) {
                NavigationLink(value: route) { label() }
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(service.title)
        .accessibilityValue([dashboard.badge(for: service.key), isPinned ? "已置顶" : nil].compactMap { $0 }.joined(separator: "，"))
        .accessibilityHint(service.web ? "在校内网页中打开" : service.subtitle)
        .accessibilityAction(named: Text(pinTitle)) { togglePin() }
        .contextMenu {
            Button(pinTitle, systemImage: isPinned ? "pin.slash" : "pin") { togglePin() }
        }
    }

    private var pinTitle: String { isPinned ? "取消置顶" : "置顶到今日快捷栏" }

    private func togglePin() {
        session.campusHubViewModel.togglePin(key: service.key)
    }
}

private extension CampusService {
    var hubSymbol: String {
        switch key {
        case "mail": "envelope"
        case "volunteer": "heart"
        case "water": "drop"
        case "bath": "shower"
        case "laundry": "washer"
        case "parcel": "shippingbox"
        case "card": "creditcard"
        case "bus": "bus"
        case "study": "studentdesk"
        case "jwxt": "graduationcap"
        case "ehall": "building.columns"
        case "jwc": "calendar"
        case "lib": "books.vertical"
        case "cas": "lock.shield"
        default: "square.grid.2x2"
        }
    }
}
