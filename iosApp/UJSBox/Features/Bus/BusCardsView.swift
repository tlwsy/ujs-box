import SwiftUI
@preconcurrency import UJSBoxShared

struct BusSelectedVehicleGlassCard: View {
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

struct BusLineRowCard: View {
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
                            let selected = BusPresentation.isSelectedBoardingStop(stop.name, selected: boardingStop)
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

struct BusLineHeader: View {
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
