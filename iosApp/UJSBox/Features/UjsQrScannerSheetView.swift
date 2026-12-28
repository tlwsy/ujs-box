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
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    let title: String
    let hint: String
    let onScanned: (String) -> Void

    @State private var cameraState: CameraState = .checking
    @State private var pickedPhotoItem: PhotosPickerItem?
    @State private var statusNotice: String?
    @State private var hasDelivered = false
    @State private var isDismissed = false
    @State private var hasTorch = false
    @State private var torchEnabled = false
    @State private var galleryDecodeTask: Task<Void, Never>?
    @Namespace private var controlsNamespace

    init(
        title: String,
        hint: String = "",
        onScanned: @escaping (String) -> Void
    ) {
        self.title = title
        self.hint = hint
        self.onScanned = onScanned
    }

    var body: some View {
        NavigationStack {
            ZStack(alignment: .bottom) {
                switch cameraState {
                case .checking:
                    UjsLoadingSkeletonView(count: 2)
                case .authorized:
                    ZStack {
                        QrCameraPreviewRepresentable(
                            torchEnabled: torchEnabled,
                            onTorchAvailabilityChanged: { available in
                                hasTorch = available
                                if !available { torchEnabled = false }
                            },
                            onScanned: { code in
                                deliverOnce(code)
                            },
                            onUnavailable: {
                                cameraState = .unavailable
                                hasTorch = false
                                torchEnabled = false
                            }
                        )
                        .ignoresSafeArea()

                        RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            .strokeBorder(UjsSemanticColors.scanSurfaceBackground.opacity(0.85), lineWidth: 2)
                            .frame(width: UjsTouchTarget.minimum * 5, height: UjsTouchTarget.minimum * 5)
                            .allowsHitTesting(false)
                    }
                case .denied, .unavailable:
                    fallbackCard
                }

                VStack(spacing: UjsSpacing.md) {
                    if let statusNotice {
                        Text(statusNotice)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.vertical, UjsSpacing.sm)
                            .ujsGlassSurface()
                    }

                    if !hint.isEmpty {
                        Text(hint)
                            .font(.subheadline.weight(.medium))
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.lg)
                            .ujsGlassSurface(cornerRadius: UjsRadius.card)
                    }

                    if cameraState == .authorized {
                        UjsGlassContainer(spacing: UjsSpacing.xl) {
                            HStack(spacing: UjsSpacing.xl) {
                                if hasTorch {
                                    Button {
                                        torchEnabled.toggle()
                                    } label: {
                                        Image(systemName: torchEnabled ? "flashlight.on.fill" : "flashlight.off.fill")
                                            .font(.title3)
                                            .frame(width: UjsTouchTarget.waterPrimary, height: UjsTouchTarget.waterPrimary)
                                    }
                                    .buttonStyle(.plain)
                                    .foregroundStyle(torchEnabled ? Color.accentColor : Color.primary)
                                    .ujsGlassSurface(interactive: true)
                                    .ujsGlassEffectID("scanner-torch", in: controlsNamespace)
                                    .accessibilityLabel(torchEnabled ? "关闭手电筒" : "开启手电筒")
                                }

                                PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                                    Image(systemName: "photo.on.rectangle")
                                        .font(.title3)
                                        .frame(width: UjsTouchTarget.waterPrimary, height: UjsTouchTarget.waterPrimary)
                                }
                                .buttonStyle(.plain)
                                .foregroundStyle(.primary)
                                .ujsGlassSurface(interactive: true)
                                .ujsGlassEffectID("scanner-album", in: controlsNamespace)
                                .accessibilityLabel("相册识别")
                            }
                        }
                    }
                }
                .padding(UjsSpacing.xl)
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        isDismissed = true
                        galleryDecodeTask?.cancel()
                        dismiss()
                    } label: {
                        Text("取消")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
        }
        .onDisappear {
            isDismissed = true
            galleryDecodeTask?.cancel()
            galleryDecodeTask = nil
        }
        .task {
            await resolveCameraAuthorization()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active && cameraState == .denied {
                Task { await resolveCameraAuthorization() }
            }
        }
        .onChange(of: pickedPhotoItem) { _, nextItem in
            guard let nextItem else { return }
            galleryDecodeTask?.cancel()
            galleryDecodeTask = Task { @MainActor in
                statusNotice = "识别中…"
                guard let imageData = try? await nextItem.loadTransferable(type: Data.self) else {
                    if !Task.isCancelled && !isDismissed {
                        statusNotice = "无法读取图片"
                        pickedPhotoItem = nil
                    }
                    return
                }
                guard !Task.isCancelled, !isDismissed else { return }
                if let code = await Self.decodeBarcode(from: imageData) {
                    guard !Task.isCancelled, !isDismissed else { return }
                    statusNotice = nil
                    deliverOnce(code)
                } else if !Task.isCancelled && !isDismissed {
                    statusNotice = "未识别到二维码"
                }
                if !Task.isCancelled && !isDismissed {
                    pickedPhotoItem = nil
                }
            }
        }
    }

    private var fallbackCard: some View {
        VStack(spacing: UjsSpacing.md) {
            Image(systemName: "qrcode.viewfinder")
                .font(.largeTitle)
                .foregroundStyle(.tint)

            Text(cameraState == .denied ? "需要相机权限" : "相机不可用")
                .font(.headline)

            PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                Text("从相册选择")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)

            if cameraState == .denied, let settingsURL = URL(string: UIApplication.openSettingsURLString) {
                Button {
                    openURL(settingsURL)
                } label: {
                    Text("前往系统设置")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
            }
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
        guard !isDismissed, !trimmed.isEmpty, !hasDelivered else { return }
        hasDelivered = true
        torchEnabled = false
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
    private var captureDevice: AVCaptureDevice?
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
                self.captureDevice = device
                self.configured = true
                let torchAvailable = device.hasTorch
                let host = self.host
                Task { @MainActor in host?.handleTorchAvailability(torchAvailable) }
            }
            if self.configured && !self.session.isRunning {
                self.session.startRunning()
            }
        }
    }

    private func applyTorch(_ enabled: Bool, on device: AVCaptureDevice?) {
        guard let device, device.hasTorch else { return }
        let target: AVCaptureDevice.TorchMode = enabled ? .on : .off
        guard device.torchMode != target else { return }
        do {
            try device.lockForConfiguration()
            defer { device.unlockForConfiguration() }
            device.torchMode = target
        } catch {
            // Never mutate torchMode or unlock when lockForConfiguration fails.
        }
    }

    func setTorch(_ enabled: Bool) {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.applyTorch(enabled, on: self.captureDevice)
        }
    }

    func stop() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.delivered = true
            self.applyTorch(false, on: self.captureDevice)
            if self.session.isRunning {
                self.session.stopRunning()
            }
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
        applyTorch(false, on: captureDevice)
        session.stopRunning()
        let host = self.host
        Task { @MainActor in
            host?.handleScanned(raw)
        }
    }
}

private final class QrCameraPreviewViewController: UIViewController {
    private let controller = CaptureSessionController()
    private let onTorchAvailabilityChanged: (Bool) -> Void
    private let onScanned: (String) -> Void
    private let onUnavailable: () -> Void
    private var previewLayer: AVCaptureVideoPreviewLayer?

    init(
        onTorchAvailabilityChanged: @escaping (Bool) -> Void,
        onScanned: @escaping (String) -> Void,
        onUnavailable: @escaping () -> Void
    ) {
        self.onTorchAvailabilityChanged = onTorchAvailabilityChanged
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

    func setTorch(_ enabled: Bool) {
        controller.setTorch(enabled)
    }

    func handleTorchAvailability(_ available: Bool) {
        onTorchAvailabilityChanged(available)
    }

    func handleScanned(_ raw: String) {
        onScanned(raw)
    }

    func handleUnavailable() {
        onUnavailable()
    }
}

private struct QrCameraPreviewRepresentable: UIViewControllerRepresentable {
    let torchEnabled: Bool
    let onTorchAvailabilityChanged: (Bool) -> Void
    let onScanned: (String) -> Void
    let onUnavailable: () -> Void

    func makeUIViewController(context: Context) -> QrCameraPreviewViewController {
        QrCameraPreviewViewController(
            onTorchAvailabilityChanged: onTorchAvailabilityChanged,
            onScanned: onScanned,
            onUnavailable: onUnavailable
        )
    }

    func updateUIViewController(_ uiViewController: QrCameraPreviewViewController, context: Context) {
        uiViewController.setTorch(torchEnabled)
    }
}
