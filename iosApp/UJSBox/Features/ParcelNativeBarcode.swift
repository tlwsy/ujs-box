import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

/// Stateless CoreImage optical barcode & QR code generator for Cainiao dynamic identity codes.
/// Never logs or persists identity code values or generated images.
@MainActor
enum ParcelBarcodeRenderer {
    private static let context = CIContext()

    static func makeCode128(from value: String) -> UIImage? {
        guard !value.isEmpty, let data = value.data(using: .ascii) else { return nil }
        let filter = CIFilter.code128BarcodeGenerator()
        filter.message = data
        filter.quietSpace = 8
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 4, y: 4))
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }

    static func makeQRCode(from value: String) -> UIImage? {
        guard !value.isEmpty, let data = value.data(using: .utf8) else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}

struct ParcelNativeIdentityCard: View {
    let phase: ParcelNativeIdentityPhase
    let message: String?
    let identity: NativeIdentityCodeState
    let onRefresh: () -> Void
    let onExpandBarcode: () -> Void
    let onOpenTaobaoAuth: () -> Void

    var body: some View {
        switch phase {
        case .loading where !identity.isRenderable:
            UjsLoadingSkeletonView(count: 2)
                .padding(UjsSpacing.lg)

        case .ready where identity.isRenderable:
            readyCard

        default:
            fallbackPrompt
        }
    }

    private var readyCard: some View {
        let total = Double(max(identity.refreshIntervalSeconds, 1))
        let current = min(max(Double(identity.remainingSeconds), 0), total)
        let barcodeImage = ParcelBarcodeRenderer.makeCode128(from: identity.codeValue)
        let qrImage = ParcelBarcodeRenderer.makeQRCode(from: identity.codeValue)

        return ScrollView {
            VStack(spacing: UjsSpacing.md) {
                HStack(spacing: UjsSpacing.sm) {
                    Text("淘宝动态身份码")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(UjsSemanticColors.successTint)
                        .padding(.horizontal, UjsSpacing.md)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(UjsSemanticColors.successTint.opacity(0.14), in: Capsule())

                    Spacer(minLength: 0)

                    Text("\(identity.remainingSeconds)s 后自动换码")
                        .font(.footnote.weight(.medium))
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }

                ProgressView(value: current, total: total)
                    .tint(.accentColor)

                // Optical high-speed scanners require pure white quiet-zone canvas and pure black bars.
                VStack(spacing: UjsSpacing.md) {
                    if let barcodeImage {
                        Button(action: onExpandBarcode) {
                            Image(uiImage: barcodeImage)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(maxWidth: .infinity, minHeight: UjsSpacing.xxxl * 3)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("横屏放大动态身份码条形码")
                    } else {
                        Text("正在生成条形码…")
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.scanSurfaceInk)
                            .frame(maxWidth: .infinity, minHeight: UjsSpacing.xxxl * 3)
                    }

                    Text("点击条形码可横屏放大 · 适配驿站高拍仪扫码出库")
                        .font(.caption)
                        .foregroundStyle(UjsSemanticColors.scanSurfaceInk.opacity(0.72))
                        .multilineTextAlignment(.center)

                    Divider()

                    if let qrImage {
                        Image(uiImage: qrImage)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: UjsSpacing.xxxl * 5 + UjsSpacing.md, height: UjsSpacing.xxxl * 5 + UjsSpacing.md)
                            .accessibilityLabel("菜鸟驿站动态二维码")
                    }
                }
                .padding(UjsSpacing.lg)
                .frame(maxWidth: .infinity)
                .background(
                    UjsSemanticColors.scanSurfaceBackground,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.sm) {
                        Button(action: onExpandBarcode) {
                            Label("横屏放大条码", systemImage: "barcode.viewfinder")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)

                        Button(action: onRefresh) {
                            Label("立即换码", systemImage: "arrow.clockwise")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                    }
                }
            }
            .padding(UjsSpacing.lg)
        }
    }

    private var fallbackPrompt: some View {
        let title: String
        let description: String
        let primaryLabel: String
        let opensAuth = phase == .loginRequired || phase == .riskControlFallback
        switch phase {
        case .expired:
            title = "动态身份码已过期"
            description = message ?? "为避免扫出失效码，已自动隐藏旧码。请点击下方刷新重新获取。"
            primaryLabel = "重新获取身份码"
        case .loginRequired:
            title = "登录淘宝获取动态身份码"
            description = message ?? "登录后将自动关闭登录页，在应用内纯原生展示淘宝动态身份码并自动同步待取包裹。"
            primaryLabel = "前往淘宝授权登录"
        case .riskControlFallback:
            title = "需要完成淘宝安全验证"
            description = message ?? "请完成一次官方安全验证，完成后将自动关闭验证页并恢复原生身份码。"
            primaryLabel = "前往安全验证"
        default:
            title = "动态身份码加载失败"
            description = message ?? "网络或官方接口暂时异常，请重试获取；若持续失败可尝试重新授权登录。"
            primaryLabel = "重新获取身份码"
        }

        return VStack(spacing: UjsSpacing.md) {
            UjsEmptyStateView(
                systemImage: "qrcode.viewfinder",
                title: title,
                description: description,
                actionTitle: primaryLabel,
                action: opensAuth ? onOpenTaobaoAuth : onRefresh
            )
            if phase == .errorFallback {
                Button(action: onOpenTaobaoAuth) {
                    Text("重新授权淘宝登录")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

struct ParcelFullscreenBarcodeSheet: View {
    @Environment(\.scenePhase) private var scenePhase
    let identity: NativeIdentityCodeState
    let onDismiss: () -> Void

    var body: some View {
        ZStack {
            UjsSemanticColors.scanSurfaceBackground
                .ignoresSafeArea()

            if identity.isRenderable, let barcodeImage = ParcelBarcodeRenderer.makeCode128(from: identity.codeValue) {
                GeometryReader { proxy in
                    let barWidth = max(proxy.size.height * 0.72, UjsSpacing.xxxl * 6)
                    let barHeight = min(proxy.size.width * 0.42, UjsSpacing.xxxl * 5)
                    Image(uiImage: barcodeImage)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .frame(width: barWidth, height: barHeight)
                        .rotationEffect(.degrees(90))
                        .position(x: proxy.size.width / 2, y: proxy.size.height / 2)
                }
                .contentShape(Rectangle())
                .onTapGesture(perform: onDismiss)
            }

            VStack {
                HStack {
                    Text("\(identity.remainingSeconds)s 后换码 · 点击空白退出")
                        .font(.footnote.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(.primary)
                        .padding(.horizontal, UjsSpacing.md)
                        .padding(.vertical, UjsSpacing.sm)
                        .background(UjsSemanticColors.surfaceSecondary, in: Capsule())

                    Spacer(minLength: 0)

                    Button(action: onDismiss) {
                        Image(systemName: "xmark")
                            .foregroundStyle(UjsSemanticColors.scanSurfaceInk)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("关闭横屏条形码")
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.top, UjsSpacing.lg)

                Spacer()
            }

            if scenePhase != .active || !identity.isRenderable {
                VStack(spacing: UjsSpacing.sm) {
                    Image(systemName: "lock.shield")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text("已隐藏动态身份码")
                        .font(.headline)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(.ultraThinMaterial)
            }
        }
        .privacySensitive()
        .onChange(of: identity.isRenderable) { _, renderable in
            if !renderable {
                onDismiss()
            }
        }
    }
}
