import Foundation
import SwiftUI

/// 一条历史记录
struct HistoryItem: Identifiable, Codable, Equatable {
    let id: UUID
    let text: String
    let createdAt: Date
    let blocks: Int
    let chars: Int
    let elapsedMs: Int

    init(id: UUID = UUID(), text: String, createdAt: Date = Date(), blocks: Int, chars: Int, elapsedMs: Int) {
        self.id = id
        self.text = text
        self.createdAt = createdAt
        self.blocks = blocks
        self.chars = chars
        self.elapsedMs = elapsedMs
    }
}

/// 全局状态：排版模式、是否保存历史、历史列表
final class AppState: ObservableObject {

    static let shared = AppState()

    private let prefs = UserDefaults.standard
    private let historyKey = "umi_history_v1"
    private let maxHistory = 200

    let engine = OcrEngine()

    @Published var layoutMode: LayoutMode {
        didSet { prefs.set(layoutMode.rawValue, forKey: "layout_mode") }
    }

    @Published var saveHistory: Bool {
        didSet { prefs.set(saveHistory, forKey: "save_history") }
    }

    @Published var history: [HistoryItem] = []

    private init() {
        let saved = prefs.object(forKey: "layout_mode") as? Int ?? LayoutMode.singlePara.rawValue
        layoutMode = LayoutMode(rawValue: saved) ?? .singlePara
        saveHistory = prefs.object(forKey: "save_history") as? Bool ?? true
        loadHistory()
    }

    func addHistory(_ item: HistoryItem) {
        guard saveHistory else { return }
        history.insert(item, at: 0)
        if history.count > maxHistory {
            history = Array(history.prefix(maxHistory))
        }
        persist()
    }

    func removeHistory(at offsets: IndexSet) {
        history.remove(atOffsets: offsets)
        persist()
    }

    func clearHistory() {
        history.removeAll()
        persist()
    }

    private func loadHistory() {
        guard let data = prefs.data(forKey: historyKey) else { return }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        history = (try? decoder.decode([HistoryItem].self, from: data)) ?? []
    }

    private func persist() {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        if let data = try? encoder.encode(history) {
            prefs.set(data, forKey: historyKey)
        }
    }
}
