import SwiftUI
@preconcurrency import UJSBoxShared

extension BusLineTone {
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

extension BusLineSummary {
    // 自定义源可能只提供线路级的定位或到站预报。
    var hasLiveData: Bool {
        vehicles.isEmpty ? isLiveTelemetry : liveVehicleCount > 0
    }
}

enum BusPresentation {
    static func isSelectedBoardingStop(_ stopName: String, selected: String?) -> Bool {
        guard let selected, !selected.isEmpty else { return false }
        return stopName == selected || stopName.replacingOccurrences(of: "（终点）", with: "") == selected
    }
}
