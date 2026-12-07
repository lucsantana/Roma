# Roadmap and implementation status

The initial source integration adds native Roma development shells around pinned Bitchat applications. Source, palette and dependency-integrity checks pass locally; native builds and tests have also passed for the reference source tree. The [BLE reference baseline](ble-baseline.md) records initial manual foreground Roma Android ↔ Roma iOS messaging and interoperability of both Roma platforms with original Bitchat iOS. Roma iOS ↔ Roma iOS is still unvalidated. Full physical acceptance remains open; consult the pull request checks and outstanding cases.

| Workstream | Tracking | Completion condition |
| --- | --- | --- |
| BLE development apps | [#1](https://github.com/lucsantana/Roma/issues/1) | Successful native builds and physical cross-platform/original-client messaging tests |
| Roma account, contacts, history and interface | [#2](https://github.com/lucsantana/Roma/issues/2) | Offline identity, verified associations, persistent individual conversations and separated network areas |
| Meshtastic | [#3](https://github.com/lucsantana/Roma/issues/3) | Native radio integration and physical LoRa interoperability |
| BLE–LoRa bridge | [#4](https://github.com/lucsantana/Roma/issues/4) | Authenticated routing, bounded queue/retries, deduplication and three-phone/two-radio proof |
| Licensing and distribution | [#5](https://github.com/lucsantana/Roma/issues/5) | Dependency notices, upstream inconsistency review and production distribution readiness |
| Future account transfer | [#6](https://github.com/lucsantana/Roma/issues/6) | Safe transfer with defined old-device behavior |
| Future Roma broadcast | [#7](https://github.com/lucsantana/Roma/issues/7) | Product/protocol evaluation without removing native channels |
| SSTV image demonstration | [#12](https://github.com/lucsantana/Roma/issues/12) | In-app Android/iOS audio image transmission and reception, independently validated |
| Digital audio / Rattlegram demonstration | [#13](https://github.com/lucsantana/Roma/issues/13) | In-app transmit/receive integration and measured interoperability |
| Future transmitted-audio archive | [#18](https://github.com/lucsantana/Roma/issues/18) | Protected SSTV/Rattlegram waveform recording, later decoding/retransmission and explicit replay behavior |
| Future independent audio conversations/keys | [#19](https://github.com/lucsantana/Roma/issues/19) | Conversation/key identification, protected storage, rotation and migration from the current shared key |
| Future disappearing messages | [#8](https://github.com/lucsantana/Roma/issues/8) | Optional expiration semantics after persistent history |

Work on BLE and LoRa independently before the bridge. Preserve existing upstream functions throughout; the individual-text limit applies to new Roma features, not to native channel removal.

No task is marked complete merely because source exists, CI is configured or a device is available. The LoRa/Meshtastic modules have arrived; public-network testing and full physical radio acceptance remain pending.

The [first native Meshtastic adapter](meshtastic.md) is tracked in [PR #15](https://github.com/lucsantana/Roma/pull/15): foreground radio connection, existing nodes/channels, local text history and explicit Bluetooth/routing states. Full client parity, physical delivery and the bridge remain separate acceptance work.

The [Audio workspace](audio.md) implements foreground SSTV/Rattlegram, protected persistent conversations/gallery, QR key pairing and screen/inactivity controls. Its [validation record](audio.md#delivery-and-validation-record-2026-12-02) records successful native builds/tests, installation on Galaxy S23/iPhone 13 Pro and partial Android foreground checks. Cross-phone reception/QR, Photos export, iOS behavior and USB/radio acceptance remain pending in #12/#13. Automatic PTT, digital file transfer, MSX-style FSK and V.17 fax remain future work; #18/#19 are backlog only.

The [text and settings update](adr/0001-text-parts-and-radio-settings.md) adds persistent multipart sending for Rattlegram and Meshtastic, a shared settings entry point and basic administration of the connected Meshtastic radio. The validation record distinguishes successful physical radio tests reported for Heltec V4 from the multipart interruption and resume scenario.
