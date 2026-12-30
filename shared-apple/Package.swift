// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "NeoMusicCore",
    platforms: [
        .iOS(.v18),
    ],
    products: [
        .library(
            name: "NeoMusicCore",
            targets: ["NeoMusicCore"]
        ),
    ],
    targets: [
        .binaryTarget(
            name: "NeoMusicCore",
            path: "build/XCFrameworks/NeoMusicCore.xcframework"
        ),
        .testTarget(
            name: "NeoMusicCoreSwiftTests",
            dependencies: ["NeoMusicCore"],
            path: "swiftTests"
        ),
    ]
)
