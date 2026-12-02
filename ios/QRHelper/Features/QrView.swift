import SwiftUI
import PhotosUI
import UIKit

struct QrView: View {
    @State private var tab = 0
    @State private var showScanner = false
    @State private var scanResult: String?
    @State private var toast: String?

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Button {
                    showScanner = true
                } label: {
                    Label("扫码识别（相机）", systemImage: "qrcode.viewfinder")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 13)
                        .background(Theme.primary, in: RoundedRectangle(cornerRadius: 12))
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)

                Picker("", selection: $tab) {
                    Text("识别").tag(0)
                    Text("生成").tag(1)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)

                if tab == 0 { decodePane } else { encodePane }
            }
            .background(Theme.pageBg)
            .navigationTitle("二维码")
            .navigationBarTitleDisplayMode(.large)
            .fullScreenCover(isPresented: $showScanner) {
                ScannerView { text in
                    scanResult = text
                    showScanner = false
                }
                .ignoresSafeArea()
                .overlay(alignment: .topTrailing) {
                    Button {
                        showScanner = false
                    } label: {
                        Image(systemName: "xmark")
                            .font(.body.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(10)
                            .background(.black.opacity(0.45), in: Circle())
                    }
                    .padding(.trailing, 16)
                    .padding(.top, 56)
                }
            }
            .overlay(alignment: .bottom) {
                if let t = toast {
                    Text(t)
                        .font(.footnote)
                        .padding(.horizontal, 16).padding(.vertical, 10)
                        .background(.ultraThinMaterial, in: Capsule())
                        .padding(.bottom, 24)
                }
            }
        }
    }

    // MARK: - 识别

    @State private var picked: PhotosPickerItem?
    @State private var preview: UIImage?
    @State private var results: [String] = []
    @State private var tip: String?
    @State private var busy = false

    private var decodePane: some View {
        ScrollView {
            VStack(spacing: 12) {
                PhotosPicker(selection: $picked, matching: .images) {
                    Label("选择图片识别", systemImage: "photo")
                        .font(.subheadline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(Theme.primary.opacity(0.45), lineWidth: 1)
                        )
                        .foregroundStyle(Theme.primary)
                }

                if let p = preview {
                    Image(uiImage: p)
                        .resizable()
                        .scaledToFit()
                        .frame(maxHeight: 220)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }

                if busy {
                    ProgressView()
                }

                if let t = tip {
                    Text(t).font(.footnote).foregroundStyle(.secondary)
                }

                if !results.isEmpty {
                    resultList
                }

                if let s = scanResult {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("扫码结果").font(.caption).foregroundStyle(.secondary)
                        Text(s).font(.body).textSelection(.enabled)
                        HStack {
                            Button("复制") {
                                UIPasteboard.general.string = s
                                showToast("已复制")
                            }
                            .buttonStyle(.bordered)
                            Spacer()
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(12)
                    .background(Theme.cardBg, in: RoundedRectangle(cornerRadius: 12))
                }

                Text("圆形小程序码属微信私有格式，无法离线识别")
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 4)
            }
            .padding(16)
        }
        .onChange(of: picked) { item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let ui = UIImage(data: data) {
                    await MainActor.run {
                        preview = ui
                        results = []
                        tip = nil
                        busy = true
                    }
                    let found = QrCodeUtil.detect(in: ui)
                    await MainActor.run {
                        results = found
                        busy = false
                        tip = found.isEmpty ? "未识别到二维码 / 条码（圆形小程序码无法离线识别）" : nil
                    }
                }
            }
        }
    }

    private var resultList: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("识别到 \(results.count) 个").font(.caption).foregroundStyle(.secondary)
            ForEach(Array(results.enumerated()), id: \.offset) { _, s in
                HStack(alignment: .top, spacing: 8) {
                    Text(s)
                        .font(.footnote)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button {
                        UIPasteboard.general.string = s
                        showToast("已复制")
                    } label: {
                        Image(systemName: "doc.on.doc").font(.footnote)
                    }
                    .buttonStyle(.borderless)
                }
                .padding(10)
                .background(Theme.cardBg, in: RoundedRectangle(cornerRadius: 10))
            }
        }
    }

    // MARK: - 生成

    @State private var input = ""
    @State private var generated: UIImage?

    private var encodePane: some View {
        ScrollView {
            VStack(spacing: 12) {
                TextField("输入文本或链接", text: $input, axis: .vertical)
                    .lineLimit(2...4)
                    .textFieldStyle(.roundedBorder)

                Button {
                    generated = QrCodeUtil.generate(input)
                    if generated == nil { showToast("请输入内容") }
                } label: {
                    Text("生成二维码")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(Theme.primary, in: RoundedRectangle(cornerRadius: 12))
                }

                if let g = generated {
                    Image(uiImage: g)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: 260)
                        .padding(10)
                        .background(.white, in: RoundedRectangle(cornerRadius: 12))

                    Button {
                        UIImageWriteToSavedPhotosAlbum(g, nil, nil, nil)
                        showToast("已保存到相册")
                    } label: {
                        Label("保存到相册", systemImage: "square.and.arrow.down")
                            .font(.subheadline)
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(16)
        }
    }

    private func showToast(_ t: String) {
        withAnimation { toast = t }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) {
            withAnimation { toast = nil }
        }
    }
}
