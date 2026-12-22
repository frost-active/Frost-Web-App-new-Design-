// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "FrostCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "FrostCore", targets: ["FrostCore"])],
    targets: [
        .target(name: "FrostCore"),
        .testTarget(name: "FrostCoreTests", dependencies: ["FrostCore"]),
    ]
)
