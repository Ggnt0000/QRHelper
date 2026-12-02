import SwiftUI
import PhotosUI
import UIKit

struct BatchView: View {
    @EnvironmentObject private var state: AppState

    private struct Item: Identifiable {
        let id = UUID()
        let image: UIImage
        var status: Int = 0      // 0 待处理 1 处理中 2 完成 3 失败
        var text: String = ""
        var elapsed: Int = 0
    }

    @State private var selection: [PhotosPickerItem] = []
    @State private var items: [Item] = []
    @State private var running = false
    @State private var done = 0
    @State private var detail: Item?

    private let engine = AppState.shared.engine

    var body: some View {
        NavigationStack {
            VStack(spacing: 10) {
                header
                if items.isEmpty {
                    Spacer()
                    VStack(spacing: 10) {
                        Image(systemName: "square.stack.3d.up")
                            .font(.system(size: 40))
                            .foregroundStyle(.tertiary)
                        Text("最多可一次选择 30 张图片").font(.footnote).foregroundStyle(.secondary)
                    }
                    Spacer()
                } else {
                    List {
                        ForEach(items) { it in
                            row(it)
                        }
                        .onDelete { idx in
                            guard !running else { return }
                            items.remove(atOffsets: idx)
                        }
                    }
                    .listStyle(.plain)
                }
            }
            .background(Theme.pageBg)
            .navigationTitle("批量识别")
            .navigationBarTitleDisplayMode(.large)
            .onChange(of: selection) { list in
                guard !list.isEmpty else { return }
                load(list)
            }
            .sheet(item: $detail) { it in
                detailSheet(it)
            }
        }
    }

    private var header: some View {
        VStack(spacing: 8) {
            HStack(spacing: 10) {
                PhotosPicker(selection: $selection, maxSelectionCount: 30, matching: .images) {
                    Label("选择图片", systemImage: "photo.stack")
                        .font(.subheadline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(Theme.primary.opacity(0.45), lineWidth: 1)
                        )
                        .foregroundStyle(Theme.primary)
                }
                .disabled(running)

                Button {
                    start()
                } label: {
                    Text(running ? "\(done)/\(items.count)" : "开始识别")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(items.isEmpty || running ? Color.gray.opacity(0.5) : Theme.primary,
                                    in: RoundedRectangle(cornerRadius: 12))
                }
                .disabled(items.isEmpty || running)
            }

            if !items.isEmpty {
                HStack {
                    Text("共 \(items.count) 张 · 已完成 \(items.filter { $0.status == 2 }.count)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button {
                        copyAll()
                    } label: {
                        Label("复制全部", systemImage: "doc.on.doc")
                            .font(.caption)
                    }
                    .disabled(!items.contains { $0.status == 2 })

                    ShareLink(item: mergedText()) {
                        Label("导出", systemImage: "square.and.arrow.up")
                            .font(.caption)
                    }
                    .disabled(!items.contains { $0.status == 2 })
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
    }

    private func row(_ it: Item) -> some View {
        Button {
            if it.status == 2 { detail = it }
        } label: {
            HStack(spacing: 10) {
                Image(uiImage: it.image)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 48, height: 48)
                    .clipShape(RoundedRectangle(cornerRadius: 8))

                VStack(alignment: .leading, spacing: 3) {
                    Text(it.text.isEmpty ? "待识别" : it.text)
                        .font(.caption)
                        .lineLimit(2)
                        .foregroundStyle(it.text.isEmpty ? .secondary : .primary)
                    if it.status == 2 {
                        Text("\(it.text.count) 字 · \(it.elapsed) ms")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                }
                Spacer()
                if it.status == 2 {
                    Button {
                        UIPasteboard.general.string = it.text
                    } label: {
                        Image(systemName: "doc.on.doc").font(.footnote)
                    }
                    .buttonStyle(.borderless)
                }
                statusIcon(it.status)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private func statusIcon(_ s: Int) -> some View {
        switch s {
        case 1: ProgressView()
        case 2: Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.primary)
        case 3: Image(systemName: "exclamationmark.circle").foregroundStyle(.red)
        default: Image(systemName: "circle.dashed").foregroundStyle(.tertiary)
        }
    }

    private func detailSheet(_ it: Item) -> some View {
        NavigationStack {
            ScrollView {
                Text(it.text)
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
            }
            .navigationTitle("\(it.text.count) 字")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("复制全文") {
                        UIPasteboard.general.string = it.text
                    }
                }
            }
        }
    }

    private func load(_ list: [PhotosPickerItem]) {
        items.removeAll()
        done = 0
        for p in list {
            Task {
                if let data = try? await p.loadTransferable(type: Data.self),
                   let ui = UIImage(data: data) {
                    await MainActor.run { items.append(Item(image: ui)) }
                }
            }
        }
        selection = []
    }

    private func start() {
        running = true
        done = 0
        let mode = state.layoutMode
        let snapshotCount = items.count

        DispatchQueue.global(qos: .userInitiated).async {
            for i in 0..<snapshotCount {
                DispatchQueue.main.async { items[i].status = 1 }
                do {
                    let r = try engine.recognize(items[i].image, mode: mode)
                    DispatchQueue.main.async {
                        items[i].status = 2
                        items[i].text = r.text
                        items[i].elapsed = r.elapsedMs
                        done += 1
                        if state.saveHistory {
                            state.addHistory(
                                HistoryItem(text: r.text, blocks: r.blockCount,
                                            chars: r.text.count, elapsedMs: r.elapsedMs)
                            )
                        }
                    }
                } catch {
                    DispatchQueue.main.async {
                        items[i].status = 3
                        done += 1
                    }
                }
            }
            DispatchQueue.main.async { running = false }
        }
    }

    private func mergedText() -> String {
        var sb = ""
        for (i, it) in items.enumerated() where it.status == 2 {
            sb += "===== 第 \(i + 1) 张 =====\n\(it.text)\n\n"
        }
        return sb
    }

    private func copyAll() {
        let t = mergedText()
        guard !t.isEmpty else { return }
        UIPasteboard.general.string = t
    }
}
