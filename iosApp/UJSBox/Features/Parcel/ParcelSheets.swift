import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct ParcelSmsImportSheet: View {
    @Environment(\.dismiss) private var dismiss
    let previewParser: (String) -> [ParsedParcelDraft]
    let onConfirmImport: (String) -> Void

    @State private var rawText = ""
    @State private var pasteFeedback: String?

    private var drafts: [ParsedParcelDraft] {
        rawText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? [] : previewParser(rawText)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: UjsSpacing.sm) {
                        Button {
                            if let clip = UIPasteboard.general.string, !clip.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                rawText = clip
                                pasteFeedback = nil
                            } else {
                                pasteFeedback = "剪贴板中暂无可用文本"
                            }
                        } label: {
                            Label("粘贴剪贴板", systemImage: "doc.on.clipboard")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)

                        if !rawText.isEmpty {
                            Button("清空", role: .destructive) {
                                rawText = ""
                                pasteFeedback = nil
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }

                    if let pasteFeedback {
                        Text(pasteFeedback)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }

                    TextEditor(text: $rawText)
                        .frame(minHeight: UjsSpacing.xxxl * 4)
                        .accessibilityLabel("取件短信内容")
                } header: {
                    Text("取件短信内容（支持多条同时粘贴）")
                } footer: {
                    Text("仅在您主动粘贴或输入后于本机解析取件码，不监听剪贴板，不读取系统短信，不保存短信原文。")
                }

                if !rawText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Section {
                        if drafts.isEmpty {
                            Label("未识别到取件码，请检查内容或改用手动添加", systemImage: "exclamationmark.triangle")
                                .font(.subheadline)
                                .foregroundStyle(UjsSemanticColors.warningTint)
                        } else {
                            ForEach(Array(drafts.enumerated()), id: \.offset) { _, draft in
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Text(draft.pickupCode)
                                        .font(.headline)
                                        .monospacedDigit()
                                    let meta = [draft.stationName, draft.courier, draft.shelfOrLocker, draft.waybillNo]
                                        .filter { !$0.isEmpty }
                                        .joined(separator: " · ")
                                    if !meta.isEmpty {
                                        Text(meta)
                                            .font(.footnote)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                .padding(.vertical, UjsSpacing.xs)
                            }
                        }
                    } header: {
                        Text(drafts.isEmpty ? "识别结果" : "识别预览（共 \(drafts.count) 条）")
                            .monospacedDigit()
                    }
                }
            }
            .navigationTitle("粘贴短信导入")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(drafts.isEmpty ? "导入" : "导入 \(drafts.count) 条") {
                        onConfirmImport(rawText)
                        dismiss()
                    }
                    .disabled(drafts.isEmpty)
                    .monospacedDigit()
                }
            }
        }
    }
}

struct ParcelManualEditorSheet: View {
    @Environment(\.dismiss) private var dismiss
    let editing: ParcelRecord?
    let onSave: (_ pickupCode: String, _ stationName: String, _ courier: String, _ shelfOrLocker: String, _ note: String) -> Void

    @State private var pickupCode: String
    @State private var stationName: String
    @State private var courier: String
    @State private var shelfOrLocker: String
    @State private var note: String

    init(
        editing: ParcelRecord?,
        onSave: @escaping (_ pickupCode: String, _ stationName: String, _ courier: String, _ shelfOrLocker: String, _ note: String) -> Void
    ) {
        self.editing = editing
        self.onSave = onSave
        _pickupCode = State(initialValue: editing?.pickupCode ?? "")
        _stationName = State(initialValue: editing?.stationName ?? "")
        _courier = State(initialValue: editing?.courier ?? "")
        _shelfOrLocker = State(initialValue: editing?.shelfOrLocker ?? "")
        _note = State(initialValue: editing?.note ?? "")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("包裹信息") {
                    TextField("取件码（必填，如 3-2-1048）", text: $pickupCode)
                        .autocorrectionDisabled()
                    TextField("驿站 / 快递点（如 西山菜鸟驿站）", text: $stationName)
                    TextField("快递公司（如 京东 / 顺丰 / 中通）", text: $courier)
                    TextField("货架 / 柜号（如 7号柜 23-32）", text: $shelfOrLocker)
                    TextField("备注（选填）", text: $note)
                }
            }
            .navigationTitle(editing == nil ? "手动添加取件码" : "编辑取件记录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(
                            pickupCode.trimmingCharacters(in: .whitespacesAndNewlines),
                            stationName.trimmingCharacters(in: .whitespacesAndNewlines),
                            courier.trimmingCharacters(in: .whitespacesAndNewlines),
                            shelfOrLocker.trimmingCharacters(in: .whitespacesAndNewlines),
                            note.trimmingCharacters(in: .whitespacesAndNewlines)
                        )
                        dismiss()
                    }
                    .disabled(pickupCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}
