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
import com.dshandroid.app.data.goalRefId
import com.dshandroid.app.data.goalRefRevision
import com.dshandroid.app.data.handoffDeviceLabel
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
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
    // `state` is declared after `support` below (combine needs both flows).

    private val presetsStore = PresetsStore(app)
    private val cacheDir = java.io.File(app.cacheDir, "dsh_cache")
    private val cache = SessionCache(cacheDir)
    private val journal = ApprovalJournal(cacheDir)
    private val opsJournal = com.dshandroid.app.data.cache.OperationsJournal(cacheDir)
    private var opsExecutor: com.dshandroid.app.data.OperationsExecutor? = null
    private val notifyPrefsStore = com.dshandroid.app.data.cache.NotifyPrefsStore(cacheDir)
    private val composerPrefsStore = com.dshandroid.app.data.cache.ComposerPrefsStore(cacheDir)
    private val peakStore = com.dshandroid.app.data.cache.PeakScheduleStore(cacheDir)
    private val profilesStore = com.dshandroid.app.data.cache.ProfilesStore(cacheDir)
    private val relayStore = com.dshandroid.app.data.cache.RelayStore(cacheDir)
    private val outboxStore = com.dshandroid.app.data.cache.OutboxStore(cacheDir)
    private val sessionNotesStore = com.dshandroid.app.data.cache.SessionNotesStore(cacheDir)

    // Step S4a (VM split): connection lifecycle lives in ConnectionController
    // (owns `client` + realtimeJob); Support/Chat read it via the provider
    // lambdas above, repointed at connection.client in S4a wiring below.
    private val connection: ConnectionController = ConnectionController(
        scope = viewModelScope,
        contextProvider = { app },
        store = store,
        profilesStore = profilesStore,
        relayStore = relayStore,
        notifyPrefsStore = notifyPrefsStore,
        composerPrefsStore = composerPrefsStore,
        peakStore = peakStore,
        opsJournal = opsJournal,
        appVersionProvider = { appVersionName() },
        initialConfig = _state.value.config,
        onFrame = { frame -> onFrame(frame) },
        onRefreshSessions = { refreshSessions() },
        onRefreshPendingOps = { refreshPendingOps() },
        onLoadAnnouncements = { loadAnnouncements() },
        onFlushOutbox = { flushOutbox() },
        onOpsExecutorReady = { opsExecutor = it },
        onPrefsLoaded = { prefs, cprefs -> _state.update { it.copy(notifyPrefs = prefs, composerPrefs = cprefs) } },
        onSessionsError = { msg -> _state.update { it.copy(sessionsError = msg) } },
        onPinnedIdsChanged = { ids -> _state.update { it.copy(pinnedIds = ids) } },
        onResetAll = {
            _state.value = AppUiState()
            support.reset()
            chat.reset()
            sessions.reset()
        },
        activeSessionsCountProvider = { sessions.state.value.sessions.size },
    )

    // Step S2 (VM split): diagnostics/feedback/doctor/boards/cost/plugins/market
    // live in SupportController; this VM is the facade combining its section
    // into AppUiState (see plans/next-work-after-1.3.0.md pinned architecture).
    private val support: SupportController = SupportController(
        clientProvider = { connection.client },
        scope = viewModelScope,
        appContext = app,
        cache = cache,
        opsJournal = opsJournal,
        profilesStore = profilesStore,
        store = store,
        relayStore = relayStore,
        appVersionProvider = { appVersionName() },
        diagContextProvider = { supportDiagContext() },
        onOpenSession = { openSession(it) },
        onRefreshPendingOps = { refreshPendingOps() },
        onLoadHostStats = { loadHostStats() },
    )

    // Step S3a (VM split): chat transport lives in ChatController; the facade
    // combines its section alongside Support (decisions follow in S3b).
    private val chat: ChatController = ChatController(
        clientProvider = { connection.client },
        scope = viewModelScope,
        contextProvider = { app },
        cache = cache,
        presetsLoader = { presetsStore.load() },
        presetsSaver = { presetsStore.add(it) },
        presetsDeleter = { presetsStore.delete(it) },
        outboxStore = outboxStore,
        sessionNotesStore = sessionNotesStore,
        opsExecutorProvider = { opsExecutor },
        sessionSeedProvider = { sessionId ->
            sessions.state.value.sessions.firstOrNull { it.sessionId == sessionId }?.let { s ->
                ChatSessionSeed(title = s.title, cwd = s.cwd, projections = s.projections)
            }
        },
        onLeaveSession = { sessionId, title -> sessions.putHandoffOnLeave(sessionId, title) },
        onRefreshSessions = { refreshSessions() },
        onRefreshPendingOps = { refreshPendingOps() },
        journal = journal,
        opsJournal = opsJournal,
        inboxKeyProvider = { store.inboxKey() },
        onSessionsError = { msg -> _state.update { it.copy(sessionsError = msg) } },
    )

    // Step S4b (VM split, final): sessions/schedules/skills/announcements/
    // workbench/handoff/workspace-mgmt live in SessionsController.
    private val sessions: SessionsController = SessionsController(
        clientProvider = { connection.client },
        scope = viewModelScope,
        cache = cache,
        cacheDir = cacheDir,
        contextProvider = { app },
        store = store,
        opsExecutorProvider = { opsExecutor },
        appVersionProvider = { appVersionName() },
        activeProfileIdProvider = { connection.state.value.activeProfileId },
        projectionsProvider = { chat.state.value.projections },
        configClientIdProvider = { connection.state.value.config?.clientId?.trim().orEmpty() },
        onOpenSession = { openSession(it) },
        onCloseSession = { closeSession() },
        onRefreshPendingOps = { refreshPendingOps() },
        currentSessionIdProvider = { chat.state.value.currentSessionId },
        initialAnnSeenIds = store.seenAnnouncements,
        initialAnnVotedIds = store.votedAnnouncements,
    )

    /** Facade state: non-controller sections from [_state] with Support, Chat, Connection and Sessions sections overlaid. */
    val state: StateFlow<AppUiState> = combine(_state, support.state, chat.state, connection.state, sessions.state) { rest, sup, cht, conn, ses ->
        rest.withSupportSection(sup).withChatSection(cht).withConnectionSection(conn).withSessionsSection(ses)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, _state.value)

    /** Cross-section snapshot for Support diagnostics (config/profiles/realtime/sessions/presets still live here until S4). */
    private fun supportDiagContext(): SupportDiagContext {
        val s = _state.value
        val conn = connection.state.value
        return SupportDiagContext(
            hasConfig = conn.config != null,
            baseUrl = conn.config?.baseUrl,
            profileName = conn.profiles.firstOrNull { it.id == conn.activeProfileId }?.name,
            sessionsCount = sessions.state.value.sessions.size,
            presetsCount = chat.state.value.presets.size,
            currentSessionId = chat.state.value.currentSessionId,
            realtimeConnected = conn.realtimeConnected,
            realtimeLastFrameAt = conn.realtimeLastFrameAt,
        )
    }


    init {
        // annSeen/annVoted are seeded into SessionsSection at construction (Step S4b).
        _state.update {
            it.copy(
                onboardingSeen = store.onboardingSeen, themeSeed = store.themeSeed,
            )
        }
        // Step S4a: init-reconcile stays in the facade but delegates: plain
        // client first (below), profile reconcile in ConnectionController.
        _state.value.config?.let { connection.startClient(it, connectFlow = true) }
        viewModelScope.launch(Dispatchers.IO) { connection.reconcileInitialProfile() }

    }

    // ---------- connection ----------

    // Step S4a: connection lifecycle moved to ConnectionController.
    fun connect(baseUrl: String, token: String) = connection.connect(baseUrl, token)

    fun disconnect() = connection.disconnect()

    // ---------- sessions ----------

    // Step S4b: sessions zone moved to SessionsController (facade delegations).
    fun refreshSessions() = sessions.refreshSessions()

    fun refreshWorkspaces() = sessions.refreshWorkspaces()

    fun createSession(workspaceId: String?, agentPreset: String? = null) =
        sessions.createSession(workspaceId, agentPreset)

    fun renameSession(sessionId: String, title: String) = sessions.renameSession(sessionId, title)

    fun cancelTurn(sessionId: String) = sessions.cancelTurn(sessionId)

    // Step S3a: chat transport moved to ChatController (facade delegations).
    fun loadModels(sessionId: String) = chat.loadModels(sessionId)

    fun selectModel(sessionId: String, option: ModelOption, effort: String?) =
        chat.selectModel(sessionId, option, effort)

    // ---------- presets / slash catalog / file browser ----------

    fun loadPresets() = chat.loadPresets()

    fun savePreset(preset: PromptPreset) = chat.savePreset(preset)

    fun deletePreset(preset: PromptPreset) = chat.deletePreset(preset)

    fun loadSlashCatalog(sessionId: String) = chat.loadSlashCatalog(sessionId)

    fun openBrowser() = chat.openBrowser()

    fun closeBrowser() = chat.closeBrowser()

    fun loadBrowser(path: String?) = chat.loadBrowser(path)

    // ---------- chat ----------

    /**
     * Best-effort compaction line for the open session (ticket #10); body in ChatController.loadCompaction.
     */
    fun loadCompaction(sessionId: String) = chat.loadCompaction(sessionId)

    fun openSession(sessionId: String) = chat.openSession(sessionId)

    fun loadOlder() = chat.loadOlder()

    fun closeSession() = chat.closeSession()

    /** Prepare an attachment picked in UI: images inline base64, other files via /fs/upload receipt. */
    fun prepareAttachment(uri: Uri): ContentBlock? = chat.prepareAttachment(uri)

    fun send(sessionId: String, text: String, attachments: List<ContentBlock>, mode: String = "queue") =
        chat.send(sessionId, text, attachments, mode)

    // Step S3b: decision methods delegated to ChatController.
    fun answerQuestion(rpcId: String, sessionId: String, answers: List<QuestionAnswer>) =
        chat.answerQuestion(rpcId, sessionId, answers)

    fun decideApproval(rpcId: String, sessionId: String, approvalId: String, allowed: Boolean) =
        chat.decideApproval(rpcId, sessionId, approvalId, allowed)

    fun loadApprovalHistory() = chat.loadApprovalHistory()

    fun clearApprovalHistory() = chat.clearApprovalHistory()

    // ---------- operations receipts ----------

    // ContentBlock.toJson/promptPayload moved to ChatController (Step S3a).

    fun refreshPendingOps(): Unit = chat.refreshPendingOps()

    fun checkPendingOp(id: String) = chat.checkPendingOp(id)

    fun dismissPendingOp(id: String) = chat.dismissPendingOp(id)

    // ---------- session extras / subagents / goal ----------

    fun forkSession(sessionId: String) = chat.forkSession(sessionId)


    fun archiveSession(sessionId: String) = sessions.archiveSession(sessionId)


    /** Create a workspace by path, then a session inside it (desktop parity). */
    fun createWorkspaceAndSession(path: String, agentPreset: String? = null) =
        sessions.createWorkspaceAndSession(path, agentPreset)


    fun loadSubagents(parentSessionId: String) = chat.loadSubagents(parentSessionId)

    fun interruptSubagent(parentSessionId: String, childSessionId: String) =
        chat.interruptSubagent(parentSessionId, childSessionId)

    fun goalAction(action: String) = chat.goalAction(action)

    fun ensureAttachmentImage(sessionId: String, ref: AttachmentRef) =
        chat.ensureAttachmentImage(sessionId, ref)


    // ---------- pin / workspace meta ----------

    fun refreshWorkspaceMeta() = sessions.refreshWorkspaceMeta()

    fun togglePin(sessionId: String) = sessions.togglePin(sessionId)

    fun unarchiveSession(sessionId: String) = sessions.unarchiveSession(sessionId)

    fun setShowArchived(show: Boolean) = sessions.setShowArchived(show)

    // ---------- file inbox ----------

    fun loadInbox() = chat.loadInbox()

    fun receiveInbox(row: com.dshandroid.app.ui.chat.InboxRow) = chat.receiveInbox(row)

    fun rejectInbox(row: com.dshandroid.app.ui.chat.InboxRow) = chat.rejectInbox(row)

    // saveToDownloads moved to ChatController (Step S3a).

    // ---------- turn diff ----------

    fun loadTurnChanges(sessionId: String, seq: Long) = chat.loadTurnChanges(sessionId, seq)

    fun loadTurnDiff(sessionId: String, seq: Long, index: Int) = chat.loadTurnDiff(sessionId, seq, index)

    fun closeTurnDiffFile() = chat.closeTurnDiffFile()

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
            viewModelScope.launch(Dispatchers.IO) { connection.refreshPeakSchedule() }
        } else if (wasPeaks) {
            com.dshandroid.app.notify.CatchUpWorker.cancelPeak(getApplication())
        }
    }

    // refreshPeakSchedule moved to ConnectionController (Step S4a).

    // ---------- profiles / diagnostics ----------

    fun switchProfile(id: String) = connection.switchProfile(id)

    fun setRelayConfig(profileId: String, relayCfg: com.dshandroid.app.data.lan.RelayConfig) =
        connection.setRelayConfig(profileId, relayCfg)

    fun relayConfigFor(profileId: String): com.dshandroid.app.data.lan.RelayConfig? =
        connection.relayConfigFor(profileId)

    fun deleteProfile(id: String) = connection.deleteProfile(id)

    fun addProfile(name: String, baseUrl: String, token: String) = connection.addProfile(name, baseUrl, token)

    fun autoSelectProfile() = connection.autoSelectProfile()

    // Step S2: diagnostics moved to SupportController (facade delegation).
    fun refreshDiagnostics() = support.refreshDiagnostics()

    /** Standalone crash-logs reload for the diagnostics sheet. */
    fun loadCrashLogs() = support.loadCrashLogs()

    /** Ticket #9: posts the clearly-labeled TEST notification and records the outcome for the sheet. */
    fun sendTestNotification() = support.sendTestNotification()

    fun diagnosticsText(): String = support.diagnosticsText()

    // ---------- LAN discovery / pairing ----------

    fun discoverLan() = connection.discoverLan()

    fun pairLan(host: com.dshandroid.app.data.lan.LanHost, code: String) = connection.pairLan(host, code)

    // ---------- offline outbox ----------

    fun reloadOutbox() = chat.reloadOutbox()

    fun flushOutbox() = chat.flushOutbox()

    fun discardOutboxEntry(id: String) = chat.discardOutboxEntry(id)

    // ---------- onboarding / host search / skills / @refs ----------

    fun markOnboardingSeen() {
        store.onboardingSeen = true
        _state.update { it.copy(onboardingSeen = true) }
    }

    fun searchHost(query: String) = sessions.searchHost(query)

    fun loadSkills() = sessions.loadSkills()

    fun openSkill(item: com.dshandroid.app.data.SkillCenterItem) = sessions.openSkill(item)

    fun closeSkill() = sessions.closeSkill()

    fun loadAtRefs(sessionId: String) = chat.loadAtRefs(sessionId)


    // ---------- theme / schedules / host stats ----------

    fun setThemeSeed(index: Int) {
        store.themeSeed = index
        _state.update { it.copy(themeSeed = index) }
    }

    fun loadSchedules() = sessions.loadSchedules()

    fun loadHostStats() = sessions.loadHostStats()

    fun saveScheduleEditor(
        original: com.dshandroid.app.data.ScheduleTask?,
        title: String, prompt: String, kind: String, timingValue: String,
        zone: String, weekdays: String, destination: String, sessionId: String, cwd: String,
    ) = sessions.saveScheduleEditor(original, title, prompt, kind, timingValue, zone, weekdays, destination, sessionId, cwd)

    fun runSchedule(task: com.dshandroid.app.data.ScheduleTask) = sessions.runSchedule(task)

    fun toggleSchedule(task: com.dshandroid.app.data.ScheduleTask) = sessions.toggleSchedule(task)

    fun deleteSchedule(task: com.dshandroid.app.data.ScheduleTask) = sessions.deleteSchedule(task)

    // ---------- announcements ----------

    private fun appVersionName(): String =
        runCatching {
            getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0).versionName
        }.getOrNull() ?: "0.0.0"

    /** Installed app version for the update-check sheet (backlog B7). */
    fun currentVersionName(): String = appVersionName()

    fun loadAnnouncements() = sessions.loadAnnouncements()

    fun markAnnouncementsSeen() = sessions.markAnnouncementsSeen()

    fun submitAnnouncementVote(
        announcement: com.dshandroid.app.data.Announcement,
        answers: List<com.dshandroid.app.data.AnnAnswer>,
    ) = sessions.submitAnnouncementVote(announcement, answers)

    // ---------- presets / schedule history / plugins ----------

    fun loadAgentPresets() = sessions.loadAgentPresets()

    fun loadScheduleHistory(task: com.dshandroid.app.data.ScheduleTask) =
        sessions.loadScheduleHistory(task)

    fun loadMoreScheduleHistory() = sessions.loadMoreScheduleHistory()

    fun checkDelivery(record: com.dshandroid.app.data.DeliveryRecord) = sessions.checkDelivery(record)

    fun loadPlugins() = support.loadPlugins()

    // ---------- backlog B3-B25 ----------

    /** B5: attention inbox over classified pending state + running sessions (pure reducer). */
    fun attentionInbox(): com.dshandroid.app.data.AttentionInbox {
        val s = sessions.state.value
        fun titleOf(sessionId: String): String =
            s.sessions.firstOrNull { it.sessionId == sessionId }?.title?.takeIf { it.isNotBlank() }
                ?: getApplication<Application>().getString(com.dshandroid.app.R.string.i18n_msg_session_short, sessionId.takeLast(8))
        return com.dshandroid.app.data.buildAttentionInbox(
            approvals = chat.state.value.pendingApprovals.values.map { frame ->
                com.dshandroid.app.data.AttentionEntry(
                    kind = com.dshandroid.app.data.AttentionKind.APPROVAL,
                    sessionId = frame.sessionId,
                    title = titleOf(frame.sessionId),
                    detail = frame.toolName ?: frame.approvalId,
                )
            },
            questions = chat.state.value.pendingQuestions.values.flatMap { frame ->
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
                    title = session.title.takeIf { it.isNotBlank() } ?: getApplication<Application>().getString(com.dshandroid.app.R.string.common_untitled_session),
                )
            },
        )
    }

    /** B3: downloads the session export zip into memory; the UI saves it via SAF. */
    fun exportSession(sessionId: String) = chat.exportSession(sessionId)

    /** Hands the downloaded export bytes to the UI saver and clears the buffer. */
    fun consumeExportBytes(): ByteArray? = chat.consumeExportBytes()

    fun clearExport() = chat.clearExport()

    /** B4: loads the host permission-preset catalog (with sandbox fallback). */
    fun loadPermissionCatalog() = chat.loadPermissionCatalog()

    /** B4: applies a preset via the `/permission <value>` slash command (web parity). */
    fun setPermissionPreset(sessionId: String, value: String) = chat.setPermissionPreset(sessionId, value)

    /** B8: loads the host prompt queue snapshot for the open session. */
    fun loadQueue(sessionId: String) = chat.loadQueue(sessionId)

    /**
     * B8: mutates one queue item (steer/remove/edit). Re-reads the snapshot
     * first and sends the current content as expectedContent for edits, so a
     * stale editor can never overwrite a changed item (host-queue parity).
     */
    fun updateQueueItem(sessionId: String, itemId: String, kind: String, newText: String? = null) =
        chat.updateQueueItem(sessionId, itemId, kind, newText)

    /** B8: steers every queued item in order (snapshot order), one updateQueue each. */
    fun steerAllQueued(sessionId: String) = chat.steerAllQueued(sessionId)

    /** B13: on-demand AI summary for an auto-review-denied approval (consent-gated in UI). */
    fun explainApproval(sessionId: String, approvalId: String, reason: String?) =
        chat.explainApproval(sessionId, approvalId, reason)

    /** B9: submits the general feedback form (draft kept in the sheet on failure). */
    fun submitFeedback(
        type: String,
        message: String,
        contact: String,
        includeDiagnostics: Boolean,
        includeCrashLogs: Boolean,
    ) = support.submitFeedback(type, message, contact, includeDiagnostics, includeCrashLogs)

    fun clearFeedbackResult() = support.clearFeedbackResult()

    /** B10: loads the doctor target (plugin path + registered workspaces). */
    fun loadDoctorTarget() = support.loadDoctorTarget()

    /**
     * B10: starts a read-only doctor session: creates a fresh session in the
     * chosen workspace (or the loaded plugin directory) and sends the
     * diagnostic prompt, then opens it. When creation succeeds but the prompt
     * fails, the session is still opened and [doctorPromptText] holds the
     * prompt for manual send (web parity).
     */
    fun startDoctorSession(symptom: String, workspaceId: String?, cwd: String?, includeDiagnostics: Boolean) =
        support.startDoctorSession(symptom, workspaceId, cwd, includeDiagnostics)

    /** Diagnostic prompt text for copy/manual-send fallback (B10). */
    fun doctorPromptText(): String = support.doctorPromptText()

    /** B12: loads the task board + teams for one workspace (read-only). */
    fun loadBoards(workspaceId: String) = support.loadBoards(workspaceId)

    /** B16: creates a folder in the current browser directory and reloads it. */
    fun createBrowserFolder(name: String) = chat.createBrowserFolder(name)

    /** B16: loads a text preview for a browser file. */
    fun loadBrowserPreview(path: String) = chat.loadBrowserPreview(path)

    fun clearBrowserPreview() = chat.clearBrowserPreview()

    /** B16/B21: saves a host file (preview target) to system Downloads. */
    fun downloadBrowserFile(path: String, name: String) = chat.downloadBrowserFile(path, name)

    /** B21: saves a session attachment (image block) to system Downloads. */
    fun downloadSessionAttachment(sessionId: String, attachmentId: String, fileName: String) =
        chat.downloadSessionAttachment(sessionId, attachmentId, fileName)

    fun clearDownloadFeedback() = chat.clearDownloadFeedback()

    // ---------- B17: workbench ----------

    fun loadWorkbench() = sessions.loadWorkbench()

    fun bindWorkbench(path: String) = sessions.bindWorkbench(path)

    fun unbindWorkbench() = sessions.unbindWorkbench()

    /** B17 reorder commit: persists the client-local order (project or session list). */
    fun setWorkbenchOrder(order: com.dshandroid.app.data.cache.WorkbenchOrder) =
        sessions.setWorkbenchOrder(order)

    /** B19: forks the open session at a recorded turn seq (decision action). */
    fun forkTurnAt(sessionId: String, atSeq: Long) = chat.forkTurnAt(sessionId, atSeq)

    /**
     * B19 revert-ask: the host has no revert RPC, so the decision action asks
     * the agent (a normal prompt, single attempt) to revert the turn's files.
     */
    fun askRevertTurn(sessionId: String, atSeq: Long, files: List<String>) =
        chat.askRevertTurn(sessionId, atSeq, files)

    fun clearTurnDiffActionFeedback() = chat.clearTurnDiffActionFeedback()

    /** B20: loads per-session cost insights for the open session. */
    fun loadSessionCost(sessionId: String) = support.loadSessionCost(sessionId)

    /** B18: probes every saved profile (health/auth/session count) for the overview. */
    fun loadHostsOverview() = connection.loadHostsOverview()

    /** B7: checks GitHub Releases for a newer DSH Android build (own repo only). */
    fun checkAppUpdate() = connection.checkAppUpdate()

    /** B23: runs the read-only plugins preflight plan for one installed plugin. */
    fun runPluginsPreflight(action: String, name: String, version: String? = null) =
        support.runPluginsPreflight(action, name, version)

    fun clearPreflight() = support.clearPreflight()

    /** B11: loads the device-local note for a session. */
    fun loadSessionNote(sessionId: String) = chat.loadSessionNote(sessionId)

    /** B11: saves (or clears, when blank) the device-local session note. */
    fun saveSessionNote(sessionId: String, text: String) = chat.saveSessionNote(sessionId, text)

    // ---------- spec #20 ticket 17: plugin market + host/gateway diagnostics ----------
    // Step S2: bodies live in SupportController; facade delegations below.

    /** #17: standalone host/gateway diagnostics reload for the sheet. */
    fun loadHostGatewayDiagnostics() = support.loadHostGatewayDiagnostics()

    /**
     * #17: loads the read-only plugin market, mirroring the web client's
     * search flow (see SupportController.loadPluginMarket for the full doc).
     * Default parameters read the current Support section, as before.
     */
    fun loadPluginMarket(
        query: String = support.state.value.marketQuery,
        indexUrl: String? = support.state.value.marketIndexUrl,
        category: String? = support.state.value.marketCategory,
        sort: com.dshandroid.app.data.MarketSort? = support.state.value.marketSort,
        offset: Int = 0,
        forceRefresh: Boolean = false,
    ) = support.loadPluginMarket(query, indexUrl, category, sort, offset, forceRefresh)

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
    fun loadModelSettings() = support.loadModelSettings()

    // ---------- spec #20 ticket 18: handoff + context detail ----------

    // Step S4b: handoff helpers moved to SessionsController.
    /** GET /handoff on sessions home; the pointer is shown only when fresh and from another install. Silent everywhere. */
    fun loadHandoffContinue() = sessions.loadHandoffContinue()

    /**
     * POST /api/dsh-context/detail for the sheet (Step S4b: delegates to SessionsController).
     */
    fun loadContextDetail(sessionId: String) = sessions.loadContextDetail(sessionId)

    // ---------- spec #20 ticket 13: composer @ resolution ----------

    // Step S4b: @-resolution (loadAtMentions/clearAtMentions) delegated to ChatController.
    fun loadAtMentions(sessionId: String, query: String) = chat.loadAtMentions(sessionId, query)

    fun clearContextDetail() = sessions.clearContextDetail()


    /** #17: opens one market row's details (read-only); clears any stale README. */
    fun openPluginDetails(item: MarketItem) = support.openPluginDetails(item)

    /** #17: opens plugin details by package name/version (read-only). */
    fun openPluginDetails(name: String, version: String? = null) = support.openPluginDetails(name, version)

    /** #17: loads one plugin's README as plain text (display only, never executed). */
    fun loadPluginReadme(name: String) = support.loadPluginReadme(name)

    /** #17: leaves the details view, dropping details/README state. */
    fun closePluginDetail() = support.closePluginDetail()

    /** Clears @ suggestions when the @ token closes (composer text moved on). */
    fun clearAtMentions() = chat.clearAtMentions()


    // ---------- spec #20 ticket 16: model settings (edit) ----------

    /**
     * Discovers models for [draft] via llm.discoverModels (ticket #16, Step S4b: delegates to SupportController).
     */
    fun discoverProviderModels(
        draft: com.dshandroid.app.data.ProviderEditDraft,
        baseURL: String,
        api: String,
    ) = support.discoverProviderModels(draft, baseURL, api)

    /** Drops discovery results (editor closed or candidates consumed). */
    fun clearDiscoveredModels() = support.clearDiscoveredModels()

    /** Clears save feedback (called when opening/closing the editor). */
    fun clearModelEditFeedback() = support.clearModelEditFeedback()

    /**
     * Saves one provider edit (ticket #16, Step S4b: delegates to SupportController).
     */
    fun saveProviderEdit(
        draft: com.dshandroid.app.data.ProviderEditDraft,
        keyDraft: String?,
        clearKey: Boolean,
    ) = support.saveProviderEdit(draft, keyDraft, clearKey)

    // ---------- spec #20 ticket 14: workspace management ----------
    // Rename / remove-registration / move-to-top against the host registry.
    // Every write is single-attempt (never blindly retried): the gateway
    // wrapper verifies the host echo, then state is refreshed read-back and
    // the client-local workbench order is re-synced from the host order
    // (host order is canonical after a refresh).

    /** Loads host workspace rows (titles + accounted sessions) and mirrors ids/paths into [AppUiState.workspaces]. */
    fun loadWorkspaceMgmt() = sessions.loadWorkspaceMgmt()

    fun clearWorkspaceMgmtFeedback() = sessions.clearWorkspaceMgmtFeedback()

    /** Validates locally first (web parity); invalid titles never reach the RPC. */
    fun renameWorkspaceMgmt(workspaceId: String, rawTitle: String) =
        sessions.renameWorkspaceMgmt(workspaceId, rawTitle)

    /**
     * Removes a workspace registration only (directory/files/history stay).
     * Refuses to run without the explicit impact confirmation from the UI.
     */
    fun deleteWorkspaceMgmt(workspaceId: String, confirmed: Boolean) =
        sessions.deleteWorkspaceMgmt(workspaceId, confirmed)

    /** Moves a workspace to the top of the host registry order; local order re-syncs from the returned order. */
    fun moveWorkspaceToTop(workspaceId: String) = sessions.moveWorkspaceToTop(workspaceId)

    /** Moves a session to the top of its workspace's host manual order. */
    fun moveSessionToTop(workspaceId: String, sessionId: String) =
        sessions.moveSessionToTop(workspaceId, sessionId)

    /** Moves a workspace one position up/down in host order via insertBefore anchors. */
    fun moveWorkspaceStep(workspaceId: String, moveUp: Boolean) =
        sessions.moveWorkspaceStep(workspaceId, moveUp)

    /** Moves a session one position up/down within its workspace's host manual order. */
    fun moveSessionStep(workspaceId: String, sessionId: String, moveUp: Boolean) =
        sessions.moveSessionStep(workspaceId, sessionId, moveUp)

    // ---------- realtime ----------

    /**
     * Realtime routing (facade): chat frames go to ChatController,
     * HostChanged frames to ConnectionController (Step S4a).
     */
    private fun onFrame(frame: RealtimeFrame) {
        if (chat.onFrame(frame)) return
        connection.onHostChangedFrame(frame)
    }

}

