package com.dshandroid.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.InputStream

/**
 * The gateway-client seam: everything the UI layer needs from one
 * dsh-remote gateway instance. [GatewayClient] is the only production
 * implementation; tests substitute fakes implementing this interface.
 *
 * Contract highlights (wire-compatible with the reference web client):
 * - RPC failures throw [GatewayException] (carries RPC code / HTTP status).
 * - [prompt] is single-attempt: never auto-retried by the client, and
 *   callers must not retry it either (a timeout may mean delivered).
 * - [realtimeEvents] never completes normally; collect until cancelled.
 */
interface GatewayApi {
  /** GET {base}/health?probe=fresh; validates the gateway identity. */
  suspend fun health(): HealthInfo

  /** Auth probe via events.poll check; false (never throws) on any failure. */
  suspend fun authProbe(): Boolean

  suspend fun listSessions(): List<SessionSummary>

  suspend fun listWorkspaces(): List<Workspace>

  /**
   * GET /fs/list for [path] (null = first root). Throws [GatewayException]
   * carrying the server error + HTTP status on failure — never partial data.
   */
  suspend fun fsList(path: String? = null): FsListResult

  suspend fun history(sessionId: String, maxMessages: Int = 60, beforeSeq: Long? = null): HistoryPage

  /** Sends a prompt. Single attempt only — never auto-retried. */
  suspend fun prompt(sessionId: String, content: List<ContentBlock>, mode: String = "queue")

  /** Slash-command diversion to /remote/api/command; throws when rejected/not executed. */
  suspend fun sendCommand(sessionId: String, text: String): CommandSubmitResult

  /** GET /remote/api/command-status for the session's latest async command operation. */
  suspend fun commandStatus(sessionId: String): CommandOperation?

  /** Creates a session by workspaceId (preferred) or raw cwd. Returns the new sessionId. */
  suspend fun createSession(workspaceId: String? = null, cwd: String? = null, agentPreset: String? = null): String

  suspend fun cancelSession(sessionId: String)

  suspend fun renameSession(sessionId: String, title: String)

  /** Raw passthrough of the session.models value; the UI parses providers/models/efforts. */
  suspend fun listModels(sessionId: String): JsonObject

  /** Selection is passed through verbatim (provider/model/reasoningEffort/...); sessionId wins. */
  suspend fun selectModel(sessionId: String, selection: JsonObject)

  /** Generic RPC passthrough returning the raw `value` element. */
  suspend fun callRpc(method: String, payload: JsonObject): JsonElement

  /** Answers an approval frame by its frame rpcId. Returns the server's accepted flag. */
  suspend fun respondApproval(rpcId: String, sessionId: String, approvalId: String, allowed: Boolean): Boolean

  /** Answers a question frame by its frame rpcId. Returns the server's accepted flag. */
  suspend fun respondQuestion(rpcId: String, sessionId: String, answers: List<QuestionAnswer>): Boolean

  /** Chunked chat-file upload; returns the receiptId for use as ContentBlock.File. */
  suspend fun uploadChatFile(sessionId: String, fileName: String, sizeBytes: Long, open: () -> InputStream): String

  /** Inline base64 for a stored attachment, or null on any failure. */
  suspend fun attachmentBase64(sessionId: String, ref: AttachmentRef): String?

  /** Merged mux+host realtime stream with reconnect and poll fallback. */
  fun realtimeEvents(): Flow<RealtimeFrame>

  // -- Batch 2 catalog/session wrappers (all via the generic RPC plumbing) ------

  /** skills.list for a session (slash-suggestion catalog). */
  suspend fun listSkills(sessionId: String): List<SkillInfo>

  /** subagent.list for a parent session (read-mostly team view). */
  suspend fun listSubagents(parentSessionId: String): List<SubagentInfo>

  /** subagent.interrupt with mode="continuable". */
  suspend fun interruptSubagent(parentSessionId: String, childSessionId: String)

  /** workspace.create by absolute path; returns the created workspace. */
  suspend fun createWorkspace(path: String): Workspace

  /** session.fork, optionally at a transcript seq; returns the new session id. */
  suspend fun forkSession(sessionId: String, atSeq: Long? = null): String

  /** session.continue with a host ending payload (opaque, passed through). */
  suspend fun continueSession(sessionId: String, ending: JsonObject)

  /** workspace.archiveSession. */
  suspend fun archiveSession(sessionId: String)

  /**
   * goal.<action> for action in pause|resume|complete|clear|edit.
   * Payload {sessionId, ref:{id,revision}} (+objective for edit).
   * Unknown actions throw [IllegalArgumentException] before any RPC.
   */
  suspend fun goalAction(
    sessionId: String,
    action: String,
    refId: String?,
    refRevision: Long?,
    objective: String? = null,
  )

  // -- Batch 3b: workspace meta, turn changes, file inbox ----------------------

  /** workspace.list meta: pinned + archived session id sets. */
  suspend fun workspaceMeta(): WorkspaceMeta

  /** workspace.pinSession; returns the resulting pinned set (fallback: just-pinned id). */
  suspend fun pinSession(sessionId: String): Set<String>

  /** workspace.unpinSession; returns the resulting pinned set. */
  suspend fun unpinSession(sessionId: String): Set<String>

  /** workspace.unarchiveSession. */
  suspend fun unarchiveSession(sessionId: String)

  /** GET /api/changes.summary for one recorded turn (by seq). */
  suspend fun changesSummary(sessionId: String, seq: Long): TurnChanges

  /** GET /api/changes.diff for one changed file; raw diff text. */
  suspend fun changesDiff(sessionId: String, seq: Long, index: Int): String

  /**
   * Registers this device with the host file inbox and returns the raw device
   * object. Falls back to the legacy register action on HTTP 400.
   */
  suspend fun inboxRegister(key: String, name: String): JsonObject

  /** GET /api/file-inbox transfer list for [key]. */
  suspend fun inboxList(key: String): List<InboxTransfer>

  /** Accepts a transfer; returns ticket + file facts for the download step. */
  suspend fun inboxAccept(key: String, id: String): InboxAccept

  /** Rejects a pending transfer. */
  suspend fun inboxReject(key: String, id: String)

  /** Sends a receipt for a transfer phase (e.g. downloaded/failed). */
  suspend fun inboxAck(key: String, id: String, phase: String)

  /** Downloads an accepted inbox file by ticket (raw bytes, 64MiB cap). */
  suspend fun inboxDownload(id: String, ticket: String): ByteArray

  // -- Batch 3c: operations receipts ------------------------------------------

  /** True when the gateway health capabilities advertise operations receipts. */
  suspend fun operationsSupported(): Boolean

  /** Durable-write executor scoped to this client's base URL. */
  fun operationsExecutor(journal: com.dshandroid.app.data.cache.OperationsJournal): OperationsExecutor

  // -- Batch 4: peak-cost schedule ---------------------------------------------

  /**
   * Latest peak schedule from the host cost-meter, or null when unavailable
   * (non-200, invalid body, or transport failure) — caller falls back to the
   * stored schedule. Never throws (except cancellation).
   */
  suspend fun peakSchedule(): PeakSchedule?

  // -- Batch 5a: connection probe ----------------------------------------------

  /**
   * Reachability + auth probe with health latency. Never throws (except
   * cancellation): unreachable → reachable=false, authOk=false, latencyMs=-1.
   */
  suspend fun probe(): ProbeResult

  // -- Batch 7b: session search + skills center --------------------------------

  /**
   * Host full-text session search. Blank query returns empty without an RPC.
   * Host failures (e.g. search disabled) propagate as [GatewayException].
   */
  suspend fun searchSessions(query: String): List<SessionHit>

  /** Skills catalog list from the remote skills API. */
  suspend fun skillsCenterList(): List<SkillCenterItem>

  /** One skill's detail + body text (possibly truncated by the host). */
  suspend fun skillsCenterRead(id: String): SkillDetail

  // -- Batch 7c: host schedule + stats ------------------------------------------

  /** schedule.list page (host automations). */
  suspend fun scheduleList(limit: Int = 50, offset: Int = 0): SchedulePage

  /** GET /stats/summary?days=N — per-day token/cost totals (empty on malformed body). */
  suspend fun hostStatsSummary(days: Int = 7): List<HostDayStat>

  // -- Batch 7d: schedule writes --------------------------------------------------

  /** schedule.view by id (full task incl. target/timing detail). */
  suspend fun scheduleView(id: String): ScheduleTask

  /** schedule.create with a full patch; result must carry an id. */
  suspend fun scheduleCreate(patch: JsonObject): ScheduleTask

  /** schedule.edit action=update with optimistic-concurrency expectedUpdatedAt. */
  suspend fun scheduleEdit(id: String, expectedUpdatedAt: Long?, patch: JsonObject): ScheduleTask

  /** schedule.edit action=delete; requires result.deleted==true. */
  suspend fun scheduleDelete(id: String, expectedUpdatedAt: Long?)

  /** schedule.run now; result must carry an id. */
  suspend fun scheduleRun(id: String)

  // -- Batch 7e: announcements ------------------------------------------------------

  /**
   * GET /announcements.json. HTTP errors throw [GatewayException];
   * oversized (>512KiB) or malformed bodies yield an empty list.
   */
  suspend fun fetchAnnouncements(localVersion: String): List<Announcement>

  /**
   * Submits a poll vote to /feedback. Validates against the fetched poll when
   * available (light encode otherwise); "Answers too long" when the encoded
   * message exceeds 2000 chars. True on HTTP 2xx, throws otherwise.
   */
  suspend fun submitAnnouncementVote(
    announcementId: String,
    pollId: String,
    pollLegacy: Boolean,
    answers: List<AnnAnswer>,
    appVersion: String,
  ): Boolean

  // -- Batch 7f: schedule history / delivery / presets / plugins -----------------

  /** schedule.history page for one task (records newest-first per host order). */
  suspend fun scheduleHistory(id: String, limit: Int = 10, before: String? = null): ScheduleHistoryPage

  /** session.deliveryStatus for one delivered message; null status when unknown. */
  suspend fun deliveryStatus(sessionId: String, messageId: String): String?

  /** agentPresets.list catalog for session creation. */
  suspend fun agentPresetsList(): List<AgentPreset>

  /** Installed plugins state from the remote plugins API. */
  suspend fun pluginsState(): List<PluginInfo>

  // -- Batch 7h: admin-lite READ endpoints (no write actions, deliberate boundary) --

  /** GET /admin/api/relay (fallback /remote/admin/api/relay); null on any failure. */
  suspend fun relayAdminStatus(): JsonObject?

  /** GET /admin/api/dsh (fallback /remote/admin/api/dsh); null on any failure. */
  suspend fun dshAdminInfo(): JsonObject?

  // -- Ticket #9: gateway crash logs (diagnostics) ------------------------------

  /**
   * GET /crash-logs on the gateway origin (Bearer auth, like every other
   * read). HTTP errors throw [GatewayException]; a 200 body parses
   * defensively (missing fields default, malformed rows skipped).
   */
  suspend fun crashLogs(): CrashLogs

  // -- Backlog B3-B25 slice ----------------------------------------------------

  /**
   * B3: GET /api/session.export?sessionId=&includeDescendants=true (zip bytes).
   * Long-running on the gateway (130s upstream timeout), single attempt with
   * a 140s client timeout and a 64MiB cap. Throws [GatewayException].
   */
  suspend fun exportSession(sessionId: String): ByteArray

  /** B4: permissionPresets.catalog RPC (host-provided preset catalog). */
  suspend fun permissionPresetsCatalog(): PermissionCatalog

  /** B8: session.queueState RPC snapshot ({items, seq, running}). */
  suspend fun queueState(sessionId: String): QueueSnapshot

  /**
   * B8: session.updateQueue write. [action] is {kind} / {kind:"edit",content};
   * [expectedContent] is required by the host for edits (optimistic guard).
   * Returns the host's accepted flag; single attempt, never retried here.
   */
  suspend fun updateQueue(
    sessionId: String,
    itemId: String,
    action: JsonObject,
    expectedContent: JsonElement? = null,
  ): Boolean

  /**
   * B9: POST /feedback with a general feedback body ([buildFeedbackBody]).
   * True on HTTP 2xx {ok:true}; throws [GatewayException] otherwise.
   */
  suspend fun submitFeedback(body: JsonObject): Boolean

  /**
   * B10: GET /remote/api/doctor/target (doctor session target). Throws
   * [GatewayException] on HTTP/ok failures; null when the shape is unusable.
   */
  suspend fun doctorTarget(): DoctorTarget?

  /** B12: GET /remote/api/task-board?workspaceId= (read-only board). */
  suspend fun taskBoard(workspaceId: String): TaskBoard

  /** B12: GET /remote/api/teams?workspaceId=&archived= (read-only board). */
  suspend fun teamsBoard(workspaceId: String, archived: Boolean = false): TeamsBoard

  /**
   * B13: POST /remote/api/approval-summary {sessionId, approvalId, callId?,
   * consent:true}. Costs tokens host-side; callers must gate on explicit user
   * consent and never auto-retry. Returns the summary text (<=240 chars).
   */
  suspend fun approvalSummary(sessionId: String, approvalId: String, callId: String?): String?

  /** B16: POST /fs/mkdir?path=<parent>&name=<dir>; returns the created path. */
  suspend fun fsMkdir(parentPath: String, name: String): String

  /** B16: GET /fs/preview?path= text preview (gateway-capped). */
  suspend fun fsPreview(path: String): FsPreview

  /** B16/B21: GET /fs/file?path= raw bytes (64MiB cap). */
  suspend fun fsFile(path: String): ByteArray

  /** B17: GET /workbench binding {bound, path, title}. */
  suspend fun workbench(): WorkbenchBinding

  /** B17: POST /workbench/bind {path}; the gateway validates the directory. */
  suspend fun workbenchBind(path: String): WorkbenchBinding

  /** B17: POST /workbench/unbind. */
  suspend fun workbenchUnbind(): WorkbenchBinding

  /** B20: GET /remote/api/insights/cost?sessionId= per-session cost insights. */
  suspend fun sessionCostInsights(sessionId: String): SessionCostInsights

  /**
   * B21: GET /remote/api/session-file?sessionId=&attachmentId= raw bytes for a
   * session attachment (64MiB cap; a leading "sha256:" is stripped).
   */
  suspend fun sessionFile(sessionId: String, attachmentId: String): ByteArray

  /**
   * B23: POST /remote/api/plugins/preflight plan (read-only plan; the
   * mutating /operations call stays desktop-side). 140s timeout because the
   * gateway grants this route the long-running budget.
   */
  suspend fun pluginsPreflight(
    action: String,
    name: String,
    version: String? = null,
    revision: String? = null,
  ): PluginPreflightPlan?

  /** B23: current plugins/state revision token (string or number), or null. */
  suspend fun pluginsRevision(): String?

  // -- spec #20 ticket 17: read-only plugin market + host/gateway diagnostics --

  /**
   * #17: GET /remote/api/plugins/market/indexes. Read-only catalog browse;
   * an unavailable result (host without the plugin routes / no indexes)
   * parses to available=false instead of throwing.
   */
  suspend fun pluginMarketIndexes(): MarketIndexes

  /**
   * #17: GET /remote/api/plugins/market with the web client's params
   * (q, offset, index, sort, category?, fetchedAt?, refresh?). [sort] is
   * the wire string (see [MarketSort.wire]); passed verbatim.
   */
  suspend fun pluginMarket(
    indexUrl: String,
    query: String = "",
    category: String? = null,
    sort: String = "index",
    offset: Int = 0,
    fetchedAt: Long? = null,
    forceRefresh: Boolean = false,
  ): MarketPage

  /** #17: GET /remote/api/plugins/details?name=&version=; null when no item. */
  suspend fun pluginDetails(name: String, version: String? = null): PluginDetails?

  /**
   * #17: GET /remote/api/plugins/readme?name= as plain text (never executed).
   * Unavailable variants (no-readme / readme-unavailable) parse to
   * available=false instead of throwing.
   */
  suspend fun pluginReadme(name: String): PluginReadme

  /** #17: host.describe RPC (read-only host metadata); null when unusable. */
  suspend fun hostDescribe(): HostDescribe?

  /** #17: GET /diagnostics gateway summary; null when the body is unusable. */
  suspend fun gatewayDiagnostics(): GatewayDiagnostics?
  // -- spec #20 ticket 15 ------------------------------------------------------

  /** llm.providers RPC (read-only provider catalog for the model settings sheet). */
  suspend fun llmProviders(): List<LlmProvider>

  /** settings.describe RPC (namespaces with effective values + revisions). Read-only. */
  suspend fun settingsDescribe(): SettingsDescribe

  /**
   * credentials.describe RPC for [refs]: ref -> presence only (configured
   * flag). Credential values are never requested or returned here; empty or
   * blank ref lists return an empty map without an RPC.
   */
  suspend fun credentialsDescribe(refs: List<String>): Map<String, Boolean>

  // -- spec #20 ticket 18 -----------------------------------------------------

  /**
   * GET /handoff cross-device continue pointer, or null when none is stored
   * (the gateway already returns null for pointers older than 7 days).
   * Best-effort by design: callers must swallow failures silently.
   */
  suspend fun handoff(): HandoffPointer?

  /**
   * PUT /handoff {sessionId,title,device,clientId} — write the continue
   * pointer when *leaving* a session (reference semantics, not on open).
   * Best-effort by design: callers must swallow failures silently.
   */
  suspend fun putHandoff(sessionId: String, title: String, device: String, clientId: String)

  /**
   * POST /api/dsh-context/detail {sessionId} -> {rev, head, events}, or null
   * when the host shape is unusable. HTTP failures throw [GatewayException].
   */
  suspend fun contextDetail(sessionId: String): ContextDetail?

  // -- spec #20 ticket 13 -------------------------------------------------------

  /**
   * Host file-reference index for composer `@` (RPC `fileReferences.list`
   * {sessionId, query}). Throws [GatewayException] on host failure, including
   * an RPC success whose body shape is unusable (not a JSON array); a genuine
   * empty JSON array returns an empty list. Callers fall back to the /fs/list
   * listing for this source only on failure.
   */
  suspend fun fileReferences(sessionId: String, query: String): List<AtFileReference>

  /**
   * Session mention candidates for composer `@` (RPC
   * `sessionReferenceResolver.candidates` {sessionId, query}). Throws
   * [GatewayException] on host failure; callers simply drop session rows.
   */
  suspend fun sessionCandidates(sessionId: String, query: String): List<AtSessionCandidate>

  // -- spec #20 ticket 16 -------------------------------------------------------

  /**
   * settings.mutate {ns, ops, expectedRevision} (provider settings edit,
   * ticket #16). [ops] are changed-fields-only diffs built by
   * [buildProviderSettingsOps]; [expectedRevision] is the namespace revision
   * from settings.describe — a host conflict throws [GatewayException] and
   * is never retried/blind-overwritten by this client. Returns the raw
   * updated-namespace value. Client-authorized RPC like the web editor;
   * NO gateway admin API is involved.
   */
  suspend fun settingsMutate(
    ns: String,
    ops: List<SettingsMutateOp>,
    expectedRevision: Long?,
  ): JsonElement

  /**
   * credentials.set {ref, value} (ticket #16). The value is sent once over
   * this call and is never logged or persisted app-side by this client.
   * Blank ref/value throw [IllegalArgumentException] before any RPC.
   */
  suspend fun credentialsSet(ref: String, value: String)

  /** credentials.unset {ref} (ticket #16). Blank ref throws before any RPC. */
  suspend fun credentialsUnset(ref: String)

  /**
   * llm.discoverModels {settingsNs, provider?, baseURL?, api?}
   * (ticket #16): candidate models offered by the provider endpoint. The
   * unsaved key draft is deliberately never forwarded — discovery runs with
   * the host's stored credentials. Blank [settingsNs] throws
   * [IllegalArgumentException] before any RPC; host failures (e.g. no
   * discovery registered) throw [GatewayException] and surface as-is.
   */
  suspend fun discoverModels(
    settingsNs: String,
    provider: String? = null,
    baseURL: String? = null,
    api: String? = null,
  ): List<DiscoveredModel>
  // -- spec #20 ticket 14: workspace management ---------------------------------
  // Live-verified shapes (gateway 8788, scratch workspaces): rename returns
  // {workspace}, delete returns {deleted:true}, insertBefore returns the
  // complete {workspaceIds} order, insertSessionBefore returns {workspace}.
  // Omitted anchors append at the end. Writes are single-attempt, never
  // auto-retried; callers confirm-then-refresh with read-back verification.

  /** workspace.list rows with titles + accounted sessionIds, in host order. */
  suspend fun workspaceMgmtList(): List<WorkspaceMgmtInfo>

  /**
   * workspace.rename; the returned row must match [workspaceId] and the
   * trimmed [title] or this throws [GatewayException] (not-verified).
   */
  suspend fun renameWorkspace(workspaceId: String, title: String): WorkspaceMgmtInfo

  /**
   * workspace.delete — registration only (directory, files and conversation
   * history stay). Throws [GatewayException] unless the host confirms
   * {deleted:true}.
   */
  suspend fun deleteWorkspace(workspaceId: String)

  /**
   * workspace.insertBefore; null [beforeWorkspaceId] appends at the end.
   * Returns the complete resulting host order.
   */
  suspend fun workspaceInsertBefore(workspaceId: String, beforeWorkspaceId: String? = null): List<String>

  /**
   * workspace.insertSessionBefore within one workspace; null
   * [beforeSessionId] appends at the end of that workspace's manual order.
   * Returns the updated workspace row.
   */
  suspend fun workspaceInsertSessionBefore(
    workspaceId: String,
    sessionId: String,
    beforeSessionId: String? = null,
  ): WorkspaceMgmtInfo
}
