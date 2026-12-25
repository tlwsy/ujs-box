import SwiftUI
@preconcurrency import UJSBoxShared

struct PangguaiDeviceEditor: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var targetID: String?
    @State private var confirmLink = false

    let device: LaundryDeviceSummary
    let devices: [LaundryDeviceSummary]

    init(device: LaundryDeviceSummary, devices: [LaundryDeviceSummary]) {
        self.device = device
        self.devices = devices
        _name = State(initialValue: device.name)
    }

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var validName: Bool {
        (1...32).contains(trimmedName.utf16.count) && trimmedName.rangeOfCharacter(from: .controlCharacters) == nil
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("设备名称", text: $name)
                        .autocorrectionDisabled()
                        .submitLabel(.done)
                    Button("保存名称") {
                        session.pangguaiViewModel.onEvent(event: PangguaiUiEventRenameDevice(
                            deviceId: device.deviceId, name: trimmedName
                        ))
                        dismiss()
                    }
                    .disabled(!validName || trimmedName == device.name)
                } footer: {
                    Text("设备名称限 1 至 32 个字符。")
                        .foregroundStyle(validName ? Color.secondary : UjsSemanticColors.dangerTint)
                }
                if device.isLocalOnly { linkSection }
            }
            .navigationTitle(device.isLocalOnly ? "命名与关联" : "重命名设备")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
            }
        }
    }

    private var linkSection: some View {
        let targets = devices.filter { !$0.isLocalOnly && $0.deviceId != device.deviceId }
        return Section {
            if targets.isEmpty {
                Text("列表里还没有在线设备。你仍可以使用手动计时。")
                    .foregroundStyle(.secondary)
            }
            ForEach(targets, id: \.deviceId) { target in
                Button {
                    targetID = target.deviceId
                    confirmLink = true
                } label: {
                    HStack(spacing: UjsSpacing.sm) {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(target.name).foregroundStyle(.primary)
                            if !target.displayDetails.isEmpty {
                                Text(target.displayDetails).font(.caption).foregroundStyle(.secondary)
                            }
                            Text(target.statusText).font(.footnote).monospacedDigit().foregroundStyle(.secondary)
                        }
                        Spacer()
                        Image(systemName: "link").accessibilityHidden(true)
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityHint("核对后确认关联")
            }
        } header: {
            Text("关联列表中的在线设备")
        } footer: {
            Text("只有确认是同一台设备时才关联。关联后将使用在线设备的名称和状态。")
        }
        .alert("确认是同一台设备？", isPresented: $confirmLink, presenting: targets.first { $0.deviceId == targetID }) { target in
            Button("确认关联") {
                session.pangguaiViewModel.onEvent(event: PangguaiUiEventLinkDevice(
                    deviceId: device.deviceId, targetId: target.deviceId
                ))
                dismiss()
            }
            Button("取消", role: .cancel) { }
        } message: { target in
            Text("将本机的「\(device.name)」关联至「\(target.name)」。请先核对设备名称和位置。\n\(target.displayDetails)")
        }
    }
}
