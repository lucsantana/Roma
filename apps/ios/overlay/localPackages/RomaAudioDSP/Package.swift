// swift-tools-version: 5.9
import PackageDescription
let package = Package(
    name: "RomaAudioDSP",
    products: [.library(name: "RomaAudioDSP", targets: ["RomaAudioDSP"])],
    targets: [.target(name: "RomaAudioDSP", path: "Sources", publicHeadersPath: "include")],
    cxxLanguageStandard: .cxx17
)
