# Roma visual identity

The orange Roma symbol on a warm light field is the brand reference. The existing website defines the brand orange as **#F14D25**, paper as **#F4F2EB**, and ink as **#20231F**. The [reference logo](../design/roma-logo.webp) is included for visual comparison. Native controls use related accessible tones rather than sampling antialiased image pixels.

[design/palette.json](../design/palette.json) is the source of truth for both native platforms. Source preparation applies it to Android's Material color scheme and generates the SwiftUI `RomaPalette`. Changes to these values must update this table and pass the contrast checks.

| Role | Light — default | Dark — optional |
| --- | --- | --- |
| Brand orange, decorative marks | #F14D25 | #F14D25 |
| Actions, selection, small accent text | #B53112 | #FF987A |
| Background | #F4F2EB | #191E1A |
| Surface / incoming text bubble | #FFFAF1 | #242B25 |
| Search and secondary surfaces | #EBE9E0 | #303830 |
| Primary text | #20231F | #F4F2EB |
| Secondary text | #60655C | #BAC2B4 |
| Dividers | #D8D9CD | #465043 |
| Outgoing text bubble | #FBE2D5 | #533024 |
| Positive status | #3C674F | #A9D5B7 |
| Text and icons on filled actions | #FFFFFF | #3A1206 |
| Encrypted / positive badge background | #E2EEE6 | #24382C |

## Interface icons

Both apps draw the same glyphs from one source: [design/icons](../design/icons), a selection of [Phosphor](https://phosphoricons.com) icons (MIT, licence kept beside them). `scripts/icons.py` generates Android VectorDrawables (`R.drawable.roma_ic_<name>`) and iOS template image sets (`roma_<name>`) with the same names; `tests/test_icons.py` fails if the outputs drift or if Roma code uses SF Symbols or Material icons. Tabs use the regular weight and switch to the filled weight when selected. To add an icon, copy its SVG into `design/icons/svg/`, list it in `icons.json` and run `python3 scripts/icons.py`.

Upstream Bitchat screens opened from Roma keep their own icons.

## Icons, launch and app-switcher cover

The app icon uses the Roma symbol and brand orange on the paper background. Debug and release iOS builds select the same branded icon. Android provides legacy, adaptive and monochrome/themed versions; the symbol stays within the adaptive icon safe area.

The iOS launch screen and opaque app-switcher privacy cover display the Roma symbol. The cover keeps the original synchronous lifecycle behavior so conversations stay hidden in snapshots. Android's system launch screen uses the same symbol and palette background. Light/dark launch surfaces are generated from the palette, alongside the existing native theme colors. No extra splash delay is introduced.

Check the home-screen icon, cold launch and app switching on both platforms after updating. Verify the app-switcher cover still hides an open conversation. Development build numbers are advanced with this asset update so installed packages can refresh their cached presentation.

## Application rules

- Start in light appearance. The header's moon/sun control selects dark/light and persists the preference. Android also retains its native appearance settings, including the explicit system-following option.
- Use flat warm surfaces and system typography. Avoid terminal transcript styling and glass gradients in the default private conversation presentation.
- Display outgoing private text on the right and incoming text on the left, with rounded bubbles. Show timestamp, delivery information and verification separately from message content.
- Preserve native link interactions, message actions, failure explanations, attachments and accessibility labels. Color alone must not imply verified identity or successful delivery.
- Use the brighter brand orange for decorative identity. It is not suitable for small white text. The action variants provide at least 4.5:1 contrast against the documented backgrounds, surfaces and outgoing bubbles, checked by `tests/test_palette.py`.
- Existing deterministic sender colors, special network indicators and media-specific rendering remain semantic exceptions; they do not replace the brand palette for app chrome. The native Bitchat terminal appearance remains available through its settings.

SSTV and Rattlegram belong to a later in-app audio/radio workstream, tracked in [#12](https://github.com/lucsantana/Roma/issues/12) and [#13](https://github.com/lucsantana/Roma/issues/13). This appearance change does not enable those transports.
