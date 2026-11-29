# Audio demonstration: SSTV and walkie-talkie text

The **Audio / Áudio** tab is a foreground, offline demonstration on Android and iOS. It is separate from BLE and Meshtastic. It generates real audio and decodes microphone/input audio; no server is used.

## Available modes

- **Photo / SSTV:** select a local photo or the built-in color chart. Images are letterboxed to 320 × 240 and transmitted as Robot 36 color SSTV in approximately 37 seconds. Reception requires starting the receiver before the image header. The received image appears progressively. This analog mode is always open, has no sender authentication and does not reproduce the source file byte-for-byte.
- **Text / Rattlegram:** uses the pinned Rattlegram COFDMTV modem, differential QPSK and polar error correction. Open messages support up to 170 UTF-8 bytes and interoperate at the modem/text level with upstream Rattlegram. The fixed transmitted callsign is `ROMA`, not a verified identity. Upstream's optional spectrum-font decoration is omitted.
- **Encryption:** enabled by default for text. AES-256-GCM packets are armored as `R1:` plus Base64 of `nonce[12] || ciphertext || tag[16]`, with UTF-8 AAD `ROMA-AUDIO-1`. The encrypted limit is 95 UTF-8 bytes. Configure the same randomly generated 32-byte Base64 key on both phones through a trusted channel. This is a shared-key demonstration, not verified ROMA account pairing. The toggle selects outbound protection; received messages always show their actual protection status. Invalid encrypted packets never become plaintext. Upstream Rattlegram can relay/display the armored packet but cannot decrypt it.

`R1:` is reserved and cannot begin an open message. Nonces are random. Each running session rejects the last 256 successfully authenticated encrypted packets it has seen; this bounded in-memory protection is not durable replay prevention. Do not treat this demo as the final ROMA transport protocol.

Messages (up to 20), images and keys remain in memory. The demonstration does not save a second conversation archive. The clear action generates a new key. Leaving the iOS pane clears it; Android retains the in-memory demo until clearing or destroying the activity's view model. The upstream emergency clear stops audio and clears the demo. Exiting the pane or backgrounding stops transmission/reception. Microphone permission is requested only on Receive.

## Two-phone test

1. On both phones, select Audio and the same mode. Disable internet for the test.
2. Begin with open text, moderate speaker volume and a quiet room. Start Receive on one phone, then Transmit on the other. Repeat in both directions.
3. Copy one phone's shared key to the other through a trusted channel; enable encryption for text. Verify correct-key reception and wrong-key rejection. The key is never sent by the modem.
4. For SSTV, start Receive first, then transmit the built-in chart, then a photo. Expect a degraded reconstruction under noise, not an exact file copy.
5. Record device/OS/build, distance, audio route, volume, settings, bytes, transmission duration, success/failure and image legibility. Software round trips are not physical acceptance.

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

The C++ checks cover streaming text and SSTV reconstruction and reject invalid inputs; platform tests cover authenticated encryption, random nonces, wrong keys, tampering and UTF-8 byte limits. Physical acoustic, USB and over-the-air interoperability remain separate acceptance tests.

This implementation does not include digital file fragmentation, video, automatic forwarding/mesh, the BLE–LoRa bridge, FSK/MSX or V.17 fax. Track future SSTV acceptance in #12 and the remaining audio transport work in #13.
