# Third-party sources

Roma's original code remains GPL-3.0-or-later. This does not replace third-party licenses or copyright notices.

The audio demonstration vendors the Rattlegram v1.19 C++ modem by Ahmet Inan (`4df0f3af3c6da63f0d70512392e80c7a31b72099`, 0BSD) under `shared/audio/vendor/rattlegram`, preserving its copyright headers and LICENSE. `audio.lock.json` records original/modified encoder hashes: the sole local encoder patch removes the unused optional font-based fancy-header renderer and its font bitmap; that font asset is not bundled. No upstream Android UI is copied. `shared/audio/Robot36.hh` adapts Robot 36 timing and the FM filter approach from Ahmet Inan's 2011 CC0 implementation (`xdsopl/robot36`, `5860ded4716170b562c3e915c7eebb879742dcd4`); the CC0 text is retained in `shared/audio/ROBOT36-CC0.txt`. Roma's wrappers, UI and integration retain the repository GPL license.

| Component | Pinned revision | License evidence |
| --- | --- | --- |
| [Bitchat Apple](https://github.com/permissionlesstech/bitchat) | `04995f68e470a18d1fc99f86fa326c2a87bab4f2` | Repository `LICENSE`: Unlicense; retain notices and package licenses. |
| [Bitchat Android](https://github.com/permissionlesstech/bitchat-android) | `01294db3f097922f4ba148c1a7186d6776391bbd` | Repository `LICENSE.md`: GPL version 3. README also claims public domain; do not rely on that conflicting summary to remove GPL terms. Individual source/dependency notices remain intact. |

The preparation script retains all source license files, original headers, dependency declarations and lockfiles. Generated applications include third-party components beyond these two repositories; this table is not a complete dependency-license audit.

Roma changes currently cover the installation identity, root presentation, Android private shutdown permission/action and Android download endpoints. BLE services, wire formats and cryptographic implementations remain unchanged by the overlays. Build manifests identify source revisions and overlay hashes.

Meshtastic protocol integration uses `org.meshtastic:protobufs:2.8.3` (GPL-3.0) and the official Apple `MeshtasticProtobufs` generated package from revision `6ae8269bf5df44526fe653b6ecb87b703d76a897`. The vendored Swift package retains the upstream GPL license and generated headers; its sole package-manifest change pins SwiftProtobuf to exactly 1.41.0 (Apache-2.0 runtime). The Kotlin SDK uses the Apache-2.0 Square Wire runtime. See `meshtastic.lock.json` and `apps/ios/overlay/localPackages/MeshtasticProtobufs/LICENSE`. No Meshtastic firmware or upstream full application is bundled. Complete dependency and distribution review before publishing production binaries or store releases; no production signing/release pipeline is enabled here.

Interface icons are a selection of [Phosphor Icons](https://github.com/phosphor-icons/core) from `@phosphor-icons/core` 2.1.1 (MIT, Copyright (c) 2023 Phosphor Icons). The source SVGs and licence are kept in `design/icons`; `scripts/icons.py` converts the same paths into Android VectorDrawables and iOS image sets without altering the glyphs.

The Windows and Linux desktop app (`apps/desktop`) copies a subset of the pinned Bitchat Android sources (protocol, Noise including the bundled Noise Java library, model, sync and a few utilities) byte-for-byte into `.build/desktop/bitchat-core`, with Bitchat Android's `LICENSE.md` beside them; no upstream file is edited. It adds Compose Multiplatform and Kotlin coroutines (Apache-2.0), Bouncy Castle (MIT), Gson (Apache-2.0), JNA (Apache-2.0/LGPL-2.1), ZXing (Apache-2.0), JSON-java (Public Domain), the Meshtastic protobufs above (GPL-3.0), jSerialComm (Apache-2.0/LGPL-3.0), bluez-dbus and dbus-java (MIT) as dependencies. The Windows Bluetooth bridge (`apps/desktop/native/ble`) is Roma's own code using the Windows SDK C++/WinRT headers. The desktop app icon is derived from Roma's own Apple app icon.
