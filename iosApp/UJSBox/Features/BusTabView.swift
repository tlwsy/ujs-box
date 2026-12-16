import MapKit
import SwiftUI
@preconcurrency import UJSBoxShared

private enum BusDrawerDetent: CaseIterable {
    case collapsed
    case medium
    case expanded

    func height(in totalHeight: CGFloat) -> CGFloat {
        switch self {
        case .collapsed: return min(totalHeight * 0.60, max(UjsSpacing.xxxl * 6, totalHeight * 0.24))
        case .medium: return min(totalHeight * 0.78, max(UjsSpacing.xxxl * 8, totalHeight * 0.5))
        case .expanded: return totalHeight * 0.9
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

private struct VehicleAnnotationItem: Identifiable {
    let id: String
    let coordinate: CLLocationCoordinate2D
    let shortLineName: String
    let statusTitle: String
    let isLive: Bool
    let isDelayed: Bool

    var priorityOrder: Int {
        if isLive { return 3 }
        if isDelayed { return 2 }
        return 1
    }

    var accentColor: Color {
        if isLive { return UjsSemanticColors.successTint }
        if isDelayed { return UjsSemanticColors.warningTint }
        return .secondary
    }
}

private struct StopAnnotationItem: Identifiable {
    let id: String
    let name: String
    let coordinate: CLLocationCoordinate2D
    let isSelected: Bool
}

private extension BusLineSummary {
    // 自定义源可能只提供线路级的定位或到站预报。
    var hasLiveData: Bool {
        vehicles.isEmpty ? isLiveTelemetry : liveVehicleCount > 0
    }

    var shortBadgeLabel: String {
        if lineId == "campus-boxue" || lineNumber.contains("博学") { return "博学" }
        if lineId == "campus-qiushi" || lineNumber.contains("求是") { return "求是" }
        if lineId == "campus-mingde" || lineNumber.contains("明德") { return "明德" }
        return String(lineNumber.prefix(2))
    }
}

struct BusTabView: View {
    let isActive: Bool

    @Environment(UjsSession.self) private var session
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var uiState: BusUiState?
    @State private var locationBridge = BusLocationBridge()
    @State private var detent: BusDrawerDetent = .medium
    @State private var searchText = ""
    @State private var refreshTrigger = 0
    @State private var cameraPosition: MapCameraPosition = .region(
        Self.campusRegion(for: UjsCampusMap.shared.bounds)
    )
    @Namespace private var busGlassNamespace

    var body: some View {
        let bounds = activeBounds
        let geometry = mapGeometry
        let selectedBoardingStop = activeBoardingStop
        let region = Self.campusRegion(for: bounds)
        let cameraBounds = MapCameraBounds(
            centerCoordinateBounds: region,
            minimumDistance: 350,
            maximumDistance: 3200
        )
        let stopItems = buildStopAnnotations(geometry: geometry, selectedBoardingStop: selectedBoardingStop)
        let vehicleItems = buildVehicleAnnotations(lines: vehicleMarkers)

        GeometryReader { proxy in
            ZStack(alignment: .bottom) {
                Map(position: $cameraPosition, bounds: cameraBounds) {
                    ForEach(geometry?.paths ?? [], id: \.pathId) { path in
                        MapPolyline(coordinates: path.points.compactMap { mapKitCoordinate(from: $0) })
                            .stroke(.tint, lineWidth: 5)
                    }

                    ForEach(stopItems) { stop in
                        Annotation(stop.name, coordinate: stop.coordinate, anchor: .center) {
                            if stop.isSelected {
                                HStack(spacing: UjsSpacing.xs) {
                                    Image(systemName: "mappin.and.ellipse")
                                        .font(.caption2.weight(.bold))
                                    Text(stop.name)
                                        .font(.caption2.weight(.semibold))
                                        .lineLimit(1)
                                }
                                .foregroundStyle(.primary)
                                .padding(.horizontal, UjsSpacing.sm)
                                .padding(.vertical, UjsSpacing.xs)
                                .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
                                .overlay(Capsule().stroke(Color.accentColor, lineWidth: 2))
                                .accessibilityLabel("当前候车站 \(stop.name)")
                            } else {
                                Circle()
                                    .fill(UjsSemanticColors.surfaceSecondary)
                                    .frame(width: UjsSpacing.sm, height: UjsSpacing.sm)
                                    .overlay(Circle().stroke(Color.accentColor, lineWidth: 2))
                                    .accessibilityLabel("站点 \(stop.name)")
                            }
                        }
                        .annotationTitles(.hidden)
                    }

                    ForEach(vehicleItems) { vehicle in
                        Annotation("\(vehicle.shortLineName) · \(vehicle.statusTitle)", coordinate: vehicle.coordinate, anchor: .center) {
                            HStack(spacing: UjsSpacing.xs) {
                                Image(systemName: vehicle.isLive ? "bus.fill" : "clock.fill")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(vehicle.accentColor)
                                Text(vehicle.shortLineName)
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(vehicle.isLive || vehicle.isDelayed ? .primary : .secondary)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, UjsSpacing.sm)
                            .padding(.vertical, UjsSpacing.xs)
                            .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
                            .overlay(
                                Capsule().stroke(
                                    vehicle.accentColor,
                                    style: StrokeStyle(
                                        lineWidth: vehicle.isLive ? 2 : 1.5,
                                        dash: vehicle.isDelayed ? [3, 2] : []
                                    )
                                )
                            )
                        }
                        .annotationTitles(.hidden)
                    }
                }
                .ignoresSafeArea(edges: .top)

                VStack {
                    UjsGlassContainer(spacing: UjsSpacing.sm) {
                        HStack(spacing: UjsSpacing.sm) {
                            Label(topStatusText, systemImage: "bus.fill")
                                .font(.subheadline.weight(.medium))
                                .lineLimit(2)
                                .monospacedDigit()
                                .padding(.horizontal, UjsSpacing.lg)
                                .padding(.vertical, UjsSpacing.sm)
                                .ujsGlassSurface()
                                .ujsGlassEffectID("busStatus", in: busGlassNamespace)

                            Spacer(minLength: UjsSpacing.xs)

                            Button {
                                refreshTrigger += 1
                                recenterCamera(to: region)
                            } label: {
                                Image(systemName: "map")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("回到江苏大学校园区域")
                            .ujsGlassButton(prominent: false)
                            .ujsGlassEffectID("busRecenter", in: busGlassNamespace)

                            Button {
                                refreshTrigger += 1
                                session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
                            } label: {
                                Image(systemName: "arrow.clockwise")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("刷新校内公交")
                            .ujsGlassButton(prominent: false)
                            .ujsGlassEffectID("busRefresh", in: busGlassNamespace)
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
                    trackedBusLineId: session.liveActivities.trackedBusLineId,
                    liveActivityNotice: session.liveActivities.busActivityNotice,
                    onRefresh: {
                        refreshTrigger += 1
                        session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
                    },
                    onClearSearch: {
                        searchText = ""
                        session.busViewModel.onEvent(event: BusUiEventUpdateQuery(query: ""))
                    },
                    onToggleSelectLine: { targetId in
                        session.busViewModel.onEvent(event: BusUiEventSelectLine(lineId: targetId))
                    },
                    onSelectBoardingStop: { name in
                        session.busViewModel.onEvent(event: BusUiEventSelectBoardingStop(name: name))
                    },
                    onLocate: {
                        session.busViewModel.onEvent(event: BusUiEventLocateNearestStop.shared)
                    },
                    onToggleLiveActivity: { line, boardingStop in
                        session.liveActivities.toggleBusActivity(line: line, boardingStop: boardingStop)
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
                guard !Task.isCancelled else { return }
                uiState = next
                if case .content(let content) = onEnum(of: next) {
                    if searchText != content.query { searchText = content.query }
                    session.liveActivities.syncBusContent(content)
                }
            }
        }
        .onChange(of: locationRequest?.requestId, initial: true) { _, _ in
            locationBridge.update(locationRequest, viewModel: session.busViewModel)
        }
        .onDisappear {
            locationBridge.cancel()
        }
        .onChange(of: searchText) { _, nextQuery in
            if let uiState, case .content(let current) = onEnum(of: uiState), current.query == nextQuery { return }
            session.busViewModel.onEvent(event: BusUiEventUpdateQuery(query: nextQuery))
        }
        .sensoryFeedback(.selection, trigger: refreshTrigger)
    }

    private var locationRequest: BusLocationRequest? {
        guard isActive, let uiState, case .content(let content) = onEnum(of: uiState) else { return nil }
        return content.nearby.request
    }

    private var activeBounds: CampusMapBounds {
        if let current = uiState, case .content(let content) = onEnum(of: current) {
            return content.campusBounds
        }
        return UjsCampusMap.shared.bounds
    }

    private var activeBoardingStop: String? {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else { return nil }
        return content.boardingStop
    }

    private var topStatusText: String {
        guard let current = uiState else { return "江大校园图 · 校内公交" }
        if case .content(let content) = onEnum(of: current) {
            if content.isOfflineCached { return "校车历史位置 · 离线缓存" }
            let lines = content.mapLines
            let hasHistory = lines.contains { line in
                line.vehicles.contains { !$0.isLive } ||
                    (line.vehicles.isEmpty && line.nearestVehicleLocation != nil && !line.isLiveTelemetry)
            }
            if lines.contains(where: { $0.hasLiveData }) {
                let live = lines.reduce(0) { $0 + Int($1.liveVehicleCount) }
                if hasHistory { return "实时与历史位置" }
                return live > 0 ? "校内公交 · \(live) 辆在线" : "校车实时更新"
            }
            if hasHistory {
                return "校车历史位置"
            }
            if content.isCustomCatalog {
                return "江大校园图 · 自定义标注线路"
            }
            if lines.contains(where: { $0.telemetryError != nil }) { return "车辆定位暂不可用" }
            return "校内公交 · 暂无实时位置"
        }
        return "江大校园图 · 校内公交"
    }

    private var mapGeometry: BusMapGeometry? {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else { return nil }
        return content.mapGeometry
    }

    private var vehicleMarkers: [BusLineSummary] {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else {
            return []
        }
        return content.mapLines
    }

    private func buildStopAnnotations(
        geometry: BusMapGeometry?,
        selectedBoardingStop: String?
    ) -> [StopAnnotationItem] {
        let items: [StopAnnotationItem] = (geometry?.stops ?? []).compactMap { stop in
            guard let coord = mapKitCoordinate(from: stop.location) else { return nil }
            let selected = isSelectedBoardingStop(stop.name, selected: selectedBoardingStop)
            return StopAnnotationItem(id: stop.stopId, name: stop.name, coordinate: coord, isSelected: selected)
        }
        // Source order governs z-order in iOS 17 MapKit: place selected stop last.
        return items.sorted { lhs, rhs in
            !lhs.isSelected && rhs.isSelected
        }
    }

    private func buildVehicleAnnotations(lines: [BusLineSummary]) -> [VehicleAnnotationItem] {
        var items: [VehicleAnnotationItem] = []
        for line in lines {
            let shortName = line.shortBadgeLabel
            if line.vehicles.isEmpty {
                if let coord = mapKitCoordinate(from: line.nearestVehicleLocation) {
                    items.append(
                        VehicleAnnotationItem(
                            id: "summary-\(line.lineId)",
                            coordinate: coord,
                            shortLineName: shortName,
                            statusTitle: line.isLiveTelemetry ? "实时位置" : "历史位置",
                            isLive: line.isLiveTelemetry,
                            isDelayed: false
                        )
                    )
                }
            } else {
                for vehicle in line.vehicles {
                    if let coord = mapKitCoordinate(from: vehicle.location) {
                        items.append(
                            VehicleAnnotationItem(
                                id: vehicle.markerId,
                                coordinate: coord,
                                shortLineName: shortName,
                                statusTitle: vehicle.statusText,
                                isLive: vehicle.isLive,
                                isDelayed: vehicle.isDelayed
                            )
                        )
                    }
                }
            }
        }
        // Render history first and live fixes last so live buses stay on top.
        return items.sorted { $0.priorityOrder < $1.priorityOrder }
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
    @FocusState private var searching: Bool
    let uiState: BusUiState?
    @Binding var detent: BusDrawerDetent
    @Binding var searchText: String
    let drawerHeight: CGFloat
    let reduceMotion: Bool
    let trackedBusLineId: String?
    let liveActivityNotice: String?
    let onRefresh: () -> Void
    let onClearSearch: () -> Void
    let onToggleSelectLine: (String?) -> Void
    let onSelectBoardingStop: (String?) -> Void
    let onLocate: () -> Void
    let onToggleLiveActivity: (BusLineSummary, String?) -> Void
    let onLoadSample: () -> Void

    var body: some View {
        VStack(spacing: UjsSpacing.sm) {
            VStack(spacing: UjsSpacing.xs) {
                Capsule()
                    .fill(Color.secondary.opacity(0.4))
                    .frame(width: UjsSpacing.xxxl, height: UjsSpacing.xs)
                    .padding(.top, UjsSpacing.sm)

                HStack(spacing: UjsSpacing.sm) {
                    if let uiState, case .content(let content) = onEnum(of: uiState), !content.boardingStops.isEmpty {
                        Menu {
                            Button(content.nearby.automatic ? "关闭自动选站，仅看车辆位置" : "仅看车辆位置") {
                                onSelectBoardingStop(nil)
                            }
                            ForEach(content.boardingStops, id: \.self) { name in
                                Button { onSelectBoardingStop(name) } label: {
                                    if name == content.boardingStop { Label(name, systemImage: "checkmark") }
                                    else { Text(name) }
                                }
                            }
                        } label: {
                            Label(content.boardingStop ?? "选择候车站", systemImage: "mappin.and.ellipse")
                                .font(.headline).lineLimit(2)
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityHint("选择本站或仅查看车辆位置")
                        Spacer(minLength: 0)
                        Button(action: onLocate) {
                            let title = content.nearby.automatic ? "重新定位" : "自动选站"
                            ViewThatFits(in: .horizontal) {
                                Label(title, systemImage: "location.fill").fixedSize()
                                Image(systemName: "location.fill").accessibilityLabel(title)
                            }
                            .font(.subheadline)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .disabled(content.nearby.request != nil)
                    } else {
                        Text("校内公交").font(.headline)
                        Spacer()
                    }
                    Button { changeHeight(detent == .expanded ? .collapsed : detent.nextHigher()) } label: {
                        Image(systemName: detent == .expanded ? "chevron.down" : "chevron.up")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel(detent == .expanded ? "收起公交面板" : "展开公交面板")
                    .accessibilityAdjustableAction { direction in
                        switch direction {
                        case .increment: changeHeight(detent.nextHigher())
                        case .decrement: changeHeight(detent.nextLower())
                        @unknown default: break
                        }
                    }
                }
                .padding(.horizontal, UjsSpacing.lg)
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: UjsSpacing.xl)
                    .onEnded { value in
                        let vertical = value.translation.height
                        guard abs(vertical) > UjsSpacing.xxxl else { return }
                        changeHeight(vertical < 0 ? detent.nextHigher() : detent.nextLower())
                    }
            )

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
                        ScrollView { UjsErrorStateView(error: err.error, onRetry: onRefresh) }
                    case .maintenance(let m):
                        ScrollView { UjsMaintenanceStateView(notice: m.notice) }
                    case .content(let content):
                        ScrollView {
                            VStack(spacing: UjsSpacing.sm) {
                                if let liveActivityNotice {
                                    Text(liveActivityNotice).font(.footnote)
                                        .foregroundStyle(UjsSemanticColors.warningTint)
                                        .padding(.horizontal, UjsSpacing.lg)
                                }
                                if detent == .collapsed, let line = content.mapLines.first {
                                    compactLine(line, content: content)
                                    collapsedNotices(content)
                                }
                                drawerControls(content)
                                if detent != .collapsed || content.lines.isEmpty { lineList(content) }
                                if !content.isCustomCatalog, !content.mapGeometry.paths.isEmpty {
                                    Text("线路路网 © OpenStreetMap · ODbL").font(.caption).foregroundStyle(.secondary)
                                }
                            }
                        }
                        .scrollDismissesKeyboard(.interactively)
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
        .padding(.horizontal, UjsSpacing.sm)
        .padding(.bottom, UjsSpacing.sm)
    }

    private func changeHeight(_ target: BusDrawerDetent) {
        if target == .collapsed { searching = false }
        withAnimation(reduceMotion ? nil : .snappy) { detent = target }
    }

    private func compactLine(_ line: BusLineSummary, content: BusUiStateContent) -> some View {
        Button {
            if content.selectedLineId != line.lineId { onToggleSelectLine(line.lineId) }
            changeHeight(.medium)
        } label: {
            BusLineHeader(line: line, cached: content.isOfflineCached)
                .frame(minHeight: UjsTouchTarget.minimum).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, UjsSpacing.lg)
    }

    private func collapsedNotices(_ content: BusUiStateContent) -> some View {
        ForEach(content.mapLines, id: \.lineId) { line in
            if let notice = line.positionNotice {
                Text("\(line.lineNumber) · \(notice)")
                    .font(.footnote)
                    .monospacedDigit()
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
            }
        }
    }

    @ViewBuilder
    private func drawerControls(_ content: BusUiStateContent) -> some View {
        if let notice = content.nearby.notice {
            Text(notice)
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, UjsSpacing.lg)
        }
        HStack(spacing: UjsSpacing.sm) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
            TextField("搜索线路或校内站点", text: $searchText)
                .focused($searching)
                .onChange(of: searching) { _, focused in
                    if focused { changeHeight(.expanded) }
                }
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
    }

    @ViewBuilder
    private func lineList(_ content: BusUiStateContent) -> some View {
        if content.lines.isEmpty {
            UjsEmptyStateView(
                systemImage: "bus",
                title: content.query.isEmpty ? "暂无可用校内线路" : "未找到匹配「\(content.query)」的校内线路",
                description: "可尝试搜索博学线、求是线、明德线或“六食堂”“图书馆”“三山楼”。",
                actionTitle: content.query.isEmpty ? "刷新" : "清空搜索",
                onAction: content.query.isEmpty ? onRefresh : onClearSearch
            )
        } else {
            LazyVStack(spacing: UjsSpacing.md) {
                ForEach(content.lines, id: \.lineId) { line in
                    let isExpanded = content.selectedLineId == line.lineId
                    BusLineRowCard(
                        line: line,
                        isExpanded: isExpanded,
                        cached: content.isOfflineCached,
                        boardingStop: content.boardingStop,
                        isTrackedOnLiveActivity: trackedBusLineId == line.lineId,
                        onTap: {
                            onToggleSelectLine(isExpanded ? nil : line.lineId)
                        },
                        onToggleLiveActivity: {
                            onToggleLiveActivity(line, content.boardingStop)
                        }
                    )
                }
            }
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.bottom, UjsSpacing.lg)
        }
    }
}

private struct BusLineRowCard: View {
    let line: BusLineSummary
    let isExpanded: Bool
    let cached: Bool
    let boardingStop: String?
    let isTrackedOnLiveActivity: Bool
    let onTap: () -> Void
    let onToggleLiveActivity: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Button(action: onTap) {
                BusLineHeader(line: line, cached: cached)
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(isExpanded ? "收起线路和站点" : "展开线路、车辆和站点")

            if isExpanded {
                Divider()
                if let notice = line.positionNotice {
                    Label(notice, systemImage: "info.circle").font(.footnote).monospacedDigit().foregroundStyle(.secondary)
                }

                ForEach(line.vehicles, id: \.markerId) { vehicle in
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("\(vehicle.statusText) · \(vehicle.reportedTime)")
                            .font(.subheadline.weight(.medium))
                        if vehicle.isLive {
                            if let stop = vehicle.nextStopName {
                                Text("下一站：\(stop)")
                                    .font(.subheadline)
                            }
                            if let arrival = vehicle.arrivalText {
                                Text(arrival)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .monospacedDigit()
                }

                if !line.serviceHours.isEmpty {
                    Text("运营时间：\(line.serviceHours)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }

                if !line.stops.isEmpty {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        ForEach(line.stops, id: \.stopId) { stop in
                            let selected = isSelectedBoardingStop(stop.name, selected: boardingStop)
                            HStack(spacing: UjsSpacing.sm) {
                                #if DEBUG
                                if let loc = stop.location {
                                    Text(String(format: "• %@ (%@ %.5f, %.5f)", stop.name, loc.coordinateSystem.name, loc.latitude, loc.longitude))
                                        .font(.caption)
                                        .monospacedDigit()
                                        .foregroundStyle(selected ? Color.accentColor : .secondary)
                                } else {
                                    Text("• \(stop.name)")
                                        .font(.caption)
                                        .foregroundStyle(selected ? Color.accentColor : .secondary)
                                }
                                #else
                                Text("• \(stop.name)")
                                    .font(.caption)
                                    .foregroundStyle(selected ? Color.accentColor : .secondary)
                                #endif

                                if selected {
                                    Text("当前候车站")
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.tint)
                                        .padding(.horizontal, UjsSpacing.xs)
                                        .background(
                                            Color.accentColor.opacity(0.14),
                                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                        )
                                }
                            }
                        }
                    }
                }

                #if DEBUG
                if line.vehicles.isEmpty, let loc = line.nearestVehicleLocation {
                    Text("\(line.isLiveTelemetry ? "实时车辆" : "历史位置") · \(loc.coordinateSystem.name): \(loc.latitude), \(loc.longitude)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                #endif

                Button(action: onToggleLiveActivity) {
                    Label(
                        isTrackedOnLiveActivity ? "停止灵动岛追踪" : "在灵动岛追踪此线路",
                        systemImage: isTrackedOnLiveActivity ? "pin.slash" : "pin"
                    )
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
            }
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceTertiary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }
}

private struct BusLineHeader: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let line: BusLineSummary
    let cached: Bool

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: UjsSpacing.sm))
            : AnyLayout(HStackLayout(spacing: UjsSpacing.md))
        layout {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(line.lineNumber).font(.headline)
                Text(line.directionLabel).font(.subheadline).foregroundStyle(.secondary)
            }
            if !typeSize.isAccessibilitySize { Spacer(minLength: 0) }
            VStack(alignment: typeSize.isAccessibilitySize ? .leading : .trailing, spacing: UjsSpacing.xs) {
                Text(vehicleStatus).font(.headline)
                    .foregroundStyle(!cached && line.hasLiveData ? Color.accentColor : .secondary)
                if !vehicleDetail.isEmpty {
                    Text(vehicleDetail).font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .monospacedDigit()
        .accessibilityElement(children: .combine)
    }

    private var vehicleStatus: String {
        if cached { return "历史缓存" }
        if line.hasLiveData, let stops = line.stopsAway { return "距本站 \(stops.intValue) 站" }
        if let notice = line.arrivalNotice { return notice }
        if line.liveVehicleCount > 0 { return "\(line.liveVehicleCount) 辆在线" }
        if line.telemetryError != nil { return "定位异常" }
        if line.hasLiveData { return "实时更新" }
        if !line.vehicles.isEmpty || line.nearestVehicleLocation != nil { return "历史位置" }
        return "暂无定位"
    }

    private var vehicleDetail: String {
        if cached { return "预报待更新" }
        if line.hasLiveData, let eta = line.etaText { return eta }
        if let vehicle = line.vehicles.first(where: { $0.isLive }) ?? line.vehicles.first {
            return "\(vehicle.statusText) · \(vehicle.reportedTime)"
        }
        return ""
    }
}

private func isSelectedBoardingStop(_ stopName: String, selected: String?) -> Bool {
    guard let selected, !selected.isEmpty else { return false }
    return stopName == selected || stopName.replacingOccurrences(of: "（终点）", with: "") == selected
}
