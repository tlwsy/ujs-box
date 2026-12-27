import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct CrashReportSheetItem: Identifiable {
    let report: CrashReport
    var id: String { report.id }
}

struct CrashReportDetailSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var feedback: String?

    let report: CrashReport

    private var markdown: String {
        UjsCrashReporter.shared.markdown(for: report)
    }

    private var issueURL: URL? {
        UjsCrashReporter.shared.githubIssueURL(for: report)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("基本信息") {
                    LabeledContent("类型", value: report.title)
                    LabeledContent("来源", value: report.source)
                    LabeledContent("时间", value: Self.formatTimestamp(report.timestampEpochMillis))
                    LabeledContent("版本", value: "\(report.platform) \(report.osVersion) · \(report.appVersion)")
                }
                .monospacedDigit()

                if !report.summary.isEmpty {
                    Section("异常摘要") {
                        Text(report.summary)
                            .font(.subheadline)
                            .textSelection(.enabled)
                    }
                }

                Section {
                    Button {
                        UIPasteboard.general.string = markdown
                        feedback = "已复制完整脱敏崩溃报告"
                    } label: {
                        Label("复制完整脱敏报告", systemImage: "doc.on.doc")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    }

                    if let issueURL {
                        Button {
                            feedback = "正在打开预填脱敏摘要的 GitHub Issue"
                            openURL(issueURL)
                        } label: {
                            Label("提交 GitHub Issue", systemImage: "exclamationmark.bubble")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                        }
                    }

                    ShareLink(item: markdown) {
                        Label("分享脱敏报告", systemImage: "square.and.arrow.up")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                    }

                    if let feedback {
                        Text(feedback)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                } header: {
                    Text("反馈给开发者")
                } footer: {
                    Text("报告已自动过滤学号、手机号、密码、Cookie、Token 与支付订单串；发送前仍可再次核对。")
                }

                Section("调用栈（已脱敏）") {
                    Text(report.stackTrace.isEmpty ? "无可用调用栈" : report.stackTrace)
                        .font(.caption.monospaced())
                        .textSelection(.enabled)
                }

                Section("崩溃前日志（已脱敏）") {
                    Text(report.breadcrumbs.isEmpty ? "无最近日志" : report.breadcrumbs)
                        .font(.caption.monospaced())
                        .textSelection(.enabled)
                }
            }
            .navigationTitle("崩溃报告")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        dismiss()
                    }
                }
            }
        }
    }

    static func formatTimestamp(_ epochMillis: Int64) -> String {
        guard epochMillis > 0 else { return "未知时间" }
        let date = Date(timeIntervalSince1970: Double(epochMillis) / 1000.0)
        return date.formatted(date: .numeric, time: .standard)
    }
}
