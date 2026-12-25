#if DEBUG
import SwiftUI
@preconcurrency import UJSBoxShared

enum DeveloperSample: Identifiable {
    case volunteer(VolunteerPreview)
    case mail(MailPreview)

    var id: String {
        switch self {
        case .volunteer: "志愿时长"
        case .mail: "校园邮箱"
        }
    }
}

struct DeveloperSampleView: View {
    @Environment(\.dismiss) private var dismiss
    let sample: DeveloperSample
    @State private var preset = "内容"

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: UjsSpacing.sm) {
                Text("\(sample.id)示例").font(.subheadline.weight(.semibold))
                Spacer()
                Menu {
                    presetButton("内容", .content, .content)
                    presetButton("加载中", .loading, .loading)
                    presetButton("空数据", .empty, .empty)
                    presetButton("错误", .error, .error)
                    presetButton("VPN 冲突", .vpnConflict, .vpnConflict)
                    presetButton("离线", .offline, .offline)
                } label: {
                    Label("预设：\(preset)", systemImage: "chevron.down")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                Button { dismiss() } label: {
                    Text("关闭").frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
            }
            .padding(.horizontal, UjsSpacing.lg)
            Divider()
            NavigationStack {
                switch sample {
                case .volunteer(let preview):
                    VolunteerView(model: preview.viewModel, onLogin: reset)
                case .mail(let preview):
                    MailView(model: preview.viewModel, onLogin: reset, allowsWebmail: false)
                }
            }
            // A new preset also discards the local reading path and pending confirmation.
            .id(preset)
        }
        .onAppear(perform: reset)
        .onDisappear {
            switch sample {
            case .volunteer(let preview): preview.close()
            case .mail(let preview): preview.close()
            }
        }
    }

    private func reset() {
        select("内容", .content, .content)
    }

    private func presetButton(_ label: String, _ volunteer: VolunteerPreset, _ mail: MailPreset) -> some View {
        Button(label) { select(label, volunteer, mail) }
    }

    private func select(_ label: String, _ volunteer: VolunteerPreset, _ mail: MailPreset) {
        switch sample {
        case .volunteer(let preview): preview.select(preset: volunteer)
        case .mail(let preview): preview.select(preset: mail)
        }
        preset = label
    }
}
#endif
