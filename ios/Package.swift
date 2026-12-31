// swift-tools-version: 5.9
// 清单查看器 iOS 版 v0.1
// 本 Package 只含与 UI 无关的解析核心（ThswareCore），可在 macOS 上
// `swift build` / `swift test` 验证；SwiftUI App 由 project.yml（XcodeGen）
// 生成 .xcodeproj，App target 直接编译 App/ + Sources/ThswareCore/（同一 module，
// 故 App 源码不写 import ThswareCore）。
import PackageDescription

let package = Package(
    name: "ThswareViewer",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [
        .library(name: "ThswareCore", targets: ["ThswareCore"])
    ],
    targets: [
        .target(
            name: "ThswareCore",
            path: "Sources/ThswareCore",
            linkerSettings: [
                .linkedLibrary("sqlite3"),
                .linkedFramework("Compression")
            ]
        ),
        .testTarget(
            name: "ThswareCoreTests",
            dependencies: ["ThswareCore"],
            path: "Tests/ThswareCoreTests"
        )
    ]
)
