import Foundation
import UIKit
@preconcurrency import UJSBoxShared

enum FeedbackAttachmentBridge {
    private static let maxAttachmentBytes = 295 * 1024
    private static let initialMaxDimension: CGFloat = 1600
    private static let minDimension: CGFloat = 480

    enum AttachmentError: LocalizedError {
        case invalidImage
        case exceedsBudget

        var errorDescription: String? {
            switch self {
            case .invalidImage: "所选文件不是有效图片"
            case .exceedsBudget: "图片压缩后仍超过 300 KB，请裁剪后重试"
            }
        }
    }

    /// Re-renders the picked image into JPEG Data to strip all EXIF/GPS metadata and stay within the 300 KiB D1 budget.
    /// Returns Sendable `Data` so background tasks never cross actor boundaries with Kotlin/Native objects.
    static func prepareScreenshotData(from rawData: Data) -> Result<(Data, String), Error> {
        guard let image = UIImage(data: rawData), image.size.width > 0, image.size.height > 0 else {
            return .failure(AttachmentError.invalidImage)
        }
        guard let encoded = compressWithinBudget(image) else {
            return .failure(AttachmentError.exceedsBudget)
        }
        return .success((encoded, "image/jpeg"))
    }

    static func prepareScreenshot(from rawData: Data) -> Result<(KotlinByteArray, String), Error> {
        prepareScreenshotData(from: rawData).map { (data, contentType) in
            (kotlinByteArray(from: data), contentType)
        }
    }

    static func data(from bytes: KotlinByteArray) -> Data {
        let count = Int(bytes.size)
        guard count > 0 else { return Data() }
        var result = Data(count: count)
        result.withUnsafeMutableBytes { rawBuffer in
            guard let ptr = rawBuffer.bindMemory(to: Int8.self).baseAddress else { return }
            for index in 0..<count {
                ptr[index] = bytes.get(index: Int32(index))
            }
        }
        return result
    }

    static func kotlinByteArray(from data: Data) -> KotlinByteArray {
        let array = KotlinByteArray(size: Int32(data.count))
        data.withUnsafeBytes { rawBuffer in
            guard let ptr = rawBuffer.bindMemory(to: Int8.self).baseAddress else { return }
            for index in 0..<data.count {
                array.set(index: Int32(index), value: ptr[index])
            }
        }
        return array
    }

    private static func compressWithinBudget(_ source: UIImage) -> Data? {
        var current = redrawStrippingMetadata(source, maxDimension: initialMaxDimension)
        while true {
            var quality: CGFloat = 0.82
            while quality >= 0.38 {
                if let data = current.jpegData(compressionQuality: quality), data.count <= maxAttachmentBytes {
                    return data
                }
                quality -= 0.10
            }
            let longest = max(current.size.width, current.size.height)
            if longest <= minDimension {
                if let data = current.jpegData(compressionQuality: 0.32), data.count <= maxAttachmentBytes {
                    return data
                }
                return nil
            }
            let nextTarget = max(minDimension, (longest * 0.72).rounded())
            current = redrawStrippingMetadata(current, maxDimension: nextTarget)
        }
    }

    private static func redrawStrippingMetadata(_ image: UIImage, maxDimension: CGFloat) -> UIImage {
        let width = image.size.width
        let height = image.size.height
        let longest = max(width, height)
        let scale = longest > maxDimension ? (maxDimension / longest) : 1.0
        let targetSize = CGSize(
            width: max(1, (width * scale).rounded()),
            height: max(1, (height * scale).rounded())
        )
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: targetSize, format: format)
        return renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: targetSize))
        }
    }
}
