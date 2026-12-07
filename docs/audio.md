# Audio demonstration: SSTV and walkie-talkie text

The **Audio / Áudio** tab is a foreground, offline demonstration on Android and iOS. It is separate from BLE and Meshtastic. It generates real audio and decodes microphone/input audio; no server is used.

## Available modes

- **Photo / SSTV:** start Receive or choose a local photo. Use the options menu to load the built-in color chart for testing. Images are letterboxed to 320 × 240 and transmitted as Robot 36 color SSTV in approximately 37 seconds. Reception requires starting the receiver before the image header. The received image appears progressively. This analog mode is always open, has no sender authentication and does not reproduce the source file byte-for-byte.
- **Text / Rattlegram:** uses the pinned Rattlegram COFDMTV modem, differential QPSK and polar error correction. Open messages support up to 170 UTF-8 bytes and interoperate at the modem/text level with upstream Rattlegram. The fixed transmitted callsign is `ROMA`, not a verified identity. Upstream's optional spectrum-font decoration is omitted.
- **Encryption:** enabled by default for text. AES-256-GCM packets are armored as `R1:` plus Base64 of `nonce[12] || ciphertext || tag[16]`, with UTF-8 AAD `ROMA-AUDIO-1`. The encrypted limit is 95 UTF-8 bytes. Configure the same randomly generated 32-byte Base64 key on both phones through a trusted channel. This is a shared-key demonstration, not verified ROMA account pairing. Choosing the Encrypted or Open conversation determines outbound protection; received messages always show their actual protection status. Invalid encrypted packets never become plaintext. Upstream Rattlegram can relay/display the armored packet but cannot decrypt it.

`R1:` is reserved and cannot begin an open message. Nonces are random. Each running session rejects the last 256 successfully authenticated encrypted packets it has seen; this bounded in-memory protection is not durable replay prevention. Do not treat this demo as the final ROMA transport protocol.

## Audio workspace and local archive

Audio contains two separate areas, **Rattlegram** and **SSTV**. Rattlegram has **Encrypted / Criptografadas** and **Open / Abertas** conversations. Use the gear in the ROMA header to open Audio settings. Each conversation combines sent and received messages, timestamps and transmission state. The selected conversation determines outbound encryption; incoming packets are classified by their actual protection regardless of the visible tab. Unread messages are indicated on the other conversation. Audio conversations do not claim authenticated sender identities or integrate into BLE/Meshtastic conversations.

Audio settings retain one shared transmission key, one VOX preference and the **Send text in parts / Enviar textos em partes** switch. Copy/paste and camera pairing are available. A key QR contains `roma-audio-key:v1:<Base64 key>`; it is a secret, not a public identity QR. Readers validate the namespace, version and 32-byte key and require confirmation before replacement. Copy still uses raw Base64. Replacing the transmission key preserves history. Key text/QR is initially hidden and hidden again when navigating away or leaving the foreground. Camera access is requested only when scanning; microphone access only on Receive.

SSTV has **Transmit / Receive** and **Gallery** tabs. Transmit appears after choosing a photo, and reception can start with an empty selection. The gallery automatically archives complete receptions and transmissions that finished playback, using the 320 × 240 SSTV representation rather than the source file. Interrupted reception is a temporary preview and is not archived. Gallery items can be opened, reused for transmission, deleted or explicitly saved to Photos. Photos permission or legacy Android storage permission is requested only on export. Exported copies are outside ROMA's emergency cleanup.

The text composer counts UTF-8 bytes and rejects edits beyond the allowed size after keyboard composition. With the switch enabled, text beyond one message uses two to five sequential transmissions. The number and slash count toward each part's limit. Each part uses the selected conversation's encryption and the receiver sees separate numbered messages. Manual resume continues with the next unstarted part and requires the same shared key in encrypted mode. Cancelled or interrupted playback can leave a part with an uncertain result. Each pending sequence and its progress are stored with the Audio archive.

Conversations, the shared key, preferences and gallery survive app restarts. They are stored privately with authenticated per-item encryption, independent of the transmission key: CryptoKit AES-GCM plus the existing Keychain service on iOS; the existing AES-GCM storage primitive with a dedicated Android Keystore alias on Android. Audio storage is separate from BLE and Meshtastic, excluded from backup, and uses atomic writes. The archive decrypts pages of 50 records and loads image pixels on demand. Directory filenames are currently enumerated and sorted in memory; an index can be added if very large archives make enumeration slow. No raw audio is stored. There is no automatic age/count deletion; delete items or clear all Audio content explicitly. Corruption, missing keys and write failures are reported without replacing existing data. A send interrupted by process termination is displayed as an unknown outcome on reopening.

Emergency cleanup stops audio, invalidates pending file operations and deletes Audio records and its dedicated local key even if the pane was never opened. Old callbacks cannot recreate erased records. Manual Audio cleanup creates a fresh transmission key without changing BLE/Meshtastic data.

## Screen and receive timeout

Automatic screen locking is suppressed during transmission (including encoding) and reception; the prior setting is restored on completion, cancellation, error or leaving Audio. Manual lock, backgrounding and audio interruption still stop the operation. Scrolling, progress and Stop remain available; changing active audio mode or settings requires stopping first.

Reception ends after **60 seconds without recognized data**, returning to Ready with an inactivity message and releasing the microphone. SSTV line progress and recognized Rattlegram frames reset the monotonic deadline. A recognized frame with a wrong encryption key resets it but is rejected and never shown as plaintext. Ambient sound/voices do not reset it. Listening is always started manually, including after a transmission. Finished playback means **Transmitted — delivery not confirmed**, not reception or reading.

## Delivery and validation record (2026-12-02)

[PR #17](https://github.com/lucsantana/Roma/pull/17) delivers the Audio workspace described above. The validated application revision is `9978cc0`; later documentation-only commits do not add new application behavior.

| Evidence | Confirmed result |
| --- | --- |
| Automated integration and codec checks | 15 passed; includes source integrity and native preparation/panic integration |
| Android build and full unit suite | APK built; 712 tests, zero failures/errors, three skipped |
| iOS build and Audio tests | Simulator and signed device builds succeeded; eight Audio tests passed |
| CI for the application revision | [Run 46465464953](https://github.com/lucsantana/Roma/actions/runs/46465464953): integration, Android and iOS passed |
| Device installation | Galaxy S23 and iPhone 13 Pro updated without uninstalling or clearing data; native launch commands succeeded |
| Galaxy S23 foreground checks | Audio workspace opened without a storage error; screen-on flags were present during receive/transmit and released afterward; inactive reception ended; a local SSTV test-chart transmission created exactly one image record |

The physical checks did not continuously sample exact timeout/transmission duration or prove delivery to another phone. The device returned to its normal automatic lock behavior after the operation. Gallery detail/Photos export, cross-phone QR pairing and audio reception, iOS behavioral acceptance, USB interfaces and over-the-air radio tests remain open in [#12](https://github.com/lucsantana/Roma/issues/12) and [#13](https://github.com/lucsantana/Roma/issues/13). Merging the implementation does not mark these acceptance cases complete. Raw logs, keys, signing artifacts and device identifiers stay local.

Future audio recording/retransmission is [#18](https://github.com/lucsantana/Roma/issues/18). Independent conversation keys and their storage/identification/migration design are [#19](https://github.com/lucsantana/Roma/issues/19); the current implementation retains one shared transmission key.

## Two-phone test

1. On both phones, select Audio and the same area. Disable internet for the test.
2. Begin with open text, moderate speaker volume and a quiet room. Start Receive on one phone, then Transmit on the other. Repeat in both directions.
3. In Rattlegram Settings, scan the other phone's key QR and confirm replacement, or copy/paste the key through a trusted channel; open the Encrypted conversation. Verify correct-key reception and wrong-key rejection. The key is never sent by the modem.
4. Enable text in parts, transmit a five-part message and check that the other device receives five numbered messages in order. Cancel a later send, restart the sender and manually resume. Repeat open text with the original Rattlegram app. For SSTV, start Receive first, then transmit the built-in chart from the options menu, then a synthetic photo. Expect a degraded reconstruction under noise, not an exact file copy.
5. Set automatic locking to less than 37 seconds, send a complete SSTV image, and verify that the screen stays awake, Stop responds and the gallery adds exactly one image. Repeat with cancellation and backgrounding; no interrupted outgoing image should be archived. Start Receive in silence, verify automatic stop after one minute, then repeat with valid data and a wrong-key frame. Reopen the app to check archive/key persistence, test QR in both directions and explicitly save a gallery image to Photos. Keep private device logs and keys off GitHub.
6. Record device/OS/build, distance, audio route, volume, settings, bytes, transmission duration, success/failure and image legibility. Software round trips are not physical acceptance.

## Walkie-talkie connection

The same waveform can be coupled acoustically to a radio or routed through a compatible system USB audio input/output interface. USB-C alone does not establish interface compatibility or PTT control.

- Hold the radio's PTT before pressing Transmit and release after the waveform finishes, or enable the radio's VOX.
- **Prepare VOX** adds approximately one second of leading sound. Tune VOX delay/sensitivity on the actual radio to avoid clipping the header.
- The app follows the system audio route; validate both playback and recording through the connected interface. Automatic serial/CAT/HID PTT is not implemented.
- Use moderate, unclipped audio levels. Test interface pinout, radio filters, squelch, turnaround and radio-service/equipment conditions before over-the-air use.
- Android requests transient audio focus. iOS stops on audio interruption or loss of an audio device. Disconnects, permission denial and audio initialization errors are surfaced; no radio delivery acknowledgement is claimed.

## Integration and validation

`shared/audio` is the common C++17 core; preparation copies exactly the same sources into the Android CMake project and the local Swift package `RomaAudioDSP`. Platform UI/audio APIs stay native. `audio.lock.json` pins Rattlegram v1.19 and records source hashes and the small font-removal patch. Robot 36 timing/FM reception adapts the CC0 reference implementation noted in that file.

Run source/codec checks after preparing both platforms:

```sh
python3 -m unittest discover -s tests -v
```

The C++ checks cover streaming text and SSTV reconstruction and reject invalid inputs; platform tests cover authenticated encryption, random nonces, wrong keys, tampering and UTF-8 byte limits, plus deadline boundaries, QR validation, encrypted archive paging, key rotation, corruption/write failures, panic generation barriers and iOS idle-timer restoration after cancellation and a late encoder callback. Physical acoustic, USB and over-the-air interoperability remain separate acceptance tests.

This implementation does not include digital file fragmentation, video, automatic forwarding/mesh, the BLE–LoRa bridge, FSK/MSX or V.17 fax. Track future SSTV acceptance in #12 and the remaining audio transport work in #13.

Future audio recording/retransmission is tracked in #18. Multiple Rattlegram conversations with independent keys, key identifiers and storage/migration design are tracked in #19; neither is implemented by this workspace evolution.
