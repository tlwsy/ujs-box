import UIKit

/// Lightweight UIApplicationDelegate adaptor required for legacy UIKit SDKs (notably AlipaySDK)
/// that inspect `UIApplication.shared.delegate.window` or rely on delegate URL callbacks
/// in a SwiftUI `App`-lifecycle host.
@MainActor
final class UjsAppDelegate: NSObject, UIApplicationDelegate {
    private var fallbackWindow: UIWindow?

    var window: UIWindow? {
        get {
            let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            let activeScene = scenes.first(where: { $0.activationState == .foregroundActive }) ?? scenes.first
            return activeScene?.windows.first(where: \.isKeyWindow)
                ?? activeScene?.windows.first
                ?? fallbackWindow
        }
        set {
            fallbackWindow = newValue
        }
    }

    func application(
        _ app: UIApplication,
        open url: URL,
        options: [UIApplication.OpenURLOptionsKey: Any] = [:]
    ) -> Bool {
        if url.scheme?.lowercased() == "ujsbox", url.host?.lowercased() == "safepay" {
            return PangguaiAlipayBridge.shared.handleOpenURL(url)
        }
        return false
    }
}
