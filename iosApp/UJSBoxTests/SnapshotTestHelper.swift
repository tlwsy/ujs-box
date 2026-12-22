import SwiftUI
import UIKit
import XCTest

@MainActor
enum SnapshotTestHelper {
    private static let defaultSize = CGSize(width: 390, height: 844)

    static var isRecording: Bool {
        ProcessInfo.processInfo.environment["UJSBOX_RECORD_SNAPSHOTS"] == "1"
    }

    static var snapshotsDirectory: URL {
        URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .appendingPathComponent("Snapshots", isDirectory: true)
    }

    static var artifactsDirectory: URL {
        if let configured = ProcessInfo.processInfo.environment["UJSBOX_SNAPSHOT_ARTIFACTS_DIR"],
           !configured.isEmpty {
            return URL(fileURLWithPath: configured, isDirectory: true)
        }
        return FileManager.default.temporaryDirectory
            .appendingPathComponent("ujsbox-ios-ui-snapshots", isDirectory: true)
    }

    private static func renderView<V: View>(_ view: V, size: CGSize) throws -> UIImage {
        // SwiftUI and system materials need a window attached to the XCTest host scene.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previous = scene.keyWindow
        let window = UIWindow(windowScene: scene)
        window.overrideUserInterfaceStyle = .light
        let parent = UIViewController()
        window.rootViewController = parent
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previous?.makeKey()
        }

        let wrapped = view
            .frame(width: size.width, height: size.height)
            .environment(\.locale, Locale(identifier: "zh_CN"))
            .environment(\.dynamicTypeSize, .large)
            .transaction { $0.disablesAnimations = true }
        let controller = UIHostingController(rootView: wrapped)
        controller.safeAreaRegions = []
        parent.addChild(controller)
        controller.view.frame = CGRect(origin: .zero, size: size)
        controller.view.backgroundColor = .systemBackground
        parent.view.addSubview(controller.view)
        controller.didMove(toParent: parent)
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(0.3))
        controller.view.layoutIfNeeded()

        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.opaque = true
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            XCTAssertTrue(controller.view.drawHierarchy(in: controller.view.bounds, afterScreenUpdates: true))
        }
        let pixels = try XCTUnwrap(image.cgImage.flatMap { rgba($0) })
        let ink = stride(from: 0, to: pixels.count, by: 4).filter { pixels[$0] < 245 }.count
        XCTAssertGreaterThan(ink, pixels.count / 4000, "Blank or nearly blank snapshot")
        return image
    }

    static func assertSnapshot<V: View>(
        _ view: V,
        named name: String,
        in testCase: XCTestCase,
        size: CGSize = defaultSize,
        maxChannelDelta: Int = 14,
        maxDiffRatio: Double = 0.002,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let actual: UIImage
        do {
            actual = try renderView(view, size: size)
        } catch {
            return XCTFail("Snapshot render failed: \(error)", file: file, line: line)
        }
        guard let actualData = actual.pngData() else {
            XCTFail("Failed to encode actual PNG for '\(name)'", file: file, line: line)
            return
        }

        if isRecording {
            do {
                for directory in [snapshotsDirectory, artifactsDirectory] {
                    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
                    try actualData.write(to: directory.appendingPathComponent("\(name).png"))
                }
            } catch {
                XCTFail("Snapshot recording failed: \(error)", file: file, line: line)
            }
            attach(image: actual, name: "\(name)-recorded", to: testCase)
            return
        }

        let baselineURL = snapshotsDirectory.appendingPathComponent("\(name).png")
        guard let expectedData = try? Data(contentsOf: baselineURL),
              let expected = UIImage(data: expectedData) else {
            saveFailureArtifacts(name: name, actual: actual, expected: nil, diff: nil)
            attach(image: actual, name: "\(name)-actual", to: testCase)
            XCTFail(
                "Missing iOS snapshot baseline at \(baselineURL.path). Re-run with UJSBOX_RECORD_SNAPSHOTS=1.",
                file: file,
                line: line
            )
            return
        }

        let comparison = compare(actual: actual, expected: expected, maxChannelDelta: maxChannelDelta)
        if !comparison.sameSize {
            saveFailureArtifacts(name: name, actual: actual, expected: expected, diff: nil)
            attach(image: actual, name: "\(name)-actual", to: testCase)
            attach(image: expected, name: "\(name)-expected", to: testCase)
            XCTFail(
                "Snapshot '\(name)' size mismatch: actual \(actual.size) vs expected \(expected.size).",
                file: file,
                line: line
            )
            return
        }

        if comparison.diffRatio > maxDiffRatio {
            saveFailureArtifacts(name: name, actual: actual, expected: expected, diff: comparison.diffImage)
            attach(image: actual, name: "\(name)-actual", to: testCase)
            attach(image: expected, name: "\(name)-expected", to: testCase)
            if let diffImage = comparison.diffImage {
                attach(image: diffImage, name: "\(name)-diff", to: testCase)
            }
            XCTFail(
                String(
                    format: "Snapshot '%@' differed by %.2f%% (limit %.2f%%).",
                    name,
                    comparison.diffRatio * 100,
                    maxDiffRatio * 100
                ),
                file: file,
                line: line
            )
        }
    }

    private struct Comparison {
        let sameSize: Bool
        let diffRatio: Double
        let diffImage: UIImage?
    }

    private static func rgba(_ image: CGImage) -> [UInt8]? {
        var pixels = [UInt8](repeating: 0, count: image.width * image.height * 4)
        let success = pixels.withUnsafeMutableBytes { bytes in
            guard let context = CGContext(
                data: bytes.baseAddress, width: image.width, height: image.height,
                bitsPerComponent: 8, bytesPerRow: image.width * 4,
                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
            return true
        }
        return success ? pixels : nil
    }

    private static func compare(actual: UIImage, expected: UIImage, maxChannelDelta: Int) -> Comparison {
        guard let cgA = actual.cgImage, let cgE = expected.cgImage else {
            return Comparison(sameSize: false, diffRatio: 1.0, diffImage: nil)
        }
        let width = cgA.width
        let height = cgA.height
        guard width == cgE.width, height == cgE.height else {
            return Comparison(sameSize: false, diffRatio: 1.0, diffImage: nil)
        }
        let bytesPerRow = width * 4
        let totalBytes = bytesPerRow * height
        guard let bufA = rgba(cgA), let bufE = rgba(cgE) else {
            return Comparison(sameSize: false, diffRatio: 1.0, diffImage: nil)
        }
        var bufDiff = [UInt8](repeating: 0, count: totalBytes)

        var mismatched = 0
        let totalPixels = max(width * height, 1)
        for p in 0..<totalPixels {
            let idx = p * 4
            let dr = abs(Int(bufA[idx]) - Int(bufE[idx]))
            let dg = abs(Int(bufA[idx + 1]) - Int(bufE[idx + 1]))
            let db = abs(Int(bufA[idx + 2]) - Int(bufE[idx + 2]))
            let da = abs(Int(bufA[idx + 3]) - Int(bufE[idx + 3]))
            if dr > maxChannelDelta || dg > maxChannelDelta || db > maxChannelDelta || da > maxChannelDelta {
                mismatched += 1
                bufDiff[idx] = 255
                bufDiff[idx + 1] = 45
                bufDiff[idx + 2] = 85
                bufDiff[idx + 3] = 255
            } else {
                bufDiff[idx] = bufA[idx] / 2
                bufDiff[idx + 1] = bufA[idx + 1] / 2
                bufDiff[idx + 2] = bufA[idx + 2] / 2
                bufDiff[idx + 3] = 255
            }
        }

        let ratio = Double(mismatched) / Double(totalPixels)
        var diffImage: UIImage? = nil
        if mismatched > 0 {
            diffImage = bufDiff.withUnsafeMutableBytes { bytes in
                let context = CGContext(
                    data: bytes.baseAddress, width: width, height: height,
                    bitsPerComponent: 8, bytesPerRow: bytesPerRow,
                    space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
                )
                return (context?.makeImage()).map { UIImage(cgImage: $0, scale: actual.scale, orientation: .up) }
            }
        }
        return Comparison(sameSize: true, diffRatio: ratio, diffImage: diffImage)
    }

    private static func saveFailureArtifacts(name: String, actual: UIImage, expected: UIImage?, diff: UIImage?) {
        try? FileManager.default.createDirectory(at: artifactsDirectory, withIntermediateDirectories: true)
        if let data = actual.pngData() {
            try? data.write(to: artifactsDirectory.appendingPathComponent("\(name).actual.png"))
        }
        if let expected, let data = expected.pngData() {
            try? data.write(to: artifactsDirectory.appendingPathComponent("\(name).expected.png"))
        }
        if let diff, let data = diff.pngData() {
            try? data.write(to: artifactsDirectory.appendingPathComponent("\(name).diff.png"))
        }
    }

    private static func attach(image: UIImage, name: String, to testCase: XCTestCase) {
        let attachment = XCTAttachment(image: image)
        attachment.name = name
        attachment.lifetime = .keepAlways
        testCase.add(attachment)
    }
}
