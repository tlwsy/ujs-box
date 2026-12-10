import MapKit
import SwiftUI
@preconcurrency import UJSBoxShared

private enum BusDrawerDetent: CaseIterable {
    case collapsed
    case medium
    case expanded

    func height(in totalHeight: CGFloat) -> CGFloat {
        switch self {
        case .collapsed: return max(148, totalHeight * 0.22)
        case .medium: return totalHeight * 0.46
        case .expanded: return totalHeight * 0.84
        }
    }

    func nextHigher() -> BusDrawerDetent {
        switch self {
        case .collapsed: return .medium
        case .medium: return .expanded
        case .expanded: return .expanded
        }
    }

    func nextLower() -> BusDrawerDetent {
        switch self {
        case .collapsed: return .collapsed
        case .medium: return .collapsed
        case .expanded: return .medium
        }
    }
}

struct BusTabView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var uiState: BusUiState?
    @State private var detent: BusDrawerDetent = .medium
    @State private var expandedLineId: String?
    @State private var refreshTrigger = 0
    @State private var cameraPosition: MapCameraPosition = .region(
        MKCoordinateRegion(
            center: CLLocationCoordinate2D(latitude: 32.2015, longitude: 119.5125),
            span: MKCoordinateSpan(latitudeDelta: 0.018, longitudeDelta: 0.018)
        )
    )

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .bottom) {
                Map(position: $cameraPosition) {
                    Marker("江苏大学", coordinate: CLLocationCoordinate2D(latitude: 32.2015, longitude: 119.5125))
                    ForEach(vehicleMarkers, id: \.lineId) { line in
                        if let coord = mapKitCoordinate(from: line.nearestVehicleLocation) {
                            Marker("\(line.lineNumber)路", systemImage: "bus", coordinate: coord)
                        }
                    }
                }
                .ignoresSafeArea(edges: .top)

                VStack {
                    UjsGlassContainer(spacing: UjsSpacing.md) {
                        HStack {
                            Label("Apple MapKit · 只读实时公交", systemImage: "bus")
                                .font(.subheadline.weight(.medium))
                                .padding(.horizontal, UjsSpacing.lg)
                                .padding(.vertical, UjsSpacing.sm)
                                .ujsGlassSurface()

                            Spacer()

                            Button {
                                refreshTrigger += 1
                                session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
                            } label: {
                                Image(systemName: "arrow.clockwise")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("刷新实时公交")
                            .ujsGlassButton(prominent: false)
                        }
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.top, UjsSpacing.sm)
                    Spacer()
                }

                BusDrawerSheet(
                    uiState: uiState,
                    detent: $detent,
                    expandedLineId: $expandedLineId,
                    drawerHeight: detent.height(in: proxy.size.height),
                    reduceMotion: reduceMotion,
                    onRefresh: {
                        session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
                    },
                    onLoadSample: {
                        session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .content))
                    }
                )
            }
        }
        .task {
            for await next in session.busViewModel.state {
                uiState = next
            }
        }
        .sensoryFeedback(.selection, trigger: refreshTrigger)
    }

    private var vehicleMarkers: [BusLineSummary] {
        guard let current = uiState else { return [] }
        if case .content(let content) = onEnum(of: current) {
            return content.lines
        }
        return []
    }

    private func mapKitCoordinate(from point: GeoPoint?) -> CLLocationCoordinate2D? {
        guard let point else { return nil }
        let gcjPoint: GeoPoint
        if point.coordinateSystem.name == "WGS84" {
            gcjPoint = CoordinateConverter.shared.wgs84ToGcj02(point: point)
        } else {
            gcjPoint = point
        }
        return CLLocationCoordinate2D(latitude: gcjPoint.latitude, longitude: gcjPoint.longitude)
    }
}

private struct BusDrawerSheet: View {
    let uiState: BusUiState?
    @Binding var detent: BusDrawerDetent
    @Binding var expandedLineId: String?
    let drawerHeight: CGFloat
    let reduceMotion: Bool
    let onRefresh: () -> Void
    let onLoadSample: () -> Void

    var body: some View {
        VStack(spacing: UjsSpacing.sm) {
            Capsule()
                .fill(Color.secondary.opacity(0.4))
                .frame(width: UjsSpacing.xxxl, height: UjsSpacing.xs)
                .padding(.top, UjsSpacing.sm)

            HStack {
                Text("只读实时公交")
                    .font(.headline)
                Spacer()
                Button(detent == .expanded ? "收起" : "展开") {
                    let target: BusDrawerDetent = detent == .expanded ? .collapsed : .expanded
                    if reduceMotion {
                        detent = target
                    } else {
                        withAnimation(.snappy) { detent = target }
                    }
                }
                .font(.subheadline)
                .frame(minHeight: UjsTouchTarget.minimum)
            }
            .padding(.horizontal, UjsSpacing.lg)

            Group {
                if let current = uiState {
                    switch onEnum(of: current) {
                    case .loading:
                        UjsLoadingSkeletonView(count: 2)
                    case .empty:
                        UjsEmptyStateView(
                            systemImage: "bus",
                            title: "暂无线路实时数据",
                            description: "仅展示线路实时位置与到站信息（不含乘车码与支付），当前可加载示例线路。",
                            actionTitle: "加载示例线路",
                            onAction: onLoadSample
                        )
                    case .error(let err):
                        UjsErrorStateView(error: err.error, onRetry: onRefresh)
                    case .maintenance(let m):
                        UjsMaintenanceStateView(notice: m.notice)
                    case .content(let content):
                        ScrollView {
                            LazyVStack(spacing: UjsSpacing.md) {
                                ForEach(content.lines, id: \.lineId) { line in
                                    BusLineRowCard(
                                        line: line,
                                        isExpanded: expandedLineId == line.lineId,
                                        onTap: {
                                            expandedLineId = expandedLineId == line.lineId ? nil : line.lineId
                                        }
                                    )
                                }
                            }
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.bottom, UjsSpacing.lg)
                        }
                    }
                } else {
                    UjsLoadingSkeletonView(count: 2)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .frame(height: drawerHeight)
        .frame(maxWidth: .infinity)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.sheet, style: .continuous)
        )
        .gesture(
            DragGesture(minimumDistance: 20)
                .onEnded { value in
                    let next = value.translation.height < -30 ? detent.nextHigher() : (value.translation.height > 30 ? detent.nextLower() : detent)
                    if reduceMotion {
                        detent = next
                    } else {
                        withAnimation(.snappy) { detent = next }
                    }
                }
        )
        .padding(.horizontal, UjsSpacing.sm)
        .padding(.bottom, UjsSpacing.sm)
    }
}

private struct BusLineRowCard: View {
    let line: BusLineSummary
    let isExpanded: Bool
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                HStack {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("\(line.lineNumber) 路")
                            .font(.headline)
                            .monospacedDigit()
                            .foregroundStyle(.primary)
                        Text("开往 \(line.directionLabel)")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    VStack(alignment: .trailing, spacing: UjsSpacing.xs) {
                        Text(line.stopsAway.map { "距 \($0.intValue) 站" } ?? "待发车")
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(.tint)
                        Text(line.etaMinutes.map { "约 \($0.intValue) 分钟" } ?? "暂无预计")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }

                if isExpanded {
                    if let loc = line.nearestVehicleLocation {
                        Text("\(loc.coordinateSystem.name): \(loc.latitude), \(loc.longitude)")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    } else {
                        Text("当前仅展示线路骨架，Phase 3 将接入实时坐标")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(
                UjsSemanticColors.surfaceTertiary,
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
        }
        .buttonStyle(.plain)
    }
}
