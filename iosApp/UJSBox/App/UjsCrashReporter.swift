import Darwin
import Foundation
import MetricKit
import Observation
import UIKit
@preconcurrency import UJSBoxShared

// MARK: - Strictly async-signal-safe C marker storage (initialized before installing signal handlers)

private let ujsHandledSignals: [Int32] = [SIGTRAP, SIGABRT, SIGSEGV, SIGBUS, SIGILL, SIGFPE]
private let ujsSignalCrashBufferSize = 1024

nonisolated(unsafe) private var ujsPendingSignalPath: UnsafeMutablePointer<CChar>?
nonisolated(unsafe) private var ujsPendingSignalHeader: UnsafeMutablePointer<CChar>?
nonisolated(unsafe) private var ujsPendingSignalHeaderLength = 0
nonisolated(unsafe) private var ujsPreviousExceptionHandler: (@convention(c) (NSException) -> Void)?

private func ujsWriteAll(_ fd: Int32, _ buffer: UnsafePointer<CChar>, _ count: Int) {
    var written = 0
    while written < count {
        let step = Darwin.write(fd, buffer.advanced(by: written), count - written)
        if step <= 0 { break }
        written += step
    }
}

private func ujsWriteCString(_ fd: Int32, _ text: StaticString) {
    text.withUTF8Buffer { bytes in
        guard let base = bytes.baseAddress else { return }
        base.withMemoryRebound(to: CChar.self, capacity: bytes.count) { chars in
            ujsWriteAll(fd, chars, bytes.count)
        }
    }
}

/// Strictly async-signal-safe POSIX signal handler.
/// Performs zero heap allocations and avoids non-signal-safe dyld/libunwind symbolization;
/// writes only a minimal signal marker so next launch can pair it with saved breadcrumbs,
/// while Apple MetricKit delivers full OS crash call stack diagnostics safely.
private func ujsHandleFatalSignal(_ sig: Int32) {
    if let path = ujsPendingSignalPath {
        let fd = Darwin.open(path, O_WRONLY | O_CREAT | O_TRUNC, S_IRUSR | S_IWUSR)
        if fd >= 0 {
            switch sig {
            case SIGTRAP: ujsWriteCString(fd, "SIGNAL=SIGTRAP\n")
            case SIGABRT: ujsWriteCString(fd, "SIGNAL=SIGABRT\n")
            case SIGSEGV: ujsWriteCString(fd, "SIGNAL=SIGSEGV\n")
            case SIGBUS:  ujsWriteCString(fd, "SIGNAL=SIGBUS\n")
            case SIGILL:  ujsWriteCString(fd, "SIGNAL=SIGILL\n")
            case SIGFPE:  ujsWriteCString(fd, "SIGNAL=SIGFPE\n")
            default:      ujsWriteCString(fd, "SIGNAL=UNKNOWN\n")
            }
            if let header = ujsPendingSignalHeader, ujsPendingSignalHeaderLength > 0 {
                ujsWriteAll(fd, header, ujsPendingSignalHeaderLength)
            }
            Darwin.close(fd)
        }
    }

    Darwin.signal(sig, SIG_DFL)
    Darwin.raise(sig)
}

private func ujsHandleUncaughtException(_ exception: NSException) {
    // Never persist free-form exception.reason text which could contain raw coordinates or unlabelled PII.
    UjsCrashPersistence.writePendingException(
        name: exception.name.rawValue,
        symbols: exception.callStackSymbols
    )
    ujsPreviousExceptionHandler?(exception)
}

// MARK: - Segmented crash report IDs (immune to `\d{9,}` digit redaction)

private func makeSafeReportId(prefix: String, epochMillis: Int64, suffix: String? = nil) -> String {
    let hex = String(format: "%012llx", UInt64(bitPattern: epochMillis) & 0x0000_FFFF_FFFF_FFFF)
    let p1 = hex.prefix(4)
    let p2 = hex.dropFirst(4).prefix(4)
    let p3 = hex.dropFirst(8).prefix(4)
    let tail = suffix ?? String(UUID().uuidString.prefix(8)).lowercased()
    return "\(prefix)-\(p1)-\(p2)-\(p3)-\(tail)"
}

// MARK: - Thread-safe disk persistence & breadcrumb ring buffer

private enum UjsCrashPersistence {
    private static let queue = DispatchQueue(label: "com.ujsbox.app.crash-persistence", qos: .utility)
    private static let maxBreadcrumbLines = 80
    private static let maxStoredReports = 10

    static var baseDirectory: URL {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        var dir = appSupport.appendingPathComponent("UJSBoxDiagnostics", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? dir.setResourceValues(values)
        return dir
    }

    static var breadcrumbsURL: URL { baseDirectory.appendingPathComponent("breadcrumbs.log") }
    static var previousBreadcrumbsURL: URL { baseDirectory.appendingPathComponent("breadcrumbs_prev.log") }
    static var reportsURL: URL { baseDirectory.appendingPathComponent("crash_reports.json") }
    static var pendingSignalURL: URL { baseDirectory.appendingPathComponent("pending_signal_crash.txt") }
    static var pendingExceptionURL: URL { baseDirectory.appendingPathComponent("pending_exception_crash.txt") }

    static func appVersionString() -> String {
        let info = Bundle.main.infoDictionary
        let short = (info?["CFBundleShortVersionString"] as? String) ?? "0.0.0"
        let build = (info?["CFBundleVersion"] as? String) ?? "0"
        return "\(short) (\(build))"
    }

    static func osVersionString() -> String {
        let version = ProcessInfo.processInfo.operatingSystemVersion
        return "\(version.majorVersion).\(version.minorVersion).\(version.patchVersion)"
    }

    static func prepareSignalBuffers() {
        let pathBuf = UnsafeMutablePointer<CChar>.allocate(capacity: ujsSignalCrashBufferSize)
        let headerBuf = UnsafeMutablePointer<CChar>.allocate(capacity: ujsSignalCrashBufferSize)
        let path = pendingSignalURL.path
        let header = "APP=\(appVersionString())\nOS=\(osVersionString())\n"

        path.withCString { cPath in
            let len = min(Int(Darwin.strlen(cPath)), ujsSignalCrashBufferSize - 1)
            Darwin.memcpy(pathBuf, cPath, len)
            pathBuf[len] = 0
        }
        var headerLen = 0
        header.withCString { cHeader in
            headerLen = min(Int(Darwin.strlen(cHeader)), ujsSignalCrashBufferSize - 1)
            Darwin.memcpy(headerBuf, cHeader, headerLen)
            headerBuf[headerLen] = 0
        }

        ujsPendingSignalHeader = headerBuf
        ujsPendingSignalHeaderLength = headerLen
        ujsPendingSignalPath = pathBuf
    }

    static func rotateBreadcrumbsForNewLaunch() -> String {
        queue.sync {
            let previous = (try? String(contentsOf: breadcrumbsURL, encoding: .utf8)) ?? ""
            if !previous.isEmpty {
                try? previous.write(to: previousBreadcrumbsURL, atomically: true, encoding: .utf8)
            }
            try? "".write(to: breadcrumbsURL, atomically: true, encoding: .utf8)
            return previous
        }
    }

    static func appendBreadcrumb(_ rawLine: String) {
        let sanitized = CrashReportSanitizer.shared.sanitizeLine(line: rawLine)
        guard !sanitized.isEmpty else { return }
        queue.async {
            var lines = ((try? String(contentsOf: breadcrumbsURL, encoding: .utf8)) ?? "")
                .split(separator: "\n", omittingEmptySubsequences: true)
                .map(String.init)
            lines.append(sanitized)
            if lines.count > maxBreadcrumbLines {
                lines = Array(lines.suffix(maxBreadcrumbLines))
            }
            let content = lines.joined(separator: "\n") + "\n"
            try? content.write(to: breadcrumbsURL, atomically: true, encoding: .utf8)
        }
    }

    static func readPreviousBreadcrumbs() -> String {
        queue.sync {
            (try? String(contentsOf: previousBreadcrumbsURL, encoding: .utf8)) ?? ""
        }
    }

    static func writePendingException(name: String, symbols: [String]) {
        let safeName = CrashReportSanitizer.shared.sanitizeLine(line: name)
        let safeStack = CrashReportSanitizer.shared.sanitizeMultiline(
            text: symbols.joined(separator: "\n"),
            maxChars: 8192
        )
        let payload = """
        TITLE=\(safeName)
        APP=\(appVersionString())
        OS=\(osVersionString())
        STACK:
        \(safeStack)
        """
        try? payload.write(to: pendingExceptionURL, atomically: true, encoding: .utf8)
    }

    static func loadStoredReports() -> [CrashReport] {
        queue.sync {
            guard let raw = try? String(contentsOf: reportsURL, encoding: .utf8), !raw.isEmpty else {
                return []
            }
            return CrashReportFormatter.shared.decodeJson(raw: raw)
        }
    }

    static func saveReports(_ reports: [CrashReport]) {
        let trimmed = Array(reports.prefix(maxStoredReports))
        let encoded = CrashReportFormatter.shared.encodeJson(reports: trimmed)
        queue.sync {
            try? encoded.write(to: reportsURL, atomically: true, encoding: .utf8)
        }
    }

    static func consumePendingSignalReport(breadcrumbs: String) -> CrashReport? {
        guard let raw = try? String(contentsOf: pendingSignalURL, encoding: .utf8), !raw.isEmpty else {
            return nil
        }
        let attrs = try? FileManager.default.attributesOfItem(atPath: pendingSignalURL.path)
        let modifiedDate = (attrs?[.modificationDate] as? Date) ?? Date()
        try? FileManager.default.removeItem(at: pendingSignalURL)

        var signalName = "UNKNOWN"
        var appVersion = appVersionString()
        var osVersion = osVersionString()

        for line in raw.split(separator: "\n", omittingEmptySubsequences: true).map(String.init) {
            if line.hasPrefix("SIGNAL=") {
                signalName = String(line.dropFirst("SIGNAL=".count))
            } else if line.hasPrefix("APP=") {
                appVersion = String(line.dropFirst("APP=".count))
            } else if line.hasPrefix("OS=") {
                osVersion = String(line.dropFirst("OS=".count))
            }
        }

        let epochMillis = Int64(modifiedDate.timeIntervalSince1970 * 1000)
        let summary = signalName == "SIGTRAP"
            ? "进程触发 SIGTRAP（常见于 Swift 并发断言、fatalError 或强制解包失败）；完整系统调用栈将在 MetricKit 回调后补充。"
            : "进程因信号 \(signalName) 异常终止；完整系统调用栈将在 MetricKit 回调后补充。"

        return CrashReport.companion.sanitized(
            id: makeSafeReportId(prefix: "ios-sig", epochMillis: epochMillis),
            timestampEpochMillis: epochMillis,
            platform: "iOS",
            appVersion: appVersion,
            osVersion: osVersion,
            source: "signal",
            title: signalName,
            summary: summary,
            stackTrace: "signal=\(signalName) (captured via async-signal-safe marker; inspect breadcrumbs below or MetricKit diagnostic)",
            breadcrumbs: breadcrumbs,
            acknowledged: false
        )
    }

    static func consumePendingExceptionReport(breadcrumbs: String) -> CrashReport? {
        guard let raw = try? String(contentsOf: pendingExceptionURL, encoding: .utf8), !raw.isEmpty else {
            return nil
        }
        let attrs = try? FileManager.default.attributesOfItem(atPath: pendingExceptionURL.path)
        let modifiedDate = (attrs?[.modificationDate] as? Date) ?? Date()
        try? FileManager.default.removeItem(at: pendingExceptionURL)

        var title = "NSException"
        var appVersion = appVersionString()
        var osVersion = osVersionString()
        var stackLines: [String] = []
        var inStack = false

        for line in raw.split(separator: "\n", omittingEmptySubsequences: false).map(String.init) {
            if inStack {
                stackLines.append(line)
            } else if line == "STACK:" {
                inStack = true
            } else if line.hasPrefix("TITLE=") {
                title = String(line.dropFirst("TITLE=".count))
            } else if line.hasPrefix("APP=") {
                appVersion = String(line.dropFirst("APP=".count))
            } else if line.hasPrefix("OS=") {
                osVersion = String(line.dropFirst("OS=".count))
            }
        }

        let epochMillis = Int64(modifiedDate.timeIntervalSince1970 * 1000)
        return CrashReport.companion.sanitized(
            id: makeSafeReportId(prefix: "ios-exc", epochMillis: epochMillis),
            timestampEpochMillis: epochMillis,
            platform: "iOS",
            appVersion: appVersion,
            osVersion: osVersion,
            source: "nsexception",
            title: title,
            summary: "未捕获的 Objective-C 异常：\(title)",
            stackTrace: stackLines.joined(separator: "\n"),
            breadcrumbs: breadcrumbs,
            acknowledged: false
        )
    }
}

// MARK: - Non-isolated KMP BreadcrumbSink & MetricKit Subscriber

private final class DiskBreadcrumbSink: NSObject, BreadcrumbSink, @unchecked Sendable {
    func onEntry(line: String) {
        UjsCrashPersistence.appendBreadcrumb(line)
    }
}

private struct MetricKitCrashDraft: Sendable {
    let id: String
    let timestampEpochMillis: Int64
    let appVersion: String
    let osVersion: String
    let title: String
    let summary: String
    let stackTrace: String
}

private final class UjsMetricKitSubscriber: NSObject, MXMetricManagerSubscriber, @unchecked Sendable {
    func didReceive(_ payloads: [MXDiagnosticPayload]) {
        var drafts: [MetricKitCrashDraft] = []
        for payload in payloads {
            guard let crashes = payload.crashDiagnostics, !crashes.isEmpty else { continue }
            let timestampMillis = Int64(payload.timeStampEnd.timeIntervalSince1970 * 1000)
            for (index, crash) in crashes.enumerated() {
                let signalCode = crash.signal?.intValue
                let exceptionType = crash.exceptionType?.intValue
                let exceptionCode = crash.exceptionCode?.intValue
                let title = "MetricKit Crash (sig=\(signalCode.map(String.init) ?? "?") exc=\(exceptionType.map(String.init) ?? "?"))"
                let summary = "OS crash diagnostic (sig=\(signalCode.map(String.init) ?? "?"), exc=\(exceptionType.map(String.init) ?? "?"), code=\(exceptionCode.map(String.init) ?? "?"))"
                let treeString = String(data: crash.callStackTree.jsonRepresentation(), encoding: .utf8) ?? ""
                let draftId = makeSafeReportId(prefix: "ios-mk", epochMillis: timestampMillis, suffix: "i\(index)")
                drafts.append(
                    MetricKitCrashDraft(
                        id: draftId,
                        timestampEpochMillis: timestampMillis,
                        appVersion: crash.applicationVersion,
                        osVersion: crash.metaData.osVersion,
                        title: title,
                        summary: summary,
                        stackTrace: treeString
                    )
                )
            }
        }
        guard !drafts.isEmpty else { return }
        Task { @MainActor in
            UjsCrashReporter.shared.ingestMetricKitDrafts(drafts)
        }
    }
}

// MARK: - Observable Crash Reporter Coordinator

@MainActor
@Observable
final class UjsCrashReporter {
    static let shared = UjsCrashReporter()

    private(set) var reports: [CrashReport] = []
    private var installed = false
    private let breadcrumbSink = DiskBreadcrumbSink()
    private let metricKitSubscriber = UjsMetricKitSubscriber()

    var unacknowledgedCrash: CrashReport? {
        reports.first(where: { !$0.acknowledged })
    }

    private init() {}

    func install() {
        guard !installed else { return }
        installed = true

        let previousBreadcrumbs = UjsCrashPersistence.rotateBreadcrumbsForNewLaunch()
        var loaded = UjsCrashPersistence.loadStoredReports()
        var changed = false

        if let exceptionReport = UjsCrashPersistence.consumePendingExceptionReport(breadcrumbs: previousBreadcrumbs) {
            loaded.insert(exceptionReport, at: 0)
            changed = true
        }
        if let signalReport = UjsCrashPersistence.consumePendingSignalReport(breadcrumbs: previousBreadcrumbs) {
            loaded.insert(signalReport, at: 0)
            changed = true
        }

        if changed {
            loaded = Array(loaded.prefix(10))
            UjsCrashPersistence.saveReports(loaded)
        }
        reports = loaded

        // Avoid intercepting signals or exceptions during XCTest runs.
        let env = ProcessInfo.processInfo.environment
        if env["XCTestConfigurationFilePath"] == nil && env["UJSBOX_UI_TEST"] != "1" {
            UjsCrashPersistence.prepareSignalBuffers()
            ujsPreviousExceptionHandler = NSGetUncaughtExceptionHandler()
            NSSetUncaughtExceptionHandler(ujsHandleUncaughtException)
            for sig in ujsHandledSignals {
                Darwin.signal(sig, ujsHandleFatalSignal)
            }
            MXMetricManager.shared.add(metricKitSubscriber)
        }
    }

    func attachBreadcrumbSink(to store: DiagnosticLogStore) {
        store.setBreadcrumbSink(sink: breadcrumbSink)
    }

    nonisolated static func recordNativeBreadcrumb(tag: String, message: String) {
        let nowMillis = Int64(Date().timeIntervalSince1970 * 1000)
        UjsCrashPersistence.appendBreadcrumb("\(nowMillis) [INFO] \(tag) \(message)")
    }

    func acknowledge(_ report: CrashReport) {
        let updated = reports.map { item in
            guard item.id == report.id else { return item }
            return CrashReport.companion.sanitized(
                id: item.id,
                timestampEpochMillis: item.timestampEpochMillis,
                platform: item.platform,
                appVersion: item.appVersion,
                osVersion: item.osVersion,
                source: item.source,
                title: item.title,
                summary: item.summary,
                stackTrace: item.stackTrace,
                breadcrumbs: item.breadcrumbs,
                acknowledged: true
            )
        }
        reports = updated
        UjsCrashPersistence.saveReports(updated)
    }

    func clearAll() {
        reports = []
        UjsCrashPersistence.saveReports([])
    }

    func markdown(for report: CrashReport) -> String {
        CrashReportFormatter.shared.formatMarkdown(report: report)
    }

    func githubIssueURL(for report: CrashReport) -> URL? {
        let raw = CrashReportFormatter.shared.buildGitHubIssueUrl(report: report, repo: "tlwsy/ujs-box")
        return URL(string: raw)
    }

    fileprivate func ingestMetricKitDrafts(_ drafts: [MetricKitCrashDraft]) {
        let existingIds = Set(reports.map { CrashReportSanitizer.shared.sanitizeLine(line: $0.id) })
        let breadcrumbs = UjsCrashPersistence.readPreviousBreadcrumbs()
        var merged = reports
        var added = false
        for draft in drafts {
            let normalizedId = CrashReportSanitizer.shared.sanitizeLine(line: draft.id)
            guard !existingIds.contains(normalizedId) else { continue }
            let report = CrashReport.companion.sanitized(
                id: normalizedId,
                timestampEpochMillis: draft.timestampEpochMillis,
                platform: "iOS",
                appVersion: draft.appVersion,
                osVersion: draft.osVersion,
                source: "metrickit",
                title: draft.title,
                summary: draft.summary,
                stackTrace: draft.stackTrace,
                breadcrumbs: breadcrumbs,
                acknowledged: false
            )
            merged.insert(report, at: 0)
            added = true
        }
        if added {
            merged.sort { $0.timestampEpochMillis > $1.timestampEpochMillis }
            merged = Array(merged.prefix(10))
            reports = merged
            UjsCrashPersistence.saveReports(merged)
        }
    }
}
