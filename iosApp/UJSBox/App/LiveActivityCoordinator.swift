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
    private var lastCourseState: CourseLiveActivityAttributes.ContentState?
    private var autoSyncedCourseId: String?
    private var manuallyDismissedCourseIds: Set<String> = []

    func refreshTrackedIdsFromSystem() {
        activeCourseId = Activity<CourseLiveActivityAttributes>.activities.first?.attributes.courseId
        trackedBusLineId = Activity<BusLiveActivityAttributes>.activities.first?.attributes.lineId
    }

    func clearNotice() {
        courseActivityNotice = nil
        busActivityNotice = nil
    }

    func endAllCourseAndExamActivities() {
        activeCourseId = nil
        autoSyncedCourseId = nil
        lastCourseState = nil
        manuallyDismissedCourseIds.removeAll()
        Task {
            await LiveActivityBridgeOps.endAllCourseActivities()
        }
    }

    func endAllActivities() async {
        activeCourseId = nil
        trackedBusLineId = nil
        courseActivityNotice = nil
        busActivityNotice = nil
        waterStartDates.removeAll()
        lastWaterStates.removeAll()
        lastBusStates.removeAll()
        lastCourseState = nil
        autoSyncedCourseId = nil
        manuallyDismissedCourseIds.removeAll()
        await LiveActivityBridgeOps.endAllCourseActivities()
        await LiveActivityBridgeOps.endAllWaterActivities()
        await LiveActivityBridgeOps.endAllBusActivities()
    }

    // MARK: - Course Live Activity

    func toggleCourseActivity(
        window: CourseLiveWindow,
        semesterLabel: String,
        timeRangeText: String? = nil,
        staggerBadge: String? = nil,
        transitionHint: String? = nil
    ) {
        if activeCourseId == window.courseId {
            activeCourseId = nil
            autoSyncedCourseId = nil
            lastCourseState = nil
            manuallyDismissedCourseIds.insert(window.courseId)
            Task {
                await LiveActivityBridgeOps.endAllCourseActivities()
            }
            return
        }

        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            courseActivityNotice = "请在系统设置中允许 UJS Box 使用「实时活动」，以在灵动岛显示课程倒计时。"
            return
        }

        manuallyDismissedCourseIds.remove(window.courseId)
        autoSyncedCourseId = nil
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
            isOngoing: window.isOngoing,
            timeRangeText: timeRangeText,
            staggerBadge: staggerBadge,
            transitionHint: transitionHint
        )
        lastCourseState = state
        let attributes = CourseLiveActivityAttributes(
            courseId: targetCourseId,
            semesterLabel: semesterLabel
        )

        Task { @MainActor in
            do {
                try await LiveActivityBridgeOps.replaceCourseActivity(
                    attributes: attributes,
                    state: state,
                    staleDate: endDate
                )
            } catch {
                if activeCourseId == targetCourseId {
                    activeCourseId = nil
                    lastCourseState = nil
                }
                courseActivityNotice = "暂无法启动课程灵动岛，请稍后重试。"
            }
        }
    }

    func toggleExamActivity(
        exam: WidgetExamItem,
        semesterLabel: String
    ) {
        let activityKey = "exam:\(exam.examId)"
        if activeCourseId == activityKey {
            activeCourseId = nil
            autoSyncedCourseId = nil
            lastCourseState = nil
            manuallyDismissedCourseIds.insert(activityKey)
            Task {
                await LiveActivityBridgeOps.endAllCourseActivities()
            }
            return
        }

        guard let startSec = exam.startEpochSeconds?.int64Value,
              let endSec = exam.endEpochSeconds?.int64Value else {
            courseActivityNotice = "该场考试时间尚未确定，暂无法启动灵动岛倒计时。"
            return
        }

        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            courseActivityNotice = "请在系统设置中允许 UJS Box 使用「实时活动」，以在灵动岛显示考试倒计时。"
            return
        }

        manuallyDismissedCourseIds.remove(activityKey)
        autoSyncedCourseId = nil
        courseActivityNotice = nil
        activeCourseId = activityKey

        let nowSec = Int64(Date().timeIntervalSince1970)
        let startDate = Date(timeIntervalSince1970: TimeInterval(startSec))
        let endDate = Date(timeIntervalSince1970: TimeInterval(endSec))
        let timeRange: String? = {
            if let s = exam.startText, let e = exam.endText, !s.isEmpty, !e.isEmpty {
                return "\(s)-\(e)"
            }
            return exam.examTimeText.isEmpty ? nil : exam.examTimeText
        }()
        let state = CourseLiveActivityAttributes.ContentState(
            courseTitle: exam.courseName,
            room: exam.location,
            periodLabel: exam.dateIso ?? "考试",
            startTime: startDate,
            endTime: endDate,
            isOngoing: nowSec >= startSec && nowSec < endSec,
            timeRangeText: timeRange,
            staggerBadge: nil,
            transitionHint: nil,
            isExam: true,
            seatNumber: exam.seatNumber.isEmpty ? nil : exam.seatNumber
        )
        lastCourseState = state
        let attributes = CourseLiveActivityAttributes(
            courseId: activityKey,
            semesterLabel: semesterLabel
        )

        Task { @MainActor in
            do {
                try await LiveActivityBridgeOps.replaceCourseActivity(
                    attributes: attributes,
                    state: state,
                    staleDate: endDate
                )
            } catch {
                if activeCourseId == activityKey {
                    activeCourseId = nil
                    lastCourseState = nil
                }
                courseActivityNotice = "暂无法启动考试灵动岛，请稍后重试。"
            }
        }
    }

    func autoSyncTodayCourse(
        summary: TodayScheduleSummary?,
        semesterLabel: String,
        autoSyncEnabled: Bool
    ) {
        guard autoSyncEnabled else { return }
        refreshTrackedIdsFromSystem()
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }

        guard let summary,
              summary.phase == .ongoing || summary.phase == .upcoming,
              let window = summary.liveWindow else {
            if autoSyncedCourseId != nil {
                activeCourseId = nil
                autoSyncedCourseId = nil
                lastCourseState = nil
                Task {
                    await LiveActivityBridgeOps.endAllCourseActivities()
                }
            }
            return
        }

        let targetCourseId = window.courseId
        guard !manuallyDismissedCourseIds.contains(targetCourseId) else { return }

        let startDate = Date(timeIntervalSince1970: TimeInterval(window.startEpochSeconds))
        let endDate = Date(timeIntervalSince1970: TimeInterval(window.endEpochSeconds))
        let timeRange = summary.clockSlot.map { "\($0.startText)-\($0.endText)" }
        let transition = summary.transitionHint?.isCrossBuilding == true ? summary.transitionHint?.label : nil
        let state = CourseLiveActivityAttributes.ContentState(
            courseTitle: window.title,
            room: window.room,
            periodLabel: window.periodLabel,
            startTime: startDate,
            endTime: endDate,
            isOngoing: window.isOngoing,
            timeRangeText: timeRange,
            staggerBadge: summary.staggerBadge,
            transitionHint: transition
        )

        if activeCourseId == targetCourseId && lastCourseState == state {
            return
        }

        let isSameActiveCourse = activeCourseId == targetCourseId
        activeCourseId = targetCourseId
        autoSyncedCourseId = targetCourseId
        lastCourseState = state
        let attributes = CourseLiveActivityAttributes(
            courseId: targetCourseId,
            semesterLabel: semesterLabel
        )

        Task { @MainActor in
            do {
                if isSameActiveCourse {
                    await LiveActivityBridgeOps.updateCourseActivity(
                        courseId: targetCourseId,
                        state: state,
                        staleDate: endDate
                    )
                } else {
                    try await LiveActivityBridgeOps.replaceCourseActivity(
                        attributes: attributes,
                        state: state,
                        staleDate: endDate
                    )
                }
            } catch {
                if activeCourseId == targetCourseId {
                    activeCourseId = nil
                    autoSyncedCourseId = nil
                    lastCourseState = nil
                }
            }
        }
    }

    // MARK: - Water Live Activity (Observe-only + Deep Link, zero lock-screen stop intents)

    func syncWaterState(_ uiState: WaterSessionUiState) {
        switch onEnum(of: uiState) {
        case .starting(let value):
            upsertWaterActivity(
                session: value.session,
                phaseLabel: "开启水阀中",
                isWarning: false,
                isSettling: false,
                isSettled: false
            )
        case .dispensing(let value):
            upsertWaterActivity(
                session: value.session,
                phaseLabel: "正在出水",
                isWarning: false,
                isSettling: false,
                isSettled: false
            )
        case .stoppingConfirming(let value):
            upsertWaterActivity(
                session: value.session,
                phaseLabel: "结算中",
                isWarning: false,
                isSettling: true,
                isSettled: false
            )
        case .reconcilingUnsettled(let value):
            upsertWaterActivity(
                session: value.session,
                phaseLabel: value.isAutoReconciling ? "结算中" : "待核对订单",
                isWarning: !value.isAutoReconciling,
                isSettling: value.isAutoReconciling,
                isSettled: false
            )
        case .blePermissionNeeded(let value):
            upsertWaterActivity(
                session: value.session,
                phaseLabel: "弱网待授权",
                isWarning: true,
                isSettling: false,
                isSettled: false
            )
        case .settled(let value):
            settleWaterActivity(session: value.session)
        case .idle, .maintenance:
            waterStartDates.removeAll()
            lastWaterStates.removeAll()
            Task {
                await LiveActivityBridgeOps.endAllWaterActivities()
            }
        case .loading, .error:
            break
        }
    }

    private func upsertWaterActivity(
        session: WaterSessionSnapshot,
        phaseLabel: String,
        isWarning: Bool,
        isSettling: Bool,
        isSettled: Bool
    ) {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let orderId = session.orderId
        let startedAt = waterStartDates[orderId] ?? {
            let computed = session.startedAtEpochMillis > 0
                ? Date(timeIntervalSince1970: TimeInterval(session.startedAtEpochMillis) / 1000.0)
                : Date().addingTimeInterval(-TimeInterval(max(0, session.elapsedSeconds)))
            waterStartDates[orderId] = computed
            return computed
        }()
        let frozenDuration = (isSettling || isWarning) ? formatWaterDurationSeconds(session.elapsedSeconds) : nil
        let state = WaterLiveActivityAttributes.ContentState(
            deviceId: session.deviceId,
            channelLabel: waterChannelLabel(session.channel),
            phaseLabel: phaseLabel,
            startedAt: startedAt,
            chargeText: formatChargeFen(session.chargeFen),
            isUnsettledWarning: isWarning,
            isSettled: isSettled,
            stopTriggerLabel: nil,
            isSettling: isSettling,
            frozenDurationText: frozenDuration
        )
        guard lastWaterStates[orderId] != state else { return }
        lastWaterStates[orderId] = state

        let attributes = WaterLiveActivityAttributes(orderId: orderId)

        Task {
            await LiveActivityBridgeOps.upsertWaterActivity(
                orderId: orderId,
                attributes: attributes,
                state: state
            )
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
            stopTriggerLabel: stopTriggerLabel(session.stopTrigger),
            isSettling: false,
            frozenDurationText: formatWaterDurationSeconds(session.elapsedSeconds)
        )
        let dismissAt = Date().addingTimeInterval(30)

        Task {
            await LiveActivityBridgeOps.settleWaterActivity(
                orderId: orderId,
                state: state,
                dismissAt: dismissAt
            )
        }
    }

    // MARK: - Bus Live Activity (Read-only status + LiveActivityIntent refresh)

    func toggleBusActivity(line: BusLineSummary, boardingStop: String?) {
        refreshTrackedIdsFromSystem()
        if trackedBusLineId == line.lineId {
            trackedBusLineId = nil
            lastBusStates.removeValue(forKey: line.lineId)
            Task {
                await LiveActivityBridgeOps.endAllBusActivities()
            }
            return
        }

        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            busActivityNotice = "请在系统设置中允许 UJS Box 使用「实时活动」，以在灵动岛追踪校车到站。"
            return
        }

        let targetLineId = line.lineId
        busActivityNotice = nil
        trackedBusLineId = targetLineId
        let state = makeBusContentState(line: line, boardingStop: boardingStop)
        lastBusStates[targetLineId] = state

        let attributes = BusLiveActivityAttributes(
            lineId: targetLineId,
            lineNumber: line.lineNumber,
            directionLabel: line.directionLabel
        )
        let staleDate = Date().addingTimeInterval(90)

        Task { @MainActor in
            do {
                try await LiveActivityBridgeOps.replaceBusActivity(
                    attributes: attributes,
                    state: state,
                    staleDate: staleDate
                )
            } catch {
                if trackedBusLineId == targetLineId {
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

        guard let lineId = activeActivities.first?.attributes.lineId else { return }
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

        let staleDate = Date().addingTimeInterval(90)
        Task {
            await LiveActivityBridgeOps.updateBusActivity(
                lineId: lineId,
                state: nextState,
                staleDate: staleDate
            )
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

        let nearestUpcoming = line.vehicles
            .filter { $0.isLive && ($0.relation.name == "ARRIVING" || $0.relation.name == "APPROACHING") }
            .min { ($0.etaMinutes?.intValue ?? Int.max) < ($1.etaMinutes?.intValue ?? Int.max) }
            ?? line.vehicles.first(where: { $0.isLive })

        return BusLiveActivityAttributes.ContentState(
            boardingStop: boardingStop,
            stopsAway: stopsAway,
            etaText: etaText,
            statusSummary: summary,
            updatedAtText: updatedAt,
            isLive: hasLive,
            isError: line.telemetryError != nil && !hasLive,
            nextStopName: hasLive ? nearestUpcoming?.nextStopName : nil,
            isArrivingSoon: hasLive && line.isArrivingSoon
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

    private func formatWaterDurationSeconds(_ seconds: Int64) -> String {
        let safe = max(0, seconds)
        return String(format: "%02lld:%02lld", safe / 60, safe % 60)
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

/// Runs ActivityKit async mutations outside `@MainActor` so non-`Sendable` `Activity` handles never cross isolation domains.
private enum LiveActivityBridgeOps {
    static func replaceCourseActivity(
        attributes: CourseLiveActivityAttributes,
        state: CourseLiveActivityAttributes.ContentState,
        staleDate: Date
    ) async throws {
        await endAllCourseActivities()
        let content = ActivityContent(state: state, staleDate: staleDate)
        _ = try Activity.request(attributes: attributes, content: content, pushType: nil)
    }

    static func updateCourseActivity(
        courseId: String,
        state: CourseLiveActivityAttributes.ContentState,
        staleDate: Date
    ) async {
        let content = ActivityContent(state: state, staleDate: staleDate)
        for activity in Activity<CourseLiveActivityAttributes>.activities
            where activity.attributes.courseId == courseId {
            await activity.update(content)
        }
    }

    static func endAllCourseActivities() async {
        for activity in Activity<CourseLiveActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }

    static func upsertWaterActivity(
        orderId: String,
        attributes: WaterLiveActivityAttributes,
        state: WaterLiveActivityAttributes.ContentState
    ) async {
        let content = ActivityContent(state: state, staleDate: nil)
        var matched = false
        for activity in Activity<WaterLiveActivityAttributes>.activities {
            if activity.attributes.orderId == orderId, !matched {
                matched = true
                await activity.update(content)
            } else {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
        if !matched {
            _ = try? Activity.request(attributes: attributes, content: content, pushType: nil)
        }
    }

    static func settleWaterActivity(
        orderId: String,
        state: WaterLiveActivityAttributes.ContentState,
        dismissAt: Date
    ) async {
        let content = ActivityContent(state: state, staleDate: dismissAt)
        for activity in Activity<WaterLiveActivityAttributes>.activities {
            if activity.attributes.orderId == orderId {
                await activity.end(content, dismissalPolicy: .after(dismissAt))
            } else {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
    }

    static func endAllWaterActivities() async {
        for activity in Activity<WaterLiveActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }

    static func replaceBusActivity(
        attributes: BusLiveActivityAttributes,
        state: BusLiveActivityAttributes.ContentState,
        staleDate: Date
    ) async throws {
        await endAllBusActivities()
        let content = ActivityContent(state: state, staleDate: staleDate)
        _ = try Activity.request(attributes: attributes, content: content, pushType: nil)
    }

    static func updateBusActivity(
        lineId: String,
        state: BusLiveActivityAttributes.ContentState,
        staleDate: Date
    ) async {
        let content = ActivityContent(state: state, staleDate: staleDate)
        for activity in Activity<BusLiveActivityAttributes>.activities
            where activity.attributes.lineId == lineId {
            await activity.update(content)
        }
    }

    static func endAllBusActivities() async {
        for activity in Activity<BusLiveActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }
}
