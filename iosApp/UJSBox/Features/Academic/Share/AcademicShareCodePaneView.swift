import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct AcademicShareCodePaneView: View {
    let content: AcademicUiStateContent
    let termConfig: TermCalendarConfig

    @State private var nickname = ""
    @State private var busyOnly = true
    @State private var shareCode = ""
    @State private var qrImage: UIImage?
    @State private var copyFeedback: String?

    private var shareTaskKey: String {
        "\(nickname)-\(busyOnly)-\(content.selectedTerm.academicYear)-\(content.selectedTerm.semesterCode)-\(content.courses.count)-\(content.overlay.customCourses.count)-\(content.overlay.courseOverrides.count)"
    }

    var body: some View {
        let modeLabel = busyOnly ? "仅忙闲空课" : "完整课表"
        let displayNickname = nickname.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? "同学"
            : nickname.trimmingCharacters(in: .whitespacesAndNewlines)
        let shareMessage = "【UJS Box 课表分享 · \(modeLabel)】\(displayNickname) 的课表（复制整段到 UJS Box 共同空课即可导入）：\n\(shareCode)"

        Form {
            Section {
                TextField("显示昵称（选填，默认“同学”）", text: $nickname)
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .onChange(of: nickname) { _, next in
                        if next.count > 24 {
                            nickname = String(next.prefix(24))
                        }
                    }

                Toggle("隐私仅看空课模式（推荐）", isOn: $busyOnly)
                    .frame(minHeight: UjsTouchTarget.minimum)
            } header: {
                Text("分享隐私设置")
            } footer: {
                Text(busyOnly
                    ? "彻底剔除课程名称、教室、教师与备注，仅保留占用节次；严禁填写学号等私人信息。"
                    : "完整模式包含课名与教室，仍严格不含学号、教师、成绩、学分与个人备注；分享码仅编码不加密。")
            }

            if shareCode.isEmpty {
                Section {
                    Text("当前课表日程超出单条分享码容量上限，建议开启「隐私仅看空课模式」或精简自定义日程后重试。")
                        .font(.footnote)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                }
            } else {
                Section {
                    if let qrImage {
                        VStack(spacing: UjsSpacing.sm) {
                            Image(uiImage: qrImage)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 200, height: 200)
                                .clipShape(RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                            Text("本机离线生成 · 好友在「共同空课」扫码或粘贴口令即可导入")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, UjsSpacing.sm)
                    } else {
                        Text("分享码较长（\(shareCode.count) 字符），已省略二维码，请直接复制口令发送给好友。")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }

                    Text(shareCode)
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                } header: {
                    Text("课表分享码")
                }

                if let copyFeedback {
                    Section {
                        Text(copyFeedback)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.successTint)
                    }
                }

                Section {
                    Button {
                        UIPasteboard.general.string = shareCode
                        copyFeedback = "已复制课表分享码，可直接发给微信 / QQ 好友。"
                    } label: {
                        Label("复制分享码", systemImage: "doc.on.doc")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    ShareLink(item: shareMessage, subject: Text("UJS Box 课表分享")) {
                        Label("通过系统面板分享口令", systemImage: "square.and.arrow.up")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
        }
        .task(id: shareTaskKey) {
            await Task.yield()
            let code = TimetableShareCodec.shared.encode(
                nickname: nickname,
                term: content.selectedTerm,
                termLabel: content.termLabel.isEmpty ? content.selectedTerm.displayLabel : content.termLabel,
                courses: content.courses,
                termConfig: termConfig,
                overlay: content.overlay,
                privacyMode: busyOnly ? .busyOnly : .full
            )
            shareCode = code
            qrImage = Self.makeQrImage(from: code)
        }
    }

    private static func makeQrImage(from text: String) -> UIImage? {
        guard !text.isEmpty, text.count <= 2200, let data = text.data(using: .utf8) else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        let context = CIContext()
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        let raw = UIImage(cgImage: cgImage)
        let quietZone: CGFloat = UjsSpacing.md
        let targetSize = CGSize(width: raw.size.width + quietZone * 2, height: raw.size.height + quietZone * 2)
        let renderer = UIGraphicsImageRenderer(size: targetSize)
        return renderer.image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(origin: .zero, size: targetSize))
            ctx.cgContext.interpolationQuality = .none
            raw.draw(in: CGRect(x: quietZone, y: quietZone, width: raw.size.width, height: raw.size.height))
        }
    }
}
