import ActivityKit
import AppIntents
import Foundation

/// Shortcuts-compatible AppIntent that pins today's ongoing or next upcoming UJS class to Dynamic Island.
/// Enables zero-backend daily morning automation via Apple Shortcuts ("每天 07:30 自动运行").
struct StartTodayCourseLiveActivityIntent: AppIntent {
    static let title: LocalizedStringResource = "开启今日课程灵动岛"
    static let description = IntentDescription(
        "按江苏大学错峰作息将今日正在进行或即将开始的课程同步到灵动岛与锁屏，可在 Apple 快捷指令自动化中设为每天早八前自动运行。"
    )
    static let openAppWhenRun: Bool = false

    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            return .result(dialog: IntentDialog("请在系统设置中允许 UJS Box 使用「实时活动」。"))
        }
        guard let snapshot = TimetableWidgetBridge.loadSnapshot() else {
            return .result(dialog: IntentDialog("尚未找到本地课表快照，请先打开 UJS Box 同步课表。"))
        }

        let now = Date.now
        let resolution = TimetableWidgetBridge.resolveDay(snapshot: snapshot, at: now)
        guard resolution.mode == .ongoing || resolution.mode == .upcoming,
              let target = resolution.focusItem else {
            for activity in Activity<CourseLiveActivityAttributes>.activities {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
            switch resolution.mode {
            case .staleNeedSync:
                return .result(dialog: IntentDialog("课表快照已跨天，请打开 UJS Box 自动更新今日排课。"))
            case .allFinished, .tomorrowPreview:
                return .result(dialog: IntentDialog("今日课程已全部结束。"))
            default:
                return .result(dialog: IntentDialog("今日无课，好好休息。"))
            }
        }

        let startDate = Date(timeIntervalSince1970: TimeInterval(target.startEpochSeconds))
        let endDate = Date(timeIntervalSince1970: TimeInterval(target.endEpochSeconds))
        let isOngoing = resolution.mode == .ongoing
        let state = CourseLiveActivityAttributes.ContentState(
            courseTitle: target.displayTitle,
            room: target.room,
            periodLabel: target.periodLabel,
            startTime: startDate,
            endTime: endDate,
            isOngoing: isOngoing,
            timeRangeText: "\(target.startText)-\(target.endText)",
            staggerBadge: target.staggerBadge,
            transitionHint: target.transitionHintLabel
        )
        let attributes = CourseLiveActivityAttributes(
            courseId: target.courseId,
            semesterLabel: snapshot.termLabel
        )

        for activity in Activity<CourseLiveActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }

        do {
            let content = ActivityContent(state: state, staleDate: endDate)
            _ = try Activity.request(attributes: attributes, content: content, pushType: nil)
            let roomLabel = target.room.isEmpty ? "地点待定" : target.room
            let phaseText = isOngoing ? "正在上课" : "下节 \(target.startText)"
            return .result(dialog: IntentDialog("已同步「\(target.displayTitle)」到灵动岛（\(phaseText) · \(roomLabel)）。"))
        } catch {
            return .result(dialog: IntentDialog("当前系统限制后台启动实时活动，请打开 UJS Box 自动同步到灵动岛。"))
        }
    }
}

struct UjsBoxShortcutsProvider: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: StartTodayCourseLiveActivityIntent(),
            phrases: [
                "开启 \(.applicationName) 今日课程灵动岛",
                "同步 \(.applicationName) 今日课表灵动岛",
            ],
            shortTitle: "今日课程灵动岛",
            systemImageName: "calendar"
        )
    }
}
