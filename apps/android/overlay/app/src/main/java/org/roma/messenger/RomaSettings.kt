// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.features.voice.LiveVoicePreferences
import com.bitchat.android.net.ArtiTorManager
import com.bitchat.android.net.TorMode
import com.bitchat.android.net.TorPreferenceManager
import com.bitchat.android.nostr.PoWPreferenceManager
import com.bitchat.android.service.MeshForegroundService
import com.bitchat.android.service.MeshServicePreferences
import com.bitchat.android.ui.AboutSheet
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.LanguagePreferenceManager
import com.bitchat.android.ui.VerificationSheet
import com.bitchat.android.ui.theme.ThemePreference
import com.bitchat.android.ui.theme.ThemePreferenceManager
import org.roma.messenger.audio.AudioSettings
import org.roma.messenger.audio.AudioViewModel
import org.roma.messenger.radio.MeshtasticViewModel

private enum class SettingsPage { ROOT, NETWORK, AUDIO }

/**
 * Every setting in one place: profile, appearance, Bitchat connectivity, radio, audio, privacy and erase.
 * Controls bind to the same upstream stores the original Bitchat sheet uses, so behaviour is unchanged.
 */
@Composable
fun RomaSettings(viewModel: ChatViewModel, radio: MeshtasticViewModel, audio: AudioViewModel, openRadio: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.ROOT) }
    BackHandler(page != SettingsPage.ROOT) { page = SettingsPage.ROOT }
    val back = stringResource(R.string.roma_tab_settings)
    when (page) {
        SettingsPage.ROOT -> SettingsRoot(viewModel, radio, openRadio, onNetwork = { page = SettingsPage.NETWORK }, onAudio = { page = SettingsPage.AUDIO })
        SettingsPage.NETWORK -> Column(Modifier.fillMaxSize()) {
            RomaBackBar(back) { page = SettingsPage.ROOT }
            NetworkSettings()
        }
        SettingsPage.AUDIO -> Column(Modifier.fillMaxSize()) {
            RomaBackBar(back) { page = SettingsPage.ROOT }
            AudioSettings(audio)
        }
    }
}

@Composable
private fun SettingsRoot(viewModel: ChatViewModel, radio: MeshtasticViewModel, openRadio: () -> Unit, onNetwork: () -> Unit, onAudio: () -> Unit) {
    val c = LocalRomaColors.current
    val context = LocalContext.current
    val nickname by viewModel.nickname.collectAsStateWithLifecycle()
    val showVerification by viewModel.showVerificationSheet.collectAsStateWithLifecycle()
    val theme by ThemePreferenceManager.themeFlow.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var showAbout by remember { mutableStateOf(false) }
    var confirmPanic by remember { mutableStateOf(false) }
    var languageMenu by remember { mutableStateOf(false) }
    var languageTag by remember { mutableStateOf(LanguagePreferenceManager.currentLanguageTag()) }
    val languages = remember { LanguagePreferenceManager.supportedLanguages(context) }
    val systemLanguage = stringResource(R.string.roma_settings_language_system)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        RomaLargeTitle(stringResource(R.string.roma_tab_settings))
        RomaCard {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.weight(1f).clickable(role = Role.Button) { draft = nickname; editing = true },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(60.dp).background(RomaPalette.brand, CircleShape), contentAlignment = Alignment.Center) {
                        Text(nickname.take(1).uppercase(), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(nickname, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1)
                            RomaGlyph(R.drawable.roma_ic_edit, size = 16.dp, tint = c.muted)
                        }
                        Text(stringResource(R.string.roma_settings_profile_hint), style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                }
                IconButton(onClick = { viewModel.showVerificationSheet() }) {
                    RomaGlyph(R.drawable.roma_ic_qr, size = 24.dp, tint = c.accent, description = stringResource(R.string.roma_settings_my_code))
                }
            }
        }
        RomaSectionHeader(stringResource(R.string.roma_settings_general))
        RomaCard {
            Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    RomaIconTile(R.drawable.roma_ic_moon)
                    Text(stringResource(R.string.roma_settings_appearance), color = c.text)
                }
                RomaSegmented(
                    listOf(ThemePreference.System to stringResource(R.string.roma_settings_system), ThemePreference.Light to stringResource(R.string.roma_settings_light),
                        ThemePreference.Dark to stringResource(R.string.roma_settings_darkmode)),
                    theme, { ThemePreferenceManager.set(context, it) })
            }
            RomaRowDivider()
            Box {
                RomaRow(stringResource(R.string.roma_settings_language), icon = R.drawable.roma_ic_language,
                    value = languages.firstOrNull { it.languageTag == languageTag }?.endonym ?: systemLanguage) { languageMenu = true }
                DropdownMenu(languageMenu, { languageMenu = false }) {
                    DropdownMenuItem(text = { Text(systemLanguage) }, onClick = { languageMenu = false; LanguagePreferenceManager.setLanguage(""); languageTag = "" })
                    languages.forEach { language ->
                        DropdownMenuItem(text = { Text(language.endonym) }, onClick = {
                            languageMenu = false; LanguagePreferenceManager.setLanguage(language.languageTag); languageTag = language.languageTag
                        })
                    }
                }
            }
        }
        RomaSectionHeader(stringResource(R.string.roma_settings_networks))
        RomaCard {
            RomaRow(stringResource(R.string.roma_settings_bluetooth_internet), icon = R.drawable.roma_ic_bluetooth,
                subtitle = stringResource(R.string.roma_settings_bluetooth_internet_hint), chevron = true, onClick = onNetwork)
            RomaRowDivider()
            RomaRow(stringResource(R.string.roma_settings_radio), icon = R.drawable.roma_ic_lora,
                subtitle = if (radio.ready) radio.radioName else stringResource(R.string.roma_settings_radio_disconnected), chevron = true, onClick = openRadio)
            RomaRowDivider()
            RomaRow(stringResource(R.string.roma_settings_audio), icon = R.drawable.roma_ic_audio,
                subtitle = stringResource(R.string.roma_settings_audio_hint), chevron = true, onClick = onAudio)
        }
        RomaSectionHeader(stringResource(R.string.roma_settings_privacy))
        RomaCard {
            RomaRow(stringResource(R.string.roma_settings_verify), icon = R.drawable.roma_ic_verified, chevron = true) { viewModel.showVerificationSheet() }
            RomaRowDivider()
            RomaRow(stringResource(R.string.roma_settings_about), icon = R.drawable.roma_ic_info, chevron = true) { showAbout = true }
        }
        RomaSectionHeader(stringResource(R.string.roma_settings_danger), danger = true)
        RomaCard {
            RomaRow(stringResource(R.string.roma_settings_panic), icon = R.drawable.roma_ic_trash, destructive = true) { confirmPanic = true }
        }
        Text(stringResource(R.string.roma_settings_panic_hint), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
    }

    if (editing) AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(stringResource(R.string.roma_settings_nickname)) },
        text = {
            OutlinedTextField(draft, { draft = it }, singleLine = true, supportingText = { Text(stringResource(R.string.roma_settings_profile_hint)) })
        },
        confirmButton = {
            TextButton(onClick = { editing = false; draft.trim().takeIf { it.isNotEmpty() }?.let(viewModel::setNickname) }) {
                Text(stringResource(R.string.roma_save), color = c.accent)
            }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.roma_cancel)) } },
    )
    if (confirmPanic) AlertDialog(
        onDismissRequest = { confirmPanic = false },
        title = { Text(stringResource(R.string.roma_settings_panic_confirm)) },
        text = { Text(stringResource(R.string.roma_settings_panic_hint)) },
        confirmButton = {
            TextButton(onClick = { confirmPanic = false; viewModel.panicClearAllData() }) {
                Text(stringResource(R.string.roma_settings_panic_action), color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = { confirmPanic = false }) { Text(stringResource(R.string.roma_cancel)) } },
    )
    if (showVerification) VerificationSheet(isPresented = true, onDismiss = { viewModel.hideVerificationSheet() }, viewModel = viewModel)
    AboutSheet(isPresented = showAbout, onDismiss = { showAbout = false })
}

/** Bitchat connectivity rebuilt with Roma styling; same stores as the upstream sheet. */
@Composable
private fun NetworkSettings() {
    val c = LocalRomaColors.current
    val context = LocalContext.current
    LaunchedEffect(Unit) { PoWPreferenceManager.init(context) }
    val powEnabled by PoWPreferenceManager.powEnabled.collectAsStateWithLifecycle()
    var background by remember { mutableStateOf(MeshServicePreferences.isBackgroundEnabled(true)) }
    var liveVoice by remember { mutableStateOf(LiveVoicePreferences.isEnabled(context)) }
    var tor by remember { mutableStateOf(TorPreferenceManager.get(context) == TorMode.ON) }
    val torAvailable = remember { ArtiTorManager.getInstance().isTorAvailable() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        RomaLargeTitle(stringResource(R.string.roma_settings_bluetooth_internet))
        RomaSectionHeader(stringResource(R.string.roma_settings_connectivity))
        RomaCard {
            RomaToggleRow(stringResource(R.string.roma_settings_background), background, { enabled ->
                background = enabled
                MeshServicePreferences.setBackgroundEnabled(enabled)
                if (enabled) MeshForegroundService.start(context) else MeshForegroundService.stop(context)
            }, subtitle = stringResource(R.string.roma_settings_background_hint))
            RomaRowDivider(16.dp)
            RomaToggleRow(stringResource(R.string.roma_settings_tor), tor, { enabled ->
                tor = enabled
                TorPreferenceManager.set(context, if (enabled) TorMode.ON else TorMode.OFF)
            }, subtitle = stringResource(R.string.roma_settings_tor_hint), enabled = torAvailable)
            if (!tor) Text(stringResource(R.string.roma_settings_tor_off), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = c.accent)
            RomaRowDivider(16.dp)
            RomaToggleRow(stringResource(R.string.roma_settings_live_voice), liveVoice, { enabled ->
                liveVoice = enabled; LiveVoicePreferences.setEnabled(context, enabled)
            }, subtitle = stringResource(R.string.roma_settings_live_voice_hint))
            RomaRowDivider(16.dp)
            RomaToggleRow(stringResource(R.string.roma_settings_pow), powEnabled, { PoWPreferenceManager.setPowEnabled(it) },
                subtitle = stringResource(R.string.roma_settings_pow_hint))
        }
    }
}
