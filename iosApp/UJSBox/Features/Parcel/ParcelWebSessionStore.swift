import Foundation
import WebKit
@preconcurrency import UJSBoxShared

/// Dedicated persistent WKWebsiteDataStore isolated from `.default()` and Campus Portal's `.nonPersistent()`.
/// Tracks live parcel WKWebViews and shares view-independent cleanup tasks per (ParcelViewModel, token).
@MainActor
final class ParcelWebSessionStore {
    static let shared = ParcelWebSessionStore()
    static let identifier = UUID(uuidString: "A91D4F0C-7B2E-4E19-8D42-5C8B3E6A10F4")!

    private final class ModelTokenTasks {
        var tasks: [Int64: Task<(Bool, String?), Never>] = [:]
    }

    private let liveWebViews = NSHashTable<WKWebView>.weakObjects()
    private let tasksByModel = NSMapTable<ParcelViewModel, ModelTokenTasks>.weakToStrongObjects()
    private var activeClearTask: Task<(Bool, String?), Never>?

    private init() {}

    func makeDataStore() -> WKWebsiteDataStore {
        WKWebsiteDataStore(forIdentifier: Self.identifier)
    }

    func register(_ webView: WKWebView) {
        liveWebViews.add(webView)
    }

    func unregister(_ webView: WKWebView) {
        liveWebViews.remove(webView)
    }

    /// Reads session cookies ONLY from the isolated named WKWebsiteDataStore for allowlisted
    /// Taobao/Cainiao domains. Never reads `.default()` or `HTTPCookieStorage.shared`, and never logs values.
    func extractIsolatedTaobaoCookies() async -> [ParcelSessionCookie] {
        let store = WKWebsiteDataStore(forIdentifier: Self.identifier)
        let cookies = await store.httpCookieStore.allCookies()
        var dedup: [String: ParcelSessionCookie] = [:]
        for cookie in cookies {
            let normalizedDomain = cookie.domain.trimmingCharacters(in: .whitespacesAndNewlines)
                .trimmingCharacters(in: CharacterSet(charactersIn: "."))
                .lowercased()
            let allowed = normalizedDomain == "taobao.com" || normalizedDomain.hasSuffix(".taobao.com") ||
                normalizedDomain == "cainiao.com" || normalizedDomain.hasSuffix(".cainiao.com")
            guard allowed, !cookie.name.isEmpty, !cookie.value.isEmpty else { continue }
            let expiresMillis: Int64 = cookie.expiresDate.flatMap { date in
                let ms = date.timeIntervalSince1970 * 1000.0
                guard ms.isFinite, ms > 0, ms < Double(Int64.max / 2) else { return nil }
                return Int64(ms)
            } ?? 0
            let mapped = ParcelSessionCookie(
                name: cookie.name,
                value: cookie.value,
                domain: cookie.domain,
                path: cookie.path.isEmpty ? "/" : cookie.path,
                secure: cookie.isSecure,
                httpOnly: cookie.isHTTPOnly,
                expiresEpochMillis: expiresMillis
            )
            dedup["\(normalizedDomain)|\(cookie.name)"] = mapped
        }
        return Array(dedup.values)
    }

    /// Starts or reuses the view-independent cleanup task for `(model, token)` and always completes
    /// the ViewModel even if the view disappears while cleanup is running.
    func requestLogoutCleanup(for model: ParcelViewModel, token: Int64) {
        guard token != 0 else { return }
        let bucket: ModelTokenTasks
        if let existing = tasksByModel.object(forKey: model) {
            bucket = existing
        } else {
            let created = ModelTokenTasks()
            tasksByModel.setObject(created, forKey: model)
            bucket = created
        }

        let sharedTask: Task<(Bool, String?), Never>
        if let existingTask = bucket.tasks[token] {
            sharedTask = existingTask
        } else {
            // Prune stale tokens for this model while preserving the current token's shared result.
            bucket.tasks = [:]
            let createdTask = Task { @MainActor [weak self] () -> (Bool, String?) in
                guard let self else { return (false, "清理官方网页会话失败，请重试") }
                return await self.runSerializedClear()
            }
            bucket.tasks[token] = createdTask
            sharedTask = createdTask
        }

        Task { @MainActor [weak model] in
            let (success, message) = await sharedTask.value
            model?.onEvent(event: ParcelUiEventCompleteLogoutOfficialSession(
                token: token,
                success: success,
                message: message
            ))
        }
    }

    func clearIsolatedStore() async -> (Bool, String?) {
        await runSerializedClear()
    }

    private func runSerializedClear() async -> (Bool, String?) {
        if let existing = activeClearTask {
            _ = await existing.value
        }

        let task = Task { @MainActor [weak self] () -> (Bool, String?) in
            guard let self else { return (false, "清理官方网页会话失败，请重试") }
            for webView in self.liveWebViews.allObjects {
                webView.stopLoading()
                webView.navigationDelegate = nil
                webView.uiDelegate = nil
            }
            self.liveWebViews.removeAllObjects()

            // Allow SwiftUI unmount/deallocation of active WKWebViews before removing the persistent store.
            try? await Task.sleep(nanoseconds: 120_000_000)

            do {
                let store = WKWebsiteDataStore(forIdentifier: Self.identifier)
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }

            // Retry removal once if WebKit is still finishing asynchronous WebView teardown.
            var lastError: Error?
            for attempt in 0..<2 {
                if attempt > 0 {
                    try? await Task.sleep(nanoseconds: 180_000_000)
                }
                do {
                    try await WKWebsiteDataStore.remove(forIdentifier: Self.identifier)
                    return (true, nil)
                } catch {
                    lastError = error
                }
            }
            _ = lastError
            return (false, "清理官方网页会话失败，请重试")
        }
        activeClearTask = task
        let result = await task.value
        activeClearTask = nil
        return result
    }
}

enum ParcelWebMode: Equatable {
    case identity
    case officialParcels
    case maintenanceFallback
}
