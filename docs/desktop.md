# Desktop apps

Status: macOS in progress. Windows and Linux: phases 0 to 3 built (foundation, Ajustes and Áudio, Rádio, Conversas and Canais over the internet); not yet tried on a real Windows PC. Bluetooth mesh (phase 4): the Bitchat mesh engine runs on the desktop JVM; the Bluetooth transport is not started.

## Decision (2026-12-17)

Roma will have the complete app (Conversas, Canais, Rádio, Áudio, Ajustes) on macOS, Windows and Linux, built in two ways:

- **macOS: native Swift.** The pinned Bitchat Apple project is already a universal iOS and macOS app (`bitchat (macOS)` scheme, sandboxed target), and the Roma overlay is compiled into both targets. This reuses almost all iOS code.
- **Windows and Linux: Kotlin with Compose Multiplatform Desktop.** It reuses the Roma Kotlin logic, the shared palette and icons, and the C++ audio core through JNI. The Bitchat Android engine is Android-only (about 104k lines bound to Android Bluetooth, services and Keystore), so its core must be ported.

Alternatives considered: Compose Desktop on all three (loses the ready macOS Bitchat), Flutter or Tauri/Electron (rewrites everything, including the Bitchat protocol), and one native app per OS (highest maintenance).

## Windows and Linux plan (approved 2026-12-17)

Decisions: Windows 10 and 11 (x64), unsigned installer for now, direct download only (no Microsoft Store), Linux built alongside Windows in every phase, and no Tor in the first desktop version ([#24](https://github.com/lucsantana/Roma/issues/24) tracks it).

| Phase | Delivers |
|---|---|
| 0. Foundation | `apps/desktop` Compose Desktop project, JVM Bitchat core extracted by `prepare.py`, CI building an MSI and a .deb |
| 1. Shell, Ajustes, Áudio | Full side rail, centralized Ajustes, Áudio on the shared C++ core with device choice |
| 2. Rádio | Meshtastic over USB serial (COM ports, `/dev/ttyUSB*`, `/dev/ttyACM*`) and TCP |
| 3. Conversas and Canais over the internet | Identity, Nostr, location channels and DMs on the JVM (`#mesh` needs Bluetooth, so it moved to phase 4) |
| 4. Bluetooth mesh | WinRT central and peripheral (GATT server) through JNI; BlueZ on Linux. Depends on adapter support for the peripheral role |
| 5. Installer and release | Installer polish, upgrade path, release workflow |

## Windows and Linux (phase 0)

Build: `python3 scripts/prepare.py desktop`, then `./gradlew test :app:run` (or `:app:packageMsi` / `:app:packageDeb`) in `.build/desktop`.

- **Modules:** `:app` (Compose Desktop UI), `:bitchat-core` and `:android-shims`.
- **Bitchat core:** `prepare.py` copies the pinned Bitchat Android `protocol`, `noise` (with the bundled Noise Java library), `model`, `sync` and a few `util` files byte-for-byte. Files that need Android services (`NoiseEncryptionService`, `FileSharingManager`, `GossipSyncManager`) stay out until they are ported. `:android-shims` supplies `android.util.Log`, `android.os.Parcelable` and `@Parcelize`, so upstream files need no edits. Preparation fails if an extracted file starts importing Android services.
- **Tests:** the upstream Noise test vectors, Noise session, identity announcement, peer state and GCS filter tests run unchanged on the desktop JVM, plus a wire-format round trip.
- **Shared design:** the palette (`design/palette.json`), the Phosphor icons (`design/icons/svg`) and the Roma strings (Android `roma.xml`, English and Portuguese) are generated into Kotlin at preparation time, so desktop shows the same colors, glyphs and words as the phones and the Mac. The app icon comes from the Apple app icon with rounded corners.
- **Navigation:** the same left rail as the Mac, Ajustes at the bottom, `Ctrl+1`–`Ctrl+5` switch sections. Sections not built yet say which phase brings them. Ajustes warns that Tor is not available on desktop.
- **CI:** job `Desktop Windows build` (`windows-latest`) uploads `roma-windows-debug` (unsigned per-user MSI, no administrator prompt); `Desktop Linux build` uploads `roma-linux-debug` (.deb). Windows SmartScreen warns about the unsigned installer: *More info › Run anyway*.

## Windows and Linux (phase 4 groundwork: the mesh engine)

The `#mesh` engine is Bitchat Android's own code, not a port. Desktop only has to supply the radio below it.

- **Copied unchanged** into `:bitchat-core`: `MeshCore` and everything it drives (`PacketProcessor`, `MessageHandler`, `SecurityManager`, `PeerManager`, `FragmentManager`, `StoreForwardManager`, `PacketRelayManager`, private media, gossip sync, mesh graph), `NoiseEncryptionService`, `EncryptionService`, `SecureIdentityStateManager`, favorites, contacts, seen messages, verification and live voice assembly. `GossipSyncManager` has one cut: an unused import of the Android Bluetooth broadcaster.
- **Android stand-ins** in `:android-shims`: `Context` (folders and preferences), `SharedPreferences`, Jetpack Security's `EncryptedSharedPreferences` and `MasterKey`, `Uri` and the KTX helpers. A `PreferencesStore` decides where preferences live; tests keep them in memory, and the app will install a sealed store before the mesh ships. Preparation fails if a copied file imports an Android name the shims do not declare.
- **Desktop ports** with the upstream names the engine calls: `AppStateStore` (in memory; Android's SQLite history is not ported), `DebugSettingsManager` (relay switch and packet log), `FileUtils` (saving incoming files) and `PttAudioPlayer` (silent: no AAC decoder yet, voice notes are still saved).
- **Still Android-only**: `BluetoothMeshService`, GATT client and server, the packet broadcaster, connection tracking and power management. Desktop implements the upstream `MeshTransport` interface instead (WinRT on Windows, BlueZ on Linux).
- **Tests:** the upstream mesh, Noise, crypto, favorites, gossip and mesh-graph tests run unchanged (168 tests in `:bitchat-core`); `:android-test-shims` stands in for Robolectric's runner and application. `MeshCoreLoopbackTest` joins two engines with an in-memory `MeshTransport` that carries real wire bytes: announces, a signed `#mesh` message, and a Noise private message with its delivery ack.

## Windows and Linux (phase 3: Conversas and Canais over the internet)

Location channels and private conversations over Nostr, on the same relays and wire format as Bitchat Android and iOS, so a desktop user and a phone user in the same channel see each other. No Tor ([#24](https://github.com/lucsantana/Roma/issues/24)): Ajustes › Privacidade says the relays see the computer's IP.

- **Copied unchanged** into `:bitchat-core` by `prepare.py`: `Bech32`, `NostrCrypto` (with Tink for XChaCha20), `NostrEvent`, `NostrFilter`, `NostrRequest`, `NostrProofOfWork`, `NostrEventDeduplicator`, `NostrProtocol`, `NostrEmbeddedBitChat`, `MeshPacketUtils`, `ContactIdentityResolver`, `FavoriteControlMessage`, `Geohash` and `LocationChannel`, plus the upstream `NostrProtocolTest`, `NostrEventDeduplicatorTest` and `Bech32PaddingTest`. `NostrIdentity.kt` is copied with only the Android-bound `NostrIdentityBridge` cut out (preparation fails if upstream moves it). `:android-shims` adds `android.util.Base64`; `PoWPreferenceManager` is a small in-memory port (proof of work off, as the phones' default). The pinned `nostr_relays.csv` ships as a resource.
- **Ported** in the new `:nostr` module (plain JVM, no Compose): `GeohashIdentities` (the phones' per-geohash key derivation from a 32-byte device seed), `RelayPool` (OkHttp WebSockets, reconnect with the phones' backoff, resubscribe, a small outbox while connecting, client-side filter check and de-duplication), `RelayDirectory` (5 relays nearest the geohash), and `GeohashChat`, a port of `GeohashMessageHandler`, `NostrDirectMessageHandler` and the geohash parts of `NostrTransport`.
- **Wire format:** channel messages are kind 20000 with `g`, `n` and `t=teleport` (desktop has no GPS, so every channel is visited, as Bitchat marks it), sent to the 5 nearest relays; the channel is read from them for the last hour (200 events) with presence (kind 20001) to count active people. Desktop does not send presence, like a teleported phone. DMs are NIP-17 gift wraps to the peer's per-channel key with `bitchat1:` and a `NOISE_ENCRYPTED` packet without recipient; delivered and read acks use the same envelope (read acks about 3 per second). Gift wraps are read on every connected relay for the last 48 hours.
- **Storage:** nickname, joined channels, the device seed and the DMs are one sealed AES-256-GCM file (`nostr/state`, key protected by DPAPI on Windows). Channel messages are not stored, as on the phones. A file that cannot be opened is kept and blocks Conversas and Canais until *Apagar conversas e identidades pela internet* in Ajustes › Privacidade, which also gives new identities everywhere.
- **Screens:** Canais lists the joined location channels; *Entrar em um canal* takes a geohash as the phones show it (`#6gyf4b`) or coordinates with an area size (Quarteirão to Região), and an optional local name. The channel shows people active in the last 5 minutes and the relay count; clicking a name opens a private conversation. Conversas lists the private conversations with unread counts and shows *enviando*, *enviada*, *entregue* and *lida*. Ajustes has a new Perfil page for the nickname.
- **Not on desktop yet:** `#mesh` and Bluetooth conversations (phase 4), favorites and files over Nostr (they need the mesh's Noise keys), location notes, proof of work, Tor, and the phones' daily refresh of the relay list.
- **Tests:** `:nostr` runs two desktop clients against a local fake relay: the channel message format and nickname, DMs with delivered and read states, a DM built exactly as Bitchat Android builds it (and its delivered ack back), the sealed state across a restart, the locked file and erase, and reconnect with resubscription. The per-geohash key derivation is checked against independently computed values.

### Windows phase 3 acceptance (pending)

- [ ] A phone with Bitchat or Roma and the PC in the same location channel (PC enters the phone's geohash) see each other's messages; the PC shows as visiting.
- [ ] A private conversation started from the PC reaches the phone, and the PC shows *entregue* and then *lida*; the phone's answer reaches the PC.
- [ ] Closing and reopening Roma keeps the nickname, channels and conversations; *apagar* in Ajustes › Privacidade removes them.

## Windows and Linux (phase 2: Rádio)

- **Three ways to reach a Meshtastic radio**, chosen in *Conectar rádio* (Rádio, Canais or Ajustes › Rádio):
  - **USB** with jSerialComm at 115200 8N1 (CP210x, CH34x, FTDI and native USB boards appear as COM ports on Windows; on Linux the user needs the `dialout` group). The list refreshes every 2 s, USB adapters first.
  - **Bluetooth LE**, with the computer as the Meshtastic client (the same GATT service, FROM_RADIO and TO_RADIO as the phone apps; FROM_RADIO is read until empty after each write and polled every 400 ms). Windows uses WinRT through a small C++/WinRT library (`roma_ble.dll`, built by CI with clang-cl); pairing asks for the radio's PIN (default `123456`) in Roma. Linux uses BlueZ over D-Bus (`bluez-dbus`); pair once with `bluetoothctl` if the radio asks for a PIN. This does not touch the Bitchat Bluetooth mesh, which stays off on desktop.
  - **Wi‑Fi or Ethernet** over TCP port 4403 with the radio's host name or IP (`meshtastic.local` works where mDNS resolves).
- **Protocol:** USB and TCP use the Meshtastic stream framing (`0x94 0xC3`, 16-bit length, debug console bytes skipped, 32×`0xC3` wake). `RadioSession` and Android's `MeshtasticViewModel` share `RadioProtocol.kt` unchanged: the handshake, statuses (*Enviado ao rádio*, *ACK Meshtastic recebido — não é leitura*, network errors), 200-byte UTF‑8 limit, 8 pending messages and reboot handling. Each keeps only its link, timers and storage. `RadioModels.kt`, `RadioProtocol.kt`, `RadioArchive.kt`, `RadioHistoryWriter.kt` and their tests (`RadioCodecTest`, `RadioProtocolTest`, `RadioHistoryTest`) are copied unchanged from the Android overlay.
- **History:** one sealed AES-256-GCM file per radio (USB port, Bluetooth address or TCP host) in `roma-radio`, the same `RadioArchive` as Android; an unreadable file is kept and blocks that radio until *apagar histórico* in Ajustes › Rádio. Writes run off the UI thread and a burst of changes becomes one write; a sent message is in the history before it reaches the radio.
- **Screens:** Rádio lists threads (channels and direct messages) beside the conversation; Canais shows the radio's LoRa channels (Bluetooth mesh channels are disabled with a note).
- **Tests:** framing (split reads, console noise, resync, size limits) and a fake radio on a local TCP socket that runs the handshake, an incoming UTF‑8 message, a send with Meshtastic ACK, reboot handling and the archive rules through the real `TcpLink`.

### Windows phase 2 acceptance (pending)

- [ ] USB: a T-Beam/Heltec on a COM port connects, shows channels and nodes, exchanges text with a phone, shows the ACK.
- [ ] Bluetooth: the same radio over BLE after the PIN prompt; unplugging power shows *Rádio Bluetooth desconectado*.
- [ ] Wi‑Fi: the same radio by IP on port 4403.
- [ ] History survives closing Roma; *apagar histórico* in Ajustes › Rádio removes it.

## Windows and Linux (phase 1: Ajustes and Áudio)

- **Áudio** works like on the phones: one conversation with the lock in the composer (Enter transmits, Shift+Enter adds a line), one listen button, SSTV Robot 36 with a gallery beside the transmit area, *Salvar como PNG…* and *Usar para transmitir*. Pictures are chosen with the native file dialog (PNG, JPEG, BMP, GIF).
- **Shared code:** `AudioEnvelope.kt` and `AudioModels.kt` (split out of the Android `AudioArchive.kt`) and `AudioJni.cpp` are copied unchanged from the Android overlay; the C++ modem from `shared/audio` is built with CMake (Visual Studio clang-cl with a static runtime on Windows, because the vendored modem needs Clang or GCC; no Visual C++ redistributable is needed). `AudioArchive.kt` is shared unchanged too; each platform's `AudioArchiveStore.kt` only says where it lives and which key store protects it. The Android `AudioArchiveTest` and `AudioEnvelopeTest` run on desktop.
- **Sound devices:** Java Sound; Ajustes › Áudio lists inputs and outputs (USB interfaces included) and remembers the choice per computer. Devices that refuse 16 kHz are opened at 48 or 44.1 kHz and Roma converts the rate; a test checks that an encrypted frame still decodes after 48 kHz and 44.1 kHz conversion.
- **Storage:** the archive keeps the Android format and rules in `%LOCALAPPDATA%\ROMA\roma-audio` (Linux: `~/.local/share/roma/roma-audio`). Its AES-256-GCM key is protected with DPAPI for the Windows user; on Linux it is a file readable only by the user (Secret Service is not used yet).
- **Sleep:** Windows does not sleep while transmitting or listening (`SetThreadExecutionState`); Linux uses `systemd-inhibit` when present.
- **Ajustes** is one place with categories on the left (Áudio, Privacidade, Sobre) and the chosen page on the right. Áudio holds devices, the shared key (fingerprint, show QR, read a QR from a photo or screenshot, paste, generate, copy), VOX, tips and *apagar histórico*. The sliders button in Áudio opens it. There is no camera QR scanner on desktop.

### Windows phase 1 acceptance (pending)

- [ ] Encrypted and open text between the PC and a phone through speaker and microphone, both directions.
- [ ] SSTV image both directions; the PC stays awake during a 37 s image; PNG export opens in Photos.
- [ ] Same through a USB audio interface chosen in Ajustes › Áudio.
- [ ] Key pairing: a QR shown on the PC is read by the phone; a screenshot of the phone's QR is read by the PC.
- [ ] *Apagar histórico* removes history, gallery and key; a new key is created.

### Windows phase 0 acceptance (pending)

- [ ] The MSI from CI installs on Windows 10 without administrator rights and opens ROMA from the Start menu.
- [ ] Rail, icons and colors match the Mac in light and dark mode; `Ctrl+1`–`Ctrl+5` work.
- [ ] Uninstall from *Settings › Apps* removes it.

## macOS (phase 1)

- CI job `macOS desktop build` builds an unsigned Debug app and uploads `roma-macos-debug`.
- Entitlements added to the upstream sandbox: `com.apple.security.device.serial` (USB radios) and `com.apple.security.device.audio-input`.
- **Navigation:** a left rail with the same five sections, glyphs and unread badge as the phone tab bar; Ajustes sits at the bottom. `⌘1`–`⌘5` switch sections. The rail stays visible while a Bitchat conversation is open.
- **Rádio:** besides Bluetooth, Meshtastic radios plugged in by USB appear under *Rádios USB* (`/dev/cu.usbserial*`, `cu.usbmodem*`, `cu.SLAB_USBtoUART*`, `cu.wchusbserial*`). The link uses the Meshtastic stream API (115200 8N1, `0x94 0xC3` + 16-bit length), sends the 32-byte wake sequence, and reuses the same handshake, history and message handling as Bluetooth. History is kept per USB port name.
- **Áudio:** the Mac does not sleep while transmitting or listening; images to transmit are picked from files; gallery images are saved as PNG with a save panel. The audio core is unchanged.

### macOS acceptance (pending)

- [ ] Unsigned CI app opens on Apple silicon and Intel (right-click › Open).
- [ ] Bitchat: discovery and text both ways with an iPhone and an Android phone.
- [ ] Canais: `#mesh` and a location channel.
- [ ] Rádio: Meshtastic over USB (CP210x/CH34x board and a native USB board), channel and direct message both ways; unplugging shows *Rádio USB desconectado*.
- [ ] Rádio: Meshtastic over Bluetooth.
- [ ] Áudio: SSTV and encrypted text between Mac and phone through speaker/microphone and through a USB audio interface; Mac stays awake during a 37 s image.
- [ ] Panic erase clears radio and audio history on the Mac.
