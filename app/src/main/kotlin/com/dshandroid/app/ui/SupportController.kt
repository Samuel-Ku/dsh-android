package com.dshandroid.app.ui

import android.content.Context
import com.dshandroid.app.data.GatewayApi
import com.dshandroid.app.data.cache.OperationsJournal
import com.dshandroid.app.data.cache.ProfilesStore
import com.dshandroid.app.data.cache.RelayStore
import com.dshandroid.app.data.cache.SessionCache
import com.dshandroid.app.data.security.VaultStatus
import com.dshandroid.app.data.recentKindSummary
import com.dshandroid.app.notify.RemoteNotifyService
import com.dshandroid.app.settings.ConfigStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Support section state (Step S2 of the VM split, `plans/next-work-after-1.3.0.md`):
 * diagnostics/crash logs, feedback, doctor, boards, session cost, plugins
 * preflight + plugin list, host/gateway diagnostics and the read-only plugin
 * market. [AppViewModel] facade combines this into [AppUiState]; the field
 * defaults mirror the original `AppUiState` defaults 1:1.
 */
data class SupportSection(
    val lastHealth: com.dshandroid.app.data.HealthInfo? = null,
    val lastProbe: com.dshandroid.app.data.ProbeResult? = null,
    val diagCachedSessions: Int = 0,
    val diagCachedEvents: Int = 0,
    val diagPendingOps: Int = 0,
    val diagLoading: Boolean = false,
    val crashLogs: com.dshandroid.app.data.CrashLogs? = null,
    val crashLogsLoading: Boolean = false,
    val crashLogsError: String? = null,
    val diagTestNotificationFeedback: String? = null,
    val relayStatusText: String? = null,
    val dshAdminText: String? = null,
    val tokenStorageText: String? = null,
    val plugins: List<com.dshandroid.app.data.PluginInfo> = emptyList(),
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
    val sessionCost: com.dshandroid.app.data.SessionCostInsights? = null,
    val costLoading: Boolean = false,
    val costError: String? = null,
    val pluginsPreflightPlan: com.dshandroid.app.data.PluginPreflightPlan? = null,
    val preflightLoading: Boolean = false,
    val preflightError: String? = null,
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
)

/** Cross-section snapshot the diagnostics text needs from the facade (config/profiles/realtime/sessions/presets live outside Support until S4). */
data class SupportDiagContext(
    val hasConfig: Boolean = false,
    val baseUrl: String? = null,
    val profileName: String? = null,
    val sessionsCount: Int = 0,
    val presetsCount: Int = 0,
    val currentSessionId: String? = null,
    val realtimeConnected: Boolean = false,
    val realtimeLastFrameAt: Long? = null,
)

/** Overlays the Support section onto the facade state (the single combine step in [AppViewModel]). */
internal fun AppUiState.withSupportSection(s: SupportSection): AppUiState = copy(
    lastHealth = s.lastHealth,
    lastProbe = s.lastProbe,
    diagCachedSessions = s.diagCachedSessions,
    diagCachedEvents = s.diagCachedEvents,
    diagPendingOps = s.diagPendingOps,
    diagLoading = s.diagLoading,
    crashLogs = s.crashLogs,
    crashLogsLoading = s.crashLogsLoading,
    crashLogsError = s.crashLogsError,
    diagTestNotificationFeedback = s.diagTestNotificationFeedback,
    relayStatusText = s.relayStatusText,
    dshAdminText = s.dshAdminText,
    tokenStorageText = s.tokenStorageText,
    plugins = s.plugins,
    feedbackSending = s.feedbackSending,
    feedbackResult = s.feedbackResult,
    doctorTarget = s.doctorTarget,
    doctorLoading = s.doctorLoading,
    doctorError = s.doctorError,
    doctorStarting = s.doctorStarting,
    taskBoard = s.taskBoard,
    tasksLoading = s.tasksLoading,
    tasksError = s.tasksError,
    teamsBoard = s.teamsBoard,
    sessionCost = s.sessionCost,
    costLoading = s.costLoading,
    costError = s.costError,
    pluginsPreflightPlan = s.pluginsPreflightPlan,
    preflightLoading = s.preflightLoading,
    preflightError = s.preflightError,
    hostDescribe = s.hostDescribe,
    hostDescribeError = s.hostDescribeError,
    gatewayDiagnostics = s.gatewayDiagnostics,
    gatewayDiagnosticsError = s.gatewayDiagnosticsError,
    hostGatewayLoading = s.hostGatewayLoading,
    marketIndexes = s.marketIndexes,
    marketIndexUrl = s.marketIndexUrl,
    marketIndexTitle = s.marketIndexTitle,
    marketItems = s.marketItems,
    marketCategories = s.marketCategories,
    marketCategory = s.marketCategory,
    marketSort = s.marketSort,
    marketQuery = s.marketQuery,
    marketOffset = s.marketOffset,
    marketNextOffset = s.marketNextOffset,
    marketFetchedAt = s.marketFetchedAt,
    marketLoading = s.marketLoading,
    marketError = s.marketError,
    pluginDetails = s.pluginDetails,
    pluginDetailsLoading = s.pluginDetailsLoading,
    pluginDetailsError = s.pluginDetailsError,
    pluginReadme = s.pluginReadme,
    pluginReadmeLoading = s.pluginReadmeLoading,
    pluginReadmeError = s.pluginReadmeError,
)

/**
 * Step S2 extraction (see `plans/next-work-after-1.3.0.md` pinned architecture):
 * owns diagnostics/feedback/doctor/boards/cost/plugins-preflight/market logic
 * 1:1 from the former `AppViewModel` bodies. The gateway client is read through
 * [clientProvider] on every call (profile switches swap the client in the
 * facade); the scope is the VM-owned `viewModelScope`.
 */
class SupportController(
    private val clientProvider: () -> GatewayApi?,
    private val scope: CoroutineScope,
    private val appContext: Context,
    private val cache: SessionCache,
    private val opsJournal: OperationsJournal,
    private val profilesStore: ProfilesStore,
    private val store: ConfigStore,
    private val relayStore: RelayStore,
    private val appVersionProvider: () -> String,
    private val diagContextProvider: () -> SupportDiagContext,
    private val onOpenSession: (String) -> Unit,
    private val onRefreshPendingOps: () -> Unit,
    private val onLoadHostStats: () -> Unit,
) {
    private val _section = MutableStateFlow(SupportSection())
    val state: StateFlow<SupportSection> = _section.asStateFlow()

    /** Disconnect semantics (Step S4a): back to section defaults. */
    fun reset() {
        _section.value = SupportSection()
    }

    fun refreshDiagnostics() {
        val c = clientProvider() ?: return
        val ctx = diagContextProvider()
        _section.update { it.copy(diagLoading = true) }
        scope.launch {
            try {
                val health = runCatching { c.health() }.getOrNull()
                val probe = runCatching { c.probe() }.getOrNull()
                val cachedSessions = withContext(Dispatchers.IO) { cache.loadSessions().size }
                val cachedEvents = withContext(Dispatchers.IO) {
                    diagContextProvider().currentSessionId?.let { cache.loadEvents(it, 100000).size } ?: 0
                }
                val pending = withContext(Dispatchers.IO) { opsJournal.loadActive(System.currentTimeMillis()).size }
                _section.update {
                    it.copy(
                        lastHealth = health, lastProbe = probe,
                        diagCachedSessions = cachedSessions, diagCachedEvents = cachedEvents,
                        diagPendingOps = pending, diagLoading = false,
                        tokenStorageText = tokenStorageText(),
                    )
                }
                if (ctx.hasConfig) onRefreshPendingOps()
                onLoadHostStats()
                loadPlugins()
                val relayText = runCatching { c.relayAdminStatus() }.getOrNull()
                    ?.let { com.dshandroid.app.data.parseRelayStatusSummary(it) }
                val dshText = runCatching { c.dshAdminInfo() }.getOrNull()
                    ?.let { com.dshandroid.app.data.parseDshAdminSummary(it) }
                _section.update { it.copy(relayStatusText = relayText, dshAdminText = dshText) }
                fetchCrashLogs(c)
                fetchHostGatewayDiagnostics(c)
            } catch (e: Exception) {
                _section.update { it.copy(diagLoading = false) }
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
        _section.update { it.copy(crashLogsLoading = true, crashLogsError = null) }
        try {
            val logs = c.crashLogs()
            _section.update { it.copy(crashLogs = logs, crashLogsLoading = false, crashLogsError = null) }
        } catch (e: CancellationException) {
            _section.update { it.copy(crashLogsLoading = false) }
            throw e
        } catch (e: Exception) {
            _section.update { it.copy(crashLogsLoading = false, crashLogsError = e.message ?: "Crash logs unavailable") }
        }
    }

    /** Standalone crash-logs reload for the diagnostics sheet. */
    fun loadCrashLogs() {
        val c = clientProvider() ?: return
        scope.launch { fetchCrashLogs(c) }
    }

    /** Ticket #9: posts the clearly-labeled TEST notification and records the outcome for the sheet. */
    fun sendTestNotification() {
        val posted = RemoteNotifyService.postTestNotification(appContext)
        _section.update {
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
        val s = _section.value
        val ctx = diagContextProvider()
        val h = s.lastHealth
        val p = s.lastProbe
        val lastFrameAgo = ctx.realtimeLastFrameAt?.let { ((System.currentTimeMillis() - it) / 1000).toString() + "s ago" } ?: "never"
        return buildString {
            appendLine("DSH Android diagnostics — ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
            appendLine("Gateway: ${ctx.baseUrl ?: "?"}")
            appendLine("Profile: ${ctx.profileName ?: "?"}")
            appendLine("Gateway version: ${h?.version ?: "?"}")
            appendLine("Status: ${h?.status ?: "?"} (upstreamOk=${h?.upstreamOk})")
            appendLine("Events mux connected: ${h?.muxConnected} / host connected: ${h?.hostConnected}")
            appendLine("Operations receipts supported: ${h?.operationsSupported}")
            appendLine("Probe: reachable=${p?.reachable} authOk=${p?.authOk} latencyMs=${p?.latencyMs}")
            appendLine("Realtime: connected=${ctx.realtimeConnected} lastFrame=$lastFrameAgo")
            appendLine("Sessions: ${ctx.sessionsCount} (cached=${s.diagCachedSessions})")
            appendLine("Current session cached events: ${s.diagCachedEvents}")
            appendLine("Pending operations: ${s.diagPendingOps}")
            appendLine("Presets: ${ctx.presetsCount}")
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

    fun loadPlugins() {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.pluginsState() }
                .onSuccess { _section.update { s -> s.copy(plugins = it) } }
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
        val c = clientProvider() ?: return
        val body = runCatching {
            com.dshandroid.app.data.buildFeedbackBody(
                type = type,
                message = message,
                contact = contact,
                appVersion = appVersionProvider(),
                includeDiagnostics = includeDiagnostics,
                includeCrashLogs = includeCrashLogs,
            )
        }.getOrElse { e ->
            _section.update { it.copy(feedbackResult = e.message ?: "Invalid feedback") }
            return
        }
        _section.update { it.copy(feedbackSending = true, feedbackResult = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.submitFeedback(body) } }
                .onSuccess { _section.update { it.copy(feedbackSending = false, feedbackResult = "Feedback sent. Thank you!") } }
                .onFailure { e ->
                    _section.update {
                        it.copy(
                            feedbackSending = false,
                            feedbackResult = (e.message ?: "Feedback failed") + " — your text is preserved; you can retry.",
                        )
                    }
                }
        }
    }

    fun clearFeedbackResult() = _section.update { it.copy(feedbackResult = null) }

    /** B10: loads the doctor target (plugin path + registered workspaces). */
    fun loadDoctorTarget() {
        val c = clientProvider() ?: return
        _section.update { it.copy(doctorLoading = true, doctorError = null) }
        scope.launch {
            val target = runCatching { withContext(Dispatchers.IO) { c.doctorTarget() } }.getOrNull()
            _section.update {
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
        val c = clientProvider() ?: return
        val ctx = diagContextProvider()
        val target = _section.value.doctorTarget
        val targetLabel = when {
            workspaceId != null -> target?.workspaces?.firstOrNull { it.workspaceId == workspaceId }
                ?.let { "Diagnose in workspace ${it.title.ifBlank { it.path }} (${it.path})." }
            cwd != null -> "Diagnose the currently loaded dsh-remote-plugin at $cwd."
            else -> null
        }
        val promptText = com.dshandroid.app.data.buildDoctorPrompt(
            symptom = symptom,
            environmentLines = listOf(
                "DSH Android ${appVersionProvider()}",
                "Gateway: ${ctx.baseUrl ?: "?"}",
                "Gateway version: ${_section.value.lastHealth?.version ?: "?"}",
                "Realtime: ${if (ctx.realtimeConnected) "connected" else "disconnected"}",
            ),
            targetLabel = targetLabel,
            diagnosticsText = if (includeDiagnostics) diagnosticsText() else null,
        )
        _section.update { it.copy(doctorStarting = true, doctorError = null) }
        scope.launch {
            var createdId: String? = null
            try {
                createdId = withContext(Dispatchers.IO) { c.createSession(workspaceId = workspaceId, cwd = cwd) }
                withContext(Dispatchers.IO) {
                    c.prompt(createdId!!, listOf(com.dshandroid.app.data.ContentBlock.Text(promptText)), mode = "queue")
                }
                _section.update { it.copy(doctorStarting = false) }
                onOpenSession(createdId)
            } catch (e: Exception) {
                _section.update {
                    it.copy(
                        doctorStarting = false,
                        doctorError = if (createdId != null) {
                            "Doctor session created but the prompt was not sent — it is kept in the sheet for copying."
                        } else {
                            e.message ?: "Could not start the doctor session"
                        },
                    )
                }
                if (createdId != null) onOpenSession(createdId)
            }
        }
    }

    /** Diagnostic prompt text for copy/manual-send fallback (B10). */
    fun doctorPromptText(): String = com.dshandroid.app.data.buildDoctorPrompt(
        symptom = "",
        environmentLines = listOf("DSH Android ${appVersionProvider()}"),
        targetLabel = null,
        diagnosticsText = diagnosticsText(),
    )

    /** B12: loads the task board + teams for one workspace (read-only). */
    fun loadBoards(workspaceId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(tasksLoading = true, tasksError = null) }
        scope.launch {
            val boardResult = runCatching { withContext(Dispatchers.IO) { c.taskBoard(workspaceId) } }
            val teamsResult = runCatching { withContext(Dispatchers.IO) { c.teamsBoard(workspaceId) } }
            val board = boardResult.getOrNull()
            val teams = teamsResult.getOrNull()
            val failureDetail = boardResult.exceptionOrNull()?.message
                ?: teamsResult.exceptionOrNull()?.message
            _section.update {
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

    /** B20: loads per-session cost insights for the open session. */
    fun loadSessionCost(sessionId: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(costLoading = true, costError = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.sessionCostInsights(sessionId) } }
                .onSuccess { cost -> _section.update { it.copy(sessionCost = cost, costLoading = false) } }
                .onFailure { e ->
                    _section.update { it.copy(costLoading = false, costError = e.message ?: "Cost insights unavailable") }
                }
        }
    }

    /** B23: runs the read-only plugins preflight plan for one installed plugin. */
    fun runPluginsPreflight(action: String, name: String, version: String? = null) {
        val c = clientProvider() ?: return
        _section.update { it.copy(preflightLoading = true, preflightError = null, pluginsPreflightPlan = null) }
        scope.launch {
            try {
                val revision = runCatching { withContext(Dispatchers.IO) { c.pluginsRevision() } }.getOrNull()
                val plan = withContext(Dispatchers.IO) { c.pluginsPreflight(action, name, version, revision) }
                _section.update {
                    it.copy(
                        preflightLoading = false,
                        pluginsPreflightPlan = plan,
                        preflightError = if (plan == null) "Host returned no preflight plan." else null,
                    )
                }
            } catch (e: Exception) {
                _section.update {
                    it.copy(preflightLoading = false, preflightError = e.message ?: "Preflight failed")
                }
            }
        }
    }

    fun clearPreflight() {
        _section.update { it.copy(pluginsPreflightPlan = null, preflightError = null) }
    }

    /**
     * #17: loads host.describe + gateway /diagnostics into diagnostics state
     * (called from [refreshDiagnostics]). Each source fails independently
     * into its own error field; previous values are kept on failure so a
     * transient error does not blank the section.
     */
    private suspend fun fetchHostGatewayDiagnostics(c: GatewayApi) {
        _section.update { it.copy(hostGatewayLoading = true, hostDescribeError = null, gatewayDiagnosticsError = null) }
        try {
            val host = try {
                c.hostDescribe()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _section.update { it.copy(hostDescribeError = e.message ?: "Host info unavailable") }
                null
            }
            val diag = try {
                c.gatewayDiagnostics()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _section.update { it.copy(gatewayDiagnosticsError = e.message ?: "Gateway diagnostics unavailable") }
                null
            }
            _section.update {
                it.copy(
                    hostDescribe = host ?: it.hostDescribe,
                    gatewayDiagnostics = diag ?: it.gatewayDiagnostics,
                    hostGatewayLoading = false,
                    hostDescribeError = if (host == null) it.hostDescribeError ?: "Host info unavailable" else null,
                    gatewayDiagnosticsError = if (diag == null) it.gatewayDiagnosticsError ?: "Gateway diagnostics unavailable" else null,
                )
            }
        } catch (e: CancellationException) {
            _section.update { it.copy(hostGatewayLoading = false) }
            throw e
        }
    }

    /** #17: standalone host/gateway diagnostics reload for the sheet. */
    fun loadHostGatewayDiagnostics() {
        val c = clientProvider() ?: return
        scope.launch { fetchHostGatewayDiagnostics(c) }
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
        query: String = _section.value.marketQuery,
        indexUrl: String? = _section.value.marketIndexUrl,
        category: String? = _section.value.marketCategory,
        sort: com.dshandroid.app.data.MarketSort? = _section.value.marketSort,
        offset: Int = 0,
        forceRefresh: Boolean = false,
    ) {
        val c = clientProvider() ?: return
        val searching = offset == 0
        val previous = _section.value
        val changedSearch = searching && (
            query != previous.marketQuery || indexUrl != previous.marketIndexUrl ||
                category != previous.marketCategory || sort != previous.marketSort
            )
        _section.update {
            it.copy(
                marketLoading = true, marketError = null,
                marketQuery = query, marketCategory = category, marketSort = sort,
                marketOffset = offset,
                marketFetchedAt = if (changedSearch) null else it.marketFetchedAt,
            )
        }
        scope.launch {
            try {
                val indexes = withContext(Dispatchers.IO) { c.pluginMarketIndexes() }
                if (!indexes.available) {
                    _section.update {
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
                    ?: usable.firstOrNull { it.url == _section.value.marketIndexUrl }
                    ?: usable.firstOrNull()
                if (chosen == null) {
                    _section.update {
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
                        fetchedAt = if (changedSearch) null else _section.value.marketFetchedAt,
                        forceRefresh = forceRefresh,
                    )
                }
                _section.update {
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
                _section.update { it.copy(marketLoading = false) }
                throw e
            } catch (e: Exception) {
                _section.update { it.copy(marketLoading = false, marketError = e.message ?: "Plugin market unavailable") }
            }
        }
    }

    /** #17: opens one market row's details (read-only); clears any stale README. */
    fun openPluginDetails(item: com.dshandroid.app.data.MarketItem) = openPluginDetails(item.name, item.version)

    /** #17: opens plugin details by package name/version (read-only). */
    fun openPluginDetails(name: String, version: String? = null) {
        val c = clientProvider() ?: return
        _section.update {
            it.copy(
                pluginDetailsLoading = true, pluginDetailsError = null, pluginDetails = null,
                pluginReadme = null, pluginReadmeError = null, pluginReadmeLoading = false,
            )
        }
        scope.launch {
            try {
                val details = withContext(Dispatchers.IO) { c.pluginDetails(name, version) }
                _section.update {
                    it.copy(
                        pluginDetailsLoading = false,
                        pluginDetails = details,
                        pluginDetailsError = if (details == null) "Plugin details unavailable." else null,
                    )
                }
            } catch (e: CancellationException) {
                _section.update { it.copy(pluginDetailsLoading = false) }
                throw e
            } catch (e: Exception) {
                _section.update { it.copy(pluginDetailsLoading = false, pluginDetailsError = e.message ?: "Plugin details unavailable") }
            }
        }
    }

    /** #17: loads one plugin's README as plain text (display only, never executed). */
    fun loadPluginReadme(name: String) {
        val c = clientProvider() ?: return
        _section.update { it.copy(pluginReadmeLoading = true, pluginReadmeError = null, pluginReadme = null) }
        scope.launch {
            try {
                val readme = withContext(Dispatchers.IO) { c.pluginReadme(name) }
                _section.update { it.copy(pluginReadmeLoading = false, pluginReadme = readme) }
            } catch (e: CancellationException) {
                _section.update { it.copy(pluginReadmeLoading = false) }
                throw e
            } catch (e: Exception) {
                _section.update { it.copy(pluginReadmeLoading = false, pluginReadmeError = e.message ?: "README unavailable") }
            }
        }
    }

    /** #17: leaves the details view, dropping details/README state. */
    fun closePluginDetail() {
        _section.update {
            it.copy(
                pluginDetails = null, pluginDetailsLoading = false, pluginDetailsError = null,
                pluginReadme = null, pluginReadmeLoading = false, pluginReadmeError = null,
            )
        }
    }
}
