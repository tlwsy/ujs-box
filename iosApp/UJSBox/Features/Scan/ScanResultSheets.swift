import SwiftUI
import UIKit

struct ScanUnknownSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    let item: ScanUnknownItem
    let onRescan: () -> Void

    @State private var copied = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    Label(
                        item.isHttpUrl ? "网址" : "文本",
                        systemImage: item.isHttpUrl ? "link" : "qrcode"
                    )
                    .font(.headline)

                    Text(item.rawContent)
                        .font(.body)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(UjsSpacing.lg)
                        .background(
                            UjsSemanticColors.surfaceSecondary,
                            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                        )

                    HStack(spacing: UjsSpacing.md) {
                        if item.isHttpUrl, let rawUrl = item.safeUrl, let url = URL(string: rawUrl) {
                            Button {
                                openURL(url)
                                dismiss()
                            } label: {
                                Label("打开", systemImage: "safari")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: true)

                            Button {
                                UIPasteboard.general.string = item.rawContent
                                copied = true
                            } label: {
                                Label(copied ? "已复制" : "复制", systemImage: copied ? "checkmark" : "doc.on.doc")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton()
                        } else {
                            Button {
                                UIPasteboard.general.string = item.rawContent
                                copied = true
                            } label: {
                                Label(copied ? "已复制" : "复制", systemImage: copied ? "checkmark" : "doc.on.doc")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: true)
                        }
                    }

                    Button {
                        dismiss()
                        onRescan()
                    } label: {
                        Label("继续扫码", systemImage: "qrcode.viewfinder")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.borderless)
                }
                .padding(UjsSpacing.lg)
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

struct ScanTimetableImportSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let item: ScanTimetableItem
    let requiresLogin: Bool
    let onLogin: () -> Void
    let onImport: (String?) -> Void

    @State private var nickname: String

    init(
        item: ScanTimetableItem,
        requiresLogin: Bool = false,
        onLogin: @escaping () -> Void = {},
        onImport: @escaping (String?) -> Void
    ) {
        self.item = item
        self.requiresLogin = requiresLogin
        self.onLogin = onLogin
        self.onImport = onImport
        _nickname = State(initialValue: item.nickname)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent {
                        Text("\(item.slotCount) 门时段")
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    } label: {
                        Label(item.termLabel, systemImage: "calendar")
                            .monospacedDigit()
                    }

                    if !requiresLogin {
                        TextField("昵称", text: $nickname)
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }

                Section {
                    Button {
                        if requiresLogin {
                            dismiss()
                            onLogin()
                        } else {
                            let trimmed = nickname.trimmingCharacters(in: .whitespacesAndNewlines)
                            onImport(trimmed.isEmpty ? nil : trimmed)
                            dismiss()
                        }
                    } label: {
                        Text(requiresLogin ? "登录校内账号" : "导入课表")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                }
            }
            .navigationTitle("课表分享")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
        }
        .presentationDetents([.medium])
        .presentationDragIndicator(.visible)
    }
}
