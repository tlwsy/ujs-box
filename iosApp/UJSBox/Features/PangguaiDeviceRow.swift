import SwiftUI
@preconcurrency import UJSBoxShared

extension LaundryDeviceSummary {
    var displayDetails: String {
        [categoryLabel, locationLabel].filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

struct PangguaiDeviceRow: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var confirmRemoval = false

    let device: LaundryDeviceSummary
    let signedIn: Bool
    let edit: () -> Void
    let setReminder: () -> Void

    private var actionLayout: AnyLayout {
        typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: UjsSpacing.xs))
            : AnyLayout(HStackLayout(spacing: UjsSpacing.sm))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Label(device.name, systemImage: deviceSymbol).font(.headline)
                    if !device.displayDetails.isEmpty {
                        Text(device.displayDetails).font(.caption).foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
                if device.isSaved { savedMenu }
            }
            if device.canFollow, let minutes = device.remainingMinutes {
                Text("预计剩余 \(minutes.intValue) 分钟").font(.title3.bold()).monospacedDigit()
            }
            actionLayout {
                Label(device.canFollow ? "使用中" : device.statusText, systemImage: statusSymbol)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(statusColor)
                    .monospacedDigit()
                if !device.isLocalOnly, device.lastUpdatedMillis > 0 {
                    if !typeSize.isAccessibilitySize { Spacer(minLength: 0) }
                    let date = Date(timeIntervalSince1970: Double(device.lastUpdatedMillis) / 1_000)
                    let time = date.formatted(date: Calendar.current.isDateInToday(date) ? .omitted : .numeric, time: .shortened)
                    Text("\(time) 更新")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                }
            }

            actionLayout {
                if device.isLocalOnly {
                    Button(action: edit) {
                        Text("命名与关联").frame(minHeight: UjsTouchTarget.minimum)
                    }
                } else if signedIn {
                    Button {
                        session.pangguaiViewModel.onEvent(event: PangguaiUiEventOpenCatalog(deviceId: device.deviceId))
                    } label: {
                        Text("模式与价格").frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("\(device.name)的模式与价格")
                }
                if !typeSize.isAccessibilitySize { Spacer(minLength: 0) }
                Button(action: setReminder) {
                    reminderLabel.frame(minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityHint(device.reminder == nil ? "设置排队或取衣提醒" : "替换或取消提醒")
            }
            .font(.subheadline)
        }
        .padding(.vertical, UjsSpacing.sm)
        .buttonStyle(.borderless)
        .confirmationDialog("移除「\(device.name)」？", isPresented: $confirmRemoval, titleVisibility: .visible) {
            Button("移除设备", role: .destructive) {
                session.pangguaiViewModel.onEvent(event: PangguaiUiEventRemoveSavedDevice(deviceId: device.deviceId))
            }
        } message: {
            Text("此设备的提醒也会取消。")
        }
    }

    private var savedMenu: some View {
        Menu {
            Button(device.isLocalOnly ? "命名与关联" : "重命名", systemImage: "pencil", action: edit)
            Button("移除设备", systemImage: "trash", role: .destructive) { confirmRemoval = true }
        } label: {
            Image(systemName: "ellipsis")
                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
        }
        .accessibilityLabel("管理已保存的\(device.name)")
    }

    @ViewBuilder
    private var reminderLabel: some View {
        if let timer = device.reminder {
            actionLayout {
                Label(timer.isPickup ? "取衣" : "排队", systemImage: "bell.fill")
                Text(timer.manual ? "手动" : "跟随设备").font(.caption).foregroundStyle(.secondary)
                Text(timer.countdownText).font(.title3.bold()).monospacedDigit()
            }
        } else {
            Label("设置提醒", systemImage: "bell.badge")
        }
    }

    private var deviceSymbol: String {
        if device.categoryLabel.contains("吹风机") { return "wind" }
        if device.categoryLabel.contains("烘干机") { return "dryer" }
        return "washer"
    }

    private var statusSymbol: String {
        if device.isLocalOnly { return "iphone" }
        if device.isStale || !device.statusKnown { return "questionmark.circle" }
        return device.available ? "checkmark.circle.fill" : "clock"
    }

    private var statusColor: Color {
        if device.isLocalOnly || device.isStale || !device.statusKnown { return .secondary }
        return device.available ? UjsSemanticColors.successTint : .primary
    }
}
