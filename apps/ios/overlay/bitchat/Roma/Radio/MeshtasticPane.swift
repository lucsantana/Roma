// SPDX-License-Identifier: GPL-3.0-or-later
import CoreBluetooth
import SwiftUI

struct MeshtasticPane: View {
    @ObservedObject var radio: MeshtasticSession
    @State private var selected: String?
    @State private var draft = ""
    @State private var channel: UInt32 = 0
    @Environment(\.colorScheme) private var scheme

    private var connecting: Bool { radio.ready || radio.state == "Conectando" || radio.state == "Carregando configuração" }

    var body: some View {
        VStack(spacing: 10) {
            if let selected { thread(selected) } else { overview }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity).padding(.bottom, 8)
        .onAppear { if let thread = radio.requestedThread { open(thread); radio.requestedThread = nil } }
        .onChange(of: radio.requestedThread) { thread in if let thread { open(thread); radio.requestedThread = nil } }
    }

    private var statusCard: some View {
        HStack(spacing: 14) {
            RomaGlyph(.lora, size: 24).foregroundStyle(RomaPalette.accent(scheme))
                .frame(width: 48, height: 48).background(RomaPalette.outgoing(scheme), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            VStack(alignment: .leading, spacing: 3) {
                Text(radio.radioName).font(.headline).lineLimit(1)
                HStack(spacing: 6) {
                    Circle().fill(radio.ready ? RomaPalette.status(scheme) : RomaPalette.muted(scheme)).frame(width: 8, height: 8)
                    Text(radio.state).font(.footnote).foregroundStyle(radio.ready ? RomaPalette.status(scheme) : RomaPalette.muted(scheme))
                }
            }
            Spacer(minLength: 8)
            if connecting {
                Button("Desconectar") { radio.disconnect(); selected = nil }.font(.subheadline.weight(.semibold))
            } else {
                Button(radio.scanning ? "Buscando…" : "Buscar rádio") { selected = nil; draft = ""; radio.scan() }
                    .font(.subheadline.weight(.semibold)).disabled(radio.scanning)
            }
        }
        .padding(16)
        .background(RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .padding(.horizontal, 16)
    }

    private var overview: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                statusCard
                if let error = radio.error {
                    Text(error).font(.footnote).foregroundStyle(RomaPalette.accent(scheme)).padding(.horizontal, 20).padding(.top, 8)
                        .accessibilityLabel("Erro: \(error)")
                }
                if !radio.radios.isEmpty {
                    RomaSectionHeader(title: "Rádios encontrados")
                    RomaCard {
                        ForEach(radio.radios, id: \.identifier) { device in
                            RomaRow(icon: .lora, title: device.name ?? "Meshtastic", subtitle: "Toque para conectar", chevron: true, action: { radio.connect(device) })
                        }
                    }
                }
                #if os(macOS)
                if !connecting { usbRadios }
                #endif
                if !radio.threads.isEmpty {
                    RomaSectionHeader(title: "Conversas no rádio")
                    RomaCard {
                        ForEach(radio.threads) { item in
                            Button { open(item.id) } label: {
                                HStack(spacing: 14) {
                                    RomaAvatar(name: item.name, size: 44, muted: true)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(item.name).font(.body.weight(item.unread ? .bold : .semibold)).lineLimit(1)
                                        Text(item.last.text).font(.subheadline).foregroundStyle(RomaPalette.muted(scheme)).lineLimit(1)
                                    }
                                    Spacer(minLength: 8)
                                    VStack(alignment: .trailing, spacing: 6) {
                                        Text(item.last.date.formatted(date: .omitted, time: .shortened)).font(.caption)
                                            .foregroundStyle(item.unread ? RomaPalette.accent(scheme) : RomaPalette.muted(scheme))
                                        if item.unread { Circle().fill(RomaPalette.accent(scheme)).frame(width: 10, height: 10) }
                                    }
                                }.padding(.horizontal, 16).padding(.vertical, 10).contentShape(Rectangle())
                            }.buttonStyle(.plain)
                        }
                    }
                }
                if radio.ready {
                    RomaSectionHeader(title: "Canais")
                    RomaCard {
                        ForEach(radio.channels.keys.sorted(), id: \.self) { id in
                            RomaRow(icon: .channels, title: radio.channels[id] ?? "Canal \(id)", chevron: true, action: { open("c:\(id)") })
                        }
                    }
                    RomaSectionHeader(title: "Nós da rede")
                    RomaCard {
                        ForEach(radio.nodes) { node in
                            RomaRow(icon: .user, title: node.name, chevron: true, action: { open("n:\(node.id)") })
                        }
                    }
                    RomaSectionHeader(title: "Canal para mensagens individuais")
                    Picker("Canal para mensagens individuais", selection: $channel) {
                        ForEach(radio.channels.keys.sorted(), id: \.self) { id in Text(radio.channels[id] ?? "Canal \(id)").tag(id) }
                    }
                    .pickerStyle(.menu).padding(.horizontal, 20)
                    .onAppear { channel = radio.channels.keys.sorted().first ?? 0 }
                    Text(radio.radioSettings).font(.footnote).foregroundStyle(RomaPalette.muted(scheme)).padding(.horizontal, 20).padding(.top, 4)
                }
                VStack(alignment: .leading, spacing: 8) {
                    Text("Conecte um rádio com firmware Meshtastic e aceite o pareamento Bluetooth se solicitado. Para conversar por LoRa, os rádios precisam de configurações compatíveis e antenas adequadas.")
                    Text("Mensagens individuais exigem PKI Meshtastic; se faltarem chaves, o envio falha. Canais usam a proteção configurada no rádio. Envio ao rádio, ACK da rede e leitura são estados diferentes. Esta integração não faz ponte automática com as conversas Bluetooth.")
                }
                .font(.footnote).foregroundStyle(RomaPalette.muted(scheme)).padding(20)
            }
        }
    }

    #if os(macOS)
    /// On a Mac the radio is usually plugged in by USB: always available, no pairing and no Bluetooth range limit.
    private var usbRadios: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                RomaSectionHeader(title: "Rádios USB")
                Button { radio.refreshSerialPorts() } label: {
                    RomaGlyph(.refresh, size: 18).foregroundStyle(RomaPalette.muted(scheme)).frame(width: 36, height: 36)
                }
                .buttonStyle(.plain).help("Atualizar lista").accessibilityLabel("Atualizar rádios USB").padding(.trailing, 16).padding(.top, 14)
            }
            RomaCard {
                if radio.serialPorts.isEmpty {
                    RomaRow(icon: .plugs, title: "Nenhum rádio USB encontrado",
                            subtitle: "Ligue o rádio Meshtastic ao Mac com um cabo de dados USB e toque em atualizar.")
                } else {
                    ForEach(radio.serialPorts, id: \.self) { port in
                        RomaRow(icon: .plugs, title: (port as NSString).lastPathComponent, subtitle: "Clique para conectar por USB", chevron: true,
                                action: { selected = nil; draft = ""; radio.connectSerial(port) })
                        if port != radio.serialPorts.last { RomaRowDivider() }
                    }
                }
            }
        }
        .onAppear { radio.refreshSerialPorts() }
    }
    #endif

    private func thread(_ selected: String) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                Button { self.selected = nil } label: {
                    HStack(spacing: 2) { RomaGlyph(.back, size: 20); Text("Rádio") }.frame(minHeight: 44)
                }
                Spacer()
                Text(radio.title(selected)).font(.headline).lineLimit(1)
                Spacer()
                Color.clear.frame(width: 60, height: 1)
            }.padding(.horizontal, 12)
            if let error = radio.error { Text(error).font(.footnote).foregroundStyle(RomaPalette.accent(scheme)).padding(.horizontal, 20) }
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(radio.messages.filter { $0.thread == selected }) { message in
                            HStack {
                                if message.outgoing { Spacer(minLength: 48) }
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(message.text).textSelection(.enabled)
                                    Text("\(message.date.formatted(date: .omitted, time: .shortened)) · \(message.status)")
                                        .font(.caption2).foregroundStyle(RomaPalette.muted(scheme))
                                }
                                .padding(.horizontal, 12).padding(.vertical, 9)
                                .background(message.outgoing ? RomaPalette.outgoing(scheme) : RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                                .accessibilityElement(children: .combine)
                                if !message.outgoing { Spacer(minLength: 48) }
                            }.id(message.id)
                        }
                    }.padding(.horizontal, 16).padding(.vertical, 12)
                }.onAppear {
                    if let last = radio.messages.last(where: { $0.thread == selected }) { proxy.scrollTo(last.id, anchor: .bottom) }
                }.onChange(of: radio.messages.last?.id) { _ in
                    radio.markRead(selected)
                    if let last = radio.messages.last(where: { $0.thread == selected }) { withAnimation { proxy.scrollTo(last.id, anchor: .bottom) } }
                }
            }
            HStack(alignment: .bottom, spacing: 8) {
                HStack(alignment: .bottom) {
                    TextField("Mensagem por LoRa", text: $draft, axis: .vertical).lineLimit(1...4).padding(.vertical, 11)
                    Text("\(draft.utf8.count)/200").font(.caption.monospacedDigit())
                        .foregroundStyle(draft.utf8.count > 200 ? RomaPalette.accent(scheme) : RomaPalette.muted(scheme)).padding(.bottom, 13)
                }
                .padding(.horizontal, 14)
                .background(RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(RomaPalette.divider(scheme)))
                let disabled = !radio.ready || draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || draft.utf8.count > 200
                Button {
                    radio.send(draft, thread: selected, channel: selected.hasPrefix("c:") ? (UInt32(selected.dropFirst(2)) ?? channel) : channel)
                    if radio.error == nil { draft = "" }
                } label: {
                    RomaGlyph(.send).foregroundStyle(RomaPalette.onAccent(scheme)).frame(width: 44, height: 44)
                        .background(RomaPalette.accent(scheme), in: Circle())
                }
                .disabled(disabled).opacity(disabled ? 0.45 : 1)
                .accessibilityLabel("Enviar por Meshtastic")
            }.padding(.horizontal, 12).padding(.vertical, 8)
        }
    }

    private func open(_ thread: String) { selected = thread; draft = ""; radio.markRead(thread) }
}
