// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI

/// Every setting in one place: profile, appearance, Bitchat connectivity, radio, audio, privacy and erase.
/// Controls bind to the same upstream stores the original Bitchat sheet uses, so behaviour is unchanged.
struct RomaSettingsView: View {
    @ObservedObject var radio: MeshtasticSession
    @ObservedObject var audio: AudioSession
    let openRadio: () -> Void
    @EnvironmentObject private var appChrome: AppChromeModel
    @EnvironmentObject private var locationChannels: LocationChannelsModel
    @Environment(\.colorScheme) private var scheme
    @AppStorage("romaDarkAppearance") private var darkAppearance = false
    @AppStorage("romaAppearanceMode") private var appearanceMode = ""
    @AppStorage(AppLanguageSettings.overrideKey) private var languageOverride = ""
    @State private var hidePreviews = NotificationPrivacySettings.hideMessagePreviews
    @State private var languageChanged = false
    @State private var editingNickname = false
    @State private var nicknameDraft = ""
    @State private var showVerification = false
    @State private var showAbout = false
    @State private var confirmPanic = false

    private var appearance: Binding<String> {
        Binding(get: { appearanceMode.isEmpty ? (darkAppearance ? "dark" : "light") : appearanceMode },
                set: { appearanceMode = $0; darkAppearance = $0 == "dark" })
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 0) {
                    RomaLargeTitle(title: romaText("roma_tab_settings"))
                    profile
                    RomaSectionHeader(title: romaText("roma_settings_general"))
                    RomaCard {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack(spacing: 14) {
                                RomaIconTile(icon: .moon)
                                Text(romaText("roma_settings_appearance"))
                            }
                            RomaSegmented(options: [("system", romaText("roma_settings_system")), ("light", romaText("roma_settings_light")), ("dark", romaText("roma_settings_darkmode"))],
                                          selection: appearance).padding(.horizontal, -16)
                        }.padding(16)
                        RomaRowDivider()
                        Menu {
                            Button { setLanguage(nil) } label: { Text(romaText("roma_settings_language_system")) }
                            Divider()
                            ForEach(AppLanguageSettings.availableLanguages, id: \.self) { code in
                                Button { setLanguage(code) } label: { Text(AppLanguageSettings.endonym(for: code)) }
                            }
                        } label: {
                            RomaRow(icon: .language, title: romaText("roma_settings_language"),
                                    subtitle: languageChanged ? romaText("roma_settings_language_restart") : nil,
                                    value: languageOverride.isEmpty ? romaText("roma_settings_language_system") : AppLanguageSettings.endonym(for: languageOverride))
                        }.buttonStyle(.plain)
                        RomaRowDivider()
                        RomaToggleRow(icon: .bell, title: romaText("roma_settings_hide_previews"), subtitle: romaText("roma_settings_hide_previews_hint"),
                                      isOn: Binding(get: { hidePreviews }, set: { hidePreviews = $0; NotificationPrivacySettings.hideMessagePreviews = $0 }))
                    }
                    RomaSectionHeader(title: romaText("roma_settings_networks"))
                    RomaCard {
                        NavigationLink { RomaNetworkSettingsView() } label: {
                            RomaRow(icon: .bluetooth, title: romaText("roma_settings_bluetooth_internet"), subtitle: romaText("roma_settings_bluetooth_internet_hint"), chevron: true)
                        }.buttonStyle(.plain)
                        RomaRowDivider()
                        RomaRow(icon: .lora, title: romaText("roma_settings_radio"),
                                subtitle: radio.ready ? radio.radioName : romaText("roma_settings_radio_disconnected"), chevron: true, action: openRadio)
                        RomaRowDivider()
                        NavigationLink { RomaAudioSettingsView(audio: audio) } label: {
                            RomaRow(icon: .audio, title: romaText("roma_settings_audio"), subtitle: romaText("roma_settings_audio_hint"), chevron: true)
                        }.buttonStyle(.plain)
                    }
                    RomaSectionHeader(title: romaText("roma_settings_privacy"))
                    RomaCard {
                        RomaRow(icon: .verified, title: romaText("roma_settings_verify"), chevron: true, action: { showVerification = true })
                        RomaRowDivider()
                        RomaRow(icon: .info, title: romaText("roma_settings_about"), chevron: true, action: { showAbout = true })
                    }
                    RomaSectionHeader(title: romaText("roma_settings_danger"), danger: true)
                    RomaCard {
                        RomaRow(icon: .trash, title: romaText("roma_settings_panic"), destructive: true, action: { confirmPanic = true })
                    }
                    Text(romaText("roma_settings_panic_hint")).font(.footnote).foregroundStyle(RomaPalette.muted(scheme))
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 20).padding(.top, 8)
                }.padding(.bottom, 32)
            }
            .background(RomaPalette.background(scheme))
            .romaHiddenNavigationBar()
        }
        .tint(RomaPalette.accent(scheme))
        .sheet(isPresented: $showVerification) { VerificationSheetView(isPresented: $showVerification) }
        .sheet(isPresented: $showAbout) {
            AppInfoView(topologyProvider: { appChrome.meshTopologyDisplayModel() }, onPanicWipe: { appChrome.panicClearAllData() })
                .environmentObject(locationChannels)
        }
        .confirmationDialog(romaText("roma_settings_panic_confirm"), isPresented: $confirmPanic, titleVisibility: .visible) {
            Button(romaText("roma_settings_panic_action"), role: .destructive) { appChrome.panicClearAllData() }
            Button(romaText("roma_cancel"), role: .cancel) {}
        } message: { Text(romaText("roma_settings_panic_hint")) }
        .alert(romaText("roma_settings_nickname"), isPresented: $editingNickname) {
            TextField(romaText("roma_settings_nickname"), text: $nicknameDraft)
            Button(romaText("roma_cancel"), role: .cancel) {}
            Button(romaText("roma_save")) {
                appChrome.setNickname(nicknameDraft.trimmingCharacters(in: .whitespacesAndNewlines))
                appChrome.validateAndSaveNickname()
            }
        } message: { Text(romaText("roma_settings_profile_hint")) }
    }

    private var profile: some View {
        RomaCard {
            HStack(spacing: 14) {
                Button { nicknameDraft = appChrome.nickname; editingNickname = true } label: {
                    HStack(spacing: 14) {
                        Text(String(appChrome.nickname.prefix(1)).uppercased())
                            .font(.title.bold()).foregroundStyle(.white)
                            .frame(width: 60, height: 60).background(RomaPalette.brand, in: Circle())
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text(appChrome.nickname).font(.title3.weight(.semibold)).lineLimit(1)
                                RomaGlyph(.edit, size: 16).foregroundStyle(RomaPalette.muted(scheme))
                            }
                            Text(romaText("roma_settings_profile_hint")).font(.footnote).foregroundStyle(RomaPalette.muted(scheme))
                        }
                        Spacer(minLength: 4)
                    }.contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(romaText("roma_settings_nickname")): \(appChrome.nickname)")
                Button { showVerification = true } label: {
                    RomaGlyph(.qr, size: 24).foregroundStyle(RomaPalette.accent(scheme)).frame(width: 44, height: 44)
                }.accessibilityLabel(romaText("roma_settings_my_code"))
            }.padding(16)
        }
    }

    private func setLanguage(_ code: String?) {
        let previous = languageOverride
        AppLanguageSettings.setOverride(code)
        languageOverride = code ?? ""
        if previous != languageOverride { languageChanged = true }
    }
}

/// Bitchat connectivity rebuilt with Roma styling; same stores as the upstream sheet.
struct RomaNetworkSettingsView: View {
    @EnvironmentObject private var locationChannels: LocationChannelsModel
    @ObservedObject private var bridge = BridgeService.shared
    @Environment(\.colorScheme) private var scheme
    @State private var liveVoice = PTTSettings.liveVoiceEnabled
    @State private var locationNotes = LocationNotesSettings.enabled
    @State private var customRelays = NostrRelaySettings.customRelays()
    @State private var relayInput = ""
    @State private var relayError = false

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                RomaSectionHeader(title: romaText("roma_settings_connectivity"))
                RomaCard {
                    RomaToggleRow(title: romaText("roma_settings_bridge"), subtitle: romaText("roma_settings_bridge_hint"),
                                  isOn: Binding(get: { bridge.isEnabled }, set: { bridge.setEnabled($0) }))
                    RomaRowDivider(inset: 16)
                    RomaToggleRow(title: romaText("roma_settings_tor"), subtitle: romaText("roma_settings_tor_hint"),
                                  isOn: Binding(get: { locationChannels.userTorEnabled }, set: { locationChannels.setUserTorEnabled($0) }))
                    if !locationChannels.userTorEnabled {
                        Text(romaText("roma_settings_tor_off")).font(.footnote).foregroundStyle(RomaPalette.accent(scheme))
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.bottom, 12)
                    }
                    RomaRowDivider(inset: 16)
                    RomaToggleRow(title: romaText("roma_settings_live_voice"), subtitle: romaText("roma_settings_live_voice_hint"),
                                  isOn: Binding(get: { liveVoice }, set: { liveVoice = $0; PTTSettings.liveVoiceEnabled = $0 }))
                    RomaRowDivider(inset: 16)
                    RomaToggleRow(title: romaText("roma_settings_location_notes"), subtitle: romaText("roma_settings_location_notes_hint"),
                                  isOn: Binding(get: { locationNotes }, set: { value in
                                      locationNotes = value; LocationNotesSettings.enabled = value
                                      if value { locationChannels.enableLocationChannels() }
                                  }))
                }
                RomaSectionHeader(title: romaText("roma_settings_relays"))
                RomaCard {
                    Text(romaText("roma_settings_relays_hint")).font(.footnote).foregroundStyle(RomaPalette.muted(scheme))
                        .frame(maxWidth: .infinity, alignment: .leading).padding(16)
                    ForEach(NostrRelayManager.builtInRelayURLs.sorted(), id: \.self) { relay in
                        RomaRowDivider(inset: 16)
                        RomaRow(title: relay, value: romaText("roma_settings_relay_builtin"))
                    }
                    ForEach(customRelays, id: \.self) { relay in
                        RomaRowDivider(inset: 16)
                        HStack {
                            Text(relay).lineLimit(1).truncationMode(.middle)
                            Spacer()
                            Button { NostrRelaySettings.remove(relay); customRelays = NostrRelaySettings.customRelays() } label: {
                                RomaGlyph(.trash, size: 20).foregroundStyle(RomaPalette.accent(scheme)).frame(width: 44, height: 44)
                            }.accessibilityLabel(romaText("roma_settings_relay_remove"))
                        }.padding(.leading, 16).padding(.trailing, 6).frame(minHeight: 52)
                    }
                    if customRelays.count < NostrRelaySettings.maxCustomRelays {
                        RomaRowDivider(inset: 16)
                        HStack(spacing: 10) {
                            TextField("wss://relay.example.com", text: $relayInput)
                                .autocorrectionDisabled(true)
                                #if os(iOS)
                                .textInputAutocapitalization(.never).keyboardType(.URL)
                                #endif
                                .onSubmit(addRelay)
                            Button(romaText("roma_settings_relay_add"), action: addRelay).font(.body.weight(.semibold))
                                .disabled(relayInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        }.padding(.horizontal, 16).frame(minHeight: 52)
                    }
                    if relayError {
                        Text(romaText("roma_settings_relay_error")).font(.footnote).foregroundStyle(RomaPalette.accent(scheme))
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.bottom, 12)
                    }
                }
            }.padding(.bottom, 32)
        }
        .background(RomaPalette.background(scheme))
        .navigationTitle(romaText("roma_settings_bluetooth_internet"))
        .onReceive(NotificationCenter.default.publisher(for: NostrRelaySettings.didChangeNotification)) { _ in
            customRelays = NostrRelaySettings.customRelays()
        }
    }

    private func addRelay() {
        switch NostrRelaySettings.add(relayInput, builtIn: NostrRelayManager.builtInRelayURLs) {
        case .success: relayInput = ""; relayError = false; customRelays = NostrRelaySettings.customRelays()
        case .failure: relayError = true
        }
    }
}
