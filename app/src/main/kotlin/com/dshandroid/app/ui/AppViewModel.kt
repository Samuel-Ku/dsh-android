package com.dshandroid.app.ui

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dshandroid.app.data.AttachmentRef
import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.ContentBlock
import com.dshandroid.app.data.GatewayClient
import com.dshandroid.app.data.QuestionAnswer
import com.dshandroid.app.data.RealtimeFrame
import com.dshandroid.app.data.ReasoningBlock
import com.dshandroid.app.data.SessionSummary
import com.dshandroid.app.data.Workspace
import com.dshandroid.app.settings.ConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File

data class AppUiState(
    val config: ConfigStore.Config? = null,
    val connecting: Boolean = false,
    val connectError: String? = null,
    val sessions: List<SessionSummary> = emptyList(),
    val workspaces: List<Workspace> = emptyList(),
    val sessionsLoading: Boolean = false,
    val sessionsError: String? = null,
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
    val modelsJson: JsonObject? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ConfigStore(app)
    private val _state = MutableStateFlow(AppUiState(config = store.load()))
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private var client: GatewayClient? = null
    private var realtimeJob: Job? = null
    // Legacy assistant/chunk reasoning accumulation keyed by turn:step:index
    private val legacyReasoning = LinkedHashMap<String, ReasoningBlock>()

    init {
        _state.value.config?.let { startClient(it, connectFlow = true) }
    }

    // ---------- connection ----------

    fun connect(baseUrl: String, token: String) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        _state.update { it.copy(connecting = true, connectError = null) }
        viewModelScope.launch {
            try {
                val probe = GatewayClient(cleanBase, token.trim(), store.clientId())
                val health = probe.health()
                if (!health.ok || health.service != "dsh-remote") {
                    throw IllegalStateException("Not a DSH Remote gateway (service=${health.service}, status=${health.status})")
                }
                if (!probe.authProbe()) throw IllegalStateException("Token rejected by gateway (401)")
                store.save(cleanBase, token.trim())
                val cfg = ConfigStore.Config(cleanBase, token.trim(), store.clientId())
                _state.update { it.copy(config = cfg, connecting = false) }
                startClient(cfg, connectFlow = true)
            } catch (e: Exception) {
                _state.update { it.copy(connecting = false, connectError = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun disconnect() {
        realtimeJob?.cancel(); realtimeJob = null
        client = null
        store.clear()
        _state.value = AppUiState()
    }

    private fun startClient(cfg: ConfigStore.Config, connectFlow: Boolean) {
        val c = GatewayClient(cfg.baseUrl, cfg.token, cfg.clientId)
        client = c
        refreshSessions()
        realtimeJob?.cancel()
        realtimeJob = viewModelScope.launch {
            try {
                c.realtimeEvents().collect { frame -> onFrame(frame) }
            } catch (e: Exception) {
                if (connectFlow) _state.update { it.copy(sessionsError = e.message) }
            }
        }
    }

    // ---------- sessions ----------

    fun refreshSessions() {
        val c = client ?: return
        _state.update { it.copy(sessionsLoading = true, sessionsError = null) }
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { c.listSessions() }
                _state.update { s ->
                    val visible = list.filter { !it.blank && it.origin != "subagent" }
                        .sortedByDescending { maxOf(it.createdAt, it.updatedAt) }
                    s.copy(sessions = visible, sessionsLoading = false)
                }
            } catch (e: Exception) {
                _state.update { it.copy(sessionsLoading = false, sessionsError = e.message ?: "list failed") }
            }
        }
    }

    fun refreshWorkspaces() {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.listWorkspaces() }.onSuccess { ws -> _state.update { it.copy(workspaces = ws) } }
        }
    }

    fun createSession(workspaceId: String?) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val id = c.createSession(workspaceId = workspaceId)
                refreshSessions()
                openSession(id)
            } catch (e: Exception) {
                _state.update { it.copy(sessionsError = e.message) }
            }
        }
    }

    fun renameSession(sessionId: String, title: String) {
        val c = client ?: return
        viewModelScope.launch { runCatching { c.renameSession(sessionId, title) }; refreshSessions() }
    }

    fun cancelTurn(sessionId: String) {
        val c = client ?: return
        viewModelScope.launch { runCatching { c.cancelSession(sessionId) } }
    }

    fun loadModels(sessionId: String) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.listModels(sessionId) }.onSuccess { _state.update { s -> s.copy(modelsJson = it) } }
        }
    }

    // ---------- chat ----------

    fun openSession(sessionId: String) {
        val c = client ?: return
        legacyReasoning.clear()
        _state.update {
            it.copy(
                currentSessionId = sessionId,
                currentTitle = it.sessions.firstOrNull { s -> s.sessionId == sessionId }?.title ?: "",
                events = emptyList(), loadingHistory = true, liveReasoning = emptyList(),
                pendingQuestions = it.pendingQuestions.filterValues { q -> q.sessionId == sessionId },
                pendingApprovals = it.pendingApprovals.filterValues { a -> a.sessionId == sessionId },
                chatError = null, modelsJson = null,
            )
        }
        viewModelScope.launch {
            try {
                val page = c.history(sessionId, maxMessages = 60)
                _state.update { s ->
                    if (s.currentSessionId != sessionId) s else s.copy(
                        events = page.events.sortedBy { it.seq },
                        hasMoreHistory = page.hasMore,
                        liveReasoning = page.partialReasoning,
                        loadingHistory = false,
                    )
                }
            } catch (e: Exception) {
                _state.update { if (it.currentSessionId == sessionId) it.copy(loadingHistory = false, chatError = e.message) else it }
            }
        }
    }

    fun loadOlder() {
        val s = _state.value
        val c = client ?: return
        val sessionId = s.currentSessionId ?: return
        if (!s.hasMoreHistory || s.events.isEmpty()) return
        val before = s.events.first().seq
        viewModelScope.launch {
            runCatching { c.history(sessionId, maxMessages = 60, beforeSeq = before) }.onSuccess { page ->
                _state.update { cur ->
                    val merged = (page.events + cur.events).distinctBy { it.seq }.sortedBy { it.seq }
                    cur.copy(events = merged, hasMoreHistory = page.hasMore)
                }
            }
        }
    }

    fun closeSession() {
        _state.update { it.copy(currentSessionId = null, events = emptyList(), liveReasoning = emptyList()) }
    }

    /** Prepare an attachment picked in UI: images inline base64, other files via /fs/upload receipt. */
    fun prepareAttachment(uri: Uri): ContentBlock? {
        val c = client ?: return null
        val ctx = getApplication<Application>()
        return try {
            val resolver = ctx.contentResolver
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val name = queryDisplayName(uri) ?: "file"
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (mime.startsWith("image/")) {
                ContentBlock.Image(mediaType = mime, base64 = Base64.encodeToString(bytes, Base64.NO_WRAP), name = name)
            } else {
                val sessionId = _state.value.currentSessionId ?: return null
                val receipt = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                    c.uploadChatFile(sessionId, name, bytes.size.toLong()) { bytes.inputStream() }
                }
                ContentBlock.File(receiptId = receipt)
            }
        } catch (e: Exception) {
            _state.update { it.copy(chatError = "Attachment failed: ${e.message}") }
            null
        }
    }

    fun send(sessionId: String, text: String, attachments: List<ContentBlock>) {
        val c = client ?: return
        _state.update { it.copy(sending = true, chatError = null) }
        viewModelScope.launch {
            try {
                val trimmed = text.trim()
                if (trimmed.startsWith("/") && attachments.isEmpty()) {
                    c.sendCommand(sessionId, trimmed)
                } else {
                    val content = mutableListOf<ContentBlock>()
                    attachments.forEach { content += it }
                    if (trimmed.isNotEmpty()) content += ContentBlock.Text(trimmed)
                    if (content.isEmpty()) return@launch
                    c.prompt(sessionId, content)
                }
            } catch (e: Exception) {
                // Never auto-retry a prompt: it may already have been delivered.
                _state.update { it.copy(chatError = e.message ?: "send failed") }
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
    }

    fun answerQuestion(rpcId: String, sessionId: String, answers: List<QuestionAnswer>) {
        val c = client ?: return
        _state.update { it.copy(pendingQuestions = it.pendingQuestions - rpcId) }
        viewModelScope.launch {
            runCatching { c.respondQuestion(rpcId, sessionId, answers) }
                .onFailure { e -> _state.update { it.copy(chatError = e.message) } }
        }
    }

    fun decideApproval(rpcId: String, sessionId: String, approvalId: String, allowed: Boolean) {
        val c = client ?: return
        _state.update { it.copy(pendingApprovals = it.pendingApprovals - rpcId) }
        viewModelScope.launch {
            runCatching { c.respondApproval(rpcId, sessionId, approvalId, allowed) }
                .onFailure { e -> _state.update { it.copy(chatError = e.message) } }
        }
    }

    fun ensureAttachmentImage(sessionId: String, ref: AttachmentRef) {
        if (_state.value.attachedImagesBase64.containsKey(ref.attachmentId)) return
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.attachmentBase64(sessionId, ref) }.onSuccess { b64 ->
                if (b64 != null) _state.update { it.copy(attachedImagesBase64 = it.attachedImagesBase64 + (ref.attachmentId to b64)) }
            }
        }
    }

    // ---------- realtime ----------

    private fun onFrame(frame: RealtimeFrame) {
        when (frame) {
            is RealtimeFrame.SessionEvent -> {
                val st = _state.value
                if (frame.event.type == "assistant/chunk" || frame.event.type == "reasoning-chunks") {
                    handleLegacyReasoningChunk(frame.event)
                    return
                }
                if (frame.sessionId != st.currentSessionId) {
                    // Keep session list fresh; event itself belongs to another chat.
                    refreshSessions()
                    return
                }
                _state.update { s ->
                    if (s.events.any { it.seq == frame.event.seq }) s
                    else s.copy(events = s.events + frame.event)
                }
                when (frame.event.type) {
                    "assistant/message", "assistant/attempt" -> {
                        legacyReasoning.clear()
                        _state.update { s -> if (s.currentSessionId == frame.sessionId) s.copy(liveReasoning = emptyList()) else s }
                    }
                }
            }
            is RealtimeFrame.Reasoning -> {
                if (frame.sessionId == _state.value.currentSessionId) {
                    legacyReasoning.clear()
                    _state.update { it.copy(liveReasoning = frame.blocks) }
                }
            }
            is RealtimeFrame.ApprovalRequested -> _state.update { it.copy(pendingApprovals = it.pendingApprovals + (frame.rpcId to frame)) }
            is RealtimeFrame.QuestionRequested -> _state.update { it.copy(pendingQuestions = it.pendingQuestions + (frame.rpcId to frame)) }
            is RealtimeFrame.ApprovalResolved -> _state.update { s ->
                s.copy(pendingApprovals = s.pendingApprovals.filterValues { it.approvalId != frame.approvalId })
            }
            is RealtimeFrame.QuestionResolved -> _state.update { s ->
                s.copy(pendingQuestions = s.pendingQuestions.filterKeys { it != frame.questionRpcId })
            }
            is RealtimeFrame.HostChanged -> refreshSessions()
            is RealtimeFrame.Other -> Unit
        }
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
        _state.update { it.copy(liveReasoning = legacyReasoning.values.toList()) }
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
        val ctx = getApplication<Application>()
        return try {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) cur.getString(0) else null
            }
        } catch (_: Exception) { null }
    }
}

private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String =
    if (isString) content else content
