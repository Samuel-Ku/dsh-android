package com.dshandroid.app.ui

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dshandroid.app.data.AttachmentRef
import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.ContentBlock
import com.dshandroid.app.data.GatewayApi
import com.dshandroid.app.data.cache.ApprovalJournal
import com.dshandroid.app.data.cache.ApprovalRecord
import com.dshandroid.app.data.cache.SessionCache
import com.dshandroid.app.data.GatewayClient
import com.dshandroid.app.data.QuestionAnswer
import com.dshandroid.app.data.ContextDetail
import com.dshandroid.app.data.ContextDetailAction
import com.dshandroid.app.data.HandoffPointer
import com.dshandroid.app.data.contextDetailAction
import com.dshandroid.app.data.contextTimelineDetailRev
import com.dshandroid.app.data.MarketItem
import com.dshandroid.app.data.recentKindSummary
import com.dshandroid.app.data.goalRefId
import com.dshandroid.app.data.goalRefRevision
import com.dshandroid.app.data.handoffDeviceLabel
import com.dshandroid.app.data.security.VaultStatus
import com.dshandroid.app.data.shouldShowHandoffContinue
import com.dshandroid.app.data.RealtimeFrame
import com.dshandroid.app.data.ReasoningBlock
import com.dshandroid.app.data.SessionSummary
import com.dshandroid.app.data.Workspace
import com.dshandroid.app.notify.RemoteNotifyService
import com.dshandroid.app.settings.ConfigStore
import com.dshandroid.app.ui.chat.FsEntry
import com.dshandroid.app.ui.chat.ModelOption
import com.dshandroid.app.ui.chat.ParsedModels
import com.dshandroid.app.ui.chat.PromptPreset
import com.dshandroid.app.ui.chat.PresetsStore
import com.dshandroid.app.ui.chat.SlashSuggestion
import com.dshandroid.app.ui.chat.parseModelsPayload
import kotlinx.coroutines.CancellationException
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
    /** projections.values for the open session (goal/todos/plan/context). */
    val projections: JsonObject? = null,
    val parsedModels: ParsedModels? = null,
    val modelsLoading: Boolean = false,
    val modelsError: String? = null,
    val presets: List<PromptPreset> = emptyList(),
    val slashCatalog: List<SlashSuggestion> = emptyList(),
    val browserOpen: Boolean = false,
    val browserPath: String = "",
    val browserEntries: List<FsEntry> = emptyList(),
    val browserLoading: Boolean = false,
    val browserError: String? = null,
    val subagentRows: List<com.dshandroid.app.ui.chat.SubagentRow> = emptyList(),
    val subagentsLoading: Boolean = false,
    val subagentsError: String? = null,
    val pinnedIds: Set<String> = emptySet(),
    val archivedIds: Set<String> = emptySet(),
    val showArchived: Boolean = false,
    val approvalRows: List<com.dshandroid.app.ui.chat.ApprovalRow> = emptyList(),
    val inboxRows: List<com.dshandroid.app.ui.chat.InboxRow> = emptyList(),
    val inboxLoading: Boolean = false,
    val inboxError: String? = null,
    val turnChanges: com.dshandroid.app.data.TurnChanges? = null,
    val turnChangesSeq: Long? = null,
    val turnDiffText: String? = null,
    val turnDiffLoading: Boolean = false,
    val turnDiffError: String? = null,
    val selectedDiffIndex: Int? = null,
    val opRows: List<com.dshandroid.app.ui.chat.OpRow> = emptyList(),
    val checkingOpId: String? = null,
    val notifyPrefs: com.dshandroid.app.data.cache.NotifyPrefs = com.dshandroid.app.data.cache.NotifyPrefs(),
    val composerPrefs: com.dshandroid.app.data.cache.ComposerPrefs = com.dshandroid.app.data.cache.ComposerPrefs(),
    val compactionText: String? = null,
    val commandOutcomes: List<String> = emptyList(),
    val profiles: List<com.dshandroid.app.data.cache.GatewayProfile> = emptyList(),
    val activeProfileId: String? = null,
    val profilesError: String? = null,
    val autoSelecting: Boolean = false,
    val lastHealth: com.dshandroid.app.data.HealthInfo? = null,
    val lastProbe: com.dshandroid.app.data.ProbeResult? = null,
    val realtimeConnected: Boolean = false,
    val realtimeLastFrameAt: Long? = null,
    val diagCachedSessions: Int = 0,
    val diagCachedEvents: Int = 0,
    val diagPendingOps: Int = 0,
    val diagLoading: Boolean = false,
    val crashLogs: com.dshandroid.app.data.CrashLogs? = null,
    val crashLogsLoading: Boolean = false,
    val crashLogsError: String? = null,
    val diagTestNotificationFeedback: String? = null,
    val lanDiscovering: Boolean = false,
    val lanHosts: List<com.dshandroid.app.data.lan.LanHost> = emptyList(),
    val lanError: String? = null,
    val lanPairing: Boolean = false,
    val outboxEntries: List<com.dshandroid.app.data.cache.OutboxEntry> = emptyList(),
    val outboxFlushing: Boolean = false,
    val onboardingSeen: Boolean = false,
    val hostHits: List<com.dshandroid.app.data.SessionHit> = emptyList(),
    val hostSearchLoading: Boolean = false,
    val hostSearchUnsupported: Boolean = false,
    val hostSearchError: String? = null,
    val skillItems: List<com.dshandroid.app.data.SkillCenterItem> = emptyList(),
    val skillsLoading: Boolean = false,
    val skillsError: String? = null,
    val skillDetail: com.dshandroid.app.data.SkillDetail? = null,
    val skillDetailLoading: Boolean = false,
    val skillDetailError: String? = null,
    val atRefEntries: List<com.dshandroid.app.data.FsEntryData> = emptyList(),
    val atRefsSessionId: String? = null,
    val themeSeed: Int = 0,
    val scheduleTasks: List<com.dshandroid.app.data.ScheduleTask> = emptyList(),
    val schedulesLoading: Boolean = false,
    val schedulesError: String? = null,
    val hostStats: List<com.dshandroid.app.data.HostDayStat> = emptyList(),
    val scheduleSaving: Boolean = false,
    val scheduleFeedback: String? = null,
    val announcements: List<com.dshandroid.app.data.Announcement> = emptyList(),
    val announcementsLoading: Boolean = false,
    val announcementsError: String? = null,
    val annSeenIds: Set<String> = emptySet(),
    val annVotedIds: Set<String> = emptySet(),
    val annSubmitting: Boolean = false,
    val agentPresets: List<com.dshandroid.app.data.AgentPreset> = emptyList(),
    val scheduleHistoryPage: com.dshandroid.app.data.ScheduleHistoryPage? = null,
    val historyTask: com.dshandroid.app.data.ScheduleTask? = null,
    val historyLoading: Boolean = false,
    val historyError: String? = null,
    val deliveryStatuses: Map<String, String> = emptyMap(),
    val plugins: List<com.dshandroid.app.data.PluginInfo> = emptyList(),
    val relayStatusText: String? = null,
    val dshAdminText: String? = null,
    // Backlog B3-B25 slice state
    val exportLoading: Boolean = false,
    val exportReady: Boolean = false,
    val exportError: String? = null,
    val permissionCatalog: com.dshandroid.app.data.PermissionCatalog? = null,
    val permissionLoading: Boolean = false,
    val permissionError: String? = null,
    val permissionFeedback: String? = null,
    val queueSnapshot: com.dshandroid.app.data.QueueSnapshot? = null,
    val queueLoading: Boolean = false,
    val queueError: String? = null,
    val queueFeedback: String? = null,
    val approvalSummaries: Map<String, String> = emptyMap(),
    val approvalSummaryLoadingKey: String? = null,
    val approvalSummaryError: String? = null,
    val feedbackSending: Boolean = false,
    val feedbackResult: String? = null,
    val doctorTarget: com.dshandroid.app.data.DoctorTarget? = null,
    val doctorLoading: Boolean = false,
    val doctorError: String? = null,
    val doctorStarting: Boolean = false,
    val taskBoard: com.dshandroid.app.data.TaskBoard? = null,
    val tasksLoading: Boolean = false,
    val tasksError: String? = null,
    val teamsBoard: com.dshandroid.app.data.TeamsBoard? = null,
    val browserPreview: com.dshandroid.app.data.FsPreview? = null,
    val browserPreviewLoading: Boolean = false,
    val browserPreviewError: String? = null,
    val downloadFeedback: String? = null,
    val workbench: com.dshandroid.app.data.WorkbenchBinding? = null,
    val workbenchLoading: Boolean = false,
    val workbenchError: String? = null,
    val workbenchOrder: com.dshandroid.app.data.cache.WorkbenchOrder = com.dshandroid.app.data.cache.WorkbenchOrder(),
    val sessionCost: com.dshandroid.app.data.SessionCostInsights? = null,
    val costLoading: Boolean = false,
    val costError: String? = null,
    val hostsOverview: List<HostOverviewRow> = emptyList(),
    val hostsLoading: Boolean = false,
    val appUpdate: com.dshandroid.app.data.AppUpdateInfo? = null,
    val appUpdateChecking: Boolean = false,
    val appUpdateError: String? = null,
    val pluginsPreflightPlan: com.dshandroid.app.data.PluginPreflightPlan? = null,
    val preflightLoading: Boolean = false,
    val preflightError: String? = null,
    val sessionNoteText: String = "",
    val sessionNoteUpdatedAt: Long? = null,
    val turnDiffActionFeedback: String? = null,
    val tokenStorageText: String? = null,
    // spec #20 ticket 17: read-only plugin market + host/gateway diagnostics
    val hostDescribe: com.dshandroid.app.data.HostDescribe? = null,
    val hostDescribeError: String? = null,
    val gatewayDiagnostics: com.dshandroid.app.data.GatewayDiagnostics? = null,
    val gatewayDiagnosticsError: String? = null,
    val hostGatewayLoading: Boolean = false,
    val marketIndexes: com.dshandroid.app.data.MarketIndexes? = null,
    val marketIndexUrl: String? = null,
    val marketIndexTitle: String? = null,
    val marketItems: List<com.dshandroid.app.data.MarketItem> = emptyList(),
    val marketCategories: List<com.dshandroid.app.data.MarketCategory> = emptyList(),
    val marketCategory: String? = null,
    val marketSort: com.dshandroid.app.data.MarketSort? = null,
    val marketQuery: String = "",
    val marketOffset: Int = 0,
    val marketNextOffset: Int? = null,
    val marketFetchedAt: Long? = null,
    val marketLoading: Boolean = false,
    val marketError: String? = null,
    val pluginDetails: com.dshandroid.app.data.PluginDetails? = null,
    val pluginDetailsLoading: Boolean = false,
    val pluginDetailsError: String? = null,
    val pluginReadme: com.dshandroid.app.data.PluginReadme? = null,
    val pluginReadmeLoading: Boolean = false,
    val pluginReadmeError: String? = null,
    // spec #20 ticket 15: read-only model settings snapshot
    val modelSettings: com.dshandroid.app.data.ModelSettingsSnapshot? = null,
    val modelSettingsLoading: Boolean = false,
    val modelSettingsError: String? = null,

    // spec #20 ticket 18: handoff continue pointer + context detail sheet
    val handoffContinue: HandoffPointer? = null,
    val contextDetail: ContextDetail? = null,
    val contextDetailSessionId: String? = null,
    val contextDetailLoading: Boolean = false,
    val contextDetailError: String? = null,
    val contextDetailStale: Boolean = false,
    // spec #20 ticket 13: host-backed @ resolution (composer)
    val atMentionSuggestions: List<com.dshandroid.app.data.AtMentionSuggestion> = emptyList(),
    val atMentionQuery: String? = null,
    val atMentionSessionId: String? = null,

    // spec #20 ticket 16: model settings edit (mutate/credentials/discover)
    val modelEditDrafts: List<com.dshandroid.app.data.ProviderEditDraft> = emptyList(),
    val modelSettingsSaving: Boolean = false,
    val modelSettingsEditError: String? = null,
    val modelSettingsEditNotice: String? = null,
    val discoveredModels: List<com.dshandroid.app.data.DiscoveredModel> = emptyList(),
    val discoveredModelsFor: String? = null,
    val modelSettingsDiscovering: Boolean = false,
    val modelSettingsDiscoverError: String? = null,
    // spec #20 ticket 14: workspace management (host rows incl. titles/order)
    val workspaceMgmt: List<com.dshandroid.app.data.WorkspaceMgmtInfo> = emptyList(),
    val workspaceMgmtLoading: Boolean = false,
    val workspaceMgmtError: String? = null,
    val workspaceMgmtFeedback: String? = null,
    val workspaceMgmtBusyId: String? = null,
)

/** One row of the multi-host overview (backlog B18): a profile plus its live probe. */
data class HostOverviewRow(
    val profileId: String,
    val name: String,
    val baseUrl: String,
    val active: Boolean,
    val reachable: Boolean = false,
    val authOk: Boolean = false,
    val latencyMs: Long = -1L,
    val sessionCount: Int? = null,
    val error: String? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ConfigStore(app)
    private val _state = MutableStateFlow(AppUiState(config = store.load()))
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private var client: GatewayApi? = null
    private val presetsStore = PresetsStore(app)
    private val cacheDir = java.io.File(app.cacheDir, "dsh_cache")
    private val cache = SessionCache(cacheDir)
    private val journal = ApprovalJournal(cacheDir)
    private val opsJournal = com.dshandroid.app.data.cache.OperationsJournal(cacheDir)
    private var opsExecutor: com.dshandroid.app.data.OperationsExecutor? = null
    private val notifyPrefsStore = com.dshandroid.app.data.cache.NotifyPrefsStore(cacheDir)
    private val composerPrefsStore = com.dshandroid.app.data.cache.ComposerPrefsStore(cacheDir)
    private var commandPollJob: Job? = null
    private val peakStore = com.dshandroid.app.data.cache.PeakScheduleStore(cacheDir)
    private val profilesStore = com.dshandroid.app.data.cache.ProfilesStore(cacheDir)
    private val relayStore = com.dshandroid.app.data.cache.RelayStore(cacheDir)
    private val outboxStore = com.dshandroid.app.data.cache.OutboxStore(cacheDir)
    private val sessionNotesStore = com.dshandroid.app.data.cache.SessionNotesStore(cacheDir)
    private var pendingExportBytes: ByteArray? = null
    private var realtimeJob: Job? = null
    // Legacy assistant/chunk reasoning accumulation keyed by turn:step:index
    private val legacyReasoning = LinkedHashMap<String, ReasoningBlock>()

    init {
        _state.update {
            it.copy(
                onboardingSeen = store.onboardingSeen, themeSeed = store.themeSeed,
                annSeenIds = store.seenAnnouncements, annVotedIds = store.votedAnnouncements,
            )
        }
        _state.value.config?.let { startClient(it, connectFlow = true) }
        viewModelScope.launch(Dispatchers.IO) {
            var profiles = profilesStore.load()
            val cfg = _state.value.config
            if (profiles.isEmpty() && cfg != null) {
                val migrated = com.dshandroid.app.data.cache.GatewayProfile(
                    id = "default", name = "Default", baseUrl = cfg.baseUrl, token = cfg.token, clientId = cfg.clientId,
                )
                profiles = profilesStore.upsert(migrated)
                profilesStore.setActiveId(migrated.id)
            }
            val active = profilesStore.activeId()
            _state.update { it.copy(profiles = profiles, activeProfileId = active) }
            // Reconcile the plain client started above with the active
            // profile: it may be an E2EE relay profile (needs the pinned
            // transport), or ConfigStore may simply be stale relative to
            // ProfilesStore if a previous switch was interrupted.
            val activeProfile = profilesStore.loadActive()
            val stale = cfg == null || cfg.baseUrl != activeProfile?.baseUrl ||
                cfg.token != activeProfile?.token || cfg.clientId != activeProfile?.clientId
            if (activeProfile != null && (stale || relayStore.load(activeProfile.id) != null)) {
                withContext(Dispatchers.Main) {
                    switchProfile(activeProfile.id)
                }
            }
        }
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
                withContext(Dispatchers.IO) {
                    val existing = profilesStore.load()
                    val sameBase = existing.firstOrNull { it.baseUrl == cleanBase }
                    val profile = com.dshandroid.app.data.cache.GatewayProfile(
                        id = sameBase?.id ?: java.util.UUID.randomUUID().toString(),
                        name = sameBase?.name ?: if (existing.isEmpty()) "Default" else cleanBase,
                        baseUrl = cleanBase, token = token.trim(), clientId = cfg.clientId,
                    )
                    val updated = profilesStore.upsert(profile)
                    profilesStore.setActiveId(profile.id)
                    _state.update { it.copy(profiles = updated, activeProfileId = profile.id) }
                }
                _state.update { it.copy(config = cfg, connecting = false) }
                startClient(cfg, connectFlow = true, profileId = _state.value.activeProfileId)
            // (legacy anchor retained for diff readability)
            } catch (e: Exception) {
                _state.update { it.copy(connecting = false, connectError = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun disconnect() {
        realtimeJob?.cancel(); realtimeJob = null
        RemoteNotifyService.stop(getApplication())
        client = null
        store.clear()
        viewModelScope.launch(Dispatchers.IO) { profilesStore.save(emptyList()) }
        _state.value = AppUiState()
    }

    private fun startClient(cfg: ConfigStore.Config, connectFlow: Boolean, profileId: String? = null) {
        val relayCfg = profileId?.let { relayStore.load(it) }
        if (relayCfg != null) {
            val validationError = com.dshandroid.app.data.lan.E2eeValidator.validate(relayCfg)
            if (validationError != null) {
                _state.update { it.copy(sessionsError = "E2EE config invalid: $validationError") }
                return
            }
        }
        val c = RelayClientFactory.build(cfg, relayCfg)
        client = c
        opsExecutor = c.operationsExecutor(opsJournal)
        refreshPendingOps()
        loadAnnouncements()
        flushOutbox()
        com.dshandroid.app.notify.CatchUpWorker.schedulePeriodic(getApplication())
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = notifyPrefsStore.load()
            val cprefs = composerPrefsStore.load()
            _state.update { it.copy(notifyPrefs = prefs, composerPrefs = cprefs) }
            if (prefs.peaks) refreshPeakSchedule()
        }
        RemoteNotifyService.start(getApplication())
        refreshSessions()
        realtimeJob?.cancel()
        realtimeJob = viewModelScope.launch {
            _state.update { it.copy(realtimeConnected = true) }
            try {
                c.realtimeEvents().collect { frame ->
                    _state.update { it.copy(realtimeConnected = true, realtimeLastFrameAt = System.currentTimeMillis()) }
                    onFrame(frame)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Realtime is best-effort (poll fallback inside the client);
                // never surface its transient failures over the sessions RPC,
                // which is the source of truth for the list.
                _state.update { it.copy(realtimeConnected = false) }
            }
        }
    }

    // ---------- sessions ----------

    fun refreshSessions() {
        val c = client ?: return
        _state.update { it.copy(sessionsLoading = true, sessionsError = null) }
        viewModelScope.launch {
            try {
                // Transient attach races (e.g. "already connected" while a
                // realtime channel settles) succeed within a few retries.
                var listAttempt = 0
                var list: List<com.dshandroid.app.data.SessionSummary>? = null
                while (list == null) {
                    try {
                        list = withContext(Dispatchers.IO) { c.listSessions() }
                    } catch (e: Exception) {
                        if (listAttempt++ >= 3) throw e
                        kotlinx.coroutines.delay(800L shl listAttempt)
                    }
                }
                val sessionsList = list!!
                val visible = sessionsList.filter { !it.blank && it.origin != "subagent" }
                    .sortedByDescending { maxOf(it.createdAt, it.updatedAt) }
                withContext(Dispatchers.IO) { cache.saveSessions(visible) }
                _state.update { s -> s.copy(sessions = visible, sessionsLoading = false) }
                viewModelScope.launch {
                    runCatching { c.workspaceMeta() }.onSuccess { meta ->
                        _state.update { it.copy(pinnedIds = meta.pinned, archivedIds = meta.archived) }
                    }
                }
            } catch (e: Exception) {
                val cached = withContext(Dispatchers.IO) { cache.loadSessions() }
                if (cached.isNotEmpty()) {
                    _state.update { it.copy(sessions = cached, sessionsLoading = false, sessionsError = (e.message ?: "list failed") + " (showing cached)") }
                } else {
                    _state.update { it.copy(sessionsLoading = false, sessionsError = e.message ?: "list failed") }
                }
            }
        }
    }

    fun refreshWorkspaces() {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.listWorkspaces() }.onSuccess { ws -> _state.update { it.copy(workspaces = ws) } }
        }
    }

    fun createSession(workspaceId: String?, agentPreset: String? = null) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val id = c.createSession(workspaceId = workspaceId, agentPreset = agentPreset)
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
        _state.update { it.copy(modelsLoading = true, modelsError = null) }
        viewModelScope.launch {
            runCatching { c.listModels(sessionId) }
                .onSuccess { raw ->
                    _state.update { s -> s.copy(modelsJson = raw, parsedModels = parseModelsPayload(raw), modelsLoading = false) }
                }
                .onFailure { e -> _state.update { it.copy(modelsLoading = false, modelsError = e.message ?: "Models unavailable") } }
        }
    }

    fun selectModel(sessionId: String, option: ModelOption, effort: String?) {
        val c = client ?: return
        _state.update { it.copy(modelsLoading = true, modelsError = null) }
        viewModelScope.launch {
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
                _state.update { it.copy(modelsLoading = false, modelsError = e.message ?: "Switch failed") }
            }
        }
    }

    // ---------- presets / slash catalog / file browser ----------

    fun loadPresets() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = presetsStore.load()
            _state.update { it.copy(presets = list) }
        }
    }

    fun savePreset(preset: PromptPreset) {
        viewModelScope.launch(Dispatchers.IO) {
            val list = presetsStore.add(preset)
            _state.update { it.copy(presets = list) }
        }
    }

    fun deletePreset(preset: PromptPreset) {
        viewModelScope.launch(Dispatchers.IO) {
            val list = presetsStore.delete(preset)
            _state.update { it.copy(presets = list) }
        }
    }

    fun loadSlashCatalog(sessionId: String) {
        val c = client ?: return
        viewModelScope.launch {
            val statics = listOf("help", "compact", "clear", "model", "plan", "status")
                .map { SlashSuggestion(command = it, hint = null, source = "command") }
            val skills = runCatching {
                c.listSkills(sessionId).map { SlashSuggestion(command = it.name, hint = it.description, source = "skill") }
            }.getOrDefault(emptyList())
            _state.update { it.copy(slashCatalog = statics + skills) }
        }
    }

    fun openBrowser() {
        val session = _state.value.sessions.firstOrNull { it.sessionId == _state.value.currentSessionId }
        _state.update { it.copy(browserOpen = true) }
        loadBrowser(session?.cwd)
    }

    fun closeBrowser() { _state.update { it.copy(browserOpen = false, browserError = null) } }

    fun loadBrowser(path: String?) {
        val c = client ?: return
        _state.update { it.copy(browserLoading = true, browserError = null) }
        viewModelScope.launch {
            runCatching { c.fsList(path) }
                .onSuccess { res ->
                    _state.update { s ->
                        s.copy(
                            browserLoading = false, browserPath = res.path,
                            browserEntries = res.entries.map { FsEntry(it.name, it.path, it.isDir, it.sizeBytes) },
                        )
                    }
                }
                .onFailure { e -> _state.update { it.copy(browserLoading = false, browserError = e.message ?: "List failed") } }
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
        val c = client ?: return
        viewModelScope.launch {
            val op = runCatching {
                withContext(Dispatchers.IO) { c.commandStatus(sessionId) }
            }.getOrNull()
            val text = com.dshandroid.app.data.compactionStatusText(op)
            _state.update { s -> if (s.currentSessionId == sessionId) s.copy(compactionText = text) else s }
        }
    }

    fun openSession(sessionId: String) {
        val c = client ?: return
        // Leaving the previous session by switching writes its handoff
        // pointer too (same leave-semantics as closeSession); re-opening the
        // already-current session writes nothing.
        val previousId = _state.value.currentSessionId
        if (!previousId.isNullOrBlank() && previousId != sessionId) {
            val previousTitle = _state.value.currentTitle.ifBlank {
                _state.value.sessions.firstOrNull { it.sessionId == previousId }?.title.orEmpty()
            }
            putHandoffOnLeave(previousId, previousTitle)
        }
        commandPollJob?.cancel()
        legacyReasoning.clear()
        _state.update {
            it.copy(
                currentSessionId = sessionId,
                currentTitle = it.sessions.firstOrNull { s -> s.sessionId == sessionId }?.title ?: "",
                events = emptyList(), loadingHistory = true, liveReasoning = emptyList(),
                pendingQuestions = it.pendingQuestions.filterValues { q -> q.sessionId == sessionId },
                pendingApprovals = it.pendingApprovals.filterValues { a -> a.sessionId == sessionId },
                chatError = null, modelsJson = null, parsedModels = null, modelsError = null,
                projections = it.sessions.firstOrNull { s -> s.sessionId == sessionId }?.projections,
                browserOpen = false,
                compactionText = null,
            )
        }
        loadCompaction(sessionId)
        loadPresets()
        loadSlashCatalog(sessionId)
        // Instant offline open from cache, then network truth merges over it.
        viewModelScope.launch(Dispatchers.IO) {
            val cached = cache.loadEvents(sessionId)
            if (cached.isNotEmpty()) {
                _state.update { s ->
                    if (s.currentSessionId == sessionId && s.events.isEmpty()) s.copy(events = cached, loadingHistory = false) else s
                }
            }
        }
        viewModelScope.launch {
            try {
                val page = c.history(sessionId, maxMessages = 60)
                withContext(Dispatchers.IO) { cache.appendEvents(sessionId, page.events) }
                _state.update { s ->
                    if (s.currentSessionId != sessionId) s else s.copy(
                        events = (s.events + page.events).distinctBy { it.seq }.sortedBy { it.seq },
                        hasMoreHistory = page.hasMore,
                        liveReasoning = page.partialReasoning,
                        projections = page.projections ?: s.projections,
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
                viewModelScope.launch(Dispatchers.IO) { cache.appendEvents(sessionId, page.events) }
                _state.update { cur ->
                    val merged = (page.events + cur.events).distinctBy { it.seq }.sortedBy { it.seq }
                    cur.copy(events = merged, hasMoreHistory = page.hasMore)
                }
            }
        }
    }

    fun closeSession() {
        // spec #20 ticket 18: leaving a session writes the handoff pointer
        // (reference semantics — PUT on leave, not on open). Silent best-effort.
        val leavingId = _state.value.currentSessionId
        val leavingTitle = _state.value.currentTitle.ifBlank {
            _state.value.sessions.firstOrNull { it.sessionId == leavingId }?.title.orEmpty()
        }
        if (!leavingId.isNullOrBlank()) putHandoffOnLeave(leavingId, leavingTitle)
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

    /**
     * Bounded read-only polling of an accepted async slash command
     * (ticket #11). Never re-submits the command; stops on terminal state,
     * attempt/duration budget, or session switch. Outcome lands as one
     * chat entry in [AppUiState.commandOutcomes].
     */
    private fun startCommandPoll(
        sessionId: String,
        command: String,
        submitted: com.dshandroid.app.data.CommandOperation,
    ) {
        val c = client ?: return
        commandPollJob?.cancel()
        commandPollJob = viewModelScope.launch {
            var attempt = 0
            val startedAt = System.currentTimeMillis()
            var lastPhase = com.dshandroid.app.data.CommandPhase.RUNNING
            var lastMessage: String? = submitted.message
            var timedOut = true
            while (attempt < com.dshandroid.app.data.COMMAND_POLL_MAX_ATTEMPTS &&
                System.currentTimeMillis() - startedAt < com.dshandroid.app.data.COMMAND_POLL_MAX_DURATION_MS
            ) {
                kotlinx.coroutines.delay(com.dshandroid.app.data.commandPollDelayMs(attempt))
                if (_state.value.currentSessionId != sessionId) return@launch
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
            if (_state.value.currentSessionId != sessionId) return@launch
            val text = com.dshandroid.app.data.commandOutcomeText(command, lastPhase, lastMessage, timedOut = timedOut)
            _state.update { it.copy(commandOutcomes = (it.commandOutcomes + text).takeLast(20)) }
        }
    }

    fun send(sessionId: String, text: String, attachments: List<ContentBlock>, mode: String = "queue") {
        val c = client ?: return
        _state.update { it.copy(sending = true, chatError = null) }
        viewModelScope.launch {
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
                    if (runCatching { c.operationsSupported() }.getOrDefault(false) && opsExecutor != null) {
                        val payload = promptPayload(sessionId, content, mode)
                        opsExecutor!!.execute("session.prompt", payload, sessionId)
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
                refreshPendingOps()
                _state.update {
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
                    _state.update {
                        it.copy(chatError = if (queued) "No connection — prompt saved to outbox; it will send on reconnect." else (e.message ?: "send failed"))
                    }
                } else {
                    _state.update { it.copy(chatError = e.message ?: "send failed") }
                }
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
    }

    fun answerQuestion(rpcId: String, sessionId: String, answers: List<QuestionAnswer>) {
        val c = client ?: return
        _state.update { it.copy(pendingQuestions = it.pendingQuestions - rpcId) }
        val detail = answers.joinToString("; ") {
            (it.selected + listOfNotNull(it.custom.takeIf { s -> s.isNotBlank() })).joinToString(", ")
        }
        viewModelScope.launch(Dispatchers.IO) {
            journal.append(ApprovalRecord(System.currentTimeMillis(), sessionId, "question", null, "answered", detail.take(600)))
        }
        viewModelScope.launch {
            runCatching { c.respondQuestion(rpcId, sessionId, answers) }
                .onFailure { e -> _state.update { it.copy(chatError = e.message) } }
        }
    }

    fun decideApproval(rpcId: String, sessionId: String, approvalId: String, allowed: Boolean) {
        val c = client ?: return
        val toolName = _state.value.pendingApprovals[rpcId]?.toolName
        _state.update { it.copy(pendingApprovals = it.pendingApprovals - rpcId) }
        viewModelScope.launch(Dispatchers.IO) {
            journal.append(ApprovalRecord(System.currentTimeMillis(), sessionId, "approval", toolName, if (allowed) "allowed-once" else "rejected", null))
        }
        viewModelScope.launch {
            runCatching { c.respondApproval(rpcId, sessionId, approvalId, allowed) }
                .onFailure { e -> _state.update { it.copy(chatError = e.message) } }
        }
    }

    fun loadApprovalHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            val rows = journal.load().map { com.dshandroid.app.ui.chat.ApprovalRow(it.ts, it.sessionId, it.kind, it.toolName, it.outcome, it.detail) }
            _state.update { it.copy(approvalRows = rows) }
        }
    }

    fun clearApprovalHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            journal.clear()
            _state.update { it.copy(approvalRows = emptyList()) }
        }
    }

    // ---------- operations receipts ----------

    private fun ContentBlock.toJson(): kotlinx.serialization.json.JsonObject =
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

    fun refreshPendingOps() {
        viewModelScope.launch(Dispatchers.IO) {
            val rows = opsJournal.loadActive(System.currentTimeMillis())
                .map { com.dshandroid.app.ui.chat.OpRow(it.id, it.method, it.sessionId, it.createdAt, it.phase, it.receiptMissing) }
            _state.update { it.copy(opRows = rows) }
        }
    }

    fun checkPendingOp(id: String) {
        val exec = opsExecutor ?: return
        _state.update { it.copy(checkingOpId = id) }
        viewModelScope.launch {
            try {
                exec.check(id)
            } catch (e: Exception) {
                _state.update { it.copy(chatError = e.message) }
            } finally {
                _state.update { it.copy(checkingOpId = null) }
                refreshPendingOps()
            }
        }
    }

    fun dismissPendingOp(id: String) {
        opsExecutor?.dismiss(id)
        refreshPendingOps()
    }

    // ---------- session extras / subagents / goal ----------

    fun forkSession(sessionId: String) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.forkSession(sessionId) }
                .onSuccess { newId -> refreshSessions(); openSession(newId) }
                .onFailure { e -> _state.update { it.copy(sessionsError = e.message) } }
        }
    }

    fun archiveSession(sessionId: String) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.archiveSession(sessionId) }
                .onSuccess {
                    if (_state.value.currentSessionId == sessionId) closeSession()
                    refreshSessions()
                }
                .onFailure { e -> _state.update { it.copy(sessionsError = e.message) } }
        }
    }

    /** Create a workspace by path, then a session inside it (desktop parity). */
    fun createWorkspaceAndSession(path: String, agentPreset: String? = null) {
        val c = client ?: return
        val clean = path.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            try {
                val ws = c.createWorkspace(clean)
                refreshWorkspaces()
                val id = c.createSession(workspaceId = ws.workspaceId, agentPreset = agentPreset)
                refreshSessions()
                openSession(id)
            } catch (e: Exception) {
                _state.update { it.copy(sessionsError = e.message) }
            }
        }
    }

    fun loadSubagents(parentSessionId: String) {
        val c = client ?: return
        _state.update { it.copy(subagentsLoading = true, subagentsError = null) }
        viewModelScope.launch {
            runCatching { c.listSubagents(parentSessionId) }
                .onSuccess { list ->
                    _state.update { s ->
                        s.copy(
                            subagentsLoading = false,
                            subagentRows = list.map { com.dshandroid.app.ui.chat.SubagentRow(it.id, it.label, it.activity, it.completed, it.mode, it.hasChildren) },
                        )
                    }
                }
                .onFailure { e -> _state.update { it.copy(subagentsLoading = false, subagentsError = e.message) } }
        }
    }

    fun interruptSubagent(parentSessionId: String, childSessionId: String) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.interruptSubagent(parentSessionId, childSessionId) }
                .onSuccess { loadSubagents(parentSessionId) }
                .onFailure { e -> _state.update { it.copy(subagentsError = e.message) } }
        }
    }

    fun goalAction(action: String) {
        val c = client ?: return
        val s = _state.value
        val sessionId = s.currentSessionId ?: return
        viewModelScope.launch {
            runCatching {
                c.goalAction(sessionId, action, s.projections.goalRefId(), s.projections.goalRefRevision())
            }.onFailure { e -> _state.update { it.copy(chatError = e.message) } }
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

    // ---------- pin / workspace meta ----------

    fun refreshWorkspaceMeta() {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.workspaceMeta() }.onSuccess { meta ->
                _state.update { it.copy(pinnedIds = meta.pinned, archivedIds = meta.archived) }
                refreshSessions()
            }
        }
    }

    fun togglePin(sessionId: String) {
        val c = client ?: return
        val pinned = sessionId in _state.value.pinnedIds
        viewModelScope.launch {
            runCatching { if (pinned) c.unpinSession(sessionId) else c.pinSession(sessionId) }
                .onSuccess { ids -> _state.update { it.copy(pinnedIds = ids) } }
                .onFailure { e -> _state.update { it.copy(sessionsError = e.message) } }
        }
    }

    fun unarchiveSession(sessionId: String) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.unarchiveSession(sessionId) }
                .onSuccess { refreshWorkspaceMeta() }
                .onFailure { e -> _state.update { it.copy(sessionsError = e.message) } }
        }
    }

    fun setShowArchived(show: Boolean) = _state.update { it.copy(showArchived = show) }

    // ---------- file inbox ----------

    fun loadInbox() {
        val c = client ?: return
        val key = store.inboxKey()
        _state.update { it.copy(inboxLoading = true, inboxError = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.inboxRegister(key, "DSH Android") }
                val rows = withContext(Dispatchers.IO) { c.inboxList(key) }
                _state.update { s ->
                    s.copy(
                        inboxLoading = false,
                        inboxRows = rows.map { com.dshandroid.app.ui.chat.InboxRow(it.id, it.fileName, it.sizeBytes, it.phase) },
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(inboxLoading = false, inboxError = e.message ?: "Inbox unavailable") }
            }
        }
    }

    fun receiveInbox(row: com.dshandroid.app.ui.chat.InboxRow) {
        val c = client ?: return
        val key = store.inboxKey()
        _state.update { it.copy(inboxLoading = true, inboxError = null) }
        viewModelScope.launch {
            try {
                val accepted = withContext(Dispatchers.IO) { c.inboxAccept(key, row.id) }
                val bytes = withContext(Dispatchers.IO) { c.inboxDownload(row.id, accepted.ticket) }
                if (accepted.sizeBytes > 0 && bytes.size.toLong() != accepted.sizeBytes) throw IllegalStateException("Size mismatch")
                accepted.sha256?.let { expected ->
                    val actual = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, ignoreCase = true)) throw IllegalStateException("Checksum mismatch")
                }
                withContext(Dispatchers.IO) { saveToDownloads(accepted.fileName, bytes) }
                withContext(Dispatchers.IO) { runCatching { c.inboxAck(key, row.id, "downloaded") } }
                _state.update { it.copy(inboxLoading = false, chatError = "Saved to Downloads: ${accepted.fileName}") }
                loadInbox()
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runCatching { c.inboxAck(key, row.id, "failed") } }
                _state.update { it.copy(inboxLoading = false, inboxError = e.message ?: "Receive failed") }
            }
        }
    }

    fun rejectInbox(row: com.dshandroid.app.ui.chat.InboxRow) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.inboxReject(store.inboxKey(), row.id) }
                .onSuccess { loadInbox() }
                .onFailure { e -> _state.update { it.copy(inboxError = e.message) } }
        }
    }

    private fun saveToDownloads(fileName: String, bytes: ByteArray) {
        val ctx = getApplication<Application>()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads insert failed")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Downloads open failed")
        } else {
            @Suppress("DEPRECATION")
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            java.io.File(dir, fileName).writeBytes(bytes)
        }
    }

    // ---------- turn diff ----------

    fun loadTurnChanges(sessionId: String, seq: Long) {
        val c = client ?: return
        _state.update { it.copy(turnChanges = null, turnChangesSeq = seq, turnDiffText = null, selectedDiffIndex = null, turnDiffError = null, turnDiffLoading = true) }
        viewModelScope.launch {
            runCatching { c.changesSummary(sessionId, seq) }
                .onSuccess { tc -> _state.update { it.copy(turnChanges = tc, turnDiffLoading = false) } }
                .onFailure { e -> _state.update { it.copy(turnDiffLoading = false, turnDiffError = e.message ?: "Changes unavailable") } }
        }
    }

    fun loadTurnDiff(sessionId: String, seq: Long, index: Int) {
        val c = client ?: return
        _state.update { it.copy(selectedDiffIndex = index, turnDiffText = null, turnDiffLoading = true, turnDiffError = null) }
        viewModelScope.launch {
            runCatching { c.changesDiff(sessionId, seq, index) }
                .onSuccess { text -> _state.update { it.copy(turnDiffText = text, turnDiffLoading = false) } }
                .onFailure { e -> _state.update { it.copy(turnDiffLoading = false, turnDiffError = e.message ?: "Diff unavailable") } }
        }
    }

    fun closeTurnDiffFile() = _state.update { it.copy(selectedDiffIndex = null, turnDiffText = null) }

    // ---------- composer prefs (issue #6) ----------

    fun setComposerPrefs(prefs: com.dshandroid.app.data.cache.ComposerPrefs) {
        _state.update { it.copy(composerPrefs = prefs) }
        viewModelScope.launch(Dispatchers.IO) { composerPrefsStore.save(prefs) }
    }

    // ---------- notify prefs / peaks ----------

    fun setNotifyPrefs(prefs: com.dshandroid.app.data.cache.NotifyPrefs) {
        val wasPeaks = _state.value.notifyPrefs.peaks
        _state.update { it.copy(notifyPrefs = prefs) }
        viewModelScope.launch(Dispatchers.IO) { notifyPrefsStore.save(prefs) }
        if (prefs.peaks) {
            viewModelScope.launch(Dispatchers.IO) { refreshPeakSchedule() }
        } else if (wasPeaks) {
            com.dshandroid.app.notify.CatchUpWorker.cancelPeak(getApplication())
        }
    }

    private suspend fun refreshPeakSchedule() {
        val c = client ?: return
        val fetched = runCatching { c.peakSchedule() }.getOrNull() ?: return
        withContext(Dispatchers.IO) {
            peakStore.save(fetched, System.currentTimeMillis())
            if (fetched.enabled) {
                com.dshandroid.app.notify.CatchUpWorker.schedulePeakWork(getApplication(), fetched)
            }
        }
    }

    // ---------- profiles / diagnostics ----------

    fun switchProfile(id: String) {
        val profile = _state.value.profiles.firstOrNull { it.id == id } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            profilesStore.setActiveId(id)
            store.save(profile.baseUrl, profile.token)
        }
        val cfg = ConfigStore.Config(profile.baseUrl, profile.token, profile.clientId)
        _state.update { it.copy(config = cfg, activeProfileId = id, profilesError = null, connecting = false) }
        RemoteNotifyService.stop(getApplication())
        startClient(cfg, connectFlow = true, profileId = id)
    }

    fun setRelayConfig(profileId: String, relayCfg: com.dshandroid.app.data.lan.RelayConfig) {
        val error = com.dshandroid.app.data.lan.E2eeValidator.validate(relayCfg)
        if (error != null) {
            _state.update { it.copy(profilesError = "E2EE config invalid: $error") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            relayStore.save(profileId, relayCfg)
            // E2EE profiles address the gateway as the pinned inner hostname.
            val profile = profilesStore.load().firstOrNull { it.id == profileId }
            if (profile != null) {
                profilesStore.upsert(profile.copy(baseUrl = "http://${com.dshandroid.app.data.lan.E2eeValidator.NAME}"))
            }
            _state.update { it.copy(profiles = profilesStore.load(), profilesError = null) }
            withContext(Dispatchers.Main) {
                if (_state.value.activeProfileId == profileId) switchProfile(profileId)
            }
        }
    }

    fun relayConfigFor(profileId: String): com.dshandroid.app.data.lan.RelayConfig? = relayStore.load(profileId)

    fun deleteProfile(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            relayStore.delete(id)
            val updated = profilesStore.delete(id)
            _state.update { it.copy(profiles = updated) }
        }
    }

    fun addProfile(name: String, baseUrl: String, token: String) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        _state.update { it.copy(profilesError = null) }
        viewModelScope.launch {
            try {
                val probeClient = GatewayClient(cleanBase, token.trim(), store.clientId())
                val result = probeClient.probe()
                if (!result.authOk) throw IllegalStateException("Gateway unreachable or token rejected")
                val profile = com.dshandroid.app.data.cache.GatewayProfile(
                    id = java.util.UUID.randomUUID().toString(),
                    name = name.trim().ifBlank { cleanBase },
                    baseUrl = cleanBase, token = token.trim(), clientId = store.clientId(),
                )
                val updated = withContext(Dispatchers.IO) { profilesStore.upsert(profile) }
                _state.update { it.copy(profiles = updated, profilesError = null) }
            } catch (e: Exception) {
                _state.update { it.copy(profilesError = e.message ?: "Add failed") }
            }
        }
    }

    fun autoSelectProfile() {
        val profiles = _state.value.profiles
        if (profiles.size < 2) return
        _state.update { it.copy(autoSelecting = true, profilesError = null) }
        viewModelScope.launch {
            try {
                val results = coroutineScope {
                    profiles.map { p ->
                        async {
                            val client = GatewayClient(p.baseUrl, p.token, p.clientId)
                            p.id to runCatching { client.probe() }.getOrNull()
                        }
                    }.map { it.await() }
                }
                val best = results.filter { it.second?.authOk == true }
                    .minByOrNull { it.second!!.latencyMs }
                if (best == null) {
                    _state.update { it.copy(profilesError = "No reachable gateway") }
                } else if (best.first != _state.value.activeProfileId) {
                    switchProfile(best.first)
                }
            } finally {
                _state.update { it.copy(autoSelecting = false) }
            }
        }
    }

    fun refreshDiagnostics() {
        val c = client ?: return
        val cfg = _state.value.config
        _state.update { it.copy(diagLoading = true) }
        viewModelScope.launch {
            try {
                val health = runCatching { c.health() }.getOrNull()
                val probe = runCatching { c.probe() }.getOrNull()
                val cachedSessions = withContext(Dispatchers.IO) { cache.loadSessions().size }
                val cachedEvents = withContext(Dispatchers.IO) {
                    _state.value.currentSessionId?.let { cache.loadEvents(it, 100000).size } ?: 0
                }
                val pending = withContext(Dispatchers.IO) { opsJournal.loadActive(System.currentTimeMillis()).size }
                _state.update {
                    it.copy(
                        lastHealth = health, lastProbe = probe,
                        diagCachedSessions = cachedSessions, diagCachedEvents = cachedEvents,
                        diagPendingOps = pending, diagLoading = false,
                        tokenStorageText = tokenStorageText(),
                    )
                }
                if (cfg != null) refreshPendingOps()
                loadHostStats()
                loadPlugins()
                val relayText = runCatching { c.relayAdminStatus() }.getOrNull()
                    ?.let { com.dshandroid.app.data.parseRelayStatusSummary(it) }
                val dshText = runCatching { c.dshAdminInfo() }.getOrNull()
                    ?.let { com.dshandroid.app.data.parseDshAdminSummary(it) }
                _state.update { it.copy(relayStatusText = relayText, dshAdminText = dshText) }
                fetchCrashLogs(c)
                fetchHostGatewayDiagnostics(c)
            } catch (e: Exception) {
                _state.update { it.copy(diagLoading = false) }
            }
        }
    }

    /**
     * Ticket #9: loads GET /crash-logs into diagnostics state (called from
     * [refreshDiagnostics], i.e. when Diagnostics opens and on Refresh).
     * Failures land in crashLogsError and clear the loading flag; previous
     * records are kept so a transient failure does not blank the section.
     */
    private suspend fun fetchCrashLogs(c: GatewayApi) {
        _state.update { it.copy(crashLogsLoading = true, crashLogsError = null) }
        try {
            val logs = c.crashLogs()
            _state.update { it.copy(crashLogs = logs, crashLogsLoading = false, crashLogsError = null) }
        } catch (e: CancellationException) {
            _state.update { it.copy(crashLogsLoading = false) }
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(crashLogsLoading = false, crashLogsError = e.message ?: "Crash logs unavailable") }
        }
    }

    /** Standalone crash-logs reload for the diagnostics sheet. */
    fun loadCrashLogs() {
        val c = client ?: return
        viewModelScope.launch { fetchCrashLogs(c) }
    }

    /** Ticket #9: posts the clearly-labeled TEST notification and records the outcome for the sheet. */
    fun sendTestNotification() {
        val posted = RemoteNotifyService.postTestNotification(getApplication())
        _state.update {
            it.copy(
                diagTestNotificationFeedback = if (posted) {
                    "Test notification sent — check your notification shade."
                } else {
                    "Test notification was not posted — check notification permission and channel settings."
                }
            )
        }
    }

    /** Combined at-rest state of the three secret stores, for diagnostics (Step 5). */
    private fun tokenStorageText(): String {
        val statuses = listOf(
            runCatching { profilesStore.vaultStatus() }.getOrNull(),
            runCatching { store.vaultStatus() }.getOrNull(),
            runCatching { relayStore.vaultStatus() }.getOrNull(),
        )
        return when {
            statuses.any { it == VaultStatus.UNDECRYPTABLE } -> "Keystore (undecryptable — reconnect required)"
            statuses.any { it == VaultStatus.KEYSTORE_WITH_PLAIN_BACKUP } -> "Keystore (plain backup retained)"
            statuses.any { it == VaultStatus.KEYSTORE } -> "Keystore"
            else -> "plain (fallback)"
        }
    }

    fun diagnosticsText(): String {
        val s = _state.value
        val h = s.lastHealth
        val p = s.lastProbe
        val lastFrameAgo = s.realtimeLastFrameAt?.let { ((System.currentTimeMillis() - it) / 1000).toString() + "s ago" } ?: "never"
        return buildString {
            appendLine("DSH Android diagnostics — ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
            appendLine("Gateway: ${s.config?.baseUrl ?: "?"}")
            appendLine("Profile: ${s.profiles.firstOrNull { it.id == s.activeProfileId }?.name ?: "?"}")
            appendLine("Gateway version: ${h?.version ?: "?"}")
            appendLine("Status: ${h?.status ?: "?"} (upstreamOk=${h?.upstreamOk})")
            appendLine("Events mux connected: ${h?.muxConnected} / host connected: ${h?.hostConnected}")
            appendLine("Operations receipts supported: ${h?.operationsSupported}")
            appendLine("Probe: reachable=${p?.reachable} authOk=${p?.authOk} latencyMs=${p?.latencyMs}")
            appendLine("Realtime: connected=${s.realtimeConnected} lastFrame=$lastFrameAgo")
            appendLine("Sessions: ${s.sessions.size} (cached=${s.diagCachedSessions})")
            appendLine("Current session cached events: ${s.diagCachedEvents}")
            appendLine("Pending operations: ${s.diagPendingOps}")
            appendLine("Presets: ${s.presets.size}")
            appendLine("Relay: ${s.relayStatusText ?: "?"}")
            appendLine("DSH host: ${s.dshAdminText ?: "?"}")
            appendLine("Plugins: ${s.plugins.size} (${s.plugins.count { it.enabled }} enabled)")
            appendLine("Token storage: ${tokenStorageText()}")
            appendLine("Crash logs: ${s.crashLogs?.records?.size ?: "?"}")
            s.crashLogsError?.let { appendLine("Crash logs error: $it") }
            s.crashLogs?.recovery?.let { appendLine("Crash recovery: enabled=${it.enabled} supervised=${it.supervised} supervisorPid=${it.supervisorPid}") }
            s.crashLogs?.records?.forEach { entry ->
                appendLine(
                    "  ${entry.component}/${entry.kind} at=${entry.at} code=${entry.code ?: "—"} error=${entry.errorName ?: "—"} " +
                        "signal=${entry.signal ?: "—"} exit=${entry.exitCode ?: "—"} attempt=${entry.attempt ?: "—"} " +
                        "frames=${entry.frames.joinToString(",") { frame -> "${frame.file}:${frame.line}:${frame.column}" }}"
                )
            }
            s.hostDescribeError?.let { appendLine("Host describe error: $it") }
            s.hostDescribe?.let { host ->
                appendLine("Host: version=${host.version ?: "?"} cwd=${host.cwd ?: "?"} attachedSessions=${host.attachedSessions ?: "?"} home=${host.home ?: "?"} canOpenPath=${host.canOpenPath} metadataOnly=${host.metadataOnly}")
            }
            s.gatewayDiagnosticsError?.let { appendLine("Gateway diagnostics error: $it") }
            s.gatewayDiagnostics?.let { diag ->
                appendLine("Gateway (/diagnostics): version=${diag.gatewayVersion ?: "?"} protocol=${diag.gatewayProtocol ?: "?"} platform=${diag.gatewayPlatform ?: "?"} node=${diag.gatewayNode ?: "?"} upstream=${diag.upstreamFlavor ?: "?"}")
                appendLine("Gateway events: mux connected=${diag.muxConnected} reconnects=${diag.muxReconnects} host connected=${diag.hostConnected} reconnects=${diag.hostReconnects}")
                diag.recentKindSummary()?.let { appendLine("Gateway recent events: $it") }
            }
        }
    }

    // ---------- LAN discovery / pairing ----------

    fun discoverLan() {
        if (_state.value.lanDiscovering) return
        _state.update { it.copy(lanDiscovering = true, lanHosts = emptyList(), lanError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val found = com.dshandroid.app.data.lan.LanDiscoveryClient(getApplication()).discover { host ->
                    _state.update { s -> if (s.lanHosts.none { it.id == host.id }) s.copy(lanHosts = s.lanHosts + host) else s }
                }
                _state.update { it.copy(lanDiscovering = false, lanHosts = found) }
            } catch (e: com.dshandroid.app.data.lan.LanDiscoveryException) {
                _state.update { it.copy(lanDiscovering = false, lanError = e.code) }
            } catch (e: Exception) {
                _state.update { it.copy(lanDiscovering = false, lanError = e.message ?: "DISCOVERY_FAILED") }
            }
        }
    }

    fun pairLan(host: com.dshandroid.app.data.lan.LanHost, code: String) {
        _state.update { it.copy(lanPairing = true, lanError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val token = com.dshandroid.app.data.lan.LanDiscoveryClient(getApplication()).pair(host, code)
                val profile = com.dshandroid.app.data.cache.GatewayProfile(
                    id = java.util.UUID.randomUUID().toString(),
                    name = host.name.ifBlank { host.server },
                    baseUrl = host.server, token = token, clientId = store.clientId(),
                )
                val updated = profilesStore.upsert(profile)
                profilesStore.setActiveId(profile.id)
                _state.update { s -> s.copy(lanPairing = false, profiles = updated, activeProfileId = profile.id) }
                withContext(Dispatchers.Main) { switchProfile(profile.id) }
            } catch (e: Exception) {
                _state.update { it.copy(lanPairing = false, lanError = e.message ?: "PAIRING_FAILED") }
            }
        }
    }

    // ---------- offline outbox ----------

    fun reloadOutbox() {
        viewModelScope.launch(Dispatchers.IO) {
            val entries = outboxStore.load()
            _state.update { it.copy(outboxEntries = entries) }
        }
    }

    fun flushOutbox() {
        if (_state.value.outboxFlushing) return
        val c = client ?: return
        _state.update { it.copy(outboxFlushing = true) }
        viewModelScope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { outboxStore.load() }
                for (entry in entries) {
                    try {
                        val content = listOf(ContentBlock.Text(entry.text))
                        if (runCatching { c.operationsSupported() }.getOrDefault(false) && opsExecutor != null) {
                            opsExecutor!!.execute("session.prompt", promptPayload(entry.sessionId, content), entry.sessionId)
                        } else {
                            c.prompt(entry.sessionId, content)
                        }
                        withContext(Dispatchers.IO) { outboxStore.remove(entry.id) }
                    } catch (e: com.dshandroid.app.data.OperationsPendingException) {
                        // Receipts journal now tracks this write; drop the outbox copy and stop.
                        refreshPendingOps()
                        withContext(Dispatchers.IO) { outboxStore.remove(entry.id) }
                        break
                    } catch (e: Exception) {
                        break // head-of-line: keep order, retry on next reconnect/manual flush
                    }
                }
                reloadOutbox()
            } finally {
                _state.update { it.copy(outboxFlushing = false) }
            }
        }
    }

    fun discardOutboxEntry(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            outboxStore.remove(id)
            reloadOutbox()
        }
    }

    // ---------- onboarding / host search / skills / @refs ----------

    fun markOnboardingSeen() {
        store.onboardingSeen = true
        _state.update { it.copy(onboardingSeen = true) }
    }

    private var hostSearchJob: Job? = null

    fun searchHost(query: String) {
        val c = client ?: return
        hostSearchJob?.cancel()
        val q = query.trim()
        if (q.length < 3) {
            _state.update { it.copy(hostHits = emptyList(), hostSearchLoading = false, hostSearchUnsupported = false, hostSearchError = null) }
            return
        }
        _state.update { it.copy(hostSearchLoading = true) }
        hostSearchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(600)
            runCatching { c.searchSessions(q) }
                .onSuccess { hits -> _state.update { it.copy(hostHits = hits, hostSearchLoading = false, hostSearchUnsupported = false, hostSearchError = null) } }
                .onFailure { e ->
                    val unsupported = e.message?.contains("search-disabled", ignoreCase = true) == true ||
                        e.message?.contains("search is disabled", ignoreCase = true) == true
                    _state.update {
                        it.copy(
                            hostHits = emptyList(), hostSearchLoading = false,
                            hostSearchUnsupported = unsupported,
                            hostSearchError = if (unsupported) null else e.message,
                        )
                    }
                }
        }
    }

    fun loadSkills() {
        val c = client ?: return
        _state.update { it.copy(skillsLoading = true, skillsError = null) }
        viewModelScope.launch {
            runCatching { c.skillsCenterList() }
                .onSuccess { _state.update { s -> s.copy(skillItems = it, skillsLoading = false) } }
                .onFailure { e -> _state.update { it.copy(skillsLoading = false, skillsError = e.message ?: "Skills unavailable") } }
        }
    }

    fun openSkill(item: com.dshandroid.app.data.SkillCenterItem) {
        val c = client ?: return
        _state.update { it.copy(skillDetailLoading = true, skillDetailError = null, skillDetail = null) }
        viewModelScope.launch {
            runCatching { c.skillsCenterRead(item.id) }
                .onSuccess { _state.update { s -> s.copy(skillDetail = it, skillDetailLoading = false) } }
                .onFailure { e -> _state.update { it.copy(skillDetailLoading = false, skillDetailError = e.message ?: "Skill unreadable") } }
        }
    }

    fun closeSkill() = _state.update { it.copy(skillDetail = null, skillDetailError = null, skillDetailLoading = false) }

    fun loadAtRefs(sessionId: String) {
        if (_state.value.atRefsSessionId == sessionId) return
        val c = client ?: return
        val cwd = _state.value.sessions.firstOrNull { it.sessionId == sessionId }?.cwd
        viewModelScope.launch {
            runCatching { c.fsList(cwd) }
                .onSuccess { res ->
                    _state.update {
                        it.copy(
                            atRefEntries = res.entries.filter { e -> !e.isDir }.take(60),
                            atRefsSessionId = sessionId,
                        )
                    }
                }
        }
    }

    // ---------- theme / schedules / host stats ----------

    fun setThemeSeed(index: Int) {
        store.themeSeed = index
        _state.update { it.copy(themeSeed = index) }
    }

    fun loadSchedules() {
        val c = client ?: return
        _state.update { it.copy(schedulesLoading = true, schedulesError = null) }
        viewModelScope.launch {
            runCatching { c.scheduleList() }
                .onSuccess { page -> _state.update { it.copy(scheduleTasks = page.items, schedulesLoading = false) } }
                .onFailure { e -> _state.update { it.copy(schedulesLoading = false, schedulesError = e.message ?: "Schedules unavailable") } }
        }
    }

    fun loadHostStats() {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.hostStatsSummary(7) }
                .onSuccess { _state.update { s -> s.copy(hostStats = it) } }
        }
    }

    fun saveScheduleEditor(
        original: com.dshandroid.app.data.ScheduleTask?,
        title: String, prompt: String, kind: String, timingValue: String,
        zone: String, weekdays: String, destination: String, sessionId: String, cwd: String,
    ) {
        val c = client ?: return
        _state.update { it.copy(scheduleSaving = true, schedulesError = null, scheduleFeedback = null) }
        viewModelScope.launch {
            try {
                val timing = com.dshandroid.app.data.ScheduleTiming.build(kind, timingValue, zone, weekdays)
                if (original == null) {
                    val patch = com.dshandroid.app.data.scheduleCreatePatch(title, prompt, timing, destination, sessionId, cwd)
                    scheduleWrite("schedule.create", patch) { c.scheduleCreate(patch) }
                } else {
                    val fresh = c.scheduleView(original.id)
                    if (fresh.updatedAt != original.updatedAt) {
                        throw IllegalStateException("This automation was changed elsewhere — refresh and reopen the editor.")
                    }
                    val timingChanged = kind != original.kind || zone != (original.timeZone ?: "") ||
                        timingValue != initialTimingValue(original) || weekdays != original.weekdays.joinToString(",")
                    val targetChanged = destination != original.targetKind ||
                        if (destination == "session") sessionId != original.targetSessionId else cwd != (original.targetCwd ?: "")
                    val patch = com.dshandroid.app.data.scheduleEditPatch(
                        original, title, prompt, timingChanged, timing, targetChanged, destination, sessionId, cwd,
                    )
                    if (patch.isEmpty()) {
                        _state.update { it.copy(scheduleSaving = false) }
                        return@launch
                    }
                    val payload = kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(original.id))
                        put("action", kotlinx.serialization.json.JsonPrimitive("update"))
                        put("expectedUpdatedAt", original.updatedAt?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
                        put("patch", patch)
                    }
                    scheduleWrite("schedule.edit", payload) { c.scheduleEdit(original.id, original.updatedAt, patch) }
                }
                _state.update { it.copy(scheduleFeedback = "Saved to host.", scheduleSaving = false) }
                loadSchedules()
            } catch (e: com.dshandroid.app.data.OperationsPendingException) {
                refreshPendingOps()
                _state.update {
                    it.copy(scheduleSaving = false, schedulesError = "Write unconfirmed (operation ${e.operationId}). Check Pending operations before retrying.")
                }
            } catch (e: Exception) {
                _state.update { it.copy(scheduleSaving = false, schedulesError = e.message ?: "Save failed") }
            }
        }
    }

    private fun initialTimingValue(task: com.dshandroid.app.data.ScheduleTask): String = when (task.kind) {
        "at" -> task.scheduledAt ?: ""
        "after" -> task.afterSeconds?.toString() ?: ""
        "every" -> task.everySeconds?.toString() ?: ""
        "daily", "weekly" -> task.time ?: ""
        "cron" -> task.expression ?: ""
        "rrule" -> task.rrule ?: ""
        else -> task.scheduledAt ?: ""
    }

    private suspend fun scheduleWrite(method: String, payload: JsonObject, direct: suspend () -> Unit) {
        val c = client ?: return
        if (runCatching { c.operationsSupported() }.getOrDefault(false) && opsExecutor != null) {
            opsExecutor!!.execute(method, payload, null)
        } else {
            direct()
        }
    }

    fun runSchedule(task: com.dshandroid.app.data.ScheduleTask) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val payload = kotlinx.serialization.json.buildJsonObject {
                    put("id", kotlinx.serialization.json.JsonPrimitive(task.id))
                }
                scheduleWrite("schedule.run", payload) { c.scheduleRun(task.id) }
                _state.update { it.copy(scheduleFeedback = "Host confirmed delivery (not completion).") }
                loadSchedules()
            } catch (e: Exception) {
                _state.update { it.copy(schedulesError = e.message) }
            }
        }
    }

    fun toggleSchedule(task: com.dshandroid.app.data.ScheduleTask) {
        val c = client ?: return
        val activate = task.status == "paused"
        viewModelScope.launch {
            try {
                val patch = kotlinx.serialization.json.buildJsonObject {
                    put("active", kotlinx.serialization.json.JsonPrimitive(activate))
                }
                val payload = kotlinx.serialization.json.buildJsonObject {
                    put("id", kotlinx.serialization.json.JsonPrimitive(task.id))
                    put("action", kotlinx.serialization.json.JsonPrimitive("update"))
                    put("expectedUpdatedAt", task.updatedAt?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
                    put("patch", patch)
                }
                scheduleWrite("schedule.edit", payload) { c.scheduleEdit(task.id, task.updatedAt, patch) }
                loadSchedules()
            } catch (e: Exception) {
                _state.update { it.copy(schedulesError = e.message) }
            }
        }
    }

    fun deleteSchedule(task: com.dshandroid.app.data.ScheduleTask) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val payload = kotlinx.serialization.json.buildJsonObject {
                    put("id", kotlinx.serialization.json.JsonPrimitive(task.id))
                    put("action", kotlinx.serialization.json.JsonPrimitive("delete"))
                    put("expectedUpdatedAt", task.updatedAt?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
                }
                scheduleWrite("schedule.edit", payload) { c.scheduleDelete(task.id, task.updatedAt) }
                loadSchedules()
            } catch (e: Exception) {
                _state.update { it.copy(schedulesError = e.message) }
            }
        }
    }

    // ---------- announcements ----------

    private fun appVersionName(): String =
        runCatching {
            getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0).versionName
        }.getOrNull() ?: "0.0.0"

    /** Installed app version for the update-check sheet (backlog B7). */
    fun currentVersionName(): String = appVersionName()

    fun loadAnnouncements() {
        val c = client ?: return
        _state.update { it.copy(announcementsLoading = true, announcementsError = null) }
        viewModelScope.launch {
            runCatching { c.fetchAnnouncements(appVersionName()) }
                .onSuccess { list ->
                    _state.update { it.copy(announcements = list, announcementsLoading = false) }
                }
                .onFailure { e -> _state.update { it.copy(announcementsLoading = false, announcementsError = e.message) } }
        }
    }

    fun markAnnouncementsSeen() {
        val seen = _state.value.annSeenIds + _state.value.announcements.map { it.id }
        store.seenAnnouncements = seen
        _state.update { it.copy(annSeenIds = seen) }
    }

    fun submitAnnouncementVote(
        announcement: com.dshandroid.app.data.Announcement,
        answers: List<com.dshandroid.app.data.AnnAnswer>,
    ) {
        val c = client ?: return
        val poll = announcement.poll ?: return
        _state.update { it.copy(annSubmitting = true, announcementsError = null) }
        viewModelScope.launch {
            try {
                val version = runCatching {
                    getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0).versionName
                }.getOrNull() ?: "dev"
                c.submitAnnouncementVote(announcement.id, poll.id, poll.legacy, answers, version)
                val voted = _state.value.annVotedIds + announcement.id
                store.votedAnnouncements = voted
                _state.update { it.copy(annVotedIds = voted, annSubmitting = false) }
            } catch (e: Exception) {
                _state.update { it.copy(annSubmitting = false, announcementsError = e.message ?: "Vote failed") }
            }
        }
    }

    // ---------- presets / schedule history / plugins ----------

    fun loadAgentPresets() {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.agentPresetsList() }
                .onSuccess { _state.update { s -> s.copy(agentPresets = it) } }
        }
    }

    fun loadScheduleHistory(task: com.dshandroid.app.data.ScheduleTask) {
        val c = client ?: return
        _state.update { it.copy(historyTask = task, historyLoading = true, historyError = null, scheduleHistoryPage = null) }
        viewModelScope.launch {
            runCatching { c.scheduleHistory(task.id) }
                .onSuccess { _state.update { s -> s.copy(scheduleHistoryPage = it, historyLoading = false) } }
                .onFailure { e -> _state.update { it.copy(historyLoading = false, historyError = e.message ?: "History unavailable") } }
        }
    }

    fun loadMoreScheduleHistory() {
        val c = client ?: return
        val task = _state.value.historyTask ?: return
        val before = _state.value.scheduleHistoryPage?.nextBefore ?: return
        viewModelScope.launch {
            runCatching { c.scheduleHistory(task.id, before = before) }
                .onSuccess { page ->
                    _state.update { s ->
                        val merged = (s.scheduleHistoryPage?.records ?: emptyList()) + page.records
                        s.copy(scheduleHistoryPage = page.copy(records = merged.distinctBy { it.messageId }))
                    }
                }
        }
    }

    fun checkDelivery(record: com.dshandroid.app.data.DeliveryRecord) {
        val c = client ?: return
        val sessionId = record.targetSessionId ?: return
        viewModelScope.launch {
            _state.update { it.copy(deliveryStatuses = it.deliveryStatuses + (record.messageId to "checking")) }
            val status = runCatching { c.deliveryStatus(sessionId, record.messageId) }.getOrNull() ?: "unverified"
            _state.update { it.copy(deliveryStatuses = it.deliveryStatuses + (record.messageId to status)) }
        }
    }

    fun loadPlugins() {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.pluginsState() }
                .onSuccess { _state.update { s -> s.copy(plugins = it) } }
        }
    }

    // ---------- backlog B3-B25 ----------

    /** B5: attention inbox over classified pending state + running sessions (pure reducer). */
    fun attentionInbox(): com.dshandroid.app.data.AttentionInbox {
        val s = _state.value
        fun titleOf(sessionId: String): String =
            s.sessions.firstOrNull { it.sessionId == sessionId }?.title?.takeIf { it.isNotBlank() }
                ?: "Session …${sessionId.takeLast(8)}"
        return com.dshandroid.app.data.buildAttentionInbox(
            approvals = s.pendingApprovals.values.map { frame ->
                com.dshandroid.app.data.AttentionEntry(
                    kind = com.dshandroid.app.data.AttentionKind.APPROVAL,
                    sessionId = frame.sessionId,
                    title = titleOf(frame.sessionId),
                    detail = frame.toolName ?: frame.approvalId,
                )
            },
            questions = s.pendingQuestions.values.flatMap { frame ->
                frame.questions.map { q ->
                    com.dshandroid.app.data.AttentionEntry(
                        kind = com.dshandroid.app.data.AttentionKind.QUESTION,
                        sessionId = frame.sessionId,
                        title = titleOf(frame.sessionId),
                        detail = q.question?.take(80) ?: q.header ?: frame.rpcId,
                    )
                }
            },
            runningSessions = s.sessions.filter { it.running }.map { session ->
                com.dshandroid.app.data.AttentionEntry(
                    kind = com.dshandroid.app.data.AttentionKind.RUNNING,
                    sessionId = session.sessionId,
                    title = session.title.takeIf { it.isNotBlank() } ?: "Untitled session",
                )
            },
        )
    }

    /** B3: downloads the session export zip into memory; the UI saves it via SAF. */
    fun exportSession(sessionId: String) {
        val c = client ?: return
        _state.update { it.copy(exportLoading = true, exportError = null, exportReady = false) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.exportSession(sessionId) } }
                .onSuccess { bytes ->
                    pendingExportBytes = bytes
                    _state.update { it.copy(exportLoading = false, exportReady = true) }
                }
                .onFailure { e ->
                    _state.update { it.copy(exportLoading = false, exportError = e.message ?: "Export failed") }
                }
        }
    }

    /** Hands the downloaded export bytes to the UI saver and clears the buffer. */
    fun consumeExportBytes(): ByteArray? {
        val bytes = pendingExportBytes
        pendingExportBytes = null
        _state.update { it.copy(exportReady = false) }
        return bytes
    }

    fun clearExport() {
        pendingExportBytes = null
        _state.update { it.copy(exportReady = false, exportError = null) }
    }

    /** B4: loads the host permission-preset catalog (with sandbox fallback). */
    fun loadPermissionCatalog() {
        val c = client ?: return
        _state.update { it.copy(permissionLoading = true, permissionError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.permissionPresetsCatalog() } }
                .onSuccess { catalog ->
                    _state.update { it.copy(permissionCatalog = catalog, permissionLoading = false) }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            permissionCatalog = null, permissionLoading = false,
                            permissionError = (e.message ?: "Catalog unavailable") +
                                " — showing sandbox-mode fallback.",
                        )
                    }
                }
        }
    }

    /** B4: applies a preset via the `/permission <value>` slash command (web parity). */
    fun setPermissionPreset(sessionId: String, value: String) {
        val c = client ?: return
        _state.update { it.copy(permissionFeedback = "Switching to $value…") }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.sendCommand(sessionId, "/permission $value") } }
                .onSuccess { submit ->
                    val op = submit.operation
                    if (submit.accepted && op != null) startCommandPoll(sessionId, "/permission $value", op)
                    _state.update { it.copy(permissionFeedback = "Requested $value — watching for the host outcome.") }
                }
                .onFailure { e -> _state.update { it.copy(permissionFeedback = e.message ?: "Preset switch failed") } }
        }
    }

    /** B8: loads the host prompt queue snapshot for the open session. */
    fun loadQueue(sessionId: String) {
        val c = client ?: return
        _state.update { it.copy(queueLoading = true, queueError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.queueState(sessionId) } }
                .onSuccess { snap -> _state.update { it.copy(queueSnapshot = snap, queueLoading = false) } }
                .onFailure { e -> _state.update { it.copy(queueLoading = false, queueError = e.message ?: "Queue unavailable") } }
        }
    }

    /**
     * B8: mutates one queue item (steer/remove/edit). Re-reads the snapshot
     * first and sends the current content as expectedContent for edits, so a
     * stale editor can never overwrite a changed item (host-queue parity).
     */
    fun updateQueueItem(sessionId: String, itemId: String, kind: String, newText: String? = null) {
        val c = client ?: return
        _state.update { it.copy(queueLoading = true, queueFeedback = null, queueError = null) }
        viewModelScope.launch {
            try {
                val snap = withContext(Dispatchers.IO) { c.queueState(sessionId) }
                val item = snap.items.firstOrNull { it.id == itemId }
                if (item == null || !com.dshandroid.app.data.queueItemActionable(item)) {
                    _state.update { it.copy(queueLoading = false, queueFeedback = "Item is no longer pending.") }
                    return@launch
                }
                if (kind == "steer" && (item.placement != "queued" || !snap.running)) {
                    _state.update { it.copy(queueLoading = false, queueFeedback = "This turn no longer accepts steering.") }
                    return@launch
                }
                val action = com.dshandroid.app.data.queueActionObject(kind, newText)
                val expected = if (kind == "edit") item.content else null
                val accepted = withContext(Dispatchers.IO) { c.updateQueue(sessionId, itemId, action, expected) }
                _state.update {
                    it.copy(
                        queueLoading = false,
                        queueFeedback = if (accepted) "Host accepted the queue change." else "Host did not confirm the queue change.",
                    )
                }
                val fresh = runCatching { withContext(Dispatchers.IO) { c.queueState(sessionId) } }.getOrNull()
                if (fresh != null) _state.update { it.copy(queueSnapshot = fresh) }
            } catch (e: Exception) {
                _state.update { it.copy(queueLoading = false, queueFeedback = e.message ?: "Queue update failed (not retried)") }
            }
        }
    }

    /** B8: steers every queued item in order (snapshot order), one updateQueue each. */
    fun steerAllQueued(sessionId: String) {
        val c = client ?: return
        _state.update { it.copy(queueLoading = true, queueFeedback = null, queueError = null) }
        viewModelScope.launch {
            try {
                val snap = withContext(Dispatchers.IO) { c.queueState(sessionId) }
                if (!snap.running) {
                    _state.update { it.copy(queueLoading = false, queueFeedback = "No turn is running to steer into.") }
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
                _state.update {
                    it.copy(queueLoading = false, queueFeedback = "Host accepted $acceptedCount steered item(s).")
                }
                val fresh = runCatching { withContext(Dispatchers.IO) { c.queueState(sessionId) } }.getOrNull()
                if (fresh != null) _state.update { it.copy(queueSnapshot = fresh) }
            } catch (e: Exception) {
                _state.update { it.copy(queueLoading = false, queueFeedback = e.message ?: "Steer failed (not retried)") }
            }
        }
    }

    /** B13: on-demand AI summary for an auto-review-denied approval (consent-gated in UI). */
    fun explainApproval(sessionId: String, approvalId: String, reason: String?) {
        val c = client ?: return
        val key = "$sessionId:$approvalId"
        if (!com.dshandroid.app.data.isAutoReviewDenial(reason)) {
            _state.update { it.copy(approvalSummaryError = "AI summary is only available for auto-review denials.") }
            return
        }
        _state.update { it.copy(approvalSummaryLoadingKey = key, approvalSummaryError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.approvalSummary(sessionId, approvalId, null) } }
                .onSuccess { summary ->
                    _state.update {
                        it.copy(
                            approvalSummaryLoadingKey = null,
                            approvalSummaries = if (summary == null) it.approvalSummaries
                            else it.approvalSummaries + (key to summary),
                        )
                    }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            approvalSummaryLoadingKey = null,
                            approvalSummaryError = (e.message ?: "Summary unavailable") +
                                " — it may have cost tokens; not retried automatically.",
                        )
                    }
                }
        }
    }

    /** B9: submits the general feedback form (draft kept in the sheet on failure). */
    fun submitFeedback(
        type: String,
        message: String,
        contact: String,
        includeDiagnostics: Boolean,
        includeCrashLogs: Boolean,
    ) {
        val c = client ?: return
        val body = runCatching {
            com.dshandroid.app.data.buildFeedbackBody(
                type = type,
                message = message,
                contact = contact,
                appVersion = appVersionName(),
                includeDiagnostics = includeDiagnostics,
                includeCrashLogs = includeCrashLogs,
            )
        }.getOrElse { e ->
            _state.update { it.copy(feedbackResult = e.message ?: "Invalid feedback") }
            return
        }
        _state.update { it.copy(feedbackSending = true, feedbackResult = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.submitFeedback(body) } }
                .onSuccess { _state.update { it.copy(feedbackSending = false, feedbackResult = "Feedback sent. Thank you!") } }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            feedbackSending = false,
                            feedbackResult = (e.message ?: "Feedback failed") + " — your text is preserved; you can retry.",
                        )
                    }
                }
        }
    }

    fun clearFeedbackResult() = _state.update { it.copy(feedbackResult = null) }

    /** B10: loads the doctor target (plugin path + registered workspaces). */
    fun loadDoctorTarget() {
        val c = client ?: return
        _state.update { it.copy(doctorLoading = true, doctorError = null) }
        viewModelScope.launch {
            val target = runCatching { withContext(Dispatchers.IO) { c.doctorTarget() } }.getOrNull()
            _state.update {
                it.copy(
                    doctorLoading = false,
                    doctorTarget = target,
                    doctorError = if (target == null) "Doctor target unavailable on this host — the prompt can still be copied." else null,
                )
            }
        }
    }

    /**
     * B10: starts a read-only doctor session: creates a fresh session in the
     * chosen workspace (or the loaded plugin directory) and sends the
     * diagnostic prompt, then opens it. When creation succeeds but the prompt
     * fails, the session is still opened and [doctorPromptText] holds the
     * prompt for manual send (web parity).
     */
    fun startDoctorSession(symptom: String, workspaceId: String?, cwd: String?, includeDiagnostics: Boolean) {
        val c = client ?: return
        val target = _state.value.doctorTarget
        val targetLabel = when {
            workspaceId != null -> target?.workspaces?.firstOrNull { it.workspaceId == workspaceId }
                ?.let { "Diagnose in workspace ${it.title.ifBlank { it.path }} (${it.path})." }
            cwd != null -> "Diagnose the currently loaded dsh-remote-plugin at $cwd."
            else -> null
        }
        val promptText = com.dshandroid.app.data.buildDoctorPrompt(
            symptom = symptom,
            environmentLines = listOf(
                "DSH Android ${appVersionName()}",
                "Gateway: ${_state.value.config?.baseUrl ?: "?"}",
                "Gateway version: ${_state.value.lastHealth?.version ?: "?"}",
                "Realtime: ${if (_state.value.realtimeConnected) "connected" else "disconnected"}",
            ),
            targetLabel = targetLabel,
            diagnosticsText = if (includeDiagnostics) diagnosticsText() else null,
        )
        _state.update { it.copy(doctorStarting = true, doctorError = null) }
        viewModelScope.launch {
            var createdId: String? = null
            try {
                createdId = withContext(Dispatchers.IO) { c.createSession(workspaceId = workspaceId, cwd = cwd) }
                withContext(Dispatchers.IO) {
                    c.prompt(createdId!!, listOf(ContentBlock.Text(promptText)), mode = "queue")
                }
                _state.update { it.copy(doctorStarting = false) }
                openSession(createdId)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        doctorStarting = false,
                        doctorError = if (createdId != null) {
                            "Doctor session created but the prompt was not sent — it is kept in the sheet for copying."
                        } else {
                            e.message ?: "Could not start the doctor session"
                        },
                    )
                }
                if (createdId != null) openSession(createdId)
            }
        }
    }

    /** Diagnostic prompt text for copy/manual-send fallback (B10). */
    fun doctorPromptText(): String = com.dshandroid.app.data.buildDoctorPrompt(
        symptom = "",
        environmentLines = listOf("DSH Android ${appVersionName()}"),
        targetLabel = null,
        diagnosticsText = diagnosticsText(),
    )

    /** B12: loads the task board + teams for one workspace (read-only). */
    fun loadBoards(workspaceId: String) {
        val c = client ?: return
        _state.update { it.copy(tasksLoading = true, tasksError = null) }
        viewModelScope.launch {
            val boardResult = runCatching { withContext(Dispatchers.IO) { c.taskBoard(workspaceId) } }
            val teamsResult = runCatching { withContext(Dispatchers.IO) { c.teamsBoard(workspaceId) } }
            val board = boardResult.getOrNull()
            val teams = teamsResult.getOrNull()
            val failureDetail = boardResult.exceptionOrNull()?.message
                ?: teamsResult.exceptionOrNull()?.message
            _state.update {
                it.copy(
                    tasksLoading = false,
                    taskBoard = board,
                    teamsBoard = teams,
                    tasksError = when {
                        board == null && teams == null ->
                            "Boards unavailable on this host." +
                                (failureDetail?.let { " ($it)" } ?: "")
                        board != null && !board.available && teams != null && !teams.available ->
                            "No compatible board service on this host (check plugin diagnostics)."
                        else -> null
                    },
                )
            }
        }
    }

    /** B16: creates a folder in the current browser directory and reloads it. */
    fun createBrowserFolder(name: String) {
        val c = client ?: return
        val parent = _state.value.browserPath
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.fsMkdir(parent, name.trim()) } }
                .onSuccess { loadBrowser(parent) }
                .onFailure { e -> _state.update { it.copy(browserError = e.message ?: "Create folder failed") } }
        }
    }

    /** B16: loads a text preview for a browser file. */
    fun loadBrowserPreview(path: String) {
        val c = client ?: return
        _state.update { it.copy(browserPreviewLoading = true, browserPreviewError = null, browserPreview = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.fsPreview(path) } }
                .onSuccess { preview -> _state.update { it.copy(browserPreview = preview, browserPreviewLoading = false) } }
                .onFailure { e ->
                    _state.update { it.copy(browserPreviewLoading = false, browserPreviewError = e.message ?: "Preview unavailable") }
                }
        }
    }

    fun clearBrowserPreview() {
        _state.update { it.copy(browserPreview = null, browserPreviewError = null, browserPreviewLoading = false) }
    }

    /** B16/B21: saves a host file (preview target) to system Downloads. */
    fun downloadBrowserFile(path: String, name: String) {
        val c = client ?: return
        _state.update { it.copy(downloadFeedback = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = c.fsFile(path)
                    saveToDownloads(name, bytes)
                }
            }.onSuccess { _state.update { it.copy(downloadFeedback = "Saved to Downloads: $name") } }
                .onFailure { e -> _state.update { it.copy(downloadFeedback = e.message ?: "Download failed") } }
        }
    }

    /** B21: saves a session attachment (image block) to system Downloads. */
    fun downloadSessionAttachment(sessionId: String, attachmentId: String, fileName: String) {
        val c = client ?: return
        _state.update { it.copy(downloadFeedback = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = c.sessionFile(sessionId, attachmentId)
                    saveToDownloads(fileName, bytes)
                }
            }.onSuccess { _state.update { it.copy(downloadFeedback = "Saved to Downloads: $fileName") } }
                .onFailure { e -> _state.update { it.copy(downloadFeedback = e.message ?: "Download failed") } }
        }
    }

    fun clearDownloadFeedback() = _state.update { it.copy(downloadFeedback = null) }

    // ---------- B17: workbench ----------

    private fun workbenchStore(): com.dshandroid.app.data.cache.WorkbenchOrderStore =
        com.dshandroid.app.data.cache.WorkbenchOrderStore(cacheDir, _state.value.activeProfileId ?: "default")

    fun loadWorkbench() {
        val c = client ?: return
        _state.update { it.copy(workbenchLoading = true, workbenchError = null) }
        viewModelScope.launch {
            val binding = runCatching { withContext(Dispatchers.IO) { c.workbench() } }.getOrNull()
            val order = withContext(Dispatchers.IO) { workbenchStore().load() }
            _state.update {
                it.copy(
                    workbenchLoading = false,
                    workbench = binding,
                    workbenchOrder = order,
                    workbenchError = if (binding == null) "Workbench unavailable on this gateway." else null,
                )
            }
        }
    }

    fun bindWorkbench(path: String) {
        val c = client ?: return
        val clean = path.trim()
        if (clean.isEmpty()) {
            _state.update { it.copy(workbenchError = "Enter an absolute directory path.") }
            return
        }
        _state.update { it.copy(workbenchLoading = true, workbenchError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.workbenchBind(clean) } }
                .onSuccess { binding -> _state.update { it.copy(workbenchLoading = false, workbench = binding) } }
                .onFailure { e ->
                    _state.update { it.copy(workbenchLoading = false, workbenchError = e.message ?: "Bind failed") }
                }
        }
    }

    fun unbindWorkbench() {
        val c = client ?: return
        _state.update { it.copy(workbenchLoading = true, workbenchError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.workbenchUnbind() } }
                .onSuccess { binding -> _state.update { it.copy(workbenchLoading = false, workbench = binding) } }
                .onFailure { e ->
                    _state.update { it.copy(workbenchLoading = false, workbenchError = e.message ?: "Unbind failed") }
                }
        }
    }

    /** B17 reorder commit: persists the client-local order (project or session list). */
    fun setWorkbenchOrder(order: com.dshandroid.app.data.cache.WorkbenchOrder) {
        _state.update { it.copy(workbenchOrder = order) }
        viewModelScope.launch(Dispatchers.IO) { workbenchStore().save(order) }
    }

    /** B19: forks the open session at a recorded turn seq (decision action). */
    fun forkTurnAt(sessionId: String, atSeq: Long) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.forkSession(sessionId, atSeq) } }
                .onSuccess {
                    _state.update { it.copy(turnDiffActionFeedback = "Forked from seq $atSeq — see the new session in the list.") }
                    refreshSessions()
                }
                .onFailure { e ->
                    _state.update { it.copy(turnDiffActionFeedback = e.message ?: "Fork failed") }
                }
        }
    }

    /**
     * B19 revert-ask: the host has no revert RPC, so the decision action asks
     * the agent (a normal prompt, single attempt) to revert the turn's files.
     */
    fun askRevertTurn(sessionId: String, atSeq: Long, files: List<String>) {
        val c = client ?: return
        val fileList = files.take(20).joinToString("\n") { "- $it" }
        val text = "Please revert the file changes from your turn ending at seq $atSeq" +
            if (fileList.isNotEmpty()) ":\n$fileList" else "." +
            "\nRestore those files to their state before that turn, then confirm what you changed."
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { c.prompt(sessionId, listOf(ContentBlock.Text(text)), mode = "queue") }
            }.onSuccess {
                _state.update { it.copy(turnDiffActionFeedback = "Asked the agent to revert that turn.") }
            }.onFailure { e ->
                _state.update { it.copy(turnDiffActionFeedback = (e.message ?: "Revert-ask failed") + " — not retried automatically.") }
            }
        }
    }

    fun clearTurnDiffActionFeedback() = _state.update { it.copy(turnDiffActionFeedback = null) }

    /** B20: loads per-session cost insights for the open session. */
    fun loadSessionCost(sessionId: String) {
        val c = client ?: return
        _state.update { it.copy(costLoading = true, costError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.sessionCostInsights(sessionId) } }
                .onSuccess { cost -> _state.update { it.copy(sessionCost = cost, costLoading = false) } }
                .onFailure { e ->
                    _state.update { it.copy(costLoading = false, costError = e.message ?: "Cost insights unavailable") }
                }
        }
    }

    /** B18: probes every saved profile (health/auth/session count) for the overview. */
    fun loadHostsOverview() {
        val profiles = _state.value.profiles
        if (profiles.isEmpty()) return
        _state.update { it.copy(hostsLoading = true) }
        viewModelScope.launch {
            val activeId = _state.value.activeProfileId
            val rows = profiles.map { profile ->
                viewModelScope.async {
                    val cfg = ConfigStore.Config(profile.baseUrl, profile.token, profile.clientId)
                    val relayCfg = runCatching { withContext(Dispatchers.IO) { relayStore.load(profile.id) } }.getOrNull()
                    val api = RelayClientFactory.build(cfg, relayCfg)
                    val probe = runCatching { withContext(Dispatchers.IO) { api.probe() } }.getOrNull()
                    val count = if (profile.id == activeId) _state.value.sessions.size
                    else runCatching { withContext(Dispatchers.IO) { api.listSessions().size } }.getOrNull()
                    HostOverviewRow(
                        profileId = profile.id,
                        name = profile.name,
                        baseUrl = profile.baseUrl,
                        active = profile.id == activeId,
                        reachable = probe?.reachable ?: false,
                        authOk = probe?.authOk ?: false,
                        latencyMs = probe?.latencyMs ?: -1L,
                        sessionCount = count,
                        error = probe?.error,
                    )
                }
            }.map { it.await() }
            _state.update { it.copy(hostsOverview = rows, hostsLoading = false) }
        }
    }

    /** B7: checks GitHub Releases for a newer DSH Android build (own repo only). */
    fun checkAppUpdate() {
        if (_state.value.appUpdateChecking) return
        _state.update { it.copy(appUpdateChecking = true, appUpdateError = null) }
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    val request = okhttp3.Request.Builder()
                        .url(com.dshandroid.app.data.appUpdateApiUrl())
                        .header("User-Agent", "DSH-Android/${appVersionName()}")
                        .header("Accept", "application/vnd.github+json")
                        .get()
                        .build()
                    val client = okhttp3.OkHttpClient.Builder()
                        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                    client.newCall(request).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            throw IllegalStateException("Update check failed: HTTP ${response.code}")
                        }
                        val element = runCatching {
                            kotlinx.serialization.json.Json.parseToJsonElement(body)
                        }.getOrNull()
                        com.dshandroid.app.data.parseLatestRelease(element)
                    }
                }
                _state.update {
                    it.copy(
                        appUpdateChecking = false,
                        appUpdate = info,
                        appUpdateError = if (info == null) "Could not read the latest release." else null,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(appUpdateChecking = false, appUpdateError = e.message ?: "Update check failed")
                }
            }
        }
    }

    /** B23: runs the read-only plugins preflight plan for one installed plugin. */
    fun runPluginsPreflight(action: String, name: String, version: String? = null) {
        val c = client ?: return
        _state.update { it.copy(preflightLoading = true, preflightError = null, pluginsPreflightPlan = null) }
        viewModelScope.launch {
            try {
                val revision = runCatching { withContext(Dispatchers.IO) { c.pluginsRevision() } }.getOrNull()
                val plan = withContext(Dispatchers.IO) { c.pluginsPreflight(action, name, version, revision) }
                _state.update {
                    it.copy(
                        preflightLoading = false,
                        pluginsPreflightPlan = plan,
                        preflightError = if (plan == null) "Host returned no preflight plan." else null,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(preflightLoading = false, preflightError = e.message ?: "Preflight failed")
                }
            }
        }
    }

    fun clearPreflight() {
        _state.update { it.copy(pluginsPreflightPlan = null, preflightError = null) }
    }

    /** B11: loads the device-local note for a session. */
    fun loadSessionNote(sessionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val note = sessionNotesStore.load(sessionId)
            _state.update {
                it.copy(
                    sessionNoteText = note?.text.orEmpty(),
                    sessionNoteUpdatedAt = note?.updatedAt?.takeIf { v -> v > 0 },
                )
            }
        }
    }

    /** B11: saves (or clears, when blank) the device-local session note. */
    fun saveSessionNote(sessionId: String, text: String) {
        _state.update { it.copy(sessionNoteText = text) }
        viewModelScope.launch(Dispatchers.IO) {
            sessionNotesStore.save(sessionId, text)
            val note = sessionNotesStore.load(sessionId)
            _state.update { it.copy(sessionNoteUpdatedAt = note?.updatedAt?.takeIf { v -> v > 0 }) }
        }
    }

    // ---------- spec #20 ticket 17: plugin market + host/gateway diagnostics ----------

    /**
     * #17: loads host.describe + gateway /diagnostics into diagnostics state
     * (called from [refreshDiagnostics]). Each source fails independently
     * into its own error field; previous values are kept on failure so a
     * transient error does not blank the section.
     */
    private suspend fun fetchHostGatewayDiagnostics(c: GatewayApi) {
        _state.update { it.copy(hostGatewayLoading = true, hostDescribeError = null, gatewayDiagnosticsError = null) }
        try {
            val host = try {
                c.hostDescribe()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(hostDescribeError = e.message ?: "Host info unavailable") }
                null
            }
            val diag = try {
                c.gatewayDiagnostics()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(gatewayDiagnosticsError = e.message ?: "Gateway diagnostics unavailable") }
                null
            }
            _state.update {
                it.copy(
                    hostDescribe = host ?: it.hostDescribe,
                    gatewayDiagnostics = diag ?: it.gatewayDiagnostics,
                    hostGatewayLoading = false,
                    hostDescribeError = if (host == null) it.hostDescribeError ?: "Host info unavailable" else null,
                    gatewayDiagnosticsError = if (diag == null) it.gatewayDiagnosticsError ?: "Gateway diagnostics unavailable" else null,
                )
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(hostGatewayLoading = false) }
            throw e
        }
    }

    /** #17: standalone host/gateway diagnostics reload for the sheet. */
    fun loadHostGatewayDiagnostics() {
        val c = client ?: return
        viewModelScope.launch { fetchHostGatewayDiagnostics(c) }
    }

    /**
     * #17: loads the read-only plugin market, mirroring the web client's
     * search flow: fetch indexes, pick the requested/current/first usable
     * one, then fetch one page. [sort] null means auto (relevance with a
     * query, index order otherwise, as on the web); the wire stays a plain
     * string via [com.dshandroid.app.data.MarketSort.wire]. A page fetched while
     * browsing keeps the previous `fetchedAt` cursor unless the search,
     * index, category, or sort changed (callers pass offset 0 then).
     * Failures land in marketError and keep the previous list visible.
     */
    fun loadPluginMarket(
        query: String = _state.value.marketQuery,
        indexUrl: String? = _state.value.marketIndexUrl,
        category: String? = _state.value.marketCategory,
        sort: com.dshandroid.app.data.MarketSort? = _state.value.marketSort,
        offset: Int = 0,
        forceRefresh: Boolean = false,
    ) {
        val c = client ?: return
        val searching = offset == 0
        val previous = _state.value
        val changedSearch = searching && (
            query != previous.marketQuery || indexUrl != previous.marketIndexUrl ||
                category != previous.marketCategory || sort != previous.marketSort
            )
        _state.update {
            it.copy(
                marketLoading = true, marketError = null,
                marketQuery = query, marketCategory = category, marketSort = sort,
                marketOffset = offset,
                marketFetchedAt = if (changedSearch) null else it.marketFetchedAt,
            )
        }
        viewModelScope.launch {
            try {
                val indexes = withContext(Dispatchers.IO) { c.pluginMarketIndexes() }
                if (!indexes.available) {
                    _state.update {
                        it.copy(
                            marketIndexes = indexes, marketLoading = false,
                            marketItems = emptyList(), marketCategories = emptyList(),
                            marketNextOffset = null, marketIndexUrl = null, marketIndexTitle = null,
                        )
                    }
                    return@launch
                }
                val usable = indexes.indexes.filter { it.code == null }
                val chosen = usable.firstOrNull { it.url == indexUrl }
                    ?: usable.firstOrNull { it.url == _state.value.marketIndexUrl }
                    ?: usable.firstOrNull()
                if (chosen == null) {
                    _state.update {
                        it.copy(
                            marketIndexes = indexes, marketLoading = false,
                            marketItems = emptyList(), marketCategories = emptyList(),
                            marketNextOffset = null, marketIndexUrl = null, marketIndexTitle = null,
                        )
                    }
                    return@launch
                }
                val effectiveSort = (sort
                    ?: if (query.isNotBlank()) com.dshandroid.app.data.MarketSort.RELEVANCE else com.dshandroid.app.data.MarketSort.INDEX).wire
                val page = withContext(Dispatchers.IO) {
                    c.pluginMarket(
                        indexUrl = chosen.url,
                        query = query,
                        category = category,
                        sort = effectiveSort,
                        offset = offset,
                        fetchedAt = if (changedSearch) null else _state.value.marketFetchedAt,
                        forceRefresh = forceRefresh,
                    )
                }
                _state.update {
                    it.copy(
                        marketIndexes = indexes,
                        marketIndexUrl = chosen.url,
                        marketIndexTitle = page.indexTitle ?: chosen.title ?: chosen.url,
                        marketItems = page.items,
                        marketCategories = page.categories,
                        marketNextOffset = page.nextOffset,
                        marketFetchedAt = page.fetchedAt ?: it.marketFetchedAt,
                        marketLoading = false,
                        marketError = if (!page.available) {
                            "Plugin market unavailable${page.code?.let { code -> " ($code)" } ?: ""}."
                        } else {
                            null
                        },
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(marketLoading = false) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(marketLoading = false, marketError = e.message ?: "Plugin market unavailable") }
            }
        }
    }

    // ---------- spec #20 ticket 15: model settings (read-only) ----------

    /**
     * Loads the read-only Models & providers snapshot: llm.providers +
     * settings.describe in parallel, then a credentials.describe presence
     * probe for the derived refs only. Credential values are never
     * requested; presence booleans are joined into sanitized rows.
     *
     * Degradation: a failed primary read surfaces an error and keeps any
     * previous snapshot; a failed presence probe degrades every row's
     * credential state to unknown instead of failing the whole sheet.
     * Also (re)builds the ticket #16 edit drafts from the same reads;
     * this loader itself performs no mutate/credentials.set/unset/discover
     * calls — those live in the ticket #16 section below.
     */
    fun loadModelSettings() {
        val c = client ?: return
        if (_state.value.modelSettingsLoading) return
        _state.update { it.copy(modelSettingsLoading = true, modelSettingsError = null) }
        viewModelScope.launch {
            try {
                val (providers, settings) = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val providersDeferred = async { c.llmProviders() }
                        val settingsDeferred = async { c.settingsDescribe() }
                        providersDeferred.await() to settingsDeferred.await()
                    }
                }
                val refs = com.dshandroid.app.data.modelSettingsRefs(providers, settings)
                val credentialsPresent: Map<String, Boolean>? = try {
                    if (refs.isEmpty()) emptyMap()
                    else withContext(Dispatchers.IO) { c.credentialsDescribe(refs) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null // presence unknown; rows still render (per-row degrade)
                }
                val snapshot = com.dshandroid.app.data.buildModelSettingsSnapshot(
                    providers = providers,
                    settings = settings,
                    credentialsPresent = credentialsPresent,
                )
                val editDrafts = com.dshandroid.app.data.buildProviderEditDrafts(
                    providers = providers,
                    settings = settings,
                    credentialsPresent = credentialsPresent,
                )
                _state.update {
                    it.copy(
                        modelSettings = snapshot,
                        modelSettingsLoading = false,
                        modelEditDrafts = editDrafts,
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(modelSettingsLoading = false) }
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        modelSettingsLoading = false,
                        modelSettingsError = e.message ?: "Model settings unavailable",
                    )
                }
            }
        }
    }

    // ---------- spec #20 ticket 18: handoff + context detail ----------

    private fun handoffDevice(): String = handoffDeviceLabel(android.os.Build.MODEL)

    /** Own stable per-install clientId (VM config, else the persisted store id). */
    private fun handoffClientId(): String =
        _state.value.config?.clientId?.trim().orEmpty().ifBlank { store.clientId() }

    /** GET /handoff on sessions home; the pointer is shown only when fresh and from another install. Silent everywhere. */
    fun loadHandoffContinue() {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val pointer = withContext(Dispatchers.IO) { c.handoff() }
                val show = shouldShowHandoffContinue(
                    pointer, handoffDevice(), handoffClientId(), System.currentTimeMillis(),
                )
                _state.update { it.copy(handoffContinue = if (show) pointer else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(handoffContinue = null) }
            }
        }
    }

    /** PUT /handoff when leaving a session (closeSession hook). Silent best-effort. */
    private fun putHandoffOnLeave(sessionId: String, title: String) {
        val c = client ?: return
        val device = handoffDevice()
        val clientId = handoffClientId()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.putHandoff(sessionId, title, device, clientId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort pointer: failures are silent by design.
            }
        }
    }

    /**
     * POST /api/dsh-context/detail for the sheet, with revision compatibility
     * against the projection head: mismatch refetches exactly once, a still-
     * mismatched detail lands with [AppUiState.contextDetailStale] set.
     */
    fun loadContextDetail(sessionId: String) {
        val c = client ?: return
        _state.update {
            it.copy(
                contextDetail = null, contextDetailSessionId = sessionId,
                contextDetailLoading = true, contextDetailError = null, contextDetailStale = false,
            )
        }
        viewModelScope.launch {
            try {
                val first = withContext(Dispatchers.IO) { c.contextDetail(sessionId) }
                if (first == null) {
                    _state.update { s ->
                        if (s.contextDetailSessionId == sessionId) s.copy(
                            contextDetailLoading = false,
                            contextDetailError = "Context detail unavailable for this session.",
                        ) else s
                    }
                    return@launch
                }
                var detail = first
                val firstAction = contextDetailAction(
                    _state.value.projections.contextTimelineDetailRev(), first.rev, alreadyRefetched = false,
                )
                // Unknown projection revision cannot verify the detail: it is
                // shown with the stale warning (ACCEPT_STALE), never silently
                // trusted. The mismatch -> refetch path below is unchanged.
                var stale = firstAction == ContextDetailAction.ACCEPT_STALE
                if (firstAction == ContextDetailAction.REFETCH_ONCE) {
                    val second = withContext(Dispatchers.IO) { c.contextDetail(sessionId) }
                    if (second == null) {
                        stale = true
                    } else {
                        detail = second
                        stale = contextDetailAction(
                            _state.value.projections.contextTimelineDetailRev(), second.rev, alreadyRefetched = true,
                        ) == ContextDetailAction.ACCEPT_STALE
                    }
                }
                _state.update { s ->
                    if (s.contextDetailSessionId == sessionId) s.copy(
                        contextDetail = detail, contextDetailStale = stale, contextDetailLoading = false,
                    ) else s
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { s ->
                    if (s.contextDetailSessionId == sessionId) s.copy(
                        contextDetailLoading = false,
                        contextDetailError = e.message ?: "Context detail unavailable",
                    ) else s
                }
            }
        }
    }

    // ---------- spec #20 ticket 13: composer @ resolution ----------

    private var atMentionJob: Job? = null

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
        val c = client ?: return
        loadAtRefs(sessionId)
        val st = _state.value
        if (st.atMentionSessionId == sessionId && st.atMentionQuery == query) return
        atMentionJob?.cancel()
        _state.update { it.copy(atMentionSessionId = sessionId, atMentionQuery = query) }
        atMentionJob = viewModelScope.launch {
            try {
                kotlinx.coroutines.delay(250)
                val (hostFiles, hostSessions) = coroutineScope {
                    val f = async { swallowToNullOnFailure { c.fileReferences(sessionId, query) } }
                    val s = async { swallowToNullOnFailure { c.sessionCandidates(sessionId, query) } }
                    f.await() to s.await()
                }
                var fsEntries = _state.value.atRefEntries
                if (hostFiles == null && _state.value.atRefsSessionId != sessionId) {
                    val cwd = _state.value.sessions.firstOrNull { it.sessionId == sessionId }?.cwd
                    val fetched = swallowToNullOnFailure { c.fsList(cwd) }
                    if (fetched != null) {
                        fsEntries = fetched.entries.filter { e -> !e.isDir }.take(60)
                        _state.update { s ->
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
                _state.update { s ->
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

    fun clearContextDetail() {
        _state.update {
            it.copy(
                contextDetail = null, contextDetailSessionId = null, contextDetailLoading = false,
                contextDetailError = null, contextDetailStale = false,
            )
        }
    }

    /** #17: opens one market row's details (read-only); clears any stale README. */
    fun openPluginDetails(item: MarketItem) = openPluginDetails(item.name, item.version)

    /** #17: opens plugin details by package name/version (read-only). */
    fun openPluginDetails(name: String, version: String? = null) {
        val c = client ?: return
        _state.update {
            it.copy(
                pluginDetailsLoading = true, pluginDetailsError = null, pluginDetails = null,
                pluginReadme = null, pluginReadmeError = null, pluginReadmeLoading = false,
            )
        }
        viewModelScope.launch {
            try {
                val details = withContext(Dispatchers.IO) { c.pluginDetails(name, version) }
                _state.update {
                    it.copy(
                        pluginDetailsLoading = false,
                        pluginDetails = details,
                        pluginDetailsError = if (details == null) "Plugin details unavailable." else null,
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(pluginDetailsLoading = false) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(pluginDetailsLoading = false, pluginDetailsError = e.message ?: "Plugin details unavailable") }
            }
        }
    }

    /** #17: loads one plugin's README as plain text (display only, never executed). */
    fun loadPluginReadme(name: String) {
        val c = client ?: return
        _state.update { it.copy(pluginReadmeLoading = true, pluginReadmeError = null, pluginReadme = null) }
        viewModelScope.launch {
            try {
                val readme = withContext(Dispatchers.IO) { c.pluginReadme(name) }
                _state.update { it.copy(pluginReadmeLoading = false, pluginReadme = readme) }
            } catch (e: CancellationException) {
                _state.update { it.copy(pluginReadmeLoading = false) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(pluginReadmeLoading = false, pluginReadmeError = e.message ?: "README unavailable") }
            }
        }
    }

    /** #17: leaves the details view, dropping details/README state. */
    fun closePluginDetail() {
        _state.update {
            it.copy(
                pluginDetails = null, pluginDetailsLoading = false, pluginDetailsError = null,
                pluginReadme = null, pluginReadmeLoading = false, pluginReadmeError = null,
            )
        }
    }

    /** Clears @ suggestions when the @ token closes (composer text moved on). */
    fun clearAtMentions() {
        atMentionJob?.cancel()
        atMentionJob = null
        _state.update {
            it.copy(atMentionSuggestions = emptyList(), atMentionQuery = null, atMentionSessionId = null)
        }
    }

    // ---------- spec #20 ticket 16: model settings (edit) ----------

    /**
     * Discovers models for [draft] via llm.discoverModels (ticket #16).
     * [baseURL]/[api] are the editor's current field values. The unsaved
     * key draft is deliberately never forwarded: discovery runs with the
     * host's stored credentials and host errors surface as-is. Results land
     * in [AppUiState.discoveredModels] for explicit user selection in the
     * sheet — nothing is added automatically.
     */
    fun discoverProviderModels(
        draft: com.dshandroid.app.data.ProviderEditDraft,
        baseURL: String,
        api: String,
    ) {
        val c = client ?: return
        if (_state.value.modelSettingsDiscovering) return
        _state.update {
            it.copy(
                modelSettingsDiscovering = true,
                modelSettingsDiscoverError = null,
                discoveredModelsFor = draft.provider,
                discoveredModels = emptyList(),
            )
        }
        viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.IO) {
                    c.discoverModels(
                        settingsNs = draft.settingsNs,
                        provider = draft.provider,
                        baseURL = baseURL,
                        api = api,
                    )
                }
                _state.update {
                    if (found.isEmpty()) {
                        it.copy(
                            modelSettingsDiscovering = false,
                            modelSettingsDiscoverError = "No models were returned by this provider.",
                            discoveredModels = emptyList(),
                        )
                    } else {
                        it.copy(modelSettingsDiscovering = false, discoveredModels = found)
                    }
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(modelSettingsDiscovering = false) }
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        modelSettingsDiscovering = false,
                        modelSettingsDiscoverError = e.message ?: "Model discovery failed",
                    )
                }
            }
        }
    }

    /** Drops discovery results (editor closed or candidates consumed). */
    fun clearDiscoveredModels() {
        _state.update {
            it.copy(
                discoveredModels = emptyList(),
                discoveredModelsFor = null,
                modelSettingsDiscoverError = null,
            )
        }
    }

    /** Clears save feedback (called when opening/closing the editor). */
    fun clearModelEditFeedback() {
        _state.update { it.copy(modelSettingsEditError = null, modelSettingsEditNotice = null) }
    }

    /**
     * Saves one provider edit (ticket #16, web saveModelEditor parity):
     * settings.mutate with changed-fields-only ops + the describe revision
     * first, then credentials.set/unset when a key action is pending.
     * [keyDraft] is the masked editor field's transient value — it is
     * forwarded to credentials.set in this call only and is never put in
     * UI state, logged, or written to any store. Revision conflicts and
     * other host failures surface as [AppUiState.modelSettingsEditError]
     * (hard error, no retry, no blind overwrite); the snapshot is then
     * reloaded so a fresh revision/draft is in place for the next attempt.
     * The sheet's per-save confirmation is the caller's gate — this
     * function validates again regardless.
     */
    fun saveProviderEdit(
        draft: com.dshandroid.app.data.ProviderEditDraft,
        keyDraft: String?,
        clearKey: Boolean,
    ) {
        val c = client ?: return
        if (_state.value.modelSettingsSaving) return
        val pendingKey = keyDraft?.trim().orEmpty()
        val pendingKeyPresent = pendingKey.isNotEmpty()
        val validationError =
            if (_state.value.modelSettings?.writable != true) {
                "Read-only on this host."
            } else {
                com.dshandroid.app.data.providerEditValidationError(draft, pendingKeyPresent)
            }
        if (validationError != null) {
            _state.update { it.copy(modelSettingsEditError = validationError) }
            return
        }
        val ops = com.dshandroid.app.data.buildProviderSettingsOps(draft, pendingKeyPresent)
        val doSetKey = pendingKeyPresent
        val doUnsetKey = !doSetKey && clearKey &&
            draft.keyConfigured == true && !draft.keyRef.isNullOrBlank()
        if (ops.isEmpty() && !doSetKey && !doUnsetKey) {
            _state.update { it.copy(modelSettingsEditError = "Nothing to save.") }
            return
        }
        if (ops.isNotEmpty() && draft.revision == null) {
            _state.update {
                it.copy(modelSettingsEditError = "Settings revision unavailable — refresh before saving.")
            }
            return
        }
        _state.update {
            it.copy(modelSettingsSaving = true, modelSettingsEditError = null, modelSettingsEditNotice = null)
        }
        viewModelScope.launch {
            // Phased save: settings.mutate commits first; the credential
            // write runs only after that phase succeeded. A key failure
            // after a committed mutate is a PARTIAL success (the settings
            // change is live) and is reported distinctly — never as a total
            // failure inviting a blind retry.
            var settingsError: String? = null
            if (ops.isNotEmpty()) {
                try {
                    withContext(Dispatchers.IO) { c.settingsMutate(draft.settingsNs, ops, draft.revision) }
                } catch (e: CancellationException) {
                    _state.update { it.copy(modelSettingsSaving = false) }
                    throw e
                } catch (e: Exception) {
                    settingsError = e.message ?: "Save failed"
                }
            }
            var keyError: String? = null
            if (settingsError == null && (doSetKey || doUnsetKey)) {
                try {
                    withContext(Dispatchers.IO) {
                        if (doSetKey) {
                            c.credentialsSet(draft.keyRef.orEmpty(), pendingKey)
                        } else {
                            c.credentialsUnset(draft.keyRef.orEmpty())
                        }
                    }
                } catch (e: CancellationException) {
                    _state.update { it.copy(modelSettingsSaving = false) }
                    throw e
                } catch (e: Exception) {
                    keyError = e.message ?: "Key could not be saved"
                }
            }
            val outcome = com.dshandroid.app.data.modelSettingsSaveOutcome(
                hasSettingsOps = ops.isNotEmpty(),
                settingsError = settingsError,
                hasKeyAction = doSetKey || doUnsetKey,
                keyError = keyError,
            )
            val message = com.dshandroid.app.data.modelSettingsSaveMessage(outcome, settingsError, keyError)
            _state.update { state ->
                when (outcome) {
                    com.dshandroid.app.data.ModelSettingsSaveOutcome.SUCCESS -> state.copy(
                        modelSettingsSaving = false,
                        modelSettingsEditNotice = message,
                        discoveredModels = emptyList(),
                        discoveredModelsFor = null,
                        modelSettingsDiscoverError = null,
                    )
                    // Partial success stays in the editor as a distinct
                    // report (settings are live; only the key failed), and
                    // total failures keep the host error as-is. Either way
                    // the snapshot reloads below so revision/drafts resync
                    // behind the still-open editor; a retry with the stale
                    // revision fails as a hard error, never an overwrite.
                    else -> state.copy(
                        modelSettingsSaving = false,
                        modelSettingsEditError = message,
                    )
                }
            }
            loadModelSettings()
        }
    }


    // ---------- spec #20 ticket 14: workspace management ----------
    // Rename / remove-registration / move-to-top against the host registry.
    // Every write is single-attempt (never blindly retried): the gateway
    // wrapper verifies the host echo, then state is refreshed read-back and
    // the client-local workbench order is re-synced from the host order
    // (host order is canonical after a refresh).

    /** Loads host workspace rows (titles + accounted sessions) and mirrors ids/paths into [AppUiState.workspaces]. */
    fun loadWorkspaceMgmt() {
        val c = client ?: return
        _state.update { it.copy(workspaceMgmtLoading = true, workspaceMgmtError = null) }
        viewModelScope.launch {
            try {
                refreshWorkspaceMgmtNow(c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(workspaceMgmtLoading = false, workspaceMgmtError = e.message ?: "Workspace list unavailable")
                }
            }
        }
    }

    /** Fetches host rows, installs them, mirrors the plain workspace list, and re-syncs local order from host order. */
    private suspend fun refreshWorkspaceMgmtNow(c: GatewayApi): List<com.dshandroid.app.data.WorkspaceMgmtInfo> {
        val rows = withContext(Dispatchers.IO) { c.workspaceMgmtList() }
        _state.update {
            it.copy(
                workspaceMgmt = rows,
                workspaces = rows.map { ws -> Workspace(ws.workspaceId, ws.path) },
                workspaceMgmtLoading = false,
            )
        }
        setWorkbenchOrder(
            com.dshandroid.app.data.cache.WorkbenchOrder(
                workspaceIds = rows.map { it.workspaceId },
                sessionIds = rows.associate { it.workspaceId to it.sessionIds },
            ),
        )
        return rows
    }

    fun clearWorkspaceMgmtFeedback() = _state.update { it.copy(workspaceMgmtFeedback = null, workspaceMgmtError = null) }

    /** Validates locally first (web parity); invalid titles never reach the RPC. */
    fun renameWorkspaceMgmt(workspaceId: String, rawTitle: String) {
        val c = client ?: return
        if (_state.value.workspaceMgmtBusyId != null) return
        val validation = com.dshandroid.app.data.validateWorkspaceTitle(
            rawTitle, _state.value.workspaceMgmt, workspaceId,
        )
        if (!validation.ok) {
            _state.update { it.copy(workspaceMgmtError = validation.message, workspaceMgmtFeedback = null) }
            return
        }
        _state.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.renameWorkspace(workspaceId, validation.title) }
                val rows = refreshWorkspaceMgmtNow(c)
                val confirmed = rows.firstOrNull { it.workspaceId == workspaceId }?.title == validation.title
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (confirmed) "Workspace name updated on the Host." else null,
                        workspaceMgmtError = if (confirmed) null
                        else "Host did not confirm the new workspace name on read-back.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = (e.message ?: "Rename failed") + " — not retried automatically.",
                    )
                }
            }
        }
    }

    /**
     * Removes a workspace registration only (directory/files/history stay).
     * Refuses to run without the explicit impact confirmation from the UI.
     */
    fun deleteWorkspaceMgmt(workspaceId: String, confirmed: Boolean) {
        val c = client ?: return
        if (_state.value.workspaceMgmtBusyId != null) return
        if (!confirmed) {
            _state.update {
                it.copy(workspaceMgmtError = "Removal cancelled — nothing was removed.", workspaceMgmtFeedback = null)
            }
            return
        }
        val name = _state.value.workspaceMgmt.firstOrNull { it.workspaceId == workspaceId }?.name ?: "workspace"
        _state.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.deleteWorkspace(workspaceId) }
                val rows = refreshWorkspaceMgmtNow(c)
                val gone = rows.none { it.workspaceId == workspaceId }
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (gone) {
                            "Removed the workspace registration \"$name\"; conversations and files on disk were not deleted."
                        } else null,
                        workspaceMgmtError = if (gone) null
                        else "Host still lists the workspace on read-back; removal was not confirmed.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = (e.message ?: "Remove failed") + " — not retried automatically.",
                    )
                }
            }
        }
    }

    /** Moves a workspace to the top of the host registry order; local order re-syncs from the returned order. */
    fun moveWorkspaceToTop(workspaceId: String) {
        val c = client ?: return
        if (_state.value.workspaceMgmtBusyId != null) return
        val order = _state.value.workspaceMgmt.map { it.workspaceId }
            .ifEmpty { _state.value.workspaces.map { it.workspaceId } }
        val anchor = com.dshandroid.app.data.firstOtherId(order, workspaceId)
        if (anchor == null) {
            _state.update { it.copy(workspaceMgmtFeedback = "Already at the top.", workspaceMgmtError = null) }
            return
        }
        _state.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        viewModelScope.launch {
            try {
                val hostOrder = withContext(Dispatchers.IO) { c.workspaceInsertBefore(workspaceId, anchor) }
                if (hostOrder.isNotEmpty()) {
                    setWorkbenchOrder(_state.value.workbenchOrder.copy(workspaceIds = hostOrder))
                }
                val rows = refreshWorkspaceMgmtNow(c)
                val atTop = rows.firstOrNull()?.workspaceId == workspaceId
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (atTop) "Workspace moved to the top on the Host." else null,
                        workspaceMgmtError = if (atTop) null
                        else "Host order did not confirm the move to the top on read-back.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = (e.message ?: "Reorder failed") + " — not retried automatically.",
                    )
                }
            }
        }
    }

    /** Moves a session to the top of its workspace's host manual order. */
    fun moveSessionToTop(workspaceId: String, sessionId: String) {
        val c = client ?: return
        if (_state.value.workspaceMgmtBusyId != null) return
        val row = _state.value.workspaceMgmt.firstOrNull { it.workspaceId == workspaceId }
        val anchor = com.dshandroid.app.data.firstOtherId(row?.sessionIds.orEmpty(), sessionId)
        if (anchor == null) {
            _state.update { it.copy(workspaceMgmtFeedback = "Already at the top.", workspaceMgmtError = null) }
            return
        }
        _state.update { it.copy(workspaceMgmtBusyId = sessionId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    c.workspaceInsertSessionBefore(workspaceId, sessionId, anchor)
                }
                setWorkbenchOrder(
                    _state.value.workbenchOrder.copy(
                        sessionIds = _state.value.workbenchOrder.sessionIds + (workspaceId to updated.sessionIds),
                    ),
                )
                val rows = refreshWorkspaceMgmtNow(c)
                val atTop = rows.firstOrNull { it.workspaceId == workspaceId }?.sessionIds?.firstOrNull() == sessionId
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (atTop) "Conversation moved to the top on the Host." else null,
                        workspaceMgmtError = if (atTop) null
                        else "Host order did not confirm the conversation move on read-back.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = (e.message ?: "Reorder failed") + " — not retried automatically.",
                    )
                }
            }
        }
    }

    /** Moves a workspace one position up/down in host order via insertBefore anchors. */
    fun moveWorkspaceStep(workspaceId: String, moveUp: Boolean) {
        val c = client ?: return
        if (_state.value.workspaceMgmtBusyId != null) return
        val order = _state.value.workspaceMgmt.map { it.workspaceId }
            .ifEmpty { _state.value.workspaces.map { it.workspaceId } }
        val anchor = com.dshandroid.app.data.reorderAnchor(order, workspaceId, moveUp)
        if (anchor == null) {
            _state.update {
                it.copy(
                    workspaceMgmtFeedback = if (moveUp) "Already at the top." else "Already at the bottom.",
                    workspaceMgmtError = null,
                )
            }
            return
        }
        _state.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        viewModelScope.launch {
            try {
                val hostOrder = withContext(Dispatchers.IO) { c.workspaceInsertBefore(workspaceId, anchor.beforeId) }
                if (hostOrder.isNotEmpty()) {
                    setWorkbenchOrder(_state.value.workbenchOrder.copy(workspaceIds = hostOrder))
                }
                val rows = refreshWorkspaceMgmtNow(c)
                val newIndex = rows.indexOfFirst { it.workspaceId == workspaceId }
                val oldIndex = order.indexOf(workspaceId)
                val moved = newIndex == if (moveUp) oldIndex - 1 else oldIndex + 1
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (moved) "Workspace order updated on the Host." else null,
                        workspaceMgmtError = if (moved) null
                        else "Host order did not confirm the workspace move on read-back.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = (e.message ?: "Reorder failed") + " — not retried automatically.",
                    )
                }
            }
        }
    }

    /** Moves a session one position up/down within its workspace's host manual order. */
    fun moveSessionStep(workspaceId: String, sessionId: String, moveUp: Boolean) {
        val c = client ?: return
        if (_state.value.workspaceMgmtBusyId != null) return
        val row = _state.value.workspaceMgmt.firstOrNull { it.workspaceId == workspaceId }
        val order = row?.sessionIds.orEmpty()
        val anchor = com.dshandroid.app.data.reorderAnchor(order, sessionId, moveUp)
        if (anchor == null) {
            _state.update {
                it.copy(
                    workspaceMgmtFeedback = if (moveUp) "Already at the top." else "Already at the bottom.",
                    workspaceMgmtError = null,
                )
            }
            return
        }
        _state.update { it.copy(workspaceMgmtBusyId = sessionId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    c.workspaceInsertSessionBefore(workspaceId, sessionId, anchor.beforeId)
                }
                setWorkbenchOrder(
                    _state.value.workbenchOrder.copy(
                        sessionIds = _state.value.workbenchOrder.sessionIds + (workspaceId to updated.sessionIds),
                    ),
                )
                val rows = refreshWorkspaceMgmtNow(c)
                val newOrder = rows.firstOrNull { it.workspaceId == workspaceId }?.sessionIds.orEmpty()
                val newIndex = newOrder.indexOf(sessionId)
                val oldIndex = order.indexOf(sessionId)
                val moved = newIndex == if (moveUp) oldIndex - 1 else oldIndex + 1
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (moved) "Conversation order updated on the Host." else null,
                        workspaceMgmtError = if (moved) null
                        else "Host order did not confirm the conversation move on read-back.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _state.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = (e.message ?: "Reorder failed") + " — not retried automatically.",
                    )
                }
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
                val alreadyHave = _state.value.events.any { it.seq == frame.event.seq }
                _state.update { s ->
                    if (alreadyHave) s
                    else s.copy(events = s.events + frame.event)
                }
                if (!alreadyHave) {
                    val ev = frame.event
                    viewModelScope.launch(Dispatchers.IO) { cache.appendEvents(frame.sessionId, listOf(ev)) }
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
            is RealtimeFrame.HostChanged -> {
                if (frame.type == "host/pinned-sessions-changed") {
                    val arr = frame.payload["pinnedSessionIds"] as? kotlinx.serialization.json.JsonArray
                    if (arr != null) {
                        val ids = arr.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.toSet()
                        _state.update { it.copy(pinnedIds = ids) }
                    }
                }
                refreshSessions()
            }
            is RealtimeFrame.Other -> {
                // Live projection updates for the open session: {type:"session/projection", sessionId, key, value}
                val p = frame.payload
                val sid = (p["sessionId"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val key = (p["key"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val value = p["value"]
                if (frame.type == "session/projection" && sid == _state.value.currentSessionId && key != null && value != null) {
                    _state.update { s ->
                        val merged = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
                        s.projections?.forEach { (k, v) -> merged[k] = v }
                        merged[key] = value
                        s.copy(projections = JsonObject(merged))
                    }
                }
            }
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
