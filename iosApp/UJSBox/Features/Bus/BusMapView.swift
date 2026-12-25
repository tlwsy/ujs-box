import MapKit
import SwiftUI
@preconcurrency import UJSBoxShared

fileprivate struct RoutePolylineItem: Identifiable {
    let id: String
    let coordinates: [CLLocationCoordinate2D]
    let color: Color
    let isHighlighted: Bool
    let isDimmed: Bool
    let isInactive: Bool
}

fileprivate struct RouteArrowItem: Identifiable {
    let id: String
    let coordinate: CLLocationCoordinate2D
    let bearingDegrees: Double
    let color: Color
}

fileprivate struct VehicleAnnotationItem: Identifiable {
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

fileprivate struct StopAnnotationItem: Identifiable {
    let id: String
    let name: String
    let coordinate: CLLocationCoordinate2D
    let isSelected: Bool
}

@MainActor
enum BusMapGeometryHelper {
    static func campusRegion(for bounds: CampusMapBounds) -> MKCoordinateRegion {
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

    static func mapKitCoordinate(from point: GeoPoint?) -> CLLocationCoordinate2D? {
        guard let point else { return nil }
        let gcjPoint = toGcj02(point)
        return CLLocationCoordinate2D(latitude: gcjPoint.latitude, longitude: gcjPoint.longitude)
    }

    fileprivate static func buildRoutePolylines(geometry: BusMapGeometry?) -> [RoutePolylineItem] {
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

    fileprivate static func buildArrowAnnotations(geometry: BusMapGeometry?) -> [RouteArrowItem] {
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

    fileprivate static func buildStopAnnotations(
        geometry: BusMapGeometry?,
        selectedBoardingStop: String?
    ) -> [StopAnnotationItem] {
        let items: [StopAnnotationItem] = (geometry?.stops ?? []).compactMap { stop in
            guard let coord = mapKitCoordinate(from: stop.location) else { return nil }
            let selected = BusPresentation.isSelectedBoardingStop(stop.name, selected: selectedBoardingStop)
            return StopAnnotationItem(id: stop.stopId, name: stop.name, coordinate: coord, isSelected: selected)
        }
        // Source order governs z-order in iOS 17 MapKit: place selected stop last.
        return items.sorted { lhs, rhs in
            !lhs.isSelected && rhs.isSelected
        }
    }

    fileprivate static func buildVehicleAnnotations(geometry: BusMapGeometry?) -> [VehicleAnnotationItem] {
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

    private static func toGcj02(_ point: GeoPoint) -> GeoPoint {
        if point.coordinateSystem.name == "WGS84" {
            return CoordinateConverter.shared.wgs84ToGcj02(point: point)
        }
        return point
    }

    private static func shiftCoordinatePerpendicular(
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

    private static func offsetCoordinates(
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

struct BusMapView: View {
    @Binding var cameraPosition: MapCameraPosition
    let cameraBounds: MapCameraBounds
    let geometry: BusMapGeometry?
    let selectedBoardingStop: String?
    let selectedVehicleId: String?
    let mapBottomInset: CGFloat
    let reduceMotion: Bool
    let onSelectBoardingStop: (String) -> Void
    let onSelectVehicle: (String) -> Void
    let onClearSelectedVehicle: () -> Void
    let onCameraMoveEnded: () -> Void

    var body: some View {
        let routeItems = BusMapGeometryHelper.buildRoutePolylines(geometry: geometry)
        let arrowItems = BusMapGeometryHelper.buildArrowAnnotations(geometry: geometry)
        let stopItems = BusMapGeometryHelper.buildStopAnnotations(
            geometry: geometry,
            selectedBoardingStop: selectedBoardingStop
        )
        let vehicleItems = BusMapGeometryHelper.buildVehicleAnnotations(geometry: geometry)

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
                        onSelectBoardingStop(stop.name)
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
                        onSelectVehicle(vehicle.id)
                    } label: {
                        BusVehiclePinView(
                            vehicle: vehicle,
                            isSelected: selectedVehicleId == vehicle.id,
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
            onCameraMoveEnded()
        }
        .onTapGesture {
            onClearSelectedVehicle()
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
