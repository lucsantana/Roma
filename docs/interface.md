# Roma network interface

The main **ROMA** section is a unified inbox. It aggregates existing private conversations and shows a network label on every row. Network labels describe the messaging ecosystem, not the app installed by the other person or a verified Roma identity.

## Navigation

- **ROMA:** conversation list, latest-message previews, unread indicators, name/message search and an unread filter. New conversation opens a network picker. Bitchat opens the nearby-person picker. Meshtastic opens separate channel and node lists, with radio pairing available from the same flow.
- **Bitchat:** the same existing Bitchat conversations, with access to native channels, verification and messaging through the original workspace.
- **Meshtastic:** Bluetooth radio selection, configured channels and nodes, and native text conversations. See the [radio integration and physical test plan](meshtastic.md).
- **Audio / Áudio:** separate foreground demonstration of SSTV Robot 36 image transmission/reception and Rattlegram text, with optional shared-key encryption for text. See [audio modes and the physical test plan](audio.md).

The ROMA inbox shows Bitchat and the most recently used Meshtastic radio archive together, ordered by most recent activity and labeled by network. Search and the unread filter apply across both. The gear opens appearance, native Bitchat settings, Meshtastic radio settings and Audio settings. Bitchat and Meshtastic remain distinct network identities. New network adapters must supply an explicit source label before their conversations can be aggregated. Do not infer network, identity verification or Roma membership from a nickname.

The shell uses system typography, compact conversation rows and headers, accessible touch targets, muted surfaces and the logo-derived orange palette. Light appearance is the default, with a persistent dark option, with Portuguese and English text. The iOS ROMA presentation uses flat surfaces and private-text bubbles, retaining rich-text interactions and delivery details. See the [visual identity specification](visual-identity.md) for shared colors and usage rules.

## Integration boundaries

Android reads the existing conversation `StateFlow` and opens the native private-chat sheet. iOS projects the existing `ConversationStore`, coalesces stable/ephemeral aliases by the available fingerprint and opens conversations through `PrivateConversationModel`. Store changes refresh the inbox; reading the inbox itself does not mark a conversation read.

Runtime and mesh ownership remain with the existing activity and `AppRuntime`. Opening a network section does not create a second mesh session. The audio demonstration owns its foreground audio session and stops it when the pane is exited or the app backgrounds. The native Bitchat workspace is shown when its features or a conversation are requested. Audio encryption is separate from existing Bitchat/Meshtastic cryptography and account identity.

## Validation status

The initial inbox revision passed Android/iOS builds and source checks. The brand/theme revision `1832c51` adds the shared palette documented in [visual identity](visual-identity.md), light-by-default appearance with a persistent dark option, and private-text bubbles on iOS.

Eight local Python checks passed, including contrast across both themes and preservation of BLE/protocol/crypto bytes. Clean offline source generation passed for Android and iOS. A signed iOS device build and the Swift `RomaMessagePresentationTests` passed; the latter verifies unchanged text/link content and independent bubble/transcript caches with synthetic data.

Android compilation and unit tests, iOS simulator compilation and source checks passed in [CI for `1832c51`](https://github.com/lucsantana/Roma/actions/runs/46094173631).

The updated iOS and Android apps were installed as upgrades. An additional iOS installation also succeeded. Manual review confirmed private-text bubbles, the light background and switching between both appearances. Android visual review of this brand revision, acceptance of the additional iOS installation and post-update BLE messaging remain pending. This is partial physical acceptance; larger text, notifications, attachments and other checklist items below still require validation.

## UI acceptance checklist

- Check empty and populated inboxes, long names, unread changes and offline retained conversations.
- Search by name and preview, clear search and combine it with the unread menu. Verify cross-network order and labels.
- Open New message and exercise both routes. Send to a nearby Bitchat contact, a Meshtastic node and a Meshtastic channel. Open the Meshtastic picker without a connection, pair the radio and continue selecting a destination.
- Verify an incoming notification can open the intended conversation.
- Switch between the three network sections and the Audio tab, then return to a conversation. Verify microphone/playback stop when leaving Audio.
- Open Settings from the gear. Check the appearance toggle, native Bitchat settings, radio administration and Audio settings.
- Check Portuguese/English, light/dark, larger text, keyboard and safe-area layout.
- Verify Meshtastic only unlocks sending after configuration completes and distinguishes Bluetooth writes from routing acknowledgements.
- Repeat foreground Android–iPhone BLE messaging without internet after installing the UI.

Record actual results separately from successful compilation. Keep real contact names, messages, location data, device identifiers and screenshots containing them out of public artifacts; use an empty simulator or synthetic fixtures for visual review.

The Meshtastic radio section is now implemented; its separate validation status and foreground limitations are recorded in [Meshtastic integration](meshtastic.md). Earlier inbox/theme validation is not evidence of physical LoRa acceptance.
