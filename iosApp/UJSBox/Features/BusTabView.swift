import MapKit
import SwiftUI
@preconcurrency import UJSBoxShared

private enum BusDrawerDetent: CaseIterable {
    case collapsed
    case medium
    case expanded

    func height(in totalHeight: CGFloat) -> CGFloat {
        switch self {
        case .collapsed: return max(UjsSpacing.xxl * 6, totalHeight * 0.22)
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
    @State private var searchText = ""
    @State private var previousContentQuery = ""
    @State private var refreshTrigger = 0
    @State private var cameraPosition: MapCameraPosition = .region(
        Self.campusRegion(for: UjsCampusMap.shared.bounds)
    )

    var body: some View {
        let bounds = activeBounds
        let region = Self.campusRegion(for: bounds)
        let cameraBounds = MapCameraBounds(
            centerCoordinateBounds: region,
            minimumDistance: 350,
            maximumDistance: 3200
        )

        GeometryReader { proxy in
            ZStack(alignment: .bottom) {
                Map(position: $cameraPosition, bounds: cameraBounds) {
                    if activeRouteCoordinates.count >= 2 {
                        MapPolyline(coordinates: activeRouteCoordinates)
                            .stroke(.tint, lineWidth: 5)
                    }
                    ForEach(focusedStops, id: \.stopId) { stop in
                        if let coord = mapKitCoordinate(from: stop.location) {
                            Marker(stop.name, systemImage: "mappin.circle.fill", coordinate: coord)
                        }
                    }
                    ForEach(vehicleMarkers, id: \.lineId) { line in
                        if let coord = mapKitCoordinate(from: line.nearestVehicleLocation) {
                            Marker(line.lineNumber, systemImage: "bus.fill", coordinate: coord)
                        }
                    }
                }
                .ignoresSafeArea(edges: .top)

                VStack {
                    UjsGlassContainer(spacing: UjsSpacing.sm) {
                        HStack(spacing: UjsSpacing.sm) {
                            Label(topStatusText, systemImage: "bus")
                                .font(.subheadline.weight(.medium))
                                .lineLimit(1)
                                .truncationMode(.tail)
                                .padding(.horizontal, UjsSpacing.lg)
                                .padding(.vertical, UjsSpacing.sm)
                                .ujsGlassSurface()

                            Spacer(minLength: UjsSpacing.xs)

                            Button {
                                refreshTrigger += 1
                                recenterCamera(to: region)
                            } label: {
                                Image(systemName: "location")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("回到江苏大学校园区域")
                            .ujsGlassButton(prominent: false)

                            Button {
                                refreshTrigger += 1
                                session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
                            } label: {
                                Image(systemName: "arrow.clockwise")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("刷新校内公交")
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
                    searchText: $searchText,
                    drawerHeight: detent.height(in: proxy.size.height),
                    reduceMotion: reduceMotion,
                    onRefresh: {
                        session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
                    },
                    onClearSearch: {
                        searchText = ""
                        session.busViewModel.onEvent(event: BusUiEventUpdateQuery(query: ""))
                    },
                    onToggleSelectLine: { targetId in
                        session.busViewModel.onEvent(event: BusUiEventSelectLine(lineId: targetId))
                    },
                    onLoadSample: {
                        #if DEBUG
                        session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .content))
                        #endif
                    }
                )
            }
        }
        .task {
            for await next in session.busViewModel.state {
                uiState = next
                if case .content(let content) = onEnum(of: next) {
                    if !previousContentQuery.isEmpty && content.query.isEmpty && !searchText.isEmpty {
                        searchText = ""
                    }
                    previousContentQuery = content.query
                }
            }
        }
        .onChange(of: searchText) { _, nextQuery in
            session.busViewModel.onEvent(event: BusUiEventUpdateQuery(query: nextQuery))
        }
        .sensoryFeedback(.selection, trigger: refreshTrigger)
    }

    private var activeBounds: CampusMapBounds {
        if let current = uiState, case .content(let content) = onEnum(of: current) {
            return content.campusBounds
        }
        return UjsCampusMap.shared.bounds
    }

    private var topStatusText: String {
        guard let current = uiState else { return "Apple MapKit · 江苏大学校内公交" }
        if case .content(let content) = onEnum(of: current) {
            if content.isLiveTelemetry {
                return "Apple MapKit · 校车实时位置"
            }
            if content.isOfflineCached {
                return "Apple MapKit · 上次缓存位置"
            }
            if content.isCustomCatalog {
                return "Apple MapKit · 自定义标注线路"
            }
            return "Apple MapKit · 博学线 / 求是线 / 明德线"
        }
        return "Apple MapKit · 江苏大学校内公交"
    }

    private var focusedLine: BusLineSummary? {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else {
            return nil
        }
        if let selectedId = content.selectedLineId,
           let matched = content.lines.first(where: { $0.lineId == selectedId }) {
            return matched
        }
        return content.lines.first
    }

    private var focusedStops: [BusStopSummary] {
        focusedLine?.stops ?? []
    }

    private var activeRouteCoordinates: [CLLocationCoordinate2D] {
        if let routePath = focusedLine?.routePath, routePath.count >= 2 {
            return routePath.compactMap { mapKitCoordinate(from: $0) }
        }
        return focusedStops.compactMap { mapKitCoordinate(from: $0.location) }
    }

    private var vehicleMarkers: [BusLineSummary] {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else {
            return []
        }
        return content.lines
    }

    private func recenterCamera(to region: MKCoordinateRegion) {
        if reduceMotion {
            cameraPosition = .region(region)
        } else {
            withAnimation(.snappy) {
                cameraPosition = .region(region)
            }
        }
    }

    private static func campusRegion(for bounds: CampusMapBounds) -> MKCoordinateRegion {
        let gcjCenter = toGcj02(bounds.center)
        let southWest = toGcj02(GeoPoint(latitude: bounds.southLat, longitude: bounds.westLon, coordinateSystem: .wgs84))
        let northEast = toGcj02(GeoPoint(latitude: bounds.northLat, longitude: bounds.eastLon, coordinateSystem: .wgs84))
        let latDelta = max(0.012, abs(northEast.latitude - southWest.latitude) * 1.08)
        let lonDelta = max(0.012, abs(northEast.longitude - southWest.longitude) * 1.08)
        return MKCoordinateRegion(
            center: CLLocationCoordinate2D(latitude: gcjCenter.latitude, longitude: gcjCenter.longitude),
            span: MKCoordinateSpan(latitudeDelta: latDelta, longitudeDelta: lonDelta)
        )
    }

    private static func toGcj02(_ point: GeoPoint) -> GeoPoint {
        if point.coordinateSystem.name == "WGS84" {
            return CoordinateConverter.shared.wgs84ToGcj02(point: point)
        }
        return point
    }

    private func mapKitCoordinate(from point: GeoPoint?) -> CLLocationCoordinate2D? {
        guard let point else { return nil }
        let gcjPoint = Self.toGcj02(point)
        return CLLocationCoordinate2D(latitude: gcjPoint.latitude, longitude: gcjPoint.longitude)
    }
}

private struct BusDrawerSheet: View {
    let uiState: BusUiState?
    @Binding var detent: BusDrawerDetent
    @Binding var searchText: String
    let drawerHeight: CGFloat
    let reduceMotion: Bool
    let onRefresh: () -> Void
    let onClearSearch: () -> Void
    let onToggleSelectLine: (String?) -> Void
    let onLoadSample: () -> Void

    var body: some View {
        VStack(spacing: UjsSpacing.sm) {
            Capsule()
                .fill(Color.secondary.opacity(0.4))
                .frame(width: UjsSpacing.xxxl, height: UjsSpacing.xs)
                .padding(.top, UjsSpacing.sm)

            HStack {
                Text("江大校内公交（只读）")
                    .font(.headline)
                Spacer()
                Button {
                    let target: BusDrawerDetent = detent == .expanded ? .collapsed : .expanded
                    if reduceMotion {
                        detent = target
                    } else {
                        withAnimation(.snappy) { detent = target }
                    }
                } label: {
                    Text(detent == .expanded ? "收起" : "展开")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .font(.subheadline)
            }
            .padding(.horizontal, UjsSpacing.lg)

            Group {
                if let current = uiState {
                    switch onEnum(of: current) {
                    case .loading:
                        UjsLoadingSkeletonView(count: 2)
                    case .empty:
                        VStack(spacing: UjsSpacing.md) {
                            UjsEmptyStateView(
                                systemImage: "bus",
                                title: "暂无校内公交数据",
                                description: "仅展示江苏大学校内专线（博学线、求是线、明德线），可刷新加载校内线路目录。",
                                actionTitle: "刷新校内公交",
                                onAction: onRefresh
                            )
                            #if DEBUG
                            Button(action: onLoadSample) {
                                Text("加载校内示例线路")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                            #endif
                        }
                    case .error(let err):
                        UjsErrorStateView(error: err.error, onRetry: onRefresh)
                    case .maintenance(let m):
                        UjsMaintenanceStateView(notice: m.notice)
                    case .content(let content):
                        VStack(spacing: UjsSpacing.sm) {
                            HStack(spacing: UjsSpacing.sm) {
                                Image(systemName: "magnifyingglass")
                                    .foregroundStyle(.secondary)
                                TextField("搜索博学线、求是线、明德线或校内站点", text: $searchText)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                if !searchText.isEmpty {
                                    Button(action: onClearSearch) {
                                        Image(systemName: "xmark")
                                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .accessibilityLabel("清空搜索")
                                }
                            }
                            .padding(.horizontal, UjsSpacing.md)
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .background(
                                UjsSemanticColors.surfaceTertiary,
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                            .padding(.horizontal, UjsSpacing.lg)

                            if content.isCustomCatalog || content.isOfflineCached || !(content.inlineNotice ?? "").isEmpty {
                                HStack(spacing: UjsSpacing.sm) {
                                    if content.isCustomCatalog {
                                        Text("自定义标注")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(.tint)
                                    }
                                    if content.isOfflineCached {
                                        Text("历史缓存")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(UjsSemanticColors.warningTint)
                                    }
                                    Text(content.inlineNotice.flatMap { $0.isEmpty ? nil : $0 } ?? "正在显示江苏大学校内公交线路。")
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                }
                                .padding(.horizontal, UjsSpacing.lg)
                            }

                            if content.lines.isEmpty {
                                UjsEmptyStateView(
                                    systemImage: "bus",
                                    title: content.query.isEmpty ? "暂无可用校内线路" : "未找到匹配「\(content.query)」的校内线路",
                                    description: "可尝试搜索博学线、求是线、明德线或“六食堂”“图书馆”“三山楼”。",
                                    actionTitle: content.query.isEmpty ? "刷新" : "清空搜索",
                                    onAction: content.query.isEmpty ? onRefresh : onClearSearch
                                )
                            } else {
                                ScrollView {
                                    LazyVStack(spacing: UjsSpacing.md) {
                                        ForEach(content.lines, id: \.lineId) { line in
                                            let isExpanded = content.selectedLineId == line.lineId
                                            BusLineRowCard(
                                                line: line,
                                                isExpanded: isExpanded,
                                                onTap: {
                                                    onToggleSelectLine(isExpanded ? nil : line.lineId)
                                                }
                                            )
                                        }
                                    }
                                    .padding(.horizontal, UjsSpacing.lg)
                                    .padding(.bottom, UjsSpacing.lg)
                                }
                            }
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
                        Text(line.lineNumber)
                            .font(.headline)
                            .monospacedDigit()
                            .foregroundStyle(.primary)
                        Text(line.directionLabel)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    VStack(alignment: .trailing, spacing: UjsSpacing.xs) {
                        Text(line.stopsAway.map { "距 \($0.intValue) 站" } ?? (line.isLiveTelemetry ? "待发车" : "目录参考"))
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
                    if !line.serviceHours.isEmpty {
                        Text("运营时间：\(line.serviceHours)")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                    if !line.stops.isEmpty {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            ForEach(line.stops, id: \.stopId) { stop in
                                if let loc = stop.location {
                                    Text(String(format: "• %@ (%@ %.5f, %.5f)", stop.name, loc.coordinateSystem.name, loc.latitude, loc.longitude))
                                        .font(.caption)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                } else {
                                    Text("• \(stop.name)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    if let loc = line.nearestVehicleLocation {
                        Text("\(line.isLiveTelemetry ? "实时车辆" : "历史位置") · \(loc.coordinateSystem.name): \(loc.latitude), \(loc.longitude)")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    } else {
                        Text("尚未接入实时校车坐标，地图仅展示江苏大学校园区域与站点")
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
