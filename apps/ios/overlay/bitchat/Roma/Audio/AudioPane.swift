// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import PhotosUI

struct AudioPane: View {
    @StateObject private var audio = AudioSession()
    @State private var selectedPhoto: PhotosPickerItem?
    @Environment(\.scenePhase) private var phase

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("Demonstração offline").font(.headline)
                Text("Use dois celulares próximos ou uma interface de áudio para walkie-talkie. Esta aba não transmite por LoRa.").font(.footnote).foregroundStyle(.secondary)
                Picker("Modo de áudio", selection: $audio.sstv) {
                    Text("Texto · Rattlegram").tag(false)
                    Text("Foto · SSTV").tag(true)
                }.pickerStyle(.segmented).disabled(audio.busy)
                if audio.sstv {
                    Text("Robot 36 · 320 × 240 · cerca de 37 s · SEM CRIPTOGRAFIA").font(.caption.bold()).foregroundStyle(.red)
                    picture(audio.photo, label: "Imagem a transmitir")
                    HStack {
                        PhotosPicker("Escolher foto", selection: $selectedPhoto, matching: .images).disabled(audio.busy)
                        Spacer()
                        Button("Imagem de teste") { audio.photo = AudioSession.testImage() }.disabled(audio.busy)
                    }
                } else {
                    TextField("Mensagem", text: $audio.draft, axis: .vertical).lineLimit(2...5)
                        .textFieldStyle(.roundedBorder).disabled(audio.busy)
                    Text("\(audio.draft.utf8.count)/\(audio.encrypted ? 95 : 170) bytes").font(.caption).foregroundStyle(.secondary)
                    Toggle("Criptografia", isOn: $audio.encrypted).disabled(audio.busy)
                    Text(audio.encrypted ? "AES-256-GCM · compartilhe a mesma chave com o outro celular por um meio confiável." : "ENVIO ABERTO: qualquer receptor compatível pode ler a mensagem.")
                        .font(.footnote).foregroundStyle(audio.encrypted ? Color.secondary : .red)
                    SecureField("Chave compartilhada · Base64", text: $audio.sharedKey).textFieldStyle(.roundedBorder).disabled(audio.busy)
                    Button("Copiar chave para pareamento") {
                        #if os(iOS)
                        UIPasteboard.general.setItems([[UIPasteboard.typeAutomatic: audio.sharedKey]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)])
                        #else
                        NSPasteboard.general.clearContents(); NSPasteboard.general.setString(audio.sharedKey, forType: .string)
                        #endif
                    }.disabled(audio.busy)
                }
                Toggle("Preparar VOX (+1 s)", isOn: $audio.vox).disabled(audio.busy)
                Text("Áudio pela saída do sistema/USB. Segure o PTT do rádio antes de enviar e solte ao terminar, ou configure VOX. Sem controle automático de PTT USB. Use volume moderado, evitando distorção.").font(.footnote).foregroundStyle(.secondary)
                HStack {
                    Button("Transmitir") { audio.send() }.buttonStyle(.borderedProminent).disabled(audio.busy || (!audio.sstv && audio.draft.isEmpty))
                    Button("Receber") { audio.requestListen() }.buttonStyle(.bordered).disabled(audio.busy)
                    Button("Parar") { audio.stop() }.disabled(!audio.busy)
                }
                Text(audio.status).font(.caption.bold()).accessibilityAddTraits(.updatesFrequently)
                if audio.busy { ProgressView(value: audio.progress) }
                if let error = audio.error { Text(error).foregroundStyle(.red).font(.footnote) }
                if let pixels = audio.receivedImage { picture(pixels, label: "Imagem SSTV recebida sem criptografia") }
                ForEach(Array(audio.messages.enumerated()), id: \.offset) { _, message in
                    Text(message).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
                }
                Button("Limpar demonstração e gerar nova chave") { audio.clear() }.disabled(audio.busy)
            }.padding(20)
        }
        .onChange(of: selectedPhoto) { item in
            guard let item else { return }
            Task {
                do { if let data = try await item.loadTransferable(type: Data.self) { try audio.loadPhoto(data) } }
                catch { audio.error = error.localizedDescription }
            }
        }
        .onChange(of: phase) { if $0 == .background || ($0 == .inactive && audio.busy) { audio.stop() } }
        .onDisappear { audio.clear() }
    }
    @ViewBuilder private func picture(_ pixels: [UInt32], label: String) -> some View {
        if let image = AudioSession.cgImage(pixels) {
            Image(decorative: image, scale: 1).resizable().aspectRatio(4/3, contentMode: .fit)
                .frame(maxHeight: 220).accessibilityLabel(label)
        }
    }
}
