# Desktop apps

Status: macOS in progress. Windows and Linux: phase 0 (foundation) in progress; no messaging, radio or audio yet.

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
