// SPDX-License-Identifier: GPL-3.0-or-later
import CoreBluetooth
import SwiftUI

struct MeshtasticPane: View {
    @ObservedObject var radio: MeshtasticSession
    @State private var selected: String?
    @Binding var choosingDestination: Bool
    @State private var channel: UInt32 = 0
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        VStack(spacing: 12) {
            if selected == nil { HStack {
                VStack(alignment: .leading) {
                    Text(radio.radioName).font(.headline)
                    Text(radio.state).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if radio.ready || radio.state == "Conectando" || radio.state == "Carregando configuração" {
                    Button("Desconectar") { radio.disconnect(); selected = nil }
                } else { Button(radio.scanning ? "Buscando…" : "Conectar rádio") { radio.scan() }.disabled(radio.scanning) }
            }.padding(.horizontal, 16) }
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
                let target = UInt32(selected.dropFirst(2)).flatMap { selected.hasPrefix("c:") ? $0 : nil } ?? channel
                let limit = radio.textLimit(thread: selected, channel: target)
                let draft = Binding(get: { radio.draft(selected) }, set: { radio.setDraft($0, thread: selected) })
                if radio.activeBatch != nil {
                    Button("Parar sequência") { radio.stopSequence() }
                } else if let pending = radio.pendingBatch(thread: selected) {
                    HStack {
                        Button("Retomar envio") { radio.resume(pending) }.disabled(!radio.canResumeBatch)
                        Menu { Button("Descartar partes pendentes", role: .destructive) { radio.discardBatch(pending) } }
                        label: { Image(systemName: "ellipsis.circle").accessibilityLabel("Opções da sequência") }
                    }
                }
                VStack(alignment: .leading, spacing: 2) {
                    HStack {
                        LimitedMessageField(text: draft, limit: limit, multiple: radio.multiple).id(selected)
                        Button {
                            if radio.send(draft.wrappedValue, thread: selected, channel: target) { draft.wrappedValue = "" }
                        } label: { Image(systemName: "paperplane.fill").frame(width: 44, height: 44) }
                            .accessibilityLabel("Enviar por Meshtastic")
                            .disabled(!radio.ready || radio.activeBatch != nil || draft.wrappedValue.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                                      MessageParts.split(draft.wrappedValue, limit: limit, multiple: radio.multiple) == nil)
                    }
                    Text(MessageParts.counter(draft.wrappedValue, limit: limit, multiple: radio.multiple)).font(.caption).foregroundStyle(.secondary)
                }.padding(.horizontal, 16)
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
                        if !choosingDestination && !radio.threads.isEmpty {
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
                    }.padding(20)
                }
            }
        }.frame(maxWidth: .infinity, maxHeight: .infinity).padding(.bottom, 8)
            .onAppear { openRequested() }
            .onChange(of: radio.requestedThread) { _ in openRequested() }
            .onChange(of: choosingDestination) { if $0 { selected = nil } }
    }
    private func openRequested() {
        if let thread = radio.requestedThread { open(thread); radio.requestedThread = nil }
    }
    private func open(_ thread: String) { selected = thread; choosingDestination = false; radio.markRead(thread) }
}
