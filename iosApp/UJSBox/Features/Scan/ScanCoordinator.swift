import Foundation
import UIKit
@preconcurrency import UJSBoxShared

struct ScanUnknownItem: Identifiable, Sendable {
    let id = UUID()
    let rawContent: String
    let isHttpUrl: Bool
    let safeUrl: String?
}

struct ScanTimetableItem: Identifiable, Sendable {
    let id = UUID()
    let rawContent: String
    let nickname: String
    let termLabel: String
    let slotCount: Int
}

struct ScanExternalHandoffTarget: Equatable, Sendable {
    let universalUrl: String
    let appLaunchUris: [String]
}

enum ScanPresentation: Identifiable, Sendable {
    case unknown(ScanUnknownItem)
    case timetable(ScanTimetableItem)

    var id: UUID {
        switch self {
        case .unknown(let item): return item.id
        case .timetable(let item): return item.id
        }
    }
}

@MainActor
enum ScanCoordinator {
    static func dispatch(
        rawContent: String,
        session: UjsSession,
        onPresent: (ScanPresentation) -> Void,
        externalLauncher: @escaping @MainActor (ScanExternalHandoffTarget) -> Void = launchExternalHandoff
    ) {
        let route = session.container.scanRouter.route(raw: rawContent)
        switch onEnum(of: route) {
        case .pangguai(let matched):
            let signedIn: Bool
            if case .signedIn = onEnum(of: session.pangguaiViewModel.authState.value) {
                signedIn = true
            } else {
                signedIn = false
            }
            session.pangguaiViewModel.onEvent(event: PangguaiUiEventBindDeviceByQr(qrContent: matched.rawContent))
            session.openServiceFromScan(.laundry, needsLoginPrompt: !signedIn)

        case .quzhiWater(let matched):
            let signedIn: Bool
            if case .signedIn = onEnum(of: session.quzhiViewModel.accountState.value) {
                signedIn = true
            } else {
                signedIn = false
            }
            session.quzhiViewModel.onEvent(event: WaterSessionUiEventBindDeviceByQr(qrContent: matched.rawContent))
            session.openServiceFromScan(.water, needsLoginPrompt: !signedIn)

        case .quzhiBath:
            session.openServiceFromScan(.bath, needsLoginPrompt: false)

        case .timetableShare(let matched):
            let table = matched.timetable
            let term = table.termLabel.isEmpty ? table.termKey : table.termLabel
            onPresent(.timetable(ScanTimetableItem(
                rawContent: matched.rawContent,
                nickname: table.nickname,
                termLabel: term,
                slotCount: table.slots.count
            )))

        case .externalAppHandoff(let handoff):
            externalLauncher(ScanExternalHandoffTarget(
                universalUrl: handoff.universalUrl,
                appLaunchUris: handoff.appLaunchUris
            ))

        case .unknown(let unknown):
            let isHttpUrl = unknown.kind == .httpUrl && unknown.safeUrl != nil
            onPresent(.unknown(ScanUnknownItem(
                rawContent: unknown.rawContent,
                isHttpUrl: isHttpUrl,
                safeUrl: isHttpUrl ? unknown.safeUrl : nil
            )))
        }
    }

    static func launchExternalHandoff(_ target: ScanExternalHandoffTarget) {
        Task { @MainActor in
            let app = UIApplication.shared
            if let universal = URL(string: target.universalUrl),
               await app.open(universal, options: [.universalLinksOnly: true]) {
                return
            }
            for rawUri in target.appLaunchUris {
                guard let url = URL(string: rawUri) else { continue }
                if await app.open(url, options: [:]) {
                    return
                }
            }
            if let fallback = URL(string: target.universalUrl) {
                _ = await app.open(fallback, options: [:])
            }
        }
    }
}
