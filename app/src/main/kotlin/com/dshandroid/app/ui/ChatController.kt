package com.dshandroid.app.ui

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.dshandroid.app.data.AttachmentRef
import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.ContentBlock
import com.dshandroid.app.data.GatewayApi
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
) {
    private val _section = MutableStateFlow(ChatSection())
    val state: StateFlow<ChatSection> = _section.asStateFlow()

    private var commandPollJob: Job? = null
    private var pendingExportBytes: ByteArray? = null
    // Legacy assistant/chunk reasoning accumulation keyed by turn:step:index
    private val legacyReasoning = LinkedHashMap<String, ReasoningBlock>()

    /** Interim facade helpers for the S3b decision methods still in the VM. */
    fun setChatError(message: String?) = _section.update { it.copy(chatError = message) }

    fun removePendingQuestion(rpcId: String) =
        _section.update { it.copy(pendingQuestions = it.pendingQuestions - rpcId) }

    fun removePendingApproval(rpcId: String) =
        _section.update { it.copy(pendingApprovals = it.pendingApprovals - rpcId) }

    fun pendingApprovalToolName(rpcId: String): String? = _section.value.pendingApprovals[rpcId]?.toolName

    fun loadModels(sessionId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(modelsLoading = true, modelsError = null) }
        scope.launch {
            runCatching { c.listModels(sessionId) }
                .onSuccess { raw ->
                    _section.update { s -> s.copy(modelsJson = raw, parsedModels = parseModelsPayload(raw), modelsLoading = false) }
                }
                .onFailure { e -> _section.update { it.copy(modelsLoading = false, modelsError = e.message ?: "Models unavailable") } }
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
                _section.update { it.copy(modelsLoading = false, modelsError = e.message ?: "Switch failed") }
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
                .onFailure { e -> _section.update { it.copy(browserLoading = false, browserError = e.message ?: "List failed") } }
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
            _section.update { it.copy(chatError = "Attachment failed: ${e.message}") }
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
                    it.copy(chatError = "Result unconfirmed — this prompt may already have been sent. Check Pending operations before resending. Operation: ${e.operationId}")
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
                        it.copy(chatError = if (queued) "No connection — prompt saved to outbox; it will send on reconnect." else (e.message ?: "send failed"))
                    }
                } else {
                    _section.update { it.copy(chatError = e.message ?: "send failed") }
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
                    _section.update { it.copy(exportLoading = false, exportError = e.message ?: "Export failed") }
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
                .onFailure { e -> _section.update { it.copy(browserError = e.message ?: "Create folder failed") } }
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
                    _section.update { it.copy(browserPreviewLoading = false, browserPreviewError = e.message ?: "Preview unavailable") }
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
            }.onSuccess { _section.update { it.copy(downloadFeedback = "Saved to Downloads: $name") } }
                .onFailure { e -> _section.update { it.copy(downloadFeedback = e.message ?: "Download failed") } }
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
            }.onSuccess { _section.update { it.copy(downloadFeedback = "Saved to Downloads: $fileName") } }
                .onFailure { e -> _section.update { it.copy(downloadFeedback = e.message ?: "Download failed") } }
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
                ?: throw IllegalStateException("Downloads insert failed")
            contextProvider().contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Downloads open failed")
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
