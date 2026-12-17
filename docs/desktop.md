# Desktop apps

Status: phase 1 (macOS) in progress. Windows and Linux are planned, not implemented.

## Decision (2026-12-17)

Roma will have the complete app (Conversas, Canais, Rádio, Áudio, Ajustes) on macOS, Windows and Linux, built in two ways:

- **macOS: native Swift.** The pinned Bitchat Apple project is already a universal iOS and macOS app (`bitchat (macOS)` scheme, sandboxed target), and the Roma overlay is compiled into both targets. This reuses almost all iOS code.
- **Windows and Linux: Kotlin with Compose Multiplatform Desktop.** It reuses the Roma Kotlin logic, the shared palette and icons, and the C++ audio core through JNI. The Bitchat Android engine is Android-only (about 104k lines bound to Android Bluetooth, services and Keystore), so its core must be ported.

Alternatives considered: Compose Desktop on all three (loses the ready macOS Bitchat), Flutter or Tauri/Electron (rewrites everything, including the Bitchat protocol), and one native app per OS (highest maintenance).

## Phases

1. **macOS.** Build the macOS target in CI, adapt Áudio (desktop sleep prevention, image import from files, PNG export) and add Meshtastic over USB serial. Desktop navigation uses a WhatsApp Desktop-style side rail.
2. **Windows and Linux base.** Compose Desktop shell with Rádio (Meshtastic over USB serial and TCP), Áudio (shared C++ core) and Ajustes.
3. **Conversas and Canais over the internet.** Nostr and location channels, porting the Bitchat core (Noise, packets, Nostr) to the JVM.
4. **Bluetooth mesh.** Linux first (BlueZ supports the peripheral role), Windows last (requires WinRT GATT server and advertising code; no mature Kotlin or Rust library covers it). Highest risk; needs physical testing with real adapters.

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
