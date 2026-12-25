import SwiftUI
@preconcurrency import UJSBoxShared

/// Native SwiftUI dashboard editor supporting drag-to-reorder via system `.onMove`,
/// shortcut management (merged with pinned services), card visibility toggles, and card density.
struct DashboardEditorView: View {
    let hub: CampusHubState
    let hasPinnedDeviceActivity: Bool
    let onAddShortcut: (String) -> Void
    let onRemoveShortcut: (String) -> Void
    let onReorderShortcuts: ([String]) -> Void
    let onToggleCard: (String) -> Void
    let onReorderCards: ([String]) -> Void
    let onSetCardDensity: (String, DashboardCardDensity) -> Void
    let onReset: () -> Void

    @State private var showingShortcutPicker = false

    var body: some View {
        List {
            Section {
                Label(
                    hasPinnedDeviceActivity
                        ? "进行中的饮水、洗衣与待核对订单已置顶，不受编辑影响。"
                        : "进行中的饮水、洗衣与待核对订单始终置顶，不受排序或隐藏影响。",
                    systemImage: "pin.fill"
                )
                .font(.subheadline)
                .foregroundStyle(.secondary)

                if hub.preferenceError {
                    Label("偏好设置读写失败，请重试或恢复默认布局。", systemImage: "exclamationmark.triangle")
                        .font(.subheadline)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                }
            }

            Section {
                if hub.shortcuts.isEmpty {
                    Text("暂无快捷入口，点下方“添加快捷入口”选择常用服务。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .frame(minHeight: UjsTouchTarget.minimum)
                } else {
                    ForEach(hub.shortcuts, id: \.key) { service in
                        HStack(spacing: UjsSpacing.md) {
                            Image(systemName: DashboardSymbols.serviceSymbol(for: service.key))
                                .foregroundStyle(.tint)
                                .frame(width: UjsSpacing.xxl)
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text(service.title).font(.body)
                                Text(service.subtitle)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer(minLength: UjsSpacing.sm)
                            Button {
                                onRemoveShortcut(service.key)
                            } label: {
                                Image(systemName: "minus.circle.fill")
                                    .foregroundStyle(UjsSemanticColors.dangerTint)
                                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("移除快捷入口\(service.title)")
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .onMove { source, destination in
                        var keys = hub.shortcuts.map(\.key)
                        keys.move(fromOffsets: source, toOffset: destination)
                        onReorderShortcuts(keys)
                    }
                }

                Button {
                    showingShortcutPicker = true
                } label: {
                    Label("添加或管理快捷入口", systemImage: "plus.circle")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                }
            } header: {
                Text("快捷入口")
            } footer: {
                Text("拖动右侧手柄调整顺序，与服务页置顶共用同一份列表。")
            }

            Section {
                ForEach(hub.cards, id: \.key) { card in
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        HStack(spacing: UjsSpacing.md) {
                            Image(systemName: DashboardSymbols.cardSymbol(for: card.key))
                                .foregroundStyle(card.visible ? Color.accentColor : Color.secondary)
                                .frame(width: UjsSpacing.xxl)
                            Toggle(isOn: Binding(
                                get: { card.visible },
                                set: { next in
                                    if next != card.visible {
                                        onToggleCard(card.key)
                                    }
                                }
                            )) {
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Text(card.title)
                                        .font(.body)
                                        .foregroundStyle(card.visible ? .primary : .secondary)
                                    Text(cardStatusCaption(card))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }

                        if card.visible && card.supportsDensity {
                            Picker("展示密度", selection: Binding(
                                get: { card.density },
                                set: { next in
                                    if next != card.density {
                                        onSetCardDensity(card.key, next)
                                    }
                                }
                            )) {
                                Text(card.compactLabel.isEmpty ? "简洁" : card.compactLabel)
                                    .tag(DashboardCardDensity.compact)
                                Text(card.detailedLabel.isEmpty ? "详细" : card.detailedLabel)
                                    .tag(DashboardCardDensity.detailed)
                            }
                            .pickerStyle(.segmented)
                            .accessibilityLabel("\(card.title)展示密度")
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }
                .onMove { source, destination in
                    var keys = hub.cards.map(\.key)
                    keys.move(fromOffsets: source, toOffset: destination)
                    onReorderCards(keys)
                }
            } header: {
                Text("今日卡片")
            } footer: {
                Text("拖动右侧手柄调整卡片顺序，改动即时生效并自动保存。")
            }

            Section {
                Button(role: .destructive) {
                    onReset()
                } label: {
                    Label("恢复默认布局", systemImage: "arrow.counterclockwise")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                }
            }
        }
        .listStyle(.insetGrouped)
        .environment(\.editMode, .constant(.active))
        .sheet(isPresented: $showingShortcutPicker) {
            DashboardShortcutPickerSheet(
                allServices: hub.allServices,
                selectedKeys: Set(hub.shortcuts.map(\.key)),
                onAdd: onAddShortcut,
                onRemove: onRemoveShortcut
            )
        }
    }

    private func cardStatusCaption(_ card: DashboardCard) -> String {
        guard card.visible else { return "已隐藏" }
        guard card.supportsDensity else { return "显示中" }
        let label = card.density == .compact ? card.compactLabel : card.detailedLabel
        return "显示中 · \(label)"
    }
}

/// Modal sheet wrapper shared by MeView so Today and Me share the exact same preference editor.
struct DashboardEditorSheetView: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dismiss) private var dismiss
    let hub: CampusHubState

    var body: some View {
        NavigationStack {
            DashboardEditorView(
                hub: hub,
                hasPinnedDeviceActivity: dashboard.waterActivity != nil || !dashboard.laundryActivities.isEmpty,
                onAddShortcut: { session.campusHubViewModel.addShortcut(key: $0) },
                onRemoveShortcut: { session.campusHubViewModel.removeShortcut(key: $0) },
                onReorderShortcuts: { session.campusHubViewModel.reorderShortcuts(orderedKeys: $0) },
                onToggleCard: { session.campusHubViewModel.toggleCard(key: $0) },
                onReorderCards: { session.campusHubViewModel.reorderCards(orderedKeys: $0) },
                onSetCardDensity: { key, density in
                    session.campusHubViewModel.setCardDensity(key: key, density: density)
                },
                onReset: { session.campusHubViewModel.resetDashboardPreferences() }
            )
            .navigationTitle("今日首页自定义")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

struct DashboardShortcutPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let allServices: [CampusService]
    let selectedKeys: Set<String>
    let onAdd: (String) -> Void
    let onRemove: (String) -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(allServices, id: \.key) { service in
                        let selected = selectedKeys.contains(service.key)
                        Button {
                            if selected {
                                onRemove(service.key)
                            } else {
                                onAdd(service.key)
                            }
                        } label: {
                            HStack(spacing: UjsSpacing.md) {
                                Image(systemName: DashboardSymbols.serviceSymbol(for: service.key))
                                    .foregroundStyle(.tint)
                                    .frame(width: UjsSpacing.xxl)
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Text(service.title)
                                        .font(.body)
                                        .foregroundStyle(.primary)
                                    Text(service.subtitle)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer(minLength: UjsSpacing.sm)
                                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(selected ? Color.accentColor : Color.secondary)
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(service.title)
                        .accessibilityValue(selected ? "已添加" : "未添加")
                    }
                } header: {
                    Text("全部校园服务")
                } footer: {
                    Text("点按即可添加到今日快捷入口或从中移除，与服务页置顶同步。")
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("管理快捷入口")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

enum DashboardSymbols {
    static func cardSymbol(for key: String) -> String {
        switch key {
        case "academic": "calendar"
        case "volunteer": "heart"
        case "mail": "envelope"
        case "bus": "bus"
        case "study": "studentdesk"
        case "parcel": "shippingbox"
        case "card": "creditcard"
        case "bath": "shower"
        default: "rectangle.grid.1x2"
        }
    }

    static func serviceSymbol(for key: String) -> String {
        switch key {
        case "mail": "envelope"
        case "volunteer": "heart"
        case "water": "drop"
        case "bath": "shower"
        case "laundry": "washer"
        case "parcel": "shippingbox"
        case "card": "creditcard"
        case "bus": "bus"
        case "study": "studentdesk"
        case "jwxt": "graduationcap"
        case "ehall": "building.columns"
        case "jwc": "calendar"
        case "lib": "books.vertical"
        case "cas": "lock.shield"
        default: "square.grid.2x2"
        }
    }
}
