# Roma network interface

The main **ROMA** section is a unified inbox. It aggregates existing private conversations and shows a network label on every row. Network labels describe the messaging ecosystem, not the app installed by the other person or a verified Roma identity.

## Navigation

A bottom bar, as in WhatsApp, has five sections on both platforms. A conversation opens full screen and hides the bar; back returns to the section it came from.

- **Conversas / Chats:** one inbox for Bitchat (Bluetooth) and Meshtastic (LoRa) conversations, newest first, with search, filter chips (All, Unread, Bluetooth, LoRa), a "People nearby" shortcut and a floating new-conversation button. Each row carries a network tag. The tab shows the unread count.
- **Canais / Channels:** open channels: Bluetooth mesh `#mesh`, location channels (opens the native channel picker) and, while a radio is connected, its Meshtastic channels.
- **Rádio / Radio:** LoRa only, with no mode switch so messages get the full height: the Meshtastic connection, radio conversations, channels and nodes.
- **Áudio / Audio:** described in [audio](audio.md): one conversation with an encryption lock in the composer, a large listen button that also stops transmission, and SSTV images with a gallery. Leaving the tab stops listening and transmission.
- **Ajustes / Settings:** every setting in one place: nickname and verification code, appearance (automatic/light/dark), language, notification previews (iOS), Bluetooth and internet (mesh bridge, Tor, live voice, relays and location notes on iOS; background service, Tor, live voice and proof of work on Android), LoRa radio, audio key/VOX/storage, people verification, the original about/legend sheet for remaining advanced options, and the panic erase.

Settings bind to the same stores as the original Bitchat sheet, so values set in either place stay in sync. Audio settings are also reachable from the sliders button in the Audio pane.

The ROMA inbox aggregates the existing Bitchat conversations and the most recently used Meshtastic radio archive. Bitchat and Meshtastic remain distinct network identities. New network adapters must supply an explicit source label before their conversations can be aggregated. Do not infer network, identity verification or Roma membership from a nickname.

The shell uses system typography, generous touch targets, rounded search and filter controls, muted surfaces and the logo-derived orange palette. Light appearance is the default, with a persistent dark option, with Portuguese and English text. The iOS ROMA presentation uses flat surfaces and private-text bubbles, retaining rich-text interactions and delivery details. See the [visual identity specification](visual-identity.md) for shared colors and usage rules.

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
- Search by name and preview; clear search; combine search with unread filtering.
- Open a nearby contact, send and receive individual text, close the conversation and return to the inbox.
- Verify an incoming notification can open the intended conversation.
- Switch between Conversas, Canais, Rádio, Áudio and Ajustes, open a conversation from each place that offers one and return. Verify microphone/playback stop when leaving the Áudio tab.
- In Ajustes, change appearance, language, nickname, Tor and the audio key; confirm the original Bitchat sheet shows the same values.
- Compare icons on both phones: they should be the same glyphs.
- Open native Bitchat channels/settings and confirm their functions remain reachable.
- Check Portuguese/English, light/dark, larger text, keyboard and safe-area layout.
- Verify Meshtastic only unlocks sending after configuration completes and distinguishes Bluetooth writes from routing acknowledgements.
- Repeat foreground Android–iPhone BLE messaging without internet after installing the UI.

Record actual results separately from successful compilation. Keep real contact names, messages, location data, device identifiers and screenshots containing them out of public artifacts; use an empty simulator or synthetic fixtures for visual review.

The Meshtastic radio section is now implemented; its separate validation status and foreground limitations are recorded in [Meshtastic integration](meshtastic.md). Earlier inbox/theme validation is not evidence of physical LoRa acceptance.
