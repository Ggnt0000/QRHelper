import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var state: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("排版模式") {
                    Picker("排版", selection: $state.layoutMode) {
                        ForEach(LayoutMode.allCases, id: \.rawValue) { m in
                            Text(m.label).tag(m)
                        }
                    }
                    .pickerStyle(.inline)
                    .labelsHidden()
                }

                Section("记录") {
                    Toggle("自动保存识别历史", isOn: $state.saveHistory)
                }

                Section("关于") {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("二维码助手 \(appVersion)")
                            .font(.subheadline.weight(.semibold))
                        Text("离线 OCR 引擎：PP-OCRv4 (ONNX Runtime)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text("排版解析算法移植自 Umi-OCR (MIT License, hiroi-sora)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text("全部推理在本机完成，无任何网络请求。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)

                    HStack {
                        Spacer()
                        Text("Power By 南海电子物证")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Theme.primary)
                        Spacer()
                    }
                    .padding(.vertical, 2)
                }
            }
            .navigationTitle("设置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }

    private var appVersion: String {
        let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
        let b = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return "\(v) (\(b))"
    }
}
