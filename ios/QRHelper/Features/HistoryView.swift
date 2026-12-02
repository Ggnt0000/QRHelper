import SwiftUI
import UIKit

struct HistoryView: View {
    @EnvironmentObject private var state: AppState
    @State private var selected: HistoryItem?

    var body: some View {
        NavigationStack {
            Group {
                if state.history.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "clock")
                            .font(.system(size: 40))
                            .foregroundStyle(.tertiary)
                        Text("暂无历史记录").font(.headline)
                        Text("识别完成后会自动保存在这里")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        ForEach(state.history) { item in
                            Button {
                                selected = item
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(item.text)
                                        .font(.footnote)
                                        .lineLimit(2)
                                        .foregroundStyle(.primary)
                                    Text("\(timeText(item.createdAt)) · \(item.chars) 字 · \(item.elapsedMs) ms")
                                        .font(.caption2)
                                        .foregroundStyle(.tertiary)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                        .onDelete { state.removeHistory(at: $0) }
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("历史记录")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    if !state.history.isEmpty {
                        Menu {
                            Button("清空全部", role: .destructive) {
                                state.clearHistory()
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                        }
                    }
                }
            }
            .sheet(item: $selected) { item in
                NavigationStack {
                    ScrollView {
                        Text(item.text)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(16)
                    }
                    .navigationTitle("\(item.chars) 字")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) {
                            Button("复制") {
                                UIPasteboard.general.string = item.text
                            }
                        }
                    }
                }
            }
        }
    }

    private func timeText(_ d: Date) -> String {
        let f = DateFormatter()
        f.dateFormat = "MM-dd HH:mm"
        return f.string(from: d)
    }
}
