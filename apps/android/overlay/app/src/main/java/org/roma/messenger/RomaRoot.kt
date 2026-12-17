// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bitchat.android.R
import com.bitchat.android.geohash.ChannelID
import com.bitchat.android.geohash.LocationChannelManager
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.LocationChannelsSheet
import com.bitchat.android.ui.theme.DarkBitchatColorScheme
import com.bitchat.android.ui.theme.LightBitchatColorScheme
import com.bitchat.android.ui.theme.ThemePreference
import com.bitchat.android.ui.theme.ThemePreferenceManager
import org.roma.messenger.audio.AudioPane
import org.roma.messenger.audio.AudioViewModel
import org.roma.messenger.radio.MeshtasticPane
import org.roma.messenger.radio.MeshtasticViewModel
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** WhatsApp-style sections. Network labels stay on rows; tabs group tasks, not identities. */
enum class RomaTab(val title: Int, val icon: Int, val selectedIcon: Int) {
    CHATS(R.string.roma_tab_chats, R.drawable.roma_ic_chats, R.drawable.roma_ic_chats_selected),
    CHANNELS(R.string.roma_tab_channels, R.drawable.roma_ic_channels, R.drawable.roma_ic_channels_selected),
    RADIO(R.string.roma_tab_radio, R.drawable.roma_ic_radio, R.drawable.roma_ic_radio_selected),
    SETTINGS(R.string.roma_tab_settings, R.drawable.roma_ic_settings, R.drawable.roma_ic_settings_selected),
}

enum class RomaRadioMode { LORA, AUDIO }
private enum class RomaInboxFilter { ALL, UNREAD, BLUETOOTH, LORA }

private data class RomaInboxEntry(
    val key: String, val name: String, val preview: String, val network: String, val unread: Int,
    val online: Boolean, val time: Long, val radio: Boolean, val open: () -> Unit,
)

/** Presentation only; the activity retains the existing mesh and view model. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RomaRoot(viewModel: ChatViewModel, content: @Composable () -> Unit) {
    val radio: MeshtasticViewModel = viewModel()
    val audio: AudioViewModel = viewModel()
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(RomaTab.CHATS) }
    var radioMode by rememberSaveable { mutableStateOf(RomaRadioMode.LORA) }
    var workspace by rememberSaveable { mutableStateOf(false) }
    var returnToInbox by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(RomaInboxFilter.ALL) }
    var showPeople by rememberSaveable { mutableStateOf(false) }
    var showLocationChannels by rememberSaveable { mutableStateOf(false) }
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val peers by viewModel.connectedPeers.collectAsStateWithLifecycle()
    val names by viewModel.peerNicknames.collectAsStateWithLifecycle()
    val activeSheet by viewModel.privateChatSheetPeer.collectAsStateWithLifecycle()
    val selectedPeer by viewModel.selectedPrivateChatPeer.collectAsStateWithLifecycle()
    val theme by ThemePreferenceManager.themeFlow.collectAsStateWithLifecycle()
    val dark = theme == ThemePreference.Dark || (theme == ThemePreference.System && isSystemInDarkTheme())
    val colors = if (dark) DarkBitchatColorScheme else LightBitchatColorScheme
    val roma = if (dark) RomaPalette.dark else RomaPalette.light
    val locations = remember { LocationChannelManager.getInstance(context) }

    fun openConversation(id: String) {
        showPeople = false; returnToInbox = true; workspace = true
        viewModel.showPrivateChatSheet(id)
    }
    fun openRadioThread(id: String) { radio.requestedThread = id; radioMode = RomaRadioMode.LORA; tab = RomaTab.RADIO }
    LaunchedEffect(activeSheet, selectedPeer) {
        if (activeSheet != null || selectedPeer != null) workspace = true
        else if (returnToInbox) { workspace = false; returnToInbox = false }
    }
    BackHandler(workspace && activeSheet == null && selectedPeer == null) { workspace = false }
    BackHandler(!workspace && tab != RomaTab.CHATS) { tab = RomaTab.CHATS }

    val unreadChats = conversations.count { it.unreadCount > 0 } + radio.threads.count { it.unread }

    MaterialTheme(colorScheme = colors, typography = Typography()) {
        CompositionLocalProvider(LocalRomaColors provides roma, LocalContentColor provides roma.text) {
            Box(Modifier.fillMaxSize().background(roma.background)) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    if (workspace) {
                        Row(Modifier.fillMaxWidth().background(roma.surface).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { workspace = false; returnToInbox = false }
                                .heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RomaGlyph(R.drawable.roma_ic_back, size = 20.dp, tint = roma.accent)
                                Text(stringResource(tab.title), color = roma.accent)
                            }
                            Spacer(Modifier.weight(1f))
                            Text("Bitchat", style = MaterialTheme.typography.labelLarge, color = roma.muted, modifier = Modifier.padding(end = 12.dp))
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (tab) {
                                RomaTab.CHATS -> ChatsTab(
                                    query = query, onQuery = { query = it }, filter = filter, onFilter = { filter = it }, unreadChats = unreadChats,
                                    nearbyCount = peers.size, onNearby = { showPeople = true },
                                    entries = buildList {
                                        val text = query.trim()
                                        fun matches(name: String, preview: String) = text.isEmpty() || name.contains(text, true) || preview.contains(text, true)
                                        if (filter != RomaInboxFilter.LORA) conversations.filter { (filter != RomaInboxFilter.UNREAD || it.unreadCount > 0) && matches(it.displayName, it.latestMessagePreview) }
                                            .forEach { c -> add(RomaInboxEntry("b:${c.conversationID}", c.displayName, c.latestMessagePreview, "Bluetooth", c.unreadCount, c.isConnected, c.latestMessageAt, false) { openConversation(c.conversationID) }) }
                                        if (filter != RomaInboxFilter.BLUETOOTH) radio.threads.filter { (filter != RomaInboxFilter.UNREAD || it.unread) && matches(it.name, it.last.text) }
                                            .forEach { t -> add(RomaInboxEntry("m:${t.id}", t.name, t.last.text, "LoRa", if (t.unread) 1 else 0, false, t.last.time, true) { openRadioThread(t.id) }) }
                                    }.sortedByDescending { it.time },
                                )
                                RomaTab.CHANNELS -> ChannelsTab(
                                    radio = radio,
                                    onMesh = { locations.select(ChannelID.Mesh); returnToInbox = false; workspace = true },
                                    onLocation = { showLocationChannels = true },
                                    onRadioChannel = { openRadioThread("c:$it") },
                                    onOpenRadio = { radioMode = RomaRadioMode.LORA; tab = RomaTab.RADIO },
                                )
                                RomaTab.RADIO -> Column(Modifier.fillMaxSize()) {
                                    RomaLargeTitle(stringResource(R.string.roma_tab_radio))
                                    RomaSegmented(listOf(RomaRadioMode.LORA to stringResource(R.string.roma_radio_lora), RomaRadioMode.AUDIO to stringResource(R.string.roma_radio_audio)),
                                        radioMode, { radioMode = it }, enabled = !audio.busy, modifier = Modifier.padding(bottom = 8.dp))
                                    Box(Modifier.weight(1f)) {
                                        if (radioMode == RomaRadioMode.LORA) MeshtasticPane(radio) else AudioPane(audio)
                                    }
                                }
                                RomaTab.SETTINGS -> RomaSettings(viewModel, radio, audio) { radioMode = RomaRadioMode.LORA; tab = RomaTab.RADIO }
                            }
                        }
                        RomaTabBar(tab, unreadChats) { destination ->
                            if (tab == destination && destination == RomaTab.CHATS) { query = ""; filter = RomaInboxFilter.ALL }
                            tab = destination; workspace = false; returnToInbox = false
                        }
                    }
                }
                if (!workspace && tab == RomaTab.CHATS) {
                    val label = stringResource(R.string.roma_new_conversation)
                    Box(
                        Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 18.dp, bottom = 92.dp).size(58.dp)
                            .shadow(8.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(roma.accent)
                            .clickable(role = Role.Button) { showPeople = true }.semantics { contentDescription = label },
                        contentAlignment = Alignment.Center
                    ) { RomaGlyph(R.drawable.roma_ic_new_chat, size = 26.dp, tint = roma.onAccent) }
                }
            }
            if (showPeople) ModalBottomSheet(onDismissRequest = { showPeople = false }, containerColor = roma.surface) {
                Text(stringResource(R.string.roma_new_conversation), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = roma.text)
                Text(stringResource(R.string.roma_nearby_hint), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = roma.muted)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
                    if (peers.isEmpty()) item { Text(stringResource(R.string.roma_no_peers), Modifier.padding(24.dp), color = roma.muted) }
                    items(peers, key = { it }) { id ->
                        RomaConversationRow(names[id] ?: stringResource(R.string.roma_person), stringResource(R.string.roma_available), "Bluetooth", 0, true, null, false) { openConversation(id) }
                    }
                }
            }
            if (showLocationChannels) LocationChannelsSheet(
                isPresented = true,
                onDismiss = {
                    showLocationChannels = false
                    if (locations.selectedChannel.value != ChannelID.Mesh) { returnToInbox = false; workspace = true }
                },
                onLocationNotesClick = { showLocationChannels = false; returnToInbox = false; workspace = true },
                viewModel = viewModel,
            )
        }
    }
}

@Composable
private fun RomaTabBar(selected: RomaTab, unreadChats: Int, onSelect: (RomaTab) -> Unit) {
    val c = LocalRomaColors.current
    Column(Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding()) {
        HorizontalDivider(color = c.divider)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)) {
            RomaTab.entries.forEach { destination ->
                val on = selected == destination
                val title = stringResource(destination.title)
                val unreadLabel = stringResource(R.string.roma_unread)
                Column(
                    Modifier.weight(1f).clickable(role = Role.Tab) { onSelect(destination) }
                        .semantics { this.selected = on; if (destination == RomaTab.CHATS && unreadChats > 0) contentDescription = "$title, $unreadChats $unreadLabel" }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box {
                        Box(Modifier.size(60.dp, 32.dp).background(if (on) c.outgoing else androidx.compose.ui.graphics.Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                            RomaGlyph(if (on) destination.selectedIcon else destination.icon, size = 24.dp, tint = if (on) c.accent else c.muted)
                        }
                        if (destination == RomaTab.CHATS && unreadChats > 0) {
                            Text(if (unreadChats > 99) "99+" else "$unreadChats", Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = (-3).dp)
                                .background(c.accent, CircleShape).padding(horizontal = 5.dp).defaultMinSize(minWidth = 18.dp),
                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = c.onAccent)
                        }
                    }
                    Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) c.accent else c.muted)
                }
            }
        }
    }
}

@Composable
private fun ChatsTab(
    query: String, onQuery: (String) -> Unit, filter: RomaInboxFilter, onFilter: (RomaInboxFilter) -> Unit, unreadChats: Int,
    nearbyCount: Int, onNearby: () -> Unit, entries: List<RomaInboxEntry>,
) {
    val c = LocalRomaColors.current
    Column(Modifier.fillMaxSize()) {
        RomaLargeTitle(stringResource(R.string.roma_tab_chats))
        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 44.dp).background(c.surfaceVariant, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RomaGlyph(R.drawable.roma_ic_search, size = 20.dp, tint = c.muted)
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(stringResource(R.string.roma_search), color = c.muted)
                BasicTextField(query, onQuery, singleLine = true, textStyle = TextStyle(color = c.text, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                    cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth())
            }
            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) {
                RomaGlyph(R.drawable.roma_ic_clear, size = 20.dp, tint = c.muted, description = stringResource(R.string.roma_clear_search))
            }
        }
        RomaChipRow {
            RomaChip(stringResource(R.string.roma_all), filter == RomaInboxFilter.ALL) { onFilter(RomaInboxFilter.ALL) }
            RomaChip(stringResource(R.string.roma_unread), filter == RomaInboxFilter.UNREAD, badge = unreadChats) { onFilter(RomaInboxFilter.UNREAD) }
            RomaChip(stringResource(R.string.roma_filter_bluetooth), filter == RomaInboxFilter.BLUETOOTH) { onFilter(RomaInboxFilter.BLUETOOTH) }
            RomaChip(stringResource(R.string.roma_filter_lora), filter == RomaInboxFilter.LORA) { onFilter(RomaInboxFilter.LORA) }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (filter != RomaInboxFilter.LORA) item(key = "nearby") {
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onNearby).padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(50.dp).background(c.outgoing, CircleShape), contentAlignment = Alignment.Center) {
                        RomaGlyph(R.drawable.roma_ic_bluetooth, tint = c.accent)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.roma_nearby_people), fontWeight = FontWeight.SemiBold, color = c.text)
                        Text(stringResource(R.string.roma_nearby_available, nearbyCount), style = MaterialTheme.typography.bodyMedium, color = c.muted)
                    }
                    RomaGlyph(R.drawable.roma_ic_forward, size = 14.dp, tint = c.muted)
                }
                HorizontalDivider(Modifier.padding(start = 84.dp), color = c.divider)
            }
            if (entries.isEmpty()) item(key = "empty") {
                val searching = query.isNotBlank() || filter != RomaInboxFilter.ALL
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RomaGlyph(R.drawable.roma_ic_chats, size = 44.dp, tint = c.accent)
                    Text(stringResource(if (searching) R.string.roma_no_results else R.string.roma_no_chats), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(stringResource(if (searching) R.string.roma_try_search else R.string.roma_start_nearby), color = c.muted)
                    if (!searching) TextButton(onClick = onNearby) { Text(stringResource(R.string.roma_new_conversation), color = c.accent, fontWeight = FontWeight.SemiBold) }
                }
            }
            items(entries, key = { it.key }) { entry ->
                RomaConversationRow(entry.name, entry.preview, entry.network, entry.unread, entry.online, entry.time, entry.radio, entry.open)
            }
        }
    }
}

@Composable
private fun RomaConversationRow(name: String, preview: String, network: String, unread: Int, online: Boolean, time: Long?, radio: Boolean, onClick: () -> Unit) {
    val c = LocalRomaColors.current
    val yesterday = stringResource(R.string.roma_yesterday)
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            RomaAvatar(name, online = online, muted = radio)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.text)
                    if (time != null) Text(relativeTime(time, yesterday), style = MaterialTheme.typography.labelMedium, color = if (unread > 0) c.accent else c.muted)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RomaNetworkTag(network)
                    Text(preview, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (unread > 0) Text(if (unread > 99) "99+" else "$unread", Modifier.background(c.accent, CircleShape).padding(horizontal = 6.dp).defaultMinSize(minWidth = 20.dp),
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = c.onAccent)
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 84.dp), color = c.divider)
    }
}

private fun relativeTime(time: Long, yesterday: String): String {
    val now = Calendar.getInstance(); val then = Calendar.getInstance().apply { timeInMillis = time }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time))
    now.add(Calendar.DAY_OF_YEAR, -1)
    if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) return yesterday
    return DateFormat.getDateInstance(DateFormat.SHORT).format(Date(time))
}

@Composable
private fun ChannelsTab(radio: MeshtasticViewModel, onMesh: () -> Unit, onLocation: () -> Unit, onRadioChannel: (Int) -> Unit, onOpenRadio: () -> Unit) {
    val c = LocalRomaColors.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        RomaLargeTitle(stringResource(R.string.roma_tab_channels))
        Text(stringResource(R.string.roma_channels_hint), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium, color = c.muted)
        RomaSectionHeader(stringResource(R.string.roma_channels_bluetooth))
        RomaCard {
            RomaRow("#mesh", icon = R.drawable.roma_ic_channels, subtitle = stringResource(R.string.roma_channel_mesh_subtitle), chevron = true, onClick = onMesh)
            RomaRowDivider()
            RomaRow(stringResource(R.string.roma_channel_location), icon = R.drawable.roma_ic_location, subtitle = stringResource(R.string.roma_channel_location_subtitle), chevron = true, onClick = onLocation)
        }
        RomaSectionHeader(stringResource(R.string.roma_channels_lora))
        RomaCard {
            val ids = radio.channels.keys.sorted()
            if (radio.ready && ids.isNotEmpty()) ids.forEachIndexed { index, id ->
                RomaRow(radio.channels[id] ?: "$id", icon = R.drawable.roma_ic_lora, subtitle = stringResource(R.string.roma_channel_lora_index, id), chevron = true) { onRadioChannel(id) }
                if (index < ids.lastIndex) RomaRowDivider()
            } else {
                RomaRow(stringResource(R.string.roma_settings_radio_open), icon = R.drawable.roma_ic_lora, subtitle = stringResource(R.string.roma_channels_lora_empty), chevron = true, onClick = onOpenRadio)
            }
        }
    }
}
