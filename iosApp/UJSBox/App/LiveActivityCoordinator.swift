import ActivityKit
import Foundation
import Observation
@preconcurrency import UJSBoxShared

@MainActor
@Observable
final class LiveActivityCoordinator {
    private(set) var activeCourseId: String?
    private(set) var trackedBusLineId: String?
    private(set) var courseActivityNotice: String?
    private(set) var busActivityNotice: String?

    private var waterStartDates: [String: Date] = [:]
    private var lastWaterStates: [String: WaterLiveActivityAttributes.ContentState] = [:]
    private var lastBusStates: [String: BusLiveActivityAttributes.ContentState] = [:]

    func refreshTrackedIdsFromSystem() {
        activeCourseId = Activity<CourseLiveActivityAttributes>.activities.first?.attributes.courseId
        trackedBusLineId = Activity<BusLiveActivityAttributes>.activities.first?.attributes.lineId
    }

    func clearNotice() {
        courseActivityNotice = nil
        busActivityNotice = nil
    }

    // MARK: - Course Live Activity

    func toggleCourseActivity(window: CourseLiveWindow, semesterLabel: String) {
        if activeCourseId == window.courseId {
            activeCourseId = nil
            Task { @MainActor in
                await endAllCourseActivities()
            }
            return
        }

        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            courseActivityNotice = "请在系统设置中允许 UJS Box 使用「实时活动」，以在灵动岛显示课程倒计时。"
            return
        }

        courseActivityNotice = nil
        let targetCourseId = window.courseId
        activeCourseId = targetCourseId

        let startDate = Date(timeIntervalSince1970: TimeInterval(window.startEpochSeconds))
        let endDate = Date(timeIntervalSince1970: TimeInterval(window.endEpochSeconds))
        let state = CourseLiveActivityAttributes.ContentState(
            courseTitle: window.title,
            room: window.room,
            periodLabel: window.periodLabel,
            startTime: startDate,
            endTime: endDate,
            isOngoing: window.isOngoing
        )
        let attributes = CourseLiveActivityAttributes(
            courseId: targetCourseId,
            semesterLabel: semesterLabel
        )
        let content = ActivityContent(state: state, staleDate: endDate)

        Task { @MainActor in
            await endAllCourseActivities()
            do {
                _ = try Activity.request(attributes: attributes, content: content, pushType: nil)
            } catch {
                if activeCourseId == targetCourseId {
                    activeCourseId = nil
                }
                courseActivityNotice = "暂无法启动课程灵动岛，请稍后重试。"
            }
        }
    }

    private func endAllCourseActivities() async {
        for activity in Activity<CourseLiveActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }

    // MARK: - Water Live Activity (Observe-only + Deep Link, zero lock-screen stop intents)

    func syncWaterState(_ uiState: WaterSessionUiState) {
        switch onEnum(of: uiState) {
        case .starting(let value):
            upsertWaterActivity(session: value.session, phaseLabel: "开启水阀中", isWarning: false, isSettled: false)
        case .dispensing(let value):
            upsertWaterActivity(session: value.session, phaseLabel: "正在出水", isWarning: false, isSettled: false)
        case .stoppingConfirming(let value):
            upsertWaterActivity(session: value.session, phaseLabel: "停水确认中", isWarning: false, isSettled: false)
        case .reconcilingUnsettled(let value):
            upsertWaterActivity(session: value.session, phaseLabel: "待核对订单", isWarning: true, isSettled: false)
        case .blePermissionNeeded(let value):
            upsertWaterActivity(session: value.session, phaseLabel: "弱网待授权", isWarning: true, isSettled: false)
        case .settled(let value):
            settleWaterActivity(session: value.session)
        case .idle, .maintenance:
            waterStartDates.removeAll()
            lastWaterStates.removeAll()
            Task { @MainActor in
                for activity in Activity<WaterLiveActivityAttributes>.activities {
                    await activity.end(nil, dismissalPolicy: .immediate)
                }
            }
        case .loading, .error:
            break
        }
    }

    private func upsertWaterActivity(
        session: WaterSessionSnapshot,
        phaseLabel: String,
        isWarning: Bool,
        isSettled: Bool
    ) {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let orderId = session.orderId
        let startedAt = waterStartDates[orderId] ?? {
            let computed = Date().addingTimeInterval(-TimeInterval(max(0, session.elapsedSeconds)))
            waterStartDates[orderId] = computed
            return computed
        }()
        let state = WaterLiveActivityAttributes.ContentState(
            deviceId: session.deviceId,
            channelLabel: waterChannelLabel(session.channel),
            phaseLabel: phaseLabel,
            startedAt: startedAt,
            chargeText: formatChargeFen(session.chargeFen),
            isUnsettledWarning: isWarning,
            isSettled: isSettled,
            stopTriggerLabel: nil
        )
        guard lastWaterStates[orderId] != state else { return }
        lastWaterStates[orderId] = state

        let attributes = WaterLiveActivityAttributes(orderId: orderId)
        let content = ActivityContent(state: state, staleDate: nil)

        Task { @MainActor in
            let existing = Activity<WaterLiveActivityAttributes>.activities
            for activity in existing where activity.attributes.orderId != orderId {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
            if let current = existing.first(where: { $0.attributes.orderId == orderId }) {
                await current.update(content)
            } else {
                _ = try? Activity.request(attributes: attributes, content: content, pushType: nil)
            }
        }
    }

    private func settleWaterActivity(session: WaterSessionSnapshot) {
        let orderId = session.orderId
        let startedAt = waterStartDates.removeValue(forKey: orderId) ?? Date()
        lastWaterStates.removeValue(forKey: orderId)

        let state = WaterLiveActivityAttributes.ContentState(
            deviceId: session.deviceId,
            channelLabel: waterChannelLabel(session.channel),
            phaseLabel: "已结算",
            startedAt: startedAt,
            chargeText: formatChargeFen(session.chargeFen),
            isUnsettledWarning: false,
            isSettled: true,
            stopTriggerLabel: stopTriggerLabel(session.stopTrigger)
        )
        let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(30))

        Task { @MainActor in
            let existing = Activity<WaterLiveActivityAttributes>.activities
            for activity in existing {
                if activity.attributes.orderId == orderId {
                    await activity.end(content, dismissalPolicy: .after(Date().addingTimeInterval(30)))
                } else {
                    await activity.end(nil, dismissalPolicy: .immediate)
                }
            }
        }
    }

    // MARK: - Bus Live Activity (Read-only status + LiveActivityIntent refresh)

    func toggleBusActivity(line: BusLineSummary, boardingStop: String?) {
        refreshTrackedIdsFromSystem()
        if trackedBusLineId == line.lineId {
            trackedBusLineId = nil
            lastBusStates.removeValue(forKey: line.lineId)
            Task { @MainActor in
                await endAllBusActivities()
            }
            return
        }

        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            busActivityNotice = "请在系统设置中允许 UJS Box 使用「实时活动」，以在灵动岛追踪校车到站。"
            return
        }

        busActivityNotice = nil
        trackedBusLineId = line.lineId
        let state = makeBusContentState(line: line, boardingStop: boardingStop)
        lastBusStates[line.lineId] = state

        let attributes = BusLiveActivityAttributes(
            lineId: line.lineId,
            lineNumber: line.lineNumber,
            directionLabel: line.directionLabel
        )
        let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(90))

        Task { @MainActor in
            await endAllBusActivities()
            do {
                _ = try Activity.request(attributes: attributes, content: content, pushType: nil)
            } catch {
                if trackedBusLineId == line.lineId {
                    trackedBusLineId = nil
                }
                busActivityNotice = "暂无法启动公交灵动岛，请稍后重试。"
            }
        }
    }

    func syncBusContent(_ content: BusUiStateContent) {
        let activeActivities = Activity<BusLiveActivityAttributes>.activities
        if activeActivities.isEmpty {
            if trackedBusLineId != nil {
                trackedBusLineId = nil
                lastBusStates.removeAll()
            }
            return
        }

        guard let active = activeActivities.first else { return }
        let lineId = active.attributes.lineId
        if trackedBusLineId != lineId {
            trackedBusLineId = lineId
        }
        guard let line = content.lines.first(where: { $0.lineId == lineId })
            ?? content.mapLines.first(where: { $0.lineId == lineId }) else {
            return
        }

        let nextState = makeBusContentState(line: line, boardingStop: content.boardingStop)
        guard lastBusStates[lineId] != nextState else { return }
        lastBusStates[lineId] = nextState

        let updatedContent = ActivityContent(state: nextState, staleDate: Date().addingTimeInterval(90))
        Task { @MainActor in
            await active.update(updatedContent)
        }
    }

    private func endAllBusActivities() async {
        for activity in Activity<BusLiveActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }

    private func makeBusContentState(
        line: BusLineSummary,
        boardingStop: String?
    ) -> BusLiveActivityAttributes.ContentState {
        let liveCount = line.liveVehicleCount
        let hasLive = liveCount > 0 || (line.vehicles.isEmpty && line.isLiveTelemetry)
        let stopsAway = hasLive ? line.stopsAway?.intValue : nil
        let etaText = hasLive ? line.etaText : nil

        let summary: String
        if let stopsAway {
            let stopLabel = boardingStop ?? "本站"
            if let etaText {
                summary = "距\(stopLabel) \(stopsAway) 站 · \(etaText)"
            } else {
                summary = "距\(stopLabel) \(stopsAway) 站"
            }
        } else if let notice = line.arrivalNotice, !notice.isEmpty {
            summary = notice
        } else if line.telemetryError != nil && !hasLive {
            summary = "定位服务暂不可用"
        } else if liveCount > 0 {
            summary = "\(liveCount) 辆实时运行中"
        } else if hasLive {
            summary = "实时定位更新中"
        } else if !line.vehicles.isEmpty {
            summary = "暂无实时定位，仅见历史位置"
        } else {
            summary = "暂无车辆上报实时定位"
        }

        let updatedAt = line.diagnostics?.requestTime.split(separator: " ").last.map(String.init)
            ?? line.vehicles.first(where: { $0.isLive })?.reportedTime
            ?? Self.currentClockText()

        return BusLiveActivityAttributes.ContentState(
            boardingStop: boardingStop,
            stopsAway: stopsAway,
            etaText: etaText,
            statusSummary: summary,
            updatedAtText: updatedAt,
            isLive: hasLive,
            isError: line.telemetryError != nil && !hasLive
        )
    }

    private func waterChannelLabel(_ channel: WaterChannel) -> String {
        switch channel {
        case .bleFallback: return "BLE 弱网兜底"
        default: return "4G 云端主通道"
        }
    }

    private func stopTriggerLabel(_ trigger: WaterStopTrigger) -> String {
        switch trigger {
        case .appButton: return "App 按钮停水"
        case .devicePhysicalButton: return "机身按键停水"
        default: return "停水完成"
        }
    }

    private func formatChargeFen(_ chargeFen: Int64) -> String {
        let safe = max(0, chargeFen)
        return String(format: "¥%lld.%02lld", safe / 100, safe % 100)
    }

    private static func currentClockText() -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
        let components = calendar.dateComponents([.hour, .minute, .second], from: Date())
        return String(
            format: "%02d:%02d:%02d",
            components.hour ?? 0,
            components.minute ?? 0,
            components.second ?? 0
        )
    }
}
