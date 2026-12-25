import SwiftUI
@preconcurrency import UJSBoxShared

struct QuzhiIdlePaneView: View {
    let devices: [WaterDeviceSummary]
    let accountState: QuzhiAccountState?
    let bleScanResults: [BleAdvertisement]
    @Binding var showManualTools: Bool
    @Binding var macInput: String
    let onOpenLogin: () -> Void
    let onRefreshAccount: () -> Void
    let onSignOut: () -> Void
    let onOpenQrScanner: () -> Void
    let onLookupDeviceByMac: (String) -> Void
    let onScanBleDevices: () -> Void
    let onRemoveSavedDevice: (String) -> Void
    let onRequestStartDevice: (String) -> Void
    let onHaptic: () -> Void

    var body: some View {
        ScrollView {
            LazyVStack(spacing: UjsSpacing.lg) {
                QuzhiAccountSummaryCard(
                    accountState: accountState,
                    onOpenLogin: onOpenLogin,
                    onRefreshAccount: onRefreshAccount,
                    onSignOut: onSignOut
                )

                ForEach(devices, id: \.deviceId) { device in
                    VStack(alignment: .leading, spacing: UjsSpacing.md) {
                        HStack {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text(device.name)
                                    .font(.headline)
                                Text(device.deviceId)
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button(role: .destructive) {
                                onRemoveSavedDevice(device.deviceId)
                            } label: {
                                Image(systemName: "trash")
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .accessibilityLabel("删除已保存设备")
                        }

                        Button {
                            onRequestStartDevice(device.deviceId)
                        } label: {
                            Text("开启出水")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                    }
                    .padding(UjsSpacing.lg)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
                }

                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    if devices.isEmpty {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("扫码开启饮水")
                                .font(.headline)
                            Text("对准饮水机机身二维码，绑定后即可一键出水。")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }

                        Button {
                            onHaptic()
                            onOpenQrScanner()
                        } label: {
                            Label("扫码绑定饮水机", systemImage: "qrcode.viewfinder")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                    } else {
                        Button {
                            onHaptic()
                            onOpenQrScanner()
                        } label: {
                            Label("扫码绑定饮水机", systemImage: "qrcode.viewfinder")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }

                    DisclosureGroup("其他绑定方式", isExpanded: $showManualTools) {
                        VStack(alignment: .leading, spacing: UjsSpacing.md) {
                            HStack(spacing: UjsSpacing.sm) {
                                TextField("设备 MAC（如 C0:12:34:56:78:9A）", text: $macInput)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                    .monospacedDigit()
                                    .padding(UjsSpacing.md)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                    .background(
                                        UjsSemanticColors.surfaceTertiary,
                                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                    )

                                Button {
                                    onHaptic()
                                    let trimmed = macInput.trimmingCharacters(in: .whitespacesAndNewlines)
                                    onLookupDeviceByMac(trimmed)
                                } label: {
                                    Text("绑定")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.borderedProminent)
                                .buttonBorderShape(.capsule)
                                .disabled(macInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                            }

                            Button {
                                onHaptic()
                                onScanBleDevices()
                            } label: {
                                Label("扫描附近蓝牙水控（弱网兜底）", systemImage: "antenna.radiowaves.left.and.right")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)

                            if !bleScanResults.isEmpty {
                                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                                    Text("已发现附近设备（KLCXKJ-Water）")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.tint)

                                    Text("注：iOS 蓝牙扫描返回系统设备 UUID，请优先扫码绑定或在机身确认 12 位 MAC。")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)

                                    ForEach(bleScanResults, id: \.identifier) { adv in
                                        HStack {
                                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                                Text(adv.name ?? "KLCXKJ-Water")
                                                    .font(.subheadline.weight(.medium))
                                                Text("\(adv.identifier) · \(adv.rssi) dBm")
                                                    .font(.caption)
                                                    .monospacedDigit()
                                                    .foregroundStyle(.secondary)
                                            }
                                            Spacer()
                                        }
                                        .padding(UjsSpacing.md)
                                        .background(
                                            UjsSemanticColors.surfaceTertiary,
                                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                        )
                                    }
                                }
                            }
                        }
                        .padding(.top, UjsSpacing.sm)
                    }
                }
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
            .padding(UjsSpacing.lg)
        }
    }
}
