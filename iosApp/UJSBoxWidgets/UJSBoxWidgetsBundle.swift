import SwiftUI
import WidgetKit

@main
struct UJSBoxWidgetsBundle: WidgetBundle {
    var body: some Widget {
        TimetableTodayWidget()
        TimetableWeekWidget()
        ParcelPickupWidget()
        CourseLiveActivityWidget()
        WaterLiveActivityWidget()
        BusLiveActivityWidget()
    }
}
