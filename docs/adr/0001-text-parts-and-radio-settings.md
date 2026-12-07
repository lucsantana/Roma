# ADR 0001 — Text parts and radio settings

## Decision

ROMA keeps four main tabs on Android and iOS. The main inbox orders Bitchat and Meshtastic conversations together, with their networks shown. New message asks for the network. The gear groups appearance, Bitchat, Meshtastic and Audio settings.

Use UTF-8 byte counts at both the composer and transport boundary. Rattlegram allows 95 bytes with encryption and 170 bytes in open mode. Meshtastic allows up to 200 bytes and also checks the encoded packet against the current Bluetooth write size. Committed text preserves whole graphemes. Reducing a limit keeps existing drafts available for editing.

Users may enable multipart independently for Rattlegram and Meshtastic. The switches default to off. Send text within one packet as entered. For longer text, put a human-readable prefix such as `1/3 ` inside each of at most five native messages. Each part keeps the destination and protection of its conversation. Standard clients display the parts individually.

Persist which parts are still waiting and which began transmission. Resume is explicit and continues only with waiting parts, with their original numbering. Rattlegram waits for playback to finish. Meshtastic waits for the radio queue and presents Bluetooth write status separately from routing acknowledgment. An uncertain part remains visible in the sender's history. Resuming checks the original channel configuration or Rattlegram key.

The first radio administration milestone covers the connected radio's identity, LoRa settings and channels. Read changes back from the same radio after applying them. Channel-link import previews additions and replacements. Adding requires free slots, compatible LoRa settings and distinct channel names. Replacement requires separate confirmation and shows affected channels and LoRa changes. Sharing is explicit because the encoded channel set may contain keys. Advanced radio settings and modules, remote administration and firmware updates are separate milestones.

## Glossary

| Term | Meaning in ROMA |
| --- | --- |
| Transport | The mechanism that sends a message. Bitchat uses its own mesh, Meshtastic uses a connected LoRa radio, and Rattlegram uses audio. |
| Node | A radio identity in the Meshtastic network that can be a direct-message destination. |
| Channel | A named Meshtastic destination slot with settings and channel protection configured on the radio. |
| Part | An ordinary text message containing a portion of a longer draft, prefixed with its position and total. |
| Partial send | An interrupted sequence with parts still waiting or parts whose result is uncertain. |

## Verification

- Shared source and codec checks passed, including a single Rattlegram receiver decoding five successive native messages.
- A local Android debug APK built. The Android suite reported 712 passed and three skipped. Twenty selected iOS tests passed on the simulator, covering codec boundaries, channel-link planning and recovery of pending audio parts.
- Android emulator checks covered the network picker, opening the Meshtastic destination list while disconnected, the Rattlegram limit with the keyboard open, SSTV's empty start and the settings hub in the dark theme with larger text. The iOS simulator showed the four tab labels with accessibility text sizing.
- ROMA Dev build 4 was installed as an update and launched on a physical iOS device.
- Successful physical tests with Heltec V4 radios were reported on 2026-12-02. The build and individual scenarios were unspecified. Interrupting a multipart send and resuming it after relaunch is a separate regression scenario.

See the [Audio guide](../audio.md), [Meshtastic guide](../meshtastic.md) and [interface checklist](../interface.md).
