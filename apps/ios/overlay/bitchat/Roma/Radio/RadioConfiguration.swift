// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import MeshtasticProtobufs

struct RadioEdit {
    var owner: User?
    var lora: Config.LoRaConfig?
    var channels: [Channel] = []

    var commands: [AdminMessage] {
        var messages: [AdminMessage] = []
        if let owner { var m = AdminMessage(); m.setOwner = owner; messages.append(m) }
        for channel in channels { var m = AdminMessage(); m.setChannel = channel; messages.append(m) }
        if let lora {
            var config = Config(); config.lora = lora
            var m = AdminMessage(); m.setConfig = config; messages.append(m)
        }
        guard !messages.isEmpty else { return [] }
        var begin = AdminMessage(); begin.beginEditSettings = true
        var commit = AdminMessage(); commit.commitEditSettings = true
        return [begin] + messages + [commit]
    }

    func verification(owner actualOwner: User?, lora actualLoRa: Config.LoRaConfig?, channels actualChannels: [Int32: Channel]) -> String {
        var results: [(String, Bool)] = []
        if let owner { results.append(("Identidade", actualOwner?.longName == owner.longName && actualOwner?.shortName == owner.shortName)) }
        if let lora { results.append(("LoRa", actualLoRa.map { RadioChannelLink.parameters($0) == RadioChannelLink.parameters(lora) } ?? false)) }
        for channel in channels {
            let actual = actualChannels[channel.index]
            let same = channel.role == .disabled ? actual == nil || actual?.role == .disabled :
                actual?.role == channel.role && actual?.settings == channel.settings
            results.append(("Canal \(channel.index)", same))
        }
        let confirmed = results.filter(\.1).map(\.0).joined(separator: ", ")
        let pending = results.filter { !$0.1 }.map(\.0).joined(separator: ", ")
        return [confirmed.isEmpty ? nil : "Confirmado: \(confirmed)", pending.isEmpty ? nil : "Confira no rádio: \(pending)"].compactMap { $0 }.joined(separator: "\n")
    }
}

enum RadioChannelLink {
    static let host = "meshtastic.org"

    static func decode(_ text: String) throws -> ChannelSet {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard value.utf8.count <= 4096, let url = URLComponents(string: value), url.scheme == "https",
              url.host == host, url.user == nil, url.password == nil, url.port == nil,
              ["/d", "/d/", "/e", "/e/"].contains(url.path), let fragment = url.fragment,
              fragment.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || "-_=".contains($0)) }) else { throw RadioEditError("Link Meshtastic inválido.") }
        var data = fragment.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        data += String(repeating: "=", count: (4 - data.count % 4) % 4)
        guard let bytes = Foundation.Data(base64Encoded: data) else { throw RadioEditError("Link Meshtastic inválido.") }
        let set = try ChannelSet(serializedBytes: bytes)
        guard (1...8).contains(set.settings.count), set.settings.allSatisfy(valid),
              Set(set.settings.map { $0.name.lowercased() }).count == set.settings.count else {
            throw RadioEditError("O link contém canais inválidos ou repetidos.")
        }
        if set.hasLoraConfig { try validateLoRa(set.loraConfig) }
        return set
    }

    static func encode(channels: [Channel], lora: Config.LoRaConfig) throws -> String {
        var set = ChannelSet()
        set.settings = channels.sorted { $0.index < $1.index }.filter { $0.role != .disabled }.map(\.settings)
        guard !set.settings.isEmpty else { throw RadioEditError("Não há canais para compartilhar.") }
        set.loraConfig = copyNetwork(from: lora, to: Config.LoRaConfig())
        let base64 = try set.serializedData().base64EncodedString()
            .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
        return "https://\(host)/e/#\(base64)"
    }

    static func edit(_ set: ChannelSet, replacing: Bool, installed: [Int32: Channel], lora: Config.LoRaConfig) throws -> RadioEdit {
        var changes: [Channel] = []
        if replacing {
            let maxSlot = max(installed.keys.max() ?? 0, Int32(set.settings.count - 1))
            for i in 0...maxSlot {
                var target = Channel(); target.index = i
                if Int(i) < set.settings.count {
                    target.role = i == 0 ? .primary : .secondary; target.settings = set.settings[Int(i)]
                }
                if target.role != .disabled || installed[i]?.role != nil && installed[i]?.role != .disabled {
                    if target != installed[i] { changes.append(target) }
                }
            }
            let imported = set.hasLoraConfig ? copyNetwork(from: set.loraConfig, to: lora) : lora
            return RadioEdit(lora: imported == lora ? nil : imported, channels: changes)
        }
        if set.hasLoraConfig, airParameters(set.loraConfig) != airParameters(lora) {
            throw RadioEditError("O LoRa do link difere do rádio. Revise ou use Substituir.")
        }
        let used = Set(installed.values.filter { $0.role != .disabled }.map { $0.settings.name.lowercased() })
        guard set.settings.allSatisfy({ !$0.name.isEmpty && !used.contains($0.name.lowercased()) }) else {
            throw RadioEditError("O rádio já tem um canal com esse nome ou o link contém o canal padrão.")
        }
        let slots = (1...7).map(Int32.init).filter { installed[$0] == nil || installed[$0]?.role == .disabled }
        guard slots.count >= set.settings.count else { throw RadioEditError("O rádio não tem slots livres suficientes.") }
        for (slot, settings) in zip(slots, set.settings) {
            var channel = Channel(); channel.index = slot; channel.role = .secondary; channel.settings = settings
            changes.append(channel)
        }
        return RadioEdit(channels: changes)
    }

    static func valid(_ settings: ChannelSettings) -> Bool {
        settings.name.utf8.count <= 11 && !settings.name.contains("\0") &&
            [0, 1, 16, 32].contains(settings.psk.count) && (settings.psk.count != 1 || settings.psk[0] <= 10)
    }

    static func validateLoRa(_ config: Config.LoRaConfig) throws {
        guard Config.LoRaConfig.RegionCode.allCases.contains(config.region),
              Config.LoRaConfig.ModemPreset.allCases.contains(config.modemPreset),
              config.hopLimit <= 7, config.frequencyOffset.isFinite, config.overrideFrequency.isFinite else {
            throw RadioEditError("Parâmetros LoRa inválidos ou incompatíveis.")
        }
    }

    private static func copyNetwork(from source: Config.LoRaConfig, to current: Config.LoRaConfig) -> Config.LoRaConfig {
        var value = current
        value.region = source.region; value.usePreset = source.usePreset; value.modemPreset = source.modemPreset
        value.bandwidth = source.bandwidth; value.spreadFactor = source.spreadFactor; value.codingRate = source.codingRate
        value.frequencyOffset = source.frequencyOffset; value.overrideFrequency = source.overrideFrequency
        value.channelNum = source.channelNum; value.hopLimit = source.hopLimit
        return value
    }

    static func parameters(_ value: Config.LoRaConfig) -> [String: String] {
        var fields = airParameters(value)
        fields["Saltos"] = String(value.hopLimit)
        return fields
    }

    private static func airParameters(_ value: Config.LoRaConfig) -> [String: String] {
        var fields = ["Região": String(describing: value.region), "Perfil": value.usePreset ? String(describing: value.modemPreset) : "Personalizado",
                      "Ajuste de frequência": String(value.frequencyOffset), "Frequência manual": String(value.overrideFrequency), "Slot de frequência": String(value.channelNum)]
        if !value.usePreset {
            fields["Largura de banda"] = String(value.bandwidth)
            fields["Fator de espalhamento"] = String(value.spreadFactor)
            fields["Taxa de codificação"] = String(value.codingRate)
        }
        return fields
    }
}

struct RadioEditError: LocalizedError {
    let errorDescription: String?
    init(_ detail: String) { errorDescription = detail }
}
