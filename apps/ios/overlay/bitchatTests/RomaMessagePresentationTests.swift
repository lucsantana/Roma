// SPDX-License-Identifier: GPL-3.0-or-later
import BitFoundation
import Foundation
import SwiftUI
import Testing
@testable import bitchat

@MainActor
struct RomaMessagePresentationTests {
    @Test func bubbleBodyPreservesContentAndLinksWithoutMixingTranscriptCache() {
        let keychain = MockKeychain()
        let storage = UserDefaults(suiteName: "RomaPresentationTests.\(UUID().uuidString)")!
        let model = ChatViewModel(
            keychain: keychain,
            idBridge: NostrIdentityBridge(keychain: MockKeychainHelper()),
            identityManager: MockIdentityManager(keychain),
            transport: MockTransport(),
            locationManager: LocationChannelManager(storage: storage)
        )
        let text = "Olá 👋 <@sample> [12:34] https://example.org"
        let message = BitchatMessage(sender: "Sample", content: text,
            timestamp: Date(timeIntervalSince1970: 1_700_000_000), isRelay: false, isPrivate: true)
        let transcript = model.formatMessageAsText(message, colorScheme: .light, theme: .matrix)
        let bubble = model.formatMessageAsText(message, colorScheme: .light, theme: .liquidGlass)
        #expect(String(bubble.characters) == text)
        #expect(String(transcript.characters).contains("<@Sample>"))
        #expect(bubble.runs.contains { $0.link?.host == "example.org" })
        #expect(model.formatMessageAsText(message, colorScheme: .light, theme: .matrix) == transcript)
        #expect(String(model.formatMessageAsText(message, colorScheme: .dark, theme: .liquidGlass).characters) == text)
    }
}
