import SwiftUI
import WidgetKit

@main
struct UJSBoxWidgetsBundle: WidgetBundle {
    var body: some Widget {
        CourseLiveActivityWidget()
        WaterLiveActivityWidget()
        BusLiveActivityWidget()
    }
}
