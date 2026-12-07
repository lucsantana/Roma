# Native Meshtastic integration

The Android and iOS apps connect directly to a Meshtastic radio over its official Bluetooth GATT API. Bitchat keeps its existing transport session. This is the first radio messaging milestone, not a BLE–LoRa bridge or full replacement for every feature of the official Meshtastic clients.

## Available flow

1. Open **Settings → Meshtastic → Buscar rádio**, or choose Meshtastic from **New message** and use **Conectar rádio**, with Bluetooth permission enabled.
2. Select the radio and accept the OS pairing prompt/PIN shown by the radio or configured by its owner.
3. Wait for configuration download to finish. The matching configuration nonce and local node ID are required before sending.
4. Choose an existing channel for channel broadcasts, or a known node for individual text. The individual-message channel can be selected before opening a node.
5. Messages and status stay in a local archive until explicitly erased, scoped to the connected radio. The most recently used archive can be viewed offline. Meshtastic conversations also appear in the main ROMA inbox with their source label.
6. Disconnect/reconnect explicitly after a radio restart or link failure. Messages are never silently resent after an uncertain Bluetooth write.

Only one phone should connect to each radio for the first test. Close other clients using that radio. The settings screen edits the connected radio's long and short names, region, modem preset, hop limit and channel slots. Power, device-wide security, optional modules, firmware updates and remote administration belong to later milestones. Configure compatible region, preset and channel settings before the test. A compatible LoRa transceiver alone is insufficient: it needs working Meshtastic firmware and Bluetooth support.

## Message and connection boundaries

- Uses the official Meshtastic `ToRadio`/`FromRadio` protobuf models, service `6ba1b218-15a8-461f-9fa8-5dcae273eafd`, acknowledged writes to `ToRadio`, notifications on `FromNum`, and reads from `FromRadio` until empty.
- Configuration requests use a random nonzero `want_config_id`; a stale completion nonce does not unlock sending. The configured hop limit is retained, bounded to the protocol range.
- Outgoing text is limited to **200 UTF-8 bytes**, or less if the destination packet exceeds the negotiated Bluetooth write size. Incoming native text up to 233 bytes is accepted. The separate **Send text in parts** setting allows up to five numbered native messages. Each part has its own radio status. Resume uses the original radio, channel settings and numbering for the remaining unstarted parts.
- The connection/write/read timers and outgoing Bluetooth queue are bounded. Android serializes GATT requests and negotiates MTU; iOS uses acknowledged writes within the peripheral's negotiated limit. A small MTU produces an explicit error instead of unsafe splitting of a protobuf frame.
- Deduplication checks sender/node, packet ID and text against the most recent 500 messages. History is retained until explicitly erased; it is not pruned at that boundary. Up to 1,000 node names are kept in memory. The current JSON archive is loaded/saved as a whole; large histories need a paged storage migration. Unreadable archives are preserved and block further writes to prevent silent replacement. Disabled channels are not offered for sending.
- A successful Bluetooth write means **sent to the radio**. A routing ACK is labeled separately and does not prove destination-app reading. Radio queue errors and routing errors update the associated message. No read receipt is invented.
- The new history participates in the existing emergency/panic wipe: connections stop before erasure, in-memory/durable archives are cleared, and failed cleanup prevents silent resumption. iOS uses the existing durable recovery transaction; Android persists a pending-cleanup marker and checks the storage commit.
- Individual sends explicitly request native Meshtastic PKI; missing keys or unsupported modes must produce an error instead of a channel-encrypted fallback. Channel broadcasts retain the radio’s configured channel protection. The radio/firmware performs cryptography; this adapter neither implements a cipher nor treats a public key as a verified human identity. This adapter does not establish a new ROMA authenticated identity or promise end-to-end cross-network confidentiality. Public/shared channels must not be treated as private ROMA conversations.
- Channel keys and editable settings are held in memory for the connected radio. The message archive retains a fingerprint for binding unfinished sequences to their original channel and LoRa configuration. The app does not retain position or telemetry for this integration.

## Radio configuration and channel links

- Review changes before sending them as local `ADMIN_APP` messages. The firmware may restart or drop Bluetooth after committing an edit. Reconnect the same radio to compare its returned identity, LoRa configuration and channels with the requested values. The app reports which values match and which require checking.
- Paste an official channel link or scan its QR. **Add** uses free slots and checks channel names and LoRa compatibility. **Replace** shows the slots and LoRa values that will change. Sharing a link or QR can disclose the keys for the selected radio's active channels.
- Verify import and sharing with a synthetic configuration in the official client. Check incompatible LoRa, duplicate names, full slots, cancelled confirmation and a radio disconnect before confirming the result.

## Sources and compatibility

Dependencies are fixed in [meshtastic.lock.json](../meshtastic.lock.json). Android consumes the official Kotlin/Wire protobuf SDK. iOS vendors the official generated `MeshtasticProtobufs` package from a fixed Meshtastic Apple revision, with an exact SwiftProtobuf runtime version. The firmware target for the first physical check is **2.7.26.54e0d8d**; the core API is protobuf-compatible, but this version has not yet been validated on physical hardware by this implementation.

References: [official client API](https://meshtastic.org/docs/development/device/client-api/), [official schemas/Kotlin SDK](https://github.com/meshtastic/protobufs), [official Apple client and Swift models](https://github.com/meshtastic/Meshtastic-Apple).

## Automated validation

Code revision `3ea822a` passed [source integration, Android app/unit tests and iOS simulator compilation](https://github.com/lucsantana/Roma/actions/runs/46102080130). Ten Python checks cover generation safety, preserved Bitchat protocol/license bytes, palette contrast and unchanged existing dependency checksums/trust rules. Ten selected local iOS protocol/archive/presentation tests and an unsigned device build also passed.

Native tests cover the configuration field, UTF-8 limits and high-bit IDs, channel/direct addressing, explicit PKI intent, malformed/unknown fields, live node updates, duplicate suppression, unread changes, ACK correlation, multi-session panic cleanup, storage-failure reporting, retention beyond 500 messages and corrupt-archive preservation. These are synthetic tests; they do not establish physical Bluetooth pairing, LoRa delivery, radio compatibility or background reliability. Physical Android/iOS installation of this milestone and radio acceptance remain pending.

## First physical acceptance test

Use synthetic messages only and keep device identifiers, radio keys, names, messages, logs and screenshots local.

- Connect one radio to Android and the other to iOS; verify both finish configuration, list the expected nodes/channels and show the chosen radio settings.
- Disable internet connectivity on the phones, retaining Bluetooth. Send a short channel message in each direction, then individual text in each direction. Check content, source badge, timestamp, unread state and status transitions.
- Repeat with two iPhones. A successful Android/iOS test does not establish iOS/iOS interoperability by itself.
- Close/reopen the app and confirm local history. Disconnect/reconnect a radio; messages with uncertain status must not be duplicated automatically.
- Test wrong PIN, Bluetooth permission denied/revoked, radio unavailable/rebooted, full radio queue and malformed/truncated packets.
- Test 200-byte outgoing text, a smaller Bluetooth write limit, accented characters and emoji. With multipart enabled, send five numbered packets in both directions and check for duplicates after cancellation, reconnect and manual resume. Confirm incoming native text up to 233 bytes.
- While connected to Meshtastic, repeat existing Bitchat discovery/messages. Check that changing tabs does not start a second radio connection.

Background reliability, automatic reconnect, advanced radio and module settings, remote administration, updates, maps, telemetry UI, media transfers, ROMA–Meshtastic identity association and the BLE–LoRa bridge require subsequent milestones. Do not report physical delivery or those features as validated merely because builds and protocol tests pass.
