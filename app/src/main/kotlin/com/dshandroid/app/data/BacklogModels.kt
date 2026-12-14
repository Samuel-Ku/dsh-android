package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Wire models + pure helpers for the IMPLEMENTATION-BACKLOG B3–B25 slice
 * (docs/IMPLEMENTATION-BACKLOG.md). Shapes verified against the reference
 * gateway/web checkout (docs/REFERENCE-MAP.md anchors):
 *
 * - B4 permission presets: gateway `permissionPresets.catalog` RPC returns
 *   the transformed {options, defaultOptions, defaultPreset} catalog
 *   (gateway.js modernPermissionCatalog); the web client filters again and
 *   falls back to three sandbox modes, and applies a switch via the
 *   `/permission <value>` slash command (public/permission-presets.js,
 *   app.js refreshPermissionPresets).
 * - B8 prompt queue: RPC `session.queueState` -> {items, seq, running}
 *   (items {id, placement queued|steering|context, message{content}});
 *   writes via RPC `session.updateQueue` {sessionId, itemId, action,
 *   expectedContent?} expecting {accepted:true} (public/host-queue.js).
 * - B9 feedback: POST /feedback {type bug|suggestion|other, message<=20000,
 *   contact<=200, appVersion, includeDiagnostics, includeCrashLogs,
 *   clientDiagnostics?} -> {ok:true} (gateway.js serveFeedback).
 * - B10 doctor: GET /remote/api/doctor/target ->
 *   {ok, schema:1, plugin:{path,version}, workspaces:[{workspaceId,title,
 *   path}], skill:{status}} (public/doctor-entry.js, doctor.js).
 * - B12 boards: GET /remote/api/task-board?workspaceId= {ok, schema:1,
 *   available, source:"task-board", workspaceId, tasks[], timeZone,
 *   generatedAt, truncated[]} (public/task-board.js); GET
 *   /remote/api/teams?workspaceId=&archived= {ok, schema:1, available,
 *   workspaceId, teams[]} (public/teams.js).
 * - B13 approval summary: POST /remote/api/approval-summary
 *   {sessionId, approvalId, callId?, consent:true} -> {ok, summary<=240}
 *   only for auto-review-denied approvals (public/approval-summary.js).
 * - B16 fs: POST /fs/mkdir?path=&name= -> 201 {ok,name,path};
 *   GET /fs/preview?path= -> {name,path,extension,size,content}
 *   (gateway.js fsMkdir/fsPreview).
 * - B17 workbench: GET /workbench {bound,path,title};
 *   POST /workbench/bind {path} -> {bound:true,path,title};
 *   POST /workbench/unbind -> {bound:false} (gateway.js serveWorkbench).
 *   Reorder order is client-local (desktop workbenchOrderV1 in localStorage).
 * - B20 cost: GET /remote/api/insights/cost?sessionId= ->
 *   {schema:1, available, source:"dsh-cost-meter", currency:"USD",
 *   session{apiCost,cost,subagents{apiCost},subagentCount},
 *   today{apiCost,planEquivalent,totalTokens,tokens{...}}, balance{...},
 *   plans[], customBalances[], gatewayQuotas[], history[], generatedAt}
 *   (public/insights.js costOf/costHtml).
 * - B23 plugins preflight: POST /remote/api/plugins/preflight
 *   {id, action, name, version?, revision, targets?} ->
 *   {ok, plan:{key, blockers[], ruleChanges[], targets[], baselineWarning,
 *   minutes}} (public/plugin-center.js). Plan only; execution is the
 *   separate /operations write, which stays desktop-side by design.
 *
 * All parsing is defensive (unknown keys ignored, malformed rows skipped,
 * caps applied) and never throws.
 */

// ---------------------------------------------------------------------------
// B4: permission presets
// ---------------------------------------------------------------------------

data class PermissionOption(
  val value: String,
  val name: String,
  val description: String = "",
)

/** Parsed permission-presets catalog. [known] is false when the host sent no usable options. */
data class PermissionCatalog(
  val options: List<PermissionOption>,
  val defaultOptions: List<PermissionOption> = emptyList(),
  val defaultPreset: String = "",
  val known: Boolean = false,
)

/** Pre-preset-catalog fallback rows (web parity: three sandbox modes). */
val PERMISSION_PRESET_FALLBACK: List<PermissionOption> = listOf(
  PermissionOption("read-only", "read-only"),
  PermissionOption("workspace-write", "workspace-write"),
  PermissionOption("danger-full-access", "danger-full-access"),
)

/** Presets that run without a sandbox need an explicit risk acknowledgement. */
fun isGatedPermissionPreset(value: String): Boolean = value == "auto" || value == "danger-full-access"

private val PERMISSION_VALUE = Regex("^[a-z][a-z0-9-]{0,63}$")

private fun permissionRows(list: List<JsonElement>?, limit: Int): List<PermissionOption> {
  if (list == null) return emptyList()
  val seen = HashSet<String>()
  val out = mutableListOf<PermissionOption>()
  for (el in list) {
    if (out.size >= limit) break
    val o = el as? JsonObject ?: continue
    val value = o.str("value")?.trim().orEmpty()
    // `custom` is derived host state: display-only, never a switch target.
    if (!PERMISSION_VALUE.matches(value) || value == "custom" || !seen.add(value)) continue
    out += PermissionOption(
      value = value,
      name = o.str("name")?.trim()?.takeIf { it.isNotEmpty() }?.take(80) ?: value,
      description = o.str("description")?.trim()?.take(400).orEmpty(),
    )
  }
  return out
}

/** Parses the (already gateway-transformed) permissionPresets.catalog value. */
fun parsePermissionCatalog(el: JsonElement?): PermissionCatalog {
  val o = el as? JsonObject ?: return PermissionCatalog(emptyList())
  val options = permissionRows(o.arr("options"), limit = 20)
  return PermissionCatalog(
    options = options,
    defaultOptions = permissionRows(o.arr("defaultOptions"), limit = 20),
    defaultPreset = o.str("defaultPreset")?.take(64).orEmpty(),
    known = options.isNotEmpty(),
  )
}

/** Rows to offer: the host catalog, or the sandbox-mode fallback when unknown. */
fun permissionPresetRows(catalog: PermissionCatalog): List<PermissionOption> =
  if (catalog.known) catalog.options else PERMISSION_PRESET_FALLBACK

/** Current preset from projections.values.permissions.currentValue (web parity). */
fun JsonObject?.currentPermissionPreset(): String? =
  this?.obj("permissions")?.str("currentValue")?.takeIf { it.isNotBlank() }

// ---------------------------------------------------------------------------
// B8: prompt queue
// ---------------------------------------------------------------------------

data class QueueItem(
  val id: String,
  val placement: String,
  val text: String,
  /** Raw content blocks (message.content ?? content) for edit expectedContent. */
  val content: JsonArray?,
)

data class QueueSnapshot(
  val items: List<QueueItem> = emptyList(),
  val seq: Long? = null,
  val running: Boolean = false,
)

private fun queueContentOf(item: JsonObject): JsonArray? {
  val fromMessage = (item.obj("message")?.get("content") as? JsonArray)
  return fromMessage ?: (item.get("content") as? JsonArray)
}

private fun queueTextOf(content: JsonArray?): String =
  content.orEmpty()
    .filterIsInstance<JsonObject>()
    .filter { it.str("type") == "text" }
    .mapNotNull { it.str("text") }
    .joinToString("\n")

/** Parses a session.queueState value ({items|queue, seq|cursor, running}). */
fun parseQueueSnapshot(el: JsonElement?): QueueSnapshot {
  val o = el as? JsonObject ?: return QueueSnapshot()
  val raw = o.arr("items") ?: o.arr("queue") ?: emptyList()
  val items = raw.mapNotNull { elItem ->
    val item = elItem as? JsonObject ?: return@mapNotNull null
    val id = item.str("id") ?: item.str("itemId") ?: item.strLenient("id") ?: return@mapNotNull null
    if (id.isBlank()) return@mapNotNull null
    val content = queueContentOf(item)
    QueueItem(
      id = id,
      placement = item.str("placement")?.takeIf { it.isNotBlank() } ?: "queued",
      text = queueTextOf(content),
      content = content,
    )
  }
  return QueueSnapshot(
    items = items.take(100),
    seq = o.lng("seq") ?: o.lng("cursor") ?: o.lng("asOfSeq"),
    running = o.bool("running") ?: false,
  )
}

/** Web parity: an item is editable only when every pending block is text. */
fun queueItemEditable(item: QueueItem): Boolean {
  val content = item.content ?: return false
  return content.isNotEmpty() && content.filterIsInstance<JsonObject>().size == content.size &&
    content.filterIsInstance<JsonObject>().all { it.str("type") == "text" && it.str("text") != null }
}

/** Actionable (mutable) placements, mirroring host-queue.js. */
fun queueItemActionable(item: QueueItem): Boolean = item.placement == "queued" || item.placement == "steering"

/** Builds a session.updateQueue action object ({kind} or {kind:"edit", content:[...]}). */
fun queueActionObject(kind: String, newText: String? = null): JsonObject = buildJsonObject {
  put("kind", kind)
  if (kind == "edit") {
    put("content", buildJsonArray {
      add(buildJsonObject { put("type", "text"); put("text", newText.orEmpty()) })
    })
  }
}

/** updateQueue success is an explicit {accepted:true} value (host-queue.js). */
fun parseQueueUpdateAccepted(el: JsonElement?): Boolean =
  (el as? JsonObject)?.bool("accepted") == true

// ---------------------------------------------------------------------------
// B13 / B25: approval summary + host outcome vocabulary
// ---------------------------------------------------------------------------

/** Host approval outcomes the gateway accepts today (web parity). */
val HOST_APPROVAL_OUTCOMES: Set<String> = setOf("allowed-once", "rejected", "cancelled", "unavailable")

/**
 * B25 guard: "always allow this session" has no host outcome yet, so the
 * client refuses to put an unknown outcome on the wire. A null
 * [requestedOutcome] maps the boolean decision to the supported vocabulary.
 */
fun approvalOutcomeWire(allowed: Boolean, requestedOutcome: String? = null): String {
  if (requestedOutcome != null) {
    require(requestedOutcome in HOST_APPROVAL_OUTCOMES) {
      "Host does not accept approval outcome '$requestedOutcome' (supported: ${HOST_APPROVAL_OUTCOMES.joinToString()})"
    }
    return requestedOutcome
  }
  return if (allowed) "allowed-once" else "rejected"
}

/** Only auto-review-denied approvals are eligible for an AI summary (web parity). */
fun isAutoReviewDenial(reason: String?): Boolean =
  reason != null && Regex("^Auto review denied tool \"[^\"]+\"(?::|$)").containsMatchIn(reason)

/** Parses {ok:true, summary:String<=240}; null on any other shape. */
fun parseApprovalSummary(el: JsonElement?): String? {
  val o = el as? JsonObject ?: return null
  if (o.bool("ok") != true) return null
  val summary = o.str("summary")?.takeIf { it.isNotBlank() && it.length <= 240 } ?: return null
  return summary
}

// ---------------------------------------------------------------------------
// B9: feedback
// ---------------------------------------------------------------------------

const val FEEDBACK_MAX_MESSAGE = 20000
const val FEEDBACK_MAX_CONTACT = 200

/**
 * Builds the POST /feedback body for a general feedback message (web
 * modal-feedback parity). Throws [IllegalArgumentException] for an unknown
 * type, blank/over-long message, or over-long contact — the sheet keeps the
 * draft when submission is rejected locally.
 */
fun buildFeedbackBody(
  type: String,
  message: String,
  contact: String,
  appVersion: String,
  includeDiagnostics: Boolean,
  includeCrashLogs: Boolean,
  clientDiagnostics: JsonObject? = null,
): JsonObject {
  require(type in setOf("bug", "suggestion", "other")) { "invalid type" }
  val trimmed = message.trim()
  require(trimmed.isNotEmpty()) { "message required" }
  require(trimmed.length <= FEEDBACK_MAX_MESSAGE) { "message too long" }
  require(contact.trim().length <= FEEDBACK_MAX_CONTACT) { "contact too long" }
  return buildJsonObject {
    put("type", type)
    put("message", trimmed)
    put("contact", contact.trim())
    put("appVersion", appVersion)
    put("includeDiagnostics", includeDiagnostics)
    put("includeCrashLogs", includeCrashLogs)
    if (clientDiagnostics != null) put("clientDiagnostics", clientDiagnostics)
  }
}

// ---------------------------------------------------------------------------
// B10: doctor target + prompt
// ---------------------------------------------------------------------------

data class DoctorWorkspace(
  val workspaceId: String,
  val title: String,
  val path: String,
)

data class DoctorTarget(
  val pluginPath: String,
  val pluginVersion: String? = null,
  val workspaces: List<DoctorWorkspace> = emptyList(),
  val skillStatus: String? = null,
)

/** Parses GET /remote/api/doctor/target; null unless schema/plugin/workspaces are usable. */
fun parseDoctorTarget(el: JsonElement?): DoctorTarget? {
  val o = el as? JsonObject ?: return null
  if (o.bool("ok") != true || o.lng("schema") != 1L) return null
  val plugin = o.obj("plugin") ?: return null
  val pluginPath = plugin.str("path")?.takeIf { it.isNotBlank() } ?: return null
  val workspaces = (o.arr("workspaces") ?: return null).mapNotNull { elWs ->
    val ws = elWs as? JsonObject ?: return@mapNotNull null
    val id = ws.str("workspaceId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    DoctorWorkspace(
      workspaceId = id,
      title = ws.str("title")?.takeIf { it.isNotBlank() } ?: ws.str("path").orEmpty(),
      path = ws.str("path").orEmpty(),
    )
  }
  return DoctorTarget(
    pluginPath = pluginPath,
    pluginVersion = plugin.str("version"),
    workspaces = workspaces,
    skillStatus = o.obj("skill")?.str("status"),
  )
}

/**
 * Diagnostic prompt sent to a fresh read-only doctor session (own condensed
 * wording of the web doctor instructions: read-only boundaries, bounded log
 * reads, no secrets, evidence classification, feedback draft at the end).
 */
fun buildDoctorPrompt(
  symptom: String,
  environmentLines: List<String>,
  targetLabel: String?,
  diagnosticsText: String?,
): String {
  val lines = mutableListOf(
    "/dsh-remote-doctor",
    "",
    "Diagnose the DSH Remote problem below. If the `/dsh-remote-doctor` skill is not loaded" +
      " in this session, follow the boundaries and steps in this message directly.",
    "",
    "## Read-only boundaries",
    "1. Read-only by default. Do not change configuration, install or upgrade, rotate" +
      " credentials, delete data, restart DSH/gateway, or stop processes without explaining" +
      " the impact and receiving explicit approval.",
    "2. Never print tokens, cookies, credentials, API keys, request headers, conversation" +
      " bodies, uploaded files, or full personal paths. Shorten paths to their meaningful tail.",
    "3. Query only loopback health endpoints such as `http://127.0.0.1:<port>/health`;" +
      " never probe a URL supplied by a third party and never upload diagnostics.",
    "4. Bound every log read to about the last 120 lines. Do not dump entire logs or package trees.",
    "5. Do not submit feedback or create an issue. Only prepare a draft for the user to review.",
    "6. If evidence is unavailable because a tool approval was denied, say so and continue" +
      " with the remaining evidence.",
    "",
    "## Collect evidence",
    "1. Identify the client surface, affected component (DSH host, dsh-remote-plugin," +
      " gateway, network, or model provider), failure timing, reproducibility, and user impact.",
    "2. Establish versions: DSH, `dsh-remote-plugin`, gateway `/health`, client build, OS/runtime.",
    "3. Discover the gateway port from `DSH_REMOTE_GATEWAY_PORT`, then" +
      " `~/.dsh-remote/gateway-port`, then `8787`; inspect the loopback `/health` response.",
    "4. Inspect only recent relevant entries from `~/.dsh-remote/plugin-gateway.log` or the" +
      " host log the user points to. Never inspect token or credential files.",
    "5. Use the supplied client diagnostic summary to identify the failing RPC phase," +
      " history/cache/render path, WebSocket close code or polling fallback, error category, and location.",
    "6. Choose symptom-specific checks only for the reported problem: auth, WebSocket/polling," +
      " history, plugin update transaction, stale client assets, file transfer, notifications," +
      " or model/session errors.",
    "7. Prefer non-destructive reproduction. Do not create sessions, prompts, files, or" +
      " public content without permission.",
    "",
    "## Reasoning discipline",
    "Classify findings as Confirmed, Likely, Needs verification, Not a defect, or Unknown." +
      " Do not turn correlation into causation. If evidence is thin, name the single smallest" +
      " next check that would distinguish the top explanations.",
    "",
    "## Required output",
    "Reply in the user's language, with sections: conclusion summary, confirmed evidence," +
      " likely causes, suggested handling, still to verify, feedback draft. For each likely" +
      " cause give confidence and supporting evidence; label any mutating recommendation as" +
      " requiring user confirmation. End with a fenced Markdown feedback draft (no secrets," +
      " no conversation content, no full paths) and tell the user to review it before submitting.",
    "",
    "## User report",
    symptom.trim().takeIf { it.isNotEmpty() }
      ?: "(No symptom yet. Ask one focused clarification question before acting.)",
    "",
    "## Environment",
    *(if (environmentLines.isEmpty()) listOf("- unknown")
    else environmentLines.map { "- $it" }).toTypedArray(),
  )
  if (!targetLabel.isNullOrBlank()) {
    lines += listOf("", "## Diagnosis target", targetLabel)
  }
  val diag = diagnosticsText?.trim()?.takeIf { it.isNotEmpty() }
  if (diag != null) {
    lines += listOf("", "## Sanitized client diagnostic snapshot", "```text", diag.take(6000), "```")
  }
  return lines.joinToString("\n").take(18000)
}

// ---------------------------------------------------------------------------
// B12: task board + teams
// ---------------------------------------------------------------------------

data class TaskBoardTask(
  val id: String,
  val title: String,
  val description: String = "",
  val status: String = "unknown",
  val archivedAt: Long? = null,
  val updatedAt: Long? = null,
  val parentId: String? = null,
  val latestResult: String? = null,
  val latestEndedAt: Long? = null,
  val latestSummary: String? = null,
  val latestSessionId: String? = null,
  val latestError: String? = null,
  val scheduleMode: String? = null,
  val scheduleEnabled: Boolean? = null,
)

data class TaskBoard(
  val available: Boolean = true,
  val workspaceId: String = "",
  val tasks: List<TaskBoardTask> = emptyList(),
  val timeZone: String? = null,
  val generatedAt: Long? = null,
  val truncated: Boolean = false,
)

/** Parses GET /remote/api/task-board (schema-gated like the web client). */
fun parseTaskBoard(el: JsonElement?): TaskBoard {
  val o = el as? JsonObject ?: return TaskBoard(available = false)
  if (o.lng("schema") != 1L) return TaskBoard(available = false)
  if (o.bool("available") == false) return TaskBoard(available = false, workspaceId = o.str("workspaceId").orEmpty())
  val tasks = (o.arr("tasks") ?: emptyList()).mapNotNull { elTask ->
    val t = elTask as? JsonObject ?: return@mapNotNull null
    val id = t.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    val run = t.arr("executions")?.lastOrNull() as? JsonObject
    val schedule = t.obj("schedule")
    TaskBoardTask(
      id = id,
      title = t.str("title")?.takeIf { it.isNotBlank() } ?: "Untitled task",
      description = t.str("description").orEmpty(),
      status = t.str("status")?.takeIf { it.isNotBlank() } ?: "unknown",
      archivedAt = t.lng("archivedAt"),
      updatedAt = t.lng("updatedAt"),
      parentId = t.str("parentId"),
      latestResult = run?.str("result"),
      latestEndedAt = run?.lng("endedAt"),
      latestSummary = run?.str("summary"),
      latestSessionId = run?.str("sessionId"),
      latestError = run?.str("error") ?: (run?.obj("verification")?.str("failedReason")),
      scheduleMode = schedule?.str("mode"),
      scheduleEnabled = schedule?.bool("enabled"),
    )
  }
  return TaskBoard(
    available = true,
    workspaceId = o.str("workspaceId").orEmpty(),
    tasks = tasks.take(200),
    timeZone = o.str("timeZone"),
    generatedAt = o.lng("generatedAt"),
    truncated = o.bool("truncated") ?: false,
  )
}

data class TeamMember(
  val name: String,
  val role: String = "",
  val activity: String? = null,
  val status: String? = null,
)

data class TeamTask(
  val id: String,
  val subject: String = "",
  val state: String = "unknown",
  val description: String = "",
)

data class Team(
  val teamId: String,
  val name: String,
  val phase: String? = null,
  val halted: Boolean = false,
  val captainSessionId: String? = null,
  val deliverable: Boolean = false,
  val deliveryOk: Boolean? = null,
  val blockers: List<String> = emptyList(),
  val warnings: List<String> = emptyList(),
  val members: List<TeamMember> = emptyList(),
  val tasks: List<TeamTask> = emptyList(),
)

data class TeamsBoard(
  val available: Boolean = true,
  val workspaceId: String = "",
  val teams: List<Team> = emptyList(),
  val truncated: Boolean = false,
  val code: String? = null,
)

/** Parses GET /remote/api/teams (schema-gated like the web client). */
fun parseTeams(el: JsonElement?): TeamsBoard {
  val o = el as? JsonObject ?: return TeamsBoard(available = false)
  if (o.lng("schema") != 1L) return TeamsBoard(available = false)
  if (o.bool("available") == false) {
    return TeamsBoard(available = false, workspaceId = o.str("workspaceId").orEmpty(), code = o.str("code"))
  }
  val teams = (o.arr("teams") ?: emptyList()).mapNotNull { elTeam ->
    val t = elTeam as? JsonObject ?: return@mapNotNull null
    val teamId = t.str("teamId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    val delivery = t.obj("delivery")
    Team(
      teamId = teamId,
      name = t.str("name")?.takeIf { it.isNotBlank() } ?: teamId,
      phase = t.str("phase"),
      halted = t.bool("halted") ?: false,
      captainSessionId = t.str("captainSessionId"),
      deliverable = t.bool("deliverable") ?: false,
      deliveryOk = delivery?.bool("ok"),
      blockers = (delivery?.arr("blockers") ?: emptyList()).mapNotNull { it.asStr() }.take(20),
      warnings = (delivery?.arr("warnings") ?: emptyList()).mapNotNull { it.asStr() }.take(20),
      members = (t.arr("members") ?: emptyList()).mapNotNull { elM ->
        val m = elM as? JsonObject ?: return@mapNotNull null
        val name = m.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        TeamMember(
          name = name,
          role = m.str("role").orEmpty(),
          activity = m.str("activity"),
          status = m.str("status"),
        )
      }.take(50),
      tasks = (t.arr("tasks") ?: emptyList()).mapNotNull { elT ->
        val task = elT as? JsonObject ?: return@mapNotNull null
        val id = task.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        TeamTask(
          id = id,
          subject = task.str("subject").orEmpty(),
          state = task.str("state") ?: task.str("status") ?: "unknown",
          description = task.str("description").orEmpty(),
        )
      }.take(100),
    )
  }
  return TeamsBoard(
    available = true,
    workspaceId = o.str("workspaceId").orEmpty(),
    teams = teams.take(40),
    truncated = o.bool("truncated") ?: false,
  )
}

// ---------------------------------------------------------------------------
// B16: fs preview
// ---------------------------------------------------------------------------

data class FsPreview(
  val name: String,
  val path: String,
  val extension: String = "",
  val size: Long? = null,
  val content: String = "",
)

/** Parses GET /fs/preview {name,path,extension,size,content}. */
fun parseFsPreview(el: JsonElement?): FsPreview? {
  val o = el as? JsonObject ?: return null
  val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return null
  return FsPreview(
    name = name,
    path = o.str("path").orEmpty(),
    extension = o.str("extension").orEmpty(),
    size = o.lng("size"),
    content = o.str("content").orEmpty(),
  )
}

// ---------------------------------------------------------------------------
// B17: workbench
// ---------------------------------------------------------------------------

data class WorkbenchBinding(
  val bound: Boolean = false,
  val path: String? = null,
  val title: String? = null,
)

/** Parses GET/POST /workbench(_/bind|/unbind) bodies. */
fun parseWorkbench(el: JsonElement?): WorkbenchBinding {
  val o = el as? JsonObject ?: return WorkbenchBinding()
  return WorkbenchBinding(
    bound = o.bool("bound") ?: false,
    path = o.str("path"),
    title = o.str("title"),
  )
}

private fun normalizeFsPath(path: String): String =
  path.trim().replace('\\', '/').trimEnd('/')

/** True when [path] lies strictly inside [rootPath] (desktop wbStrictInside parity). */
fun isStrictlyInsidePath(path: String, rootPath: String): Boolean {
  val p = normalizeFsPath(path)
  val root = normalizeFsPath(rootPath)
  if (p.isEmpty() || root.isEmpty() || p == root) return false
  return p.startsWith("$root/")
}

/** Workspaces strictly below the bound workbench root (desktop project mapping). */
fun workbenchProjects(workspaces: List<Workspace>, boundPath: String?): List<Workspace> {
  if (boundPath.isNullOrBlank()) return emptyList()
  return workspaces.filter { isStrictlyInsidePath(it.path, boundPath) }
}

/**
 * Client-local reorder (desktop orderedItems parity): ids in [orderedIds]
 * first (in that order, unknowns dropped), then the rest in source order.
 */
fun <T> orderedByIds(items: List<T>, orderedIds: List<String>, idOf: (T) -> String): List<T> {
  val byId = items.associateBy { idOf(it) }
  val result = mutableListOf<T>()
  val used = HashSet<String>()
  for (id in orderedIds) {
    val item = byId[id]
    if (item != null && used.add(id)) result += item
  }
  for (item in items) {
    if (used.add(idOf(item))) result += item
  }
  return result
}

// ---------------------------------------------------------------------------
// B20: per-session cost insights
// ---------------------------------------------------------------------------

data class CostWindow(
  val name: String,
  val percent: Double? = null,
  val unlimited: Boolean = false,
  val resetsAt: Long? = null,
  val localTokens: Long? = null,
)

data class CostPlan(
  val name: String,
  val status: String? = null,
  val windows: List<CostWindow> = emptyList(),
)

data class CostDay(
  val date: String,
  val tokens: Long? = null,
  val apiCost: Double? = null,
  val planCost: Double? = null,
)

data class SessionCostInsights(
  val available: Boolean = false,
  val sessionApiCost: Double? = null,
  val sessionEquivalentCost: Double? = null,
  val subagentApiCost: Double? = null,
  val subagentCount: Int = 0,
  val todayApiCost: Double? = null,
  val todayPlanEquivalent: Double? = null,
  val todayTotalTokens: Long? = null,
  val balanceStatus: String? = null,
  val balanceTotal: Double? = null,
  val balanceCurrency: String? = null,
  val plans: List<CostPlan> = emptyList(),
  val history: List<CostDay> = emptyList(),
  val generatedAt: Long? = null,
)

private fun JsonObject.dbl(name: String): Double? =
  ((this[name] as? JsonPrimitive)?.let { it.content.toDoubleOrNull() })

/** Parses GET /remote/api/insights/cost (schema/source-gated like insights.js costOf). */
fun parseSessionCost(el: JsonElement?): SessionCostInsights {
  val o = el as? JsonObject ?: return SessionCostInsights()
  if (o.lng("schema") != 1L || o.bool("available") != true ||
    o.str("source") != "dsh-cost-meter" || o.str("currency") != "USD"
  ) {
    return SessionCostInsights(available = false)
  }
  val session = o.obj("session")
  val today = o.obj("today")
  val balance = o.obj("balance")
  val plans = (o.arr("plans") ?: emptyList()).mapNotNull { elPlan ->
    val p = elPlan as? JsonObject ?: return@mapNotNull null
    CostPlan(
      name = p.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
      status = p.str("status"),
      windows = (p.arr("windows") ?: emptyList()).mapNotNull { elW ->
        val w = elW as? JsonObject ?: return@mapNotNull null
        CostWindow(
          name = w.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
          percent = w.dbl("percent"),
          unlimited = w.bool("unlimited") ?: false,
          resetsAt = w.lng("resetsAt"),
          localTokens = w.lng("localTokens"),
        )
      }.take(8),
    )
  }.take(20)
  val history = (o.arr("history") ?: emptyList()).mapNotNull { elDay ->
    val d = elDay as? JsonObject ?: return@mapNotNull null
    val date = d.str("date")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    CostDay(
      date = date,
      tokens = d.lng("tokens") ?: d.lng("localTokens") ?: d.lng("totalTokens"),
      apiCost = d.dbl("apiCost") ?: d.dbl("api"),
      planCost = d.dbl("planCost") ?: d.dbl("plan") ?: d.dbl("planEquivalent"),
    )
  }.takeLast(7)
  return SessionCostInsights(
    available = true,
    sessionApiCost = session?.dbl("apiCost"),
    sessionEquivalentCost = session?.dbl("cost"),
    subagentApiCost = session?.obj("subagents")?.dbl("apiCost"),
    subagentCount = session?.int("subagentCount") ?: 0,
    todayApiCost = today?.dbl("apiCost"),
    todayPlanEquivalent = today?.dbl("planEquivalent"),
    todayTotalTokens = today?.lng("totalTokens"),
    balanceStatus = balance?.str("status"),
    balanceTotal = balance?.dbl("total"),
    balanceCurrency = balance?.str("currency"),
    plans = plans,
    history = history,
    generatedAt = o.lng("generatedAt"),
  )
}

/** "$0.42" / "—" formatting for cost metrics (US decimal point, locale-independent). */
fun formatUsd(value: Double?): String =
  if (value == null) "—" else "$${"%.2f".format(java.util.Locale.US, value)}"

// ---------------------------------------------------------------------------
// B23: plugins preflight plan
// ---------------------------------------------------------------------------

data class PreflightBlocker(
  val name: String,
  val version: String? = null,
  val publishedAt: Long? = null,
  val eligibleAt: Long? = null,
)

data class PreflightTarget(
  val name: String,
  val fromVersion: String? = null,
  val version: String? = null,
)

data class PluginPreflightPlan(
  val key: String,
  val baselineWarning: String? = null,
  val minutes: Int? = null,
  val blockers: List<PreflightBlocker> = emptyList(),
  val ruleChanges: List<String> = emptyList(),
  val targets: List<PreflightTarget> = emptyList(),
)

/** Parses {ok:true, plan:{key,...}} from POST /remote/api/plugins/preflight. */
fun parsePluginPreflight(el: JsonElement?): PluginPreflightPlan? {
  val o = el as? JsonObject ?: return null
  if (o.bool("ok") != true) return null
  val plan = o.obj("plan") ?: return null
  val key = plan.str("key")?.takeIf { it.isNotBlank() } ?: return null
  return PluginPreflightPlan(
    key = key,
    baselineWarning = plan.str("baselineWarning"),
    minutes = plan.int("minutes"),
    blockers = (plan.arr("blockers") ?: emptyList()).mapNotNull { elB ->
      val b = elB as? JsonObject ?: return@mapNotNull null
      val name = b.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
      PreflightBlocker(
        name = name,
        version = b.str("version"),
        publishedAt = b.lng("publishedAt"),
        eligibleAt = b.lng("eligibleAt"),
      )
    }.take(20),
    ruleChanges = (plan.arr("ruleChanges") ?: emptyList()).mapNotNull { it.asStr() }.take(20),
    targets = (plan.arr("targets") ?: emptyList()).mapNotNull { elT ->
      val t = elT as? JsonObject ?: return@mapNotNull null
      val name = t.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
      PreflightTarget(name = name, fromVersion = t.str("fromVersion"), version = t.str("version"))
    }.take(50),
  )
}

/** Revision token from a plugins/state body (string or number primitive). */
fun pluginsRevisionOf(el: JsonElement?): String? {
  val o = el as? JsonObject ?: return null
  val prim = o["revision"] as? JsonPrimitive ?: return null
  return prim.content.takeIf { it.isNotBlank() }
}

// ---------------------------------------------------------------------------
// B3: session export filename (web parity)
// ---------------------------------------------------------------------------

fun sessionExportFileName(sessionId: String): String =
  "dsh-session-${sessionId.replace(Regex("[^A-Za-z0-9_-]"), "_")}.zip"

// ---------------------------------------------------------------------------
// B5: attention inbox reducer (pure)
// ---------------------------------------------------------------------------

enum class AttentionKind { APPROVAL, QUESTION, RUNNING }

data class AttentionEntry(
  val kind: AttentionKind,
  val sessionId: String,
  val title: String,
  val detail: String = "",
)

data class AttentionInbox(
  /** Pending approvals needing a decision, deduped by (sessionId, detail). */
  val approvals: List<AttentionEntry> = emptyList(),
  /** Pending questions needing an answer, deduped by (sessionId, detail). */
  val questions: List<AttentionEntry> = emptyList(),
  /** Currently running sessions, deduped by sessionId. */
  val running: List<AttentionEntry> = emptyList(),
) {
  val needsReplyCount: Int get() = approvals.size + questions.size
  val totalCount: Int get() = approvals.size + questions.size + running.size
}

/**
 * Builds the attention inbox from classified frames/pending state: pending
 * approvals/questions first (deduped), then running sessions for context.
 * Pure so the sessions home, overview and tests share one policy.
 */
fun buildAttentionInbox(
  approvals: List<AttentionEntry>,
  questions: List<AttentionEntry>,
  runningSessions: List<AttentionEntry>,
): AttentionInbox {
  fun dedupe(entries: List<AttentionEntry>, key: (AttentionEntry) -> String): List<AttentionEntry> {
    val seen = HashSet<String>()
    return entries.filter { entry -> entry.sessionId.isNotBlank() && seen.add(key(entry)) }
  }
  return AttentionInbox(
    approvals = dedupe(approvals) { "${it.sessionId} ${it.detail}" },
    questions = dedupe(questions) { "${it.sessionId} ${it.detail}" },
    running = dedupe(runningSessions.filter { it.kind == AttentionKind.RUNNING }) { it.sessionId },
  )
}

// ---------------------------------------------------------------------------
// B7: app update check (GitHub Releases, our own builds)
// ---------------------------------------------------------------------------

const val APP_UPDATE_REPO = "Samuel-Ku/dsh-android"

fun appUpdateApiUrl(): String = "https://api.github.com/repos/$APP_UPDATE_REPO/releases/latest"

data class AppUpdateInfo(
  val version: String,
  val releaseName: String? = null,
  val htmlUrl: String? = null,
  val apkUrl: String? = null,
  val notes: String? = null,
)

/**
 * Parses a GitHub latest-release body ({tag_name, name, html_url, body,
 * assets:[{name, browser_download_url}]}). Version is the tag with any
 * leading "v" stripped. The APK asset is the first .apk asset (preferring a
 * name containing "release").
 */
fun parseLatestRelease(el: JsonElement?): AppUpdateInfo? {
  val o = el as? JsonObject ?: return null
  val tag = o.str("tag_name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  val version = tag.removePrefix("v").trim()
  if (version.isEmpty()) return null
  val assets = (o.arr("assets") ?: emptyList()).mapNotNull { elA ->
    val a = elA as? JsonObject ?: return@mapNotNull null
    val name = a.str("name") ?: return@mapNotNull null
    val url = a.str("browser_download_url") ?: return@mapNotNull null
    name to url
  }
  val apkUrl = assets.firstOrNull { it.first.contains("release", ignoreCase = true) && it.first.endsWith(".apk") }?.second
    ?: assets.firstOrNull { it.first.endsWith(".apk") }?.second
  return AppUpdateInfo(
    version = version,
    releaseName = o.str("name"),
    htmlUrl = o.str("html_url"),
    apkUrl = apkUrl,
    notes = o.str("body"),
  )
}

private fun versionParts(version: String): Pair<List<Long>, String> {
  val clean = version.trim().removePrefix("v")
  val core = clean.substringBefore('-')
  val pre = clean.substringAfter('-', "")
  val nums = core.split('.').map { part ->
    part.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L
  }
  return nums to pre
}

/** Semver-ish comparison: numeric core first, a prerelease sorts before its release. */
fun compareVersions(a: String, b: String): Int {
  val (an, apre) = versionParts(a)
  val (bn, bpre) = versionParts(b)
  val len = maxOf(an.size, bn.size)
  for (i in 0 until len) {
    val cmp = (an.getOrElse(i) { 0L }).compareTo(bn.getOrElse(i) { 0L })
    if (cmp != 0) return cmp
  }
  return when {
    apre.isEmpty() && bpre.isEmpty() -> 0
    apre.isEmpty() -> 1
    bpre.isEmpty() -> -1
    else -> apre.compareTo(bpre)
  }
}

fun isNewerVersion(current: String, latest: String): Boolean =
  compareVersions(latest, current) > 0

// ---------------------------------------------------------------------------
// Sessions home: grouping by workspace (B17 follow-up)
// ---------------------------------------------------------------------------

/** Row model for the grouped sessions home list. */
sealed interface SessionListRow {
  /** Collapsible workspace group header. [workspaceId] is null for cwd-only groups. */
  data class Header(
    val key: String,
    val title: String,
    val subtitle: String,
    val count: Int,
    val runningCount: Int,
    val pendingCount: Int,
    val workspaceId: String?,
    val collapsed: Boolean,
  ) : SessionListRow

  data class Item(val session: SessionSummary) : SessionListRow
}

/** Stable group identity: workspaceId, else cwd path, else the no-workspace bucket. */
fun sessionGroupKey(session: SessionSummary): String =
  session.workspaceId ?: session.cwd?.let { "cwd:$it" } ?: "__none__"

/**
 * Builds header/item rows for the sessions home: sessions grouped by
 * workspace (groups ordered by most recent activity), pinned sessions first
 * within each group (stable, preserving recency inside each partition), and
 * collapsed groups rendering only their header. [pendingCounts] maps
 * sessionId to pending approvals/questions for the header badge.
 */
fun buildSessionRows(
  sessions: List<SessionSummary>,
  workspaces: List<Workspace>,
  pinnedIds: Set<String>,
  collapsedKeys: Set<String>,
  pendingCounts: Map<String, Int> = emptyMap(),
): List<SessionListRow> {
  if (sessions.isEmpty()) return emptyList()
  val pathById = workspaces.associate { it.workspaceId to it.path }
  val groups = sessions.groupBy { sessionGroupKey(it) }
  val ordered = groups.entries.sortedByDescending { (_, inGroup) ->
    inGroup.maxOf { maxOf(it.updatedAt, it.createdAt) }
  }
  val rows = mutableListOf<SessionListRow>()
  for ((key, inGroup) in ordered) {
    val first = inGroup.first()
    val path = first.workspaceId?.let { pathById[it] } ?: first.cwd
    val workspaceId = first.workspaceId
      ?: path?.let { p ->
        val normalized = p.trimEnd('/', '\\')
        workspaces.firstOrNull { it.path.trimEnd('/', '\\') == normalized }?.workspaceId
      }
    val title = path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
      ?: path?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }
      ?: "No workspace"
    rows += SessionListRow.Header(
      key = key,
      title = title,
      subtitle = path.orEmpty(),
      count = inGroup.size,
      runningCount = inGroup.count { it.running },
      pendingCount = inGroup.sumOf { pendingCounts[it.sessionId] ?: 0 },
      workspaceId = workspaceId,
      collapsed = key in collapsedKeys,
    )
    if (key !in collapsedKeys) {
      val sorted = inGroup.sortedByDescending { it.sessionId in pinnedIds }
      rows += sorted.map { SessionListRow.Item(it) }
    }
  }
  return rows
}
