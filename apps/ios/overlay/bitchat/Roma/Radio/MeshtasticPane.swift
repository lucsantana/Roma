// SPDX-License-Identifier: GPL-3.0-or-later
import CoreBluetooth
import SwiftUI

struct MeshtasticPane: View {
    @ObservedObject var radio: MeshtasticSession
    @State private var selected: String?
    @State private var draft = ""
    @State private var channel: UInt32 = 0
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        VStack(spacing: 12) {
            HStack {
                VStack(alignment: .leading) {
                    Text(radio.radioName).font(.headline)
                    Text(radio.state).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if radio.ready || radio.state == "Conectando" || radio.state == "Carregando configuração" {
                    Button("Desconectar") { radio.disconnect(); selected = nil }
                } else { Button(radio.scanning ? "Buscando…" : "Buscar rádio") { selected = nil; draft = ""; radio.scan() }.disabled(radio.scanning) }
            }.padding(.horizontal, 20)
            if let error = radio.error { Text(error).font(.caption).foregroundStyle(.red).padding(.horizontal, 20).accessibilityLabel("Erro: \(error)") }
            if let selected {
                HStack {
                    Button { self.selected = nil } label: { Label("Conversas", systemImage: "chevron.left") }
                    Spacer(); Text(radio.title(selected)).font(.headline).lineLimit(1)
                }.padding(.horizontal, 20)
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(radio.messages.filter { $0.thread == selected }) { message in
                                HStack {
                                    if message.outgoing { Spacer(minLength: 40) }
                                    VStack(alignment: .leading, spacing: 5) {
                                        Text(message.text).textSelection(.enabled)
                                        Text(message.date, style: .time).font(.caption2).foregroundStyle(.secondary)
                                        Text(message.status).font(.caption2).foregroundStyle(.secondary)
                                    }.padding(12).background(message.outgoing ? RomaPalette.outgoing(scheme) : RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 16))
                                    if !message.outgoing { Spacer(minLength: 40) }
                                }.id(message.id)
                            }
                        }.padding(.horizontal, 20)
                    }.onAppear {
                        if let last = radio.messages.last(where: { $0.thread == selected }) { proxy.scrollTo(last.id, anchor: .bottom) }
                    }.onChange(of: radio.messages.last?.id) { _ in
                        radio.markRead(selected)
                        if let last = radio.messages.last(where: { $0.thread == selected }) { withAnimation { proxy.scrollTo(last.id, anchor: .bottom) } }
                    }
                }
                HStack {
                    TextField("Mensagem (até 200 bytes)", text: $draft, axis: .vertical).lineLimit(1...4)
                    Button {
                        radio.send(draft, thread: selected, channel: selected.hasPrefix("c:") ? (UInt32(selected.dropFirst(2)) ?? channel) : channel)
                        if radio.error == nil { draft = "" }
                    } label: { Image(systemName: "paperplane.fill").frame(width: 44, height: 44) }
                        .accessibilityLabel("Enviar por Meshtastic")
                        .disabled(!radio.ready || draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || draft.utf8.count > 200)
                }.padding(12).background(RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 22)).padding(.horizontal, 16)
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        if !radio.radios.isEmpty {
                            Text("Rádios Bluetooth").font(.headline)
                            ForEach(radio.radios, id: \.identifier) { device in
                                Button { radio.connect(device) } label: { Label(device.name ?? "Meshtastic", systemImage: "radio").frame(maxWidth: .infinity, alignment: .leading).padding(12) }
                            }
                        }
                        if radio.ready {
                            Text(radio.radioSettings).font(.caption).foregroundStyle(.secondary)
                            Picker("Canal para mensagens individuais", selection: $channel) {
                                ForEach(radio.channels.keys.sorted(), id: \.self) { id in Text(radio.channels[id] ?? "Canal \(id)").tag(id) }
                            }.onAppear { channel = radio.channels.keys.sorted().first ?? 0 }
                            Text("Canais").font(.headline)
                            ForEach(radio.channels.keys.sorted(), id: \.self) { id in
                                Button { open("c:\(id)") } label: { Label(radio.channels[id] ?? "Canal \(id)", systemImage: "number").padding(.vertical, 8) }
                            }
                            Text("Nós da rede").font(.headline)
                            ForEach(radio.nodes) { node in
                                Button { open("n:\(node.id)") } label: { Label(node.name, systemImage: "person.crop.circle").padding(.vertical, 8) }
                            }
                        }
                        if !radio.threads.isEmpty {
                            Text("Conversas Meshtastic").font(.headline)
                            ForEach(radio.threads) { thread in
                                Button { open(thread.id) } label: {
                                    VStack(alignment: .leading, spacing: 4) {
                                        HStack { Text(thread.name).fontWeight(thread.unread ? .bold : .semibold); Spacer(); Text("Meshtastic").font(.caption) }
                                        Text(thread.last.text).font(.subheadline).lineLimit(1).foregroundStyle(.secondary)
                                    }.padding(.vertical, 8)
                                }.buttonStyle(.plain)
                            }
                        }
                        Text("Conecte um rádio com firmware Meshtastic e aceite o pareamento Bluetooth se solicitado. Para conversar por LoRa, os rádios precisam de configurações compatíveis e antenas adequadas.").font(.footnote).foregroundStyle(.secondary)
                        Text("Mensagens individuais exigem PKI Meshtastic; se faltarem chaves, o envio falha. Canais usam a proteção configurada no rádio. Envio ao rádio, ACK da rede e leitura são estados diferentes. Esta integração não faz ponte automática com o Bitchat.").font(.footnote).foregroundStyle(.secondary)
                    }.padding(20)
                }
            }
        }.frame(maxWidth: .infinity, maxHeight: .infinity).padding(.bottom, 8)
            .onAppear { if let thread = radio.requestedThread { open(thread); radio.requestedThread = nil } }
    }
    private func open(_ thread: String) { selected = thread; draft = ""; radio.markRead(thread) }
}
