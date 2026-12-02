import SwiftUI
import PhotosUI
import UIKit

struct RecognizeView: View {
    @EnvironmentObject private var state: AppState

    @State private var picked: PhotosPickerItem?
    @State private var image: UIImage?
    @State private var result: OcrResult?
    @State private var busy = false
    @State private var error: String?
    @State private var showCamera = false
    @State private var showSettings = false
    @State private var toast: String?

    private let engine = AppState.shared.engine

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    previewCard
                    actionRow
                    if let e = error {
                        Text(e)
                            .font(.footnote)
                            .foregroundStyle(.red)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    if busy {
                        HStack(spacing: 8) {
                            ProgressView()
                            Text("识别中…").font(.footnote).foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    if let r = result {
                        resultCard(r)
                    }
                    footer
                }
                .padding(16)
            }
            .background(Theme.pageBg)
            .navigationTitle("文字识别")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { showSettings = true } label: {
                        Image(systemName: "gearshape")
                    }
                }
            }
            .sheet(isPresented: $showSettings) { SettingsView() }
            .sheet(isPresented: $showCamera) {
                CameraPicker(image: $image)
                    .ignoresSafeArea()
            }
            .onChange(of: picked) { item in
                guard let item else { return }
                Task {
                    if let data = try? await item.loadTransferable(type: Data.self),
                       let ui = UIImage(data: data) {
                        await MainActor.run {
                            image = ui
                            result = nil
                            error = nil
                        }
                    }
                }
            }
            .overlay(alignment: .bottom) {
                if let t = toast {
                    Text(t)
                        .font(.footnote)
                        .padding(.horizontal, 16).padding(.vertical, 10)
                        .background(.ultraThinMaterial, in: Capsule())
                        .padding(.bottom, 24)
                        .transition(.opacity)
                }
            }
        }
    }

    // MARK: - 预览

    private var previewCard: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 16)
                .fill(Theme.cardBg)
            if let img = image {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFit()
                    .padding(8)
            } else {
                VStack(spacing: 8) {
                    Image(systemName: "photo.on.rectangle.angled")
                        .font(.system(size: 34))
                        .foregroundStyle(.tertiary)
                    Text("选择图片开始识别")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .frame(height: 220)
    }

    // MARK: - 按钮

    private var actionRow: some View {
        HStack(spacing: 10) {
            PhotosPicker(selection: $picked, matching: .images) {
                actionLabel("相册", systemImage: "photo")
            }
            .buttonStyle(.plain)

            Button {
                if UIImagePickerController.isSourceTypeAvailable(.camera) {
                    showCamera = true
                } else {
                    error = "当前设备没有可用的相机"
                }
            } label: {
                actionLabel("拍照", systemImage: "camera")
            }
            .buttonStyle(.plain)

            Button {
                run()
            } label: {
                Text("识别")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(image == nil || busy ? Color.gray.opacity(0.5) : Theme.primary,
                                in: RoundedRectangle(cornerRadius: 12))
            }
            .disabled(image == nil || busy)
        }
    }

    private func actionLabel(_ text: String, systemImage: String) -> some View {
        HStack(spacing: 5) {
            Image(systemName: systemImage).font(.footnote)
            Text(text).font(.footnote)
        }
        .foregroundStyle(Theme.primary)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 12)
        .background(
            RoundedRectangle(cornerRadius: 12).stroke(Theme.primary.opacity(0.45), lineWidth: 1)
        )
    }

    // MARK: - 结果

    private func resultCard(_ r: OcrResult) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("识别结果").font(.subheadline.weight(.semibold))
                Spacer()
                Text("\(r.blockCount) 行 · \(r.text.count) 字 · \(r.elapsedMs) ms · \(r.width)×\(r.height)")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }

            ScrollView {
                Text(r.text)
                    .font(.system(.body, design: .default))
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxHeight: 320)

            HStack(spacing: 10) {
                Button {
                    UIPasteboard.general.string = r.text
                    showToast("已复制 \(r.text.count) 字")
                } label: {
                    Label("复制", systemImage: "doc.on.doc")
                        .font(.subheadline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(
                            RoundedRectangle(cornerRadius: 10)
                                .stroke(Theme.primary.opacity(0.45), lineWidth: 1)
                        )
                        .foregroundStyle(Theme.primary)
                }

                ShareLink(item: r.text) {
                    Label("导出", systemImage: "square.and.arrow.up")
                        .font(.subheadline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(
                            RoundedRectangle(cornerRadius: 10).fill(Theme.primary.opacity(0.10))
                        )
                        .foregroundStyle(Theme.primary)
                }
            }
        }
        .padding(14)
        .background(Theme.cardBg, in: RoundedRectangle(cornerRadius: 14))
    }

    private var footer: some View {
        VStack(spacing: 4) {
            Text("引擎：PP-OCRv4 离线推理 · 排版：\(state.layoutMode.label)")
                .font(.caption2)
                .foregroundStyle(.tertiary)
            Text("Power By 南海电子物证")
                .font(.caption2)
                .foregroundStyle(.tertiary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 6)
    }

    // MARK: - 动作

    private func run() {
        guard let img = image else { return }
        busy = true
        error = nil
        result = nil
        let mode = state.layoutMode

        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let r = try engine.recognize(img, mode: mode)
                DispatchQueue.main.async {
                    result = r
                    busy = false
                    if state.saveHistory {
                        state.addHistory(
                            HistoryItem(text: r.text, blocks: r.blockCount,
                                        chars: r.text.count, elapsedMs: r.elapsedMs)
                        )
                    }
                }
            } catch {
                DispatchQueue.main.async {
                    self.error = error.localizedDescription
                    busy = false
                }
            }
        }
    }

    private func showToast(_ t: String) {
        withAnimation { toast = t }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) {
            withAnimation { toast = nil }
        }
    }
}

// MARK: - 相机

struct CameraPicker: UIViewControllerRepresentable {
    @Binding var image: UIImage?

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        private let parent: CameraPicker

        init(_ parent: CameraPicker) { self.parent = parent }

        func imagePickerController(
            _ picker: UIImagePickerController,
            didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
        ) {
            parent.image = info[.originalImage] as? UIImage
            picker.dismiss(animated: true)
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            picker.dismiss(animated: true)
        }
    }
}
