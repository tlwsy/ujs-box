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

private extension BusLineTone {
    var routeColor: Color {
        switch name {
        case "BOXUE": return UjsSemanticColors.busLineBoxue
        case "QIUSHI": return UjsSemanticColors.busLineQiushi
        case "MINGDE": return UjsSemanticColors.busLineMingde
        default: return UjsSemanticColors.busLineGeneric
        }
    }

    var shortChar: String {
        switch name {
        case "BOXUE": return "博"
        case "QIUSHI": return "求"
        case "MINGDE": return "明"
        default: return "车"
        }
    }
}

private struct RoutePolylineItem: Identifiable {
    let id: String
    let coordinates: [CLLocationCoordinate2D]
    let color: Color
    let isHighlighted: Bool
    let isDimmed: Bool
    let isInactive: Bool
}

private struct RouteArrowItem: Identifiable {
    let id: String
    let coordinate: CLLocationCoordinate2D
    let bearingDegrees: Double
    let color: Color
}

private struct VehicleAnnotationItem: Identifiable {
    let id: String
    let lineId: String
    let lineNumber: String
    let shortChar: String
    let coordinate: CLLocationCoordinate2D
    let headingDegrees: Double?
    let routeColor: Color
    let statusTitle: String
    let isLive: Bool
    let isDelayed: Bool
    let isPassed: Bool
    let isArriving: Bool
    let clusterIndex: Int
    let clusterSize: Int
    let priorityOrder: Int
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
    @State private var selectionTrigger = 0
    @State private var arrivalAlertTrigger = 0
    @State private var isUserControllingCamera = false
    @State private var programmaticCameraUpdates = 0
    @State private var followingVehicleId: String?
    @State private var alertArmedLineId: String?
    @State private var arrivalAlertBanner: String?
    @State private var cameraPosition: MapCameraPosition = .region(
        Self.campusRegion(for: UjsCampusMap.shared.bounds)
    )
    @Namespace private var busGlassNamespace

    var body: some View {
        let bounds = activeBounds
        let geometry = mapGeometry
        let selectedBoardingStop = activeBoardingStop
        let selectedVehicle = activeSelectedVehicle
        let region = Self.campusRegion(for: bounds)
        let cameraBounds = MapCameraBounds(
            centerCoordinateBounds: region,
            minimumDistance: 350,
            maximumDistance: 3200
        )
        let routeItems = buildRoutePolylines(geometry: geometry)
        let arrowItems = buildArrowAnnotations(geometry: geometry)
        let stopItems = buildStopAnnotations(geometry: geometry, selectedBoardingStop: selectedBoardingStop)
        let vehicleItems = buildVehicleAnnotations(geometry: geometry)

        GeometryReader { proxy in
            let currentDrawerHeight = detent.height(in: proxy.size.height)
            let mapBottomInset = detent == .expanded ? proxy.size.height * 0.5 : currentDrawerHeight

            ZStack(alignment: .bottom) {
                Map(position: $cameraPosition, bounds: cameraBounds) {
                    // 1. Dimmed & inactive routes underneath
                    ForEach(routeItems.filter { $0.isDimmed || $0.isInactive }) { route in
                        MapPolyline(coordinates: route.coordinates)
                            .stroke(
                                route.color.opacity(route.isDimmed ? 0.26 : 0.42),
                                style: StrokeStyle(
                                    lineWidth: 3,
                                    lineCap: .round,
                                    lineJoin: .round,
                                    dash: route.isInactive ? [5, 4] : []
                                )
                            )
                    }

                    // 2. Highlighted routes with casing stroke for contrast in light/dark map styles
                    ForEach(routeItems.filter { !$0.isDimmed && !$0.isInactive }) { route in
                        MapPolyline(coordinates: route.coordinates)
                            .stroke(
                                UjsSemanticColors.busRouteCasing.opacity(0.92),
                                style: StrokeStyle(lineWidth: 7.5, lineCap: .round, lineJoin: .round)
                            )
                        MapPolyline(coordinates: route.coordinates)
                            .stroke(
                                route.color,
                                style: StrokeStyle(lineWidth: 4.5, lineCap: .round, lineJoin: .round)
                            )
                    }

                    // 3. Directional flow chevrons along one-way loops
                    ForEach(arrowItems) { arrow in
                        Annotation("", coordinate: arrow.coordinate, anchor: .center) {
                            Image(systemName: "chevron.up")
                                .font(.caption2.weight(.black))
                                .foregroundStyle(arrow.color)
                                .shadow(color: UjsSemanticColors.busRouteCasing, radius: 1.5)
                                .rotationEffect(.degrees(arrow.bearingDegrees))
                                .allowsHitTesting(false)
                        }
                        .annotationTitles(.hidden)
                    }

                    // 4. Interactive stops (44pt hit target)
                    ForEach(stopItems) { stop in
                        Annotation(stop.name, coordinate: stop.coordinate, anchor: .center) {
                            Button {
                                selectionTrigger += 1
                                session.busViewModel.onEvent(event: BusUiEventSelectBoardingStop(name: stop.name))
                            } label: {
                                Group {
                                    if stop.isSelected {
                                        HStack(spacing: UjsSpacing.xs) {
                                            Image(systemName: "mappin.and.ellipse")
                                                .font(.caption2.weight(.bold))
                                            Text("候车·\(stop.name)")
                                                .font(.caption2.weight(.semibold))
                                                .lineLimit(1)
                                        }
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, UjsSpacing.sm)
                                        .padding(.vertical, UjsSpacing.xs)
                                        .background(Color.accentColor, in: Capsule())
                                        .overlay(Capsule().stroke(UjsSemanticColors.busRouteCasing, lineWidth: 1.5))
                                    } else {
                                        Circle()
                                            .fill(UjsSemanticColors.surfaceSecondary)
                                            .frame(width: UjsSpacing.md, height: UjsSpacing.md)
                                            .overlay(Circle().stroke(Color.accentColor, lineWidth: 2))
                                    }
                                }
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(stop.isSelected ? "当前候车站 \(stop.name)" : "设为候车站 \(stop.name)")
                        }
                        .annotationTitles(.hidden)
                    }

                    // 5. Heading-rotated, animated, interactive vehicle markers
                    ForEach(vehicleItems) { vehicle in
                        Annotation("\(vehicle.lineNumber) · \(vehicle.statusTitle)", coordinate: vehicle.coordinate, anchor: .center) {
                            Button {
                                selectionTrigger += 1
                                session.busViewModel.onEvent(event: BusUiEventSelectVehicle(markerId: vehicle.id))
                            } label: {
                                BusVehiclePinView(
                                    vehicle: vehicle,
                                    isSelected: selectedVehicle?.markerId == vehicle.id,
                                    reduceMotion: reduceMotion
                                )
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                                .contentShape(Circle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("\(vehicle.lineNumber) \(vehicle.statusTitle)")
                        }
                        .annotationTitles(.hidden)
                    }
                }
                .safeAreaPadding(.bottom, mapBottomInset)
                .ignoresSafeArea(edges: .top)
                .onMapCameraChange(frequency: .onEnd) { _ in
                    if programmaticCameraUpdates > 0 {
                        programmaticCameraUpdates -= 1
                    } else {
                        isUserControllingCamera = true
                        followingVehicleId = nil
                    }
                }
                .onTapGesture {
                    if selectedVehicle != nil {
                        session.busViewModel.onEvent(event: BusUiEventSelectVehicle(markerId: nil))
                    }
                }

                // Top floating Liquid Glass status bar + arrival alert banner
                VStack(spacing: UjsSpacing.sm) {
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
                                isUserControllingCamera = false
                                followingVehicleId = nil
                                focusSmartRegion(fallback: region)
                            } label: {
                                Image(systemName: "location.viewfinder")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("回到最佳视角")
                            .ujsGlassButton(prominent: isUserControllingCamera || followingVehicleId != nil)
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

                    if let banner = arrivalAlertBanner {
                        HStack(spacing: UjsSpacing.sm) {
                            Image(systemName: "bus.fill")
                                .foregroundStyle(UjsSemanticColors.successTint)
                            Text(banner)
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .lineLimit(1)
                            Spacer(minLength: 0)
                            Button {
                                arrivalAlertBanner = nil
                            } label: {
                                Image(systemName: "xmark")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("关闭到站提醒")
                        }
                        .padding(.horizontal, UjsSpacing.md)
                        .padding(.vertical, UjsSpacing.xs)
                        .ujsGlassSurface(cornerRadius: UjsRadius.card, tint: UjsSemanticColors.successTint)
                    }

                    Spacer()
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.top, UjsSpacing.sm)

                // Floating Liquid Glass card for selected vehicle right above bottom drawer
                if let selectedVehicle, detent != .expanded {
                    let isFollowing = followingVehicleId == selectedVehicle.markerId
                    SelectedVehicleGlassCard(
                        vehicle: selectedVehicle,
                        boardingStop: selectedBoardingStop,
                        isFollowing: isFollowing,
                        onToggleFollow: {
                            selectionTrigger += 1
                            if isFollowing {
                                followingVehicleId = nil
                            } else {
                                isUserControllingCamera = false
                                followingVehicleId = selectedVehicle.markerId
                                moveCameraToVehicle(selectedVehicle)
                            }
                        },
                        onDismiss: {
                            if isFollowing { followingVehicleId = nil }
                            session.busViewModel.onEvent(event: BusUiEventSelectVehicle(markerId: nil))
                        }
                    )
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.bottom, currentDrawerHeight + UjsSpacing.md)
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
                }

                BusDrawerSheet(
                    uiState: uiState,
                    detent: $detent,
                    searchText: $searchText,
                    drawerHeight: currentDrawerHeight,
                    reduceMotion: reduceMotion,
                    trackedBusLineId: session.liveActivities.trackedBusLineId,
                    liveActivityNotice: session.liveActivities.busActivityNotice,
                    alertArmedLineId: alertArmedLineId,
                    onRefresh: {
                        refreshTrigger += 1
                        session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
                    },
                    onClearSearch: {
                        searchText = ""
                        session.busViewModel.onEvent(event: BusUiEventUpdateQuery(query: ""))
                    },
                    onToggleSelectLine: { targetId in
                        isUserControllingCamera = false
                        followingVehicleId = nil
                        session.busViewModel.onEvent(event: BusUiEventSelectLine(lineId: targetId))
                    },
                    onSelectBoardingStop: { name in
                        selectionTrigger += 1
                        session.busViewModel.onEvent(event: BusUiEventSelectBoardingStop(name: name))
                    },
                    onFocusVehicle: { markerId in
                        selectionTrigger += 1
                        isUserControllingCamera = false
                        followingVehicleId = markerId
                        withAnimation(reduceMotion ? nil : .snappy) { detent = .medium }
                        session.busViewModel.onEvent(event: BusUiEventSelectVehicle(markerId: markerId))
                    },
                    onToggleArrivalAlert: { lineId in
                        selectionTrigger += 1
                        alertArmedLineId = (alertArmedLineId == lineId) ? nil : lineId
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
                    handleFollowAndArrivalUpdates(content)
                }
            }
        }
        .onChange(of: locationRequest?.requestId, initial: true) { _, _ in
            locationBridge.update(locationRequest, viewModel: session.busViewModel)
        }
        .onChange(of: activeSelectedLineId) { _, nextLineId in
            if nextLineId != nil && !isUserControllingCamera {
                focusSmartRegion(fallback: Self.campusRegion(for: activeBounds))
            }
        }
        .onDisappear {
            locationBridge.cancel()
        }
        .onChange(of: searchText) { _, nextQuery in
            if let uiState, case .content(let current) = onEnum(of: uiState), current.query == nextQuery { return }
            session.busViewModel.onEvent(event: BusUiEventUpdateQuery(query: nextQuery))
        }
        .sensoryFeedback(.selection, trigger: refreshTrigger)
        .sensoryFeedback(.selection, trigger: selectionTrigger)
        .sensoryFeedback(.success, trigger: arrivalAlertTrigger)
    }

    private func handleFollowAndArrivalUpdates(_ content: BusUiStateContent) {
        if let followId = followingVehicleId {
            if let vehicle = content.mapGeometry.vehicles.first(where: { $0.markerId == followId }) {
                moveCameraToVehicle(vehicle)
            } else {
                followingVehicleId = nil
            }
        }

        if let armedId = alertArmedLineId {
            guard let stop = content.boardingStop else {
                alertArmedLineId = nil
                return
            }
            if let line = content.lines.first(where: { $0.lineId == armedId }), line.isArrivingSoon {
                arrivalAlertTrigger += 1
                arrivalAlertBanner = "\(line.lineNumber) 即将到达 \(stop)"
                alertArmedLineId = nil
            }
        }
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

    private var activeSelectedLineId: String? {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else { return nil }
        return content.selectedLineId
    }

    private var activeSelectedVehicle: BusMapVehicle? {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else { return nil }
        return content.selectedVehicle
    }

    private var topStatusText: String {
        guard let current = uiState else { return "江大校园图 · 校内公交" }
        if case .content(let content) = onEnum(of: current) {
            if content.isOfflineCached { return "校车历史位置 · 离线缓存" }
            let vehicles = content.mapGeometry.vehicles
            let liveCount = vehicles.filter { $0.isLive }.count
            let delayedCount = vehicles.filter { $0.isDelayed }.count
            if liveCount > 0 {
                return delayedCount > 0 ? "实时 \(liveCount) · 延迟 \(delayedCount)" : "校内公交 · \(liveCount) 辆实时在线"
            }
            if delayedCount > 0 {
                return "校内公交 · \(delayedCount) 辆定位延迟"
            }
            if !vehicles.isEmpty {
                return "校车历史位置 · \(vehicles.count) 辆"
            }
            if content.isCustomCatalog {
                return "江大校园图 · 自定义标注线路"
            }
            if content.mapLines.contains(where: { $0.telemetryError != nil }) { return "车辆定位暂不可用" }
            return "校内公交 · 暂无实时位置"
        }
        return "江大校园图 · 校内公交"
    }

    private var mapGeometry: BusMapGeometry? {
        guard let current = uiState,
              case .content(let content) = onEnum(of: current) else { return nil }
        return content.mapGeometry
    }

    private func buildRoutePolylines(geometry: BusMapGeometry?) -> [RoutePolylineItem] {
        guard let paths = geometry?.paths else { return [] }
        return paths.compactMap { path in
            let baseCoords = path.points.compactMap { mapKitCoordinate(from: $0) }
            guard baseCoords.count >= 2 else { return nil }
            let shifted = offsetCoordinates(baseCoords, meters: Double(path.lateralOffsetSign) * 3.8)
            return RoutePolylineItem(
                id: path.pathId,
                coordinates: shifted,
                color: path.tone.routeColor,
                isHighlighted: path.isHighlighted,
                isDimmed: path.isDimmed,
                isInactive: path.isInactive
            )
        }
    }

    private func buildArrowAnnotations(geometry: BusMapGeometry?) -> [RouteArrowItem] {
        guard let arrows = geometry?.arrows else { return [] }
        return arrows.compactMap { arrow in
            guard let base = mapKitCoordinate(from: arrow.location) else { return nil }
            let coord = shiftCoordinatePerpendicular(
                base,
                bearingDegrees: arrow.bearingDegrees,
                meters: Double(arrow.lateralOffsetSign) * 3.8
            )
            return RouteArrowItem(
                id: arrow.arrowId,
                coordinate: coord,
                bearingDegrees: arrow.bearingDegrees,
                color: arrow.tone.routeColor
            )
        }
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

    private func buildVehicleAnnotations(geometry: BusMapGeometry?) -> [VehicleAnnotationItem] {
        guard let vehicles = geometry?.vehicles else { return [] }
        return vehicles.compactMap { vehicle in
            guard let coord = mapKitCoordinate(from: vehicle.displayLocation) else { return nil }
            return VehicleAnnotationItem(
                id: vehicle.markerId,
                lineId: vehicle.lineId,
                lineNumber: vehicle.lineNumber,
                shortChar: vehicle.tone.shortChar,
                coordinate: coord,
                headingDegrees: vehicle.headingDegrees?.doubleValue,
                routeColor: vehicle.tone.routeColor,
                statusTitle: vehicle.statusText,
                isLive: vehicle.isLive,
                isDelayed: vehicle.isDelayed,
                isPassed: vehicle.isLive && vehicle.relation.name == "PASSED",
                isArriving: vehicle.isLive && vehicle.relation.name == "ARRIVING",
                clusterIndex: Int(vehicle.clusterIndex),
                clusterSize: Int(vehicle.clusterSize),
                priorityOrder: Int(vehicle.priorityOrder)
            )
        }.sorted { $0.priorityOrder < $1.priorityOrder }
    }

    private func focusSmartRegion(fallback: MKCoordinateRegion) {
        guard let current = uiState, case .content(let content) = onEnum(of: current) else {
            recenterCamera(to: fallback)
            return
        }
        let geometry = content.mapGeometry
        let stopCoord: CLLocationCoordinate2D? = content.boardingStop.flatMap { stopName in
            geometry.stops.first { isSelectedBoardingStop($0.name, selected: stopName) }
                .flatMap { mapKitCoordinate(from: $0.location) }
        }
        let relevantVehicles = geometry.vehicles.filter { vehicle in
            content.selectedLineId == nil || vehicle.lineId == content.selectedLineId
        }
        let priorityVehicle = relevantVehicles
            .filter { $0.isLive && $0.relation.name != "PASSED" }
            .max(by: { $0.priorityOrder < $1.priorityOrder })
            ?? relevantVehicles.max(by: { $0.priorityOrder < $1.priorityOrder })

        var coords: [CLLocationCoordinate2D] = []
        if let stopCoord, let priorityVehicle, let vCoord = mapKitCoordinate(from: priorityVehicle.displayLocation) {
            coords = [stopCoord, vCoord]
        } else if let selectedId = content.selectedLineId,
                  let line = content.lines.first(where: { $0.lineId == selectedId }) {
            coords = line.routePath.compactMap { mapKitCoordinate(from: $0) }
        }

        guard coords.count >= 2 else {
            recenterCamera(to: fallback)
            return
        }
        let minLat = coords.map(\.latitude).min() ?? fallback.center.latitude
        let maxLat = coords.map(\.latitude).max() ?? fallback.center.latitude
        let minLon = coords.map(\.longitude).min() ?? fallback.center.longitude
        let maxLon = coords.map(\.longitude).max() ?? fallback.center.longitude
        let region = MKCoordinateRegion(
            center: CLLocationCoordinate2D(latitude: (minLat + maxLat) / 2, longitude: (minLon + maxLon) / 2),
            span: MKCoordinateSpan(
                latitudeDelta: max(0.0045, (maxLat - minLat) * 1.45),
                longitudeDelta: max(0.0045, (maxLon - minLon) * 1.45)
            )
        )
        recenterCamera(to: region)
    }

    private func moveCameraToVehicle(_ vehicle: BusMapVehicle) {
        guard let coord = mapKitCoordinate(from: vehicle.displayLocation) else { return }
        let region = MKCoordinateRegion(
            center: coord,
            span: MKCoordinateSpan(latitudeDelta: 0.005, longitudeDelta: 0.005)
        )
        recenterCamera(to: region)
    }

    private func recenterCamera(to region: MKCoordinateRegion) {
        programmaticCameraUpdates += 1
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

    private func shiftCoordinatePerpendicular(
        _ coord: CLLocationCoordinate2D,
        bearingDegrees: Double,
        meters: Double
    ) -> CLLocationCoordinate2D {
        guard abs(meters) > 0.01 else { return coord }
        let rightRad = (bearingDegrees + 90.0) * .pi / 180.0
        let metersPerDegree = 111_194.9266
        let dLat = (cos(rightRad) * meters) / metersPerDegree
        let dLon = (sin(rightRad) * meters) / (metersPerDegree * max(0.2, cos(coord.latitude * .pi / 180.0)))
        return CLLocationCoordinate2D(latitude: coord.latitude + dLat, longitude: coord.longitude + dLon)
    }

    private func offsetCoordinates(
        _ coords: [CLLocationCoordinate2D],
        meters: Double
    ) -> [CLLocationCoordinate2D] {
        guard abs(meters) > 0.01, coords.count >= 2 else { return coords }
        return coords.indices.map { i in
            let prev = i > 0 ? coords[i - 1] : coords[i]
            let next = i + 1 < coords.count ? coords[i + 1] : coords[i]
            let dLon = (next.longitude - prev.longitude) * cos(coords[i].latitude * .pi / 180.0)
            let dLat = next.latitude - prev.latitude
            let bearing = atan2(dLon, dLat) * 180.0 / .pi
            return shiftCoordinatePerpendicular(coords[i], bearingDegrees: bearing, meters: meters)
        }
    }
}

private struct DirectionBeakShape: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.midX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.closeSubpath()
        return path
    }
}

private struct BusVehiclePinView: View {
    let vehicle: VehicleAnnotationItem
    let isSelected: Bool
    let reduceMotion: Bool

    @State private var pulseExpanded = false

    private var clusterOffset: CGSize {
        guard vehicle.clusterSize > 1 else { return .zero }
        let angle = (2.0 * .pi * Double(vehicle.clusterIndex) / Double(vehicle.clusterSize)) - .pi / 4.0
        let radius: Double = Double(UjsSpacing.md)
        return CGSize(width: cos(angle) * radius, height: sin(angle) * radius)
    }

    private var markerOpacity: Double {
        if isSelected { return 1.0 }
        if vehicle.isPassed { return 0.62 }
        if !vehicle.isLive && !vehicle.isDelayed { return 0.78 }
        return 1.0
    }

    private var badgeFill: Color {
        if vehicle.isLive { return vehicle.routeColor }
        if vehicle.isDelayed { return vehicle.routeColor.opacity(0.78) }
        return UjsSemanticColors.surfaceSecondary
    }

    private var badgeInk: Color {
        (vehicle.isLive || vehicle.isDelayed) ? .white : .secondary
    }

    var body: some View {
        let diameter: CGFloat = isSelected ? (UjsSpacing.xxl + UjsSpacing.xs) : UjsSpacing.xxl
        ZStack {
            if vehicle.isLive && !vehicle.isPassed && !reduceMotion {
                Circle()
                    .fill(vehicle.routeColor.opacity(pulseExpanded ? 0.0 : 0.28))
                    .frame(width: diameter * (pulseExpanded ? 1.75 : 1.05), height: diameter * (pulseExpanded ? 1.75 : 1.05))
                    .onAppear {
                        withAnimation(.easeOut(duration: 1.8).repeatForever(autoreverses: false)) {
                            pulseExpanded = true
                        }
                    }
            }

            if isSelected {
                Circle()
                    .stroke(vehicle.routeColor.opacity(0.45), lineWidth: UjsSpacing.xs)
                    .frame(width: diameter + UjsSpacing.sm, height: diameter + UjsSpacing.sm)
            }

            // Directional beak rotated by heading while text stays upright
            if let heading = vehicle.headingDegrees {
                DirectionBeakShape()
                    .fill(badgeFill)
                    .overlay(
                        DirectionBeakShape()
                            .stroke(UjsSemanticColors.busRouteCasing, lineWidth: 1.5)
                    )
                    .frame(width: UjsSpacing.md, height: UjsSpacing.sm)
                    .offset(y: -(diameter / 2 + UjsSpacing.xs))
                    .rotationEffect(.degrees(heading))
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.6), value: heading)
            }

            Circle()
                .fill(badgeFill)
                .frame(width: diameter, height: diameter)
                .overlay(
                    Circle().stroke(UjsSemanticColors.busRouteCasing, lineWidth: 2)
                )
                .overlay {
                    if vehicle.isDelayed {
                        Circle()
                            .stroke(
                                UjsSemanticColors.warningTint,
                                style: StrokeStyle(lineWidth: 2, dash: [3, 2])
                            )
                            .frame(width: diameter + UjsSpacing.xs, height: diameter + UjsSpacing.xs)
                    } else if !vehicle.isLive {
                        Circle()
                            .stroke(Color.secondary.opacity(0.6), lineWidth: 1.5)
                    }
                }

            Text(vehicle.shortChar)
                .font(.caption.weight(.bold))
                .foregroundStyle(badgeInk)

            if vehicle.clusterSize > 1 && vehicle.clusterIndex == 0 {
                Text("\(vehicle.clusterSize)")
                    .font(.caption2.weight(.bold))
                    .monospacedDigit()
                    .foregroundStyle(.white)
                    .padding(.horizontal, UjsSpacing.xs)
                    .background(Color.primary, in: Capsule())
                    .offset(x: diameter * 0.55, y: -diameter * 0.55)
            }
        }
        .opacity(markerOpacity)
        .offset(clusterOffset)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.7), value: vehicle.coordinate.latitude)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.7), value: vehicle.coordinate.longitude)
    }
}

private struct SelectedVehicleGlassCard: View {
    let vehicle: BusMapVehicle
    let boardingStop: String?
    let isFollowing: Bool
    let onToggleFollow: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        let toneColor = vehicle.tone.routeColor
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                Text(vehicle.lineNumber)
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, UjsSpacing.sm)
                    .padding(.vertical, UjsSpacing.xs)
                    .background(toneColor, in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))

                if let rel = vehicle.relationLabel {
                    Text(rel)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(relationForeground)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(relationBackground, in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
                }

                Spacer(minLength: 0)

                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("关闭车辆详情")
            }

            Text(primarySummary)
                .font(.subheadline.weight(.medium))
                .monospacedDigit()
                .lineLimit(2)

            HStack(spacing: UjsSpacing.sm) {
                Text(metaSummary)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Spacer(minLength: UjsSpacing.xs)
                Button(action: onToggleFollow) {
                    Text(isFollowing ? "停止跟随" : "跟随此车")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, UjsSpacing.md)
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: isFollowing, tint: toneColor)
            }
        }
        .padding(UjsSpacing.md)
        .ujsGlassSurface(cornerRadius: UjsRadius.card, interactive: true)
    }

    private var relationForeground: Color {
        switch vehicle.relation.name {
        case "ARRIVING": return UjsSemanticColors.successTint
        case "APPROACHING": return vehicle.tone.routeColor
        default: return .secondary
        }
    }

    private var relationBackground: Color {
        switch vehicle.relation.name {
        case "ARRIVING": return UjsSemanticColors.successTint.opacity(0.16)
        case "APPROACHING": return vehicle.tone.routeColor.opacity(0.14)
        default: return UjsSemanticColors.surfaceTertiary
        }
    }

    private var primarySummary: String {
        var parts: [String] = []
        if let arrival = vehicle.arrivalText, !arrival.isEmpty {
            if let stop = boardingStop, !arrival.contains("本站") {
                parts.append("距\(stop) \(arrival)")
            } else {
                parts.append(arrival)
            }
        }
        if let next = vehicle.nextStopName, !next.isEmpty {
            parts.append("下一站：\(next)")
        }
        return parts.isEmpty ? vehicle.statusText : parts.joined(separator: " · ")
    }

    private var metaSummary: String {
        var parts = [vehicle.statusText]
        if let age = vehicle.ageLabel {
            parts.append(age)
        } else if !vehicle.reportedTime.isEmpty {
            parts.append(vehicle.reportedTime)
        }
        if !vehicle.isSnapped {
            parts.append("偏离常规路段")
        }
        return parts.joined(separator: " · ")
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
    let alertArmedLineId: String?
    let onRefresh: () -> Void
    let onClearSearch: () -> Void
    let onToggleSelectLine: (String?) -> Void
    let onSelectBoardingStop: (String?) -> Void
    let onFocusVehicle: (String) -> Void
    let onToggleArrivalAlert: (String) -> Void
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
            BusLineHeader(line: line, cached: content.isOfflineCached, expanded: false)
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
                        isAlertArmed: alertArmedLineId == line.lineId,
                        onTap: {
                            onToggleSelectLine(isExpanded ? nil : line.lineId)
                        },
                        onFocusVehicle: onFocusVehicle,
                        onSelectStop: { stopName in
                            if content.boardingStops.contains(stopName) {
                                onSelectBoardingStop(stopName)
                            }
                        },
                        onToggleArrivalAlert: {
                            onToggleArrivalAlert(line.lineId)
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
    let isAlertArmed: Bool
    let onTap: () -> Void
    let onFocusVehicle: (String) -> Void
    let onSelectStop: (String) -> Void
    let onToggleArrivalAlert: () -> Void
    let onToggleLiveActivity: () -> Void

    var body: some View {
        let toneColor = line.tone.routeColor
        let servicePeriod = line.currentServicePeriod()
        let serviceHint = line.currentServicePeriodHint()
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Button(action: onTap) {
                BusLineHeader(line: line, cached: cached, expanded: isExpanded)
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(isExpanded ? "收起线路和站点" : "展开线路、车辆和站点")

            if let serviceHint, (!line.hasLiveData || servicePeriod.name == "CLOSING_SOON") {
                Text(serviceHint)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(servicePeriod.name == "CLOSING_SOON" ? UjsSemanticColors.warningTint : .secondary)
            }

            if isExpanded {
                Divider()
                if let notice = line.positionNotice {
                    Label(notice, systemImage: "info.circle").font(.footnote).monospacedDigit().foregroundStyle(.secondary)
                }

                if let boardingStop, line.arrivalNotice != "不经本站" {
                    HStack(spacing: UjsSpacing.sm) {
                        Text(isAlertArmed ? "已开启：距 \(boardingStop) 1 站时轻震提醒" : "到站前 1 站轻震提醒（前台）")
                            .font(.caption)
                            .foregroundStyle(isAlertArmed ? toneColor : .secondary)
                        Spacer(minLength: 0)
                        Button(action: onToggleArrivalAlert) {
                            Text(isAlertArmed ? "已开启" : "提醒我")
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, UjsSpacing.md)
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .tint(toneColor)
                    }
                }

                ForEach(line.vehicles, id: \.markerId) { vehicle in
                    Button {
                        onFocusVehicle(vehicle.markerId)
                    } label: {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            let parts = [
                                vehicle.relationLabel,
                                vehicle.statusText,
                                vehicle.ageLabel ?? vehicle.reportedTime
                            ].compactMap { $0 }
                            Text(parts.joined(separator: " · "))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(vehicle.relation.name == "PASSED" ? .secondary : .primary)
                            if vehicle.isLive {
                                if let stop = vehicle.nextStopName {
                                    Text("下一站：\(stop)")
                                        .font(.subheadline)
                                        .foregroundStyle(.primary)
                                }
                                if let arrival = vehicle.arrivalText {
                                    Text("\(arrival) · 点击定位此车")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                        .monospacedDigit()
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }

                if !line.serviceHours.isEmpty {
                    Text("运营时间：\(line.serviceHours)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }

                if !line.stops.isEmpty {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("沿途站点（点击设为候车站）")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                        ForEach(line.stops, id: \.stopId) { stop in
                            let cleanStop = stop.name.replacingOccurrences(of: "（终点）", with: "")
                            let selected = isSelectedBoardingStop(stop.name, selected: boardingStop)
                            Button {
                                onSelectStop(cleanStop)
                            } label: {
                                HStack(spacing: UjsSpacing.sm) {
                                    #if DEBUG
                                    if let loc = stop.location {
                                        Text(String(format: "• %@ (%@ %.5f, %.5f)", stop.name, loc.coordinateSystem.name, loc.latitude, loc.longitude))
                                            .font(.caption)
                                            .monospacedDigit()
                                            .foregroundStyle(selected ? toneColor : .secondary)
                                    } else {
                                        Text("• \(stop.name)")
                                            .font(.caption)
                                            .foregroundStyle(selected ? toneColor : .secondary)
                                    }
                                    #else
                                    Text("• \(stop.name)")
                                        .font(.caption)
                                        .foregroundStyle(selected ? toneColor : .secondary)
                                    #endif

                                    if selected {
                                        Text("当前候车站")
                                            .font(.caption2.weight(.semibold))
                                            .foregroundStyle(toneColor)
                                            .padding(.horizontal, UjsSpacing.xs)
                                            .background(
                                                toneColor.opacity(0.14),
                                                in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                            )
                                    }
                                    Spacer(minLength: 0)
                                }
                                .frame(minHeight: UjsTouchTarget.minimum)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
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
                .tint(toneColor)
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
    let expanded: Bool

    var body: some View {
        let toneColor = line.tone.routeColor
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: UjsSpacing.sm))
            : AnyLayout(HStackLayout(spacing: UjsSpacing.md))
        layout {
            HStack(spacing: UjsSpacing.md) {
                Capsule()
                    .fill(toneColor)
                    .frame(width: UjsSpacing.xs, height: UjsSpacing.xxxl)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(line.lineNumber).font(.headline)
                    Text(expanded ? line.directionLabel : line.shortDirectionSummary)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(expanded ? 2 : 1)
                }
            }
            if !typeSize.isAccessibilitySize { Spacer(minLength: 0) }
            VStack(alignment: typeSize.isAccessibilitySize ? .leading : .trailing, spacing: UjsSpacing.xs) {
                Text(vehicleStatus)
                    .font(.headline)
                    .foregroundStyle(statusColor(toneColor: toneColor))
                if !vehicleDetail.isEmpty {
                    Text(vehicleDetail).font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .monospacedDigit()
        .accessibilityElement(children: .combine)
    }

    private func statusColor(toneColor: Color) -> Color {
        if cached { return .secondary }
        if line.hasLiveData && line.isArrivingSoon { return UjsSemanticColors.successTint }
        return line.hasLiveData ? toneColor : .secondary
    }

    private var vehicleStatus: String {
        if cached { return "历史缓存" }
        if line.hasLiveData && line.isArrivingSoon && line.stopsAway != nil { return "即将进站" }
        if line.hasLiveData, let stops = line.stopsAway { return "距本站 \(stops.intValue) 站" }
        if let notice = line.arrivalNotice { return notice }
        if line.liveVehicleCount > 0 { return "\(line.liveVehicleCount) 辆在线" }
        if line.telemetryError != nil { return "定位异常" }
        if line.currentServicePeriod().name == "OFF_HOURS" { return "非运营时段" }
        if line.hasLiveData { return "实时更新" }
        if !line.vehicles.isEmpty || line.nearestVehicleLocation != nil { return "历史位置" }
        return "暂无定位"
    }

    private var vehicleDetail: String {
        if cached { return "预报待更新" }
        if line.hasLiveData, let eta = line.etaText { return eta }
        if let vehicle = line.vehicles.first(where: { $0.isLive }) ?? line.vehicles.first {
            return "\(vehicle.statusText) · \(vehicle.ageLabel ?? vehicle.reportedTime)"
        }
        if line.currentServicePeriod().name == "OFF_HOURS" && !line.serviceHours.isEmpty {
            return line.serviceHours
        }
        return ""
    }
}

private func isSelectedBoardingStop(_ stopName: String, selected: String?) -> Bool {
    guard let selected, !selected.isEmpty else { return false }
    return stopName == selected || stopName.replacingOccurrences(of: "（终点）", with: "") == selected
}
