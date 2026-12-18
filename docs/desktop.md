# Desktop apps

Status: macOS in progress. Windows and Linux: phases 0 (foundation) and 1 (Ajustes and Áudio) in progress; no messaging or radio yet.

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
| 3. Conversas and Canais over the internet | Identity, Noise, Nostr, `#mesh`, location channels and DMs on the JVM |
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

## Windows and Linux (phase 3: research notes, not started)

Findings from reading the pinned Bitchat Android `nostr` and `geohash` packages, before any code:

- **Copy unchanged** (pure JVM, needs only `android.util.Log` and an `android.util.Base64` shim): `Bech32`, `NostrCrypto` (adds Tink for XChaCha20), `NostrEvent`, `NostrFilter`, `NostrRequest`, `NostrProofOfWork`, `NostrEventDeduplicator`, `NostrPendingEventQueue`, `NostrLiveSubscriptionPrivacy`, `Geohash`, `LocationChannel`, `LiveLocationPrivacyGate`, `GeohashNostrPrivacyPolicy`. `NostrProtocol` also compiles once `NostrIdentity` and `PoWPreferenceManager` exist (a small `Context`/`SharedPreferences` shim would let `PoWPreferenceManager` copy unchanged).
- **Port** (bound to Android services, Tor, mesh or UI state): `NostrIdentityBridge` (same HMAC-SHA256 per-geohash derivation, seed and key stored with `DesktopStorageCipher`), `NostrRelayManager` (OkHttp WebSockets, no Tor), `RelayDirectory` (nearest 5 relays from `assets/nostr_relays.csv`, which must be shipped), `GeohashMessageHandler`, the geohash parts of `NostrTransport` and `NostrDirectMessageHandler`, and `NostrEmbeddedBitChat` (needs `MeshPacketUtils.hexStringToByteArray` and `ContactIdentityResolver`).
- **Interop rules to match the phones:** channel messages are kind 20000 with `g`, `n` and optional `t=teleport` tags, sent to the 5 relays nearest the geohash; presence is kind 20001; subscriptions use `geohashMessages` since 1 h (limit 200) and gift wraps since 48 h on all connected relays (defaults `relay.damus.io`, `relay.primal.net`, `offchain.pub`, `nostr21.com`). Geohash DMs are NIP-17 gift wraps whose content is `bitchat1:` + base64url of a `NOISE_ENCRYPTED` BitchatPacket with no recipient ID, carrying a `PrivateMessagePacket`; delivered and read acks use the same envelope.
- **Desktop has no GPS:** the location channel is chosen by typing a geohash or place (teleported, as Bitchat marks it). `#mesh` needs the Bluetooth mesh, so it waits for phase 4.

## Windows and Linux (phase 2: Rádio)

- **Three ways to reach a Meshtastic radio**, chosen in *Conectar rádio* (Rádio, Canais or Ajustes › Rádio):
  - **USB** with jSerialComm at 115200 8N1 (CP210x, CH34x, FTDI and native USB boards appear as COM ports on Windows; on Linux the user needs the `dialout` group). The list refreshes every 2 s, USB adapters first.
  - **Bluetooth LE**, with the computer as the Meshtastic client (the same GATT service, FROM_RADIO and TO_RADIO as the phone apps; FROM_RADIO is read until empty after each write and polled every 400 ms). Windows uses WinRT through a small C++/WinRT library (`roma_ble.dll`, built by CI with clang-cl); pairing asks for the radio's PIN (default `123456`) in Roma. Linux uses BlueZ over D-Bus (`bluez-dbus`); pair once with `bluetoothctl` if the radio asks for a PIN. This does not touch the Bitchat Bluetooth mesh, which stays off on desktop.
  - **Wi‑Fi or Ethernet** over TCP port 4403 with the radio's host name or IP (`meshtastic.local` works where mDNS resolves).
- **Protocol:** USB and TCP use the Meshtastic stream framing (`0x94 0xC3`, 16-bit length, debug console bytes skipped, 32×`0xC3` wake). `RadioSession` is a port of Android's `MeshtasticViewModel`: the same handshake, statuses (*Enviado ao rádio*, *ACK Meshtastic recebido — não é leitura*, network errors), 200-byte UTF‑8 limit, 8 pending messages and reboot handling. `RadioModels.kt` and its `RadioCodecTest` are copied unchanged from the Android overlay.
- **History:** one sealed AES-256-GCM file per radio (USB port, Bluetooth address or TCP host) in `roma-radio`, in the Android JSON shape; an unreadable file is kept and blocks that radio until *apagar histórico* in Ajustes › Rádio.
- **Screens:** Rádio lists threads (channels and direct messages) beside the conversation; Canais shows the radio's LoRa channels (Bluetooth mesh channels are disabled with a note).
- **Tests:** framing (split reads, console noise, resync, size limits) and a fake radio on a local TCP socket that runs the handshake, an incoming UTF‑8 message, a send with Meshtastic ACK, reboot handling and the archive rules through the real `TcpLink`.

### Windows phase 2 acceptance (pending)

- [ ] USB: a T-Beam/Heltec on a COM port connects, shows channels and nodes, exchanges text with a phone, shows the ACK.
- [ ] Bluetooth: the same radio over BLE after the PIN prompt; unplugging power shows *Rádio Bluetooth desconectado*.
- [ ] Wi‑Fi: the same radio by IP on port 4403.
- [ ] History survives closing Roma; *apagar histórico* in Ajustes › Rádio removes it.

## Windows and Linux (phase 1: Ajustes and Áudio)

- **Áudio** works like on the phones: one conversation with the lock in the composer (Enter transmits, Shift+Enter adds a line), one listen button, SSTV Robot 36 with a gallery beside the transmit area, *Salvar como PNG…* and *Usar para transmitir*. Pictures are chosen with the native file dialog (PNG, JPEG, BMP, GIF).
- **Shared code:** `AudioEnvelope.kt` and `AudioModels.kt` (split out of the Android `AudioArchive.kt`) and `AudioJni.cpp` are copied unchanged from the Android overlay; the C++ modem from `shared/audio` is built with CMake (Visual Studio clang-cl with a static runtime on Windows, because the vendored modem needs Clang or GCC; no Visual C++ redistributable is needed). The desktop `AudioArchive` is a port of the Android one, and the Android `AudioArchiveTest` and `AudioEnvelopeTest` run against it.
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
