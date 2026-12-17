// SPDX-License-Identifier: GPL-3.0-or-later
import BitFoundation
import Combine
import SwiftUI

/// WhatsApp-style sections. Network labels stay on rows; tabs group tasks, not identities.
enum RomaTab: String, CaseIterable {
    case chats, channels, radio, audio, settings
    var title: String { romaText("roma_tab_\(rawValue)") }
    var icon: RomaIcon {
        switch self { case .chats: return .chats; case .channels: return .channels; case .radio: return .radio; case .audio: return .audio; case .settings: return .settings }
    }
    var selectedIcon: RomaIcon {
        switch self { case .chats: return .chats_selected; case .channels: return .channels_selected; case .radio: return .radio_selected; case .audio: return .audio_selected; case .settings: return .settings_selected }
    }
}

private enum RomaInboxFilter: Hashable { case all, unread, bluetooth, lora }

private enum RomaInboxEntry: Identifiable {
    case bitchat(RomaInboxRow), radio(RadioThread)
    var id: String { switch self { case .bitchat(let row): return "b:" + row.id; case .radio(let thread): return "m:" + thread.id } }
    var date: Date { switch self { case .bitchat(let row): return row.date; case .radio(let thread): return thread.last.date } }
}

private struct RomaInboxRow: Identifiable {
    let id: String
    let peerID: PeerID
    let name: String
    let preview: String
    let date: Date
    let unread: Bool
    let online: Bool
}

/// Read-only projection of the existing store: no second history or transport session.
@MainActor
private final class RomaInboxModel: ObservableObject {
    @Published private(set) var rows: [RomaInboxRow] = []
    private let runtime: AppRuntime
    private var subscriptions = Set<AnyCancellable>()

    init(runtime: AppRuntime) {
        self.runtime = runtime
        runtime.conversations.changes.receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.refresh() }.store(in: &subscriptions)
        runtime.peerListModel.$meshRows.receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.refresh() }.store(in: &subscriptions)
        runtime.peerListModel.$groupRows.receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.refresh() }.store(in: &subscriptions)
        refresh()
    }

    private func refresh() {
        let model = runtime.chatViewModel
        var byIdentity: [String: RomaInboxRow] = [:]
        for (id, conversation) in runtime.conversations.conversationsByID {
            guard case .direct(let handle) = id, let last = conversation.messages.last else { continue }
            let peer = handle.routingPeerID
            guard !model.isPeerBlocked(peer) else { continue }
            let identity = model.getFingerprint(for: peer) ?? peer.id
            let roster = runtime.peerListModel.meshRows.first { row in
                row.peerID == peer || model.getFingerprint(for: row.peerID) == identity
            }
            let name: String
            if peer.isGroup {
                name = runtime.peerListModel.groupRows.first { $0.peerID == peer }?.name ?? romaText("roma_group")
            } else if peer.isGeoDM {
                name = model.geohashDisplayName(for: peer)
            } else {
                name = roster?.displayName ?? model.resolveNickname(for: peer)
            }
            let preview = last.content.contains("file://") ? romaText("roma_attachment") :
                String(last.content.replacingOccurrences(of: "\n", with: " ").prefix(160))
            let unread = model.hasUnreadMessages(for: peer) || (byIdentity[identity]?.unread ?? false)
            if let existing = byIdentity[identity], existing.date > last.timestamp {
                byIdentity[identity] = RomaInboxRow(id: identity, peerID: existing.peerID, name: existing.name,
                    preview: existing.preview, date: existing.date, unread: unread, online: existing.online)
            } else {
                byIdentity[identity] = RomaInboxRow(id: identity, peerID: peer, name: name, preview: preview,
                    date: last.timestamp, unread: unread, online: roster?.isConnected == true || roster?.isReachable == true)
            }
        }
        rows = byIdentity.values.sorted { $0.date == $1.date ? $0.id < $1.id : $0.date > $1.date }
    }
}

@MainActor
struct RomaRootView<Content: View>: View {
    @StateObject private var radio = MeshtasticSession()
    @StateObject private var audio = AudioSession()
    @StateObject private var inbox: RomaInboxModel
    @EnvironmentObject private var peers: PeerListModel
    @EnvironmentObject private var conversation: PrivateConversationModel
    @EnvironmentObject private var appChrome: AppChromeModel
    @EnvironmentObject private var locationChannels: LocationChannelsModel
    @Environment(\.colorScheme) private var colorScheme
    @AppStorage("romaDarkAppearance") private var darkAppearance = false
    @AppStorage("romaAppearanceMode") private var appearanceMode = ""
    @State private var tab = RomaTab.chats
    @State private var workspace = false
    @State private var returnToInbox = false
    @State private var query = ""
    @State private var filter = RomaInboxFilter.all
    @State private var showPeople = false
    @State private var pendingPeer: PeerID?
    private let content: Content

    init(runtime: AppRuntime, @ViewBuilder content: () -> Content) {
        _inbox = StateObject(wrappedValue: RomaInboxModel(runtime: runtime))
        self.content = content()
    }

    private var accent: Color { RomaPalette.accent(colorScheme) }
    private var background: Color { RomaPalette.background(colorScheme) }
    private var surface: Color { RomaPalette.surface(colorScheme) }
    private var muted: Color { RomaPalette.muted(colorScheme) }
    private var nearby: [MeshPeerRow] { peers.meshRows.filter { !$0.isMe && !$0.isBlocked && ($0.isConnected || $0.isReachable) } }
    private var preferredScheme: ColorScheme? {
        switch appearanceMode {
        case "system": return nil
        case "dark": return .dark
        case "light": return .light
        default: return darkAppearance ? .dark : .light
        }
    }
    private var unreadChats: Int { inbox.rows.filter(\.unread).count + radio.threads.filter(\.unread).count }
    private var entries: [RomaInboxEntry] {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        func matches(_ name: String, _ preview: String) -> Bool {
            text.isEmpty || name.localizedCaseInsensitiveContains(text) || preview.localizedCaseInsensitiveContains(text)
        }
        var result: [RomaInboxEntry] = []
        if filter != .lora {
            result += inbox.rows.filter { (filter != .unread || $0.unread) && matches($0.name, $0.preview) }.map(RomaInboxEntry.bitchat)
        }
        if filter != .bluetooth {
            result += radio.threads.filter { (filter != .unread || $0.unread) && matches($0.name, $0.last.text) }.map(RomaInboxEntry.radio)
        }
        return result.sorted { $0.date == $1.date ? $0.id < $1.id : $0.date > $1.date }
    }

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            #if os(macOS)
            // Desktop: a WhatsApp Desktop-style rail stays visible, also while a conversation is open.
            HStack(spacing: 0) {
                sideRail
                Rectangle().fill(RomaPalette.divider(colorScheme)).frame(width: 1)
                VStack(spacing: 0) { mainArea }
            }
            #else
            VStack(spacing: 0) {
                mainArea
                if !workspace { tabBar }
            }
            #endif
            if !workspace && tab == .chats {
                Button { showPeople = true } label: {
                    RomaGlyph(.new_chat, size: 26).foregroundStyle(RomaPalette.onAccent(colorScheme))
                        .frame(width: 58, height: 58)
                        .background(accent, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .shadow(color: accent.opacity(0.3), radius: 10, y: 4)
                }
                .accessibilityLabel(romaText("roma_new_conversation"))
                .padding(.trailing, 18).padding(.bottom, Self.fabBottom)
            }
        }
        .background(background.ignoresSafeArea()).tint(accent)
        #if os(macOS)
        .frame(minWidth: 760, minHeight: 560)
        #endif
        .preferredColorScheme(preferredScheme)
        .onChange(of: conversation.selectedPeerID) { peer in
            if peer != nil { workspace = true }
            else if returnToInbox { workspace = false; returnToInbox = false }
        }
        .sheet(isPresented: $showPeople, onDismiss: {
            if let peer = pendingPeer { pendingPeer = nil; presentConversation(peer) }
        }) { peopleSheet.romaSheetFrame() }
    }

    private static var fabBottom: CGFloat {
        #if os(macOS)
        return 24
        #else
        return 92
        #endif
    }

    @ViewBuilder private var mainArea: some View {
        if workspace {
            workspaceHeader
            content.frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            Group {
                switch tab {
                case .chats: chatsView
                case .channels: channelsView
                case .radio: radioView
                case .audio: audioView
                case .settings:
                    RomaSettingsView(radio: radio, audio: audio) { tab = .radio }
                }
            }.frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func select(_ destination: RomaTab) {
        if tab == destination, destination == .chats { query = ""; filter = .all }
        tab = destination; workspace = false; returnToInbox = false
    }

    // MARK: Chrome

    private var workspaceHeader: some View {
        HStack(spacing: 4) {
            Button { workspace = false; returnToInbox = false } label: {
                HStack(spacing: 2) { RomaGlyph(.back, size: 20); Text(tab.title) }.frame(minHeight: 44)
            }
            Spacer()
            Text(verbatim: "Bluetooth").font(.subheadline.weight(.semibold)).foregroundStyle(muted)
        }
        .padding(.horizontal, 12).background(surface)
    }

    private var tabBar: some View {
        HStack(spacing: 0) {
            ForEach(RomaTab.allCases, id: \.self) { destination in
                let on = tab == destination
                Button { select(destination) } label: {
                    VStack(spacing: 4) {
                        RomaGlyph(on ? destination.selectedIcon : destination.icon, size: 24)
                            .frame(width: 60, height: 32)
                            .background(on ? RomaPalette.outgoing(colorScheme) : .clear, in: Capsule())
                            .overlay(alignment: .topTrailing) {
                                if destination == .chats && unreadChats > 0 {
                                    Text(unreadChats > 99 ? "99+" : "\(unreadChats)").font(.caption2.weight(.bold))
                                        .foregroundStyle(RomaPalette.onAccent(colorScheme))
                                        .padding(.horizontal, 5).frame(minWidth: 18, minHeight: 18)
                                        .background(accent, in: Capsule()).offset(x: -6, y: -3)
                                }
                            }
                        Text(destination.title).font(.caption.weight(on ? .bold : .medium))
                            .lineLimit(1).minimumScaleFactor(0.8)
                    }
                    .foregroundStyle(on ? accent : muted)
                    .frame(maxWidth: .infinity).padding(.top, 8).padding(.bottom, 4).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(destination == .chats && unreadChats > 0 ? "\(destination.title), \(unreadChats) \(romaText("roma_unread"))" : destination.title)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .background(surface.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) { Rectangle().fill(RomaPalette.divider(colorScheme)).frame(height: 1) }
    }

    #if os(macOS)
    /// Same sections, glyphs and badge as the phone tab bar; Ajustes sits apart at the bottom, as on WhatsApp Desktop.
    private var sideRail: some View {
        VStack(spacing: 6) {
            ForEach(RomaTab.allCases.filter { $0 != .settings }, id: \.self) { railButton($0) }
            Spacer()
            railButton(.settings)
        }
        .padding(.vertical, 12).frame(width: 84)
        .background(surface.ignoresSafeArea())
    }

    private func railButton(_ destination: RomaTab) -> some View {
        let on = tab == destination
        let shortcut = Character("\((RomaTab.allCases.firstIndex(of: destination) ?? 0) + 1)")
        return Button { select(destination) } label: {
            VStack(spacing: 4) {
                RomaGlyph(on ? destination.selectedIcon : destination.icon, size: 24)
                    .frame(width: 56, height: 32)
                    .background(on ? RomaPalette.outgoing(colorScheme) : .clear, in: Capsule())
                    .overlay(alignment: .topTrailing) {
                        if destination == .chats && unreadChats > 0 {
                            Text(unreadChats > 99 ? "99+" : "\(unreadChats)").font(.caption2.weight(.bold))
                                .foregroundStyle(RomaPalette.onAccent(colorScheme))
                                .padding(.horizontal, 5).frame(minWidth: 18, minHeight: 18)
                                .background(accent, in: Capsule()).offset(x: 4, y: -4)
                        }
                    }
                Text(destination.title).font(.caption2.weight(on ? .bold : .medium)).lineLimit(1).minimumScaleFactor(0.8)
            }
            .foregroundStyle(on ? accent : muted)
            .frame(width: 76).padding(.vertical, 6).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .keyboardShortcut(KeyEquivalent(shortcut), modifiers: .command)
        .help(destination.title)
        .accessibilityLabel(destination == .chats && unreadChats > 0 ? "\(destination.title), \(unreadChats) \(romaText("roma_unread"))" : destination.title)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
    #endif

    // MARK: Conversas

    private var chatsView: some View {
        VStack(spacing: 0) {
            HStack {
                Text(romaText("roma_tab_chats")).font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
                Spacer()
            }.padding(.horizontal, 20).padding(.top, 16).padding(.bottom, 8)
            HStack(spacing: 10) {
                RomaGlyph(.search, size: 20).foregroundStyle(muted)
                TextField(romaText("roma_search"), text: $query).textFieldStyle(.plain)
                if !query.isEmpty {
                    Button { query = "" } label: { RomaGlyph(.clear, size: 20).foregroundStyle(muted) }
                        .accessibilityLabel(romaText("roma_clear_search"))
                }
            }
            .padding(.horizontal, 14).frame(minHeight: 44)
            .background(RomaPalette.surfaceVariant(colorScheme), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .padding(.horizontal, 16)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    RomaChip(title: romaText("roma_all"), selected: filter == .all) { filter = .all }
                    RomaChip(title: romaText("roma_unread"), selected: filter == .unread, badge: unreadChats) { filter = .unread }
                    RomaChip(title: romaText("roma_filter_bluetooth"), selected: filter == .bluetooth) { filter = .bluetooth }
                    RomaChip(title: romaText("roma_filter_lora"), selected: filter == .lora) { filter = .lora }
                }.padding(.horizontal, 16).padding(.vertical, 10)
            }
            ScrollView {
                LazyVStack(spacing: 0) {
                    if filter != .lora {
                        Button { showPeople = true } label: {
                            HStack(spacing: 14) {
                                RomaGlyph(.bluetooth, size: 22).foregroundStyle(accent)
                                    .frame(width: 50, height: 50).background(RomaPalette.outgoing(colorScheme), in: Circle())
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(romaText("roma_nearby_people")).font(.body.weight(.semibold))
                                    Text(String(format: romaText("roma_nearby_available"), nearby.count)).font(.subheadline).foregroundStyle(muted)
                                }
                                Spacer()
                                RomaGlyph(.forward, size: 14).foregroundStyle(muted)
                            }.padding(.horizontal, 20).padding(.vertical, 10).contentShape(Rectangle())
                        }.buttonStyle(.plain)
                        RomaRowDivider(inset: 84)
                    }
                    let rows = entries
                    if rows.isEmpty { emptyInbox }
                    ForEach(rows) { entry in
                        switch entry {
                        case .bitchat(let row):
                            Button { open(row.peerID) } label: {
                                conversationRow(name: row.name, preview: row.preview, network: "Bluetooth", unread: row.unread ? 1 : 0, online: row.online, date: row.date, radio: false)
                            }.buttonStyle(.plain)
                        case .radio(let thread):
                            Button { openRadioThread(thread.id) } label: {
                                conversationRow(name: thread.name, preview: thread.last.text, network: "LoRa", unread: thread.unread ? 1 : 0, online: false, date: thread.last.date, radio: true)
                            }.buttonStyle(.plain)
                        }
                    }
                }.padding(.bottom, 96)
            }
        }
    }

    private var emptyInbox: some View {
        let searching = !query.isEmpty || filter != .all
        return VStack(spacing: 12) {
            RomaGlyph(.chats, size: 44).foregroundStyle(accent)
            Text(romaText(searching ? "roma_no_results" : "roma_no_chats")).font(.headline)
            Text(romaText(searching ? "roma_try_search" : "roma_start_nearby")).foregroundStyle(muted).multilineTextAlignment(.center)
            if !searching { Button(romaText("roma_new_conversation")) { showPeople = true }.font(.body.weight(.semibold)) }
        }.padding(32).frame(maxWidth: .infinity)
    }

    private func conversationRow(name: String, preview: String, network: String, unread: Int, online: Bool, date: Date?, radio: Bool) -> some View {
        HStack(spacing: 14) {
            RomaAvatar(name: name, online: online, muted: radio)
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline) {
                    Text(name).font(.body.weight(unread > 0 ? .bold : .semibold)).lineLimit(1)
                    Spacer(minLength: 8)
                    if let date { Text(Self.relative(date)).font(.caption).foregroundStyle(unread > 0 ? accent : muted) }
                }
                HStack(spacing: 6) {
                    RomaNetworkTag(title: network)
                    Text(preview).font(.subheadline).foregroundStyle(muted).lineLimit(1)
                    Spacer(minLength: 4)
                    if unread > 0 {
                        Circle().fill(accent).frame(width: 12, height: 12).accessibilityLabel(romaText("roma_unread"))
                    }
                }
            }
        }
        .padding(.horizontal, 20).padding(.vertical, 10).contentShape(Rectangle())
        .overlay(alignment: .bottom) { RomaRowDivider(inset: 84) }
        .accessibilityElement(children: .combine)
    }

    private static func relative(_ date: Date) -> String {
        let calendar = Calendar.current
        if calendar.isDateInToday(date) { return date.formatted(date: .omitted, time: .shortened) }
        if calendar.isDateInYesterday(date) { return romaText("roma_yesterday") }
        return date.formatted(.dateTime.day().month(.twoDigits))
    }

    // MARK: Canais

    private var channelsView: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                RomaLargeTitle(title: romaText("roma_tab_channels"))
                Text(romaText("roma_channels_hint")).font(.subheadline).foregroundStyle(muted).padding(.horizontal, 20)
                RomaSectionHeader(title: romaText("roma_channels_bluetooth"))
                RomaCard {
                    RomaRow(icon: .channels, title: "#mesh", subtitle: romaText("roma_channel_mesh_subtitle"), chevron: true, action: {
                        locationChannels.select(.mesh); returnToInbox = false; workspace = true
                    })
                    RomaRowDivider()
                    RomaRow(icon: .location, title: romaText("roma_channel_location"), subtitle: romaText("roma_channel_location_subtitle"), chevron: true, action: {
                        returnToInbox = false; workspace = true; appChrome.isLocationChannelsSheetPresented = true
                    })
                }
                RomaSectionHeader(title: romaText("roma_channels_lora"))
                RomaCard {
                    if radio.ready && !radio.channels.isEmpty {
                        let ids = radio.channels.keys.sorted()
                        ForEach(ids, id: \.self) { id in
                            RomaRow(icon: .lora, title: radio.channels[id] ?? "\(id)", subtitle: String(format: romaText("roma_channel_lora_index"), Int(id)), chevron: true, action: {
                                openRadioThread("c:\(id)")
                            })
                            if id != ids.last { RomaRowDivider() }
                        }
                    } else {
                        RomaRow(icon: .lora, title: romaText("roma_settings_radio_open"), subtitle: romaText("roma_channels_lora_empty"), chevron: true, action: {
                            tab = .radio
                        })
                    }
                }
            }.padding(.bottom, 24)
        }
    }

    // MARK: Rádio (LoRa) e Áudio

    private var radioView: some View {
        VStack(spacing: 0) {
            RomaLargeTitle(title: romaText("roma_tab_radio"))
            MeshtasticPane(radio: radio)
        }
    }

    private var audioView: some View {
        VStack(spacing: 0) {
            RomaLargeTitle(title: romaText("roma_tab_audio"))
            AudioPane(audio: audio)
        }
    }

    // MARK: Pessoas por perto

    private var peopleSheet: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    Text(romaText("roma_nearby_hint")).foregroundStyle(muted).padding(20)
                    if nearby.isEmpty { Text(romaText("roma_no_peers")).foregroundStyle(muted).padding(.horizontal, 20) }
                    ForEach(nearby) { peer in
                        Button { open(peer.peerID) } label: {
                            conversationRow(name: peer.displayName, preview: romaText("roma_available"), network: "Bluetooth",
                                            unread: peer.hasUnread ? 1 : 0, online: true, date: nil, radio: false)
                        }.buttonStyle(.plain)
                    }
                }
            }
            .background(background).navigationTitle(romaText("roma_new_conversation"))
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(romaText("roma_done")) { showPeople = false } } }
        }.tint(accent)
    }

    private func open(_ peer: PeerID) {
        if showPeople { pendingPeer = peer; showPeople = false }
        else { presentConversation(peer) }
    }

    private func presentConversation(_ peer: PeerID) {
        workspace = true
        returnToInbox = true
        conversation.openConversation(for: peer)
    }

    private func openRadioThread(_ id: String) {
        radio.requestedThread = id
        tab = .radio
    }
}
