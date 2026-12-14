import SwiftUI
@preconcurrency import UJSBoxShared

struct PangguaiReminderEditor: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @State private var isPickup: Bool
    @State private var follow: Bool
    @State private var minutesText = ""
    @State private var starting = false
    @State private var permissionIssue: PangguaiNotifications.Issue?
    @FocusState private var editingMinutes: Bool

    let device: LaundryDeviceSummary

    init(device: LaundryDeviceSummary) {
        self.device = device
        _isPickup = State(initialValue: device.reminder?.isPickup ?? false)
        _follow = State(initialValue: device.canFollow && device.reminder?.manual != true)
    }

    private var minutes: Int32? {
        if follow && device.canFollow { return 0 }
        guard minutesText.allSatisfy(\.isNumber), let value = Int32(minutesText), (1...240).contains(value) else { return nil }
        return value
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(device.name).font(.headline)
                        Text(device.statusText).font(.subheadline).foregroundStyle(.secondary).monospacedDigit()
                    }
                    Picker("提醒类型", selection: $isPickup) {
                        Text("排队").tag(false)
                        Text("取衣").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .frame(minHeight: UjsTouchTarget.minimum)
                } footer: {
                    Text(isPickup ? "预计结束前 3 分钟提醒取衣，预计结束时再提醒一次。" : "预计结束前 3 分钟提醒排队，剩余时间不超过 3 分钟时立即提醒。")
                }

                Section {
                    if device.canFollow {
                        Toggle("跟随设备预计时间", isOn: $follow)
                    }
                    if !follow || !device.canFollow {
                        HStack(spacing: UjsSpacing.sm) {
                            Text("剩余时间")
                            TextField("1–240", text: $minutesText)
                                .focused($editingMinutes)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                                .monospacedDigit()
                                .accessibilityLabel("手动输入剩余分钟数")
                            Text("分钟").foregroundStyle(.secondary)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                } footer: {
                    if follow && device.canFollow {
                        Text("查看设备列表时会跟随状态更新，离开后按最近一次估时提醒。")
                    } else {
                        Text("手动输入 1 至 240 分钟。计时不会随设备状态改变。")
                            .foregroundStyle(!minutesText.isEmpty && minutes == nil ? UjsSemanticColors.dangerTint : Color.secondary)
                    }
                }

                if let permissionIssue {
                    Section {
                        PangguaiNotificationNotice(issue: permissionIssue) { starting = true }
                    }
                    .disabled(minutes == nil && permissionIssue != .denied)
                }
                if let timer = device.reminder {
                    Section {
                        Button("取消这台设备的提醒", role: .destructive) {
                            session.pangguaiViewModel.onEvent(event: PangguaiUiEventCancelReminder(deviceId: device.deviceId))
                            dismiss()
                        }
                    } header: {
                        Text(timer.isPickup ? "已设置取衣提醒" : "已设置排队提醒")
                    }
                }
            }
            .disabled(starting)
            .navigationTitle("设备提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button { starting = true } label: {
                        if starting { ProgressView() }
                        else { Text(device.reminder == nil ? "开启提醒" : "替换提醒") }
                    }
                    .disabled(starting || minutes == nil)
                }
            }
            .onChange(of: device.canFollow) { _, available in
                if !available { follow = false }
            }
            .task(id: scenePhase) {
                guard scenePhase == .active, permissionIssue == .denied else { return }
                if await PangguaiNotifications.isAuthorized(), !Task.isCancelled { permissionIssue = nil }
            }
            .task(id: starting) {
                guard starting else { return }
                guard let minutes else { starting = false; return }
                editingMinutes = false
                let issue = await PangguaiNotifications.requestPermission()
                guard !Task.isCancelled else { return }
                starting = false
                permissionIssue = issue
                guard issue == nil else { return }
                session.pangguaiViewModel.onEvent(event: PangguaiUiEventStartReminder(
                    deviceId: device.deviceId, isPickup: isPickup, minutes: minutes
                ))
                dismiss()
            }
        }
    }
}
