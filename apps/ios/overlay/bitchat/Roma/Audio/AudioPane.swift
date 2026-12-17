// SPDX-License-Identifier: GPL-3.0-or-later
import CryptoKit
import SwiftUI
import PhotosUI
import Photos
import UniformTypeIdentifiers
#if os(macOS)
import AppKit
#endif

/// Audio workspace: one conversation with an encryption lock in the composer, one big listen button,
/// and SSTV images with their gallery. Key, VOX and storage live in Settings › Audio.
struct AudioPane: View {
    @ObservedObject var audio: AudioSession
    @State private var selectedPhoto: PhotosPickerItem?
    @State private var importing = false
    @State private var selectedImage: AudioEntry?
    @State private var showSettings = false
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme

    private var accent: Color { RomaPalette.accent(scheme) }
    private var muted: Color { RomaPalette.muted(scheme) }
    private var limit: Int { audio.encrypted ? 95 : 170 }
    private var bytes: Int { audio.draft.utf8.count }
    private var unreadText: Int { audio.messages.filter { $0.text != nil && $0.unread }.count }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                RomaChip(title: "Mensagens", selected: !audio.sstv, badge: audio.sstv ? unreadText : 0) { audio.sstv = false }
                RomaChip(title: "Imagens SSTV", selected: audio.sstv) { audio.sstv = true }
                Spacer()
                Button { showSettings = true } label: {
                    RomaGlyph(.sliders).foregroundStyle(muted).frame(width: 44, height: 44)
                }.accessibilityLabel("Ajustes de áudio")
            }
            .disabled(audio.busy)
            .padding(.horizontal, 16).padding(.vertical, 4)
            listenCard
            if let error = audio.error {
                Text(error).font(.footnote).foregroundStyle(accent).frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20).padding(.top, 6)
            }
            if !audio.ready {
                Text("Carregando histórico de áudio…").font(.footnote).foregroundStyle(muted).padding(.top, 8)
            }
            if audio.sstv { images } else { conversation }
        }
        .onChange(of: selectedPhoto) { item in
            guard let item else { return }
            let epoch = audio.contentEpoch
            Task {
                do {
                    if let data = try await item.loadTransferable(type: Data.self), audio.contentEpoch == epoch, audio.ready, !audio.busy { try audio.loadPhoto(data) }
                } catch { audio.error = error.localizedDescription }
                selectedPhoto = nil
            }
        }
        .onChange(of: audio.ready) { ready in if !ready { selectedImage = nil } }
        .onChange(of: audio.sstv) { _ in selectedImage = nil; audio.markRead(audio.sstv ? nil : "text") }
        .onAppear { audio.markRead(audio.sstv ? nil : "text") }
        .onChange(of: phase) { value in
            if value == .background || (value == .inactive && audio.busy) { audio.stop() }
        }
        .onDisappear { audio.stop(); audio.markRead(nil) }
        .sheet(item: $selectedImage) { entry in AudioGalleryDetail(audio: audio, entry: entry).romaSheetFrame() }
        .sheet(isPresented: $showSettings) {
            NavigationStack {
                RomaAudioSettingsView(audio: audio)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button(romaText("roma_done")) { showSettings = false } } }
            }.tint(accent).romaSheetFrame()
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.image]) { result in
            // Desktop: photos usually live in folders, not in the Photos library.
            let epoch = audio.contentEpoch
            switch result {
            case .success(let url):
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                do {
                    let data = try Data(contentsOf: url)
                    if audio.contentEpoch == epoch, audio.ready, !audio.busy { try audio.loadPhoto(data) }
                } catch { audio.error = error.localizedDescription }
            case .failure(let error): audio.error = error.localizedDescription
            }
        }
    }

    // MARK: Listen / transmit status

    private var listenCard: some View {
        HStack(spacing: 14) {
            Button {
                if audio.busy { audio.stop() } else { audio.requestListen() }
            } label: {
                RomaGlyph(audio.busy ? .stop : .microphone, size: 26)
                    .foregroundStyle(audio.busy ? RomaPalette.background(scheme) : RomaPalette.onAccent(scheme))
                    .frame(width: 60, height: 60)
                    .background(audio.busy ? RomaPalette.text(scheme) : accent, in: Circle())
            }
            .disabled(!audio.ready)
            .accessibilityLabel(audio.busy ? "Parar" : (audio.sstv ? "Ouvir imagem SSTV" : "Ouvir mensagens"))
            VStack(alignment: .leading, spacing: 4) {
                Text(audio.listening ? "Ouvindo…" : audio.busy ? "Transmitindo…" : "Toque para ouvir")
                    .font(.headline)
                Text(audio.busy ? audio.status : (audio.sstv ? "Recebe imagens pelo microfone ou cabo USB" : "Recebe mensagens pelo microfone ou cabo USB"))
                    .font(.footnote).foregroundStyle(muted).lineLimit(2)
                    .accessibilityAddTraits(.updatesFrequently)
                if audio.busy { ProgressView(value: audio.progress).tint(accent) }
            }
            Spacer(minLength: 0)
        }
        .padding(14)
        .background(audio.busy ? RomaPalette.outgoing(scheme) : RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .padding(.horizontal, 16).padding(.top, 4)
    }

    // MARK: Messages

    private var conversation: some View {
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 8) {
                        if audio.more.contains("secure") || audio.more.contains("open") {
                            Button("Carregar mensagens anteriores") { audio.loadMore("secure"); audio.loadMore("open") }
                                .font(.footnote.weight(.semibold))
                                .disabled(audio.loadingPages.contains("secure") || audio.loadingPages.contains("open"))
                        }
                        if audio.messages.isEmpty && audio.ready {
                            VStack(spacing: 8) {
                                RomaGlyph(.audio, size: 36).foregroundStyle(accent)
                                Text("Nenhuma mensagem por áudio ainda").font(.headline)
                                Text("Conecte o rádio, toque em ouvir para receber ou escreva abaixo para transmitir.")
                                    .font(.subheadline).foregroundStyle(muted).multilineTextAlignment(.center)
                            }.padding(28)
                        }
                        ForEach(audio.messages) { entry in bubble(entry).id(entry.id) }
                    }.padding(.horizontal, 16).padding(.vertical, 12)
                }
                .onAppear { if let last = audio.messages.last { proxy.scrollTo(last.id, anchor: .bottom) } }
                .onChange(of: audio.messages.last?.id) { id in if let id { withAnimation { proxy.scrollTo(id, anchor: .bottom) } } }
            }
            composer
        }
    }

    private func bubble(_ entry: AudioEntry) -> some View {
        HStack {
            if entry.outgoing { Spacer(minLength: 48) }
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 4) {
                    RomaGlyph(entry.encrypted ? .lock : .lock_open, size: 13)
                    Text(entry.encrypted ? "Criptografada" : "Aberta")
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(entry.encrypted ? RomaPalette.status(scheme) : accent)
                Text(entry.text ?? "").textSelection(.enabled)
                Text("\(entry.date.formatted(date: .omitted, time: .shortened)) · \(entry.state)")
                    .font(.caption2).foregroundStyle(muted)
            }
            .padding(.horizontal, 12).padding(.vertical, 9)
            .background(entry.outgoing ? RomaPalette.outgoing(scheme) : RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .contextMenu {
                Button(role: .destructive) { audio.delete(entry) } label: { Text("Excluir") }.disabled(entry.state == "Transmitindo")
            }
            .accessibilityElement(children: .combine)
            if !entry.outgoing { Spacer(minLength: 48) }
        }
    }

    private var composer: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .bottom, spacing: 8) {
                Button { audio.encrypted.toggle() } label: {
                    RomaGlyph(audio.encrypted ? .lock : .lock_open)
                        .foregroundStyle(audio.encrypted ? RomaPalette.status(scheme) : accent)
                        .frame(width: 44, height: 44)
                        .background(audio.encrypted ? RomaPalette.statusContainer(scheme) : RomaPalette.outgoing(scheme), in: Circle())
                }
                .disabled(audio.busy)
                .accessibilityLabel(audio.encrypted ? "Criptografia ligada" : "Criptografia desligada")
                .accessibilityHint("Toque para alternar entre mensagem criptografada e aberta")
                HStack(alignment: .bottom, spacing: 8) {
                    TextField(audio.encrypted ? "Mensagem criptografada" : "Mensagem aberta", text: $audio.draft, axis: .vertical)
                        .lineLimit(1...4).padding(.vertical, 11)
                    Text("\(bytes)/\(limit)").font(.caption.monospacedDigit())
                        .foregroundStyle(bytes > limit ? accent : muted).padding(.bottom, 13)
                        .accessibilityLabel("\(bytes) de \(limit) bytes")
                }
                .padding(.horizontal, 14)
                .background(RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(RomaPalette.divider(scheme)))
                Button { audio.send() } label: {
                    RomaGlyph(.send).foregroundStyle(RomaPalette.onAccent(scheme)).frame(width: 44, height: 44).background(accent, in: Circle())
                }
                .disabled(!audio.ready || audio.busy || audio.draft.isEmpty || bytes > limit)
                .opacity(!audio.ready || audio.busy || audio.draft.isEmpty || bytes > limit ? 0.45 : 1)
                .accessibilityLabel("Transmitir")
            }
            Text(audio.encrypted ? "Só quem tem a mesma chave consegue ler. Segure o PTT do rádio ao transmitir."
                                 : "Aberta: qualquer receptor compatível pode ler.")
                .font(.caption).foregroundStyle(audio.encrypted ? muted : accent).padding(.horizontal, 4)
        }
        .padding(.horizontal, 12).padding(.top, 6).padding(.bottom, 10)
    }

    // MARK: SSTV images

    private var images: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                picture(audio.photo, label: "Imagem a transmitir")
                    .overlay(alignment: .bottomLeading) {
                        Text("Robot 36 · 320 × 240 · ~37 s").font(.caption).foregroundStyle(.white)
                            .padding(.horizontal, 8).padding(.vertical, 4)
                            .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 8)).padding(10)
                    }
                HStack(spacing: 10) {
                    #if os(macOS)
                    Button { importing = true } label: {
                        HStack(spacing: 8) { RomaGlyph(.image, size: 20); Text("Escolher imagem") }
                    }
                    .buttonStyle(RomaSecondaryButtonStyle())
                    #else
                    PhotosPicker(selection: $selectedPhoto, matching: .images) {
                        HStack(spacing: 8) { RomaGlyph(.image, size: 20); Text("Escolher foto") }
                    }
                    .buttonStyle(RomaSecondaryButtonStyle())
                    #endif
                    Button { audio.send() } label: {
                        HStack(spacing: 8) { RomaGlyph(.send, size: 20); Text("Transmitir") }
                    }
                    .buttonStyle(RomaPrimaryButtonStyle())
                    .disabled(!audio.ready || audio.busy)
                }.disabled(audio.busy)
                HStack {
                    HStack(spacing: 6) { RomaGlyph(.lock_open, size: 14); Text("Imagens SSTV não têm criptografia.") }
                        .font(.caption).foregroundStyle(accent)
                    Spacer()
                    Button("Imagem de teste") { audio.photo = AudioSession.testImage() }.font(.caption.weight(.semibold)).disabled(audio.busy)
                }
                if let pixels = audio.receivedImage {
                    Text(audio.receivedComplete ? "Imagem recebida" : "Recebendo imagem… pode estar incompleta").font(.subheadline.weight(.semibold))
                    picture(pixels, label: "Imagem SSTV recebida")
                }
                HStack(alignment: .firstTextBaseline) {
                    Text("Galeria").font(.headline)
                    Spacer()
                    Text("\(audio.gallery.count) imagens").font(.footnote).foregroundStyle(muted)
                }.padding(.top, 8)
                if audio.gallery.isEmpty {
                    Text("Imagens recebidas completas e envios concluídos aparecem aqui.").font(.footnote).foregroundStyle(muted)
                }
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 3), spacing: 6) {
                    ForEach(audio.gallery) { entry in
                        Button { selectedImage = entry } label: {
                            AudioGalleryThumbnail(audio: audio, entry: entry)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                .overlay(alignment: .bottomLeading) {
                                    Text(entry.outgoing ? "Enviada" : "Recebida").font(.caption2).foregroundStyle(.white)
                                        .padding(.horizontal, 5).padding(.vertical, 1)
                                        .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 6)).padding(4)
                                }
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("\(entry.outgoing ? "Imagem enviada" : "Imagem recebida"), \(entry.date.formatted())")
                    }
                }
                if audio.more.contains("photo") {
                    Button("Carregar mais imagens") { audio.loadMore("photo") }.font(.footnote.weight(.semibold))
                        .disabled(audio.loadingPages.contains("photo"))
                }
            }.padding(16)
        }
    }

    @ViewBuilder private func picture(_ pixels: [UInt32], label: String) -> some View {
        if let image = AudioSession.cgImage(pixels) {
            Image(image, scale: 1, label: Text(label)).resizable().aspectRatio(4/3, contentMode: .fit)
                .frame(maxWidth: .infinity)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
    }
}

/// Settings › Audio: shared key pairing, VOX, transmission tips and storage.
struct RomaAudioSettingsView: View {
    @ObservedObject var audio: AudioSession
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme
    @State private var showQR = false
    @State private var scanner = false
    @State private var pasting = false
    @State private var proposedKey: String?
    @State private var keyInput = ""
    @State private var confirmClear = false

    private var locked: Bool { audio.busy || !audio.ready }
    private var fingerprint: String {
        let digest = SHA256.hash(data: Data(audio.sharedKey.utf8)).prefix(4).map { String(format: "%02X", $0) }.joined()
        return "\(digest.prefix(4)) · \(digest.suffix(4))"
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                RomaSectionHeader(title: "Chave das mensagens criptografadas")
                RomaCard {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack(spacing: 12) {
                            RomaIconTile(icon: .key)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Chave ativa · AES-256-GCM").font(.body.weight(.semibold))
                                Text("Impressão: \(fingerprint)").font(.footnote.monospacedDigit()).foregroundStyle(RomaPalette.muted(scheme))
                            }
                        }
                        if showQR && phase == .active {
                            QRCodeImage(data: AudioPairing.prefix + audio.sharedKey, size: 220)
                                .frame(maxWidth: .infinity).accessibilityLabel("QR contendo a chave secreta")
                        }
                        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                            Button(showQR ? "Ocultar QR" : "Mostrar QR") { showQR.toggle() }.buttonStyle(RomaSecondaryButtonStyle())
                            Button("Ler QR") { scanner = true }.buttonStyle(RomaSecondaryButtonStyle())
                            Button("Colar chave") { keyInput = ""; pasting = true }.buttonStyle(RomaSecondaryButtonStyle())
                            Button("Gerar nova") { proposedKey = AudioEnvelope.newKey() }.buttonStyle(RomaSecondaryButtonStyle())
                        }.disabled(locked)
                        Button("Copiar chave") {
                            #if os(iOS)
                            UIPasteboard.general.setItems([[UIPasteboard.typeAutomatic: audio.sharedKey]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)])
                            #else
                            NSPasteboard.general.clearContents(); NSPasteboard.general.setString(audio.sharedKey, forType: .string)
                            #endif
                        }.font(.subheadline.weight(.semibold)).disabled(locked)
                        Text("O QR e a chave dão acesso às mensagens. Mostre só para quem vai conversar com você. A cópia expira em 2 minutos.")
                            .font(.footnote).foregroundStyle(RomaPalette.muted(scheme))
                    }.padding(16)
                }
                RomaSectionHeader(title: "Transmissão")
                RomaCard {
                    RomaToggleRow(title: "Preparar VOX", subtitle: "Adiciona 1 s de tom antes de cada envio para acionar o rádio.",
                                  isOn: Binding(get: { audio.vox }, set: { audio.vox = $0; audio.saveSettings() }))
                        .disabled(locked)
                    RomaRowDivider(inset: 16)
                    HStack(alignment: .top, spacing: 12) {
                        RomaGlyph(.info, size: 20).foregroundStyle(RomaPalette.muted(scheme))
                        Text("O áudio sai pelo alto-falante ou cabo USB. Segure o PTT antes de transmitir e solte ao terminar, ou use VOX no rádio. Use volume moderado para não distorcer. A escuta para sozinha após 60 s sem sinal, e a tela fica acesa durante envio e recepção.")
                            .font(.footnote).foregroundStyle(RomaPalette.muted(scheme))
                    }.padding(16)
                }
                RomaSectionHeader(title: "Armazenamento", danger: true)
                RomaCard {
                    RomaRow(icon: .trash, title: "Apagar histórico, galeria e chave de áudio", destructive: true, action: { confirmClear = true })
                        .disabled(audio.busy)
                }
                Text("Fotos já exportadas para o app Fotos não são apagadas.").font(.footnote).foregroundStyle(RomaPalette.muted(scheme))
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 20).padding(.top, 8)
            }.padding(.bottom, 32)
        }
        .background(RomaPalette.background(scheme))
        .navigationTitle("Áudio")
        .onChange(of: phase) { value in if value != .active { showQR = false; scanner = false; proposedKey = nil; pasting = false; keyInput = "" } }
        .onChange(of: audio.ready) { ready in if !ready { showQR = false; scanner = false; proposedKey = nil; keyInput = "" } }
        .onDisappear { showQR = false; scanner = false; keyInput = "" }
        .sheet(isPresented: $scanner) {
            VStack(spacing: 16) {
                Text("Ler chave ROMA").font(.headline)
                CameraScannerView(isActive: phase == .active, onUnavailable: { audio.error = "Câmera indisponível. Autorize nas configurações ou cole a chave." }) { value in
                    guard scanner, phase == .active, audio.ready, !audio.busy else { return }
                    do { proposedKey = try AudioPairing.key(value, qr: true); scanner = false }
                    catch { audio.error = error.localizedDescription; scanner = false }
                }
                .frame(height: 320).clipShape(RoundedRectangle(cornerRadius: 16))
                if let error = audio.error { Text(error).font(.footnote).foregroundStyle(RomaPalette.accent(scheme)) }
                Button(romaText("roma_cancel")) { scanner = false }
            }.padding().romaSheetFrame(minHeight: 460)
        }
        .alert("Colar chave", isPresented: $pasting) {
            SecureField("Chave em Base64", text: $keyInput)
            Button(romaText("roma_cancel"), role: .cancel) { keyInput = "" }
            Button("Usar chave") {
                do { proposedKey = try AudioPairing.key(keyInput) } catch { audio.error = error.localizedDescription }
                keyInput = ""
            }
        } message: { Text("Cole a chave de 32 bytes recebida da outra pessoa.") }
        .alert("Substituir a chave compartilhada?", isPresented: Binding(get: { proposedKey != nil && !scanner && !pasting }, set: { if !$0 { proposedKey = nil } })) {
            Button(romaText("roma_cancel"), role: .cancel) { proposedKey = nil }
            Button("Substituir") { if let key = proposedKey { audio.saveSettings(key: key) }; proposedKey = nil; showQR = false }
        } message: { Text("Use a mesma chave no outro celular. O histórico será mantido.") }
        .confirmationDialog("Apagar histórico, galeria e chave de Áudio?", isPresented: $confirmClear, titleVisibility: .visible) {
            Button("Apagar tudo de Áudio", role: .destructive) { showQR = false; keyInput = ""; audio.clear() }
        } message: { Text("Fotos exportadas para Fotos não serão removidas.") }
    }
}

private struct AudioGalleryThumbnail: View {
    @ObservedObject var audio: AudioSession
    let entry: AudioEntry
    @State private var image: CGImage?
    var body: some View {
        Group {
            if let image { Image(decorative: image, scale: 1).resizable().aspectRatio(4/3, contentMode: .fit) }
            else { Rectangle().fill(Color.secondary.opacity(0.12)).aspectRatio(4/3, contentMode: .fit).overlay(RomaGlyph(.image).foregroundStyle(.secondary)) }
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
                Button("Usar para transmitir") { if let pixels { audio.photo = pixels }; dismiss() }.disabled(pixels == nil || audio.busy)
                #if os(iOS)
                Button("Salvar em Fotos") {
                    guard let pixels else { return }; saving = true
                    Task {
                        do { try await AudioPhotoExport.save(pixels); notice = "Imagem salva em Fotos." }
                        catch { notice = error.localizedDescription }
                        saving = false
                    }
                }.disabled(pixels == nil || saving)
                #else
                Button("Salvar imagem…") {
                    guard let pixels else { return }
                    do { if try AudioImageExport.save(pixels, date: entry.date) { notice = "Imagem salva." } }
                    catch { notice = error.localizedDescription }
                }.disabled(pixels == nil)
                #endif
                Button("Excluir do ROMA", role: .destructive) { audio.delete(entry); dismiss() }
                #if os(macOS)
                Text("Arquivos salvos fora do ROMA ficam fora da limpeza do ROMA.").font(.footnote)
                #else
                Text("Cópias exportadas para Fotos ficam fora da limpeza do ROMA.").font(.footnote)
                #endif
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
#if os(macOS)
@MainActor
enum AudioImageExport {
    /// Asks where to save, then writes a PNG. Returns false when the person cancels.
    static func save(_ pixels: [UInt32], date: Date) throws -> Bool {
        guard let image = AudioSession.cgImage(pixels) else { throw AudioEnvelope.Failure("Imagem inválida.") }
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.png]
        panel.canCreateDirectories = true
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX"); formatter.dateFormat = "yyyyMMdd-HHmmss"
        let stamp = formatter.string(from: date)
        panel.nameFieldStringValue = "ROMA-SSTV-\(stamp).png"
        guard panel.runModal() == .OK, let url = panel.url else { return false }
        guard let destination = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil) else {
            throw AudioEnvelope.Failure("Não foi possível criar o arquivo.")
        }
        CGImageDestinationAddImage(destination, image, nil)
        guard CGImageDestinationFinalize(destination) else { throw AudioEnvelope.Failure("Não foi possível salvar a imagem.") }
        return true
    }
}
#endif
