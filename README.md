# Roma

Roma is a community-driven, open-source protocol and application project designed to interconnect Bitchat's Bluetooth mesh network with LoRa-based Meshtastic networks, enabling communication without cellular service or internet access.

## Vision

Build an open interoperability layer and a unified application that allow messages to move between these networks through compatible bridge devices.

The planned architecture connects:

- **Bitchat networks:** local communication over Bluetooth mesh.
- **Meshtastic networks:** communication over LoRa radios connected to compatible devices.
- **Roma bridges:** a planned protocol translation and message forwarding layer between the two networks.

LoRa is the radio technology; Meshtastic is the initial target networking ecosystem for Roma's LoRa integration. Support for other LoRa-based protocols may be explored separately.

## Project status

Roma has an initial native BLE development integration for Android and iOS. It builds pinned Bitchat sources with a Roma shell and separate installation identifiers, preserving the upstream messaging engine. Source generation is tested; consult the CI results for native build status.

The [BLE reference baseline](docs/ble-baseline.md), tagged `v0.1.0-ble-baseline`, records manually confirmed foreground discovery and bidirectional individual text messaging without internet, for Roma Android ↔ Roma iOS and for each Roma platform ↔ original Bitchat iOS. Simultaneous Bluetooth power-cycle recovery remains a known limitation; full physical acceptance is still open.

The [network interface](docs/interface.md) adds a unified ROMA inbox with source labels, search, unread filters and separate Bitchat and Meshtastic sections on Android and iOS. Bitchat conversations and features use the existing native workspace. The [Meshtastic adapter](docs/meshtastic.md) adds direct Bluetooth radio connection, node/channel discovery and text messaging; physical LoRa acceptance remains pending. Physical acceptance of this interface is pending.

This is not yet the complete Roma messenger. Roma-specific identity/history, full Meshtastic client parity and the BLE–LoRa bridge are not implemented. Cross-network delivery and encryption must not be assumed.

The [visual identity](docs/visual-identity.md) defines the logo-derived palette shared by Android and iOS.

The [Audio demonstration](docs/audio.md) adds a separate native tab for Robot 36 SSTV images and Rattlegram-compatible text through speakers/microphones or compatible system USB audio interfaces. Separate encrypted/open text conversations use optional shared-key AES-GCM; SSTV is explicitly open. Audio includes protected local history, a gallery, QR key pairing and a receive inactivity timeout. The [delivery and validation record](docs/audio.md#delivery-and-validation-record-2026-12-02) distinguishes automated checks and partial device checks from the remaining cross-phone/USB/radio acceptance. Automatic PTT control is not implemented.

The [desktop plan](docs/desktop.md) covers macOS, Windows and Linux. The macOS app is built from the same Swift sources as iOS and adds Meshtastic over USB. Windows and Linux use Kotlin with Compose Desktop; the foundation (shell, JVM Bitchat core and CI installers) is in progress.

## Get started

```sh
git clone https://github.com/lucsantana/Roma.git
cd Roma
python3 scripts/prepare.py all
python3 -m unittest discover -s tests -v
```

Use Python 3.12+. See [development setup](docs/development.md) for Android and iPhone build/signing requirements. Network access is required to fetch the pinned sources and build dependencies.

## Repository layout

| Path | Purpose |
| --- | --- |
| `apps/android/overlay/` | Roma Kotlin/Compose additions |
| `apps/ios/overlay/` | Roma SwiftUI additions |
| `scripts/prepare.py` | Reproducible upstream source preparation and explicit integration changes |
| `upstream.lock.json` | Exact upstream revisions |
| `tests/` | Source integration and preparation safety checks |
| `docs/` | Requirements, architecture, setup, roadmap and physical acceptance tests |
| `.github/workflows/` | Android, iOS and integration checks |

Generated `.build/` projects and cached `.upstream/` sources are local outputs, not the source of truth for Roma changes.

Read the [requirements](docs/requirements.md), [architecture](docs/architecture.md), [roadmap and tracked tasks](docs/roadmap.md), [physical test plan](docs/testing.md), [contribution guide](CONTRIBUTING.md) and [third-party notices](THIRD_PARTY.md).

## Architecture decisions

The initial architecture follows a native, offline-first approach. These decisions define the intended implementation direction; they do not describe completed functionality.

| Area | Decision |
| --- | --- |
| Android application | Native Android application written in **Kotlin**. |
| iOS application | Native iOS application written in **Swift**. |
| Mobile implementation | Separate native applications with direct access to each platform's Bluetooth APIs, permissions, lifecycle, and background execution capabilities. |
| Protocol interoperability | A shared, platform-independent Roma protocol specification with common message formats and compatibility test vectors for both native implementations. |
| Network integration | Separate adapters for Bitchat interoperability and compatible LoRa / Meshtastic devices, keeping transport-specific behavior separate from application logic. |
| Offline operation | Core messaging is designed to operate without cellular service, internet access, or a mandatory cloud backend. Delivery still depends on powered devices and reachable peers or radio links. |
| LoRa hardware | Use compatible external LoRa / Meshtastic radios. The mobile application does not replace the radio hardware. |

Native applications are chosen to give each platform explicit control over device integration and operating-system behavior. Background communication remains subject to Android and iOS restrictions and must be tested on real devices.

Bridge placement, message routing, duplicate suppression, persistence, identity mapping, cross-network encryption, and supported hardware remain open design topics. They will be documented and validated through public architectural proposals before implementation. No end-to-end privacy guarantee across the bridge is claimed at this stage.

## Community

Roma is intended to remain fully open source and to be developed and maintained by the open-source community. Technical proposals, architectural decisions, and contributions should be discussed publicly in this repository.

## License

Roma's original code is free software licensed under the GNU General Public License, version 3 or, at your option, any later version (`GPL-3.0-or-later`). See [LICENSE](LICENSE) for the full license text.

Third-party components retain their respective licenses and copyright notices.
