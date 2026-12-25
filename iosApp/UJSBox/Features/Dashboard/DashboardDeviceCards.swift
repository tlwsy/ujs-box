import SwiftUI
@preconcurrency import UJSBoxShared

/// Device activities are independent of the campus session and the configurable card list.
struct DashboardDeviceCards: View {
    @Environment(DashboardSnapshot.self) private var dashboard

    var body: some View {
        if let active = dashboard.waterActivity {
            NavigationLink(value: UjsSession.ServiceRoute.water) {
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    HStack {
                        Label(active.title, systemImage: active.warning ? "exclamationmark.triangle.fill" : "drop.fill")
                            .font(.headline)
                            .foregroundStyle(active.warning ? UjsSemanticColors.dangerTint : Color.accentColor)
                        Spacer(minLength: UjsSpacing.xs)
                        Image(systemName: "chevron.forward").foregroundStyle(.secondary)
                    }
                    let order = active.order
                    Text("\(QuzhiFormatters.formatDuration(order.elapsedSeconds)) · \(QuzhiFormatters.formatCharge(order.chargeFen))")
                        .font(.title2.bold())
                    Text(order.channel == .bleFallback
                         ? "BLE 弱网兜底 · \(QuzhiPresentation.deviceTitle(order))"
                         : QuzhiPresentation.deviceTitle(order))
                        .font(.subheadline).foregroundStyle(.secondary)
                    Text(active.subtitle)
                        .font(.footnote)
                }
                .frame(minHeight: UjsTouchTarget.waterPrimary)
                .dashboardCard()
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .monospacedDigit()
        } else if let state = dashboard.water, case .error = onEnum(of: state) {
            NavigationLink(value: UjsSession.ServiceRoute.water) {
                Label("饮水状态异常，进入控水页核对", systemImage: "exclamationmark.triangle.fill")
                    .foregroundStyle(UjsSemanticColors.dangerTint)
                    .frame(minHeight: UjsTouchTarget.waterPrimary)
                    .dashboardCard()
            }
            .buttonStyle(.plain)
        }
        let devices = dashboard.laundryActivities
        if !devices.isEmpty {
            NavigationLink(value: UjsSession.ServiceRoute.laundry) {
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    Label("胖乖洗衣", systemImage: "washer").font(.headline).foregroundStyle(.tint)
                    ForEach(devices, id: \.deviceId) { device in
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(device.name).font(.headline)
                            if let reminder = device.reminder {
                                Text("\(reminder.isPickup ? "取衣" : "排队") · \(reminder.countdownText)")
                                    .font(.title3.bold())
                                if reminder.manual { Text("手动计时").font(.caption).foregroundStyle(.secondary) }
                            } else {
                                Text(device.statusText).font(.subheadline)
                            }
                        }
                    }
                    if let state = dashboard.laundry, case .content(let value) = onEnum(of: state), value.isOfflineCached {
                        Text("离线记录 · 请核对设备实际状态").font(.caption).foregroundStyle(.secondary)
                    }
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                .dashboardCard()
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .monospacedDigit()
        }
    }
}

struct DashboardBusCard: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            NavigationLink(value: UjsSession.ServiceRoute.bus) {
                HStack {
                    Label("实时公交", systemImage: "bus").font(.headline)
                    Spacer()
                    Label("地图", systemImage: "chevron.forward").font(.subheadline)
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                .contentShape(Rectangle())
            }
            if let state = dashboard.bus {
                switch onEnum(of: state) {
                case .loading: UjsLoadingSkeletonView(count: 1)
                case .empty:
                    Label("暂无公交线路", systemImage: "map").foregroundStyle(.secondary)
                    retry
                case .error(let value):
                    Text(domainErrorMessage(value.error)).font(.subheadline)
                    retry
                case .maintenance(let value): UjsMaintenanceStateView(notice: value.notice)
                case .content(let content):
                    if let line = content.mapLines.first {
                        NavigationLink(value: UjsSession.ServiceRoute.bus) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text("\(line.lineNumber) · \(line.directionLabel)").font(.title3.bold())
                                if let stop = content.boardingStop { Text("候车站：\(stop)").font(.subheadline) }
                                Text(arrival(line, cached: content.isOfflineCached))
                                    .font(.subheadline).foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    } else {
                        Text(content.query.isEmpty ? "暂无线路" : "当前搜索没有匹配线路，请在地图中更改搜索。")
                            .foregroundStyle(.secondary)
                    }
                    if let notice = content.inlineNotice { Text(notice).font(.footnote).foregroundStyle(.secondary) }
                }
            } else {
                UjsLoadingSkeletonView(count: 1)
            }
        }
        .monospacedDigit()
        .dashboardCard()
    }

    private var retry: some View {
        Button {
            session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
        } label: {
            Text("重试").frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
        }
    }

    private func arrival(_ line: BusLineSummary, cached: Bool) -> String {
        if cached { return "离线线路 · 到站时间待更新" }
        if line.telemetryError != nil { return "车辆定位暂不可用" }
        let live = line.vehicles.isEmpty ? line.isLiveTelemetry : line.liveVehicleCount > 0
        if live {
            let parts = [line.stopsAway.map { "距本站 \($0.intValue) 站" }, line.etaText].compactMap { $0 }
            if !parts.isEmpty { return parts.joined(separator: " · ") }
            if line.liveVehicleCount > 0 { return "\(line.liveVehicleCount) 辆在线" }
        }
        return line.arrivalNotice ?? "进入地图查看到站预报"
    }
}

struct DashboardParcelCard: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            NavigationLink(value: UjsSession.ServiceRoute.parcel) {
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    HStack {
                        Label("驿站取件", systemImage: "shippingbox")
                            .font(.headline)
                            .foregroundStyle(isOverdue ? UjsSemanticColors.dangerTint : Color.accentColor)
                        Spacer(minLength: UjsSpacing.xs)
                        Image(systemName: "chevron.forward").foregroundStyle(.secondary)
                    }

                    if let parcel = dashboard.parcel {
                        if parcel.isMaintenance {
                            Text("维护中")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        } else if parcel.pendingCount == 0 && parcel.inTransitCount == 0 {
                            Text("暂无待取件")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        } else if parcel.pendingCount == 0 && parcel.inTransitCount > 0 {
                            Text("\(parcel.inTransitCount) 件快递在途")
                                .font(.subheadline.weight(.semibold))
                            if let transit = parcel.latestInTransit {
                                let status = transit.transitStatusLabel.isEmpty ? "运输中" : transit.transitStatusLabel
                                let suffix = transit.waybillNo.isEmpty ? nil : "尾号 \(String(transit.waybillNo.suffix(4)))"
                                let meta = [
                                    transit.courier.isEmpty ? nil : transit.courier,
                                    status,
                                    suffix,
                                ].compactMap { $0 }.joined(separator: " · ")
                                if !meta.isEmpty {
                                    Text(meta)
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        } else {
                            let summaryParts = [
                                "\(parcel.pendingCount) 件待取",
                                parcel.inTransitCount > 0 ? "\(parcel.inTransitCount) 件在途" : nil,
                                parcel.overdueCount > 0 ? "\(parcel.overdueCount) 件滞留预警" : nil,
                            ].compactMap { $0 }.joined(separator: " · ")
                            Text(summaryParts)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(isOverdue ? UjsSemanticColors.dangerTint : .primary)
                            if let latest = parcel.latestParcel {
                                Text(latest.pickupCode)
                                    .font(.title2.bold())
                                let meta = [latest.stationName, latest.courier, latest.shelfOrLocker]
                                    .filter { !$0.isEmpty }
                                    .joined(separator: " · ")
                                if !meta.isEmpty {
                                    Text(meta)
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    } else {
                        Text("点此出示动态身份码、查运单或管理取件码。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if dashboard.parcel?.isMaintenance != true {
                Button {
                    session.parcelViewModel.onEvent(event: ParcelUiEventSelectTab(tab: .identityCode))
                    session.paths[.today] = [.parcel]
                } label: {
                    Label("身份码", systemImage: "qrcode")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            }
        }
        .dashboardCard()
        .monospacedDigit()
    }

    private var isOverdue: Bool {
        guard let parcel = dashboard.parcel, !parcel.isMaintenance else { return false }
        return parcel.overdueCount > 0
    }
}

struct DashboardBathCard: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard

    var body: some View {
        NavigationLink(value: UjsSession.ServiceRoute.bath) {
            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                HStack {
                    Label("洗浴热水", systemImage: "shower")
                        .font(.headline)
                        .foregroundStyle(isLowBalance ? UjsSemanticColors.warningTint : Color.accentColor)
                    Spacer(minLength: UjsSpacing.xs)
                    Image(systemName: "chevron.forward").foregroundStyle(.secondary)
                }

                if let bath = dashboard.bath {
                    if bath.isMaintenance {
                        Text("维护中")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    } else if !bath.available {
                        Text("登录趣智后勤或趣智校园查看洗浴 / 吹风使用码与余额。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    } else {
                        let balances = [
                            bath.logisticsBalanceFen.map { "后勤 \(BathPresentation.formatYuan($0.int64Value))" },
                            bath.campusBalanceFen.map { "校园 \(BathPresentation.formatYuan($0.int64Value))" },
                        ].compactMap { $0 }.joined(separator: " · ")
                        Text(balances.isEmpty ? "进入查看洗浴与吹风机使用码" : balances)
                            .font(.title3.bold())
                            .monospacedDigit()
                            .privacySensitive()
                        let meta = [
                            bath.isLowBalance ? "余额偏低，请及时充值" : nil,
                            bath.isFromCache ? "缓存" : nil,
                            BathPresentation.formatSyncedTime(bath.lastSyncedEpochMillis?.int64Value).map { "同步于 \($0)" },
                        ].compactMap { $0 }.joined(separator: " · ")
                        if !meta.isEmpty {
                            Text(meta)
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(bath.isLowBalance ? UjsSemanticColors.warningTint : .secondary)
                        }
                    }
                } else {
                    Text("点此查看洗浴分区使用码、吹风使用码与消费记录。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
            .dashboardCard()
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .task {
            session.bathViewModel.onEvent(event: BathUiEventLoadInitial.shared)
        }
    }

    private var isLowBalance: Bool {
        guard let bath = dashboard.bath, !bath.isMaintenance else { return false }
        return bath.isLowBalance
    }
}
