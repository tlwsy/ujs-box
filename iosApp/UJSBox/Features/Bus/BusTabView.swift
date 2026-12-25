import MapKit
import SwiftUI
@preconcurrency import UJSBoxShared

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
        BusMapGeometryHelper.campusRegion(for: UjsCampusMap.shared.bounds)
    )
    @Namespace private var busGlassNamespace

    var body: some View {
        let bounds = activeBounds
        let geometry = mapGeometry
        let selectedBoardingStop = activeBoardingStop
        let selectedVehicle = activeSelectedVehicle
        let region = BusMapGeometryHelper.campusRegion(for: bounds)
        let cameraBounds = MapCameraBounds(
            centerCoordinateBounds: region,
            minimumDistance: 350,
            maximumDistance: 3200
        )

        GeometryReader { proxy in
            let currentDrawerHeight = detent.height(in: proxy.size.height)
            let mapBottomInset = detent == .expanded ? proxy.size.height * 0.5 : currentDrawerHeight

            ZStack(alignment: .bottom) {
                BusMapView(
                    cameraPosition: $cameraPosition,
                    cameraBounds: cameraBounds,
                    geometry: geometry,
                    selectedBoardingStop: selectedBoardingStop,
                    selectedVehicleId: selectedVehicle?.markerId,
                    mapBottomInset: mapBottomInset,
                    reduceMotion: reduceMotion,
                    onSelectBoardingStop: { stopName in
                        selectionTrigger += 1
                        session.busViewModel.onEvent(event: BusUiEventSelectBoardingStop(name: stopName))
                    },
                    onSelectVehicle: { markerId in
                        selectionTrigger += 1
                        session.busViewModel.onEvent(event: BusUiEventSelectVehicle(markerId: markerId))
                    },
                    onClearSelectedVehicle: {
                        if selectedVehicle != nil {
                            session.busViewModel.onEvent(event: BusUiEventSelectVehicle(markerId: nil))
                        }
                    },
                    onCameraMoveEnded: {
                        if programmaticCameraUpdates > 0 {
                            programmaticCameraUpdates -= 1
                        } else {
                            isUserControllingCamera = true
                            followingVehicleId = nil
                        }
                    }
                )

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
                    BusSelectedVehicleGlassCard(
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
                focusSmartRegion(fallback: BusMapGeometryHelper.campusRegion(for: activeBounds))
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

    private func focusSmartRegion(fallback: MKCoordinateRegion) {
        guard let current = uiState, case .content(let content) = onEnum(of: current) else {
            recenterCamera(to: fallback)
            return
        }
        let geometry = content.mapGeometry
        let stopCoord: CLLocationCoordinate2D? = content.boardingStop.flatMap { stopName in
            geometry.stops.first { BusPresentation.isSelectedBoardingStop($0.name, selected: stopName) }
                .flatMap { BusMapGeometryHelper.mapKitCoordinate(from: $0.location) }
        }
        let relevantVehicles = geometry.vehicles.filter { vehicle in
            content.selectedLineId == nil || vehicle.lineId == content.selectedLineId
        }
        let priorityVehicle = relevantVehicles
            .filter { $0.isLive && $0.relation.name != "PASSED" }
            .max(by: { $0.priorityOrder < $1.priorityOrder })
            ?? relevantVehicles.max(by: { $0.priorityOrder < $1.priorityOrder })

        var coords: [CLLocationCoordinate2D] = []
        if let stopCoord, let priorityVehicle, let vCoord = BusMapGeometryHelper.mapKitCoordinate(from: priorityVehicle.displayLocation) {
            coords = [stopCoord, vCoord]
        } else if let selectedId = content.selectedLineId,
                  let line = content.lines.first(where: { $0.lineId == selectedId }) {
            coords = line.routePath.compactMap { BusMapGeometryHelper.mapKitCoordinate(from: $0) }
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
        guard let coord = BusMapGeometryHelper.mapKitCoordinate(from: vehicle.displayLocation) else { return }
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
}
