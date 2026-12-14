package com.dshandroid.app.ui.chat

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.ContentBlock
import com.dshandroid.app.data.ParsedBlock
import com.dshandroid.app.data.QuestionAnswer
import com.dshandroid.app.data.contextPressure
import com.dshandroid.app.data.currentPermissionPreset
import com.dshandroid.app.data.goalPhase
import com.dshandroid.app.data.goalText
import com.dshandroid.app.data.parseMessage
import com.dshandroid.app.data.planJson
import com.dshandroid.app.data.todos
import com.dshandroid.app.data.tokenUsageText
import com.dshandroid.app.data.toolCall
import com.dshandroid.app.data.toolResult
import com.dshandroid.app.ui.AppUiState
import com.dshandroid.app.ui.AppViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.contentOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PrettyJson = kotlinx.serialization.json.Json { prettyPrint = true }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(state: AppUiState, vm: AppViewModel, onBack: () -> Unit) {
    val sessionId = state.currentSessionId ?: return
    var menuOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var modelsOpen by remember { mutableStateOf(false) }
    var planOpen by remember { mutableStateOf(false) }
    var presetsManageOpen by remember { mutableStateOf(false) }
    var composerText by remember(sessionId) { mutableStateOf("") }
    var subagentsOpen by remember { mutableStateOf(false) }
    var viewerImage by remember { mutableStateOf<String?>(null) }
    var approvalHistoryOpen by remember { mutableStateOf(false) }
    var inboxOpen by remember { mutableStateOf(false) }
    var opsOpen by remember { mutableStateOf(false) }
    var skillsOpen by remember { mutableStateOf(false) }
    var schedulesOpen by remember { mutableStateOf(false) }
    var markupImage by remember { mutableStateOf<String?>(null) }
    var historyOpen by remember { mutableStateOf(false) }
    var turnDiffOpen by remember { mutableStateOf(false) }
    var permOpen by remember { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    var costOpen by remember { mutableStateOf(false) }
    var contextOpen by remember { mutableStateOf(false) }
    var boardsOpen by remember { mutableStateOf(false) }
    var boardsWorkspaceId by remember(sessionId) { mutableStateOf<String?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Read-aloud (#19): remembered across sessions (engine is per-app), stopped on
    // session switch/backgrounding, shut down when the chat leaves composition.
    val readAloud = remember { ReadAloudController(ctx) }
    DisposableEffect(readAloud) { onDispose { readAloud.shutdown() } }
    DisposableEffect(sessionId, readAloud) {
        readAloud.stop()
        onDispose { readAloud.stop() }
    }
    val readAloudLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(readAloudLifecycleOwner, readAloud) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) readAloud.stop()
        }
        readAloudLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { readAloudLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var navAttentionOpen by remember { mutableStateOf(false) }
    var navPluginsOpen by remember { mutableStateOf(false) }
    var navSettingsOpen by remember { mutableStateOf(false) }
    var explainApproval by remember { mutableStateOf<com.dshandroid.app.data.RealtimeFrame.ApprovalRequested?>(null) }
    var revertAskOpen by remember { mutableStateOf(false) }
    val exportScope = rememberCoroutineScope()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            val bytes = vm.consumeExportBytes()
            if (bytes != null) {
                exportScope.launch(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                }
            }
        } else {
            vm.clearExport()
        }
    }
    LaunchedEffect(state.exportReady) {
        if (state.exportReady) {
            exportLauncher.launch(com.dshandroid.app.data.sessionExportFileName(sessionId))
        }
    }
    // Awareness data derived once per projections change (cheap; projections are small).
    val goalText = remember(state.projections) { state.projections.goalText() }
    val goalPhase = remember(state.projections) { state.projections.goalPhase() }
    val uiTodos = remember(state.projections) { state.projections.todos().map { TodoItemUi(it.text, it.done) } }
    val ctxPressure = remember(state.projections) { state.projections.contextPressure() }
    val planObj = remember(state.projections) { state.projections.planJson() }
    val planSteps = remember(planObj) { extractPlanSteps(planObj) }
    val planTitle = remember(planObj) { extractPlanTitle(planObj) }
    val planBody = remember(planObj) {
        planObj?.let { PrettyJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), it) } ?: ""
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.currentTitle.ifBlank { androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_fallback_title) }, maxLines = 1)
                        val usage = remember(state.projections) { state.projections.tokenUsageText() }
                        if (!usage.isNullOrBlank()) {
                            Text(usage, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                        if (!state.compactionText.isNullOrBlank()) {
                            Text(state.compactionText!!, style = MaterialTheme.typography.bodySmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("‹") } },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Text("⋮") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_rename)) }, onClick = { menuOpen = false; renameOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_models)) }, onClick = { menuOpen = false; vm.loadModels(sessionId); modelsOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_cancel_turn)) }, onClick = { menuOpen = false; vm.cancelTurn(sessionId) })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_fork)) }, onClick = { menuOpen = false; vm.forkSession(sessionId) })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_subagents)) }, onClick = { menuOpen = false; vm.loadSubagents(sessionId); subagentsOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_archive)) }, onClick = { menuOpen = false; vm.archiveSession(sessionId) })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_approval_history)) }, onClick = { menuOpen = false; vm.loadApprovalHistory(); approvalHistoryOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_file_inbox)) }, onClick = { menuOpen = false; vm.loadInbox(); inboxOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_pending_ops)) }, onClick = { menuOpen = false; vm.refreshPendingOps(); opsOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_skills)) }, onClick = { menuOpen = false; vm.loadSkills(); skillsOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_schedules)) }, onClick = { menuOpen = false; vm.loadSchedules(); schedulesOpen = true })
                            DropdownMenuItem(text = { Text("Permission preset") }, onClick = { menuOpen = false; vm.loadPermissionCatalog(); permOpen = true })
                            DropdownMenuItem(text = { Text("Prompt queue") }, onClick = { menuOpen = false; vm.loadQueue(sessionId); queueOpen = true })
                            DropdownMenuItem(text = { Text("Session note") }, onClick = { menuOpen = false; vm.loadSessionNote(sessionId); noteOpen = true })
                            DropdownMenuItem(text = { Text("Session cost") }, onClick = { menuOpen = false; vm.loadSessionCost(sessionId); costOpen = true })
                            DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_context_details)) }, onClick = { menuOpen = false; vm.loadContextDetail(sessionId); contextOpen = true })
                            DropdownMenuItem(text = { Text(if (state.exportLoading) "Exporting…" else "Export session (.zip)") }, onClick = { menuOpen = false; vm.exportSession(sessionId) })
                            DropdownMenuItem(text = { Text("Task board & teams") }, onClick = {
                                menuOpen = false
                                val wsId = boardsWorkspaceId
                                    ?: state.sessions.firstOrNull { it.sessionId == sessionId }?.workspaceId
                                    ?: state.workspaces.firstOrNull()?.workspaceId
                                boardsWorkspaceId = wsId
                                if (wsId != null) vm.loadBoards(wsId)
                                boardsOpen = true
                            })
                        }
                    }
                },
            )
        },
        bottomBar = {
            BottomNavBar(
                selected = BottomNavDest.SESSIONS,
                pendingAttention = state.pendingApprovals.size + state.pendingQuestions.size,
                onSelect = { dest ->
                    when (dest) {
                        BottomNavDest.SESSIONS -> onBack()
                        BottomNavDest.FILES -> vm.openBrowser()
                        BottomNavDest.ATTENTION -> navAttentionOpen = true
                        BottomNavDest.PLUGINS -> { vm.loadPlugins(); navPluginsOpen = true }
                        BottomNavDest.SETTINGS -> navSettingsOpen = true
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.chatError != null) {
                Text(state.chatError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            if (state.exportLoading) {
                Text("Exporting session…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            }
            state.exportError?.let { err ->
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            }
            state.approvalSummaryError?.let { err ->
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            }
            readAloud.hint?.let { hint ->
                val hintText = androidx.compose.ui.res.stringResource(
                    when (hint) {
                        ReadAloudHint.UNAVAILABLE -> com.dshandroid.app.R.string.read_aloud_unavailable
                        ReadAloudHint.NO_VOICE -> com.dshandroid.app.R.string.read_aloud_no_voice
                        ReadAloudHint.EMPTY -> com.dshandroid.app.R.string.read_aloud_empty
                        ReadAloudHint.FAILED -> com.dshandroid.app.R.string.read_aloud_failed
                    },
                )
                Text(hintText, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            }
            state.downloadFeedback?.let { feedback ->
                Text(feedback, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            }
            state.commandOutcomes.lastOrNull()?.let { outcome ->
                Text(outcome, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            }
            Box(modifier = Modifier.weight(1f)) {
                if (state.loadingHistory && state.events.isEmpty()) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                } else {
                    ChatList(state, vm, sessionId, readAloud, onImageClick = { viewerImage = it }, onTurnChanges = { seq ->
                        vm.loadTurnChanges(sessionId, seq); turnDiffOpen = true
                    })
                }
            }
            // Pending approvals / questions (above composer, from most recent)
            state.pendingApprovals.values.filter { it.sessionId == sessionId }.forEach { approval ->
                val summaryKey = "$sessionId:${approval.approvalId}"
                ApprovalCard(
                    toolName = approval.toolName ?: "tool",
                    reason = approval.reason,
                    onAllow = { vm.decideApproval(approval.rpcId, sessionId, approval.approvalId, allowed = true) },
                    onReject = { vm.decideApproval(approval.rpcId, sessionId, approval.approvalId, allowed = false) },
                    onExplain = if (com.dshandroid.app.data.isAutoReviewDenial(approval.reason)) {
                        { explainApproval = approval }
                    } else null,
                    summaryText = state.approvalSummaries[summaryKey],
                    summaryLoading = state.approvalSummaryLoadingKey == summaryKey,
                )
            }
            state.pendingQuestions.values.filter { it.sessionId == sessionId }.forEach { q ->
                QuestionCard(q = q, onSubmit = { answers -> vm.answerQuestion(q.rpcId, sessionId, answers) })
            }
            if (state.liveReasoning.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("Reasoning", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = state.liveReasoning.joinToString("") { it.text },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            GoalPlanCards(
                goalText = goalText, goalPhase = goalPhase, todos = uiTodos,
                planTitle = planTitle, planSteps = planSteps, contextPressure = ctxPressure,
                onOpenPlan = { planOpen = true },
                onOpenContext = { vm.loadContextDetail(sessionId); contextOpen = true },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                onGoalAction = { action -> vm.goalAction(action) },
            )
            PresetChips(
                presets = state.presets,
                onPick = { body -> composerText = if (composerText.isBlank()) body else composerText.trimEnd() + "\n" + body },
                onManage = { presetsManageOpen = true },
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            SlashSuggestionRow(
                suggestions = filterSuggestions(state.slashCatalog, composerText),
                onPick = { composerText = "/" + it.command + " " },
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            val atToken = remember(composerText) {
                Regex("(?:^|\\s)@([^\\s@]*)$").find(composerText)?.groupValues?.get(1)
            }
            LaunchedEffect(atToken) {
                if (atToken != null) vm.loadAtMentions(sessionId, atToken) else vm.clearAtMentions()
            }
            if (atToken != null) {
                val matches = state.atMentionSuggestions
                if (matches.isNotEmpty()) {
                    Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                        matches.forEach { suggestion ->
                            TextButton(onClick = {
                                composerText = composerText.substringBeforeLast("@") + suggestion.insertText + " "
                            }) {
                                Text(suggestion.label, maxLines = 1)
                                if (suggestion.detail.isNotBlank()) {
                                    Text(
                                        "  " + suggestion.detail,
                                        maxLines = 1,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val sessionOutbox = state.outboxEntries.filter { it.sessionId == sessionId }
            if (sessionOutbox.isNotEmpty()) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                    sessionOutbox.take(3).forEach { entry ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Queued: ${entry.text.take(60)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1)
                            TextButton(onClick = { vm.discardOutboxEntry(entry.id) }) { Text("✕") }
                        }
                    }
                    OutlinedButton(
                        onClick = { vm.flushOutbox() },
                        enabled = !state.outboxFlushing && !state.sending,
                    ) { Text(if (state.outboxFlushing) "Sending queued…" else "Send queued (${sessionOutbox.size}) now") }
                }
            }
            Composer(
                state = state, text = composerText, onTextChange = { composerText = it },
                onSend = { text, attachments, mode -> vm.send(sessionId, text, attachments, mode) },
                vm = vm, sessionId = sessionId, onOpenBrowser = { vm.openBrowser() },
            )
        }
    }

    if (renameOpen) {
        var title by remember { mutableStateOf(state.currentTitle) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text("Rename session") },
            text = { OutlinedTextField(title, { title = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.renameSession(sessionId, title.trim()); renameOpen = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameOpen = false }) { Text("Cancel") } },
        )
    }
    if (modelsOpen) {
        ModelPickerSheet(
            parsed = state.parsedModels ?: ParsedModels(emptyList(), null, emptyList(), null),
            loading = state.modelsLoading,
            error = state.modelsError,
            onSelect = { option, effort -> vm.selectModel(sessionId, option, effort); modelsOpen = false },
            onDismiss = { modelsOpen = false },
        )
    }
    if (planOpen) {
        PlanReviewSheet(title = planTitle, bodyText = planBody, onDismiss = { planOpen = false })
    }
    if (presetsManageOpen) {
        PresetEditorDialog(
            existing = null,
            onSave = { preset -> vm.savePreset(preset); presetsManageOpen = false },
            onDelete = { preset -> vm.deletePreset(preset); presetsManageOpen = false },
            onDismiss = { presetsManageOpen = false },
        )
    }
    viewerImage?.let { b64 ->
        ImageViewerDialog(base64 = b64, onDismiss = { viewerImage = null }, onMarkup = { markupImage = b64 })
    }
    markupImage?.let { b64 ->
        MarkupEditorDialog(
            base64 = b64,
            onDone = { pngB64 ->
                vm.send(sessionId, "", listOf(ContentBlock.Image("image/png", pngB64, "marked.png")))
                markupImage = null
                viewerImage = null
            },
            onDismiss = { markupImage = null },
        )
    }
    var editingSchedule by remember { mutableStateOf<com.dshandroid.app.data.ScheduleTask?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf<com.dshandroid.app.data.ScheduleTask?>(null) }
    if (schedulesOpen) {
        AlertDialog(
            onDismissRequest = { schedulesOpen = false },
            title = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_schedules)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    state.scheduleFeedback?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    state.schedulesError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.schedulesLoading) Text("Loading schedules…")
                    if (!state.schedulesLoading && state.scheduleTasks.isEmpty() && state.schedulesError == null) {
                        Text("No schedules on this host.")
                    }
                    state.scheduleTasks.forEach { task ->
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(task.title, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            val meta = listOfNotNull(
                                task.status, task.scheduledAt, task.timeZone,
                                if (task.executionActive) "running" else null,
                            ).joinToString(" · ")
                            if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall)
                            task.prompt?.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { vm.loadScheduleHistory(task); historyOpen = true }) { Text("History", maxLines = 1) }
                                TextButton(onClick = { editingSchedule = task; editorOpen = true }, enabled = !state.scheduleSaving) { Text("Edit", maxLines = 1) }
                                TextButton(
                                    onClick = { vm.runSchedule(task) },
                                    enabled = !state.scheduleSaving && !task.executionActive,
                                ) { Text("Run now", maxLines = 1) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (task.status == "active" || task.status == "paused") {
                                    TextButton(onClick = { vm.toggleSchedule(task) }, enabled = !state.scheduleSaving) {
                                        Text(if (task.status == "active") "Pause" else "Resume", maxLines = 1)
                                    }
                                }
                                TextButton(
                                    onClick = { deleteConfirm = task },
                                    enabled = !state.scheduleSaving,
                                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                ) { Text("Delete", maxLines = 1) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.loadSchedules() }) { Text("Refresh") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { editingSchedule = null; editorOpen = true }) { Text("New task") }
                    TextButton(onClick = { schedulesOpen = false }) { Text("Close") }
                }
            },
        )
    }
    if (historyOpen && state.historyTask != null) {
        val page = state.scheduleHistoryPage
        AlertDialog(
            onDismissRequest = { historyOpen = false },
            title = { Text("Delivery history · ${state.historyTask.title}", maxLines = 2) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    state.historyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.historyLoading) Text("Loading deliveries…")
                    if (!state.historyLoading && page?.records.isNullOrEmpty()) Text("No saved deliveries.")
                    page?.records?.forEach { record ->
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            val status = state.deliveryStatuses[record.messageId]
                            Text(
                                when (status) {
                                    null -> "Delivered"
                                    "checking" -> "Delivered · checking execution"
                                    "pending" -> "Delivered · still in inbox"
                                    "running" -> "Running"
                                    "completed" -> "Turn completed"
                                    "aborted" -> "Turn aborted"
                                    "failed" -> "Turn failed or did not complete"
                                    else -> "Delivered · execution unverified"
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                            val sched = record.scheduledAt?.let { formatEpoch(it) }
                            val deliv = record.deliveredAt?.let { formatEpoch(it) }
                            Text("Scheduled: ${sched ?: "?"} · Delivered: ${deliv ?: "?"}", style = MaterialTheme.typography.bodySmall)
                            record.prompt?.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { vm.checkDelivery(record) }) { Text("Check execution", maxLines = 1) }
                                record.targetSessionId?.let { sid ->
                                    TextButton(onClick = { vm.openSession(sid); historyOpen = false; schedulesOpen = false }) {
                                        Text("Open session", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                    page?.let {
                        if (it.partial) Text("Earlier records were pruned or are unavailable.", style = MaterialTheme.typography.bodySmall)
                        if (it.nextBefore != null) {
                            TextButton(onClick = { vm.loadMoreScheduleHistory() }) { Text("Load earlier records") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { historyOpen = false }) { Text("Close") } },
        )
    }
    deleteConfirm?.let { task ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text("Delete automation?") },
            text = { Text("Delete \"${task.title}\" and its saved delivery history? Already delivered messages remain.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteSchedule(task); deleteConfirm = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteConfirm = null }) { Text("Cancel") } },
        )
    }
    if (editorOpen) {
        val task = editingSchedule
        var eTitle by remember(task?.id) { mutableStateOf(task?.title ?: "") }
        var ePrompt by remember(task?.id) { mutableStateOf(task?.prompt ?: "") }
        var eKind by remember(task?.id) { mutableStateOf(task?.kind ?: "at") }
        var eTiming by remember(task?.id) {
            mutableStateOf(
                when (task?.kind) {
                    "at" -> task.scheduledAt ?: ""
                    "after" -> task.afterSeconds?.toString() ?: ""
                    "every" -> task.everySeconds?.toString() ?: ""
                    "daily", "weekly" -> task.time ?: ""
                    "cron" -> task.expression ?: ""
                    "rrule" -> task.rrule ?: ""
                    else -> ""
                },
            )
        }
        var eZone by remember(task?.id) { mutableStateOf(task?.timeZone ?: java.time.ZoneId.systemDefault().id) }
        var eWeekdays by remember(task?.id) { mutableStateOf(task?.weekdays?.joinToString(",") ?: "") }
        var eDest by remember(task?.id) { mutableStateOf(task?.targetKind ?: "new_once") }
        var eSessionId by remember(task?.id) { mutableStateOf(task?.targetSessionId ?: "") }
        var eCwd by remember(task?.id) { mutableStateOf(task?.targetCwd ?: "") }
        AlertDialog(
            onDismissRequest = { editorOpen = false },
            title = { Text(if (task == null) "New automation" else "Edit automation") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(eTitle, { eTitle = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(ePrompt, { ePrompt = it }, label = { Text("Instructions") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                    Text("Trigger", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("at", "after", "every", "daily", "weekly", "cron", "rrule").forEach { k ->
                            TextButton(onClick = { eKind = k }) {
                                Text(if (eKind == k) "● $k" else k)
                            }
                        }
                    }
                    val timingLabel = when (eKind) {
                        "after" -> "Delay in seconds"
                        "every" -> "Interval in seconds (min 60)"
                        "cron" -> "Five-field cron expression"
                        "rrule" -> "DTSTART + RRULE"
                        "at" -> "Date and time (YYYY-MM-DD HH:mm or RFC 3339 with offset)"
                        else -> "Local time (HH:mm)"
                    }
                    OutlinedTextField(eTiming, { eTiming = it }, label = { Text(timingLabel) }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                    if (eKind in listOf("at", "daily", "weekly", "cron")) {
                        OutlinedTextField(eZone, { eZone = it }, label = { Text("IANA time zone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    if (eKind == "weekly") {
                        OutlinedTextField(eWeekdays, { eWeekdays = it }, label = { Text("Weekdays (1=Mon..7=Sun)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Text("Deliver to", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("session" to "Existing session", "new_once" to "New once, reuse", "new" to "New each time").forEach { (v, label) ->
                            TextButton(onClick = { eDest = v }) { Text(if (eDest == v) "● $label" else label) }
                        }
                    }
                    if (eDest == "session") {
                        Text("Session", style = MaterialTheme.typography.labelMedium)
                        state.sessions.take(8).forEach { s ->
                            TextButton(onClick = { eSessionId = s.sessionId }) {
                                Text((if (eSessionId == s.sessionId) "● " else "") + s.title.ifBlank { s.sessionId.take(8) }, maxLines = 1)
                            }
                        }
                    } else {
                        OutlinedTextField(eCwd, { eCwd = it }, label = { Text("Workspace path on host (blank = default)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    state.schedulesError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.saveScheduleEditor(task, eTitle, ePrompt, eKind, eTiming, eZone, eWeekdays, eDest, eSessionId, eCwd)
                        editorOpen = false
                    },
                    enabled = !state.scheduleSaving && eTitle.isNotBlank() && ePrompt.isNotBlank(),
                ) { Text(if (state.scheduleSaving) "Saving…" else "Save to host") }
            },
            dismissButton = { TextButton(onClick = { editorOpen = false }) { Text("Cancel") } },
        )
    }
    if (approvalHistoryOpen) {
        ApprovalHistorySheet(
            rows = state.approvalRows,
            onClear = { vm.clearApprovalHistory() },
            onDismiss = { approvalHistoryOpen = false },
        )
    }
    if (inboxOpen) {
        FileInboxSheet(
            rows = state.inboxRows,
            loading = state.inboxLoading,
            error = state.inboxError,
            onReceive = { vm.receiveInbox(it) },
            onReject = { vm.rejectInbox(it) },
            onRefresh = { vm.loadInbox() },
            onDismiss = { inboxOpen = false },
        )
    }
    if (opsOpen) {
        OperationsSheet(
            rows = state.opRows,
            checkingId = state.checkingOpId,
            onCheck = { vm.checkPendingOp(it.id) },
            onDismiss = { vm.dismissPendingOp(it.id) },
            onRefresh = { vm.refreshPendingOps() },
            onDismissSheet = { opsOpen = false },
        )
    }
    if (skillsOpen) {
        val detail = state.skillDetail
        SkillsSheet(
            rows = state.skillItems.map { SkillRow(it.id, it.name, it.description, it.whenToUse, it.workspace, it.source, it.modelInvocable) },
            loading = state.skillsLoading,
            error = state.skillsError,
            detail = detail?.let {
                SkillDetailUi(
                    content = it.content, truncated = it.truncated,
                    modelInvocable = it.item?.modelInvocable, userInvocable = null,
                    description = it.item?.description, whenToUse = it.item?.whenToUse,
                )
            },
            detailLoading = state.skillDetailLoading,
            detailError = state.skillDetailError,
            onSelect = { row ->
                val item = state.skillItems.firstOrNull { it.id == row.id }
                if (item != null) vm.openSkill(item)
            },
            onBack = { vm.closeSkill() },
            onRefresh = { vm.loadSkills() },
            onDismiss = { skillsOpen = false; vm.closeSkill() },
        )
    }
    if (turnDiffOpen) {
        TurnDiffSheet(
            turnLabel = state.turnChanges?.turn?.let { "Turn $it changes" } ?: "Turn changes",
            files = state.turnChanges?.files?.map { TurnFileRow(it.index, it.path, it.kind) } ?: emptyList(),
            loading = state.turnDiffLoading && state.turnChanges == null,
            error = state.turnDiffError,
            diffText = state.turnDiffText,
            diffLoading = state.turnDiffLoading && state.selectedDiffIndex != null,
            selectedIndex = state.selectedDiffIndex,
            onSelectFile = { row ->
                val seq = state.turnChangesSeq ?: return@TurnDiffSheet
                vm.loadTurnDiff(sessionId, seq, row.index)
            },
            onBackToFiles = { vm.closeTurnDiffFile() },
            onDismiss = { turnDiffOpen = false; vm.clearTurnDiffActionFeedback() },
            onForkFromHere = {
                val seq = state.turnChangesSeq ?: return@TurnDiffSheet
                vm.forkTurnAt(sessionId, seq)
            },
            onAskRevert = { revertAskOpen = true },
            actionFeedback = state.turnDiffActionFeedback,
        )
    }
    if (revertAskOpen) {
        val files = state.turnChanges?.files?.map { it.path } ?: emptyList()
        AlertDialog(
            onDismissRequest = { revertAskOpen = false },
            title = { Text("Ask agent to revert?") },
            text = {
                Text(
                    "This sends a prompt asking the agent to revert the changes from seq " +
                        "${state.turnChangesSeq ?: "?"}" +
                        if (files.isNotEmpty()) ": " + files.take(5).joinToString(", ") else "" +
                        "."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    revertAskOpen = false
                    val seq = state.turnChangesSeq ?: return@TextButton
                    vm.askRevertTurn(sessionId, seq, files)
                }) { Text("Send revert-ask") }
            },
            dismissButton = { TextButton(onClick = { revertAskOpen = false }) { Text("Cancel") } },
        )
    }
    if (subagentsOpen) {
        SubagentsSheet(
            rows = state.subagentRows,
            loading = state.subagentsLoading,
            error = state.subagentsError,
            onInterrupt = { vm.interruptSubagent(sessionId, it.id) },
            onOpen = { vm.openSession(it.id); subagentsOpen = false },
            onRefresh = { vm.loadSubagents(sessionId) },
            onDismiss = { subagentsOpen = false },
        )
    }
    if (state.browserOpen) {
        FileBrowserLite(
            entries = state.browserEntries,
            currentPath = state.browserPath,
            loading = state.browserLoading,
            error = state.browserError,
            onOpenDir = { vm.loadBrowser(it.path) },
            onPickFile = { entry ->
                composerText = if (composerText.isBlank()) entry.path else composerText.trimEnd() + "\n" + entry.path
                vm.closeBrowser()
            },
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
        FsPreviewSheet(
            name = preview?.name ?: "Preview",
            content = preview?.content.orEmpty(),
            sizeBytes = preview?.size,
            loading = state.browserPreviewLoading,
            error = state.browserPreviewError,
            onSave = preview?.let { p -> { vm.downloadBrowserFile(p.path, p.name) } },
            onDismiss = { vm.clearBrowserPreview() },
        )
    }

    // ---------- backlog B3-B25 sheets ----------
    if (permOpen) {
        PermissionPresetsSheet(
            catalog = state.permissionCatalog,
            currentValue = state.projections.currentPermissionPreset(),
            loading = state.permissionLoading,
            error = state.permissionError,
            feedback = state.permissionFeedback,
            onSelect = { value -> vm.setPermissionPreset(sessionId, value) },
            onRefresh = { vm.loadPermissionCatalog() },
            onDismiss = { permOpen = false },
        )
    }
    if (queueOpen) {
        PromptQueueSheet(
            snapshot = state.queueSnapshot,
            loading = state.queueLoading,
            error = state.queueError,
            feedback = state.queueFeedback,
            onSteer = { item -> vm.updateQueueItem(sessionId, item.id, "steer") },
            onRemove = { item -> vm.updateQueueItem(sessionId, item.id, "remove") },
            onEdit = { item, text -> vm.updateQueueItem(sessionId, item.id, "edit", text) },
            onSteerAll = { vm.steerAllQueued(sessionId) },
            onRefresh = { vm.loadQueue(sessionId) },
            onDismiss = { queueOpen = false },
        )
    }
    if (noteOpen) {
        SessionNoteSheet(
            initialText = state.sessionNoteText,
            updatedAt = state.sessionNoteUpdatedAt,
            onSave = { text -> vm.saveSessionNote(sessionId, text) },
            onDismiss = { noteOpen = false },
        )
    }
    if (costOpen) {
        SessionCostSheet(
            cost = state.sessionCost,
            loading = state.costLoading,
            error = state.costError,
            onRefresh = { vm.loadSessionCost(sessionId) },
            onDismiss = { costOpen = false },
        )
    }
    if (contextOpen) {
        ContextDetailSheet(
            detail = state.contextDetail,
            loading = state.contextDetailLoading,
            error = state.contextDetailError,
            stale = state.contextDetailStale,
            onRefresh = { vm.loadContextDetail(sessionId) },
            onDismiss = { contextOpen = false; vm.clearContextDetail() },
        )
    }
    if (boardsOpen) {
        BoardsSheet(
            workspaces = state.workspaces,
            selectedWorkspaceId = boardsWorkspaceId,
            taskBoard = state.taskBoard,
            teamsBoard = state.teamsBoard,
            loading = state.tasksLoading,
            error = state.tasksError,
            onSelectWorkspace = { wsId -> boardsWorkspaceId = wsId; vm.loadBoards(wsId) },
            onRefresh = { boardsWorkspaceId?.let { vm.loadBoards(it) } },
            onOpenSession = { sid -> vm.openSession(sid); boardsOpen = false },
            onDismiss = { boardsOpen = false },
        )
    }
    explainApproval?.let { approval ->
        AlertDialog(
            onDismissRequest = { explainApproval = null },
            title = { Text("Generate AI summary?") },
            text = {
                Text(
                    "This sends the approval's tool name and review reason to the current " +
                        "session model for a short summary. It uses tokens; the full " +
                        "conversation and tool arguments are not sent. The summary is " +
                        "reference only — Allow/Reject are unchanged."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    explainApproval = null
                    vm.explainApproval(sessionId, approval.approvalId, approval.reason)
                }) { Text("Generate") }
            },
            dismissButton = { TextButton(onClick = { explainApproval = null }) { Text("Cancel") } },
        )
    }

    // ---------- bottom-nav sheets ----------
    if (navAttentionOpen) {
        AttentionInboxSheet(
            inbox = vm.attentionInbox(),
            onOpenSession = { sid -> navAttentionOpen = false; vm.openSession(sid); navAttentionOpen = false },
            onDismiss = { navAttentionOpen = false },
        )
    }
    if (navPluginsOpen) {
        PluginsPreflightSheet(
            plugins = state.plugins,
            plan = state.pluginsPreflightPlan,
            loading = state.preflightLoading,
            error = state.preflightError,
            onRun = { action, name, version -> vm.runPluginsPreflight(action, name, version) },
            onDismiss = { navPluginsOpen = false; vm.clearPreflight() },
        )
    }
    if (navSettingsOpen) {
        AlertDialog(
            onDismissRequest = { navSettingsOpen = false },
            title = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.settings_title)) },
            text = {
                Column {
                    val p = state.notifyPrefs
                    ChatPrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_approvals), p.approvals) { vm.setNotifyPrefs(p.copy(approvals = it)) }
                    ChatPrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_questions), p.questions) { vm.setNotifyPrefs(p.copy(questions = it)) }
                    ChatPrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_task_done), p.taskDone) { vm.setNotifyPrefs(p.copy(taskDone = it)) }
                    ChatPrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_silence_fg), p.suppressWhenForeground) { vm.setNotifyPrefs(p.copy(suppressWhenForeground = it)) }
                    ChatPrefRow(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.pref_peaks), p.peaks) { vm.setNotifyPrefs(p.copy(peaks = it)) }
                    val cp = state.composerPrefs
                    ChatPrefRow("Enter sends message", cp.enterToSend) { vm.setComposerPrefs(cp.copy(enterToSend = it)) }
                    ChatPrefRow("Hide tool calls", cp.hideToolCalls) { vm.setComposerPrefs(cp.copy(hideToolCalls = it)) }
                }
            },
            confirmButton = { TextButton(onClick = { navSettingsOpen = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun ChatPrefRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun formatEpoch(ms: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(ms))

private fun extractPlanSteps(plan: kotlinx.serialization.json.JsonObject?): List<String> {
    val arr = plan?.get("steps") as? kotlinx.serialization.json.JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        when (el) {
            is kotlinx.serialization.json.JsonPrimitive -> el.contentOrNull
            is kotlinx.serialization.json.JsonObject ->
                (el["text"] ?: el["title"] ?: el["content"] ?: el["name"])?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }
            else -> null
        }?.takeIf { it.isNotBlank() }
    }
}

private fun extractPlanTitle(plan: kotlinx.serialization.json.JsonObject?): String? =
    listOf("title", "objective", "name", "goal").firstNotNullOfOrNull { key ->
        (plan?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }

@Composable
private fun ChatList(state: AppUiState, vm: AppViewModel, sessionId: String, readAloud: ReadAloudController, onImageClick: (String) -> Unit, onTurnChanges: (Long) -> Unit) {
    val listState = rememberLazyListState()
    // View-layer filter only (ticket #8): cache/history/realtime untouched.
    val visibleEvents = remember(state.events, state.composerPrefs.hideToolCalls) {
        if (state.composerPrefs.hideToolCalls) {
            state.events.filterNot { it.type == "tool/call" || it.type == "tool/result" }
        } else state.events
    }
    val itemCount = visibleEvents.size + if (state.hasMoreHistory) 1 else 0
    LaunchedEffect(visibleEvents.size) {
        if (visibleEvents.isNotEmpty()) listState.animateScrollToItem(itemCount - 1)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.hasMoreHistory) {
            item(key = "older", contentType = "older") {
                OutlinedButton(onClick = { vm.loadOlder() }, modifier = Modifier.fillMaxWidth()) { Text("Load older messages") }
            }
        }
        items(visibleEvents, key = { it.seq }, contentType = { it.type }) { event ->
            EventRow(event = event, state = state, vm = vm, sessionId = sessionId, readAloud = readAloud, onImageClick = onImageClick, onTurnChanges = onTurnChanges)
        }
    }
}

@Composable
private fun EventRow(event: ChatEvent, state: AppUiState, vm: AppViewModel, sessionId: String, readAloud: ReadAloudController, onImageClick: (String) -> Unit, onTurnChanges: (Long) -> Unit) {
    when (event.type) {
        "user/message", "assistant/message", "assistant/attempt" -> {
            val parsed = remember(event.seq) { event.parseMessage() } ?: return
            val isUser = parsed.role == "user" || event.type == "user/message"
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(if (isUser) "You" else "DSH", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    parsed.blocks.forEach { block -> BlockView(block, state, vm, sessionId, onImageClick) }
                    // Read-aloud (#19): finalized assistant replies only; text blocks
                    // only (no reasoning/tool payloads). Explicit tap, never autoplay.
                    if (!isUser && event.type == "assistant/message") {
                        val speechText = remember(event.seq, parsed.blocks) {
                            parsed.blocks.filterIsInstance<ParsedBlock.Text>().joinToString("\n\n") { it.text }
                        }
                        if (speechText.isNotBlank()) {
                            val speakingThis = readAloud.speakingMessageKey == event.seq.toString()
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = {
                                    if (speakingThis) readAloud.stop()
                                    else readAloud.speak(event.seq.toString(), speechText)
                                }) {
                                    Text(
                                        androidx.compose.ui.res.stringResource(
                                            if (speakingThis) com.dshandroid.app.R.string.read_aloud_stop
                                            else com.dshandroid.app.R.string.read_aloud_action,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        "tool/call" -> {
            val tc = remember(event.seq) { event.toolCall() }
            ToolLine(name = tc?.name?.takeIf { it.isNotBlank() } ?: "tool", body = tc?.argumentsJson ?: "", isError = false)
        }
        "tool/result" -> {
            val tr = remember(event.seq) { event.toolResult() }
            ToolLine(name = "result", body = tr?.resultText ?: "", isError = tr?.isError ?: false)
        }
        "turn/end" -> {
            val reason = event.data["reason"]?.toString()?.trim('"') ?: ""
            if (reason.contains("error", ignoreCase = true)) {
                Text("Turn ended with error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        "workspace/changes" -> {
            OutlinedButton(onClick = { onTurnChanges(event.seq) }) { Text("View turn changes") }
        }
        "agent/error" -> Text(
            event.data["message"]?.toString()?.trim('"') ?: "Agent error",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
        else -> Unit // turn/start, usage, projections, etc. are not chat rows
    }
}

@Composable
private fun BlockView(block: ParsedBlock, state: AppUiState, vm: AppViewModel, sessionId: String, onImageClick: (String) -> Unit) {
    when (block) {
        is ParsedBlock.Text -> MarkdownText(block.text)
        is ParsedBlock.Thinking -> {
            var expanded by remember(block.text.hashCode()) { mutableStateOf(false) }
            Column {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "▾ Reasoning" else "▸ Reasoning") }
                if (expanded) Text(block.text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
        is ParsedBlock.ImageInline -> Base64Image(block.base64, onClick = { onImageClick(block.base64) })
        is ParsedBlock.ImageRef -> {
            val b64 = state.attachedImagesBase64[block.ref.attachmentId]
            if (b64 != null) {
                Column {
                    Base64Image(b64, onClick = { onImageClick(b64) })
                    // B21: download the original attachment via /remote/api/session-file.
                    TextButton(onClick = {
                        vm.downloadSessionAttachment(
                            sessionId,
                            block.ref.attachmentId,
                            block.ref.name ?: "image-${block.ref.attachmentId.takeLast(8)}.png",
                        )
                    }) { Text("Save original") }
                }
            } else {
                LaunchedEffect(block.ref.attachmentId) { vm.ensureAttachmentImage(sessionId, block.ref) }
                Text("[image: ${block.ref.name ?: "attachment"}]", style = MaterialTheme.typography.bodySmall)
            }
        }
        is ParsedBlock.FileRef -> Text("[file: ${block.name ?: block.ref.name ?: "attachment"}]", style = MaterialTheme.typography.bodySmall)
        is ParsedBlock.ToolCall -> if (!state.composerPrefs.hideToolCalls) {
            ToolLine(name = block.name, body = block.argumentsJson, isError = false)
        }
        is ParsedBlock.ToolResult -> if (!state.composerPrefs.hideToolCalls) {
            ToolLine(name = "result", body = block.resultText, isError = block.isError)
        }
    }
}

@Composable
private fun Base64Image(base64: String, onClick: (() -> Unit)? = null) {
    val bitmap = remember(base64) {
        try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) { null }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap.asImageBitmap(), contentDescription = "image", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).then(if (onClick != null) Modifier.clickable { onClick() } else Modifier))
    } else {
        Text("[image]", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ToolLine(name: String, body: String, isError: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(name, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            if (body.isNotBlank()) Text(body.take(2000), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}

private fun parseToolCall(event: ChatEvent): Pair<String, String>? {
    val parsed = event.parseMessage() ?: return null
    val tc = parsed.blocks.filterIsInstance<ParsedBlock.ToolCall>().firstOrNull() ?: return null
    return tc.name to tc.argumentsJson
}

private fun parseToolResult(event: ChatEvent): Pair<String, Boolean>? {
    val d = event.data
    val parsed = try { event.parseMessage() } catch (_: Exception) { null }
    val tr = parsed?.blocks?.filterIsInstance<ParsedBlock.ToolResult>()?.firstOrNull()
    if (tr != null) return tr.resultText to tr.isError
    val text = (d["result"] ?: d["output"] ?: d["text"] ?: d["content"])?.toString()?.trim('"') ?: ""
    val isError = d["ok"]?.toString() == "false" || d["isError"]?.toString() == "true"
    return text to isError
}

@Composable
private fun ApprovalCard(
    toolName: String,
    reason: String?,
    onAllow: () -> Unit,
    onReject: () -> Unit,
    onExplain: (() -> Unit)? = null,
    summaryText: String? = null,
    summaryLoading: Boolean = false,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text("Approval: $toolName", fontWeight = FontWeight.Bold)
            if (!reason.isNullOrBlank()) Text(reason, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = onAllow) { Text("Allow once") }
                OutlinedButton(onClick = onReject) { Text("Reject") }
            }
            // B13: on-demand AI summary for auto-review denials only (consent in caller).
            if (onExplain != null) {
                OutlinedButton(onClick = onExplain, enabled = !summaryLoading && summaryText == null, modifier = Modifier.padding(top = 6.dp)) {
                    Text(if (summaryLoading) "Summarizing…" else "Explain (AI summary, uses tokens)")
                }
            }
            summaryText?.let {
                Text("AI summary (reference only): $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun QuestionCard(q: com.dshandroid.app.data.RealtimeFrame.QuestionRequested, onSubmit: (List<QuestionAnswer>) -> Unit) {
    var custom by remember(q.rpcId) { mutableStateOf("") }
    val selections = remember(q.rpcId) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text("Question", fontWeight = FontWeight.Bold)
            q.questions.forEach { question ->
                Text(question.question, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                val selected = selections.value[question.id] ?: emptySet()
                question.options.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        selections.value = selections.value + (question.id to if (question.multiSelect) {
                            if (option.label in selected) selected - option.label else selected + option.label
                        } else setOf(option.label))
                    }) {
                        if (question.multiSelect) Checkbox(checked = option.label in selected, onCheckedChange = null)
                        else RadioButton(selected = option.label in selected, onClick = null)
                        Column {
                            Text(option.label)
                            option.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            OutlinedTextField(value = custom, onValueChange = { custom = it }, label = { Text("Custom answer (optional)") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            Button(
                onClick = {
                    val answers = q.questions.map { question ->
                        QuestionAnswer(id = question.id, selected = (selections.value[question.id] ?: emptySet()).toList(), custom = custom.trim())
                    }
                    onSubmit(answers)
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Submit answer") }
        }
    }
}

@Composable
private fun Composer(
    state: AppUiState,
    text: String,
    onTextChange: (String) -> Unit,
    vm: AppViewModel,
    sessionId: String,
    onOpenBrowser: () -> Unit,
    onSend: (String, List<ContentBlock>, String) -> Unit,
) {
    var attachments by remember(sessionId) { mutableStateOf<List<ContentBlock>>(emptyList()) }
    var preparing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            preparing = true
            scope.launch {
                val prepared = withContext(Dispatchers.IO) { vm.prepareAttachment(uri) }
                preparing = false
                if (prepared != null) attachments = attachments + prepared
            }
        }
    }
    var voiceError by remember { mutableStateOf<String?>(null) }
    val speechLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val words = result.data
                ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            val recognized = words?.firstOrNull()?.trim().orEmpty()
            if (recognized.isNotEmpty()) {
                onTextChange(if (text.isBlank()) recognized else text.trimEnd() + " " + recognized)
            }
        } else if (result.resultCode != android.app.Activity.RESULT_CANCELED) {
            voiceError = "Voice input unavailable"
        }
    }
    fun launchSpeech() {
        val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag())
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak your prompt")
        }
        runCatching { speechLauncher.launch(intent) }
            .onFailure { voiceError = it.message ?: "Speech recognizer unavailable" }
    }
    val micPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchSpeech() else voiceError = "Microphone permission denied"
    }
    Column(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
        voiceError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (attachments.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                attachments.forEachIndexed { idx, att ->
                    val label = when (att) {
                        is ContentBlock.Image -> att.name ?: "image"
                        is ContentBlock.File -> "file"
                        is ContentBlock.Text -> "text"
                    }
                    TextButton(onClick = { attachments = attachments.toMutableList().also { it.removeAt(idx) } }) { Text("$label ✕") }
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            IconButton(onClick = { launcher.launch("*/*") }) { Text("＋") }
            IconButton(onClick = onOpenBrowser) { Text("📁") }
            IconButton(onClick = {
                voiceError = null
                val ctx = vm.getApplication<android.app.Application>()
                if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED
                ) launchSpeech() else micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            }) { Text("🎤") }
            fun sendCurrent(mode: String) {
                val t = text; val a = attachments
                if (t.isNotBlank() || a.isNotEmpty()) { onSend(t, a, mode); onTextChange(""); attachments = emptyList() }
            }
            OutlinedTextField(
                value = text, onValueChange = onTextChange,
                placeholder = { Text(androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.composer_hint)) },
                modifier = Modifier.weight(1f), maxLines = 6,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = if (state.composerPrefs.enterToSend) androidx.compose.ui.text.input.ImeAction.Send else androidx.compose.ui.text.input.ImeAction.Default,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onSend = { if (state.composerPrefs.enterToSend) sendCurrent("queue") },
                ),
            )
            // Tap = queue (default); long-press = steer the running turn now.
            Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    .background(if (!state.sending && !preparing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                    .combinedClickable(
                        enabled = !state.sending && !preparing,
                        onClickLabel = "Send (queue)",
                        onLongClickLabel = "Send now (steer)",
                        onClick = { sendCurrent("queue") },
                        onLongClick = { sendCurrent("steer") },
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    if (state.sending) "…" else "Send",
                    color = if (!state.sending && !preparing) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        if (preparing) Text("Preparing attachment…", style = MaterialTheme.typography.bodySmall)
    }
}
