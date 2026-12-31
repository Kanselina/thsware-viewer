import SwiftUI

/// 清单查看器 iOS 版 v0.1（只读）。
/// 解析核心在 Sources/ThswareCore，与本 App 同一 module 编译（见 project.yml）。
@main
struct ThswareViewerApp: App {
    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
