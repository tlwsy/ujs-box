import SwiftUI
@preconcurrency import UJSBoxShared

func settingsHttpsURL(_ raw: String?) -> URL? {
    guard let raw else { return nil }
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard let url = URL(string: trimmed), url.scheme?.lowercased() == "https" else {
        return nil
    }
    return url
}

struct SettingsLegalDocumentView: View {
    let document: AppDocument

    var body: some View {
        List {
            ForEach(Array(document.sections.enumerated()), id: \.offset) { _, section in
                Section(section.title) {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        ForEach(Array(section.paragraphs.enumerated()), id: \.offset) { _, paragraph in
                            Text(paragraph)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(document.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct SettingsOpenSourceLicensesView: View {
    @Environment(\.openURL) private var openURL
    private let document = AppContentCatalog.shared.openSourceLicenses
    private let libraries = AppContentCatalog.shared.libraries

    var body: some View {
        List {
            ForEach(Array(document.sections.enumerated()), id: \.offset) { _, section in
                Section(section.title) {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        ForEach(Array(section.paragraphs.enumerated()), id: \.offset) { _, paragraph in
                            Text(paragraph)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }
            }

            Section("主许可证原文") {
                if let licenseURL = settingsHttpsURL(AppContentCatalog.shared.licenseUrl) {
                    Button {
                        openURL(licenseURL)
                    } label: {
                        Label("查看 LICENSE（GPL-3.0-only）", systemImage: "doc.text")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                if let exceptionsURL = settingsHttpsURL(AppContentCatalog.shared.exceptionsUrl) {
                    Button {
                        openURL(exceptionsURL)
                    } label: {
                        Label("查看附加许可例外（LICENSE-EXCEPTIONS.md）", systemImage: "doc.badge.plus")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }

            Section("第三方运行库清单") {
                ForEach(Array(libraries.enumerated()), id: \.offset) { _, library in
                    if let url = settingsHttpsURL(library.url) {
                        Button {
                            openURL(url)
                        } label: {
                            HStack(spacing: UjsSpacing.md) {
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Text(library.name)
                                        .font(.subheadline)
                                        .foregroundStyle(.primary)
                                    Text("\(library.vendor) · \(library.license)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer(minLength: 0)
                                Image(systemName: "arrow.up.right.square")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(document.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct SettingsAppUpdateSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let release: AppReleaseInfo
    let currentVersion: String
    let onIgnore: (String) -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    LabeledContent("当前版本", value: "v\(currentVersion)")
                        .monospacedDigit()
                    LabeledContent("最新版本", value: "v\(release.version)")
                        .monospacedDigit()
                    if !release.publishedAt.isEmpty {
                        LabeledContent("发布日期", value: release.publishedAt)
                            .monospacedDigit()
                    }
                }

                if !release.releaseNotes.isEmpty {
                    Section("更新说明") {
                        Text(release.releaseNotes)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.vertical, UjsSpacing.xs)
                    }
                }

                Section("获取更新") {
                    if let primaryURL = settingsHttpsURL(release.iosDownloadUrl ?? release.githubReleaseUrl) {
                        Button {
                            openURL(primaryURL)
                        } label: {
                            Label(
                                release.iosDownloadUrl != nil ? "下载 iOS 新版 IPA" : "前往 GitHub Release",
                                systemImage: "arrow.down.circle"
                            )
                            .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                    if let giteeURL = settingsHttpsURL(release.giteeReleaseUrl) {
                        Button {
                            openURL(giteeURL)
                        } label: {
                            Label("Gitee 国内镜像下载", systemImage: "globe.asia.australia")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                    if let shaURL = settingsHttpsURL(release.sha256SummaryUrl) {
                        Button {
                            openURL(shaURL)
                        } label: {
                            Label("查看 SHA-256 校验值", systemImage: "checkmark.shield")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                }

                Section {
                    Button(role: .destructive) {
                        onIgnore(release.version)
                        dismiss()
                    } label: {
                        Text("忽略此版本")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("发现新版本")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("稍后") { dismiss() }
                }
            }
        }
    }
}
