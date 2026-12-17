// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI

func romaText(_ key: String) -> String {
    NSLocalizedString(key, tableName: "Roma", bundle: .main, comment: "")
}

/// Shared Phosphor glyphs; Android ships the same names as `R.drawable.roma_ic_*`.
enum RomaIcon: String {
    case chats, chats_selected, channels, channels_selected, radio, radio_selected, audio_selected, settings, settings_selected
    case new_chat, search, close, clear, back, forward, bluetooth, lora, audio, lock, lock_open, microphone, stop, send
    case image, gallery, moon, sun, language, bell, verified, blocked, info, trash, qr, scan, key, sliders, location
    case people, user, copy, refresh, eye, eye_off, download, globe, warning, edit, plugs, check, checks
}

struct RomaGlyph: View {
    let icon: RomaIcon
    var size: CGFloat = 22
    init(_ icon: RomaIcon, size: CGFloat = 22) { self.icon = icon; self.size = size }
    var body: some View {
        Image("roma_\(icon.rawValue)").renderingMode(.template).resizable().scaledToFit()
            .frame(width: size, height: size).accessibilityHidden(true)
    }
}

struct RomaLargeTitle: View {
    let title: String
    var body: some View {
        Text(title).font(.largeTitle.bold()).frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 20).padding(.top, 16).padding(.bottom, 8)
            .accessibilityAddTraits(.isHeader)
    }
}

struct RomaSectionHeader: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    var danger = false
    var body: some View {
        Text(title.uppercased()).font(.footnote.weight(.semibold))
            .foregroundStyle(danger ? RomaPalette.accent(scheme) : RomaPalette.muted(scheme))
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 20).padding(.top, 20).padding(.bottom, 6)
            .accessibilityAddTraits(.isHeader)
    }
}

struct RomaCard<Content: View>: View {
    @Environment(\.colorScheme) private var scheme
    @ViewBuilder let content: Content
    var body: some View {
        VStack(spacing: 0) { content }
            .background(RomaPalette.surface(scheme), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .padding(.horizontal, 16)
    }
}

/// Icon tile shown at the start of settings and channel rows.
struct RomaIconTile: View {
    @Environment(\.colorScheme) private var scheme
    let icon: RomaIcon
    var emphasized = true
    var body: some View {
        RomaGlyph(icon, size: 20)
            .foregroundStyle(emphasized ? RomaPalette.accent(scheme) : RomaPalette.muted(scheme))
            .frame(width: 36, height: 36)
            .background(emphasized ? RomaPalette.outgoing(scheme) : RomaPalette.surfaceVariant(scheme),
                        in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

struct RomaRow: View {
    @Environment(\.colorScheme) private var scheme
    var icon: RomaIcon?
    let title: String
    var subtitle: String?
    var value: String?
    var destructive = false
    var chevron = false
    var action: (() -> Void)?

    var body: some View {
        if let action { Button(action: action) { label }.buttonStyle(.plain) } else { label }
    }

    private var label: some View {
        HStack(spacing: 14) {
            if let icon { RomaIconTile(icon: icon) }
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.body.weight(destructive ? .semibold : .regular))
                    .foregroundStyle(destructive ? RomaPalette.accent(scheme) : RomaPalette.text(scheme))
                if let subtitle { Text(subtitle).font(.footnote).foregroundStyle(RomaPalette.muted(scheme)).fixedSize(horizontal: false, vertical: true) }
            }
            Spacer(minLength: 8)
            if let value { Text(value).font(.subheadline).foregroundStyle(RomaPalette.muted(scheme)).lineLimit(1) }
            if chevron { RomaGlyph(.forward, size: 14).foregroundStyle(RomaPalette.muted(scheme)) }
        }
        .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 56).contentShape(Rectangle())
    }
}

struct RomaToggleRow: View {
    @Environment(\.colorScheme) private var scheme
    var icon: RomaIcon?
    let title: String
    var subtitle: String?
    @Binding var isOn: Bool
    var body: some View {
        Toggle(isOn: $isOn) {
            HStack(spacing: 14) {
                if let icon { RomaIconTile(icon: icon) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).foregroundStyle(RomaPalette.text(scheme))
                    if let subtitle { Text(subtitle).font(.footnote).foregroundStyle(RomaPalette.muted(scheme)).fixedSize(horizontal: false, vertical: true) }
                }
            }
        }
        .tint(RomaPalette.accent(scheme))
        .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 56)
    }
}

struct RomaRowDivider: View {
    @Environment(\.colorScheme) private var scheme
    var inset: CGFloat = 66
    var body: some View { Rectangle().fill(RomaPalette.divider(scheme)).frame(height: 1).padding(.leading, inset) }
}

struct RomaChip: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    let selected: Bool
    var badge: Int = 0
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Text(title)
                if badge > 0 { Text("\(badge)").font(.caption2.weight(.bold)) }
            }
            .font(.subheadline.weight(selected ? .semibold : .regular))
            .foregroundStyle(selected ? RomaPalette.accent(scheme) : RomaPalette.text(scheme))
            .padding(.horizontal, 14).frame(minHeight: 36)
            .background(selected ? RomaPalette.outgoing(scheme) : RomaPalette.surfaceVariant(scheme), in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// Two or three equal segments, drawn the same way on Android.
struct RomaSegmented<Value: Hashable>: View {
    @Environment(\.colorScheme) private var scheme
    let options: [(Value, String)]
    @Binding var selection: Value
    var disabled = false
    var body: some View {
        HStack(spacing: 4) {
            ForEach(options.indices, id: \.self) { index in
                let option = options[index]
                let on = option.0 == selection
                Button { selection = option.0 } label: {
                    Text(option.1).font(.subheadline.weight(on ? .semibold : .regular))
                        .foregroundStyle(on ? RomaPalette.text(scheme) : RomaPalette.muted(scheme))
                        .frame(maxWidth: .infinity, minHeight: 36)
                        .background(on ? RomaPalette.surface(scheme) : .clear, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .shadow(color: on ? .black.opacity(0.08) : .clear, radius: 1, y: 1)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(3)
        .background(RomaPalette.surfaceVariant(scheme), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .padding(.horizontal, 16)
        .disabled(disabled)
        .opacity(disabled ? 0.6 : 1)
    }
}

struct RomaAvatar: View {
    @Environment(\.colorScheme) private var scheme
    let name: String
    var size: CGFloat = 50
    var online = false
    var muted = false
    var body: some View {
        Text(String(name.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased())
            .font(.system(size: size * 0.38, weight: .bold))
            .foregroundStyle(muted ? RomaPalette.text(scheme) : RomaPalette.accent(scheme))
            .frame(width: size, height: size)
            .background(muted ? RomaPalette.surfaceVariant(scheme) : RomaPalette.outgoing(scheme), in: Circle())
            .overlay(alignment: .bottomTrailing) {
                if online {
                    Circle().fill(RomaPalette.status(scheme)).frame(width: size * 0.24, height: size * 0.24)
                        .overlay(Circle().stroke(RomaPalette.background(scheme), lineWidth: 2))
                }
            }
            .accessibilityHidden(true)
    }
}

/// Small network label: the network, never an identity claim.
struct RomaNetworkTag: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    var body: some View {
        Text(title).font(.caption2.weight(.semibold)).foregroundStyle(RomaPalette.accent(scheme))
            .padding(.horizontal, 6).padding(.vertical, 1)
            .background(RomaPalette.outgoing(scheme), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
    }
}

struct RomaPrimaryButtonStyle: ButtonStyle {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.body.weight(.semibold))
            .foregroundStyle(RomaPalette.onAccent(scheme))
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(RomaPalette.accent(scheme).opacity(enabled ? (configuration.isPressed ? 0.85 : 1) : 0.4),
                        in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

struct RomaSecondaryButtonStyle: ButtonStyle {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.body.weight(.semibold))
            .foregroundStyle(RomaPalette.accent(scheme))
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(RomaPalette.outgoing(scheme).opacity(configuration.isPressed ? 0.8 : 1), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .opacity(enabled ? 1 : 0.5)
    }
}

extension View {
    func romaHiddenNavigationBar() -> some View {
        #if os(iOS)
        return toolbar(.hidden, for: .navigationBar)
        #else
        return self
        #endif
    }

    /// macOS sheets size to their content; give scrolling sheets a usable desktop size.
    func romaSheetFrame(minHeight: CGFloat = 560) -> some View {
        #if os(macOS)
        return frame(minWidth: 460, idealWidth: 540, minHeight: minHeight, idealHeight: 680)
        #else
        return self
        #endif
    }
}
