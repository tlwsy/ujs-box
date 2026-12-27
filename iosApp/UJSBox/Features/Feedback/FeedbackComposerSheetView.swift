import PhotosUI
import SwiftUI
@preconcurrency import UJSBoxShared

struct FeedbackComposerSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let model: FeedbackViewModel
    let state: FeedbackComposerUiState

    @State private var baselineEnqueuedId: String?
    @State private var pickerItems: [PhotosPickerItem] = []
    @State private var processingImages = false
    @State private var imageError: String?
    @State private var imageTask: Task<Void, Never>?
    @State private var imageBatchVersion = 0

    private var remainingSlots: Int {
        max(0, 3 - state.attachments.count)
    }

    private func cancelPendingImages() {
        imageBatchVersion += 1
        imageTask?.cancel()
        imageTask = nil
        processingImages = false
    }

    var body: some View {
        NavigationStack {
            Form {
                if !state.relayConfigured {
                    Section {
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            Text("反馈中继暂未配置，提交后将离线保存在本机，也可直接前往 GitHub 提交。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            if let url = URL(string: state.fallbackGitHubUrl) {
                                Button {
                                    openURL(url)
                                } label: {
                                    Label("前往 GitHub", systemImage: "arrow.up.right.square")
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                }
                                .ujsGlassButton()
                            }
                        }
                    }
                }

                Section {
                    Picker("类型", selection: Binding(
                        get: { state.draft.category },
                        set: { model.onEvent(event: FeedbackUiEventSetCategory(category: $0)) }
                    )) {
                        Text(FeedbackPresentation.categoryLabel(.bug)).tag(FeedbackCategory.bug)
                        Text(FeedbackPresentation.categoryLabel(.suggestion)).tag(FeedbackCategory.suggestion)
                        Text(FeedbackPresentation.categoryLabel(.other)).tag(FeedbackCategory.other)
                    }
                    .pickerStyle(.segmented)

                    TextField("标题", text: Binding(
                        get: { state.draft.title },
                        set: { model.onEvent(event: FeedbackUiEventSetTitle(title: $0)) }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)

                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        TextEditor(text: Binding(
                            get: { state.draft.bodyText },
                            set: { model.onEvent(event: FeedbackUiEventSetDescription(description: $0)) }
                        ))
                        .frame(minHeight: UjsSpacing.xxxl * 4)

                        HStack {
                            if state.draft.bodyText.isEmpty {
                                Text("填写问题或建议")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer(minLength: 0)
                            Text("\(state.draft.bodyText.count)/5000")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                Section {
                    PhotosPicker(
                        selection: $pickerItems,
                        maxSelectionCount: max(1, remainingSlots),
                        matching: .images
                    ) {
                        HStack {
                            Label(processingImages ? "正在压缩截图…" : "添加截图", systemImage: "photo.badge.plus")
                            Spacer(minLength: 0)
                            Text("\(state.attachments.count)/3")
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(remainingSlots == 0 || processingImages)

                    if let imageError {
                        Text(imageError)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }

                    ForEach(state.attachments, id: \.attachmentId) { attachment in
                        FeedbackAttachmentRowView(
                            attachment: attachment,
                            loadLocalBytes: { id in
                                try? await model.localAttachmentBytes(attachmentId: id)
                            },
                            onRemove: {
                                model.onEvent(event: FeedbackUiEventRemoveAttachment(attachmentId: attachment.attachmentId))
                            }
                        )
                    }
                } footer: {
                    Text(state.screenshotReminder)
                }

                Section {
                    Toggle("附带设备与版本信息", isOn: Binding(
                        get: { state.draft.includeDeviceInfo },
                        set: { model.onEvent(event: FeedbackUiEventSetIncludeDeviceInfo(include: $0)) }
                    ))
                    .frame(minHeight: UjsTouchTarget.minimum)

                    if state.draft.includeDeviceInfo, let info = state.deviceInfo {
                        Text("\(info.appVersion) · \(info.osVersion) · \(info.deviceModel)")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                } footer: {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(state.publicDisclosure)
                        Text(state.clearDataWarning)
                    }
                }

                if let message = state.error?.message ?? state.validationMessage {
                    Section {
                        Text(message)
                            .font(.footnote)
                            .foregroundStyle(state.error != nil ? UjsSemanticColors.dangerTint : .secondary)
                    }
                }

                if !state.draft.title.isEmpty || !state.draft.bodyText.isEmpty || !state.attachments.isEmpty || processingImages {
                    Section {
                        Button("清空草稿", role: .destructive) {
                            cancelPendingImages()
                            imageError = nil
                            model.onEvent(event: FeedbackUiEventClearDraft.shared)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .navigationTitle("新建反馈")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        cancelPendingImages()
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(state.relayConfigured ? "提交" : "暂存") {
                        model.onEvent(event: FeedbackUiEventSubmit.shared)
                    }
                    .disabled(!state.canSubmit || processingImages)
                }
            }
            .onAppear {
                baselineEnqueuedId = state.lastEnqueuedLocalId
            }
            .onDisappear {
                cancelPendingImages()
            }
            .onChange(of: state.lastEnqueuedLocalId) { _, newValue in
                if let newValue, newValue != baselineEnqueuedId {
                    baselineEnqueuedId = newValue
                    cancelPendingImages()
                    dismiss()
                }
            }
            .onChange(of: pickerItems) { _, items in
                guard !items.isEmpty else { return }
                let selected = Array(items.prefix(remainingSlots))
                pickerItems = []
                cancelPendingImages()
                let batch = imageBatchVersion
                imageTask = Task {
                    await processPickedItems(selected, batch: batch)
                }
            }
        }
    }

    private func processPickedItems(_ items: [PhotosPickerItem], batch: Int) async {
        processingImages = true
        imageError = nil
        defer {
            if batch == imageBatchVersion {
                processingImages = false
                imageTask = nil
            }
        }

        for item in items {
            guard !Task.isCancelled, batch == imageBatchVersion else { break }
            do {
                guard let rawData = try await item.loadTransferable(type: Data.self) else {
                    if !Task.isCancelled, batch == imageBatchVersion {
                        imageError = "无法读取所选图片"
                    }
                    continue
                }
                guard !Task.isCancelled, batch == imageBatchVersion else { break }
                let result = await Task.detached(priority: .userInitiated) {
                    FeedbackAttachmentBridge.prepareScreenshotData(from: rawData)
                }.value
                guard !Task.isCancelled, batch == imageBatchVersion else { break }
                switch result {
                case .success(let (encodedData, contentType)):
                    let bytes = FeedbackAttachmentBridge.kotlinByteArray(from: encodedData)
                    model.onEvent(event: FeedbackUiEventAddAttachment(bytes: bytes, contentType: contentType))
                case .failure(let error):
                    imageError = (error as? FeedbackAttachmentBridge.AttachmentError)?.localizedDescription ?? "无法处理所选图片"
                }
            } catch {
                if !Task.isCancelled, batch == imageBatchVersion {
                    imageError = "读取图片失败"
                }
            }
        }
    }
}
