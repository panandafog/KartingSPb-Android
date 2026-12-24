// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "KartingAndroid",
    platforms: [.macOS(.v14)],
    products: [.library(name: "KartingAndroid", type: .dynamic, targets: ["KartingAndroid"])],
    dependencies: [.package(url: "https://github.com/panandafog/KartingCore.git", exact: "0.14.1")],
    targets: [
        .target(name: "Bridge"),
        .target(name: "KartingAndroid", dependencies: ["Bridge", "KartingCore"])
    ]
)
