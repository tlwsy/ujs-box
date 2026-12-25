import SwiftUI
@preconcurrency import UJSBoxShared

struct LifeTabView: View {
    @Environment(UjsSession.self) private var session
    let tab: UjsSession.AppTab
    let route: UjsSession.ServiceRoute

    var body: some View {
        VStack(spacing: UjsSpacing.md) {
            Picker("生活服务", selection: Binding(
                get: { route },
                set: { session.paths[tab] = [$0] }
            )) {
                Text("趣智饮水").tag(UjsSession.ServiceRoute.water)
                Text("胖乖洗衣").tag(UjsSession.ServiceRoute.laundry)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.top, UjsSpacing.sm)

            if route == .laundry {
                PangguaiSectionView(tab: tab)
            } else {
                QuzhiWaterSectionView(tab: tab)
            }
        }
    }
}
