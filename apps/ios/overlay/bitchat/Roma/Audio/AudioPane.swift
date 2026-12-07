// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import PhotosUI
import Photos

struct AudioPane: View {
    @ObservedObject var audio: AudioSession
    var settingsOnly = false
    @State private var selectedPhoto: PhotosPickerItem?
    @State private var tab = 0
    @State private var showQR = false
    @State private var scanner = false
    @State private var proposedKey: String?
    @State private var keyInput = ""
    @State private var revealKey = false
    @State private var confirmClear = false
    @State private var selectedImage: AudioEntry?
    @State private var notice: String?
    @Environment(\.scenePhase) private var phase

    var body: some View {
        VStack(spacing: 12) {
            if !settingsOnly {
            Picker("Área de áudio", selection: $audio.sstv) {
                Text("Rattlegram").tag(false); Text("SSTV").tag(true)
            }.pickerStyle(.segmented).disabled(audio.busy).padding(.horizontal)
            Picker("Abas", selection: $tab) {
                Text(audio.sstv ? "Transmitir / Receber" : "Criptografadas\(unread(true))").tag(0)
                Text(audio.sstv ? "Galeria" : "Abertas\(unread(false))").tag(1)
            }.pickerStyle(.segmented).padding(.horizontal).disabled(audio.busy || audio.preparingSequence)
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if !audio.ready { Text("Arquivo indisponível ou carregando…").font(.footnote) }
                    if settingsOnly { settings }
                    else if audio.sstv {
                        if tab == 1 { gallery }
                        else { sstv }
                    } else { conversation }
                }.padding(.horizontal, 20).padding(.bottom)
            }
            VStack(alignment: .leading, spacing: 6) {
                if !settingsOnly && !audio.sstv && !audio.busy {
                    LimitedMessageField(text: $audio.draft, limit: limit, multiple: audio.multiple, enabled: !audio.preparingSequence)
                        .id(tab).background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
                    Text(MessageParts.counter(audio.draft, limit: limit, multiple: audio.multiple)).font(.caption).foregroundStyle(.secondary)
                }
                if !settingsOnly && !audio.busy && !(audio.sstv && tab == 1) {
                    HStack {
                        if !audio.sstv || audio.photo != nil {
                            Button("Transmitir") { audio.encrypted = tab == 0; audio.send() }
                                .buttonStyle(.borderedProminent).disabled(!canSend)
                        }
                        Button("Receber") { audio.requestListen() }.buttonStyle(.bordered).disabled(!audio.ready || audio.busy)
                    }
                }
                if audio.busy {
                    Button("Parar") { audio.stop() }.buttonStyle(.bordered)
                    ProgressView(value: audio.progress)
                }
                if audio.busy || audio.status != "Pronto" { Text(audio.status).font(.caption.bold()).accessibilityAddTraits(.updatesFrequently) }
                if let error = audio.error { Text(error).font(.footnote).foregroundStyle(.red) }
                if let notice { Text(notice).font(.footnote) }
            }.frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 20).padding(.bottom, 8)
        }
        .onChange(of: selectedPhoto) { item in
            guard let item else { return }
            let epoch = audio.contentEpoch
            Task {
                do {
                    if let data = try await item.loadTransferable(type: Data.self), selectedPhoto == item,
                       audio.contentEpoch == epoch, audio.ready, !audio.busy { try audio.loadPhoto(data); selectedPhoto = nil }
                } catch { audio.error = error.localizedDescription }
            }
        }
        .onChange(of: audio.ready) { ready in
            if !ready { selectedImage = nil; showQR = false; scanner = false; proposedKey = nil; revealKey = false; keyInput = "" }
        }
        .onAppear { selectionChanged() }
        .onChange(of: tab) { _ in selectionChanged() }
        .onChange(of: audio.sstv) { _ in tab = 0; selectionChanged() }
        .onChange(of: phase) {
            if $0 != .active { showQR = false; scanner = false; proposedKey = nil; revealKey = false; keyInput = "" }
            if $0 == .background || ($0 == .inactive && audio.busy) { audio.stop() }
        }
        .onDisappear { audio.stop(); showQR = false; scanner = false; revealKey = false; keyInput = "" }
        .sheet(isPresented: $scanner) {
            VStack {
                Text("Ler chave ROMA").font(.headline)
                CameraScannerView(isActive: phase == .active, onUnavailable: { audio.error = "Câmera indisponível. Autorize nas configurações ou cole a chave." }) { value in
                    guard scanner, phase == .active, audio.ready, !audio.busy else { return }
                    do { proposedKey = try AudioPairing.key(value, qr: true); scanner = false }
                    catch { audio.error = error.localizedDescription; scanner = false }
                }.frame(height: 320)
                Button("Cancelar") { scanner = false }
            }.padding()
        }
        .sheet(item: $selectedImage) { entry in
            AudioGalleryDetail(audio: audio, entry: entry) { tab = 0 }
        }
        .alert("Substituir a chave compartilhada?", isPresented: Binding(get: { proposedKey != nil && !scanner }, set: { if !$0 { proposedKey = nil } })) {
            Button("Cancelar", role: .cancel) { proposedKey = nil }
            Button("Substituir") { if let key = proposedKey { audio.saveSettings(key: key) }; proposedKey = nil; keyInput = ""; showQR = false }
        } message: { Text("Use a mesma chave no outro celular. O histórico será mantido.") }
        .confirmationDialog("Apagar histórico, galeria e chave de Áudio?", isPresented: $confirmClear, titleVisibility: .visible) {
            Button("Apagar tudo de Áudio", role: .destructive) { showQR = false; revealKey = false; keyInput = ""; audio.clear() }
        } message: { Text("Fotos exportadas para Fotos não serão removidas.") }
    }
    private func unread(_ encrypted: Bool) -> String {
        let n = audio.messages.filter { $0.encrypted == encrypted && $0.unread }.count
        return n > 0 ? " (\(n))" : ""
    }
    private func selectionChanged() {
        showQR = false; scanner = false; revealKey = false; keyInput = ""
        if !settingsOnly && !audio.sstv { audio.encrypted = tab == 0 }
        audio.markRead(!settingsOnly && !audio.sstv ? kind : nil)
    }
    private var kind: String { tab == 0 ? "secure" : "open" }
    private var limit: Int { tab == 0 ? 95 : 170 }
    private var canSend: Bool {
        audio.ready && !audio.busy && !audio.preparingSequence && (audio.sstv ? audio.photo != nil :
            !audio.draft.isEmpty && audio.sequences[kind] == nil && MessageParts.split(audio.draft, limit: limit, multiple: audio.multiple) != nil)
    }
    private var conversation: some View {
        let kind = tab == 0 ? "secure" : "open"
        return VStack(alignment: .leading, spacing: 12) {
            if tab == 1 { Text("Conversa aberta — qualquer receptor compatível pode ler.").font(.footnote).foregroundStyle(.red) }
            if audio.more.contains(kind) { Button("Carregar mensagens anteriores") { audio.loadMore(kind) }.disabled(audio.loadingPages.contains(kind)) }
            LazyVStack(spacing: 10) {
                ForEach(audio.messages.filter { $0.kind == kind }) { entry in
                    HStack {
                        if entry.outgoing { Spacer(minLength: 35) }
                        VStack(alignment: .leading, spacing: 5) {
                            Text(entry.text ?? "").textSelection(.enabled)
                            Text(entry.date, style: .time).font(.caption2)
                            Text(entry.state).font(.caption2).foregroundStyle(.secondary)
                        }.padding(12).background(entry.outgoing ? Color.accentColor.opacity(0.15) : Color.secondary.opacity(0.12), in: RoundedRectangle(cornerRadius: 14))
                            .contextMenu { Button("Excluir", role: .destructive) { audio.delete(entry) }.disabled(entry.state == "Transmitindo") }
                        if !entry.outgoing { Spacer(minLength: 35) }
                    }
                }
            }
            if let sequence = audio.sequences[kind], !audio.busy {
                HStack {
                    Button("Retomar envio (\(sequence.parts.count - sequence.next))") { audio.resumeSequence(encrypted: tab == 0) }
                    Menu { Button("Descartar partes pendentes", role: .destructive) { audio.discardSequence(kind) } }
                    label: { Image(systemName: "ellipsis.circle").accessibilityLabel("Opções da sequência") }
                }.disabled(audio.preparingSequence)
            }
        }
    }
    private var sstv: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Robot 36 · 320 × 240 · SEM CRIPTOGRAFIA").font(.caption.bold()).foregroundStyle(.red)
            if let photo = audio.photo { picture(photo, label: "Imagem a transmitir") }
            HStack {
                PhotosPicker("Escolher foto", selection: $selectedPhoto, matching: .images).disabled(audio.busy)
                Spacer()
                Menu {
                    Button("Imagem de teste") { audio.photo = AudioSession.testImage() }
                    if audio.photo != nil { Button("Remover seleção") { audio.photo = nil } }
                } label: { Image(systemName: "ellipsis.circle").accessibilityLabel("Opções SSTV") }.disabled(audio.busy)
            }
            if let pixels = audio.receivedImage {
                Text(audio.receivedComplete ? "Imagem recebida" : "Prévia da recepção — pode estar incompleta").font(.caption)
                picture(pixels, label: "Prévia SSTV recebida")
            }
        }
    }
    private var gallery: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Imagens SSTV · 320 × 240").font(.headline)
            if audio.gallery.isEmpty { Text("As imagens recebidas completas e os envios concluídos aparecem aqui.").font(.footnote) }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 135))], spacing: 14) {
                ForEach(audio.gallery) { entry in
                    Button { selectedImage = entry } label: {
                        VStack(alignment: .leading) {
                            AudioGalleryThumbnail(audio: audio, entry: entry)
                            Text(entry.outgoing ? "Enviada" : "Recebida").font(.caption.bold())
                            Text(entry.date, style: .date).font(.caption2)
                            Text(entry.date, style: .time).font(.caption2)
                        }
                    }.buttonStyle(.plain)
                }
            }
            if audio.more.contains("photo") { Button("Carregar mais imagens") { audio.loadMore("photo") }.disabled(audio.loadingPages.contains("photo")) }
        }
    }
    private var settings: some View {
        VStack(alignment: .leading, spacing: 14) {
            if settingsOnly || !audio.sstv {
                Toggle("Enviar textos em partes", isOn: $audio.multiple)
                    .disabled(!audio.ready || audio.busy).onChange(of: audio.multiple) { _ in audio.saveSettings() }
                Text("Chave compartilhada · AES-256-GCM").font(.headline)
                Text("Compartilhe somente com pessoas de confiança. O QR contém a chave secreta.").font(.footnote)
                Toggle("Mostrar chave", isOn: $revealKey).disabled(audio.busy || !audio.ready)
                if revealKey { Text(audio.sharedKey).font(.system(.caption, design: .monospaced)).textSelection(.enabled) }
                HStack {
                    Button("Copiar chave") {
                        #if os(iOS)
                        UIPasteboard.general.setItems([[UIPasteboard.typeAutomatic: audio.sharedKey]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)])
                        #else
                        NSPasteboard.general.clearContents(); NSPasteboard.general.setString(audio.sharedKey, forType: .string)
                        #endif
                    }
                    Button(showQR ? "Ocultar QR" : "Exibir QR") { showQR.toggle() }
                }.disabled(audio.busy || !audio.ready)
                if showQR && phase == .active { QRCodeImage(data: AudioPairing.prefix + audio.sharedKey, size: 240).accessibilityLabel("QR contendo a chave secreta") }
                SecureField("Cole a chave Base64", text: $keyInput).textFieldStyle(.roundedBorder).disabled(audio.busy || !audio.ready)
                HStack {
                    Button("Usar chave") {
                        do { proposedKey = try AudioPairing.key(keyInput) } catch { audio.error = error.localizedDescription }
                    }.disabled(keyInput.isEmpty)
                    Button("Ler QR") { scanner = true }
                    Button("Gerar outra") { proposedKey = AudioEnvelope.newKey() }
                }.disabled(audio.busy || !audio.ready)
            } else {
                Text("Robot 36 · 320 × 240 · aproximadamente 37 segundos").font(.headline)
                Text("SSTV é transmitido sem criptografia.").foregroundStyle(.red)
            }
            Toggle("Preparar VOX (+1 s)", isOn: $audio.vox).disabled(audio.busy || !audio.ready)
                .onChange(of: audio.vox) { _ in audio.saveSettings() }
            Text("Áudio pela saída do sistema/USB. Segure o PTT antes de transmitir e solte ao terminar, ou configure VOX no rádio. Sem PTT USB automático. Use volume moderado, evitando distorção.").font(.footnote).foregroundStyle(.secondary)
            Text("Recepção: encerra após 60 segundos sem dados reconhecidos. A tela permanece acesa durante envio e recepção.").font(.footnote)
            Button("Apagar tudo de Áudio", role: .destructive) { confirmClear = true }.disabled(audio.busy)
        }
    }
    @ViewBuilder private func picture(_ pixels: [UInt32], label: String) -> some View {
        if let image = AudioSession.cgImage(pixels) {
            Image(decorative: image, scale: 1).resizable().aspectRatio(4/3, contentMode: .fit).frame(maxHeight: 240).accessibilityLabel(label)
        }
    }
}

private struct AudioGalleryThumbnail: View {
    @ObservedObject var audio: AudioSession
    let entry: AudioEntry
    @State private var image: CGImage?
    var body: some View {
        Group {
            if let image { Image(decorative: image, scale: 1).resizable().aspectRatio(4/3, contentMode: .fit) }
            else { Rectangle().fill(Color.secondary.opacity(0.12)).aspectRatio(4/3, contentMode: .fit).overlay(Image(systemName: "photo")) }
        }.task(id: entry.id) {
            do { let pixels = try await audio.pixels(entry); if !Task.isCancelled { image = AudioSession.cgImage(pixels) } }
            catch is CancellationError { }
            catch { audio.error = "Não foi possível abrir a imagem arquivada. Os dados foram preservados." }
        }.onDisappear { image = nil }
    }
}

private struct AudioGalleryDetail: View {
    @ObservedObject var audio: AudioSession
    let entry: AudioEntry
    let onUse: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var pixels: [UInt32]?
    @State private var notice: String?
    @State private var saving = false
    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                Text(entry.outgoing ? "Imagem enviada" : "Imagem recebida").font(.headline)
                if let pixels, let image = AudioSession.cgImage(pixels) {
                    Image(decorative: image, scale: 1).resizable().aspectRatio(4/3, contentMode: .fit).accessibilityLabel("Imagem SSTV")
                }
                Text(entry.date.formatted())
                Button("Usar para transmitir") { if let pixels { audio.photo = pixels; onUse() }; dismiss() }.disabled(pixels == nil || audio.busy)
                #if os(iOS)
                Button("Salvar em Fotos") {
                    guard let pixels else { return }; saving = true
                    Task {
                        do { try await AudioPhotoExport.save(pixels); notice = "Imagem salva em Fotos." }
                        catch { notice = error.localizedDescription }
                        saving = false
                    }
                }.disabled(pixels == nil || saving)
                #endif
                Button("Excluir do ROMA", role: .destructive) { audio.delete(entry); dismiss() }
                Text("Cópias exportadas para Fotos ficam fora da limpeza do ROMA.").font(.footnote)
                if let notice { Text(notice).font(.footnote) }
                Button("Fechar") { dismiss() }
            }.padding()
        }.task {
            do { pixels = try await audio.pixels(entry) }
            catch { notice = "Não foi possível abrir a imagem. Os dados foram preservados." }
        }
    }
}
#if os(iOS)
@MainActor
enum AudioPhotoExport {
    static func save(_ pixels: [UInt32]) async throws {
        let allowed = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard allowed == .authorized || allowed == .limited else { throw AudioEnvelope.Failure("Autorize adicionar imagens em Fotos nas configurações do ROMA.") }
        guard let image = AudioSession.cgImage(pixels) else { throw AudioEnvelope.Failure("Imagem inválida.") }
        try await PHPhotoLibrary.shared().performChanges { PHAssetChangeRequest.creationRequestForAsset(from: UIImage(cgImage: image)) }
    }
}
#endif
