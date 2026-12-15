package com.dshandroid.app.ui

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dshandroid.app.ui.chat.ChatScreen
import kotlinx.serialization.json.jsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppRoot(vm: AppViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val current = state.currentSessionId
    when {
        state.config == null -> ConnectScreen(state = state, vm = vm, onConnect = { base, token -> vm.connect(base, token) })
        current != null -> ChatScreen(state = state, vm = vm, onBack = { vm.closeSession() })
        else -> SessionsScreen(state = state, vm = vm)
    }
}

@Composable
private fun ConnectScreen(state: AppUiState, vm: AppViewModel, onConnect: (String, String) -> Unit) {
    var base by remember { mutableStateOf("http://192.168.1.10:8787") }
    var token by remember { mutableStateOf("") }
    var qrError by remember { mutableStateOf<String?>(null) }
    var hostsOpen by remember { mutableStateOf(false) }
    var pairingHost by remember { mutableStateOf<com.dshandroid.app.data.lan.LanHost?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scanner = remember {
        com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(
            ctx,
            com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build(),
        )
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 48.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.connect_hint),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!state.onboardingSeen) {
            var page by remember { mutableStateOf(0) }
            val pages = listOf(
                "Connect your gateway" to "Run DSH Remote on your PC, then enter its URL and token here — or discover it on Wi-Fi / scan its QR code.",
                "Approve from your pocket" to "Approvals and questions appear as cards and notifications. Allow once or reject without opening the desktop.",
                "Send files and voice" to "Attach photos or host files, dictate prompts with the microphone, and keep working through brief disconnects — queued prompts send themselves on reconnect.",
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(pages[page].first, fontWeight = FontWeight.Bold)
                    Text(pages[page].second, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { vm.markOnboardingSeen() }) { Text(stringResource(R.string.i18n_skip)) }
                        Text(if (page == pages.lastIndex) "${page + 1}/3" else "${page + 1}/3")
                        TextButton(onClick = {
                            if (page == pages.lastIndex) vm.markOnboardingSeen() else page++
                        }) { Text(if (page == pages.lastIndex) "Get started" else "Next") }
                    }
                }
            }
        }
        OutlinedTextField(value = base, onValueChange = { base = it }, label = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.connect_url_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.connect_token_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (state.connectError != null) Text(state.connectError, color = MaterialTheme.colorScheme.error)
        qrError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = { onConnect(base, token) },
            enabled = !state.connecting && base.isNotBlank() && token.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (state.connecting) "Connecting…" else androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.connect_button)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.discoverLan(); hostsOpen = true }, enabled = !state.lanDiscovering) {
                Text(if (state.lanDiscovering) "Searching…" else androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.connect_discover))
            }
            OutlinedButton(onClick = {
                qrError = null
                scanner.startScan()
                    .addOnSuccessListener { barcode ->
                        val raw = barcode.rawValue?.trim().orEmpty()
                        val parsed = parseQrConnect(raw)
                        if (parsed == null) {
                            qrError = "Unrecognized QR content"
                        } else {
                            base = parsed.first
                            if (parsed.second.isNotBlank()) token = parsed.second
                        }
                    }
                    .addOnFailureListener { qrError = it.message ?: "Scan failed" }
            }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.connect_scan_qr)) }
        }
        if (state.connecting) CircularProgressIndicator()
    }
    if (hostsOpen) {
        AlertDialog(
            onDismissRequest = { hostsOpen = false },
            title = { Text(stringResource(R.string.i18n_dsh_remote_hosts_on_wi_fi)) },
            text = {
                Column {
                    state.lanError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.lanDiscovering) Text(stringResource(R.string.i18n_searching_for_6_seconds))
                    if (!state.lanDiscovering && state.lanHosts.isEmpty()) Text(stringResource(R.string.i18n_no_hosts_found_is_the_gateway_running_on_this_wi_fi))
                    state.lanHosts.forEach { host ->
                        TextButton(onClick = { hostsOpen = false; pairingHost = host }) {
                            Text("${host.name} — ${host.server}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { hostsOpen = false }) { Text(stringResource(R.string.common_close)) } },
        )
    }
    pairingHost?.let { host ->
        var code by remember(host.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pairingHost = null },
            title = { Text(stringResource(R.string.i18n_pair_with_arg, host.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.i18n_enter_the_20_character_pairing_code_shown_by_the_host))
                    OutlinedTextField(code, { code = it }, label = { Text(stringResource(R.string.i18n_pairing_code)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    state.lanError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.lanPairing) Text(stringResource(R.string.i18n_pairing))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { vm.pairLan(host, code); pairingHost = null },
                    enabled = code.replace(Regex("[\\s-]"), "").length == 20 && !state.lanPairing,
                ) { Text(stringResource(R.string.i18n_pair)) }
            },
            dismissButton = { TextButton(onClick = { pairingHost = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** QR payloads we accept: plain gateway URL, URL with ?token=, or JSON {url|server|baseUrl, token}. */
private fun parseQrConnect(raw: String): Pair<String, String>? {
    if (raw.isBlank()) return null
    if (raw.startsWith("{")) {
        return runCatching {
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject
            fun field(vararg names: String) = names.firstNotNullOfOrNull { n ->
                (obj[n] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            }
            val url = field("url", "server", "baseUrl", "base") ?: return null
            url to (field("token") ?: "")
        }.getOrNull()
    }
    if (raw.startsWith("http://") || raw.startsWith("https://")) {
        val token = Regex("[?&]token=([^&]+)").find(raw)?.groupValues?.get(1) ?: ""
        val clean = raw.substringBefore('?').trimEnd('/')
        return clean to token
    }
    return null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionsScreen(state: AppUiState, vm: AppViewModel) {
    var disconnectConfirm by remember { mutableStateOf(false) }
    var createOpen by remember { mutableStateOf(false) }
    var diagOpen by remember { mutableStateOf(false) }
    var profilesOpen by remember { mutableStateOf(false) }
    var addProfileOpen by remember { mutableStateOf(false) }
    var annOpen by remember { mutableStateOf(false) }
    var relayProfile by remember { mutableStateOf<com.dshandroid.app.ui.chat.ProfileRow?>(null) }
    var attentionOpen by remember { mutableStateOf(false) }
    var hostsOpen by remember { mutableStateOf(false) }
    var workbenchOpen by remember { mutableStateOf(false) }
    var workspaceMgmtOpen by remember { mutableStateOf(false) }
    var boardsOpen by remember { mutableStateOf(false) }
    var boardsWorkspaceId by remember { mutableStateOf<String?>(null) }
    var doctorOpen by remember { mutableStateOf(false) }
    var feedbackOpen by remember { mutableStateOf(false) }
    var updateOpen by remember { mutableStateOf(false) }
    var preflightOpen by remember { mutableStateOf(false) }
    var marketOpen by remember { mutableStateOf(false) }
    var modelSettingsOpen by remember { mutableStateOf(false) }
    val drawerState = remember { DrawerState(DrawerValue.Closed) }
    val drawerScope = rememberCoroutineScope()
    val attentionCount = remember(state.pendingApprovals, state.pendingQuestions) {
        state.pendingApprovals.size + state.pendingQuestions.size
    }
    fun closeDrawerThen(action: () -> Unit) {
        drawerScope.launch { drawerState.close() }
        action()
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var query by remember { mutableStateOf("") }
    val pendingBySession = remember(state.pendingApprovals, state.pendingQuestions) {
        val counts = mutableMapOf<String, Int>()
        state.pendingApprovals.values.forEach { counts[it.sessionId] = (counts[it.sessionId] ?: 0) + 1 }
        state.pendingQuestions.values.forEach { counts[it.sessionId] = (counts[it.sessionId] ?: 0) + 1 }
        counts
    }
    val visibleSessions = remember(state.sessions, query, state.archivedIds, state.showArchived) {
        val q = query.trim()
        val base = if (state.showArchived) state.sessions.filter { it.sessionId in state.archivedIds }
            else state.sessions.filter { it.sessionId !in state.archivedIds }
        if (q.isEmpty()) base
        else base.filter {
            it.title.contains(q, ignoreCase = true) || (it.cwd?.contains(q, ignoreCase = true) == true)
        }
    }
    // Sessions grouped by workspace (collapsible headers); pinned first
    // within each group. Reset collapse state on profile switch.
    var collapsedGroups by remember(state.activeProfileId) { mutableStateOf<Set<String>>(emptySet()) }
    val sessionRows = remember(visibleSessions, state.workspaces, state.pinnedIds, collapsedGroups, pendingBySession) {
        com.dshandroid.app.data.buildSessionRows(
            sessions = visibleSessions,
            workspaces = state.workspaces,
            pinnedIds = state.pinnedIds,
            collapsedKeys = collapsedGroups,
            pendingCounts = pendingBySession,
        )
    }
    LaunchedEffect(Unit) { vm.refreshWorkspaces(); vm.loadHandoffContinue() }
    LaunchedEffect(query) { vm.searchHost(query) }
    ModalNavigationDrawer(
        drawerState = drawerState,
        // Built-in edge-swipe gesture: arbitrates with the system back
        // gesture correctly, unlike a raw overlay detector (B24).
        gesturesEnabled = true,
        drawerContent = {
            ModalDrawerSheet {
              Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text("DSH Android", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(16.dp))
                HorizontalDivider()
                NavigationDrawerItem(
                    label = { Text(if (attentionCount > 0) "Needs attention ($attentionCount)" else "Needs attention") },
                    selected = false,
                    onClick = { closeDrawerThen { attentionOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_refresh_sessions)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.refreshSessions() } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_hosts_overview)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.loadHostsOverview(); hostsOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_workbench)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.loadWorkbench(); vm.refreshWorkspaces(); workbenchOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_workspace_mgmt)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.loadWorkspaceMgmt(); workspaceMgmtOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_task_board_teams)) },
                    selected = false,
                    onClick = {
                        closeDrawerThen {
                            val wsId = boardsWorkspaceId ?: state.workspaces.firstOrNull()?.workspaceId
                            boardsWorkspaceId = wsId
                            if (wsId != null) vm.loadBoards(wsId)
                            boardsOpen = true
                        }
                    },
                )
                HorizontalDivider()
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_ai_troubleshooter)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.loadDoctorTarget(); doctorOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_send_feedback)) },
                    selected = false,
                    onClick = { closeDrawerThen { feedbackOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_check_for_updates)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.checkAppUpdate(); updateOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.i18n_plugins_preflight)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.loadPlugins(); preflightOpen = true } },
                )
                HorizontalDivider()
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.sheet_diagnostics)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.refreshDiagnostics(); diagOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.sheet_gateways)) },
                    selected = false,
                    onClick = { closeDrawerThen { profilesOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.sheet_announcements)) },
                    selected = false,
                    onClick = { closeDrawerThen { vm.loadAnnouncements(); vm.markAnnouncementsSeen(); annOpen = true } },
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.models_settings_label)) },
                    selected = false,
                    onClick = { closeDrawerThen { disconnectConfirm = true } },
                )
              }
            }
        },
    ) {
    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("DSH Android") },
                navigationIcon = {
                    // B24: drawer affordance (edge swipe is OEM-dependent;
                    // the button guarantees reachability everywhere).
                    TextButton(onClick = { drawerScope.launch { drawerState.open() } }) { Text("☰") }
                },
                actions = {
                    // Topbar intentionally minimal: attention (◉), refresh (↻)
                    // and settings (⚙) live in the drawer / bottom bar —
                    // refresh is also pull-to-refresh on the list below.
                    TextButton(onClick = { createOpen = true }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sessions_new)) }
                },
            )
        },
        bottomBar = {
            com.dshandroid.app.ui.chat.BottomNavBar(
                selected = com.dshandroid.app.ui.chat.BottomNavDest.SESSIONS,
                pendingAttention = attentionCount,
                onSelect = { dest ->
                    when (dest) {
                        com.dshandroid.app.ui.chat.BottomNavDest.SESSIONS -> vm.refreshSessions()
                        com.dshandroid.app.ui.chat.BottomNavDest.FILES -> vm.openBrowser()
                        com.dshandroid.app.ui.chat.BottomNavDest.ATTENTION -> attentionOpen = true
                        com.dshandroid.app.ui.chat.BottomNavDest.PLUGINS -> { vm.loadPlugins(); preflightOpen = true }
                        com.dshandroid.app.ui.chat.BottomNavDest.SETTINGS -> disconnectConfirm = true
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            state.config?.let { cfg ->
                Text(cfg.baseUrl, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            if (state.sessionsError != null) {
                Text(state.sessionsError, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp))
            }
            // spec #20 ticket 18: handoff continue card (foreign-device pointer only, VM-filtered)
            state.handoffContinue?.let { pointer ->
                val title = pointer.title.ifBlank {
                    state.sessions.firstOrNull { it.sessionId == pointer.sessionId }?.title.orEmpty()
                }.ifBlank { androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.common_untitled_session) }
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                        .clickable { vm.openSession(pointer.sessionId) },
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.handoff_continue, title),
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                        )
                        if (pointer.device.isNotBlank()) {
                            Text(
                                androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.handoff_opened_on, pointer.device),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (state.sessions.isNotEmpty()) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sessions_search_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
                if (state.archivedIds.isNotEmpty()) {
                    TextButton(onClick = { vm.setShowArchived(!state.showArchived) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(if (state.showArchived) androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sessions_hide_archived) else androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sessions_archived_count, state.archivedIds.size))
                    }
                }
            }
            if (query.trim().length >= 3) {
                when {
                    state.hostSearchLoading -> Text(stringResource(R.string.i18n_searching_host), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                    state.hostSearchUnsupported -> Text(stringResource(R.string.i18n_host_full_text_search_unavailable_showing_local_matches), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                    state.hostSearchError != null -> Text(state.hostSearchError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                    state.hostHits.isNotEmpty() -> {
                        Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text(stringResource(R.string.i18n_host_matches), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            state.hostHits.take(10).forEach { hit ->
                                val title = state.sessions.firstOrNull { it.sessionId == hit.sessionId }?.title
                                    ?: "Session …${hit.sessionId.takeLast(8)}"
                                Column(modifier = Modifier.fillMaxWidth().clickable { vm.openSession(hit.sessionId) }.padding(vertical = 4.dp)) {
                                    Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    if (hit.snippet.isNotBlank()) Text(hit.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                            }
                        }
                    }
                }
            }
            if (state.sessionsLoading && state.sessions.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (state.sessions.isEmpty()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sessions_empty))
                    Button(onClick = { createOpen = true }, modifier = Modifier.padding(top = 8.dp)) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sessions_create)) }
                }
            } else {
              // B18: pull-down refresh on the sessions home (the edge-swipe
              // drawer above is the pull-down server switcher).
              androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                  isRefreshing = state.sessionsLoading,
                  onRefresh = { vm.refreshSessions() },
              ) {
                LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        sessionRows,
                        key = { row ->
                            when (row) {
                                is com.dshandroid.app.data.SessionListRow.Header -> "h:${row.key}"
                                is com.dshandroid.app.data.SessionListRow.Item -> "s:${row.session.sessionId}"
                            }
                        },
                        contentType = { row ->
                            when (row) {
                                is com.dshandroid.app.data.SessionListRow.Header -> "group-header"
                                is com.dshandroid.app.data.SessionListRow.Item -> "session"
                            }
                        },
                    ) { row ->
                        when (row) {
                            is com.dshandroid.app.data.SessionListRow.Header -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable {
                                            collapsedGroups = if (row.key in collapsedGroups) collapsedGroups - row.key
                                            else collapsedGroups + row.key
                                        }
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                ) {
                                    Text(if (row.collapsed) "▸ " else "▾ ")
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(row.title, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(
                                            listOfNotNull(
                                                row.subtitle.takeIf { it.isNotBlank() },
                                                "${row.count} sessions" + if (row.runningCount > 0) " · ${row.runningCount} running" else "",
                                            ).joinToString("  •  "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (row.pendingCount > 0) {
                                        Text("● ${row.pendingCount}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                    }
                                    row.workspaceId?.let { wsId ->
                                        TextButton(onClick = { vm.createSession(wsId) }) { Text(stringResource(R.string.i18n_new)) }
                                    }
                                }
                            }
                            is com.dshandroid.app.data.SessionListRow.Item -> {
                                val session = row.session
                                Card(modifier = Modifier.fillMaxWidth().clickable { vm.openSession(session.sessionId) }) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (session.running) Text("● ", color = MaterialTheme.colorScheme.primary)
                                            Text(session.title.ifBlank { androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.common_untitled_session) }, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 2)
                                            pendingBySession[session.sessionId]?.takeIf { it > 0 }?.let { count ->
                                                Text("● $count", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                            }
                                            if (session.sessionId in state.archivedIds) {
                                                TextButton(onClick = { vm.unarchiveSession(session.sessionId) }) { Text(stringResource(R.string.i18n_unarchive)) }
                                            } else {
                                                TextButton(onClick = { vm.togglePin(session.sessionId) }) {
                                                    Text(if (session.sessionId in state.pinnedIds) "📌" else "📍")
                                                }
                                            }
                                        }
                                        val whenText = remember(session.updatedAt, session.createdAt) {
                                            formatTime(maxOf(session.updatedAt, session.createdAt))
                                        }
                                        Text(
                                            listOfNotNull(whenText, session.cwd?.takeIf { it.isNotBlank() }).joinToString("  •  "),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
              }
            }
        }
    }
    }
    }
    if (disconnectConfirm) {
        AlertDialog(
            onDismissRequest = { disconnectConfirm = false },
            title = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.settings_title)) },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    val p = state.notifyPrefs
                    PrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_approvals), p.approvals) { vm.setNotifyPrefs(p.copy(approvals = it)) }
                    PrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_questions), p.questions) { vm.setNotifyPrefs(p.copy(questions = it)) }
                    PrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_task_done), p.taskDone) { vm.setNotifyPrefs(p.copy(taskDone = it)) }
                    PrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_silence_fg), p.suppressWhenForeground) { vm.setNotifyPrefs(p.copy(suppressWhenForeground = it)) }
                    PrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_peaks), p.peaks) { vm.setNotifyPrefs(p.copy(peaks = it)) }
                    val cp = state.composerPrefs
                    PrefRow("Enter sends message", cp.enterToSend) { vm.setComposerPrefs(cp.copy(enterToSend = it)) }
                    PrefRow("Hide tool calls", cp.hideToolCalls) { vm.setComposerPrefs(cp.copy(hideToolCalls = it)) }
                    Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.theme_seed_label), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                        com.dshandroid.app.ui.theme.ThemeSeedOptions.forEachIndexed { idx, (name, argb) ->
                            val selected = state.themeSeed == idx
                            androidx.compose.foundation.layout.Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(if (argb == 0L) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color(argb))
                                    .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape) else Modifier)
                                    .clickable { vm.setThemeSeed(idx) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) Text("✓", color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                    TextButton(onClick = { vm.refreshDiagnostics(); diagOpen = true }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.diagnostics_btn)) }
                    TextButton(onClick = { profilesOpen = true }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.gateways_btn)) }
                    TextButton(onClick = { addProfileOpen = true }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.add_gateway_btn)) }
                    val unseen = state.announcements.count { it.id !in state.annSeenIds }
                    TextButton(onClick = { vm.loadAnnouncements(); vm.markAnnouncementsSeen(); annOpen = true }) {
                        Text(if (unseen > 0) "Announcements ($unseen new)" else "Announcements")
                    }
                    TextButton(onClick = { disconnectConfirm = false; vm.loadHostsOverview(); hostsOpen = true }) { Text(stringResource(R.string.i18n_hosts_overview)) }
                    TextButton(onClick = { disconnectConfirm = false; vm.loadWorkbench(); vm.refreshWorkspaces(); workbenchOpen = true }) { Text(stringResource(R.string.i18n_workbench)) }
                    TextButton(onClick = {
                        disconnectConfirm = false
                        val wsId = boardsWorkspaceId ?: state.workspaces.firstOrNull()?.workspaceId
                        boardsWorkspaceId = wsId
                        if (wsId != null) vm.loadBoards(wsId)
                        boardsOpen = true
                    }) { Text(stringResource(R.string.i18n_task_board_teams)) }
                    TextButton(onClick = { disconnectConfirm = false; vm.loadDoctorTarget(); doctorOpen = true }) { Text(stringResource(R.string.i18n_ai_troubleshooter)) }
                    TextButton(onClick = { disconnectConfirm = false; feedbackOpen = true }) { Text(stringResource(R.string.i18n_send_feedback)) }
                    TextButton(onClick = { disconnectConfirm = false; vm.checkAppUpdate(); updateOpen = true }) { Text(stringResource(R.string.i18n_check_for_updates)) }
                    TextButton(onClick = { disconnectConfirm = false; vm.loadPlugins(); preflightOpen = true }) { Text(stringResource(R.string.i18n_plugins_preflight)) }
                    TextButton(onClick = { disconnectConfirm = false; vm.loadPluginMarket(); marketOpen = true }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_plugin_market)) }
                    TextButton(onClick = { disconnectConfirm = false; vm.loadModelSettings(); modelSettingsOpen = true }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.models_providers_btn)) }
                    Text(
                        androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.disconnect_question),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { disconnectConfirm = false; vm.disconnect() }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.common_disconnect)) } },
            dismissButton = { TextButton(onClick = { disconnectConfirm = false }) { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.common_cancel)) } },
        )
    }
    if (diagOpen) {
        val h = state.lastHealth
        val p = state.lastProbe
        val rows = listOf(
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_gateway), state.config?.baseUrl ?: "?", null),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_profile), state.profiles.firstOrNull { it.id == state.activeProfileId }?.name ?: "?", null),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_gateway_version), h?.version ?: "?", h?.version != null),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_status), h?.status ?: "?", h?.status == "ready"),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_upstream), h?.upstreamOk?.toString() ?: "?", h?.upstreamOk),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_events_mux), h?.muxConnected?.toString() ?: "?", h?.muxConnected),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_events_host), h?.hostConnected?.toString() ?: "?", h?.hostConnected),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_operations_receipts), h?.operationsSupported?.toString() ?: "?", h?.operationsSupported),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_auth_probe), p?.authOk?.toString() ?: "?", p?.authOk),
            com.dshandroid.app.ui.chat.DiagRow(
                androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_token_storage),
                state.tokenStorageText ?: "?",
                state.tokenStorageText?.startsWith("Keystore"),
            ),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_latency), if (p == null || p.latencyMs < 0) "?" else androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_latency_ms, p.latencyMs), p?.reachable),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_realtime), if (state.realtimeConnected) androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_connected) else androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_disconnected), state.realtimeConnected),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_last_frame), state.realtimeLastFrameAt?.let { androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_seconds_ago, (System.currentTimeMillis() - it) / 1000) } ?: androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_never), null),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_nav_sessions), androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_sessions_cached, state.sessions.size, state.diagCachedSessions), null),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_cached_events), state.diagCachedEvents.toString(), null),
            com.dshandroid.app.ui.chat.DiagRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_pending_ops), state.diagPendingOps.toString(), state.diagPendingOps == 0),
            com.dshandroid.app.ui.chat.DiagRow(
                androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_host_tokens_7d),
                state.hostStats.sumOf { it.tokensTotal }.toString(),
                null,
            ),
            com.dshandroid.app.ui.chat.DiagRow(
                androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_nav_plugins),
                if (state.plugins.isEmpty()) "?"
                else androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_plugins_installed, state.plugins.size, state.plugins.count { it.enabled }),
                state.plugins.any { it.enabled },
            ),
            com.dshandroid.app.ui.chat.DiagRow(
                androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.admin_relay_status),
                state.relayStatusText ?: "?",
                state.relayStatusText != null,
            ),
            com.dshandroid.app.ui.chat.DiagRow(
                androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.admin_dsh_info),
                state.dshAdminText ?: "?",
                state.dshAdminText != null,
            ),
            com.dshandroid.app.ui.chat.DiagRow(
                androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.i18n_diag_host_cost_7d),
                state.hostStats.mapNotNull { it.costText?.toDoubleOrNull() }.takeIf { it.isNotEmpty() }
                    ?.sum()?.let { "%.4f".format(it) } ?: "?",
                null,
            ),
        )
        com.dshandroid.app.ui.chat.DiagnosticsSheet(
            title = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_diagnostics),
            rows = rows,
            loading = state.diagLoading,
            error = null,
            crashLogs = state.crashLogs,
            crashLogsLoading = state.crashLogsLoading,
            crashLogsError = state.crashLogsError,
            onSendTestNotification = { vm.sendTestNotification() },
            testNotificationFeedback = state.diagTestNotificationFeedback,
            hostDescribe = state.hostDescribe,
            hostDescribeError = state.hostDescribeError,
            gatewayDiagnostics = state.gatewayDiagnostics,
            gatewayDiagnosticsError = state.gatewayDiagnosticsError,
            hostGatewayLoading = state.hostGatewayLoading,
            onRefresh = { vm.refreshDiagnostics() },
            onShare = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "DSH Android diagnostics")
                    putExtra(android.content.Intent.EXTRA_TEXT, vm.diagnosticsText())
                }
                ctx.startActivity(android.content.Intent.createChooser(send, "Share diagnostics"))
            },
            onDismiss = { diagOpen = false },
        )
    }
    if (profilesOpen) {
        com.dshandroid.app.ui.chat.ProfilesSheet(
            profiles = state.profiles.map { com.dshandroid.app.ui.chat.ProfileRow(it.id, it.name, it.baseUrl, it.id == state.activeProfileId) },
            activeId = state.activeProfileId,
            autoSelecting = state.autoSelecting,
            error = state.profilesError,
            onSwitch = { vm.switchProfile(it.id) },
            onDelete = { vm.deleteProfile(it.id) },
            onAutoSelect = { vm.autoSelectProfile() },
            onDismiss = { profilesOpen = false },
            onEditRelay = { relayProfile = it },
        )
    }
    relayProfile?.let { profile ->
        val existing = remember(profile.id) { vm.relayConfigFor(profile.id) }
        var relayUrl by remember(profile.id) { mutableStateOf(existing?.relayUrl ?: "https://relay.example.com/relay/v1/e2ee") }
        var routeToken by remember(profile.id) { mutableStateOf(existing?.routeToken ?: "") }
        var certB64 by remember(profile.id) { mutableStateOf(existing?.certBase64 ?: "") }
        var fingerprint by remember(profile.id) { mutableStateOf(existing?.fingerprint ?: "") }
        var encrypted by remember(profile.id) { mutableStateOf(existing?.encrypted ?: true) }
        var deviceSecret by remember(profile.id) { mutableStateOf(existing?.deviceSecret ?: "") }
        var deviceId by remember(profile.id) { mutableStateOf(existing?.deviceId ?: "") }
        AlertDialog(
            onDismissRequest = { relayProfile = null },
            title = { Text(stringResource(R.string.i18n_e2ee_relay_arg, profile.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.i18n_paste_the_pairing_values_issued_by_the_relay_for_arg_tra, profile.name, com.dshandroid.app.data.lan.E2eeValidator.NAME), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(relayUrl, { relayUrl = it }, label = { Text(stringResource(R.string.i18n_relay_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(routeToken, { routeToken = it }, label = { Text(stringResource(R.string.i18n_route_token)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(deviceSecret, { deviceSecret = it }, label = { Text(stringResource(R.string.i18n_device_secret_pairing_v2_optional)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(deviceId, { deviceId = it }, label = { Text(stringResource(R.string.i18n_device_id_pairing_v2_optional)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.i18n_encrypted_tls_1_3_pin), modifier = Modifier.weight(1f))
                        Switch(checked = encrypted, onCheckedChange = { encrypted = it })
                    }
                    if (encrypted) {
                        OutlinedTextField(certB64, { certB64 = it }, label = { Text(stringResource(R.string.i18n_gateway_certificate_base64_der)) }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                        OutlinedTextField(fingerprint, { fingerprint = it }, label = { Text(stringResource(R.string.i18n_certificate_sha_256_fingerprint_hex)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    state.profilesError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setRelayConfig(
                        profile.id,
                        com.dshandroid.app.data.lan.RelayConfig(
                            relayUrl = relayUrl.trim(), routeToken = routeToken.trim(),
                            certBase64 = certB64.trim(), fingerprint = fingerprint.trim().lowercase(),
                            encrypted = encrypted, deviceSecret = deviceSecret.trim().ifBlank { null },
                            deviceId = deviceId.trim().ifBlank { null },
                        ),
                    )
                    relayProfile = null
                }) { Text(stringResource(R.string.models_save_btn)) }
            },
            dismissButton = { TextButton(onClick = { relayProfile = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (annOpen) {
        com.dshandroid.app.ui.chat.AnnouncementsSheet(
            announcements = state.announcements,
            votedIds = state.annVotedIds,
            loading = state.announcementsLoading,
            error = state.announcementsError,
            submitting = state.annSubmitting,
            onSubmitVote = { ann, answers -> vm.submitAnnouncementVote(ann, answers) },
            onOpenUrl = { url ->
                runCatching {
                    ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                }
            },
            onRefresh = { vm.loadAnnouncements() },
            onDismiss = { annOpen = false },
        )
    }
    if (addProfileOpen) {
        var pName by remember { mutableStateOf("") }
        var pBase by remember { mutableStateOf("http://192.168.1.10:8787") }
        var pToken by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addProfileOpen = false },
            title = { Text(stringResource(R.string.i18n_add_gateway)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pName, { pName = it }, label = { Text(stringResource(R.string.models_name_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pBase, { pBase = it }, label = { Text(stringResource(R.string.connect_url_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pToken, { pToken = it }, label = { Text(stringResource(R.string.connect_token_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    state.profilesError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { vm.addProfile(pName, pBase, pToken); addProfileOpen = false },
                    enabled = pBase.isNotBlank() && pToken.isNotBlank(),
                ) { Text(stringResource(R.string.i18n_probe_add)) }
            },
            dismissButton = { TextButton(onClick = { addProfileOpen = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    // ---------- backlog B3-B25 sheets ----------
    if (attentionOpen) {
        com.dshandroid.app.ui.chat.AttentionInboxSheet(
            inbox = vm.attentionInbox(),
            onOpenSession = { sid -> attentionOpen = false; vm.openSession(sid) },
            onDismiss = { attentionOpen = false },
            otherProfiles = state.profiles
                .filter { it.id != state.activeProfileId }
                .map { com.dshandroid.app.ui.chat.ProfileRow(it.id, it.name, it.baseUrl, false) },
            onSwitchProfile = { id -> attentionOpen = false; vm.switchProfile(id) },
        )
    }
    if (hostsOpen) {
        com.dshandroid.app.ui.chat.HostsOverviewSheet(
            rows = state.hostsOverview,
            loading = state.hostsLoading,
            onSwitch = { id -> hostsOpen = false; vm.switchProfile(id) },
            onRefresh = { vm.loadHostsOverview() },
            onDismiss = { hostsOpen = false },
        )
    }
    if (workbenchOpen) {
        com.dshandroid.app.ui.chat.WorkbenchSheet(
            binding = state.workbench,
            workspaces = state.workspaces,
            sessions = state.sessions,
            archivedIds = state.archivedIds,
            order = state.workbenchOrder,
            loading = state.workbenchLoading,
            error = state.workbenchError,
            onBind = { path -> vm.bindWorkbench(path) },
            onUnbind = { vm.unbindWorkbench() },
            onSetOrder = { order -> vm.setWorkbenchOrder(order) },
            onOpenSession = { sid -> workbenchOpen = false; vm.openSession(sid) },
            onCreateSession = { wsId -> workbenchOpen = false; vm.createSession(wsId) },
            onDismiss = { workbenchOpen = false },
        )
    }
    if (workspaceMgmtOpen) {
        com.dshandroid.app.ui.chat.WorkspaceMgmtSheet(
            workspaces = state.workspaceMgmt,
            sessions = state.sessions,
            archivedIds = state.archivedIds,
            pinnedIds = state.pinnedIds,
            loading = state.workspaceMgmtLoading,
            error = state.workspaceMgmtError,
            feedback = state.workspaceMgmtFeedback,
            busyId = state.workspaceMgmtBusyId,
            onRefresh = { vm.loadWorkspaceMgmt() },
            onRename = { id, title -> vm.renameWorkspaceMgmt(id, title) },
            onRemove = { id -> vm.deleteWorkspaceMgmt(id, confirmed = true) },
            onMoveWorkspaceTop = { id -> vm.moveWorkspaceToTop(id) },
            onMoveSessionTop = { wsId, sid -> vm.moveSessionToTop(wsId, sid) },
            onMoveWorkspaceStep = { id, up -> vm.moveWorkspaceStep(id, up) },
            onMoveSessionStep = { wsId, sid, up -> vm.moveSessionStep(wsId, sid, up) },
            onOpenSession = { sid -> workspaceMgmtOpen = false; vm.openSession(sid) },
            onDismiss = { workspaceMgmtOpen = false },
        )
    }
    if (boardsOpen) {
        com.dshandroid.app.ui.chat.BoardsSheet(
            workspaces = state.workspaces,
            selectedWorkspaceId = boardsWorkspaceId,
            taskBoard = state.taskBoard,
            teamsBoard = state.teamsBoard,
            loading = state.tasksLoading,
            error = state.tasksError,
            onSelectWorkspace = { wsId -> boardsWorkspaceId = wsId; vm.loadBoards(wsId) },
            onRefresh = { boardsWorkspaceId?.let { vm.loadBoards(it) } },
            onOpenSession = { sid -> boardsOpen = false; vm.openSession(sid) },
            onDismiss = { boardsOpen = false },
        )
    }
    if (state.browserOpen) {
        com.dshandroid.app.ui.chat.FileBrowserLite(
            entries = state.browserEntries,
            currentPath = state.browserPath,
            loading = state.browserLoading,
            error = state.browserError,
            onOpenDir = { vm.loadBrowser(it.path) },
            // No composer on the home screen: tapping a file previews it.
            onPickFile = { entry -> vm.loadBrowserPreview(entry.path) },
            onNavigateUp = {
                val parent = state.browserPath.trimEnd('/', '\\').substringBeforeLast('/', "").ifBlank { "/" }
                vm.loadBrowser(parent)
            },
            onClose = { vm.closeBrowser() },
            onCreateFolder = { name -> vm.createBrowserFolder(name) },
            onPreviewFile = { entry -> vm.loadBrowserPreview(entry.path) },
        )
    }
    if (state.browserPreview != null || state.browserPreviewLoading || state.browserPreviewError != null) {
        val preview = state.browserPreview
        com.dshandroid.app.ui.chat.FsPreviewSheet(
            name = preview?.name ?: "Preview",
            content = preview?.content.orEmpty(),
            sizeBytes = preview?.size,
            loading = state.browserPreviewLoading,
            error = state.browserPreviewError,
            onSave = preview?.let { p -> { vm.downloadBrowserFile(p.path, p.name) } },
            onDismiss = { vm.clearBrowserPreview() },
        )
    }
    if (doctorOpen) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        com.dshandroid.app.ui.chat.DoctorSheet(
            target = state.doctorTarget,
            loading = state.doctorLoading,
            error = state.doctorError,
            starting = state.doctorStarting,
            promptFallback = state.doctorError?.let { vm.doctorPromptText() },
            onStart = { symptom, wsId, cwd, includeDiag ->
                vm.startDoctorSession(symptom, wsId, cwd, includeDiag)
            },
            onCopyPrompt = { prompt ->
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(prompt))
            },
            onDismiss = { doctorOpen = false },
        )
    }
    if (feedbackOpen) {
        com.dshandroid.app.ui.chat.FeedbackSheet(
            sending = state.feedbackSending,
            result = state.feedbackResult,
            onSubmit = { type, message, contact, incDiag, incCrash ->
                vm.submitFeedback(type, message, contact, incDiag, incCrash)
            },
            onDismiss = { feedbackOpen = false; vm.clearFeedbackResult() },
        )
    }
    if (updateOpen) {
        com.dshandroid.app.ui.chat.AppUpdateSheet(
            currentVersion = vm.currentVersionName(),
            update = state.appUpdate,
            checking = state.appUpdateChecking,
            error = state.appUpdateError,
            onCheck = { vm.checkAppUpdate() },
            onDismiss = { updateOpen = false },
        )
    }
    if (preflightOpen) {
        com.dshandroid.app.ui.chat.PluginsPreflightSheet(
            plugins = state.plugins,
            plan = state.pluginsPreflightPlan,
            loading = state.preflightLoading,
            error = state.preflightError,
            onRun = { action, name, version -> vm.runPluginsPreflight(action, name, version) },
            onDismiss = { preflightOpen = false; vm.clearPreflight() },
        )
    }
    if (marketOpen) {
        com.dshandroid.app.ui.chat.PluginMarketSheet(
            state = com.dshandroid.app.ui.chat.PluginMarketUiState(
                indexes = state.marketIndexes,
                selectedIndexUrl = state.marketIndexUrl,
                indexTitle = state.marketIndexTitle,
                items = state.marketItems,
                categories = state.marketCategories,
                selectedCategory = state.marketCategory,
                sort = state.marketSort,
                query = state.marketQuery,
                offset = state.marketOffset,
                nextOffset = state.marketNextOffset,
                loading = state.marketLoading,
                error = state.marketError,
                details = state.pluginDetails,
                detailsLoading = state.pluginDetailsLoading,
                detailsError = state.pluginDetailsError,
                readme = state.pluginReadme,
                readmeLoading = state.pluginReadmeLoading,
                readmeError = state.pluginReadmeError,
            ),
            actions = com.dshandroid.app.ui.chat.PluginMarketActions(
                onSearch = { q -> vm.loadPluginMarket(query = q, category = null, offset = 0) },
                onSelectIndex = { url -> vm.loadPluginMarket(indexUrl = url, category = null, offset = 0) },
                onSelectCategory = { category -> vm.loadPluginMarket(category = category, offset = 0) },
                onSelectSort = { sort -> vm.loadPluginMarket(sort = sort, offset = 0) },
                onOpenDetails = { item -> vm.openPluginDetails(item) },
                onLoadReadme = { name -> vm.loadPluginReadme(name) },
                onPage = { offset -> vm.loadPluginMarket(offset = offset) },
                onBack = { vm.closePluginDetail() },
                onRefresh = { vm.loadPluginMarket(offset = 0, forceRefresh = true) },
                onDismiss = { marketOpen = false; vm.closePluginDetail() },
            ),
        )
    }

    if (modelSettingsOpen) {
        com.dshandroid.app.ui.chat.ModelSettingsSheet(
            snapshot = state.modelSettings,
            loading = state.modelSettingsLoading,
            error = state.modelSettingsError,
            onRefresh = { vm.loadModelSettings() },
            onDismiss = { modelSettingsOpen = false },
            editDrafts = state.modelEditDrafts,
            saving = state.modelSettingsSaving,
            editError = state.modelSettingsEditError,
            editNotice = state.modelSettingsEditNotice,
            discoveredModels = state.discoveredModels,
            discoveredFor = state.discoveredModelsFor,
            discoverBusy = state.modelSettingsDiscovering,
            discoverError = state.modelSettingsDiscoverError,
            onDiscover = { draft, baseURL, api -> vm.discoverProviderModels(draft, baseURL, api) },
            onSaveEdit = { draft, keyDraft, clearKey -> vm.saveProviderEdit(draft, keyDraft, clearKey) },
            onClearDiscovered = { vm.clearDiscoveredModels() },
            onClearEditFeedback = { vm.clearModelEditFeedback() },
        )
    }
    LaunchedEffect(createOpen) { if (createOpen) vm.loadAgentPresets() }
    if (createOpen) {
        var selectedPreset by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { createOpen = false },
            title = { Text(stringResource(R.string.i18n_new_session_2)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                ) {
                    if (state.workspaces.isEmpty()) {
                        Text(stringResource(R.string.i18n_your_default_workspace_will_be_used))
                    } else {
                        state.workspaces.forEach { ws ->
                            TextButton(onClick = { createOpen = false; vm.createSession(ws.workspaceId, selectedPreset) }) {
                                Text(ws.path, maxLines = 2)
                            }
                        }
                    }
                    if (state.agentPresets.isNotEmpty()) {
                        Text(stringResource(R.string.i18n_conversation_type), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                        TextButton(onClick = { selectedPreset = null }) {
                            Text(if (selectedPreset == null) "● Host default" else "Host default")
                        }
                        state.agentPresets.forEach { preset ->
                            TextButton(
                                onClick = { selectedPreset = preset.id },
                                enabled = !preset.broken,
                            ) {
                                val suffix = (if (preset.isDefault) " (host default)" else "") + if (preset.broken) " · unavailable" else ""
                                Text((if (selectedPreset == preset.id) "● " else "") + preset.name + suffix, maxLines = 1)
                            }
                        }
                        state.agentPresets.firstOrNull { it.id == selectedPreset }?.description
                            ?.takeIf { it.isNotBlank() }
                            ?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3) }
                    }
                    var newPath by remember { mutableStateOf("") }
                    OutlinedTextField(
                        value = newPath, onValueChange = { newPath = it },
                        label = { Text(stringResource(R.string.i18n_new_workspace_path_on_host)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    TextButton(
                        onClick = { createOpen = false; vm.createWorkspaceAndSession(newPath, selectedPreset) },
                        enabled = newPath.isNotBlank(),
                    ) { Text(stringResource(R.string.i18n_create_workspace_session)) }
                }
            },
            confirmButton = {
                if (state.workspaces.isEmpty()) TextButton(onClick = { createOpen = false; vm.createSession(null, selectedPreset) }) { Text(stringResource(R.string.i18n_create)) }
                else TextButton(onClick = { createOpen = false }) { Text(stringResource(R.string.common_cancel)) }
            },
            dismissButton = { if (state.workspaces.isNotEmpty()) TextButton(onClick = { createOpen = false; vm.createSession(null, selectedPreset) }) { Text(stringResource(R.string.i18n_default_workspace)) } },
        )
    }
}

@Composable
private fun PrefRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun formatTime(ms: Long): String? {
    if (ms <= 0) return null
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}
