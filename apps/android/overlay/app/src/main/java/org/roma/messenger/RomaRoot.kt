// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger

import androidx.activity.compose.BackHandler
import org.roma.messenger.audio.AudioPane
import org.roma.messenger.audio.AudioViewModel
import org.roma.messenger.radio.MeshtasticSettings
import org.roma.messenger.radio.MeshtasticViewModel
import org.roma.messenger.radio.MeshtasticPane
import androidx.lifecycle.viewmodel.compose.viewModel as radioViewModel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.bitchat.android.ui.theme.DarkBitchatColorScheme
import com.bitchat.android.ui.theme.LightBitchatColorScheme
import com.bitchat.android.ui.theme.ThemePreference
import com.bitchat.android.ui.theme.ThemePreferenceManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.AboutSheet
import com.bitchat.android.ui.AboutTab
import com.bitchat.android.ui.debug.DebugSettingsSheet
import java.text.DateFormat
import java.util.Date

private data class RomaLine(
    val id: String, val name: String, val preview: String, val unread: Int, val online: Boolean,
    val time: Long, val source: String, val open: () -> Unit
)

private enum class RomaNetwork { ROMA, BITCHAT, MESHTASTIC, AUDIO }

/** Presentation only; the activity retains the existing mesh and view model. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RomaRoot(viewModel: ChatViewModel, content: @Composable () -> Unit) {
    val radio: MeshtasticViewModel = radioViewModel()
    val audio: AudioViewModel = radioViewModel()
    var settings by rememberSaveable { mutableStateOf<String?>(null) }
    var showNetworks by rememberSaveable { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var showBitchatSettings by rememberSaveable { mutableStateOf(false) }
    var showBitchatDebug by remember { mutableStateOf(false) }
    var pickingRadio by rememberSaveable { mutableStateOf(false) }
    var network by rememberSaveable { mutableStateOf(RomaNetwork.ROMA) }
    var workspace by rememberSaveable { mutableStateOf(false) }
    var returnToInbox by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var showPeople by rememberSaveable { mutableStateOf(false) }
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val peers by viewModel.connectedPeers.collectAsStateWithLifecycle()
    val names by viewModel.peerNicknames.collectAsStateWithLifecycle()
    val activeSheet by viewModel.privateChatSheetPeer.collectAsStateWithLifecycle()
    val selectedPeer by viewModel.selectedPrivateChatPeer.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val theme by ThemePreferenceManager.themeFlow.collectAsStateWithLifecycle()
    val dark = theme == ThemePreference.Dark || (theme == ThemePreference.System && isSystemInDarkTheme())
    val colors = if (dark) DarkBitchatColorScheme else LightBitchatColorScheme
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val keyboardPadding = if (!workspace && android.os.Build.VERSION.SDK_INT >= 30) Modifier.imePadding() else Modifier
    fun newMessage() { if (network == RomaNetwork.ROMA) showNetworks = true else showPeople = true }
    fun openConversation(id: String) {
        showPeople = false
        returnToInbox = true
        workspace = true
        viewModel.showPrivateChatSheet(id)
    }
    LaunchedEffect(activeSheet, selectedPeer) {
        if (activeSheet != null || selectedPeer != null) workspace = true
        else if (returnToInbox) { workspace = false; returnToInbox = false }
    }
    BackHandler(settings != null) { settings = if (settings == "Configurações") null else "Configurações" }
    BackHandler(workspace && activeSheet == null && selectedPeer == null) { workspace = false }

    MaterialTheme(colorScheme = colors, typography = Typography()) {
        Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().then(keyboardPadding)) {
            if (settings != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp), verticalAlignment=Alignment.CenterVertically) {
                    IconButton({ settings = if (settings == "Configurações") null else "Configurações" }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.roma_back))
                    }
                    Text(settings.orEmpty(), style=MaterialTheme.typography.titleLarge)
                }
                when (settings) {
                    "Meshtastic" -> MeshtasticSettings(radio)
                    "Áudio" -> AudioPane(audio, settingsOnly = true)
                    else -> Column(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
                        RomaSettingsSwitch("Aparência escura", dark) {
                            ThemePreferenceManager.set(context, if (it) ThemePreference.Dark else ThemePreference.Light)
                        }
                        TextButton({ showBitchatSettings = true }) { Text("Bitchat") }
                        TextButton({ settings = "Meshtastic" }) { Text("Meshtastic") }
                        TextButton({ settings = "Áudio" }) { Text("Áudio") }
                    }
                }
            } else if (workspace) {
                Row(Modifier.fillMaxWidth().background(colors.surface).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { workspace = false; returnToInbox = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.roma_back))
                    }
                    Text("Bitchat", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.roma_network_space), style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
                }
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(when (network) { RomaNetwork.ROMA -> "ROMA"; RomaNetwork.BITCHAT -> "Bitchat"; RomaNetwork.MESHTASTIC -> "Meshtastic"; RomaNetwork.AUDIO -> stringResource(R.string.roma_audio_title) },
                            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    IconButton(onClick = { settings = "Configurações" }) { Icon(Icons.Outlined.Settings, "Configurações") }
                    if (network == RomaNetwork.ROMA || network == RomaNetwork.BITCHAT) FilledTonalIconButton(
                        onClick = { newMessage() }, shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = colors.primary.copy(alpha = .12f), contentColor = colors.primary)
                    ) {
                        Icon(Icons.Outlined.Edit, stringResource(R.string.roma_new_conversation))
                    }
                }
                if (network == RomaNetwork.AUDIO) {
                    Box(Modifier.weight(1f)) { AudioPane(audio) }
                } else if (network == RomaNetwork.MESHTASTIC) {
                    Box(Modifier.weight(1f)) { MeshtasticPane(radio, pickingRadio) { pickingRadio = false } }
                } else {
                    OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(stringResource(R.string.roma_search)) },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        trailingIcon = {
                            Row {
                                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.roma_clear_search)) }
                                Box {
                                    IconButton({ filterMenu = true }) { Icon(Icons.Outlined.FilterList, stringResource(R.string.roma_unread), tint = if (unreadOnly) colors.primary else colors.onSurfaceVariant) }
                                    DropdownMenu(filterMenu, { filterMenu = false }) {
                                        DropdownMenuItem(text = { Text(stringResource(R.string.roma_all)) }, onClick = { unreadOnly = false; filterMenu = false })
                                        DropdownMenuItem(text = { Text(stringResource(R.string.roma_unread)) }, onClick = { unreadOnly = true; filterMenu = false })
                                    }
                                }
                            }
                        },
                        singleLine = true, shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent, unfocusedContainerColor = colors.surfaceVariant, focusedContainerColor = colors.surfaceVariant),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                    val visible = conversations.filter {
                        (!unreadOnly || it.unreadCount > 0) && (query.isBlank() || it.displayName.contains(query.trim(), true) || it.latestMessagePreview.contains(query.trim(), true))
                    }
                    val mesh = if (network == RomaNetwork.ROMA) radio.threads.filter {
                        (!unreadOnly || it.unread) && (query.isBlank() || it.name.contains(query, true) || it.last.text.contains(query, true))
                    } else emptyList()
                    val rows = (visible.map {
                        RomaLine("ble:${it.conversationID}", it.displayName, it.latestMessagePreview, it.unreadCount, it.isConnected,
                            it.latestMessageAt, "Bitchat") { openConversation(it.conversationID) }
                    } + mesh.map {
                        RomaLine("mesh:${it.id}", it.name, it.last.text, if (it.unread) 1 else 0, false, it.last.time, "Meshtastic") {
                            radio.requestedThread = it.id; pickingRadio = false; network = RomaNetwork.MESHTASTIC
                        }
                    }).sortedWith(compareByDescending<RomaLine> { it.time }.thenBy { it.id })
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        if (network == RomaNetwork.BITCHAT) item {
                            TextButton(onClick = { workspace = true; returnToInbox = false }, modifier = Modifier.padding(horizontal = 16.dp)) {
                                Text(stringResource(R.string.roma_open_bitchat))
                            }
                        }
                        if (rows.isEmpty()) item {
                            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(if (query.isNotBlank() || unreadOnly) R.string.roma_no_results else R.string.roma_no_chats))
                                if (query.isBlank() && !unreadOnly) TextButton(onClick = { newMessage() }) { Text(stringResource(R.string.roma_new_conversation)) }
                            }
                        }
                        items(rows, key = { it.id }) { row ->
                            RomaConversationRow(row.name, row.preview, row.unread, row.online,
                                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(row.time)), row.source, row.open)
                        }
                    }
                }
            }
            if (settings == null && (!keyboardVisible || workspace)) {
            HorizontalDivider(color = colors.outlineVariant)
            NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
                RomaNetwork.entries.forEach { destination ->
                    NavigationBarItem(selected = network == destination,
                        onClick = { network = destination; workspace = false; returnToInbox = false; query = ""; unreadOnly = false; pickingRadio = false },
                        icon = { Icon(when (destination) { RomaNetwork.ROMA -> Icons.AutoMirrored.Outlined.Chat; RomaNetwork.BITCHAT -> Icons.Outlined.Bluetooth; RomaNetwork.MESHTASTIC -> Icons.Outlined.CellTower; RomaNetwork.AUDIO -> Icons.Outlined.GraphicEq }, null) },
                        label = { Text(when (destination) { RomaNetwork.ROMA -> "ROMA"; RomaNetwork.BITCHAT -> "Bitchat"; RomaNetwork.MESHTASTIC -> "Meshtastic"; RomaNetwork.AUDIO -> stringResource(R.string.roma_audio_title) }) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = colors.primary, selectedTextColor = colors.primary, indicatorColor = colors.primary.copy(alpha = .10f)))
                }
            }
            }
        }
        AboutSheet(isPresented = showBitchatSettings, onDismiss = { showBitchatSettings = false },
            onShowDebug = { showBitchatDebug = true }, initialTab = AboutTab.Settings)
        if (showBitchatDebug) DebugSettingsSheet(true, { showBitchatDebug = false }, viewModel.meshService)
        if (showNetworks) AlertDialog(
            onDismissRequest = { showNetworks = false }, title = { Text(stringResource(R.string.roma_new_conversation)) },
            text = { Column {
                TextButton({ showNetworks = false; showPeople = true }) { Text("Bitchat") }
                TextButton({ showNetworks = false; pickingRadio = true; network = RomaNetwork.MESHTASTIC }) { Text("Meshtastic") }
            } }, confirmButton = { TextButton({ showNetworks = false }) { Text("Cancelar") } })
        if (showPeople) ModalBottomSheet(onDismissRequest = { showPeople = false }, containerColor = colors.surface) {
            Text(stringResource(R.string.roma_new_conversation), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.roma_nearby_hint), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = colors.onSurfaceVariant)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
                if (peers.isEmpty()) item { Text(stringResource(R.string.roma_no_peers), Modifier.padding(24.dp), color = colors.onSurfaceVariant) }
                items(peers, key = { it }) { id ->
                    RomaConversationRow(names[id] ?: stringResource(R.string.roma_person), stringResource(R.string.roma_available), 0, true, "") { openConversation(id) }
                }
            }
        }
    }
}

@Composable
internal fun RomaSettingsSwitch(label: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun RomaConversationRow(name: String, preview: String, unread: Int, online: Boolean, time: String, source: String = "Bitchat", onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
            Surface(shape = CircleShape, color = colors.primary.copy(alpha = .12f), modifier = Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) { Text(name.take(1).uppercase(), fontWeight = FontWeight.Bold, color = colors.primary, style = MaterialTheme.typography.titleLarge) }
            }
            if (online) Box(Modifier.align(Alignment.BottomEnd).size(12.dp).background(colors.surface, CircleShape).padding(2.dp).background(colors.primary, CircleShape))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(preview, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(source, style = MaterialTheme.typography.labelSmall, color = colors.primary,
                modifier = Modifier.background(colors.primary.copy(alpha = .08f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(time, style = MaterialTheme.typography.labelSmall, color = if (unread > 0) colors.primary else colors.onSurfaceVariant)
            if (unread > 0) Badge(containerColor = colors.primary, contentColor = colors.surface) { Text(if (unread > 99) "99+" else unread.toString()) }
        }
    }
    HorizontalDivider(Modifier.padding(start = 86.dp, end = 20.dp), color = colors.outlineVariant)
}
