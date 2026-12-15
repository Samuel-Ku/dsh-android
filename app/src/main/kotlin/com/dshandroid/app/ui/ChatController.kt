package com.dshandroid.app.ui

import com.dshandroid.app.R

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.dshandroid.app.data.AttachmentRef
import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.ContentBlock
import com.dshandroid.app.data.GatewayApi
import com.dshandroid.app.data.goalRefId
import com.dshandroid.app.data.goalRefRevision
import com.dshandroid.app.data.ReasoningBlock
import com.dshandroid.app.data.RealtimeFrame
import com.dshandroid.app.data.OperationsExecutor
import com.dshandroid.app.data.cache.OutboxStore
import com.dshandroid.app.data.cache.SessionCache
import com.dshandroid.app.data.cache.SessionNotesStore
import com.dshandroid.app.ui.chat.FsEntry
import com.dshandroid.app.ui.chat.ModelOption
import com.dshandroid.app.ui.chat.PromptPreset
import com.dshandroid.app.ui.chat.SlashSuggestion
import com.dshandroid.app.ui.chat.parseModelsPayload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Chat-transport section state (Step S3a of the VM split,
 * `plans/next-work-after-1.3.0.md`): the open session's event stream,
 * history/compaction, models+presets+slash catalog, send (+command poll),
 * attachments/outbox, file browser, export and session notes, plus the
 * pending approval/question frame ingestion (decisions land in S3b).
 * Defaults mirror the original `AppUiState` defaults 1:1.
 */
data class ChatSection(
    val currentSessionId: String? = null,
    val currentTitle: String = "",
    val events: List<ChatEvent> = emptyList(),
    val hasMoreHistory: Boolean = false,
    val loadingHistory: Boolean = false,
    val liveReasoning: List<ReasoningBlock> = emptyList(),
    val pendingQuestions: Map<String, RealtimeFrame.QuestionRequested> = emptyMap(),
    val pendingApprovals: Map<String, RealtimeFrame.ApprovalRequested> = emptyMap(),
    val sending: Boolean = false,
    val chatError: String? = null,
    val attachedImagesBase64: Map<String, String> = emptyMap(),
    val projections: JsonObject? = null,
    val modelsJson: JsonObject? = null,
    val parsedModels: com.dshandroid.app.ui.chat.ParsedModels? = null,
    val modelsLoading: Boolean = false,
    val modelsError: String? = null,
    val presets: List<PromptPreset> = emptyList(),
    val slashCatalog: List<SlashSuggestion> = emptyList(),
    val browserOpen: Boolean = false,
    val browserPath: String = "",
    val browserEntries: List<FsEntry> = emptyList(),
    val browserLoading: Boolean = false,
    val browserError: String? = null,
    val browserPreview: com.dshandroid.app.data.FsPreview? = null,
    val browserPreviewLoading: Boolean = false,
    val browserPreviewError: String? = null,
    val downloadFeedback: String? = null,
    val compactionText: String? = null,
    val commandOutcomes: List<String> = emptyList(),
    val outboxEntries: List<com.dshandroid.app.data.cache.OutboxEntry> = emptyList(),
    val outboxFlushing: Boolean = false,
    val exportLoading: Boolean = false,
    val exportReady: Boolean = false,
    val exportError: String? = null,
    val sessionNoteText: String = "",
    val sessionNoteUpdatedAt: Long? = null,
    // Step S3b: decision-zone state (answers, queue, permissions, subagents,
    // turn diff, inbox, ops receipts) — defaults mirror AppUiState 1:1.
    val approvalRows: List<com.dshandroid.app.ui.chat.ApprovalRow> = emptyList(),
    val approvalSummaries: Map<String, String> = emptyMap(),
    val approvalSummaryLoadingKey: String? = null,
    val approvalSummaryError: String? = null,
    val permissionCatalog: com.dshandroid.app.data.PermissionCatalog? = null,
    val permissionLoading: Boolean = false,
    val permissionError: String? = null,
    val permissionFeedback: String? = null,
    val queueSnapshot: com.dshandroid.app.data.QueueSnapshot? = null,
    val queueLoading: Boolean = false,
    val queueError: String? = null,
    val queueFeedback: String? = null,
    val subagentRows: List<com.dshandroid.app.ui.chat.SubagentRow> = emptyList(),
    val subagentsLoading: Boolean = false,
    val subagentsError: String? = null,
    val turnChanges: com.dshandroid.app.data.TurnChanges? = null,
    val turnChangesSeq: Long? = null,
    val turnDiffText: String? = null,
    val turnDiffLoading: Boolean = false,
    val turnDiffError: String? = null,
    val selectedDiffIndex: Int? = null,
    val turnDiffActionFeedback: String? = null,
    val inboxRows: List<com.dshandroid.app.ui.chat.InboxRow> = emptyList(),
    val inboxLoading: Boolean = false,
    val inboxError: String? = null,
    val opRows: List<com.dshandroid.app.ui.chat.OpRow> = emptyList(),
    val checkingOpId: String? = null,
    // Step S4b: composer @-resolution state (ticket 13).
    val atRefEntries: List<com.dshandroid.app.data.FsEntryData> = emptyList(),
    val atRefsSessionId: String? = null,
    val atMentionSuggestions: List<com.dshandroid.app.data.AtMentionSuggestion> = emptyList(),
    val atMentionQuery: String? = null,
    val atMentionSessionId: String? = null,
)

/** Rest-side session facts the chat transport seeds from (title/cwd/projections still live in the facade's sessions list until S4b). */
data class ChatSessionSeed(
    val title: String = "",
    val cwd: String? = null,
    val projections: JsonObject? = null,
)

/** Overlays the Chat section onto the facade state (one combine step in [AppViewModel]). */
internal fun AppUiState.withChatSection(s: ChatSection): AppUiState = copy(
    currentSessionId = s.currentSessionId,
    currentTitle = s.currentTitle,
    events = s.events,
    hasMoreHistory = s.hasMoreHistory,
    loadingHistory = s.loadingHistory,
    liveReasoning = s.liveReasoning,
    pendingQuestions = s.pendingQuestions,
    pendingApprovals = s.pendingApprovals,
    sending = s.sending,
    chatError = s.chatError,
    attachedImagesBase64 = s.attachedImagesBase64,
    projections = s.projections,
    modelsJson = s.modelsJson,
    parsedModels = s.parsedModels,
    modelsLoading = s.modelsLoading,
    modelsError = s.modelsError,
    presets = s.presets,
    slashCatalog = s.slashCatalog,
    browserOpen = s.browserOpen,
    browserPath = s.browserPath,
    browserEntries = s.browserEntries,
    browserLoading = s.browserLoading,
    browserError = s.browserError,
    browserPreview = s.browserPreview,
    browserPreviewLoading = s.browserPreviewLoading,
    browserPreviewError = s.browserPreviewError,
    downloadFeedback = s.downloadFeedback,
    compactionText = s.compactionText,
    commandOutcomes = s.commandOutcomes,
    outboxEntries = s.outboxEntries,
    outboxFlushing = s.outboxFlushing,
    exportLoading = s.exportLoading,
    exportReady = s.exportReady,
    exportError = s.exportError,
    sessionNoteText = s.sessionNoteText,
    sessionNoteUpdatedAt = s.sessionNoteUpdatedAt,
    approvalRows = s.approvalRows,
    approvalSummaries = s.approvalSummaries,
    approvalSummaryLoadingKey = s.approvalSummaryLoadingKey,
    approvalSummaryError = s.approvalSummaryError,
    permissionCatalog = s.permissionCatalog,
    permissionLoading = s.permissionLoading,
    permissionError = s.permissionError,
    permissionFeedback = s.permissionFeedback,
    queueSnapshot = s.queueSnapshot,
    queueLoading = s.queueLoading,
    queueError = s.queueError,
    queueFeedback = s.queueFeedback,
    subagentRows = s.subagentRows,
    subagentsLoading = s.subagentsLoading,
    subagentsError = s.subagentsError,
    turnChanges = s.turnChanges,
    turnChangesSeq = s.turnChangesSeq,
    turnDiffText = s.turnDiffText,
    turnDiffLoading = s.turnDiffLoading,
    turnDiffError = s.turnDiffError,
    selectedDiffIndex = s.selectedDiffIndex,
    turnDiffActionFeedback = s.turnDiffActionFeedback,
    inboxRows = s.inboxRows,
    inboxLoading = s.inboxLoading,
    inboxError = s.inboxError,
    opRows = s.opRows,
    checkingOpId = s.checkingOpId,
    atRefEntries = s.atRefEntries,
    atRefsSessionId = s.atRefsSessionId,
    atMentionSuggestions = s.atMentionSuggestions,
    atMentionQuery = s.atMentionQuery,
    atMentionSessionId = s.atMentionSessionId,
)

private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String =
    if (isString) content else content

/**
 * Step S3a extraction (see `plans/next-work-after-1.3.0.md` pinned
 * architecture): owns chat-transport logic 1:1 from the former
 * `AppViewModel` bodies. The gateway client is read through
 * [clientProvider] on every call; the scope is the VM-owned
 * `viewModelScope`. Decision-zone methods (approvals/questions answers,
 * queue, permissions, subagents, turn-diff, inbox, ops) move in S3b.
 */
class ChatController(
    private val clientProvider: () -> GatewayApi?,
    private val scope: CoroutineScope,
    private val contextProvider: () -> Context,
    private val localize: MessageLocalizer = MessageLocalizer { id, args -> contextProvider().getString(id, *args) },
    private val cache: SessionCache,
    // PresetsStore is Context-bound (SharedPreferences); provider lambdas keep
    // the controller unit-testable without an Android runtime.
    private val presetsLoader: () -> List<PromptPreset>,
    private val presetsSaver: (PromptPreset) -> List<PromptPreset>,
    private val presetsDeleter: (PromptPreset) -> List<PromptPreset>,
    private val outboxStore: OutboxStore,
    private val sessionNotesStore: SessionNotesStore,
    private val opsExecutorProvider: () -> OperationsExecutor?,
    private val sessionSeedProvider: (String) -> ChatSessionSeed?,
    private val onLeaveSession: (sessionId: String, title: String) -> Unit,
    private val onRefreshSessions: () -> Unit,
    private val onRefreshPendingOps: () -> Unit,
    // Step S3b decision-zone dependencies.
    private val journal: com.dshandroid.app.data.cache.ApprovalJournal,
    private val opsJournal: com.dshandroid.app.data.cache.OperationsJournal,
    // ConfigStore is Context-bound (SharedPreferences); inbox key via provider.
    private val inboxKeyProvider: () -> String,
    private val onSessionsError: (String?) -> Unit,
) {
    private val _section = MutableStateFlow(ChatSection())
    val state: StateFlow<ChatSection> = _section.asStateFlow()

    /** Disconnect semantics (Step S4a): back to section defaults. */
    fun reset() {
        _section.value = ChatSection()
    }

    private var commandPollJob: Job? = null
    private var atMentionJob: Job? = null
    private var pendingExportBytes: ByteArray? = null
    // Legacy assistant/chunk reasoning accumulation keyed by turn:step:index
    private val legacyReasoning = LinkedHashMap<String, ReasoningBlock>()

    fun loadModels(sessionId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(modelsLoading = true, modelsError = null) }
        scope.launch {
            runCatching { c.listModels(sessionId) }
                .onSuccess { raw ->
                    _section.update { s -> s.copy(modelsJson = raw, parsedModels = parseModelsPayload(raw), modelsLoading = false) }
                }
                .onFailure { e -> _section.update { it.copy(modelsLoading = false, modelsError = e.message ?: localize(R.string.i18n_msg_models_unavailable)) } }
        }
    }

    fun selectModel(sessionId: String, option: ModelOption, effort: String?) {
        val c = clientProvider() ?: return
        _section.update { it.copy(modelsLoading = true, modelsError = null) }
        scope.launch {
            try {
                val selection = kotlinx.serialization.json.buildJsonObject {
                    put("sessionId", kotlinx.serialization.json.JsonPrimitive(sessionId))
                    option.provider?.let { put("provider", kotlinx.serialization.json.JsonPrimitive(it)) }
                    put("model", kotlinx.serialization.json.JsonPrimitive(option.id))
                    effort?.let { put("reasoningEffort", kotlinx.serialization.json.JsonPrimitive(it)) }
                }
                c.selectModel(sessionId, selection)
                loadModels(sessionId)
            } catch (e: Exception) {
                _section.update { it.copy(modelsLoading = false, modelsError = e.message ?: localize(R.string.i18n_msg_switch_failed)) }
            }
        }
    }

    // ---------- presets / slash catalog / file browser ----------

    fun loadPresets() {
        scope.launch(Dispatchers.IO) {
            val list = presetsLoader()
            _section.update { it.copy(presets = list) }
        }
    }

    fun savePreset(preset: PromptPreset) {
        scope.launch(Dispatchers.IO) {
            val list = presetsSaver(preset)
            _section.update { it.copy(presets = list) }
        }
    }

    fun deletePreset(preset: PromptPreset) {
        scope.launch(Dispatchers.IO) {
            val list = presetsDeleter(preset)
            _section.update { it.copy(presets = list) }
        }
    }

    fun loadSlashCatalog(sessionId: String) {
        val c = clientProvider() ?: return
        scope.launch {
            val statics = listOf("help", "compact", "clear", "model", "plan", "status")
                .map { SlashSuggestion(command = it, hint = null, source = "command") }
            val skills = runCatching {
                c.listSkills(sessionId).map { SlashSuggestion(command = it.name, hint = it.description, source = "skill") }
            }.getOrDefault(emptyList())
            _section.update { it.copy(slashCatalog = statics + skills) }
        }
    }

    fun openBrowser() {
        val cwd = _section.value.currentSessionId?.let { sessionSeedProvider(it)?.cwd }
        _section.update { it.copy(browserOpen = true) }
        loadBrowser(cwd)
    }

    fun closeBrowser() { _section.update { it.copy(browserOpen = false, browserError = null) } }

    fun loadBrowser(path: String?) {
        val c = clientProvider() ?: return
        _section.update { it.copy(browserLoading = true, browserError = null) }
        scope.launch {
            runCatching { c.fsList(path) }
                .onSuccess { res ->
                    _section.update { s ->
                        s.copy(
                            browserLoading = false, browserPath = res.path,
                            browserEntries = res.entries.map { FsEntry(it.name, it.path, it.isDir, it.sizeBytes) },
                        )
                    }
                }
                .onFailure { e -> _section.update { it.copy(browserLoading = false, browserError = e.message ?: localize(R.string.i18n_msg_list_failed)) } }
        }
    }

    // ---------- chat ----------

    /**
     * Best-effort compaction line for the open session (ticket #10). Like
     * the web client, compaction state rides the command-status operation;
     * any failure or missing operation reads as "unknown" (still shown,
     * so the wiring is visible), never a fabricated state.
     */
    fun loadCompaction(sessionId: String) {
        val c = clientProvider() ?: return
        scope.launch {
            val op = runCatching {
                withContext(Dispatchers.IO) { c.commandStatus(sessionId) }
            }.getOrNull()
            val text = com.dshandroid.app.data.compactionStatusText(op)
            _section.update { s -> if (s.currentSessionId == sessionId) s.copy(compactionText = text) else s }
        }
    }

    fun openSession(sessionId: String) {
        val c = clientProvider() ?: return
        // Leaving the previous session by switching writes its handoff
        // pointer too (same leave-semantics as closeSession); re-opening the
        // already-current session writes nothing.
        val previousId = _section.value.currentSessionId
        if (!previousId.isNullOrBlank() && previousId != sessionId) {
            val previousTitle = _section.value.currentTitle.ifBlank {
                sessionSeedProvider(previousId)?.title.orEmpty()
            }
            onLeaveSession(previousId, previousTitle)
        }
        commandPollJob?.cancel()
        legacyReasoning.clear()
        val seed = sessionSeedProvider(sessionId)
        _section.update {
            it.copy(
                currentSessionId = sessionId,
                currentTitle = seed?.title ?: "",
                events = emptyList(), loadingHistory = true, liveReasoning = emptyList(),
                pendingQuestions = it.pendingQuestions.filterValues { q -> q.sessionId == sessionId },
                pendingApprovals = it.pendingApprovals.filterValues { a -> a.sessionId == sessionId },
                chatError = null, modelsJson = null, parsedModels = null, modelsError = null,
                projections = seed?.projections,
                browserOpen = false,
                compactionText = null,
            )
        }
        loadCompaction(sessionId)
        loadPresets()
        loadSlashCatalog(sessionId)
        // Instant offline open from cache, then network truth merges over it.
        scope.launch(Dispatchers.IO) {
            val cached = cache.loadEvents(sessionId)
            if (cached.isNotEmpty()) {
                _section.update { s ->
                    if (s.currentSessionId == sessionId && s.events.isEmpty()) s.copy(events = cached, loadingHistory = false) else s
                }
            }
        }
        scope.launch {
            try {
                val page = c.history(sessionId, maxMessages = 60)
                withContext(Dispatchers.IO) { cache.appendEvents(sessionId, page.events) }
                _section.update { s ->
                    if (s.currentSessionId != sessionId) s else s.copy(
                        events = (s.events + page.events).distinctBy { it.seq }.sortedBy { it.seq },
                        hasMoreHistory = page.hasMore,
                        liveReasoning = page.partialReasoning,
                        projections = page.projections ?: s.projections,
                        loadingHistory = false,
                    )
                }
            } catch (e: Exception) {
                _section.update { if (it.currentSessionId == sessionId) it.copy(loadingHistory = false, chatError = e.message) else it }
            }
        }
    }

    fun loadOlder() {
        val s = _section.value
        val c = clientProvider() ?: return
        val sessionId = s.currentSessionId ?: return
        if (!s.hasMoreHistory || s.events.isEmpty()) return
        val before = s.events.first().seq
        scope.launch {
            runCatching { c.history(sessionId, maxMessages = 60, beforeSeq = before) }.onSuccess { page ->
                scope.launch(Dispatchers.IO) { cache.appendEvents(sessionId, page.events) }
                _section.update { cur ->
                    val merged = (page.events + cur.events).distinctBy { it.seq }.sortedBy { it.seq }
                    cur.copy(events = merged, hasMoreHistory = page.hasMore)
                }
            }
        }
    }

    fun closeSession() {
        // spec #20 ticket 18: leaving a session writes the handoff pointer
        // (reference semantics — PUT on leave, not on open). Silent best-effort.
        val leavingId = _section.value.currentSessionId
        val leavingTitle = _section.value.currentTitle.ifBlank {
            leavingId?.let { sessionSeedProvider(it)?.title }.orEmpty()
        }
        if (!leavingId.isNullOrBlank()) onLeaveSession(leavingId, leavingTitle)
        _section.update { it.copy(currentSessionId = null, events = emptyList(), liveReasoning = emptyList()) }
    }

    /** Prepare an attachment picked in UI: images inline base64, other files via /fs/upload receipt. */
    fun prepareAttachment(uri: Uri): ContentBlock? {
        val c = clientProvider() ?: return null
        return try {
            val resolver = contextProvider().contentResolver
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val name = queryDisplayName(uri) ?: "file"
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (mime.startsWith("image/")) {
                ContentBlock.Image(mediaType = mime, base64 = Base64.encodeToString(bytes, Base64.NO_WRAP), name = name)
            } else {
                val sessionId = _section.value.currentSessionId ?: return null
                val receipt = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                    c.uploadChatFile(sessionId, name, bytes.size.toLong()) { bytes.inputStream() }
                }
                ContentBlock.File(receiptId = receipt)
            }
        } catch (e: Exception) {
            _section.update { it.copy(chatError = localize(R.string.i18n_msg_attachment_failed, e.message.orEmpty())) }
            null
        }
    }

    /**
     * Bounded read-only polling of an accepted async slash command
     * (ticket #11). Never re-submits the command; stops on terminal state,
     * attempt/duration budget, or session switch. Outcome lands as one
     * chat entry in [ChatSection.commandOutcomes].
     */
    /** Also used by the VM's permission-preset switch until decisions move in S3b. */
    fun startCommandPoll(
        sessionId: String,
        command: String,
        submitted: com.dshandroid.app.data.CommandOperation,
    ) {
        val c = clientProvider() ?: return
        commandPollJob?.cancel()
        commandPollJob = scope.launch {
            var attempt = 0
            val startedAt = System.currentTimeMillis()
            var lastPhase = com.dshandroid.app.data.CommandPhase.RUNNING
            var lastMessage: String? = submitted.message
            var timedOut = true
            while (attempt < com.dshandroid.app.data.COMMAND_POLL_MAX_ATTEMPTS &&
                System.currentTimeMillis() - startedAt < com.dshandroid.app.data.COMMAND_POLL_MAX_DURATION_MS
            ) {
                kotlinx.coroutines.delay(com.dshandroid.app.data.commandPollDelayMs(attempt))
                if (_section.value.currentSessionId != sessionId) return@launch
                val op = runCatching {
                    withContext(Dispatchers.IO) { c.commandStatus(sessionId) }
                }.getOrNull()
                val verdict = com.dshandroid.app.data.verdictFor(op, submitted.id, submitted.startedAt)
                lastPhase = verdict.phase
                lastMessage = op?.message ?: lastMessage
                if (verdict.decision == com.dshandroid.app.data.PollDecision.STOP) {
                    timedOut = false
                    break
                }
                attempt++
            }
            if (_section.value.currentSessionId != sessionId) return@launch
            val text = com.dshandroid.app.data.commandOutcomeText(command, lastPhase, lastMessage, timedOut = timedOut)
            _section.update { it.copy(commandOutcomes = (it.commandOutcomes + text).takeLast(20)) }
        }
    }

    fun send(sessionId: String, text: String, attachments: List<ContentBlock>, mode: String = "queue") {
        val c = clientProvider() ?: return
        _section.update { it.copy(sending = true, chatError = null) }
        scope.launch {
            try {
                val trimmed = text.trim()
                if (trimmed.startsWith("/") && attachments.isEmpty()) {
                    val submit = c.sendCommand(sessionId, trimmed)
                    val op = submit.operation
                    if (submit.accepted && op != null) {
                        startCommandPoll(sessionId, trimmed, op)
                    }
                } else {
                    val content = mutableListOf<ContentBlock>()
                    attachments.forEach { content += it }
                    if (trimmed.isNotEmpty()) content += ContentBlock.Text(trimmed)
                    if (content.isEmpty()) return@launch
                    val exec = opsExecutorProvider()
                    if (runCatching { c.operationsSupported() }.getOrDefault(false) && exec != null) {
                        val payload = promptPayload(sessionId, content, mode)
                        exec.execute("session.prompt", payload, sessionId)
                    } else {
                        c.prompt(sessionId, content, mode)
                    }
                    // Delivered: drop any queued copy of the same text for this session.
                    withContext(Dispatchers.IO) {
                        outboxStore.load().filter { it.sessionId == sessionId && it.text == trimmed }
                            .forEach { outboxStore.remove(it.id) }
                    }
                    reloadOutbox()
                }
            } catch (e: com.dshandroid.app.data.OperationsPendingException) {
                onRefreshPendingOps()
                _section.update {
                    it.copy(chatError = localize(R.string.i18n_msg_result_unconfirmed, e.operationId))
                }
            } catch (e: Exception) {
                // Never auto-retry a prompt blindly: it may already have been delivered.
                // Text-only prompts that failed on the network go to the offline
                // outbox instead; flush replays them through the receipts executor
                // (intent dedupe) so a prompt that actually landed is not resent.
                val trimmedText = text.trim()
                val networkish = e is java.io.IOException ||
                    (e is com.dshandroid.app.data.GatewayException && (e.httpStatus == null || e.httpStatus >= 500)) ||
                    (e.message?.contains("timeout", ignoreCase = true) == true) ||
                    (e.message?.contains("connect", ignoreCase = true) == true)
                if (networkish && attachments.isEmpty() && trimmedText.isNotEmpty() && !trimmedText.startsWith("/")) {
                    val queued = withContext(Dispatchers.IO) {
                        outboxStore.append(
                            com.dshandroid.app.data.cache.OutboxEntry(
                                id = java.util.UUID.randomUUID().toString(),
                                sessionId = sessionId, text = trimmedText,
                                createdAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    reloadOutbox()
                    _section.update {
                        it.copy(chatError = if (queued) localize(R.string.i18n_msg_no_connection_outbox) else (e.message ?: localize(R.string.i18n_msg_send_failed)))
                    }
                } else {
                    _section.update { it.copy(chatError = e.message ?: localize(R.string.i18n_msg_send_failed)) }
                }
            } finally {
                _section.update { it.copy(sending = false) }
            }
        }
    }

    fun ensureAttachmentImage(sessionId: String, ref: AttachmentRef) {
        if (_section.value.attachedImagesBase64.containsKey(ref.attachmentId)) return
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.attachmentBase64(sessionId, ref) }.onSuccess { b64 ->
                if (b64 != null) _section.update { it.copy(attachedImagesBase64 = it.attachedImagesBase64 + (ref.attachmentId to b64)) }
            }
        }
    }

    // ---------- outbox ----------

    fun reloadOutbox() {
        scope.launch(Dispatchers.IO) {
            val entries = outboxStore.load()
            _section.update { it.copy(outboxEntries = entries) }
        }
    }

    fun flushOutbox() {
        if (_section.value.outboxFlushing) return
        val c = clientProvider() ?: return
        _section.update { it.copy(outboxFlushing = true) }
        scope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { outboxStore.load() }
                for (entry in entries) {
                    try {
                        val content = listOf(ContentBlock.Text(entry.text))
                        val exec = opsExecutorProvider()
                        if (runCatching { c.operationsSupported() }.getOrDefault(false) && exec != null) {
                            exec.execute("session.prompt", promptPayload(entry.sessionId, content), entry.sessionId)
                        } else {
                            c.prompt(entry.sessionId, content)
                        }
                        withContext(Dispatchers.IO) { outboxStore.remove(entry.id) }
                    } catch (e: com.dshandroid.app.data.OperationsPendingException) {
                        // Receipts journal now tracks this write; drop the outbox copy and stop.
                        onRefreshPendingOps()
                        withContext(Dispatchers.IO) { outboxStore.remove(entry.id) }
                        break
                    } catch (e: Exception) {
                        break // head-of-line: keep order, retry on next reconnect/manual flush
                    }
                }
                reloadOutbox()
            } finally {
                _section.update { it.copy(outboxFlushing = false) }
            }
        }
    }

    fun discardOutboxEntry(id: String) {
        scope.launch(Dispatchers.IO) {
            outboxStore.remove(id)
            reloadOutbox()
        }
    }

    // ---------- export ----------

    fun exportSession(sessionId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(exportLoading = true, exportError = null, exportReady = false) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.exportSession(sessionId) } }
                .onSuccess { bytes ->
                    pendingExportBytes = bytes
                    _section.update { it.copy(exportLoading = false, exportReady = true) }
                }
                .onFailure { e ->
                    _section.update { it.copy(exportLoading = false, exportError = e.message ?: localize(R.string.i18n_msg_export_failed)) }
                }
        }
    }

    /** Hands the downloaded export bytes to the UI saver and clears the buffer. */
    fun consumeExportBytes(): ByteArray? {
        val bytes = pendingExportBytes
        pendingExportBytes = null
        _section.update { it.copy(exportReady = false) }
        return bytes
    }

    fun clearExport() {
        pendingExportBytes = null
        _section.update { it.copy(exportReady = false, exportError = null) }
    }

    // ---------- browser mutations / downloads ----------

    fun createBrowserFolder(name: String) {
        val c = clientProvider() ?: return
        val parent = _section.value.browserPath
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.fsMkdir(parent, name.trim()) } }
                .onSuccess { loadBrowser(parent) }
                .onFailure { e -> _section.update { it.copy(browserError = e.message ?: localize(R.string.i18n_msg_create_folder_failed)) } }
        }
    }

    /** B16: loads a text preview for a browser file. */
    fun loadBrowserPreview(path: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(browserPreviewLoading = true, browserPreviewError = null, browserPreview = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.fsPreview(path) } }
                .onSuccess { preview -> _section.update { it.copy(browserPreview = preview, browserPreviewLoading = false) } }
                .onFailure { e ->
                    _section.update { it.copy(browserPreviewLoading = false, browserPreviewError = e.message ?: localize(R.string.i18n_msg_preview_unavailable)) }
                }
        }
    }

    fun clearBrowserPreview() {
        _section.update { it.copy(browserPreview = null, browserPreviewError = null, browserPreviewLoading = false) }
    }

    /** B16/B21: saves a host file (preview target) to system Downloads. */
    fun downloadBrowserFile(path: String, name: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(downloadFeedback = null) }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = c.fsFile(path)
                    saveToDownloads(name, bytes)
                }
            }.onSuccess { _section.update { it.copy(downloadFeedback = localize(R.string.i18n_msg_saved_to_downloads, name)) } }
                .onFailure { e -> _section.update { it.copy(downloadFeedback = e.message ?: localize(R.string.i18n_msg_download_failed)) } }
        }
    }

    /** B21: saves a session attachment (image block) to system Downloads. */
    fun downloadSessionAttachment(sessionId: String, attachmentId: String, fileName: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(downloadFeedback = null) }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = c.sessionFile(sessionId, attachmentId)
                    saveToDownloads(fileName, bytes)
                }
            }.onSuccess { _section.update { it.copy(downloadFeedback = localize(R.string.i18n_msg_saved_to_downloads, fileName)) } }
                .onFailure { e -> _section.update { it.copy(downloadFeedback = e.message ?: localize(R.string.i18n_msg_download_failed)) } }
        }
    }

    fun clearDownloadFeedback() = _section.update { it.copy(downloadFeedback = null) }

    /** Shared by the VM's inbox-receive path until it moves in S3b. */
    fun saveToDownloads(fileName: String, bytes: ByteArray) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contextProvider().contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException(localize(R.string.i18n_msg_downloads_insert_failed))
            contextProvider().contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException(localize(R.string.i18n_msg_downloads_open_failed))
        } else {
            @Suppress("DEPRECATION")
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            java.io.File(dir, fileName).writeBytes(bytes)
        }
    }

    // ---------- session note ----------

    fun loadSessionNote(sessionId: String) {
        scope.launch(Dispatchers.IO) {
            val note = sessionNotesStore.load(sessionId)
            _section.update {
                it.copy(
                    sessionNoteText = note?.text.orEmpty(),
                    sessionNoteUpdatedAt = note?.updatedAt?.takeIf { v -> v > 0 },
                )
            }
        }
    }

    /** B11: saves (or clears, when blank) the device-local session note. */
    fun saveSessionNote(sessionId: String, text: String) {
        _section.update { it.copy(sessionNoteText = text) }
        scope.launch(Dispatchers.IO) {
            sessionNotesStore.save(sessionId, text)
            val note = sessionNotesStore.load(sessionId)
            _section.update { it.copy(sessionNoteUpdatedAt = note?.updatedAt?.takeIf { v -> v > 0 }) }
        }
    }

    // ---------- decisions: approvals / questions (Step S3b) ----------

    fun answerQuestion(rpcId: String, sessionId: String, answers: List<com.dshandroid.app.data.QuestionAnswer>) {
        val c = clientProvider() ?: return
        _section.update { it.copy(pendingQuestions = it.pendingQuestions - rpcId) }
        val detail = answers.joinToString("; ") {
            (it.selected + listOfNotNull(it.custom.takeIf { s -> s.isNotBlank() })).joinToString(", ")
        }
        scope.launch(Dispatchers.IO) {
            journal.append(com.dshandroid.app.data.cache.ApprovalRecord(System.currentTimeMillis(), sessionId, "question", null, "answered", detail.take(600)))
        }
        scope.launch {
            runCatching { c.respondQuestion(rpcId, sessionId, answers) }
                .onFailure { e -> _section.update { it.copy(chatError = e.message) } }
        }
    }

    fun decideApproval(rpcId: String, sessionId: String, approvalId: String, allowed: Boolean) {
        val c = clientProvider() ?: return
        val toolName = _section.value.pendingApprovals[rpcId]?.toolName
        _section.update { it.copy(pendingApprovals = it.pendingApprovals - rpcId) }
        scope.launch(Dispatchers.IO) {
            journal.append(com.dshandroid.app.data.cache.ApprovalRecord(System.currentTimeMillis(), sessionId, "approval", toolName, if (allowed) "allowed-once" else "rejected", null))
        }
        scope.launch {
            runCatching { c.respondApproval(rpcId, sessionId, approvalId, allowed) }
                .onFailure { e -> _section.update { it.copy(chatError = e.message) } }
        }
    }

    fun loadApprovalHistory() {
        scope.launch(Dispatchers.IO) {
            val rows = journal.load().map { com.dshandroid.app.ui.chat.ApprovalRow(it.ts, it.sessionId, it.kind, it.toolName, it.outcome, it.detail) }
            _section.update { it.copy(approvalRows = rows) }
        }
    }

    fun clearApprovalHistory() {
        scope.launch(Dispatchers.IO) {
            journal.clear()
            _section.update { it.copy(approvalRows = emptyList()) }
        }
    }

    /** B13: on-demand AI summary for an auto-review-denied approval (consent-gated in UI). */
    fun explainApproval(sessionId: String, approvalId: String, reason: String?) {
        val c = clientProvider() ?: return
        val key = "$sessionId:$approvalId"
        if (!com.dshandroid.app.data.isAutoReviewDenial(reason)) {
            _section.update { it.copy(approvalSummaryError = localize(R.string.i18n_msg_ai_summary_only_denials)) }
            return
        }
        _section.update { it.copy(approvalSummaryLoadingKey = key, approvalSummaryError = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.approvalSummary(sessionId, approvalId, null) } }
                .onSuccess { summary ->
                    _section.update {
                        it.copy(
                            approvalSummaryLoadingKey = null,
                            approvalSummaries = if (summary == null) it.approvalSummaries
                            else it.approvalSummaries + (key to summary),
                        )
                    }
                }
                .onFailure { e ->
                    _section.update {
                        it.copy(
                            approvalSummaryLoadingKey = null,
                            approvalSummaryError = localize(R.string.i18n_msg_cost_tokens_suffix, e.message ?: localize(R.string.i18n_msg_summary_unavailable)),
                        )
                    }
                }
        }
    }

    // ---------- decisions: operations receipts ----------

    fun refreshPendingOps() {
        scope.launch(Dispatchers.IO) {
            val rows = opsJournal.loadActive(System.currentTimeMillis())
                .map { com.dshandroid.app.ui.chat.OpRow(it.id, it.method, it.sessionId, it.createdAt, it.phase, it.receiptMissing) }
            _section.update { it.copy(opRows = rows) }
        }
    }

    fun checkPendingOp(id: String) {
        val exec = opsExecutorProvider() ?: return
        _section.update { it.copy(checkingOpId = id) }
        scope.launch {
            try {
                exec.check(id)
            } catch (e: Exception) {
                _section.update { it.copy(chatError = e.message) }
            } finally {
                _section.update { it.copy(checkingOpId = null) }
                refreshPendingOps()
            }
        }
    }

    fun dismissPendingOp(id: String) {
        opsExecutorProvider()?.dismiss(id)
        refreshPendingOps()
    }

    // ---------- decisions: fork / subagents / goal ----------

    fun forkSession(sessionId: String) {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.forkSession(sessionId) }
                .onSuccess { newId -> onRefreshSessions(); openSession(newId) }
                .onFailure { e -> onSessionsError(e.message) }
        }
    }

    fun loadSubagents(parentSessionId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(subagentsLoading = true, subagentsError = null) }
        scope.launch {
            runCatching { c.listSubagents(parentSessionId) }
                .onSuccess { list ->
                    _section.update { s ->
                        s.copy(
                            subagentsLoading = false,
                            subagentRows = list.map { com.dshandroid.app.ui.chat.SubagentRow(it.id, it.label, it.activity, it.completed, it.mode, it.hasChildren) },
                        )
                    }
                }
                .onFailure { e -> _section.update { it.copy(subagentsLoading = false, subagentsError = e.message) } }
        }
    }

    fun interruptSubagent(parentSessionId: String, childSessionId: String) {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.interruptSubagent(parentSessionId, childSessionId) }
                .onSuccess { loadSubagents(parentSessionId) }
                .onFailure { e -> _section.update { it.copy(subagentsError = e.message) } }
        }
    }

    fun goalAction(action: String) {
        val c = clientProvider() ?: return
        val s = _section.value
        val sessionId = s.currentSessionId ?: return
        scope.launch {
            runCatching {
                c.goalAction(sessionId, action, s.projections.goalRefId(), s.projections.goalRefRevision())
            }.onFailure { e -> _section.update { it.copy(chatError = e.message) } }
        }
    }

    // ---------- decisions: permissions / queue ----------

    fun loadPermissionCatalog() {
        val c = clientProvider() ?: return
        _section.update { it.copy(permissionLoading = true, permissionError = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.permissionPresetsCatalog() } }
                .onSuccess { catalog ->
                    _section.update { it.copy(permissionCatalog = catalog, permissionLoading = false) }
                }
                .onFailure { e ->
                    _section.update {
                        it.copy(
                            permissionCatalog = null, permissionLoading = false,
                            permissionError = localize(R.string.i18n_msg_sandbox_fallback_suffix, e.message ?: localize(R.string.i18n_msg_catalog_unavailable)),
                        )
                    }
                }
        }
    }

    /** B4: applies a preset via the `/permission <value>` slash command (web parity). */
    fun setPermissionPreset(sessionId: String, value: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(permissionFeedback = localize(R.string.i18n_msg_switching_to, value)) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.sendCommand(sessionId, "/permission $value") } }
                .onSuccess { submit ->
                    val op = submit.operation
                    if (submit.accepted && op != null) startCommandPoll(sessionId, "/permission $value", op)
                    _section.update { it.copy(permissionFeedback = localize(R.string.i18n_msg_permission_requested, value)) }
                }
                .onFailure { e -> _section.update { it.copy(permissionFeedback = e.message ?: localize(R.string.i18n_msg_preset_switch_failed)) } }
        }
    }

    /** B8: loads the host prompt queue snapshot for the open session. */
    fun loadQueue(sessionId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(queueLoading = true, queueError = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.queueState(sessionId) } }
                .onSuccess { snap -> _section.update { it.copy(queueSnapshot = snap, queueLoading = false) } }
                .onFailure { e -> _section.update { it.copy(queueLoading = false, queueError = e.message ?: localize(R.string.i18n_msg_queue_unavailable)) } }
        }
    }

    /**
     * B8: mutates one queue item (steer/remove/edit). Re-reads the snapshot
     * first and sends the current content as expectedContent for edits, so a
     * stale editor can never overwrite a changed item (host-queue parity).
     */
    fun updateQueueItem(sessionId: String, itemId: String, kind: String, newText: String? = null) {
        val c = clientProvider() ?: return
        _section.update { it.copy(queueLoading = true, queueFeedback = null, queueError = null) }
        scope.launch {
            try {
                val snap = withContext(Dispatchers.IO) { c.queueState(sessionId) }
                val item = snap.items.firstOrNull { it.id == itemId }
                if (item == null || !com.dshandroid.app.data.queueItemActionable(item)) {
                    _section.update { it.copy(queueLoading = false, queueFeedback = localize(R.string.i18n_msg_item_no_longer_pending)) }
                    return@launch
                }
                if (kind == "steer" && (item.placement != "queued" || !snap.running)) {
                    _section.update { it.copy(queueLoading = false, queueFeedback = localize(R.string.i18n_msg_turn_no_steering)) }
                    return@launch
                }
                val action = com.dshandroid.app.data.queueActionObject(kind, newText)
                val expected = if (kind == "edit") item.content else null
                val accepted = withContext(Dispatchers.IO) { c.updateQueue(sessionId, itemId, action, expected) }
                _section.update {
                    it.copy(
                        queueLoading = false,
                        queueFeedback = if (accepted) localize(R.string.i18n_msg_queue_accepted) else localize(R.string.i18n_msg_queue_not_confirmed),
                    )
                }
                val fresh = runCatching { withContext(Dispatchers.IO) { c.queueState(sessionId) } }.getOrNull()
                if (fresh != null) _section.update { it.copy(queueSnapshot = fresh) }
            } catch (e: Exception) {
                _section.update { it.copy(queueLoading = false, queueFeedback = e.message ?: localize(R.string.i18n_msg_queue_update_failed)) }
            }
        }
    }

    /** B8: steers every queued item in order (snapshot order), one updateQueue each. */
    fun steerAllQueued(sessionId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(queueLoading = true, queueFeedback = null, queueError = null) }
        scope.launch {
            try {
                val snap = withContext(Dispatchers.IO) { c.queueState(sessionId) }
                if (!snap.running) {
                    _section.update { it.copy(queueLoading = false, queueFeedback = localize(R.string.i18n_msg_no_turn_running_steer)) }
                    return@launch
                }
                var acceptedCount = 0
                for (item in snap.items.filter { it.placement == "queued" }) {
                    val ok = runCatching {
                        withContext(Dispatchers.IO) {
                            c.updateQueue(sessionId, item.id, com.dshandroid.app.data.queueActionObject("steer"))
                        }
                    }.getOrDefault(false)
                    if (ok) acceptedCount++
                }
                _section.update {
                    it.copy(queueLoading = false, queueFeedback = localize(R.string.i18n_msg_steered_count, acceptedCount))
                }
                val fresh = runCatching { withContext(Dispatchers.IO) { c.queueState(sessionId) } }.getOrNull()
                if (fresh != null) _section.update { it.copy(queueSnapshot = fresh) }
            } catch (e: Exception) {
                _section.update { it.copy(queueLoading = false, queueFeedback = e.message ?: localize(R.string.i18n_msg_steer_failed)) }
            }
        }
    }

    // ---------- decisions: file inbox ----------

    fun loadInbox() {
        val c = clientProvider() ?: return
        val key = inboxKeyProvider()
        _section.update { it.copy(inboxLoading = true, inboxError = null) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { c.inboxRegister(key, "DSH Android") }
                val rows = withContext(Dispatchers.IO) { c.inboxList(key) }
                _section.update { s ->
                    s.copy(
                        inboxLoading = false,
                        inboxRows = rows.map { com.dshandroid.app.ui.chat.InboxRow(it.id, it.fileName, it.sizeBytes, it.phase) },
                    )
                }
            } catch (e: Exception) {
                _section.update { it.copy(inboxLoading = false, inboxError = e.message ?: localize(R.string.i18n_msg_inbox_unavailable)) }
            }
        }
    }

    fun receiveInbox(row: com.dshandroid.app.ui.chat.InboxRow) {
        val c = clientProvider() ?: return
        val key = inboxKeyProvider()
        _section.update { it.copy(inboxLoading = true, inboxError = null) }
        scope.launch {
            try {
                val accepted = withContext(Dispatchers.IO) { c.inboxAccept(key, row.id) }
                val bytes = withContext(Dispatchers.IO) { c.inboxDownload(row.id, accepted.ticket) }
                if (accepted.sizeBytes > 0 && bytes.size.toLong() != accepted.sizeBytes) throw IllegalStateException(localize(R.string.i18n_msg_size_mismatch))
                accepted.sha256?.let { expected ->
                    val actual = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, ignoreCase = true)) throw IllegalStateException(localize(R.string.i18n_msg_checksum_mismatch))
                }
                withContext(Dispatchers.IO) { saveToDownloads(accepted.fileName, bytes) }
                withContext(Dispatchers.IO) { runCatching { c.inboxAck(key, row.id, "downloaded") } }
                _section.update { it.copy(inboxLoading = false, chatError = localize(R.string.i18n_msg_saved_to_downloads, accepted.fileName)) }
                loadInbox()
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runCatching { c.inboxAck(key, row.id, "failed") } }
                _section.update { it.copy(inboxLoading = false, inboxError = e.message ?: localize(R.string.i18n_msg_receive_failed)) }
            }
        }
    }

    fun rejectInbox(row: com.dshandroid.app.ui.chat.InboxRow) {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.inboxReject(inboxKeyProvider(), row.id) }
                .onSuccess { loadInbox() }
                .onFailure { e -> _section.update { it.copy(inboxError = e.message) } }
        }
    }

    // ---------- decisions: turn diff / fork / revert ----------

    fun loadTurnChanges(sessionId: String, seq: Long) {
        val c = clientProvider() ?: return
        _section.update { it.copy(turnChanges = null, turnChangesSeq = seq, turnDiffText = null, selectedDiffIndex = null, turnDiffError = null, turnDiffLoading = true) }
        scope.launch {
            runCatching { c.changesSummary(sessionId, seq) }
                .onSuccess { tc -> _section.update { it.copy(turnChanges = tc, turnDiffLoading = false) } }
                .onFailure { e -> _section.update { it.copy(turnDiffLoading = false, turnDiffError = e.message ?: localize(R.string.i18n_msg_changes_unavailable)) } }
        }
    }

    fun loadTurnDiff(sessionId: String, seq: Long, index: Int) {
        val c = clientProvider() ?: return
        _section.update { it.copy(selectedDiffIndex = index, turnDiffText = null, turnDiffLoading = true, turnDiffError = null) }
        scope.launch {
            runCatching { c.changesDiff(sessionId, seq, index) }
                .onSuccess { text -> _section.update { it.copy(turnDiffText = text, turnDiffLoading = false) } }
                .onFailure { e -> _section.update { it.copy(turnDiffLoading = false, turnDiffError = e.message ?: localize(R.string.i18n_msg_diff_unavailable)) } }
        }
    }

    fun closeTurnDiffFile() = _section.update { it.copy(selectedDiffIndex = null, turnDiffText = null) }

    /** B19: forks the open session at a recorded turn seq (decision action). */
    fun forkTurnAt(sessionId: String, atSeq: Long) {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.forkSession(sessionId, atSeq) } }
                .onSuccess {
                    _section.update { it.copy(turnDiffActionFeedback = localize(R.string.i18n_msg_forked_from_seq, atSeq)) }
                    onRefreshSessions()
                }
                .onFailure { e ->
                    _section.update { it.copy(turnDiffActionFeedback = e.message ?: localize(R.string.i18n_msg_fork_failed)) }
                }
        }
    }

    /**
     * B19 revert-ask: the host has no revert RPC, so the decision action asks
     * the agent (a normal prompt, single attempt) to revert the turn's files.
     */
    fun askRevertTurn(sessionId: String, atSeq: Long, files: List<String>) {
        val c = clientProvider() ?: return
        val fileList = files.take(20).joinToString("\n") { "- $it" }
        val text = "Please revert the file changes from your turn ending at seq $atSeq" +
            if (fileList.isNotEmpty()) ":\n$fileList" else "." +
            "\nRestore those files to their state before that turn, then confirm what you changed."
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { c.prompt(sessionId, listOf(ContentBlock.Text(text)), mode = "queue") }
            }.onSuccess {
                _section.update { it.copy(turnDiffActionFeedback = localize(R.string.i18n_msg_asked_agent_revert)) }
            }.onFailure { e ->
                _section.update { it.copy(turnDiffActionFeedback = localize(R.string.i18n_msg_not_retried_suffix, e.message ?: localize(R.string.i18n_msg_revert_ask_failed))) }
            }
        }
    }

    fun clearTurnDiffActionFeedback() = _section.update { it.copy(turnDiffActionFeedback = null) }

    // ---------- composer @ resolution (ticket 13, Step S4b) ----------

    fun loadAtRefs(sessionId: String) {
        if (_section.value.atRefsSessionId == sessionId) return
        val c = clientProvider() ?: return
        val cwd = sessionSeedProvider(sessionId)?.cwd
        scope.launch {
            runCatching { c.fsList(cwd) }
                .onSuccess { res ->
                    _section.update {
                        it.copy(
                            atRefEntries = res.entries.filter { e -> !e.isDir }.take(60),
                            atRefsSessionId = sessionId,
                        )
                    }
                }
        }
    }

    /** Host-failure-is-null wrapper: cancellation always propagates. */
    private suspend fun <T> swallowToNullOnFailure(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * Host-backed `@` suggestions for [query] (ticket 13): both host RPCs run
     * in parallel (web allSettled parity), debounced 250ms and cancelled on
     * query change; each failed source falls back independently (files ->
     * the /fs/list listing of the session cwd, sessions -> dropped). Silent
     * by design: host errors never surface in the composer, and a stale
     * (superseded) result is dropped instead of overwriting the newer query.
     */
    fun loadAtMentions(sessionId: String, query: String) {
        val c = clientProvider() ?: return
        loadAtRefs(sessionId)
        val st = _section.value
        if (st.atMentionSessionId == sessionId && st.atMentionQuery == query) return
        atMentionJob?.cancel()
        _section.update { it.copy(atMentionSessionId = sessionId, atMentionQuery = query) }
        atMentionJob = scope.launch {
            try {
                kotlinx.coroutines.delay(250)
                val (hostFiles, hostSessions) = coroutineScope {
                    val f = async { swallowToNullOnFailure { c.fileReferences(sessionId, query) } }
                    val s = async { swallowToNullOnFailure { c.sessionCandidates(sessionId, query) } }
                    f.await() to s.await()
                }
                var fsEntries = _section.value.atRefEntries
                if (hostFiles == null && _section.value.atRefsSessionId != sessionId) {
                    val cwd = sessionSeedProvider(sessionId)?.cwd
                    val fetched = swallowToNullOnFailure { c.fsList(cwd) }
                    if (fetched != null) {
                        fsEntries = fetched.entries.filter { e -> !e.isDir }.take(60)
                        _section.update { s ->
                            if (s.atMentionSessionId == sessionId && s.atMentionQuery == query) {
                                s.copy(atRefEntries = fsEntries, atRefsSessionId = sessionId)
                            } else s
                        }
                    }
                }
                val merged = com.dshandroid.app.data.mergeAtMentionSuggestions(
                    hostFiles = hostFiles,
                    hostSessions = hostSessions,
                    fsEntries = fsEntries,
                    query = query,
                )
                _section.update { s ->
                    if (s.atMentionSessionId == sessionId && s.atMentionQuery == query) {
                        s.copy(atMentionSuggestions = merged)
                    } else s
                }
            } catch (_: CancellationException) {
                // Superseded by a newer query (or the @ token closed): the
                // newer call owns the state now, nothing to apply.
            }
        }
    }

    /** Clears @ suggestions when the @ token closes (composer text moved on). */
    fun clearAtMentions() {
        atMentionJob?.cancel()
        atMentionJob = null
        _section.update {
            it.copy(atMentionSuggestions = emptyList(), atMentionQuery = null, atMentionSessionId = null)
        }
    }

    // ---------- realtime frame ingestion (chat part) ----------

    /**
     * Chat-transport part of the realtime routing (Step S3a): session
     * events, legacy reasoning chunks, reasoning baselines, projection
     * updates and pending approval/question ingestion. Returns true when
     * the frame was consumed here; HostChanged stays with the facade
     * (sessions routing, S4a/S4b).
     */
    fun onFrame(frame: RealtimeFrame): Boolean = when (frame) {
        is RealtimeFrame.SessionEvent -> {
            val st = _section.value
            if (frame.event.type == "assistant/chunk" || frame.event.type == "reasoning-chunks") {
                handleLegacyReasoningChunk(frame.event)
                true
            } else if (frame.sessionId != st.currentSessionId) {
                // Keep session list fresh; event itself belongs to another chat.
                onRefreshSessions()
                true
            } else {
                val alreadyHave = _section.value.events.any { it.seq == frame.event.seq }
                _section.update { s ->
                    if (alreadyHave) s
                    else s.copy(events = s.events + frame.event)
                }
                if (!alreadyHave) {
                    val ev = frame.event
                    scope.launch(Dispatchers.IO) { cache.appendEvents(frame.sessionId, listOf(ev)) }
                }
                when (frame.event.type) {
                    "assistant/message", "assistant/attempt" -> {
                        legacyReasoning.clear()
                        _section.update { s -> if (s.currentSessionId == frame.sessionId) s.copy(liveReasoning = emptyList()) else s }
                    }
                }
                true
            }
        }
        is RealtimeFrame.Reasoning -> {
            if (frame.sessionId == _section.value.currentSessionId) {
                legacyReasoning.clear()
                _section.update { it.copy(liveReasoning = frame.blocks) }
            }
            true
        }
        is RealtimeFrame.ApprovalRequested -> {
            _section.update { it.copy(pendingApprovals = it.pendingApprovals + (frame.rpcId to frame)) }
            true
        }
        is RealtimeFrame.QuestionRequested -> {
            _section.update { it.copy(pendingQuestions = it.pendingQuestions + (frame.rpcId to frame)) }
            true
        }
        is RealtimeFrame.ApprovalResolved -> {
            _section.update { s ->
                s.copy(pendingApprovals = s.pendingApprovals.filterValues { it.approvalId != frame.approvalId })
            }
            true
        }
        is RealtimeFrame.QuestionResolved -> {
            _section.update { s ->
                s.copy(pendingQuestions = s.pendingQuestions.filterKeys { it != frame.questionRpcId })
            }
            true
        }
        is RealtimeFrame.Other -> {
            // Live projection updates for the open session: {type:"session/projection", sessionId, key, value}
            val p = frame.payload
            val sid = (p["sessionId"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val key = (p["key"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val value = p["value"]
            if (frame.type == "session/projection" && sid == _section.value.currentSessionId && key != null && value != null) {
                _section.update { s ->
                    val merged = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
                    s.projections?.forEach { (k, v) -> merged[k] = v }
                    merged[key] = value
                    s.copy(projections = JsonObject(merged))
                }
            }
            true
        }
        is RealtimeFrame.HostChanged -> false
    }

    private fun handleLegacyReasoningChunk(event: ChatEvent) {
        // Defensive: gateway data shapes vary; extract best-effort.
        val d = event.data
        fun str(key: String) = (d[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNullSafe()
        fun int(key: String) = d[key]?.let { runCatching { it.toString().toInt() }.getOrNull() }
        val chunk = d["chunk"] as? JsonObject
        val turn = int("turn") ?: chunk?.get("turn")?.let { runCatching { it.toString().toInt() }.getOrNull() } ?: 0
        val step = int("step") ?: 0
        val index = chunk?.get("index")?.let { runCatching { it.toString().toInt() }.getOrNull() } ?: 0
        val key = "$turn:$step:$index"
        val deltaType = chunk?.get("type")?.toString()?.trim('"') ?: str("type") ?: ""
        val text = chunkText(chunk, d)
        when (deltaType) {
            "block-start" -> legacyReasoning[key] = ReasoningBlock(turn, step, index, "")
            "reasoning-delta" -> {
                val prev = legacyReasoning[key] ?: ReasoningBlock(turn, step, index, "")
                legacyReasoning[key] = prev.copy(text = prev.text + text)
            }
            "block-end" -> {
                val blockObj = chunk?.get("block") as? JsonObject
                val finalText = blockObj?.get("text")?.toString()?.trim('"')?.takeIf { it.isNotEmpty() && it != "null" } ?: text
                legacyReasoning[key] = ReasoningBlock(turn, step, index, finalText)
            }
            else -> {
                val texts = d["texts"]?.toString()?.trim('[', ']') ?: text
                if (texts.isNotBlank()) {
                    val prev = legacyReasoning[key] ?: ReasoningBlock(turn, step, index, "")
                    legacyReasoning[key] = prev.copy(text = prev.text + texts)
                }
            }
        }
        _section.update { it.copy(liveReasoning = legacyReasoning.values.toList()) }
    }

    private fun chunkText(chunk: JsonObject?, d: JsonObject): String {
        val candidates = listOf(
            chunk?.get("text"), chunk?.get("delta"), d["text"], d["delta"],
        )
        for (c in candidates) {
            val raw = c?.toString()?.trim() ?: continue
            if (raw != "null" && raw.isNotBlank()) return raw.trim('"')
        }
        return ""
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contextProvider().contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) cur.getString(0) else null
            }
        } catch (_: Exception) { null }
    }

    // ---------- operations receipts payload helpers ----------

    private fun ContentBlock.toJson(): JsonObject =
        kotlinx.serialization.json.buildJsonObject {
            when (this@toJson) {
                is ContentBlock.Text -> {
                    put("type", kotlinx.serialization.json.JsonPrimitive("text"))
                    put("text", kotlinx.serialization.json.JsonPrimitive(text))
                }
                is ContentBlock.Image -> {
                    put("type", kotlinx.serialization.json.JsonPrimitive("image"))
                    put("mediaType", kotlinx.serialization.json.JsonPrimitive(mediaType))
                    put("data", kotlinx.serialization.json.JsonPrimitive(base64))
                    name?.let { put("name", kotlinx.serialization.json.JsonPrimitive(it)) }
                }
                is ContentBlock.File -> {
                    put("type", kotlinx.serialization.json.JsonPrimitive("file"))
                    put("receiptId", kotlinx.serialization.json.JsonPrimitive(receiptId))
                }
            }
        }

    private fun promptPayload(sessionId: String, content: List<ContentBlock>, mode: String = "queue") =
        kotlinx.serialization.json.buildJsonObject {
            put("sessionId", kotlinx.serialization.json.JsonPrimitive(sessionId))
            put("mode", kotlinx.serialization.json.JsonPrimitive(mode))
            put("content", kotlinx.serialization.json.JsonArray(content.map { it.toJson() }))
        }
}
