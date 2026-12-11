import AVFoundation
import PhotosUI
import SwiftUI
import UIKit
import Vision

struct UjsQrScannerSheetView: View {
    private enum CameraState {
        case checking
        case authorized
        case denied
        case unavailable
    }

    @Environment(\.dismiss) private var dismiss

    let title: String
    let hint: String
    let onScanned: (String) -> Void

    @State private var cameraState: CameraState = .checking
    @State private var pickedPhotoItem: PhotosPickerItem?
    @State private var statusNotice: String?
    @State private var hasDelivered = false

    var body: some View {
        NavigationStack {
            ZStack(alignment: .bottom) {
                switch cameraState {
                case .checking:
                    UjsLoadingSkeletonView(count: 2)
                case .authorized:
                    QrCameraPreviewRepresentable(
                        onScanned: { code in
                            deliverOnce(code)
                        },
                        onUnavailable: {
                            cameraState = .unavailable
                            statusNotice = "当前设备相机暂不可用，可点击右上角「相册识别」导入二维码图片。"
                        }
                    )
                    .ignoresSafeArea()
                case .denied, .unavailable:
                    fallbackCard
                }

                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    VStack(spacing: UjsSpacing.sm) {
                        if let statusNotice {
                            Text(statusNotice)
                                .font(.caption)
                                .foregroundStyle(.primary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(UjsSpacing.md)
                                .ujsGlassSurface(cornerRadius: UjsRadius.card)
                        }

                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(hint)
                                .font(.subheadline.weight(.medium))
                            Text("支持实时相机扫码，也支持从相册选择设备二维码图片。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(UjsSpacing.lg)
                        .ujsGlassSurface(cornerRadius: UjsRadius.card)
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        dismiss()
                    } label: {
                        Text("取消")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                ToolbarItem(placement: .primaryAction) {
                    PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                        Label("相册识别", systemImage: "photo.on.rectangle")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
        }
        .task {
            await resolveCameraAuthorization()
        }
        .onChange(of: pickedPhotoItem) { _, nextItem in
            guard let nextItem else { return }
            Task { @MainActor in
                statusNotice = "正在识别图片中的二维码..."
                guard let imageData = try? await nextItem.loadTransferable(type: Data.self) else {
                    statusNotice = "无法读取所选图片，请重新选择。"
                    pickedPhotoItem = nil
                    return
                }
                if let code = await Self.decodeBarcode(from: imageData) {
                    statusNotice = nil
                    deliverOnce(code)
                } else {
                    statusNotice = "未在所选图片中识别到有效二维码，请换一张清晰图片。"
                }
                pickedPhotoItem = nil
            }
        }
    }

    private var fallbackCard: some View {
        VStack(spacing: UjsSpacing.md) {
            Image(systemName: "qrcode.viewfinder")
                .font(.largeTitle)
                .foregroundStyle(.tint)

            Text(cameraState == .denied ? "需要相机权限以实时扫码" : "当前设备相机暂不可用")
                .font(.headline)

            Text(hint)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                Text("从相册选择二维码图片")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
        }
        .padding(UjsSpacing.xl)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .padding(UjsSpacing.lg)
        .frame(maxHeight: .infinity)
    }

    @MainActor
    private func resolveCameraAuthorization() async {
        guard AVCaptureDevice.default(for: .video) != nil else {
            cameraState = .unavailable
            return
        }
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        switch status {
        case .authorized:
            cameraState = .authorized
        case .notDetermined:
            let granted = await AVCaptureDevice.requestAccess(for: .video)
            cameraState = granted ? .authorized : .denied
        case .denied, .restricted:
            cameraState = .denied
        @unknown default:
            cameraState = .unavailable
        }
    }

    @MainActor
    private func deliverOnce(_ raw: String) {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !hasDelivered else { return }
        hasDelivered = true
        onScanned(trimmed)
        dismiss()
    }

    private static func decodeBarcode(from data: Data) async -> String? {
        await Task.detached(priority: .userInitiated) {
            let request = VNDetectBarcodesRequest()
            request.symbologies = [.qr, .dataMatrix, .code128, .code39]
            let handler = VNImageRequestHandler(data: data, options: [:])
            do {
                try handler.perform([request])
                return request.results?
                    .compactMap(\.payloadStringValue)
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .first { !$0.isEmpty }
            } catch {
                return nil
            }
        }.value
    }
}

private final class CaptureSessionController: NSObject, AVCaptureMetadataOutputObjectsDelegate, @unchecked Sendable {
    let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "com.ujsbox.qr.session")
    private var configured = false
    private var delivered = false
    weak var host: QrCameraPreviewViewController?

    func start() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if !self.configured {
                guard let device = AVCaptureDevice.default(for: .video),
                      let input = try? AVCaptureDeviceInput(device: device),
                      self.session.canAddInput(input) else {
                    let host = self.host
                    Task { @MainActor in host?.handleUnavailable() }
                    return
                }
                let output = AVCaptureMetadataOutput()
                guard self.session.canAddOutput(output) else {
                    let host = self.host
                    Task { @MainActor in host?.handleUnavailable() }
                    return
                }
                self.session.beginConfiguration()
                self.session.addInput(input)
                self.session.addOutput(output)
                output.setMetadataObjectsDelegate(self, queue: self.sessionQueue)
                let desired: [AVMetadataObject.ObjectType] = [.qr, .dataMatrix, .code128, .code39]
                output.metadataObjectTypes = desired.filter { output.availableMetadataObjectTypes.contains($0) }
                self.session.commitConfiguration()
                self.configured = true
            }
            if self.configured && !self.session.isRunning {
                self.session.startRunning()
            }
        }
    }

    func stop() {
        sessionQueue.async { [weak self] in
            guard let self, self.session.isRunning else { return }
            self.session.stopRunning()
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !delivered else { return }
        guard let raw = metadataObjects
            .compactMap({ $0 as? AVMetadataMachineReadableCodeObject })
            .first?.stringValue?
            .trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else {
            return
        }
        delivered = true
        session.stopRunning()
        let host = self.host
        Task { @MainActor in
            host?.handleScanned(raw)
        }
    }
}

private final class QrCameraPreviewViewController: UIViewController {
    private let controller = CaptureSessionController()
    private let onScanned: (String) -> Void
    private let onUnavailable: () -> Void
    private var previewLayer: AVCaptureVideoPreviewLayer?

    init(
        onScanned: @escaping (String) -> Void,
        onUnavailable: @escaping () -> Void
    ) {
        self.onScanned = onScanned
        self.onUnavailable = onUnavailable
        super.init(nibName: nil, bundle: nil)
        controller.host = self
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        let layer = AVCaptureVideoPreviewLayer(session: controller.session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer
        controller.start()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        controller.stop()
    }

    func handleScanned(_ raw: String) {
        onScanned(raw)
    }

    func handleUnavailable() {
        onUnavailable()
    }
}

private struct QrCameraPreviewRepresentable: UIViewControllerRepresentable {
    let onScanned: (String) -> Void
    let onUnavailable: () -> Void

    func makeUIViewController(context: Context) -> QrCameraPreviewViewController {
        QrCameraPreviewViewController(
            onScanned: onScanned,
            onUnavailable: onUnavailable
        )
    }

    func updateUIViewController(_ uiViewController: QrCameraPreviewViewController, context: Context) {}
}
