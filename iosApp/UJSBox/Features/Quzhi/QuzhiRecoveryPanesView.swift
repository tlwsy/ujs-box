import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct QuzhiReconcilingPaneView: View {
    let reconciling: WaterSessionUiStateReconcilingUnsettled
    let controls: Namespace.ID
    @Binding var vendorOrderInput: String
    let onOpenLogin: () -> Void
    let onRequestArchive: (String) -> Void
    let onBindVendorOrder: (String, String) -> Void
    let onSwitchBle: () -> Void
    let onReconcile: () -> Void
    let onHaptic: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: UjsSpacing.lg) {
                QuzhiChannelHeaderCard(
                    channel: reconciling.session.channel,
                    statusText: "结算核对中 · 订单 \(QuzhiFormatters.maskOrderId(reconciling.session.orderId))",
                    deviceId: reconciling.session.deviceId,
                    deviceName: reconciling.session.deviceName,
                    elapsedSeconds: reconciling.session.elapsedSeconds,
                    chargeFen: reconciling.session.chargeFen
                )

                let reason = reconciling.reason
                let errorText = reconciling.error.map(domainErrorMessage)
                let isChecking = reason == nil && errorText == nil

                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    Label(
                        reason?.message ?? "存在未确认结算的控水订单",
                        systemImage: "exclamationmark.triangle"
                    )
                    .font(.headline)
                    .foregroundStyle(UjsSemanticColors.dangerTint)

                    if isChecking {
                        HStack(spacing: UjsSpacing.sm) {
                            ProgressView()
                            Text("正在向趣智核对订单状态与消费账单…")
                                .font(.body)
                                .foregroundStyle(.secondary)
                        }
                    } else {
                        if let errorText, errorText != reason?.message {
                            Text(errorText)
                                .font(.subheadline)
                        }
                        if let nextStep = reason?.nextStep {
                            Text(nextStep)
                                .font(.body)
                                .foregroundStyle(.secondary)
                        }
                        if let error = reconciling.error, case .authExpired = onEnum(of: error) {
                            Button(action: onOpenLogin) {
                                Text("重新登录原趣智账号")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.warningTint.opacity(0.14),
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

                if reconciling.canArchive {
                    VStack(alignment: .leading, spacing: UjsSpacing.md) {
                        Label("已在趣智确认完成？", systemImage: "archivebox")
                            .font(.headline)

                        Text("本次用水已不在设备上运行。若您已在趣智官方小程序确认结束且无未结费用，可归档本地核对记录并恢复使用。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)

                        Button(role: .destructive) {
                            onHaptic()
                            onRequestArchive(reconciling.session.orderId)
                        } label: {
                            Text("我已在趣智确认完成，归档记录")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.lg)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
                }

                if reconciling.canBindOrder {
                    VStack(alignment: .leading, spacing: UjsSpacing.md) {
                        Label("输入趣智官方订单号核对", systemImage: "number.square")
                            .font(.headline)

                        Text("在趣智小程序「消费账单 → 查看账单」中找到本次记录的 7–32 位数字订单号，填入后可幂等绑定并核对结算。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)

                        SecureField("7–32 位数字订单号", text: $vendorOrderInput)
                            .keyboardType(.numberPad)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .monospacedDigit()
                            .privacySensitive()
                            .padding(UjsSpacing.md)
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .background(
                                UjsSemanticColors.surfaceTertiary,
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                            .onChange(of: vendorOrderInput) { _, next in
                                let filtered = String(next.filter(\.isNumber).prefix(32))
                                if filtered != next {
                                    vendorOrderInput = filtered
                                }
                            }

                        if !vendorOrderInput.isEmpty {
                            Text("已输入 \(vendorOrderInput.count) 位数字，提交或离开后自动清空")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }

                        Button {
                            let submitted = vendorOrderInput
                            vendorOrderInput = ""
                            onHaptic()
                            onBindVendorOrder(reconciling.session.orderId, submitted)
                        } label: {
                            Text("绑定订单号并核对")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .disabled(vendorOrderInput.count < 7 || vendorOrderInput.count > 32)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.lg)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
                }

                Button(action: onSwitchBle) {
                    Text("切换至 BLE 弱网兜底核对")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
            }
            .padding(UjsSpacing.lg)
            .padding(.bottom, UjsSpacing.xxxl)
        }
        .scrollDismissesKeyboard(.interactively)
        .ujsBottomBar {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                Button {
                    onHaptic()
                    onReconcile()
                } label: {
                    Text("立即核对未结算订单")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                }
                .ujsGlassButton(prominent: true, tint: UjsSemanticColors.warningTint)
                .ujsGlassEffectID("reconcile", in: controls)
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)
            }
        }
    }
}

struct QuzhiBlePermissionPaneView: View {
    @Environment(\.openURL) private var openURL
    let waterSession: WaterSessionSnapshot
    let reason: DomainError
    let controls: Namespace.ID
    let onSwitchBle: () -> Void
    let onReconcile: () -> Void
    let onHaptic: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: UjsSpacing.lg) {
                QuzhiChannelHeaderCard(
                    channel: waterSession.channel,
                    statusText: "弱网切换 BLE 兜底通道受阻",
                    deviceId: waterSession.deviceId,
                    elapsedSeconds: waterSession.elapsedSeconds,
                    chargeFen: waterSession.chargeFen
                )

                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    Label("弱网 BLE 兜底需要蓝牙与授权", systemImage: "antenna.radiowaves.left.and.right")
                        .font(.headline)
                        .foregroundStyle(UjsSemanticColors.warningTint)

                    Text(domainErrorMessage(reason))
                        .font(.body)
                        .foregroundStyle(.secondary)

                    if case .bluetoothPermissionDenied = onEnum(of: reason),
                       let settingsURL = URL(string: UIApplication.openSettingsURLString) {
                        Button {
                            openURL(settingsURL)
                        } label: {
                            Text("前往系统设置")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.warningTint.opacity(0.14),
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
            .padding(UjsSpacing.lg)
        }
        .ujsBottomBar {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                VStack(spacing: UjsSpacing.sm) {
                    Button {
                        onHaptic()
                        onSwitchBle()
                    } label: {
                        Text("开启/授权后继续核对订单")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                    }
                    .ujsGlassButton(prominent: true)
                    .ujsGlassEffectID("permissions", in: controls)

                    Button(action: onReconcile) {
                        Text("暂用 4G 云端核对")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)
                    .ujsGlassEffectID("cloud", in: controls)
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)
            }
        }
    }
}

struct QuzhiSettledPaneView: View {
    let waterSession: WaterSessionSnapshot
    let controls: Namespace.ID
    let onRecheckBill: () -> Void
    let onReuseDevice: (String) -> Void
    let onDismissSettled: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: UjsSpacing.lg) {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    HStack(alignment: .top, spacing: UjsSpacing.sm) {
                        Image(systemName: "checkmark.seal.fill")
                            .font(.title2)
                            .foregroundStyle(UjsSemanticColors.successTint)
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("已结算 · \(QuzhiFormatters.formatCharge(waterSession.chargeFen))（\(QuzhiPresentation.stopTriggerTitle(waterSession.stopTrigger))）")
                                .font(.headline)
                                .monospacedDigit()
                            Text(waterSession.chargeFen == 0 ? "已确认停水回执，本次费用 ¥0.00" : "已收到停水回执，结算完成")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    }

                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: UjsSpacing.xxxl) {
                            settledDuration
                            settledCharge
                        }
                        .fixedSize()
                        VStack(alignment: .leading, spacing: UjsSpacing.md) {
                            settledDuration
                            settledCharge
                        }
                    }

                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(waterSession.deviceName.isEmpty ? "设备 \(waterSession.deviceId)" : "\(waterSession.deviceName) · \(waterSession.deviceId)")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                        Text("订单号：\(QuzhiFormatters.maskOrderId(waterSession.orderId))")
                            .font(.footnote)
                            .monospacedDigit()
                            .privacySensitive()
                            .foregroundStyle(.secondary)
                    }
                    if waterSession.chargeFen == 0 {
                        Button(action: onRecheckBill) {
                            Text("再次核对账单")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.xl)
                .background(
                    UjsSemanticColors.successTint.opacity(0.14),
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
            .padding(UjsSpacing.lg)
        }
        .ujsBottomBar {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                VStack(spacing: UjsSpacing.sm) {
                    Button {
                        onReuseDevice(waterSession.deviceId)
                    } label: {
                        Text("再次使用当前设备")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                    }
                    .ujsGlassButton(prominent: true)
                    .ujsGlassEffectID("reuse", in: controls)

                    Button(action: onDismissSettled) {
                        Text("返回设备列表")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)
                    .ujsGlassEffectID("list", in: controls)
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)
            }
        }
    }

    private var settledDuration: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("使用时长")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatDuration(waterSession.elapsedSeconds))
                .font(.title.bold())
                .monospacedDigit()
        }
    }

    private var settledCharge: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("结算金额")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatCharge(waterSession.chargeFen))
                .font(.title.bold())
                .monospacedDigit()
        }
    }
}
