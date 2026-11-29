// SPDX-License-Identifier: GPL-3.0-or-later
import UIKit
import Testing
@testable import bitchat

@MainActor
struct RomaPrivacyScreenTests {
    @Test func coverColorsAreOpaqueInBothAppearances() throws {
        let color = try #require(UIColor(named: "RomaLaunchBackground", in: Bundle(for: PrivacyScreen.self), compatibleWith: nil))
        for appearance in [UIUserInterfaceStyle.light, .dark] {
            let resolved = color.resolvedColor(with: UITraitCollection(userInterfaceStyle: appearance))
            #expect(resolved.cgColor.alpha == 1)
        }
    }
}
