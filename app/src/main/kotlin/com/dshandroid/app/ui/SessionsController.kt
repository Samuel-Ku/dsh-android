package com.dshandroid.app.ui

import com.dshandroid.app.R

import com.dshandroid.app.data.GatewayApi
import com.dshandroid.app.data.contextTimelineDetailRev
import com.dshandroid.app.data.OperationsExecutor
import com.dshandroid.app.data.cache.SessionCache
import com.dshandroid.app.settings.ConfigStore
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
 * Sessions section state (Step S4b of the VM split,
 * `plans/next-work-after-1.3.0.md`): sessions list/workspaces/meta/pin/
 * archive/search, schedules + history + delivery, skills center,
 * announcements, workbench binding/order, agent presets, handoff +
 * context detail, and workspace management. Defaults mirror
 * `AppUiState` 1:1 (announcement seen/voted seeded from the store).
 */
data class SessionsSection(
    val sessions: List<com.dshandroid.app.data.SessionSummary> = emptyList(),
    val workspaces: List<com.dshandroid.app.data.Workspace> = emptyList(),
    val sessionsLoading: Boolean = false,
    val sessionsError: String? = null,
    val pinnedIds: Set<String> = emptySet(),
    val archivedIds: Set<String> = emptySet(),
    val showArchived: Boolean = false,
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
    val workbench: com.dshandroid.app.data.WorkbenchBinding? = null,
    val workbenchLoading: Boolean = false,
    val workbenchError: String? = null,
    val workbenchOrder: com.dshandroid.app.data.cache.WorkbenchOrder = com.dshandroid.app.data.cache.WorkbenchOrder(),
    val handoffContinue: com.dshandroid.app.data.HandoffPointer? = null,
    val contextDetail: com.dshandroid.app.data.ContextDetail? = null,
    val contextDetailSessionId: String? = null,
    val contextDetailLoading: Boolean = false,
    val contextDetailError: String? = null,
    val contextDetailStale: Boolean = false,
    val workspaceMgmt: List<com.dshandroid.app.data.WorkspaceMgmtInfo> = emptyList(),
    val workspaceMgmtLoading: Boolean = false,
    val workspaceMgmtError: String? = null,
    val workspaceMgmtFeedback: String? = null,
    val workspaceMgmtBusyId: String? = null,
)

/** Overlays the Sessions section onto the facade state (one combine step in [AppViewModel]). */
internal fun AppUiState.withSessionsSection(s: SessionsSection): AppUiState = copy(
    sessions = s.sessions,
    workspaces = s.workspaces,
    sessionsLoading = s.sessionsLoading,
    sessionsError = s.sessionsError,
    pinnedIds = s.pinnedIds,
    archivedIds = s.archivedIds,
    showArchived = s.showArchived,
    hostHits = s.hostHits,
    hostSearchLoading = s.hostSearchLoading,
    hostSearchUnsupported = s.hostSearchUnsupported,
    hostSearchError = s.hostSearchError,
    skillItems = s.skillItems,
    skillsLoading = s.skillsLoading,
    skillsError = s.skillsError,
    skillDetail = s.skillDetail,
    skillDetailLoading = s.skillDetailLoading,
    skillDetailError = s.skillDetailError,
    scheduleTasks = s.scheduleTasks,
    schedulesLoading = s.schedulesLoading,
    schedulesError = s.schedulesError,
    hostStats = s.hostStats,
    scheduleSaving = s.scheduleSaving,
    scheduleFeedback = s.scheduleFeedback,
    announcements = s.announcements,
    announcementsLoading = s.announcementsLoading,
    announcementsError = s.announcementsError,
    annSeenIds = s.annSeenIds,
    annVotedIds = s.annVotedIds,
    annSubmitting = s.annSubmitting,
    agentPresets = s.agentPresets,
    scheduleHistoryPage = s.scheduleHistoryPage,
    historyTask = s.historyTask,
    historyLoading = s.historyLoading,
    historyError = s.historyError,
    deliveryStatuses = s.deliveryStatuses,
    workbench = s.workbench,
    workbenchLoading = s.workbenchLoading,
    workbenchError = s.workbenchError,
    workbenchOrder = s.workbenchOrder,
    handoffContinue = s.handoffContinue,
    contextDetail = s.contextDetail,
    contextDetailSessionId = s.contextDetailSessionId,
    contextDetailLoading = s.contextDetailLoading,
    contextDetailError = s.contextDetailError,
    contextDetailStale = s.contextDetailStale,
    workspaceMgmt = s.workspaceMgmt,
    workspaceMgmtLoading = s.workspaceMgmtLoading,
    workspaceMgmtError = s.workspaceMgmtError,
    workspaceMgmtFeedback = s.workspaceMgmtFeedback,
    workspaceMgmtBusyId = s.workspaceMgmtBusyId,
)

/**
 * Step S4b extraction (see `plans/next-work-after-1.3.0.md`): owns the
 * sessions/schedules/skills/announcements/workbench/handoff/workspace-mgmt
 * logic 1:1 from the former `AppViewModel` bodies. After this step the VM
 * is only combine + init + facade delegations + attentionInbox().
 */
class SessionsController(
    private val clientProvider: () -> GatewayApi?,
    private val scope: CoroutineScope,
    private val cache: SessionCache,
    private val cacheDir: java.io.File,
    private val contextProvider: () -> android.content.Context,
    private val localize: MessageLocalizer = MessageLocalizer { id, args -> contextProvider().getString(id, *args) },
    private val store: ConfigStore,
    private val opsExecutorProvider: () -> OperationsExecutor?,
    private val appVersionProvider: () -> String,
    private val activeProfileIdProvider: () -> String?,
    private val projectionsProvider: () -> JsonObject?,
    private val configClientIdProvider: () -> String,
    private val onOpenSession: (String) -> Unit,
    private val onCloseSession: () -> Unit,
    private val currentSessionIdProvider: () -> String?,
    private val onRefreshPendingOps: () -> Unit,
    initialAnnSeenIds: Set<String> = emptySet(),
    initialAnnVotedIds: Set<String> = emptySet(),
) {
    private val _section = MutableStateFlow(
        SessionsSection(annSeenIds = initialAnnSeenIds, annVotedIds = initialAnnVotedIds),
    )
    val state: StateFlow<SessionsSection> = _section.asStateFlow()

    private var hostSearchJob: Job? = null

    /** Disconnect semantics (Step S4a): back to section defaults. */
    fun reset() {
        _section.value = SessionsSection()
    }

    // ---------- sessions list / workspaces / pin / archive ----------

    fun refreshSessions() {
        val c = clientProvider() ?: return
        _section.update { it.copy(sessionsLoading = true, sessionsError = null) }
        scope.launch {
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
                _section.update { s -> s.copy(sessions = visible, sessionsLoading = false) }
                scope.launch {
                    runCatching { c.workspaceMeta() }.onSuccess { meta ->
                        _section.update { it.copy(pinnedIds = meta.pinned, archivedIds = meta.archived) }
                    }
                }
            } catch (e: Exception) {
                val cached = withContext(Dispatchers.IO) { cache.loadSessions() }
                if (cached.isNotEmpty()) {
                    _section.update { it.copy(sessions = cached, sessionsLoading = false, sessionsError = localize(R.string.i18n_msg_sessions_showing_cached, e.message ?: localize(R.string.i18n_msg_list_failed_lower))) }
                } else {
                    _section.update { it.copy(sessionsLoading = false, sessionsError = e.message ?: localize(R.string.i18n_msg_list_failed_lower)) }
                }
            }
        }
    }

    fun refreshWorkspaces() {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.listWorkspaces() }.onSuccess { ws -> _section.update { it.copy(workspaces = ws) } }
        }
    }

    fun createSession(workspaceId: String?, agentPreset: String? = null) {
        val c = clientProvider() ?: return
        scope.launch {
            try {
                val id = c.createSession(workspaceId = workspaceId, agentPreset = agentPreset)
                refreshSessions()
                onOpenSession(id)
            } catch (e: Exception) {
                _section.update { it.copy(sessionsError = e.message) }
            }
        }
    }

    fun renameSession(sessionId: String, title: String) {
        val c = clientProvider() ?: return
        scope.launch { runCatching { c.renameSession(sessionId, title) }; refreshSessions() }
    }

    fun cancelTurn(sessionId: String) {
        val c = clientProvider() ?: return
        scope.launch { runCatching { c.cancelSession(sessionId) } }
    }

    fun archiveSession(sessionId: String) {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.archiveSession(sessionId) }
                .onSuccess {
                    if (currentSessionIdProvider() == sessionId) onCloseSession()
                    refreshSessions()
                }
                .onFailure { e -> _section.update { it.copy(sessionsError = e.message) } }
        }
    }

    /** Create a workspace by path, then a session inside it (desktop parity). */
    fun createWorkspaceAndSession(path: String, agentPreset: String? = null) {
        val c = clientProvider() ?: return
        val clean = path.trim()
        if (clean.isEmpty()) return
        scope.launch {
            try {
                val ws = c.createWorkspace(clean)
                refreshWorkspaces()
                val id = c.createSession(workspaceId = ws.workspaceId, agentPreset = agentPreset)
                refreshSessions()
                onOpenSession(id)
            } catch (e: Exception) {
                _section.update { it.copy(sessionsError = e.message) }
            }
        }
    }

    fun refreshWorkspaceMeta() {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.workspaceMeta() }.onSuccess { meta ->
                _section.update { it.copy(pinnedIds = meta.pinned, archivedIds = meta.archived) }
                refreshSessions()
            }
        }
    }

    fun togglePin(sessionId: String) {
        val c = clientProvider() ?: return
        val pinned = sessionId in _section.value.pinnedIds
        scope.launch {
            runCatching { if (pinned) c.unpinSession(sessionId) else c.pinSession(sessionId) }
                .onSuccess { ids -> _section.update { it.copy(pinnedIds = ids) } }
                .onFailure { e -> _section.update { it.copy(sessionsError = e.message) } }
        }
    }

    fun unarchiveSession(sessionId: String) {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.unarchiveSession(sessionId) }
                .onSuccess { refreshWorkspaceMeta() }
                .onFailure { e -> _section.update { it.copy(sessionsError = e.message) } }
        }
    }

    fun setShowArchived(show: Boolean) = _section.update { it.copy(showArchived = show) }

    // ---------- host search / skills ----------

    fun searchHost(query: String) {
        val c = clientProvider() ?: return
        hostSearchJob?.cancel()
        val q = query.trim()
        if (q.length < 3) {
            _section.update { it.copy(hostHits = emptyList(), hostSearchLoading = false, hostSearchUnsupported = false, hostSearchError = null) }
            return
        }
        _section.update { it.copy(hostSearchLoading = true) }
        hostSearchJob = scope.launch {
            kotlinx.coroutines.delay(600)
            runCatching { c.searchSessions(q) }
                .onSuccess { hits -> _section.update { it.copy(hostHits = hits, hostSearchLoading = false, hostSearchUnsupported = false, hostSearchError = null) } }
                .onFailure { e ->
                    val unsupported = e.message?.contains("search-disabled", ignoreCase = true) == true ||
                        e.message?.contains("search is disabled", ignoreCase = true) == true
                    _section.update {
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
        val c = clientProvider() ?: return
        _section.update { it.copy(skillsLoading = true, skillsError = null) }
        scope.launch {
            runCatching { c.skillsCenterList() }
                .onSuccess { _section.update { s -> s.copy(skillItems = it, skillsLoading = false) } }
                .onFailure { e -> _section.update { it.copy(skillsLoading = false, skillsError = e.message ?: localize(R.string.i18n_msg_skills_unavailable)) } }
        }
    }

    fun openSkill(item: com.dshandroid.app.data.SkillCenterItem) {
        val c = clientProvider() ?: return
        _section.update { it.copy(skillDetailLoading = true, skillDetailError = null, skillDetail = null) }
        scope.launch {
            runCatching { c.skillsCenterRead(item.id) }
                .onSuccess { _section.update { s -> s.copy(skillDetail = it, skillDetailLoading = false) } }
                .onFailure { e -> _section.update { it.copy(skillDetailLoading = false, skillDetailError = e.message ?: localize(R.string.i18n_msg_skill_unreadable)) } }
        }
    }

    fun closeSkill() = _section.update { it.copy(skillDetail = null, skillDetailError = null, skillDetailLoading = false) }
    // ---------- schedules / host stats ----------

    fun loadSchedules() {
        val c = clientProvider() ?: return
        _section.update { it.copy(schedulesLoading = true, schedulesError = null) }
        scope.launch {
            runCatching { c.scheduleList() }
                .onSuccess { page -> _section.update { it.copy(scheduleTasks = page.items, schedulesLoading = false) } }
                .onFailure { e -> _section.update { it.copy(schedulesLoading = false, schedulesError = e.message ?: localize(R.string.i18n_msg_schedules_unavailable)) } }
        }
    }

    fun loadHostStats() {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.hostStatsSummary(7) }
                .onSuccess { _section.update { s -> s.copy(hostStats = it) } }
        }
    }

    fun saveScheduleEditor(
        original: com.dshandroid.app.data.ScheduleTask?,
        title: String, prompt: String, kind: String, timingValue: String,
        zone: String, weekdays: String, destination: String, sessionId: String, cwd: String,
    ) {
        val c = clientProvider() ?: return
        _section.update { it.copy(scheduleSaving = true, schedulesError = null, scheduleFeedback = null) }
        scope.launch {
            try {
                val timing = com.dshandroid.app.data.ScheduleTiming.build(kind, timingValue, zone, weekdays)
                if (original == null) {
                    val patch = com.dshandroid.app.data.scheduleCreatePatch(title, prompt, timing, destination, sessionId, cwd)
                    scheduleWrite("schedule.create", patch) { c.scheduleCreate(patch) }
                } else {
                    val fresh = c.scheduleView(original.id)
                    if (fresh.updatedAt != original.updatedAt) {
                        throw IllegalStateException(localize(R.string.i18n_msg_automation_changed_elsewhere))
                    }
                    val timingChanged = kind != original.kind || zone != (original.timeZone ?: "") ||
                        timingValue != initialTimingValue(original) || weekdays != original.weekdays.joinToString(",")
                    val targetChanged = destination != original.targetKind ||
                        if (destination == "session") sessionId != original.targetSessionId else cwd != (original.targetCwd ?: "")
                    val patch = com.dshandroid.app.data.scheduleEditPatch(
                        original, title, prompt, timingChanged, timing, targetChanged, destination, sessionId, cwd,
                    )
                    if (patch.isEmpty()) {
                        _section.update { it.copy(scheduleSaving = false) }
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
                _section.update { it.copy(scheduleFeedback = localize(R.string.i18n_msg_saved_to_host), scheduleSaving = false) }
                loadSchedules()
            } catch (e: com.dshandroid.app.data.OperationsPendingException) {
                onRefreshPendingOps()
                _section.update {
                    it.copy(scheduleSaving = false, schedulesError = localize(R.string.i18n_msg_write_unconfirmed, e.operationId))
                }
            } catch (e: Exception) {
                _section.update { it.copy(scheduleSaving = false, schedulesError = e.message ?: localize(R.string.i18n_msg_save_failed)) }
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
        val c = clientProvider() ?: return
        val exec = opsExecutorProvider()
        if (runCatching { c.operationsSupported() }.getOrDefault(false) && exec != null) {
            exec.execute(method, payload, null)
        } else {
            direct()
        }
    }

    fun runSchedule(task: com.dshandroid.app.data.ScheduleTask) {
        val c = clientProvider() ?: return
        scope.launch {
            try {
                val payload = kotlinx.serialization.json.buildJsonObject {
                    put("id", kotlinx.serialization.json.JsonPrimitive(task.id))
                }
                scheduleWrite("schedule.run", payload) { c.scheduleRun(task.id) }
                _section.update { it.copy(scheduleFeedback = localize(R.string.i18n_msg_delivery_confirmed)) }
                loadSchedules()
            } catch (e: Exception) {
                _section.update { it.copy(schedulesError = e.message) }
            }
        }
    }

    fun toggleSchedule(task: com.dshandroid.app.data.ScheduleTask) {
        val c = clientProvider() ?: return
        val activate = task.status == "paused"
        scope.launch {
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
                _section.update { it.copy(schedulesError = e.message) }
            }
        }
    }

    fun deleteSchedule(task: com.dshandroid.app.data.ScheduleTask) {
        val c = clientProvider() ?: return
        scope.launch {
            try {
                val payload = kotlinx.serialization.json.buildJsonObject {
                    put("id", kotlinx.serialization.json.JsonPrimitive(task.id))
                    put("action", kotlinx.serialization.json.JsonPrimitive("delete"))
                    put("expectedUpdatedAt", task.updatedAt?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
                }
                scheduleWrite("schedule.edit", payload) { c.scheduleDelete(task.id, task.updatedAt) }
                loadSchedules()
            } catch (e: Exception) {
                _section.update { it.copy(schedulesError = e.message) }
            }
        }
    }

    // ---------- announcements ----------

    fun loadAnnouncements() {
        val c = clientProvider() ?: return
        _section.update { it.copy(announcementsLoading = true, announcementsError = null) }
        scope.launch {
            runCatching { c.fetchAnnouncements(appVersionProvider()) }
                .onSuccess { list ->
                    _section.update { it.copy(announcements = list, announcementsLoading = false) }
                }
                .onFailure { e -> _section.update { it.copy(announcementsLoading = false, announcementsError = e.message) } }
        }
    }

    fun markAnnouncementsSeen() {
        val seen = _section.value.annSeenIds + _section.value.announcements.map { it.id }
        store.seenAnnouncements = seen
        _section.update { it.copy(annSeenIds = seen) }
    }

    fun submitAnnouncementVote(
        announcement: com.dshandroid.app.data.Announcement,
        answers: List<com.dshandroid.app.data.AnnAnswer>,
    ) {
        val c = clientProvider() ?: return
        val poll = announcement.poll ?: return
        _section.update { it.copy(annSubmitting = true, announcementsError = null) }
        scope.launch {
            try {
                val version = appVersionProvider()
                c.submitAnnouncementVote(announcement.id, poll.id, poll.legacy, answers, version)
                val voted = _section.value.annVotedIds + announcement.id
                store.votedAnnouncements = voted
                _section.update { it.copy(annVotedIds = voted, annSubmitting = false) }
            } catch (e: Exception) {
                _section.update { it.copy(annSubmitting = false, announcementsError = e.message ?: localize(R.string.i18n_msg_vote_failed)) }
            }
        }
    }

    // ---------- agent presets / schedule history / delivery ----------

    fun loadAgentPresets() {
        val c = clientProvider() ?: return
        scope.launch {
            runCatching { c.agentPresetsList() }
                .onSuccess { _section.update { s -> s.copy(agentPresets = it) } }
        }
    }

    fun loadScheduleHistory(task: com.dshandroid.app.data.ScheduleTask) {
        val c = clientProvider() ?: return
        _section.update { it.copy(historyTask = task, historyLoading = true, historyError = null, scheduleHistoryPage = null) }
        scope.launch {
            runCatching { c.scheduleHistory(task.id) }
                .onSuccess { _section.update { s -> s.copy(scheduleHistoryPage = it, historyLoading = false) } }
                .onFailure { e -> _section.update { it.copy(historyLoading = false, historyError = e.message ?: localize(R.string.i18n_msg_history_unavailable)) } }
        }
    }

    fun loadMoreScheduleHistory() {
        val c = clientProvider() ?: return
        val task = _section.value.historyTask ?: return
        val before = _section.value.scheduleHistoryPage?.nextBefore ?: return
        scope.launch {
            runCatching { c.scheduleHistory(task.id, before = before) }
                .onSuccess { page ->
                    _section.update { s ->
                        val merged = (s.scheduleHistoryPage?.records ?: emptyList()) + page.records
                        s.copy(scheduleHistoryPage = page.copy(records = merged.distinctBy { it.messageId }))
                    }
                }
        }
    }

    fun checkDelivery(record: com.dshandroid.app.data.DeliveryRecord) {
        val c = clientProvider() ?: return
        val sessionId = record.targetSessionId ?: return
        scope.launch {
            _section.update { it.copy(deliveryStatuses = it.deliveryStatuses + (record.messageId to "checking")) }
            val status = runCatching { c.deliveryStatus(sessionId, record.messageId) }.getOrNull() ?: localize(R.string.i18n_msg_unverified)
            _section.update { it.copy(deliveryStatuses = it.deliveryStatuses + (record.messageId to status)) }
        }
    }

    // ---------- workbench ----------

    private fun workbenchStore(): com.dshandroid.app.data.cache.WorkbenchOrderStore =
        com.dshandroid.app.data.cache.WorkbenchOrderStore(cacheDir, activeProfileIdProvider() ?: "default")

    fun loadWorkbench() {
        val c = clientProvider() ?: return
        _section.update { it.copy(workbenchLoading = true, workbenchError = null) }
        scope.launch {
            val binding = runCatching { withContext(Dispatchers.IO) { c.workbench() } }.getOrNull()
            val order = withContext(Dispatchers.IO) { workbenchStore().load() }
            _section.update {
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
        val c = clientProvider() ?: return
        val clean = path.trim()
        if (clean.isEmpty()) {
            _section.update { it.copy(workbenchError = localize(R.string.i18n_msg_enter_absolute_path)) }
            return
        }
        _section.update { it.copy(workbenchLoading = true, workbenchError = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.workbenchBind(clean) } }
                .onSuccess { binding -> _section.update { it.copy(workbenchLoading = false, workbench = binding) } }
                .onFailure { e ->
                    _section.update { it.copy(workbenchLoading = false, workbenchError = e.message ?: localize(R.string.i18n_msg_bind_failed)) }
                }
        }
    }

    fun unbindWorkbench() {
        val c = clientProvider() ?: return
        _section.update { it.copy(workbenchLoading = true, workbenchError = null) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { c.workbenchUnbind() } }
                .onSuccess { binding -> _section.update { it.copy(workbenchLoading = false, workbench = binding) } }
                .onFailure { e ->
                    _section.update { it.copy(workbenchLoading = false, workbenchError = e.message ?: localize(R.string.i18n_msg_unbind_failed)) }
                }
        }
    }

    /** B17 reorder commit: persists the client-local order (project or session list). */
    fun setWorkbenchOrder(order: com.dshandroid.app.data.cache.WorkbenchOrder) {
        _section.update { it.copy(workbenchOrder = order) }
        scope.launch(Dispatchers.IO) { workbenchStore().save(order) }
    }

    // ---------- handoff + context detail ----------

    private fun handoffDevice(): String = com.dshandroid.app.data.handoffDeviceLabel(android.os.Build.MODEL)

    /** Own stable per-install clientId (connection config, else the persisted store id). */
    private fun handoffClientId(): String =
        configClientIdProvider().trim().ifBlank { store.clientId() }

    /** GET /handoff on sessions home; the pointer is shown only when fresh and from another install. Silent everywhere. */
    fun loadHandoffContinue() {
        val c = clientProvider() ?: return
        scope.launch {
            try {
                val pointer = withContext(Dispatchers.IO) { c.handoff() }
                val show = com.dshandroid.app.data.shouldShowHandoffContinue(
                    pointer, handoffDevice(), handoffClientId(), System.currentTimeMillis(),
                )
                _section.update { it.copy(handoffContinue = if (show) pointer else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _section.update { it.copy(handoffContinue = null) }
            }
        }
    }

    /** PUT /handoff when leaving a session (closeSession hook, wired from ChatController). Silent best-effort. */
    fun putHandoffOnLeave(sessionId: String, title: String) {
        val c = clientProvider() ?: return
        val device = handoffDevice()
        val clientId = handoffClientId()
        scope.launch {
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
     * mismatched detail lands with [SessionsSection.contextDetailStale] set.
     */
    fun loadContextDetail(sessionId: String) {
        val c = clientProvider() ?: return
        _section.update {
            it.copy(
                contextDetail = null, contextDetailSessionId = sessionId,
                contextDetailLoading = true, contextDetailError = null, contextDetailStale = false,
            )
        }
        scope.launch {
            try {
                val first = withContext(Dispatchers.IO) { c.contextDetail(sessionId) }
                if (first == null) {
                    _section.update { s ->
                        if (s.contextDetailSessionId == sessionId) s.copy(
                            contextDetailLoading = false,
                            contextDetailError = localize(R.string.i18n_msg_context_detail_session),
                        ) else s
                    }
                    return@launch
                }
                var detail = first
                val firstAction = com.dshandroid.app.data.contextDetailAction(
                    projectionsProvider().contextTimelineDetailRev(), first.rev, alreadyRefetched = false,
                )
                // Unknown projection revision cannot verify the detail: it is
                // shown with the stale warning (ACCEPT_STALE), never silently
                // trusted. The mismatch -> refetch path below is unchanged.
                var stale = firstAction == com.dshandroid.app.data.ContextDetailAction.ACCEPT_STALE
                if (firstAction == com.dshandroid.app.data.ContextDetailAction.REFETCH_ONCE) {
                    val second = withContext(Dispatchers.IO) { c.contextDetail(sessionId) }
                    if (second == null) {
                        stale = true
                    } else {
                        detail = second
                        stale = com.dshandroid.app.data.contextDetailAction(
                            projectionsProvider().contextTimelineDetailRev(), second.rev, alreadyRefetched = true,
                        ) == com.dshandroid.app.data.ContextDetailAction.ACCEPT_STALE
                    }
                }
                _section.update { s ->
                    if (s.contextDetailSessionId == sessionId) s.copy(
                        contextDetail = detail, contextDetailStale = stale, contextDetailLoading = false,
                    ) else s
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _section.update { s ->
                    if (s.contextDetailSessionId == sessionId) s.copy(
                        contextDetailLoading = false,
                        contextDetailError = e.message ?: localize(R.string.i18n_msg_context_detail_unavailable),
                    ) else s
                }
            }
        }
    }

    fun clearContextDetail() {
        _section.update {
            it.copy(
                contextDetail = null, contextDetailSessionId = null, contextDetailLoading = false,
                contextDetailError = null, contextDetailStale = false,
            )
        }
    }

    // ---------- workspace management (ticket 14) ----------
    // Rename / remove-registration / move-to-top against the host registry.
    // Every write is single-attempt (never blindly retried): the gateway
    // wrapper verifies the host echo, then state is refreshed read-back and
    // the client-local workbench order is re-synced from the host order
    // (host order is canonical after a refresh).

    /** Loads host workspace rows (titles + accounted sessions) and mirrors ids/paths into [SessionsSection.workspaces]. */
    fun loadWorkspaceMgmt() {
        val c = clientProvider() ?: return
        _section.update { it.copy(workspaceMgmtLoading = true, workspaceMgmtError = null) }
        scope.launch {
            try {
                refreshWorkspaceMgmtNow(c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _section.update {
                    it.copy(workspaceMgmtLoading = false, workspaceMgmtError = e.message ?: localize(R.string.i18n_msg_workspace_list_unavailable))
                }
            }
        }
    }

    /** Fetches host rows, installs them, mirrors the plain workspace list, and re-syncs local order from host order. */
    private suspend fun refreshWorkspaceMgmtNow(c: GatewayApi): List<com.dshandroid.app.data.WorkspaceMgmtInfo> {
        val rows = withContext(Dispatchers.IO) { c.workspaceMgmtList() }
        _section.update {
            it.copy(
                workspaceMgmt = rows,
                workspaces = rows.map { ws -> com.dshandroid.app.data.Workspace(ws.workspaceId, ws.path) },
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

    fun clearWorkspaceMgmtFeedback() = _section.update { it.copy(workspaceMgmtFeedback = null, workspaceMgmtError = null) }

    /** Validates locally first (web parity); invalid titles never reach the RPC. */
    fun renameWorkspaceMgmt(workspaceId: String, rawTitle: String) {
        val c = clientProvider() ?: return
        if (_section.value.workspaceMgmtBusyId != null) return
        val validation = com.dshandroid.app.data.validateWorkspaceTitle(
            rawTitle, _section.value.workspaceMgmt, workspaceId,
        )
        if (!validation.ok) {
            _section.update { it.copy(workspaceMgmtError = validation.message, workspaceMgmtFeedback = null) }
            return
        }
        _section.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { c.renameWorkspace(workspaceId, validation.title) }
                val rows = refreshWorkspaceMgmtNow(c)
                val confirmed = rows.firstOrNull { it.workspaceId == workspaceId }?.title == validation.title
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (confirmed) localize(R.string.i18n_msg_ws_name_updated) else null,
                        workspaceMgmtError = if (confirmed) null
                        else localize(R.string.i18n_msg_ws_name_not_confirmed),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = localize(R.string.i18n_msg_not_retried_suffix, e.message ?: localize(R.string.i18n_msg_rename_failed)),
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
        val c = clientProvider() ?: return
        if (_section.value.workspaceMgmtBusyId != null) return
        if (!confirmed) {
            _section.update {
                it.copy(workspaceMgmtError = localize(R.string.i18n_msg_removal_cancelled), workspaceMgmtFeedback = null)
            }
            return
        }
        val name = _section.value.workspaceMgmt.firstOrNull { it.workspaceId == workspaceId }?.name ?: localize(R.string.i18n_workspace)
        _section.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { c.deleteWorkspace(workspaceId) }
                val rows = refreshWorkspaceMgmtNow(c)
                val gone = rows.none { it.workspaceId == workspaceId }
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (gone) {
                            localize(R.string.i18n_msg_ws_removed, name)
                        } else null,
                        workspaceMgmtError = if (gone) null
                        else localize(R.string.i18n_msg_ws_remove_not_confirmed),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = localize(R.string.i18n_msg_not_retried_suffix, e.message ?: localize(R.string.i18n_msg_remove_failed)),
                    )
                }
            }
        }
    }

    /** Moves a workspace to the top of the host registry order; local order re-syncs from the returned order. */
    fun moveWorkspaceToTop(workspaceId: String) {
        val c = clientProvider() ?: return
        if (_section.value.workspaceMgmtBusyId != null) return
        val order = _section.value.workspaceMgmt.map { it.workspaceId }
            .ifEmpty { _section.value.workspaces.map { it.workspaceId } }
        val anchor = com.dshandroid.app.data.firstOtherId(order, workspaceId)
        if (anchor == null) {
            _section.update { it.copy(workspaceMgmtFeedback = localize(R.string.i18n_msg_already_at_top), workspaceMgmtError = null) }
            return
        }
        _section.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        scope.launch {
            try {
                val hostOrder = withContext(Dispatchers.IO) { c.workspaceInsertBefore(workspaceId, anchor) }
                if (hostOrder.isNotEmpty()) {
                    setWorkbenchOrder(_section.value.workbenchOrder.copy(workspaceIds = hostOrder))
                }
                val rows = refreshWorkspaceMgmtNow(c)
                val atTop = rows.firstOrNull()?.workspaceId == workspaceId
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (atTop) localize(R.string.i18n_msg_ws_moved_top) else null,
                        workspaceMgmtError = if (atTop) null
                        else localize(R.string.i18n_msg_ws_move_top_not_confirmed),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = localize(R.string.i18n_msg_not_retried_suffix, e.message ?: localize(R.string.i18n_msg_reorder_failed)),
                    )
                }
            }
        }
    }

    /** Moves a session to the top of its workspace's host manual order. */
    fun moveSessionToTop(workspaceId: String, sessionId: String) {
        val c = clientProvider() ?: return
        if (_section.value.workspaceMgmtBusyId != null) return
        val row = _section.value.workspaceMgmt.firstOrNull { it.workspaceId == workspaceId }
        val anchor = com.dshandroid.app.data.firstOtherId(row?.sessionIds.orEmpty(), sessionId)
        if (anchor == null) {
            _section.update { it.copy(workspaceMgmtFeedback = localize(R.string.i18n_msg_already_at_top), workspaceMgmtError = null) }
            return
        }
        _section.update { it.copy(workspaceMgmtBusyId = sessionId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    c.workspaceInsertSessionBefore(workspaceId, sessionId, anchor)
                }
                setWorkbenchOrder(
                    _section.value.workbenchOrder.copy(
                        sessionIds = _section.value.workbenchOrder.sessionIds + (workspaceId to updated.sessionIds),
                    ),
                )
                val rows = refreshWorkspaceMgmtNow(c)
                val atTop = rows.firstOrNull { it.workspaceId == workspaceId }?.sessionIds?.firstOrNull() == sessionId
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (atTop) localize(R.string.i18n_msg_conv_moved_top) else null,
                        workspaceMgmtError = if (atTop) null
                        else localize(R.string.i18n_msg_conv_move_not_confirmed),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = localize(R.string.i18n_msg_not_retried_suffix, e.message ?: localize(R.string.i18n_msg_reorder_failed)),
                    )
                }
            }
        }
    }

    /** Moves a workspace one position up/down in host order via insertBefore anchors. */
    fun moveWorkspaceStep(workspaceId: String, moveUp: Boolean) {
        val c = clientProvider() ?: return
        if (_section.value.workspaceMgmtBusyId != null) return
        val order = _section.value.workspaceMgmt.map { it.workspaceId }
            .ifEmpty { _section.value.workspaces.map { it.workspaceId } }
        val anchor = com.dshandroid.app.data.reorderAnchor(order, workspaceId, moveUp)
        if (anchor == null) {
            _section.update {
                it.copy(
                    workspaceMgmtFeedback = if (moveUp) localize(R.string.i18n_msg_already_at_top) else localize(R.string.i18n_msg_already_at_bottom),
                    workspaceMgmtError = null,
                )
            }
            return
        }
        _section.update { it.copy(workspaceMgmtBusyId = workspaceId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        scope.launch {
            try {
                val hostOrder = withContext(Dispatchers.IO) { c.workspaceInsertBefore(workspaceId, anchor.beforeId) }
                if (hostOrder.isNotEmpty()) {
                    setWorkbenchOrder(_section.value.workbenchOrder.copy(workspaceIds = hostOrder))
                }
                val rows = refreshWorkspaceMgmtNow(c)
                val newIndex = rows.indexOfFirst { it.workspaceId == workspaceId }
                val oldIndex = order.indexOf(workspaceId)
                val moved = newIndex == if (moveUp) oldIndex - 1 else oldIndex + 1
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (moved) localize(R.string.i18n_msg_ws_order_updated) else null,
                        workspaceMgmtError = if (moved) null
                        else localize(R.string.i18n_msg_ws_move_not_confirmed),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = localize(R.string.i18n_msg_not_retried_suffix, e.message ?: localize(R.string.i18n_msg_reorder_failed)),
                    )
                }
            }
        }
    }

    /** Moves a session one position up/down within its workspace's host manual order. */
    fun moveSessionStep(workspaceId: String, sessionId: String, moveUp: Boolean) {
        val c = clientProvider() ?: return
        if (_section.value.workspaceMgmtBusyId != null) return
        val row = _section.value.workspaceMgmt.firstOrNull { it.workspaceId == workspaceId }
        val order = row?.sessionIds.orEmpty()
        val anchor = com.dshandroid.app.data.reorderAnchor(order, sessionId, moveUp)
        if (anchor == null) {
            _section.update {
                it.copy(
                    workspaceMgmtFeedback = if (moveUp) localize(R.string.i18n_msg_already_at_top) else localize(R.string.i18n_msg_already_at_bottom),
                    workspaceMgmtError = null,
                )
            }
            return
        }
        _section.update { it.copy(workspaceMgmtBusyId = sessionId, workspaceMgmtError = null, workspaceMgmtFeedback = null) }
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    c.workspaceInsertSessionBefore(workspaceId, sessionId, anchor.beforeId)
                }
                setWorkbenchOrder(
                    _section.value.workbenchOrder.copy(
                        sessionIds = _section.value.workbenchOrder.sessionIds + (workspaceId to updated.sessionIds),
                    ),
                )
                val rows = refreshWorkspaceMgmtNow(c)
                val newOrder = rows.firstOrNull { it.workspaceId == workspaceId }?.sessionIds.orEmpty()
                val newIndex = newOrder.indexOf(sessionId)
                val oldIndex = order.indexOf(sessionId)
                val moved = newIndex == if (moveUp) oldIndex - 1 else oldIndex + 1
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtFeedback = if (moved) localize(R.string.i18n_msg_conv_order_updated) else null,
                        workspaceMgmtError = if (moved) null
                        else localize(R.string.i18n_msg_conv_move_not_confirmed),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { refreshWorkspaceMgmtNow(c) }
                _section.update {
                    it.copy(
                        workspaceMgmtBusyId = null,
                        workspaceMgmtError = localize(R.string.i18n_msg_not_retried_suffix, e.message ?: localize(R.string.i18n_msg_reorder_failed)),
                    )
                }
            }
        }
    }

}
