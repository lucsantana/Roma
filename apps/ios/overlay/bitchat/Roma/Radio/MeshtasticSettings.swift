// SPDX-License-Identifier: GPL-3.0-or-later
import CoreBluetooth
import Foundation
import MeshtasticProtobufs
import SwiftUI

struct MeshtasticSettings: View {
    @ObservedObject var radio: MeshtasticSession
    @Environment(\.scenePhase) private var phase
    @State private var editor: Editor?
    @State private var sharedURL: URL?
    @State private var considerSharing = false
    @State private var notice: String?

    private enum Editor: Identifiable {
        case identity, lora, channels, importLink
        var id: String { String(describing: self) }
    }

    var body: some View {
        List {
            Section("Mensagens") {
                Toggle("Enviar textos em partes", isOn: Binding(get: { radio.multiple }, set: radio.setMultiple))
            }
            Section("Rádio Bluetooth") {
                Text(radio.state)
                if radio.ready || ["Conectando", "Carregando configuração", "Conferindo configuração"].contains(radio.state) {
                    Button("Desconectar") { radio.disconnect() }
                    if !radio.adminBusy { Button("Trocar rádio") { radio.disconnect(); radio.scan() } }
                } else {
                    if radio.needsReview { Button("Reconectar para conferir") { radio.reconnectForReview() } }
                    Button(radio.scanning ? "Buscando…" : "Buscar rádio") { radio.scan() }.disabled(radio.scanning)
                }
                ForEach(radio.radios, id: \.identifier) { device in
                    Button(device.name ?? "Meshtastic") { radio.connect(device) }
                }
                if let status = radio.adminStatus { Text(status).font(.footnote) }
                if let error = radio.error { Text(error).foregroundStyle(.red) }
                if let notice { Text(notice).foregroundStyle(.red) }
            }
            if radio.ready {
                Section("Configuração do rádio") {
                    Button("Identidade") { editor = .identity }.disabled(!radio.canEdit || radio.owner == nil)
                    Button("Região, perfil LoRa e saltos") { editor = .lora }.disabled(!radio.canEdit || radio.lora == nil)
                    Button("Gerenciar canais") { editor = .channels }.disabled(!radio.canEdit || radio.lora == nil)
                    Button("Importar QR ou link") { editor = .importLink }.disabled(!radio.canEdit || radio.lora == nil)
                    Button("Compartilhar canais") { considerSharing = true }.disabled(radio.adminBusy || radio.lora == nil)
                }
            }
        }
        .sheet(item: $editor) { editor in
            switch editor {
            case .identity, .lora, .channels, .importLink:
                RadioEditSheet(radio: radio, section: editor.id)
            }
        }
        .confirmationDialog("Compartilhar canais e chaves?", isPresented: $considerSharing, titleVisibility: .visible) {
            Button("Mostrar QR e link") {
                guard let lora = radio.lora else { return }
                do { sharedURL = URL(string: try RadioChannelLink.encode(channels: Array(radio.editableChannels.values), lora: lora)) }
                catch { notice = error.localizedDescription }
            }
        } message: { Text("O QR e o link podem conter as chaves de todos os canais ativos.") }
        .sheet(isPresented: Binding(get: { sharedURL != nil }, set: { if !$0 { sharedURL = nil } })) {
            if let url = sharedURL {
                ScrollView {
                    VStack(spacing: 16) {
                        Text("Canais e chaves Meshtastic").font(.headline)
                        QRCodeImage(data: url.absoluteString, size: 240).accessibilityLabel("QR secreto dos canais Meshtastic")
                        ShareLink(item: url) { Label("Compartilhar link", systemImage: "square.and.arrow.up") }
                        Button("Concluir") { sharedURL = nil }
                    }.padding(20)
                }
            }
        }
        .onChange(of: radio.ready) { if !$0 { editor = nil; sharedURL = nil; considerSharing = false } }
        .onChange(of: phase) { if $0 == .background { editor = nil; sharedURL = nil; considerSharing = false } }
    }
}

private struct RadioEditSheet: View {
    @ObservedObject var radio: MeshtasticSession
    let section: String
    @Environment(\.dismiss) private var dismiss
    @State private var revision = 0
    @State private var longName = ""
    @State private var shortName = ""
    @State private var region = Config.LoRaConfig.RegionCode.unset
    @State private var preset: Config.LoRaConfig.ModemPreset?
    @State private var hops = 3
    @State private var index: Int32 = 0
    @State private var channelName = ""
    @State private var channelEnabled = true
    @State private var changeKey = false
    @State private var psk = ""
    @State private var link = ""
    @State private var scan = false
    @State private var imported: ChannelSet?
    @State private var replacing = false
    @State private var confirmation: EditConfirmation?
    @State private var error: String?

    private struct EditConfirmation: Identifiable {
        let id = UUID()
        let edit: RadioEdit
        let text: String
    }

    var body: some View {
        NavigationStack {
            Form {
                if section == "identity" {
                    TextField("Nome longo", text: $longName)
                    TextField("Nome curto", text: $shortName)
                } else if section == "lora" {
                    Picker("Região", selection: $region) {
                        ForEach(Config.LoRaConfig.RegionCode.allCases, id: \.self) { Text(String(describing: $0)).tag($0) }
                    }
                    Picker("Perfil", selection: $preset) {
                        if radio.lora?.usePreset == false { Text("Personalizado atual").tag(Config.LoRaConfig.ModemPreset?.none) }
                        ForEach(Config.LoRaConfig.ModemPreset.allCases, id: \.self) { Text(String(describing: $0)).tag(Optional($0)) }
                    }
                    Stepper("Saltos: \(hops)", value: $hops, in: 0...7)
                } else if section == "channels" {
                    Picker("Slot", selection: $index) {
                        ForEach(0..<8, id: \.self) { i in
                            Text("Slot \(i) · \(radio.channels[UInt32(i)] ?? "Desativado")").tag(Int32(i))
                        }
                    }.onChange(of: index) { _ in fillChannel() }
                    if index != 0 { Toggle("Canal ativo", isOn: $channelEnabled) }
                    if channelEnabled {
                        TextField("Nome do canal", text: $channelName)
                        Toggle("Alterar chave", isOn: $changeKey)
                        if changeKey {
                            SecureField("Chave Base64 (vazio desativa)", text: $psk)
                            Button("Gerar chave de 256 bits") { psk = AudioEnvelope.newKey() }
                        }
                    }
                } else {
                    TextField("Cole o link oficial do Meshtastic", text: $link)
                        .autocorrectionDisabled().onChange(of: link) { _ in imported = nil }
                    Button("Ler QR") { scan = true }
                    Button("Prévia do link") { decode() }.disabled(link.isEmpty)
                    if let imported {
                        Picker("Importação", selection: $replacing) {
                            Text("Adicionar").tag(false)
                            Text("Substituir").tag(true)
                        }.pickerStyle(.segmented)
                        ForEach(imported.settings.indices, id: \.self) { i in
                            Text(imported.settings[i].name.isEmpty ? "Canal padrão" : imported.settings[i].name)
                        }
                        if imported.hasLoraConfig {
                            let values = RadioChannelLink.parameters(imported.loraConfig)
                            ForEach(values.keys.sorted(), id: \.self) { Text("\($0): \(values[$0] ?? "")") }
                        }
                    }
                }
                if let error { Text(error).foregroundStyle(.red) }
                Button(section == "importLink" ? "Revisar importação" : "Revisar alterações") { prepare() }
                    .disabled(section == "importLink" && imported == nil)
            }
            .navigationTitle(section == "identity" ? "Identidade" : section == "lora" ? "LoRa" : "Canais")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Voltar") { dismiss() } } }
            .onAppear {
                revision = radio.configRevision
                longName = radio.owner?.longName ?? ""; shortName = radio.owner?.shortName ?? ""
                if let lora = radio.lora {
                    region = lora.region; preset = lora.usePreset ? lora.modemPreset : nil; hops = Int(min(7, lora.hopLimit))
                }
                fillChannel()
            }
            .sheet(isPresented: $scan) {
                VStack {
                    CameraScannerView(isActive: scan, onUnavailable: { error = "Câmera indisponível. Cole o link."; scan = false }) { value in
                        scan = false; link = value
                    }.frame(height: 320)
                    Button("Cancelar") { scan = false }
                }.padding()
            }
            .sheet(item: $confirmation) { item in
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        Text("Aplicar no rádio?").font(.title2.bold())
                        Text(item.text)
                        Button("Aplicar alterações", role: .destructive) {
                            radio.applyEdit(item.edit, revision: revision)
                            confirmation = nil; dismiss()
                        }.buttonStyle(.borderedProminent)
                        Button("Voltar") { confirmation = nil }
                    }.padding(24).frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
    }

    private func fillChannel() {
        let channel = radio.editableChannels[index]
        channelName = channel?.settings.name ?? ""
        channelEnabled = index == 0 || (channel != nil && channel?.role != .disabled)
        changeKey = false; psk = ""
    }

    private func decode() {
        do { imported = try RadioChannelLink.decode(link); replacing = false; error = nil }
        catch { self.error = "O link não pôde ser importado. Verifique o formato e os canais." }
    }

    private func prepare() {
        do {
            var edit = RadioEdit()
            switch section {
            case "identity":
                let names = [longName, shortName].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                guard !names[0].isEmpty, !names[1].isEmpty, !names.contains(where: { $0.contains("\0") }),
                      names[0].utf8.count <= 39, names[1].utf8.count <= 4, let current = radio.owner else {
                    throw RadioEditError("Use até 39 bytes para o nome longo e até 4 para o nome curto.")
                }
                var owner = User(); owner.longName = names[0]; owner.shortName = names[1]; owner.isLicensed = current.isLicensed
                if owner.longName != current.longName || owner.shortName != current.shortName { edit.owner = owner }
            case "lora":
                guard var lora = radio.lora, region != .unset else { throw RadioEditError("Escolha a região de operação.") }
                lora.region = region; lora.hopLimit = UInt32(hops)
                if let preset { lora.usePreset = true; lora.modemPreset = preset }
                try RadioChannelLink.validateLoRa(lora)
                if lora != radio.lora { edit.lora = lora }
            case "channels":
                var channel = radio.editableChannels[index] ?? Channel()
                channel.index = index; channel.role = index == 0 ? .primary : channelEnabled ? .secondary : .disabled
                if channelEnabled {
                    var settings = channel.settings
                    settings.name = channelName.trimmingCharacters(in: .whitespacesAndNewlines)
                    if changeKey {
                        guard let decoded = Foundation.Data(base64Encoded: psk) else { throw RadioEditError("Chave Base64 inválida.") }
                        settings.psk = decoded
                    }
                    guard RadioChannelLink.valid(settings), index == 0 || !settings.name.isEmpty,
                          !radio.editableChannels.values.contains(where: { $0.index != index && $0.role != .disabled && $0.settings.name.lowercased() == settings.name.lowercased() }) else {
                        throw RadioEditError("Use um nome único de até 11 bytes e uma chave Meshtastic válida.")
                    }
                    channel.settings = settings
                }
                if channel != radio.editableChannels[index] { edit.channels = [channel] }
            default:
                guard let imported, let lora = radio.lora else { return }
                edit = try RadioChannelLink.edit(imported, replacing: replacing, installed: radio.editableChannels, lora: lora)
            }
            guard !edit.commands.isEmpty else { error = "Nenhuma alteração."; return }
            var lines = edit.channels.map { "Slot \($0.index): \($0.role == .disabled ? "Desativar" : $0.settings.name.isEmpty ? "Canal padrão" : $0.settings.name)" }
            if let owner = edit.owner { lines.append("Identidade: \(owner.longName) · \(owner.shortName)") }
            if let lora = edit.lora {
                let old = radio.lora.map(RadioChannelLink.parameters) ?? [:]
                let new = RadioChannelLink.parameters(lora)
                for field in Set(old.keys).union(new.keys).sorted() where old[field] != new[field] {
                    lines.append("\(field): \(old[field] ?? "—") → \(new[field] ?? "—")")
                }
            }
            lines.append("O rádio pode reiniciar. Reconecte o mesmo rádio para conferir as alterações.")
            confirmation = EditConfirmation(edit: edit, text: lines.joined(separator: "\n"))
        } catch { self.error = error.localizedDescription }
    }
}
