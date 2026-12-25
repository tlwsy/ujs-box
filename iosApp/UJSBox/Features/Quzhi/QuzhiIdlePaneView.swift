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
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Label("4G 云端控水", systemImage: "cloud.fill")
                        .font(.title2.bold())
                    Text("正常联网无需蓝牙。弱网时可切换至蓝牙核对订单。")
                        .font(.subheadline).foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                QuzhiAccountSummaryCard(
                    accountState: accountState,
                    onOpenLogin: onOpenLogin,
                    onRefreshAccount: onRefreshAccount,
                    onSignOut: onSignOut
                )

                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    Button {
                        onHaptic()
                        onOpenQrScanner()
                    } label: {
                        Label("扫码绑定饮水机", systemImage: "qrcode.viewfinder")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                    }
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.capsule)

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

                if devices.isEmpty {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Label("暂无已保存饮水设备", systemImage: "drop")
                            .font(.headline)
                        Text("登录趣智账号后，扫描机身二维码绑定设备，再核对设备编号并开启出水。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.lg)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
                }

                ForEach(devices, id: \.deviceId) { device in
                    VStack(alignment: .leading, spacing: UjsSpacing.md) {
                        HStack {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text(device.name)
                                    .font(.headline)
                                Text("设备编号：\(device.deviceId)")
                                    .font(.subheadline)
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
                            Text("开启出水（4G 主通道）")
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
            }
            .padding(UjsSpacing.lg)
        }
    }
}
