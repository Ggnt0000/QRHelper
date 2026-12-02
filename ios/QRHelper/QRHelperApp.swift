import SwiftUI

@main
struct QRHelperApp: App {
    @StateObject private var state = AppState.shared

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(state)
                .tint(Theme.primary)
        }
    }
}

enum Theme {
    static let primary = Color(red: 0.10, green: 0.42, blue: 0.33)
    static let pageBg = Color(uiColor: .systemGroupedBackground)
    static let cardBg = Color(uiColor: .secondarySystemGroupedBackground)
}

struct RootView: View {
    @EnvironmentObject private var state: AppState
    @State private var tab = 0

    var body: some View {
        TabView(selection: $tab) {
            RecognizeView()
                .tabItem { Label("识别", systemImage: "doc.text.viewfinder") }
                .tag(0)
            BatchView()
                .tabItem { Label("批量", systemImage: "square.stack.3d.up") }
                .tag(1)
            QrView()
                .tabItem { Label("二维码", systemImage: "qrcode.viewfinder") }
                .tag(2)
            HistoryView()
                .tabItem { Label("历史", systemImage: "clock.arrow.circlepath") }
                .tag(3)
        }
    }
}
