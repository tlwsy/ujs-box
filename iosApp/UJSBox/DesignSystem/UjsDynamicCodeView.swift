import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

/// Reusable dynamic code presentation state shared by campus payment codes and pickup identity codes.
/// Sensitive code payloads are redacted from descriptions and never persisted to disk.
enum UjsDynamicCodeDisplayState: CustomStringConvertible {
    case hidden
    case loading(message: String)
    case ready(codeValue: String, subtitle: String?, remainingSeconds: Int, totalSeconds: Int)
    case expired(reason: String)
    case error(DomainError)

    var description: String {
        switch self {
        case .hidden: "UjsDynamicCodeDisplayState.hidden"
        case .loading: "UjsDynamicCodeDisplayState.loading"
        case .ready: "UjsDynamicCodeDisplayState.ready([REDACTED])"
        case .expired: "UjsDynamicCodeDisplayState.expired"
        case .error: "UjsDynamicCodeDisplayState.error"
        }
    }
}

private enum DynamicCodeZoomMode {
    case none, barcode, qr
}

/// Shared full-screen presentation for short-lived dynamic barcodes and QR codes.
/// Handles screen brightness boost + restoration, App Switcher privacy masking, generation-bound rendering,
/// and zero persistence. Foreground/background state syncing belongs on the persistent parent view or root scope.
struct UjsDynamicCodeSheet<HeaderContent: View>: View {
    @Environment(\.scenePhase) private var scenePhase

    let title: String
    let state: UjsDynamicCodeDisplayState
    let securityHint: String
    let onRefresh: () -> Void
    let onDismiss: () -> Void
    @ViewBuilder let headerContent: () -> HeaderContent

    @State private var renderGeneration: UInt64 = 0
    @State private var barcodeImage: UIImage?
    @State private var qrImage: UIImage?
    @State private var zoomMode: DynamicCodeZoomMode = .none
    @State private var savedBrightness: CGFloat?
    @State private var feedbackTrigger = 0

    private var isForeground: Bool { scenePhase == .active }

    private var activeCodeValue: String? {
        guard isForeground,
              case .ready(let codeValue, _, let remaining, _) = state,
              remaining > 0,
              !codeValue.isEmpty else {
            return nil
        }
        return codeValue
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: UjsSpacing.lg) {
                    headerContent()

                    if !isForeground {
                        privacyCoverCard
                    } else {
                        stateBody
                    }

                    Label(securityHint, systemImage: "lock")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(UjsSpacing.md)
                        .background(
                            UjsSemanticColors.surfaceSecondary,
                            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                        )
                }
                .padding(UjsSpacing.lg)
            }
            .background(UjsSemanticColors.surfaceGrouped)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        onDismiss()
                    } label: {
                        Text("关闭")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        feedbackTrigger += 1
                        onRefresh()
                    } label: {
                        Label("刷新", systemImage: "arrow.clockwise")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(!isForeground || isLoading)
                }
            }
        }
        .onAppear {
            if isForeground {
                boostBrightness()
            }
        }
        .onDisappear {
            invalidateRenderedImages()
            restoreBrightness()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                boostBrightness()
            } else {
                zoomMode = .none
                invalidateRenderedImages()
                restoreBrightness()
            }
        }
        .task(id: activeCodeValue) {
            renderGeneration &+= 1
            let targetGeneration = renderGeneration
            barcodeImage = nil
            qrImage = nil
            guard let payload = activeCodeValue, isForeground else {
                zoomMode = .none
                return
            }
            let rendered = await Task.detached(priority: .userInitiated) {
                (
                    DynamicCodeRenderer.renderCode128(payload),
                    DynamicCodeRenderer.renderQRCode(payload)
                )
            }.value
            guard !Task.isCancelled,
                  isForeground,
                  renderGeneration == targetGeneration,
                  activeCodeValue == payload else {
                return
            }
            barcodeImage = rendered.0
            qrImage = rendered.1
        }
        .sensoryFeedback(.impact(weight: .light), trigger: feedbackTrigger)
    }

    private var isLoading: Bool {
        if case .loading = state { return true }
        return false
    }

    @ViewBuilder
    private var stateBody: some View {
        switch state {
        case .hidden, .loading:
            let message: String = if case .loading(let text) = state { text } else { "正在获取动态码…" }
            VStack(spacing: UjsSpacing.md) {
                UjsLoadingSkeletonView(count: 2)
                Text(message)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .padding(UjsSpacing.lg)
            .frame(maxWidth: .infinity)
            .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

        case .expired(let reason):
            UjsEmptyStateView(
                systemImage: "arrow.clockwise",
                title: "动态码已失效",
                description: reason.isEmpty ? "当前动态码已过期，为保障安全已清除旧码，请重新获取。" : reason,
                actionTitle: "重新获取"
            ) {
                feedbackTrigger += 1
                onRefresh()
            }

        case .error(let err):
            UjsErrorStateView(error: err, retryLabel: "重新获取") {
                feedbackTrigger += 1
                onRefresh()
            }

        case .ready(_, let subtitle, let remaining, let total):
            if activeCodeValue == nil {
                UjsEmptyStateView(
                    systemImage: "arrow.clockwise",
                    title: "动态码已失效",
                    description: "正在获取新的动态码。",
                    actionTitle: "立即刷新"
                ) {
                    feedbackTrigger += 1
                    onRefresh()
                }
            } else {
                readyCodeCard(subtitle: subtitle, remainingSeconds: remaining, totalSeconds: total)
            }
        }
    }

    private var privacyCoverCard: some View {
        VStack(spacing: UjsSpacing.md) {
            Image(systemName: "lock.fill")
                .font(.largeTitle)
                .foregroundStyle(.tint)
            Text("已隐藏动态码")
                .font(.headline)
            Text("返回前台后将自动重新获取有效动态码。")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(UjsSpacing.xxxl)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private func readyCodeCard(subtitle: String?, remainingSeconds: Int, totalSeconds: Int) -> some View {
        let clampedTotal = max(1, totalSeconds)
        let progress = min(max(Double(remainingSeconds) / Double(clampedTotal), 0), 1)
        return VStack(spacing: UjsSpacing.lg) {
            if let subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .font(.headline)
            }

            VStack(spacing: UjsSpacing.lg) {
                if zoomMode != .qr {
                    Button {
                        zoomMode = zoomMode == .barcode ? .none : .barcode
                    } label: {
                        Group {
                            if let barcodeImage {
                                Image(uiImage: barcodeImage)
                                    .interpolation(.none)
                                    .resizable()
                                    .scaledToFit()
                            } else {
                                ProgressView()
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .frame(height: zoomMode == .barcode ? UjsSpacing.xxxl * 4 : UjsSpacing.xxxl * 3)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("动态条形码")
                    .accessibilityHint("轻触放大或还原")
                }

                if zoomMode != .barcode {
                    Button {
                        zoomMode = zoomMode == .qr ? .none : .qr
                    } label: {
                        Group {
                            if let qrImage {
                                Image(uiImage: qrImage)
                                    .interpolation(.none)
                                    .resizable()
                                    .scaledToFit()
                            } else {
                                ProgressView()
                            }
                        }
                        .frame(maxWidth: zoomMode == .qr ? .infinity : UjsSpacing.xxxl * 7)
                        .aspectRatio(1, contentMode: .fit)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("动态二维码")
                    .accessibilityHint("轻触放大或还原")
                }

                Text(zoomMode == .none ? "轻触条形码或二维码可放大展示" : "再次轻触恢复双码展示")
                    .font(.caption)
                    .foregroundStyle(UjsSemanticColors.scanCodeForeground)
            }
            .padding(UjsSpacing.lg)
            .frame(maxWidth: .infinity)
            .background(
                UjsSemanticColors.scanCodeBackground,
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
            .privacySensitive()

            VStack(spacing: UjsSpacing.sm) {
                HStack {
                    Text("有效倒计时")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Text("\(remainingSeconds) 秒后自动刷新")
                        .font(.subheadline.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(.tint)
                }
                ProgressView(value: progress)
            }

            Button {
                feedbackTrigger += 1
                onRefresh()
            } label: {
                Label("手动刷新动态码", systemImage: "arrow.clockwise")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
        }
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private func invalidateRenderedImages() {
        renderGeneration &+= 1
        barcodeImage = nil
        qrImage = nil
    }

    private func boostBrightness() {
        guard let screen = currentScreen() else { return }
        if savedBrightness == nil {
            savedBrightness = screen.brightness
        }
        if screen.brightness < 0.92 {
            screen.brightness = 0.92
        }
    }

    private func restoreBrightness() {
        guard let previous = savedBrightness, let screen = currentScreen() else { return }
        screen.brightness = previous
        savedBrightness = nil
    }

    private func currentScreen() -> UIScreen? {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }?.screen
            ?? UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .first?.screen
    }
}

private enum DynamicCodeRenderer {
    static func renderCode128(_ payload: String) -> UIImage? {
        guard let data = payload.data(using: .ascii) else { return nil }
        let filter = CIFilter.code128BarcodeGenerator()
        filter.message = data
        filter.quietSpace = 12
        return makeUIImage(from: filter.outputImage, scaleX: 3, scaleY: 3)
    }

    static func renderQRCode(_ payload: String) -> UIImage? {
        guard let data = payload.data(using: .utf8) else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        return makeUIImage(from: filter.outputImage, scaleX: 10, scaleY: 10)
    }

    private static func makeUIImage(from ciImage: CIImage?, scaleX: CGFloat, scaleY: CGFloat) -> UIImage? {
        guard let ciImage else { return nil }
        let scaled = ciImage.transformed(by: CGAffineTransform(scaleX: scaleX, y: scaleY))
        let context = CIContext()
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}
