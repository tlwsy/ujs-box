@preconcurrency import AlipaySDK
import CoreLocation
import Foundation
import UIKit
@preconcurrency import UJSBoxShared

private struct SendableBox<Value>: @unchecked Sendable {
    let value: Value
}

/// Provides a fresh, user-consented coordinate fix for Pangguai order risk signing.
/// Never accesses or stores account credentials, tokens, or payment payloads.
@MainActor
final class PangguaiLocationAuthorizer: NSObject, @preconcurrency CLLocationManagerDelegate {
    private static let shared = PangguaiLocationAuthorizer()

    private var manager: CLLocationManager?
    private var pendingCallback: WasherLocationCallback?
    private var timeoutTask: Task<Void, Never>?
    private var waitingForFix = false

    static func makeAuthority() -> any WasherOrderAuthority {
        WasherPlatformBridge.shared.createOrderAuthority { callback in
            let box = SendableBox(value: callback)
            Task { @MainActor in
                PangguaiLocationAuthorizer.shared.requestLocation(callback: box.value)
            }
        }
    }

    static var isDeniedOrRestricted: Bool {
        let status = CLLocationManager().authorizationStatus
        return status == .denied || status == .restricted
    }

    private func requestLocation(callback: WasherLocationCallback) {
        finishPending(latitude: nil, longitude: nil)
        pendingCallback = callback

        let manager = CLLocationManager()
        self.manager = manager
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.delegate = self

        timeoutTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 20_000_000_000)
            guard !Task.isCancelled else { return }
            self?.finishPending(latitude: nil, longitude: nil)
        }

        handleAuthorization(manager)
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard manager === self.manager else { return }
        handleAuthorization(manager)
    }

    private func handleAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            if let cached = manager.location, isUsable(cached) {
                finish(with: cached)
                return
            }
            guard !waitingForFix else { return }
            waitingForFix = true
            manager.requestLocation()
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .denied, .restricted:
            finishPending(latitude: nil, longitude: nil)
        @unknown default:
            finishPending(latitude: nil, longitude: nil)
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard manager === self.manager else { return }
        if let fix = locations.last(where: isUsable) ?? locations.last(where: { $0.horizontalAccuracy >= 0 && CLLocationCoordinate2DIsValid($0.coordinate) }) {
            finish(with: fix)
        } else {
            finishPending(latitude: nil, longitude: nil)
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        guard manager === self.manager else { return }
        finishPending(latitude: nil, longitude: nil)
    }

    private func isUsable(_ location: CLLocation) -> Bool {
        guard location.horizontalAccuracy >= 0,
              location.horizontalAccuracy <= 1500,
              CLLocationCoordinate2DIsValid(location.coordinate) else {
            return false
        }
        let age = -location.timestamp.timeIntervalSinceNow
        return age >= -5 && age <= 300
    }

    private func finish(with location: CLLocation) {
        let locale = Locale(identifier: "en_US_POSIX")
        let lat = String(format: "%.6f", locale: locale, location.coordinate.latitude)
        let lng = String(format: "%.6f", locale: locale, location.coordinate.longitude)
        finishPending(latitude: lat, longitude: lng)
    }

    private func finishPending(latitude: String?, longitude: String?) {
        timeoutTask?.cancel()
        timeoutTask = nil
        manager?.delegate = nil
        manager?.stopUpdatingLocation()
        manager = nil
        waitingForFix = false
        let callback = pendingCallback
        pendingCallback = nil
        callback?.complete(latitude: latitude, longitude: longitude)
    }
}

/// Production Alipay iOS SDK boundary. Only the validated signed order string crosses into AlipaySDK.
@MainActor
final class PangguaiAlipayBridge {
    static let shared = PangguaiAlipayBridge()
    private static let appScheme = "ujsbox"

    private var pendingCallback: WasherCashierCallback?
    private var launchedExternally = false
    private var resumeGraceTask: Task<Void, Never>?

    private init() {}

    func makeCashier() -> any WasherCashier {
        WasherPlatformBridge.shared.createCashier { orderInfo, callback in
            let box = SendableBox(value: callback)
            Task { @MainActor in
                PangguaiAlipayBridge.shared.present(orderInfo: orderInfo, callback: box.value)
            }
        }
    }

    private func present(orderInfo: String, callback: WasherCashierCallback) {
        guard pendingCallback == nil else {
            callback.complete(resultStatus: nil)
            return
        }
        guard let service = AlipaySDK.defaultService() else {
            callback.complete(resultStatus: nil)
            return
        }
        pendingCallback = callback
        launchedExternally = true
        resumeGraceTask?.cancel()
        resumeGraceTask = nil

        service.payOrder(orderInfo, fromScheme: Self.appScheme) { resultDic in
            let status = resultDic?["resultStatus"] as? String
            Task { @MainActor in
                PangguaiAlipayBridge.shared.complete(resultStatus: status)
            }
        }
    }

    @discardableResult
    func handleOpenURL(_ url: URL) -> Bool {
        guard url.host?.lowercased() == "safepay" else { return false }
        resumeGraceTask?.cancel()
        resumeGraceTask = nil
        AlipaySDK.defaultService()?.processOrder(withPaymentResult: url) { resultDic in
            let status = resultDic?["resultStatus"] as? String
            Task { @MainActor in
                PangguaiAlipayBridge.shared.complete(resultStatus: status)
            }
        }
        return true
    }

    /// If the user returns manually via app switcher without completing or cancelling in Alipay,
    /// release the waiter after a brief grace period so KMP reconciles authoritative order status.
    func handleSceneDidBecomeActive() {
        guard pendingCallback != nil, launchedExternally else { return }
        resumeGraceTask?.cancel()
        resumeGraceTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            guard !Task.isCancelled else { return }
            self?.complete(resultStatus: nil)
        }
    }

    private func complete(resultStatus: String?) {
        resumeGraceTask?.cancel()
        resumeGraceTask = nil
        launchedExternally = false
        let callback = pendingCallback
        pendingCallback = nil
        callback?.complete(resultStatus: resultStatus)
    }
}
