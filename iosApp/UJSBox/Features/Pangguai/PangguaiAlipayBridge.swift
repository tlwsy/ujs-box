@preconcurrency import AlipaySDK
import CoreLocation
import Foundation
import UIKit
@preconcurrency import UJSBoxShared

private struct SendableBox<Value>: @unchecked Sendable {
    let value: Value
}

/// Non-isolated factory so Swift 6 does not infer `@MainActor` isolation on the
/// Objective-C block invoked by KMP on `Dispatchers.Default`.
private func makeUnisolatedOrderAuthority() -> any WasherOrderAuthority {
    WasherPlatformBridge.shared.createOrderAuthority { callback in
        let box = SendableBox(value: callback)
        Task { @MainActor in
            PangguaiLocationAuthorizer.shared.requestLocation(callback: box.value)
        }
    }
}

/// Non-isolated factory so Swift 6 does not infer `@MainActor` isolation on the
/// Objective-C block invoked by KMP on `Dispatchers.Default`.
private func makeUnisolatedCashier() -> any WasherCashier {
    WasherPlatformBridge.shared.createCashier { orderInfo, callback in
        let box = SendableBox(value: callback)
        Task { @MainActor in
            PangguaiAlipayBridge.shared.present(orderInfo: orderInfo, callback: box.value)
        }
    }
}

/// Non-isolated wrapper for AlipaySDK's Objective-C completion block so Swift 6 never injects
/// a main-executor assertion if the SDK invokes the callback off the main thread.
/// Must still be called synchronously from the main thread.
private func invokeAlipayPayOrder(
    orderInfo: String,
    fromScheme scheme: String,
    attemptId: UUID
) -> Bool {
    guard let service = AlipaySDK.defaultService() else { return false }
    service.payOrder(orderInfo, fromScheme: scheme) { resultDic in
        let status = resultDic?["resultStatus"] as? String
        Task { @MainActor in
            PangguaiAlipayBridge.shared.complete(attemptId: attemptId, resultStatus: status)
        }
    }
    return true
}

/// Non-isolated wrapper for AlipaySDK's URL callback completion block.
/// Must still be called synchronously from the main thread.
private func invokeAlipayProcessOrder(url: URL, attemptId: UUID?) {
    AlipaySDK.defaultService()?.processOrder(withPaymentResult: url) { resultDic in
        let status = resultDic?["resultStatus"] as? String
        Task { @MainActor in
            PangguaiAlipayBridge.shared.complete(attemptId: attemptId, resultStatus: status)
        }
    }
}

/// Provides a fresh, user-consented coordinate fix for Pangguai order risk signing.
/// Never accesses or stores account credentials, tokens, or payment payloads.
@MainActor
final class PangguaiLocationAuthorizer: NSObject, @preconcurrency CLLocationManagerDelegate {
    fileprivate static let shared = PangguaiLocationAuthorizer()

    private var manager: CLLocationManager?
    private var pendingCallback: WasherLocationCallback?
    private var timeoutTask: Task<Void, Never>?
    private var waitingForFix = false

    nonisolated static func makeAuthority() -> any WasherOrderAuthority {
        makeUnisolatedOrderAuthority()
    }

    static var isDeniedOrRestricted: Bool {
        let status = CLLocationManager().authorizationStatus
        return status == .denied || status == .restricted
    }

    fileprivate func requestLocation(callback: WasherLocationCallback) {
        UjsCrashReporter.recordNativeBreadcrumb(tag: "PangguaiIOS", message: "location_request_start")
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
        let hadCallback = pendingCallback != nil
        timeoutTask?.cancel()
        timeoutTask = nil
        manager?.delegate = nil
        manager?.stopUpdatingLocation()
        manager = nil
        waitingForFix = false
        let callback = pendingCallback
        pendingCallback = nil
        if hadCallback {
            let result = (latitude != nil && longitude != nil) ? "ok" : "nil"
            UjsCrashReporter.recordNativeBreadcrumb(tag: "PangguaiIOS", message: "location_request_done result=\(result)")
        }
        callback?.complete(latitude: latitude, longitude: longitude)
    }
}

/// Production Alipay iOS SDK boundary. Only the validated signed order string crosses into AlipaySDK.
@MainActor
final class PangguaiAlipayBridge {
    static let shared = PangguaiAlipayBridge()
    private static let appScheme = "ujsbox"

    private var activeAttemptId: UUID?
    private var pendingCallback: WasherCashierCallback?
    private var launchedExternally = false
    private var resumeGraceTask: Task<Void, Never>?

    private init() {}

    nonisolated static func makeCashier() -> any WasherCashier {
        makeUnisolatedCashier()
    }

    nonisolated func makeCashier() -> any WasherCashier {
        Self.makeCashier()
    }

    fileprivate func present(orderInfo: String, callback: WasherCashierCallback) {
        guard pendingCallback == nil else {
            UjsCrashReporter.recordNativeBreadcrumb(tag: "PangguaiIOS", message: "alipay_present_skipped busy=true")
            callback.complete(resultStatus: nil)
            return
        }
        let attemptId = UUID()
        activeAttemptId = attemptId
        pendingCallback = callback
        launchedExternally = true
        resumeGraceTask?.cancel()
        resumeGraceTask = nil
        UjsCrashReporter.recordNativeBreadcrumb(tag: "PangguaiIOS", message: "alipay_pay_invoke")

        guard invokeAlipayPayOrder(orderInfo: orderInfo, fromScheme: Self.appScheme, attemptId: attemptId) else {
            UjsCrashReporter.recordNativeBreadcrumb(tag: "PangguaiIOS", message: "alipay_sdk_unavailable")
            complete(attemptId: attemptId, resultStatus: nil)
            return
        }
    }

    @discardableResult
    func handleOpenURL(_ url: URL) -> Bool {
        guard url.host?.lowercased() == "safepay" else { return false }
        UjsCrashReporter.recordNativeBreadcrumb(tag: "PangguaiIOS", message: "alipay_open_url_safepay")
        let attemptId = activeAttemptId
        if let attemptId {
            // Keep a bounded fallback timeout until AlipaySDK actually invokes its completion block.
            scheduleGraceTimeout(for: attemptId, nanoseconds: 3_000_000_000)
        }
        invokeAlipayProcessOrder(url: url, attemptId: attemptId)
        return true
    }

    /// If the user returns manually via app switcher without completing or cancelling in Alipay,
    /// release the waiter after a brief grace period so KMP reconciles authoritative order status.
    func handleSceneDidBecomeActive() {
        guard let attemptId = activeAttemptId, pendingCallback != nil, launchedExternally else { return }
        scheduleGraceTimeout(for: attemptId, nanoseconds: 1_500_000_000)
    }

    private func scheduleGraceTimeout(for attemptId: UUID, nanoseconds: UInt64) {
        resumeGraceTask?.cancel()
        resumeGraceTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: nanoseconds)
            guard !Task.isCancelled else { return }
            self?.complete(attemptId: attemptId, resultStatus: nil)
        }
    }

    fileprivate func complete(attemptId: UUID?, resultStatus: String?) {
        guard let currentId = activeAttemptId,
              let attemptId,
              attemptId == currentId else {
            return
        }
        resumeGraceTask?.cancel()
        resumeGraceTask = nil
        launchedExternally = false
        activeAttemptId = nil
        let callback = pendingCallback
        pendingCallback = nil
        if callback != nil {
            UjsCrashReporter.recordNativeBreadcrumb(
                tag: "PangguaiIOS",
                message: "alipay_complete hasStatus=\(resultStatus != nil)"
            )
        }
        callback?.complete(resultStatus: resultStatus)
    }
}
