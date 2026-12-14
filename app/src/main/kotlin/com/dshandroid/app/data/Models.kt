package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Wire models + defensive parsing for the dsh-remote gateway protocol.
 *
 * Protocol facts verified against the reference gateway and web client:
 * - RPC envelope: POST /api/<method> {"type":"client-request","rpcId","method","payload"}
 *   -> {"rpcId","result":{"ok":true,"value":...} | {"ok":false,"error":{"code","message"}}}
 * - Realtime frames: {"rpcId","payload":{"type":...}} on WS mux/host and in poll pages.
 * - Durable chat events: {seq,type,time,data}; user/assistant messages carry
 *   data.message.content (fallback data.content) blocks.
 *
 * All parsing here is lenient: unknown keys ignored, missing fields default,
 * nothing throws. Times may be epoch-millis numbers or ISO-8601 strings.
 */

/**
 * True when [text] should be diverted to the slash-command endpoint instead
 * of session.prompt: trimmed text starts with "/" and there are no
 * attachments. (The web client never diverts commands carrying files.)
 */
fun isSlashCommandText(text: String, hasAttachments: Boolean = false): Boolean =
  !hasAttachments && text.trim().startsWith("/")

/** Result of GET {base}/health?probe=fresh. */
data class HealthInfo(
  val ok: Boolean,
  val service: String?,
  val status: String?,
  val upstreamOk: Boolean?,
  /** True when capabilities.operations is a positive number (receipts supported). */
  val operationsSupported: Boolean = false,
  /** Gateway version string from /health (null when absent). */
  val version: String? = null,
  /** events.mux.connected collector state (null when absent). */
  val muxConnected: Boolean? = null,
  /** events.host.connected collector state (null when absent). */
  val hostConnected: Boolean? = null,
)

/** Result of a gateway reachability/auth probe (see GatewayApi.probe). latencyMs=-1 when unreachable. */
data class ProbeResult(
  val reachable: Boolean,
  val authOk: Boolean,
  val latencyMs: Long,
  val error: String?,
)

/** Parses a /health body into [HealthInfo] (pure; transport/identity checks stay in the client). */
fun parseHealthInfo(obj: JsonObject, httpStatus: Int): HealthInfo {
  val cap = obj.obj("capabilities")?.get("operations") as? JsonPrimitive
  val ops = cap != null && (
    (!cap.isString && cap.content == "true") ||
      (cap.doubleOrNull ?: cap.content.toDoubleOrNull() ?: 0.0) > 0.0
    )
  val events = obj.obj("events")
  return HealthInfo(
    ok = obj.bool("ok") ?: (httpStatus in 200..299),
    service = obj.str("service"),
    status = obj.str("status"),
    upstreamOk = obj.bool("upstreamOk") ?: obj.bool("upstreamReachable"),
    operationsSupported = ops,
    version = obj.str("version"),
    muxConnected = events?.obj("mux")?.bool("connected"),
    hostConnected = events?.obj("host")?.bool("connected"),
  )
}

/**
 * One row of session.list. [title] comes ONLY from projections.values.title
 * (there is no top-level title on the wire). [projections] retains the whole
 * projections.values object (goal/todos/plan/contextPressure/tokenUsage/...)
 * so the UI can read typed accessors ([goalText], [todos], ...) without a
 * refetch; null when the host sent none. [parentSessionId] is a trailing
 * defaulted extension field (subagent parentage), absent in the pinned shape.
 */
data class SessionSummary(
  val sessionId: String,
  val title: String,
  val cwd: String?,
  val workspaceId: String?,
  val running: Boolean,
  val blank: Boolean,
  val origin: String?,
  val createdAt: Long,
  val updatedAt: Long,
  val parentSessionId: String? = null,
  val projections: JsonObject? = null,
)

data class Workspace(val workspaceId: String, val path: String)

/**
 * session.history value. [projections] is the retained projections.values
 * object from the response (see [SessionSummary.projections]); null when absent.
 */
data class HistoryPage(
  val events: List<ChatEvent>,
  val hasMore: Boolean,
  val partialReasoning: List<ReasoningBlock>,
  val projections: JsonObject? = null,
)

/** One durable event: {seq,type,time,data}. Never throws while parsing. */
data class ChatEvent(
  val seq: Long,
  val type: String,
  val time: Long,
  val data: JsonObject,
)

/** One entry of partialReasoning (full-baseline replace semantics). */
data class ReasoningBlock(
  val turn: Int,
  val step: Int,
  val index: Int,
  val text: String,
)

/**
 * Reference to a stored chat attachment. session.attachment validates the
 * whole reference, so every known field must be echoed back when present.
 */
data class AttachmentRef(
  val attachmentId: String,
  val mediaType: String? = null,
  val bytes: Long? = null,
  val width: Int? = null,
  val height: Int? = null,
  val name: String? = null,
)

data class QuestionAnswer(
  val id: String,
  val selected: List<String>,
  val custom: String = "",
)

/** Content block accepted by session.prompt. */
sealed interface ContentBlock {
  data class Text(val text: String) : ContentBlock

  data class Image(val mediaType: String, val base64: String, val name: String? = null) : ContentBlock

  data class File(val receiptId: String) : ContentBlock
}

/** One realtime frame (WS mux/host or poll), classified for the UI layer. */
sealed interface RealtimeFrame {
  /** Frame rpcId; only approval/question requests need it (to answer). */
  val rpcId: String?
    get() = null

  data class SessionEvent(
    val sessionId: String,
    override val rpcId: String?,
    val event: ChatEvent,
    val replay: Boolean = false,
  ) : RealtimeFrame

  /** Full-baseline replacement of the live reasoning blocks for a session. */
  data class Reasoning(val sessionId: String, val blocks: List<ReasoningBlock>) : RealtimeFrame

  data class ApprovalRequested(
    override val rpcId: String,
    val sessionId: String,
    val approvalId: String,
    val toolName: String?,
    val reason: String?,
  ) : RealtimeFrame

  data class QuestionRequested(
    override val rpcId: String,
    val sessionId: String,
    val questions: List<PendingQuestion>,
  ) : RealtimeFrame

  data class ApprovalResolved(val sessionId: String, val approvalId: String) : RealtimeFrame

  data class QuestionResolved(val sessionId: String, val questionRpcId: String?) : RealtimeFrame

  /** Any host-prefixed frame, passed through untouched for the UI to interpret. */
  data class HostChanged(val type: String, val payload: JsonObject) : RealtimeFrame

  /** Everything else (session/queue, session/projection, session/subscribed,
   * session/stream-error, stream/error, ...), payload preserved verbatim. */
  data class Other(val type: String, val payload: JsonObject, override val rpcId: String?) : RealtimeFrame
}

data class PendingQuestion(
  val id: String,
  val question: String,
  val header: String?,
  val multiSelect: Boolean,
  val options: List<QuestionOption>,
)

data class QuestionOption(val label: String, val description: String?)

/** Parsed view of a user/message or assistant/message(/attempt) event. */
data class ParsedMessage(val role: String?, val blocks: List<ParsedBlock>)

/** UI-ready content block. `code` blocks from the wire collapse into [Text]. */
sealed interface ParsedBlock {
  data class Text(val text: String) : ParsedBlock

  data class Thinking(val text: String) : ParsedBlock

  data class ImageInline(val mediaType: String, val base64: String) : ParsedBlock

  data class ImageRef(val ref: AttachmentRef) : ParsedBlock

  /** [ref] is a placeholder with a blank id when the wire block carried only a receiptId. */
  data class FileRef(val ref: AttachmentRef = AttachmentRef(""), val name: String? = null, val receiptId: String? = null) : ParsedBlock

  data class ToolCall(val name: String, val callId: String?, val argsJson: JsonElement?) : ParsedBlock {
    /** Arguments rendered as text (string payloads verbatim, otherwise compact JSON). */
    val argumentsJson: String get() = argsJson.stringify()
  }

  data class ToolResult(val callId: String?, val resultText: String, val isError: Boolean) : ParsedBlock
}

// ---------------------------------------------------------------------------
// Lenient JsonObject accessors (module-internal building blocks)
// ---------------------------------------------------------------------------

internal fun JsonObject.str(name: String): String? =
  (this[name] as? JsonPrimitive)?.let { if (it.isString) it.content else null }

internal fun JsonObject.strLenient(name: String): String? =
  (this[name] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.lng(name: String): Long? =
  (this[name] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.content.toLongOrNull() }

internal fun JsonObject.int(name: String): Int? =
  lng(name)?.toInt() ?: (this[name] as? JsonPrimitive)?.content?.toIntOrNull()

internal fun JsonObject.bool(name: String): Boolean? =
  (this[name] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject

internal fun JsonObject.arr(name: String): List<JsonElement>? =
  (this[name] as? kotlinx.serialization.json.JsonArray)?.toList()

internal fun JsonElement?.asObj(): JsonObject? = this as? JsonObject

internal fun JsonElement?.asStr(): String? =
  (this as? JsonPrimitive)?.let { if (it.isString) it.content else null }

internal fun JsonElement?.primaryText(): String? = (this as? JsonPrimitive)?.contentOrNull

/** JSON-ish rendering for tool payloads: strings verbatim, else compact JSON. */
internal fun JsonElement?.stringify(): String = when (this) {
  null, is kotlinx.serialization.json.JsonNull -> ""
  is JsonPrimitive -> if (isString) content else toString()
  else -> toString()
}

/**
 * Best-effort plain text from a tool-result payload element. Unwraps message
 * envelopes ({message:{content:[...]}}) and joins content-block arrays
 * ({type:text|tool-result, text|content}) in order; falls back to compact
 * JSON for opaque payloads. Never throws.
 */
internal fun JsonElement?.extractResultText(): String = when (this) {
  null, is kotlinx.serialization.json.JsonNull -> ""
  is JsonPrimitive -> if (isString) content else toString()
  is kotlinx.serialization.json.JsonArray ->
    mapNotNull { it.extractResultText().takeIf { s -> s.isNotEmpty() } }.joinToString("")
  is JsonObject -> {
    val fromMessage = obj("message")?.get("content")?.extractResultText()
    val fromContent = get("content")?.extractResultText()
    val fromResult = get("result")?.extractResultText()
    listOfNotNull(fromMessage, fromContent, str("text"), fromResult)
      .firstOrNull { it.isNotBlank() } ?: toString()
  }
}

// ---------------------------------------------------------------------------
// Time parsing: epoch millis number, epoch string, or ISO-8601 string.
// ---------------------------------------------------------------------------

/** Parses a gateway `time` field (number or ISO string) to epoch millis; 0 if unknown. */
fun parseTimeToEpochMs(el: JsonElement?): Long {
  val prim = el as? JsonPrimitive ?: return 0L
  if (!prim.isString) return prim.longOrNull ?: prim.doubleOrNull?.toLong() ?: 0L
  val s = prim.content.trim()
  s.toLongOrNull()?.let { return it }
  return parseIso8601ToEpochMs(s) ?: 0L
}

private val isoRegex = Regex("""(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:?\d{2})?)?""")

private fun parseIso8601ToEpochMs(s: String): Long? {
  val m = isoRegex.matchEntire(s) ?: return null
  val (ys, mos, ds, hs, mis, ss, frac, zone) = m.destructured
  val days = daysFromCivil(ys.toInt(), mos.toInt(), ds.toInt())
  var secs = days * 86_400L + (hs.toIntOrNull() ?: 0) * 3_600L + (mis.toIntOrNull() ?: 0) * 60L + (ss.toIntOrNull() ?: 0)
  val millis = if (frac.isEmpty()) 0L else frac.padEnd(3, '0').take(3).toLong()
  if (!zone.isNullOrEmpty() && zone != "Z") {
    val sign = if (zone[0] == '-') -1L else 1L
    val digits = zone.substring(1).replace(":", "")
    val zh = digits.substring(0, 2).toLongOrNull() ?: 0L
    val zm = digits.substring(2, 4).toLongOrNull() ?: 0L
    secs -= sign * (zh * 3_600L + zm * 60L)
  }
  return secs * 1_000L + millis
}

/** Days since 1970-01-01 for a proleptic Gregorian date (Hinnant's algorithm). */
private fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
  val y = if (m <= 2) y0 - 1 else y0
  val era: Long = Math.floorDiv(y.toLong(), 400L)
  val yoe = y - era * 400L
  val mp = ((m + 9) % 12).toLong()
  val doy = (153L * mp + 2L) / 5L + d - 1L
  val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
  return era * 146_097L + doe - 719_468L
}

// ---------------------------------------------------------------------------
// Entity parsing (pure, unit-testable)
// ---------------------------------------------------------------------------

/**
 * Normalizes a wire projections element to its values object: unwraps
 * {values:{...}} when present, accepts a bare values map directly, and
 * returns null for anything else. Used for both session.list rows and
 * session.history responses so retained projections have one shape.
 */
fun projectionsValuesOf(el: JsonElement?): JsonObject? {
  val o = el as? JsonObject ?: return null
  return o.obj("values") ?: o
}

/** Parses one session.list item; null when it has no usable session id. */
fun parseSessionSummary(item: JsonObject): SessionSummary? {
  val sessionId = item.str("sessionId") ?: item.str("id") ?: return null
  val values = projectionsValuesOf(item["projections"])
  val titleEl = values?.get("title")
  val title = when (titleEl) {
    is JsonPrimitive -> titleEl.contentOrNull ?: ""
    is JsonObject -> titleEl.str("text") ?: titleEl.str("title") ?: ""
    else -> ""
  }
  return SessionSummary(
    sessionId = sessionId,
    title = title,
    cwd = item.str("cwd"),
    workspaceId = item.str("workspaceId"),
    running = item.bool("running") ?: false,
    blank = item.bool("blank") ?: false,
    origin = item.str("origin"),
    createdAt = parseTimeToEpochMs(item["createdAt"]),
    updatedAt = parseTimeToEpochMs(item["updatedAt"]),
    parentSessionId = item.str("parentSessionId"),
    projections = values,
  )
}

/**
 * Parses a durable event object {seq,type,time,data}. Also accepts a history
 * wrapper {event:{...},view?} by unwrapping one level.
 */
fun parseChatEvent(el: JsonElement?): ChatEvent? {
  val obj = el.asObj() ?: return null
  val ev = obj.obj("event")?.takeIf { it.containsKey("type") || it.containsKey("data") } ?: obj
  return ChatEvent(
    seq = ev.lng("seq") ?: 0L,
    type = ev.str("type") ?: ev.strLenient("type") ?: "",
    time = parseTimeToEpochMs(ev["time"]),
    data = ev.obj("data") ?: JsonObject(emptyMap()),
  )
}

fun parseReasoningBlock(el: JsonElement?): ReasoningBlock? {
  val o = el.asObj() ?: return null
  return ReasoningBlock(
    turn = o.int("turn") ?: 0,
    step = o.int("step") ?: 0,
    index = o.int("index") ?: 0,
    text = o.str("text") ?: o.str("content") ?: "",
  )
}

fun parseReasoningBlocks(el: JsonElement?): List<ReasoningBlock> =
  (el as? kotlinx.serialization.json.JsonArray)?.mapNotNull { parseReasoningBlock(it) } ?: emptyList()

/** Parses an attachment reference object (or a bare attachment-id string). */
fun parseAttachmentRef(el: JsonElement?): AttachmentRef? {
  if (el is JsonPrimitive && el.isString) {
    return if (el.content.isNotBlank()) AttachmentRef(el.content) else null
  }
  val o = el.asObj() ?: return null
  val id = o.str("attachmentId") ?: return null
  return AttachmentRef(
    attachmentId = id,
    mediaType = o.str("mediaType"),
    bytes = o.lng("bytes"),
    width = o.int("width"),
    height = o.int("height"),
    name = o.str("name"),
  )
}

// ---------------------------------------------------------------------------
// /fs/list parsing (gateway-shaped, defensive; server order preserved)
// ---------------------------------------------------------------------------

/** One entry of a /fs/list response. [sizeBytes] is 0 for directories as sent. */
data class FsEntryData(
  val name: String,
  val path: String,
  val isDir: Boolean,
  val sizeBytes: Long?,
)

/** Successful /fs/list value, reduced to what the phone file browser renders. */
data class FsListResult(val path: String, val entries: List<FsEntryData>)

/**
 * Parses a /fs/list success body {path, entries:[{name,path,type,size,mtimeMs}], ...}.
 * Entries without a usable name/path are skipped; dir entries are identified by
 * type=="dir" (an isDir boolean field is also honored). Server entry order
 * (directories first) is preserved — the client never re-sorts.
 */
fun parseFsListResult(obj: JsonObject): FsListResult {
  val entries = (obj["entries"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { el ->
    val e = el as? JsonObject ?: return@mapNotNull null
    val path = e.str("path") ?: ""
    val name = e.str("name") ?: path.replace('\\', '/').trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() }
      ?: return@mapNotNull null
    FsEntryData(
      name = name,
      path = path,
      isDir = e.str("type") == "dir" || e.bool("isDir") == true,
      sizeBytes = e.lng("size") ?: e.lng("sizeBytes") ?: e.lng("bytes"),
    )
  } ?: emptyList()
  return FsListResult(path = obj.str("path") ?: "", entries = entries)
}

// ---------------------------------------------------------------------------
// Batch 2 catalog parsers: skills, subagents, workspace create, fork id
// ---------------------------------------------------------------------------

data class SkillInfo(val name: String, val description: String?)

/**
 * Parses a skills.list value: {skills:[{name,description?,hint?}]} (items
 * array and bare arrays also accepted). Nameless entries skipped; duplicate
 * names dropped after the first occurrence.
 */
fun parseSkills(value: JsonElement?): List<SkillInfo> {
  val arr = (value as? kotlinx.serialization.json.JsonArray)
    ?: (value as? JsonObject)?.let { it["skills"] as? kotlinx.serialization.json.JsonArray ?: it["items"] as? kotlinx.serialization.json.JsonArray }
    ?: return emptyList()
  val seen = LinkedHashSet<String>()
  return arr.mapNotNull { el ->
    val o = el as? JsonObject ?: return@mapNotNull null
    val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    if (!seen.add(name)) return@mapNotNull null
    SkillInfo(name = name, description = o.str("description") ?: o.str("hint"))
  }
}

data class SubagentInfo(
  val id: String,
  val label: String,
  val activity: String?,
  val completed: Boolean,
  val kind: String?,
  val mode: String?,
  val hasChildren: Boolean,
)

/**
 * Parses a subagent.list value: {entries:[{id,label|name,activity,completed,
 * kind,mode,hasChildren}]} (items/subagents arrays and bare arrays also
 * accepted). Label falls back name -> id prefix; id-less entries skipped.
 */
fun parseSubagents(value: JsonElement?): List<SubagentInfo> {
  val arr = (value as? kotlinx.serialization.json.JsonArray)
    ?: (value as? JsonObject)?.let {
      (it["entries"] ?: it["items"] ?: it["subagents"]) as? kotlinx.serialization.json.JsonArray
    }
    ?: return emptyList()
  return arr.mapNotNull { el ->
    val o = el as? JsonObject ?: return@mapNotNull null
    val id = o.str("id") ?: o.str("sessionId") ?: return@mapNotNull null
    SubagentInfo(
      id = id,
      label = o.str("label") ?: o.str("name") ?: id.take(12),
      activity = o.str("activity"),
      completed = o.bool("completed") ?: false,
      kind = o.str("kind"),
      mode = o.str("mode"),
      hasChildren = o.bool("hasChildren") ?: false,
    )
  }
}

/**
 * Parses a workspace.create value: {workspace:{workspaceId,path}} with
 * flat {workspaceId|id, path} fallbacks. [fallbackPath] is the requested
 * path, used when the host omits one. Null when no id is present.
 */
fun parseWorkspaceValue(value: JsonElement?, fallbackPath: String): Workspace? {
  val v = value as? JsonObject ?: return null
  val ws = v.obj("workspace")
  val id = ws?.str("workspaceId") ?: ws?.str("id") ?: v.str("workspaceId") ?: v.str("id") ?: return null
  return Workspace(workspaceId = id, path = ws?.str("path") ?: v.str("path") ?: fallbackPath)
}

/**
 * Extracts the new session id from a session.fork value across host shapes:
 * {sessionId|id|childSessionId} or nested {session:{...}} / {fork:{...}}.
 */
fun extractForkedSessionId(value: JsonElement?): String? {
  val v = value as? JsonObject ?: return null
  return v.str("sessionId") ?: v.str("id") ?: v.str("childSessionId")
    ?: v.obj("session")?.let { it.str("sessionId") ?: it.str("id") }
    ?: v.obj("fork")?.let { it.str("sessionId") ?: it.str("id") }
}

// ---------------------------------------------------------------------------
// Batch 3b: workspace meta, turn changes, file inbox
// ---------------------------------------------------------------------------

/** Pinned/archived session id sets from workspace.list. */
data class WorkspaceMeta(val pinned: Set<String>, val archived: Set<String>)

private fun JsonObject?.idSet(vararg keys: String): Set<String> {
  for (k in keys) {
    val arr = this?.get(k) as? kotlinx.serialization.json.JsonArray ?: continue
    return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
      .filter { it.isNotBlank() }.toSet()
  }
  return emptySet()
}

/** Defensive parse of workspace.list meta fields (pinnedSessionIds/archivedSessionIds). */
fun parseWorkspaceMeta(value: JsonElement?): WorkspaceMeta {
  val o = value as? JsonObject ?: return WorkspaceMeta(emptySet(), emptySet())
  return WorkspaceMeta(
    pinned = o.idSet("pinnedSessionIds", "pinned"),
    archived = o.idSet("archivedSessionIds", "archived"),
  )
}

/**
 * Pinned ids from a workspace.pinSession/unpinSession value; when the host
 * returns no list, [fallbackId] (the just-pinned session) becomes the set.
 */
fun parsePinnedSessionIds(value: JsonElement?, fallbackId: String? = null): Set<String> {
  val pinned = parseWorkspaceMeta(value).pinned
  return pinned.ifEmpty { if (fallbackId != null) setOf(fallbackId) else pinned }
}

data class TurnChangeFile(val index: Int, val path: String, val kind: String?)

data class TurnChanges(val turn: Int?, val files: List<TurnChangeFile>)

/**
 * Parses a changes.summary body. Flat shape {turn, files:[...]} is used
 * directly; with {turns:[{turn,files},...]} the LAST turn entry wins (the
 * latest recorded turn — the endpoint is always queried by seq, so earlier
 * entries are history the phone did not ask for). File kind comes from
 * kind|status|change|type; missing index defaults to array position.
 */
fun parseTurnChanges(value: JsonElement?): TurnChanges {
  fun filesOf(o: JsonObject): List<TurnChangeFile> {
    val arr = o["files"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
    return arr.mapIndexedNotNull { i, el ->
      val f = el as? JsonObject ?: return@mapIndexedNotNull null
      TurnChangeFile(
        index = f.int("index") ?: i,
        path = f.str("path") ?: f.str("file") ?: f.str("name") ?: "",
        kind = f.str("kind") ?: f.str("status") ?: f.str("change") ?: f.str("type"),
      )
    }
  }
  val o = value as? JsonObject ?: return TurnChanges(null, emptyList())
  val turns = o["turns"] as? kotlinx.serialization.json.JsonArray
  if (turns != null) {
    val last = turns.lastOrNull() as? JsonObject ?: return TurnChanges(null, emptyList())
    return TurnChanges(turn = last.lng("turn")?.toInt(), files = filesOf(last))
  }
  return TurnChanges(turn = o.lng("turn")?.toInt(), files = filesOf(o))
}

/** First string field among diff|text|patch|unifiedDiff|content, else null. */
fun extractChangesDiffText(value: JsonElement?): String? {
  val o = value as? JsonObject ?: return null
  for (k in listOf("diff", "text", "patch", "unifiedDiff", "content")) {
    o.str(k)?.let { return it }
  }
  return null
}

data class InboxTransfer(
  val id: String,
  val fileName: String,
  val sizeBytes: Long,
  val phase: String?,
)

/** Parses an inbox list value {transfers:[...]} (bare arrays also accepted). */
fun parseInboxTransfers(value: JsonElement?): List<InboxTransfer> {
  val arr = (value as? kotlinx.serialization.json.JsonArray)
    ?: (value as? JsonObject)?.get("transfers") as? kotlinx.serialization.json.JsonArray
    ?: return emptyList()
  return arr.mapNotNull { el ->
    val o = el as? JsonObject ?: return@mapNotNull null
    val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    InboxTransfer(
      id = id,
      fileName = o.str("fileName") ?: o.str("name") ?: "",
      sizeBytes = o.lng("size") ?: o.lng("sizeBytes") ?: o.lng("bytes") ?: 0L,
      phase = o.str("phase") ?: o.str("status"),
    )
  }
}

data class InboxAccept(
  val ticket: String,
  val fileName: String,
  val sizeBytes: Long,
  val sha256: String?,
)

/** Parses an inbox accept value {ticket,fileName,size,sha256}; null without a ticket. */
fun parseInboxAccept(value: JsonElement?): InboxAccept? {
  val o = value as? JsonObject ?: return null
  val ticket = o.str("ticket")?.takeIf { it.isNotBlank() } ?: return null
  return InboxAccept(
    ticket = ticket,
    fileName = o.str("fileName") ?: o.str("name") ?: "",
    sizeBytes = o.lng("size") ?: o.lng("sizeBytes") ?: o.lng("bytes") ?: 0L,
    sha256 = o.str("sha256"),
  )
}

// ---------------------------------------------------------------------------
// Batch 7b: session search hits + skills center
// ---------------------------------------------------------------------------

data class SessionHit(val sessionId: String, val snippet: String)

/**
 * Parses a session.search value {items|hits:[{sessionId,snippet}]} (bare
 * arrays also accepted). sessionId is required; snippets clipped to 240
 * chars (surrogate-safe); duplicates by sessionId dropped after the first.
 */
fun parseSessionHits(value: JsonElement?): List<SessionHit> {
  val arr = (value as? kotlinx.serialization.json.JsonArray)
    ?: (value as? JsonObject)?.let {
      it["items"] as? kotlinx.serialization.json.JsonArray ?: it["hits"] as? kotlinx.serialization.json.JsonArray
    }
    ?: return emptyList()
  val seen = LinkedHashSet<String>()
  return arr.mapNotNull { el ->
    val o = el as? JsonObject ?: return@mapNotNull null
    val sessionId = o.str("sessionId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    if (!seen.add(sessionId)) return@mapNotNull null
    val raw = o.str("snippet") ?: o.str("text") ?: ""
    val snippet = if (raw.length > 240) {
      val cut = raw.substring(0, 240)
      if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut
    } else raw
    SessionHit(sessionId = sessionId, snippet = snippet)
  }
}

data class SkillCenterItem(
  val id: String,
  val name: String,
  val description: String?,
  val whenToUse: String?,
  val workspace: String?,
  val source: String?,
  val modelInvocable: Boolean?,
)

/** Parses one skills-center item object; null without any usable id/name. */
fun parseSkillCenterItem(obj: JsonObject?): SkillCenterItem? {
  if (obj == null) return null
  val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: obj.str("name")?.takeIf { it.isNotBlank() } ?: return null
  val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: id
  return SkillCenterItem(
    id = id,
    name = name,
    description = obj.str("description"),
    whenToUse = obj.str("whenToUse"),
    workspace = obj.str("workspace"),
    source = obj.str("source"),
    modelInvocable = obj.bool("modelInvocable"),
  )
}

/**
 * Parses a skills/list body {items:[...]} (skills array and bare arrays also
 * accepted). Items without id or name are skipped.
 */
fun parseSkillsCenterList(el: JsonElement?): List<SkillCenterItem> {
  val arr = (el as? kotlinx.serialization.json.JsonArray)
    ?: (el as? JsonObject)?.let {
      it["items"] as? kotlinx.serialization.json.JsonArray ?: it["skills"] as? kotlinx.serialization.json.JsonArray
    }
    ?: return emptyList()
  return arr.mapNotNull { parseSkillCenterItem(it as? JsonObject) }
}

data class SkillDetail(
  val item: SkillCenterItem?,
  val content: String?,
  val truncated: Boolean,
)

/** Parses a skills/read body {item:{...}, content, truncated}; non-string content → null. */
fun parseSkillDetail(el: JsonElement?): SkillDetail {
  val o = el as? JsonObject ?: return SkillDetail(item = null, content = null, truncated = false)
  return SkillDetail(
    item = parseSkillCenterItem(o.obj("item")),
    content = o.str("content"),
    truncated = o.bool("truncated") ?: false,
  )
}

// ---------------------------------------------------------------------------
// Batch 7c: host schedule + stats summary
// ---------------------------------------------------------------------------

data class ScheduleTask(
  val id: String,
  val title: String,
  val prompt: String?,
  val kind: String?,
  val status: String?,
  val scheduledAt: String?,
  val target: String?,
  val timeZone: String?,
  val updatedAt: Long?,
  val executionActive: Boolean,
  // Batch 7d extensions (schedule.view target/timing detail; all defaulted for compat).
  val targetKind: String? = null,
  val targetSessionId: String? = null,
  val targetCwd: String? = null,
  val afterSeconds: Long? = null,
  val everySeconds: Long? = null,
  val time: String? = null,
  val expression: String? = null,
  val rrule: String? = null,
  val weekdays: List<Int> = emptyList(),
  val targetAgentPreset: String? = null,
)

data class SchedulePage(val items: List<ScheduleTask>, val total: Int)

/**
 * Parses one schedule task object (list item or schedule.view result).
 * Title falls back prompt.take(40) → id.take(8); id-less objects → null.
 * Target detail comes from the nested target{kind,sessionId,create{cwd,
 * agentPreset}} object; timing detail from flat afterSeconds/everySeconds/
 * time/expression/rrule/weekdays fields (array or comma-string weekdays).
 */
fun parseScheduleTask(t: JsonObject?): ScheduleTask? {
  if (t == null) return null
  val id = t.str("id")?.takeIf { it.isNotBlank() } ?: return null
  val prompt = t.str("prompt")
  val target = t.obj("target")
  val create = target?.obj("create")
  val weekdays = when (val w = t["weekdays"]) {
    is kotlinx.serialization.json.JsonArray -> w.mapNotNull { (it as? JsonPrimitive)?.let { p -> p.longOrNull ?: p.content.toLongOrNull() }?.toInt() }
    is JsonPrimitive -> w.content.split(',').mapNotNull { it.trim().toIntOrNull() }
    else -> emptyList()
  }
  return ScheduleTask(
    id = id,
    title = t.str("title") ?: prompt?.take(40) ?: id.take(8),
    prompt = prompt,
    kind = t.str("kind"),
    status = t.str("status"),
    scheduledAt = t.str("scheduledAt"),
    target = t.str("target"),
    timeZone = t.str("timeZone"),
    updatedAt = t.lng("updatedAt"),
    executionActive = t.bool("executionActive") ?: false,
    targetKind = target?.str("kind"),
    targetSessionId = target?.str("sessionId"),
    targetCwd = create?.str("cwd"),
    afterSeconds = t.lng("afterSeconds") ?: t.lng("after_seconds"),
    everySeconds = t.lng("everySeconds") ?: t.lng("every_seconds"),
    time = t.str("time"),
    expression = t.str("expression"),
    rrule = t.str("rrule"),
    weekdays = weekdays,
    targetAgentPreset = create?.str("agentPreset"),
  )
}

/**
 * Parses a schedule.list value {items:[...], total}. Id-less items skipped;
 * missing total → items.size.
 */
fun parseSchedulePage(value: JsonElement?): SchedulePage {
  val o = value as? JsonObject ?: return SchedulePage(emptyList(), 0)
  val arr = o["items"] as? kotlinx.serialization.json.JsonArray ?: return SchedulePage(emptyList(), 0)
  val items = arr.mapNotNull { parseScheduleTask(it as? JsonObject) }
  return SchedulePage(items = items, total = o.lng("total")?.toInt() ?: items.size)
}

/**
 * Builds + validates a schedule timing object (own implementation of the
 * host validation rules; wire shapes mirror the original editor exactly).
 *
 * Kinds: after/every (seconds), rrule, at (RFC3339-with-offset string, or
 * local date+time with IANA zone), cron, daily, weekly. Zone validation via
 * java.util.TimeZone available IDs (API 24-safe; java.time needs API 26+ on Android).
 */
object ScheduleTiming {
  private val OFFSET_REGEX = Regex(".*(Z|[+-]\\d\\d:\\d\\d)\$", RegexOption.IGNORE_CASE)
  private val LOCAL_AT_REGEX = Regex("^(\\d{4}-\\d\\d-\\d\\d)[T ](\\d\\d:\\d\\d(?::\\d\\d(?:\\.\\d{1,3})?)?)\$")
  private val HHMM_REGEX = Regex("^\\d\\d:\\d\\d\$")

  private val AVAILABLE_ZONE_IDS: Set<String> by lazy { java.util.TimeZone.getAvailableIDs().toSet() }
  private val OFFSET_ZONE_REGEX = Regex("^([+-]\\d{2}:\\d{2})$")
  private val GMT_OFFSET_REGEX = Regex("^GMT([+-]\\d{1,2}(:\\d{2})?)$")

  fun build(kind: String, timingValue: String, zone: String, weekdaysRaw: String): JsonObject {
    val value = timingValue.trim()
    val z = zone.trim()
    if (value.isEmpty()) throw IllegalArgumentException("Enter a trigger time or repeat rule.")
    return when (kind) {
      "after", "every" -> {
        if (!value.all { it.isDigit() }) {
          throw IllegalArgumentException("Enter valid seconds (at least 60 for a fixed interval).")
        }
        val seconds = value.toLongOrNull()
          ?: throw IllegalArgumentException("Enter valid seconds (at least 60 for a fixed interval).")
        if (seconds < if (kind == "after") 1L else 60L) {
          throw IllegalArgumentException("Enter valid seconds (at least 60 for a fixed interval).")
        }
        val key = if (kind == "after") "after_seconds" else "every_seconds"
        kotlinx.serialization.json.buildJsonObject {
          put("kind", kind)
          put(key, seconds)
        }
      }
      "rrule" -> kotlinx.serialization.json.buildJsonObject {
        put("kind", kind)
        put("rrule", value.replace("\r\n", "\n"))
      }
      "at" -> {
        if ((value.contains('T') || value.contains('t')) && OFFSET_REGEX.matches(value)) {
          kotlinx.serialization.json.buildJsonObject {
            put("kind", kind)
            put("at", value)
          }
        } else {
          requireZone(z)
          val m = LOCAL_AT_REGEX.matchEntire(value)
            ?: throw IllegalArgumentException("Use YYYY-MM-DD HH:mm or an RFC 3339 timestamp with an offset.")
          kotlinx.serialization.json.buildJsonObject {
            put("kind", kind)
            put("at", kotlinx.serialization.json.buildJsonObject {
              put("date", m.groupValues[1])
              put("time", localTime(m.groupValues[2]))
              put("time_zone", z)
            })
          }
        }
      }
      "cron" -> {
        requireZone(z)
        kotlinx.serialization.json.buildJsonObject {
          put("kind", kind)
          put("cron", kotlinx.serialization.json.buildJsonObject {
            put("expression", value)
            put("time_zone", z)
          })
        }
      }
      "daily" -> {
        requireZone(z)
        kotlinx.serialization.json.buildJsonObject {
          put("kind", kind)
          put("daily", kotlinx.serialization.json.buildJsonObject {
            put("time", localTime(value))
            put("time_zone", z)
          })
        }
      }
      "weekly" -> {
        requireZone(z)
        val days = weekdaysRaw.split(Regex("[,，\\s]+")).filter { it.isNotEmpty() }
          .map { it.toIntOrNull() ?: throw IllegalArgumentException("Enter distinct weekday numbers 1–7 (Monday through Sunday).") }
        if (days.isEmpty() || days.any { it !in 1..7 } || days.distinct().size != days.size) {
          throw IllegalArgumentException("Enter distinct weekday numbers 1–7 (Monday through Sunday).")
        }
        kotlinx.serialization.json.buildJsonObject {
          put("kind", kind)
          put("weekly", kotlinx.serialization.json.buildJsonObject {
            put("time", localTime(value))
            put("time_zone", z)
            put("weekdays", kotlinx.serialization.json.buildJsonArray { for (d in days.sorted()) add(JsonPrimitive(d)) })
          })
        }
      }
      else -> throw IllegalArgumentException("Unsupported rule kind.")
    }
  }

  private fun localTime(v: String): String = if (HHMM_REGEX.matches(v)) "$v:00" else v

  private fun requireZone(zone: String) {
    if (zone.isEmpty()) throw IllegalArgumentException("Enter an IANA time zone.")
    // Offset forms that ZoneId accepts but the TimeZone ID list may not carry.
    // Legacy TimeZone IDs (e.g. EST) pass this client check; the host is the
    // final validator (recorded Step 6 deviation in the blueprint audit trail).
    if (zone == "Z" || OFFSET_ZONE_REGEX.matches(zone) || GMT_OFFSET_REGEX.matches(zone)) return
    if (zone !in AVAILABLE_ZONE_IDS) throw IllegalArgumentException("Unrecognized IANA time zone.")
  }
}

private fun scheduleTarget(
  destination: String,
  sessionId: String,
  cwd: String,
  agentPreset: String?,
): JsonObject = when (destination) {
  "session" -> {
    if (sessionId.isBlank()) throw IllegalArgumentException("Choose a session to reuse.")
    kotlinx.serialization.json.buildJsonObject {
      put("kind", "session")
      put("sessionId", sessionId)
    }
  }
  "new", "new_once" -> kotlinx.serialization.json.buildJsonObject {
    put("kind", destination)
    put("create", kotlinx.serialization.json.buildJsonObject {
      if (cwd.isNotBlank()) put("cwd", cwd)
      if (!agentPreset.isNullOrBlank()) put("agentPreset", agentPreset)
    })
  }
  else -> throw IllegalArgumentException("Choose a delivery target.")
}

/** Full create patch {title,prompt,timing,target}; title/prompt required non-blank. */
fun scheduleCreatePatch(
  title: String,
  prompt: String,
  timing: JsonObject,
  destination: String,
  sessionId: String,
  cwd: String,
  agentPreset: String? = null,
): JsonObject {
  val t = title.trim()
  val p = prompt.trim()
  if (t.isEmpty() || p.isEmpty()) throw IllegalArgumentException("Enter a name and task instructions.")
  return kotlinx.serialization.json.buildJsonObject {
    put("title", t)
    put("prompt", p)
    put("timing", timing)
    put("target", scheduleTarget(destination, sessionId, cwd, agentPreset))
  }
}

/**
 * Diff patch for an existing task: title/prompt included only when changed
 * (trimmed compare), timing only when [timingChanged], target only when
 * [targetChanged] (create-targets preserve the task's existing agentPreset).
 */
fun scheduleEditPatch(
  task: ScheduleTask,
  title: String,
  prompt: String,
  timingChanged: Boolean,
  timing: JsonObject,
  targetChanged: Boolean,
  destination: String,
  sessionId: String,
  cwd: String,
): JsonObject {
  val t = title.trim()
  val p = prompt.trim()
  if (t.isEmpty() || p.isEmpty()) throw IllegalArgumentException("Enter a name and task instructions.")
  return kotlinx.serialization.json.buildJsonObject {
    if (t != task.title) put("title", t)
    if (p != task.prompt) put("prompt", p)
    if (timingChanged) put("timing", timing)
    if (targetChanged) put("target", scheduleTarget(destination, sessionId, cwd, task.targetAgentPreset))
  }
}

data class HostDayStat(val date: String, val tokensTotal: Long, val costText: String?)

private val TOKEN_SUM_KEYS = setOf("input", "output", "cacheRead", "cacheWrite")
private val COST_KEYS = listOf("cost", "totalCost", "costUsd")

private fun directTokenSum(o: JsonObject): Long =
  TOKEN_SUM_KEYS.sumOf { k ->
    (o[k] as? JsonPrimitive)?.let { p ->
      p.longOrNull ?: p.doubleOrNull?.toLong() ?: p.content.toLongOrNull() ?: 0L
    } ?: 0L
  }

private fun hasDirectTokenKeys(o: JsonObject): Boolean =
  TOKEN_SUM_KEYS.any { o[it] is JsonPrimitive }

/**
 * Token total for one day with strict bucket precedence (live hosts report
 * day = {peak:{...}, off:{...}, total:{...}, byModel:{...}} — summing all
 * buckets triple-counts):
 * 1) `total` bucket when it carries direct token fields;
 * 2) peak + off direct fields;
 * 3) direct day-level fields;
 * 4) recursive fallback (depth ≤ 3, `byModel` subtree always skipped —
 *    per-model breakdowns duplicate day totals).
 * Numeric strings count; anything else is ignored.
 */
private fun dayTokenSum(day: JsonObject): Long {
  val total = day.obj("total")
  if (total != null && hasDirectTokenKeys(total)) return directTokenSum(total)
  val peak = day.obj("peak")
  val off = day.obj("off")
  if (peak != null || off != null) {
    return (peak?.let { directTokenSum(it) } ?: 0L) + (off?.let { directTokenSum(it) } ?: 0L)
  }
  if (hasDirectTokenKeys(day)) return directTokenSum(day)
  var sum = 0L
  fun walk(el: JsonElement, depth: Int) {
    if (depth > 3) return
    when (el) {
      is JsonObject -> for ((k, v) in el) {
        if (k == "byModel") continue
        if (k in TOKEN_SUM_KEYS) {
          (v as? JsonPrimitive)?.let { p ->
            sum += p.longOrNull ?: p.doubleOrNull?.toLong() ?: p.content.toLongOrNull() ?: 0L
          }
        } else {
          walk(v, depth + 1)
        }
      }
      is kotlinx.serialization.json.JsonArray -> for (item in el) walk(item, depth + 1)
      else -> Unit
    }
  }
  walk(day, 0)
  return sum
}

/**
 * Day cost with bucket precedence: total.cost-family first, else
 * peak.cost + off.cost summed, else day-level cost/totalCost/costUsd.
 */
private fun dayCost(day: JsonObject): Double? {
  fun num(o: JsonObject, k: String): Double? =
    (o[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }
  fun costIn(o: JsonObject): Double? {
    for (k in COST_KEYS) num(o, k)?.let { return it }
    return null
  }
  day.obj("total")?.let { total -> costIn(total)?.let { return it } }
  val peakCost = day.obj("peak")?.let { costIn(it) }
  val offCost = day.obj("off")?.let { costIn(it) }
  if (peakCost != null || offCost != null) return (peakCost ?: 0.0) + (offCost ?: 0.0)
  return costIn(day)
}

private fun formatCost(v: Double): String =
  String.format(java.util.Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')

/**
 * Parses a /stats/summary body {days:[...]} (bare arrays also accepted).
 * Malformed input yields an empty list — never throws. See [dayTokenSum]
 * for the token accounting rules and [dayCost] for cost extraction.
 */
fun parseHostDayStats(el: JsonElement?): List<HostDayStat> {
  val arr = (el as? JsonArray)
    ?: (el as? JsonObject)?.get("days") as? JsonArray
    ?: return emptyList()
  return arr.mapNotNull { item ->
    val day = item as? JsonObject ?: return@mapNotNull null
    HostDayStat(
      date = day.str("date") ?: "",
      tokensTotal = dayTokenSum(day),
      costText = dayCost(day)?.let { formatCost(it) },
    )
  }
}

// ---------------------------------------------------------------------------
// Batch 7f: schedule history, delivery status, agent presets, plugins state
// ---------------------------------------------------------------------------

data class DeliveryRecord(
  val messageId: String,
  val targetSessionId: String?,
  val scheduledAt: Long?,
  val deliveredAt: Long?,
  val prompt: String?,
)

data class ScheduleHistoryPage(
  val records: List<DeliveryRecord>,
  val nextBefore: String?,
  val partial: Boolean,
)

/**
 * Parses a schedule.history value {records:[...], nextBefore?,
 * earlierRecordsUnavailable?, earlierRecordsPruned?}. Records without a
 * messageId are skipped; times accept epoch numbers or ISO strings.
 * @throws GatewayException `bad-schedule-history` when records is missing/not an array.
 */
fun parseScheduleHistory(value: JsonElement?): ScheduleHistoryPage {
  val o = value as? JsonObject
  val arr = o?.get("records") as? kotlinx.serialization.json.JsonArray
    ?: throw GatewayException(code = "bad-schedule-history", message = "schedule.history response has no records")
  val records = arr.mapNotNull { el ->
    val r = el as? JsonObject ?: return@mapNotNull null
    val messageId = r.str("messageId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    DeliveryRecord(
      messageId = messageId,
      targetSessionId = r.str("targetSessionId"),
      scheduledAt = r["scheduledAt"]?.let { parseTimeToEpochMs(it) },
      deliveredAt = r["deliveredAt"]?.let { parseTimeToEpochMs(it) },
      prompt = r.str("prompt"),
    )
  }
  return ScheduleHistoryPage(
    records = records,
    nextBefore = o.str("nextBefore")?.takeIf { it.isNotBlank() },
    partial = o.bool("earlierRecordsUnavailable") == true || o.bool("earlierRecordsPruned") == true,
  )
}

/** Parses a session.deliveryStatus value: {status} object or bare status string. */
fun parseDeliveryStatus(value: JsonElement?): String? = when (value) {
  is JsonObject -> value.str("status")?.takeIf { it.isNotBlank() }
  is JsonPrimitive -> value.contentOrNull?.takeIf { it.isNotBlank() }
  else -> null
}

data class AgentPreset(
  val id: String,
  val name: String,
  val description: String?,
  val isDefault: Boolean,
  val broken: Boolean,
)

/**
 * Parses an agentPresets.list value {presets:[...]}. Missing array → empty.
 * Ids must be non-blank and ≤200 chars; duplicates dropped after the first;
 * at most 100 presets kept. Name falls back to id.
 */
fun parseAgentPresets(value: JsonElement?): List<AgentPreset> {
  val arr = (value as? JsonObject)?.get("presets") as? kotlinx.serialization.json.JsonArray
    ?: return emptyList()
  val seen = HashSet<String>()
  val out = mutableListOf<AgentPreset>()
  for (el in arr) {
    if (out.size >= 100) break
    val p = el as? JsonObject ?: continue
    val id = p.str("id") ?: continue
    if (id.isBlank() || id.length > 200 || !seen.add(id)) continue
    out += AgentPreset(
      id = id,
      name = p.str("name")?.takeIf { it.isNotBlank() } ?: id,
      description = p.str("description"),
      isDefault = p.bool("isDefault") ?: false,
      broken = p.bool("broken") ?: false,
    )
  }
  return out
}

data class PluginInfo(
  val name: String,
  val displayName: String?,
  val version: String?,
  val enabled: Boolean,
)

/**
 * Parses a plugins/state body. Live shape is {ok, writable, runtime:[{id,
 * name, enabled, phase}]}; items/profiles arrays also accepted. The first
 * NON-EMPTY array among items/runtime/profiles wins (live servers return
 * items:[] alongside a populated runtime).
 * Entry name falls back to id; entries with neither are skipped.
 */
fun parsePluginsState(el: JsonElement?): List<PluginInfo> {
  val arr = (el as? kotlinx.serialization.json.JsonArray)
    ?: (el as? JsonObject)?.let { o ->
      listOf("items", "runtime", "profiles")
        .firstNotNullOfOrNull { k -> (o[k] as? kotlinx.serialization.json.JsonArray)?.takeIf { it.isNotEmpty() } }
    }
    ?: return emptyList()
  return arr.mapNotNull { item ->
    val o = item as? JsonObject ?: return@mapNotNull null
    val name = o.str("name")?.takeIf { it.isNotBlank() }
      ?: o.str("id")?.takeIf { it.isNotBlank() }
      ?: return@mapNotNull null
    PluginInfo(
      name = name,
      displayName = o.str("displayName"),
      version = o.str("version"),
      enabled = o.bool("enabled") ?: false,
    )
  }
}

// ---------------------------------------------------------------------------
// Batch 7h: admin-lite summary parsers (read-only)
// ---------------------------------------------------------------------------

/**
 * Best-effort one-line relay status: enabled/state plus device/client/route
 * array counts, e.g. "enabled · 2 devices". Null when nothing recognizable.
 */
fun parseRelayStatusSummary(el: JsonObject?): String? {
  if (el == null) return null
  val parts = mutableListOf<String>()
  val enabled = el.bool("enabled")
  val state = el.str("state")?.takeIf { it.isNotBlank() } ?: el.str("status")?.takeIf { it.isNotBlank() }
  when {
    enabled != null -> parts += if (enabled) "enabled" else "disabled"
    state != null -> parts += state
  }
  for (key in listOf("devices", "clients", "routes")) {
    val arr = el[key] as? kotlinx.serialization.json.JsonArray ?: continue
    parts += "${arr.size} $key"
  }
  return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/**
 * Best-effort one-line DSH admin identity. Name/version form first
 * ("DSH 1.2.3", "DSH Remote 2.0.0"); otherwise systemd shape
 * ({state, service, running}) → "active · dsh-web.service".
 * Null when nothing recognizable exists.
 */
fun parseDshAdminSummary(el: JsonObject?): String? {
  if (el == null) return null
  val name = el.str("name")?.takeIf { it.isNotBlank() } ?: el.str("appName")?.takeIf { it.isNotBlank() }
  val version = el.str("version")?.takeIf { it.isNotBlank() }
    ?: el.str("dshVersion")?.takeIf { it.isNotBlank() }
    ?: el.lng("version")?.toString()
  if (name != null || version != null) {
    val parts = mutableListOf<String>()
    parts += name ?: "DSH"
    version?.let { parts += it }
    return parts.joinToString(" ")
  }
  var statePart = el.str("state")?.takeIf { it.isNotBlank() }
  if (statePart == null && el.bool("running") == true) statePart = "running"
  if (statePart == null) return null
  val service = el.str("service")?.takeIf { it.isNotBlank() }
  return listOfNotNull(statePart, service).joinToString(" · ")
}

// ---------------------------------------------------------------------------
// Ticket #9: /crash-logs (gateway crash records, defensive)
// ---------------------------------------------------------------------------

/** One source frame of a crash record: `file:line:column` (gateway.js etc.). */
data class CrashFrame(val file: String, val line: Int, val column: Int)

/**
 * One gateway crash record (`safeCrashRecord` on the gateway). Only [at],
 * [component] and [kind] are always present server-side; every other field
 * is optional. [at] is epoch millis (0 when the row carried no usable time —
 * the UI renders a placeholder). Unknown future component/kind values are
 * preserved verbatim; missing/non-string ones fall back to the gateway's own
 * defaults ("gateway" / "fatal").
 */
data class CrashLogEntry(
  val at: Long,
  val component: String,
  val kind: String,
  val exitCode: Int?,
  val signal: String?,
  val code: String?,
  val errorName: String?,
  val attempt: Int?,
  val frames: List<CrashFrame>,
)

/** Supervisor recovery facts from a /crash-logs body (`recovery` object). */
data class CrashRecovery(
  val enabled: Boolean?,
  val supervised: Boolean?,
  val supervisorPid: Int?,
)

/**
 * Parsed GET /crash-logs body: `{schema, recovery, records, upload:{schema,
 * records}}` — [uploadRecords] is the gateway's upload-summary subset
 * (recent records minus startup/manual-stop). Missing/malformed pieces parse
 * to null/empty; nothing throws.
 */
data class CrashLogs(
  val schema: Int?,
  val recovery: CrashRecovery?,
  val records: List<CrashLogEntry>,
  val uploadRecords: List<CrashLogEntry>,
)

/** Parses one crash record row; null for non-object (malformed) rows. */
fun parseCrashLogEntry(el: JsonElement?): CrashLogEntry? {
  val o = el as? JsonObject ?: return null
  val frames = (o["frames"] as? JsonArray)?.mapNotNull { f ->
    val fo = f as? JsonObject ?: return@mapNotNull null
    val file = fo.str("file")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    CrashFrame(file = file, line = fo.int("line") ?: 0, column = fo.int("column") ?: 0)
  } ?: emptyList()
  return CrashLogEntry(
    at = o.lng("at") ?: parseTimeToEpochMs(o["at"]),
    component = o.str("component")?.takeIf { it.isNotBlank() } ?: "gateway",
    kind = o.str("kind")?.takeIf { it.isNotBlank() } ?: "fatal",
    exitCode = o.int("exitCode"),
    signal = o.str("signal")?.takeIf { it.isNotBlank() },
    code = o.str("code")?.takeIf { it.isNotBlank() },
    errorName = o.str("errorName")?.takeIf { it.isNotBlank() },
    attempt = o.int("attempt"),
    frames = frames,
  )
}

private fun crashLogRecordsOf(el: JsonElement?): List<CrashLogEntry> =
  (el as? JsonArray)?.mapNotNull { parseCrashLogEntry(it) } ?: emptyList()

/**
 * Parses a /crash-logs body (a bare records array is also accepted).
 * Malformed rows are skipped individually; a malformed top level yields an
 * empty [CrashLogs] — never throws.
 */
fun parseCrashLogs(el: JsonElement?): CrashLogs {
  if (el is JsonArray) {
    return CrashLogs(schema = null, recovery = null, records = crashLogRecordsOf(el), uploadRecords = emptyList())
  }
  val o = el as? JsonObject ?: return CrashLogs(null, null, emptyList(), emptyList())
  val recovery = o.obj("recovery")?.let {
    CrashRecovery(enabled = it.bool("enabled"), supervised = it.bool("supervised"), supervisorPid = it.int("supervisorPid"))
  }
  return CrashLogs(
    schema = o.int("schema"),
    recovery = recovery,
    records = crashLogRecordsOf(o["records"]),
    uploadRecords = crashLogRecordsOf(o.obj("upload")?.get("records")),
  )
}

// ---------------------------------------------------------------------------
// Projections accessors (values-object receivers; absent/malformed -> null/empty)
// ---------------------------------------------------------------------------

data class TodoItem(val text: String, val done: Boolean)

/** Retained projections.values of a session summary (same object as [SessionSummary.projections]). */
fun SessionSummary.projectionsValues(): JsonObject? = projections

private fun JsonObject?.goalObject(): JsonObject? {
  val g = this?.get("goal") as? JsonObject ?: return null
  return g.obj("goal") ?: g
}

/**
 * Goal objective text from a projections values object. Handles the wire
 * shapes {goal:{objective,...}}, {goal:{goal:{objective,...}}} and a direct
 * {goal:"..."} string; field order objective/text/title/goal, best effort.
 * A bare values object with objective/text (no goal key) is also accepted;
 * the session title is never mistaken for a goal.
 */
fun JsonObject?.goalText(): String? = runCatching {
  val g = this?.get("goal")
  val text = when (g) {
    is JsonObject -> (g.obj("goal") ?: g).let { it.str("objective") ?: it.str("text") ?: it.str("title") ?: it.str("goal") }
    is JsonPrimitive -> if (g.isString) g.content else null
    else -> this?.let { it.str("objective") ?: it.str("text") }
  }
  text?.takeIf { it.isNotBlank() }
}.getOrNull()

/** Goal phase (active/paused/blocked/complete/...) from a projections values object. */
fun JsonObject?.goalPhase(): String? = runCatching {
  goalObject()?.str("phase") ?: goalObject()?.str("status") ?: this?.str("goalPhase")
}.getOrNull()

/** Goal identity for goal.* writes: values.goal.id (wrapped {goal:{...}} unwrapped). */
fun JsonObject?.goalRefId(): String? = runCatching { goalObject()?.str("id") }.getOrNull()

/** Goal revision for goal.* writes: values.goal.revision (numeric or numeric string). */
fun JsonObject?.goalRefRevision(): Long? = runCatching { goalObject()?.lng("revision") }.getOrNull()

/**
 * Todo items from a projections values object: {todos:{items:[...]}} or a
 * bare {todos:[...]} array. Item text from text/content/title; done from
 * done/completed booleans or status "completed"/"done". Absent -> empty list.
 */
fun JsonObject?.todos(): List<TodoItem> = runCatching {
  val t = this?.get("todos") ?: return emptyList()
  val items = (t as? kotlinx.serialization.json.JsonArray)
    ?: (t as? JsonObject)?.get("items") as? kotlinx.serialization.json.JsonArray
    ?: return emptyList()
  items.mapNotNull { el ->
    when (el) {
      is JsonObject -> {
        val status = el.str("status")
        TodoItem(
          text = el.str("text") ?: el.str("content") ?: el.str("title") ?: "",
          done = el.bool("done") ?: el.bool("completed") ?: (status == "completed" || status == "done"),
        )
      }
      is JsonPrimitive -> el.contentOrNull?.let { TodoItem(it, false) }
      else -> null
    }
  }
}.getOrDefault(emptyList())

/** Plan object from a projections values object ({plan:{...}} or {plan:{plan:{...}}}). */
fun JsonObject?.planJson(): JsonObject? = runCatching {
  val p = this?.get("plan") as? JsonObject ?: return null
  p.obj("plan") ?: p
}.getOrNull()

/**
 * Context pressure as a 0..1 fraction from a projections values object.
 * Accepts a bare number (fraction, or percent > 1 which is divided by 100),
 * an object {ratio|percent|value}, or {pressureTokens, contextWindow}.
 * Malformed/absent -> null.
 */
fun JsonObject?.contextPressure(): Double? = runCatching {
  fun scaled(v: Double): Double? = when {
    v.isNaN() || v.isInfinite() || v < 0.0 -> null
    v > 1.0 -> (v / 100.0).coerceIn(0.0, 1.0)
    else -> v
  }
  fun JsonObject.num(name: String): Double? =
    (this[name] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }
  when (val el = this?.get("contextPressure")) {
    is JsonPrimitive -> el.doubleOrNull?.let { scaled(it) } ?: el.content.toDoubleOrNull()?.let { scaled(it) }
    is JsonObject -> {
      el.num("ratio")?.let { return scaled(it) }
      el.num("percent")?.let { return (it / 100.0).coerceIn(0.0, 1.0) }
      el.num("value")?.let { return scaled(it) }
      val used = el.num("pressureTokens")
      val total = el.num("contextWindow")
      if (used != null && total != null && total > 0) (used / total).coerceIn(0.0, 1.0) else null
    }
    else -> null
  }
}.getOrNull()

/**
 * Compact usage summary from tokenUsage/sessionStats numerics in a
 * projections values object, e.g. "in 12k · out 4.5k · turns 3 · steps 9".
 * Null when the host provided no figures.
 */
fun JsonObject?.tokenUsageText(): String? = runCatching {
  fun compact(n: Long): String = when {
    n < 1_000L -> n.toString()
    n < 1_000_000L -> {
      val k = n / 1_000.0
      if (k % 1.0 == 0.0) "${k.toLong()}k" else "${String.format(java.util.Locale.US, "%.1f", k)}k"
    }
    else -> {
      val m = n / 1_000_000.0
      if (m % 1.0 == 0.0) "${m.toLong()}M" else "${String.format(java.util.Locale.US, "%.1f", m)}M"
    }
  }
  val parts = mutableListOf<String>()
  val usage = this?.obj("tokenUsage")
  usage?.lng("inputTokens")?.let { parts += "in ${compact(it)}" }
  usage?.lng("outputTokens")?.let { parts += "out ${compact(it)}" }
  usage?.lng("cacheReadTokens")?.let { parts += "cache ${compact(it)}" }
  val stats = this?.obj("sessionStats")
  stats?.lng("turns")?.let { parts += "turns $it" }
  stats?.lng("steps")?.let { parts += "steps $it" }
  parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}.getOrNull()

// ---------------------------------------------------------------------------
// ChatEvent interpretation helpers (never throw)
// ---------------------------------------------------------------------------

/**
 * Parses user/message, assistant/message and assistant/attempt events into
 * role + blocks. Returns null for other event types. Wire layout:
 * data.message.content, falling back to data.content; role from
 * data.role, data.message.role, or the event type prefix.
 */
fun ChatEvent.parseMessage(): ParsedMessage? {
  if (type != "user/message" && type != "assistant/message" && type != "assistant/attempt") return null
  val msg = data.obj("message")
  val blocksEl = msg?.get("content") ?: data["content"]
  val role = data.str("role") ?: msg?.str("role")
    ?: if (type.startsWith("user")) "user" else "assistant"
  val blocks = (blocksEl as? kotlinx.serialization.json.JsonArray)?.mapNotNull { el -> el.asObj()?.let { parseBlock(it) } }
    ?: emptyList()
  return ParsedMessage(role = role, blocks = blocks)
}

/** Convenience: just the parsed blocks of a message event (empty if not one). */
fun ChatEvent.messageBlocks(): List<ParsedBlock> = parseMessage()?.blocks ?: emptyList()

/** tool/call event -> ParsedBlock.ToolCall, else null. */
fun ChatEvent.toolCall(): ParsedBlock.ToolCall? {
  if (type != "tool/call") return null
  return ParsedBlock.ToolCall(
    name = data.str("name") ?: data.str("toolName") ?: "",
    callId = data.str("callId") ?: data.str("id"),
    argsJson = data["arguments"] ?: data["args"] ?: data["input"] ?: data,
  )
}

/**
 * tool/result event -> ParsedBlock.ToolResult, else null.
 *
 * Result text is extracted from the message envelope when present
 * (data.message.content blocks of type text/tool-result, joined in order),
 * falling back to data.result / data.output / data.message. This is the one
 * correct helper the UI should render from — never hand-read the payload.
 */
fun ChatEvent.toolResult(): ParsedBlock.ToolResult? {
  if (type != "tool/result") return null
  val errEl = data["error"]
  val envelopeBlocks = data.obj("message")?.get("content") as? kotlinx.serialization.json.JsonArray
  val envelopeError = envelopeBlocks?.any { el ->
    val b = el as? JsonObject
    b != null && (b.bool("error") == true || b.bool("ok") == false || b.bool("isError") == true ||
      (b["error"] != null && b["error"] !is kotlinx.serialization.json.JsonNull))
  } ?: false
  val isError = envelopeError ||
    (errEl != null && errEl !is kotlinx.serialization.json.JsonNull) ||
    data.bool("ok") == false || data.bool("isError") == true
  val callId = data.str("callId") ?: data.obj("message")?.obj("source")?.str("callId")
  val envelopeText = envelopeBlocks?.extractResultText()?.takeIf { it.isNotBlank() }
  val resultText = envelopeText
    ?: data["result"]?.extractResultText()?.takeIf { it.isNotBlank() }
    ?: data["output"]?.extractResultText()?.takeIf { it.isNotBlank() }
    ?: data["message"]?.extractResultText()?.takeIf { it.isNotBlank() }
    ?: data.extractResultText()
  return ParsedBlock.ToolResult(
    callId = callId,
    resultText = resultText,
    isError = isError,
  )
}

/**
 * Live reasoning carried by assistant/chunk (legacy block-start /
 * reasoning-delta / block-end deltas) and reasoning-chunks events.
 * The session/reasoning realtime frame carries full baselines instead;
 * see [parseReasoningBlocks].
 */
fun ChatEvent.reasoningDelta(): ReasoningBlock? {
  val turn = data.int("turn") ?: 0
  val step = data.int("step") ?: 0
  return when (type) {
    "assistant/chunk" -> {
      val chunk = data.obj("chunk") ?: return null
      val index = chunk.int("index") ?: 0
      when (chunk.str("type")) {
        "block-start" -> if (chunk.str("blockType") == "reasoning") ReasoningBlock(turn, step, index, "") else null
        "reasoning-delta" -> ReasoningBlock(turn, step, index, chunk.str("text") ?: "")
        "block-end" -> {
          val block = chunk.obj("block")
          if (block?.str("type") == "reasoning") {
            ReasoningBlock(turn, step, index, block.str("text") ?: block.str("content") ?: "")
          } else null
        }
        else -> null
      }
    }
    "reasoning-chunks" -> {
      val texts = (data["texts"] as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { it.primaryText() }?.joinToString("") ?: data.str("text") ?: ""
      ReasoningBlock(turn, step, data.int("index") ?: 0, texts)
    }
    else -> null
  }
}

private fun parseBlock(b: JsonObject): ParsedBlock? = when (b.str("type")) {
  "text" -> ParsedBlock.Text(b.str("text") ?: b.str("content") ?: "")
  "thinking", "reasoning" -> ParsedBlock.Thinking(b.str("text") ?: b.str("content") ?: "")
  // No Code variant in the pinned ParsedBlock contract: code collapses to text.
  "code" -> ParsedBlock.Text(b.str("content") ?: b.str("code") ?: "")
  "image" -> {
    val attachment = b["attachment"]
    val ref = parseAttachmentRef(attachment)
    if (ref != null) ParsedBlock.ImageRef(ref)
    else ParsedBlock.ImageInline(b.str("mediaType") ?: "image/png", b.str("data") ?: "")
  }
  "file" -> ParsedBlock.FileRef(
    ref = parseAttachmentRef(b["attachment"]) ?: AttachmentRef(""),
    name = b.str("name") ?: b.obj("attachment")?.str("name"),
    receiptId = b.str("receiptId"),
  )
  "tool-call" -> ParsedBlock.ToolCall(
    name = b.str("name") ?: b.str("toolName") ?: "",
    callId = b.str("callId") ?: b.str("id"),
    argsJson = b["arguments"] ?: b["args"] ?: b["input"] ?: b,
  )
  "tool-result" -> ParsedBlock.ToolResult(
    callId = b.str("callId"),
    resultText = (b["result"] ?: b["output"] ?: b["content"] ?: b).extractResultText(),
    isError = b.bool("error") == true || b.bool("ok") == false || b.bool("isError") == true,
  )
  else -> {
    val text = b.str("text") ?: b.str("content")
    if (text != null) ParsedBlock.Text(text) else null
  }
}

// ---------------------------------------------------------------------------
// Realtime frame classification (pure)
// ---------------------------------------------------------------------------

/**
 * Classifies one raw frame {rpcId, payload}. Payload types with dedicated
 * variants map to them; host-prefixed types become [RealtimeFrame.HostChanged]; every
 * other payload (session/queue, session/projection, session/subscribed,
 * session/stream-error, ...) becomes [RealtimeFrame.Other] with the raw
 * payload preserved.
 */
fun classifyFrame(rpcId: String?, payload: JsonObject): RealtimeFrame {
  val type = payload.str("type") ?: payload.strLenient("type") ?: ""
  val sessionId = payload.str("sessionId") ?: ""
  return when (type) {
    "session/event" -> RealtimeFrame.SessionEvent(
      sessionId = sessionId,
      rpcId = rpcId,
      event = parseChatEvent(payload["event"]) ?: ChatEvent(0, "", 0, JsonObject(emptyMap())),
      replay = payload.bool("replay") ?: false,
    )
    "session/reasoning" -> RealtimeFrame.Reasoning(
      sessionId = sessionId,
      blocks = parseReasoningBlocks(payload["partialReasoning"]),
    )
    "approval/requested" -> RealtimeFrame.ApprovalRequested(
      rpcId = rpcId ?: payload.str("rpcId") ?: "",
      sessionId = sessionId,
      approvalId = payload.str("approvalId") ?: "",
      toolName = payload.str("toolName") ?: payload.str("name"),
      reason = payload.str("reason"),
    )
    "question/requested" -> RealtimeFrame.QuestionRequested(
      rpcId = rpcId ?: payload.str("rpcId") ?: "",
      sessionId = sessionId,
      questions = parsePendingQuestions(payload["questions"]),
    )
    "approval/resolved" -> RealtimeFrame.ApprovalResolved(
      sessionId = sessionId,
      approvalId = payload.str("approvalId") ?: "",
    )
    "question/resolved" -> RealtimeFrame.QuestionResolved(
      sessionId = sessionId,
      questionRpcId = payload.str("questionRpcId") ?: payload.str("rpcId"),
    )
    else -> if (type.startsWith("host/")) RealtimeFrame.HostChanged(type, payload)
    else RealtimeFrame.Other(type, payload, rpcId)
  }
}

private fun parsePendingQuestions(el: JsonElement?): List<PendingQuestion> {
  val arr = el as? kotlinx.serialization.json.JsonArray ?: return emptyList()
  return arr.mapNotNull { item ->
    val q = item.asObj() ?: return@mapNotNull null
    val options = (q["options"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { optEl ->
      val o = optEl.asObj() ?: return@mapNotNull null
      QuestionOption(label = o.str("label") ?: o.primaryText() ?: "", description = o.str("description"))
    } ?: emptyList()
    PendingQuestion(
      id = q.str("id") ?: "",
      question = q.str("question") ?: "",
      header = q.str("header"),
      multiSelect = q.bool("multiSelect") ?: false,
      options = options,
    )
  }
}

// ---------------------------------------------------------------------------
// Ticket #10: session compaction status -> one human line (defensive)
// ---------------------------------------------------------------------------

private fun compactionStateWord(raw: String?): String? =
  raw?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')?.takeIf { it.isNotBlank() }

private fun compactionIsDoneWord(w: String?): Boolean =
  w == "complete" || w == "completed" || w == "done" || w == "finished"

private fun compactionIsNoneWord(w: String?): Boolean =
  w == "none" || w == "idle" || w == "not_scheduled" || w == "notscheduled" || w == "inactive"

private fun compactionIsRunningWord(w: String?): Boolean =
  w == "running" || w == "active" || w == "in_progress" || w == "inprogress" || w == "started"

private fun compactionIsScheduledWord(w: String?): Boolean =
  w == "scheduled" || w == "pending" || w == "queued" || w == "planned"

private fun compactionIsFailedWord(w: String?): Boolean =
  w == "failed" || w == "failure" || w == "error" || w == "errored"

private fun formatCompactionTime(epochMs: Long): String? {
  if (epochMs <= 0L) return null
  return try {
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
    fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
    fmt.format(java.util.Date(epochMs))
  } catch (_: Exception) {
    null
  }
}

/**
 * Maps a `session.getCompactionStatus` payload (or the web command-status
 * operation shape) to one line like `Compaction: scheduled in 3 steps`.
 * Accepts wrapper objects (`operation`/`compact`/`compaction`), bare state
 * strings, and the various field spellings the host/web client use.
 * Missing/malformed input degrades to `Compaction: unknown` — never throws,
 * never fabricates a time or count.
 */
fun compactionStatusText(el: JsonElement?): String {
  var node: JsonElement? = el
  if (node is JsonObject) {
    val rootObj: JsonObject = node
    for (key in listOf("operation", "compact", "compaction")) {
      val inner = rootObj.obj(key)
      if (inner != null) { node = inner; break }
    }
  }
  if (node is JsonPrimitive && node.isString) {
    val w = compactionStateWord(node.content)
    return when {
      compactionIsNoneWord(w) -> "Compaction: none"
      compactionIsRunningWord(w) -> "Compaction: running"
      compactionIsDoneWord(w) -> "Compaction: done"
      compactionIsScheduledWord(w) -> "Compaction: scheduled"
      compactionIsFailedWord(w) -> "Compaction: failed"
      else -> "Compaction: unknown"
    }
  }
  val o = node as? JsonObject ?: return "Compaction: unknown"
  val phase = compactionStateWord(o.str("phase") ?: o.str("state") ?: o.str("status"))
  val active = o.bool("active")
  val steps = listOf("stepsUntilCompaction", "scheduledInSteps", "stepsUntil")
    .firstNotNullOfOrNull { k -> o.int(k)?.takeIf { it >= 0 } }
  val doneAtMs = listOf("completedAt", "finishedAt", "lastCompactedAt")
    .firstNotNullOfOrNull { k -> parseTimeToEpochMs(o[k]).takeIf { it > 0L } }

  // Failed beats everything else that carries a phase.
  if (compactionIsFailedWord(phase)) {
    val msg = o.str("message")?.trim()?.takeIf { it.isNotBlank() }
    return if (msg != null) "Compaction: failed — $msg" else "Compaction: failed"
  }
  // Interrupted reads as unknown (matches the web client's placeholder).
  if (phase == "interrupted" || phase == "aborted" || phase == "cancelled" || phase == "canceled") {
    return "Compaction: unknown"
  }
  // Running: an explicitly active operation, or a running phase.
  if (active == true || compactionIsRunningWord(phase)) return "Compaction: running"
  // Done: explicit done wording, or a completion timestamp with no live state.
  if (compactionIsDoneWord(phase) || (doneAtMs != null && (phase == null || compactionIsDoneWord(phase)))) {
    val at = doneAtMs?.let { formatCompactionTime(it) }
    return if (at != null) "Compaction: done at $at UTC" else "Compaction: done"
  }
  if (doneAtMs != null && phase == null && steps == null && active == null) {
    val at = formatCompactionTime(doneAtMs)
    return if (at != null) "Compaction: done at $at UTC" else "Compaction: done"
  }
  // Scheduled: a step count, or scheduled/pending wording.
  if (steps != null) {
    return if (steps == 1) "Compaction: scheduled in 1 step" else "Compaction: scheduled in $steps steps"
  }
  if (compactionIsScheduledWord(phase)) return "Compaction: scheduled"
  // None: explicit none wording, or an inactive operation with nothing else.
  if (compactionIsNoneWord(phase)) return "Compaction: none"
  if (active == false) return "Compaction: none"
  return "Compaction: unknown"
}

// ---------------------------------------------------------------------------
// Ticket #11: /remote/api/command + command-status (async operations)
// ---------------------------------------------------------------------------

/** One async command operation (`operation` or legacy `compact` object). */
data class CommandOperation(
  val id: String?,
  val startedAt: Long?,
  val active: Boolean?,
  val phase: String?,
  val executed: Boolean?,
  val message: String?,
  val command: String?,
)

/** Parsed POST /remote/api/command response. */
data class CommandSubmitResult(
  val ok: Boolean,
  val executed: Boolean?,
  val accepted: Boolean,
  val operation: CommandOperation?,
)

/** Parses one operation object; null for non-object input. */
fun parseCommandOperation(el: JsonElement?): CommandOperation? {
  val o = el as? JsonObject ?: return null
  return CommandOperation(
    id = o.str("id")?.takeIf { it.isNotBlank() },
    startedAt = o.lng("startedAt"),
    active = o.bool("active"),
    phase = o.str("phase"),
    executed = o.bool("executed"),
    message = o.str("message")?.trim()?.takeIf { it.isNotBlank() },
    command = o.str("command")?.trim()?.takeIf { it.isNotBlank() },
  )
}

private fun commandOperationOf(o: JsonObject): CommandOperation? =
  parseCommandOperation(o["operation"]) ?: parseCommandOperation(o["compact"])

/** Parses a command submit response; missing fields degrade to null/false. */
fun parseCommandSubmit(el: JsonElement?): CommandSubmitResult {
  val o = el as? JsonObject
    ?: return CommandSubmitResult(ok = false, executed = null, accepted = false, operation = null)
  return CommandSubmitResult(
    ok = o.bool("ok") == true,
    executed = o.bool("executed"),
    accepted = o.bool("accepted") == true,
    operation = commandOperationOf(o),
  )
}

/** Parses a command-status response body; null when no operation is present. */
fun parseCommandStatus(el: JsonElement?): CommandOperation? {
  val o = el as? JsonObject ?: return null
  return commandOperationOf(o)
}

/** Normalized lifecycle phase of one command operation. */
enum class CommandPhase {
  PENDING, RUNNING, COMPLETED, FAILED, UNKNOWN;

  fun isTerminal(): Boolean = this == COMPLETED || this == FAILED
}

/** Poll-loop decision for one status reading. */
enum class PollDecision { RETRY, STOP }

/** The verdict for one polled operation: its phase and whether to keep polling. */
data class CommandVerdict(val phase: CommandPhase, val decision: PollDecision)

private fun commandPhaseWord(raw: String?): String? =
  raw?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')?.takeIf { it.isNotBlank() }

/**
 * Maps one polled operation to a verdict. Identity is checked first: an
 * operation that is not the one we submitted (id mismatch, or startedAt
 * mismatch for id-less compact operations) is UNKNOWN/STOP — another
 * operation's terminal state must never be reported as ours.
 * `executed == false` dominates as FAILED.
 */
fun verdictFor(op: CommandOperation?, expectedId: String?, expectedStartedAt: Long?): CommandVerdict {
  if (op == null) return CommandVerdict(CommandPhase.UNKNOWN, PollDecision.STOP)
  val identityMismatch = when {
    expectedId != null && op.id != null -> op.id != expectedId
    expectedId != null -> false
    expectedStartedAt != null && op.id == null -> op.startedAt != expectedStartedAt
    else -> false
  }
  if (identityMismatch) return CommandVerdict(CommandPhase.UNKNOWN, PollDecision.STOP)
  if (op.executed == false) return CommandVerdict(CommandPhase.FAILED, PollDecision.STOP)
  return when (commandPhaseWord(op.phase)) {
    "pending", "queued", "waiting" -> CommandVerdict(CommandPhase.PENDING, PollDecision.RETRY)
    "running", "in_progress", "inprogress", "active", "started", "executing" ->
      CommandVerdict(CommandPhase.RUNNING, PollDecision.RETRY)
    "complete", "completed", "done", "finished", "success", "succeeded", "ok" ->
      CommandVerdict(CommandPhase.COMPLETED, PollDecision.STOP)
    "failed", "failure", "error", "errored" ->
      CommandVerdict(CommandPhase.FAILED, PollDecision.STOP)
    null -> when (op.active) {
      true -> CommandVerdict(CommandPhase.RUNNING, PollDecision.RETRY)
      else -> CommandVerdict(CommandPhase.UNKNOWN, PollDecision.STOP)
    }
    else -> when (op.active) {
      true -> CommandVerdict(CommandPhase.UNKNOWN, PollDecision.RETRY)
      else -> CommandVerdict(CommandPhase.UNKNOWN, PollDecision.STOP)
    }
  }
}

/** Bounded backoff for command-status polling: 250ms doubling, capped. */
const val COMMAND_POLL_MAX_DELAY_MS = 2_000L
const val COMMAND_POLL_MAX_ATTEMPTS = 24
const val COMMAND_POLL_MAX_DURATION_MS = 180_000L

fun commandPollDelayMs(attempt: Int): Long {
  val a = attempt.coerceAtLeast(0)
  val shifted = 250L shl minOf(a, 10)
  return minOf(shifted, COMMAND_POLL_MAX_DELAY_MS)
}

/** One-line chat outcome entry for a finished (or timed-out) command. */
fun commandOutcomeText(
  command: String,
  phase: CommandPhase,
  message: String?,
  timedOut: Boolean = false,
): String {
  if (timedOut) {
    return "Command accepted but outcome not confirmed: $command (still running when polling stopped; the command was not re-sent)"
  }
  val suffix = message?.trim()?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""
  return when (phase) {
    CommandPhase.COMPLETED -> "Command completed: $command$suffix"
    CommandPhase.FAILED -> "Command failed: $command$suffix"
    else -> "Command outcome unknown: $command"
  }
}

/** Compaction line from a parsed command-status operation (web parity: compaction rides command-status). */
fun compactionStatusText(op: CommandOperation?): String {
  if (op == null) return "Compaction: unknown"
  val obj = buildJsonObject {
    op.active?.let { put("active", it) }
    op.phase?.let { put("phase", it) }
    op.message?.let { put("message", it) }
    op.startedAt?.let { put("startedAt", it) }
    op.executed?.let { put("executed", it) }
  }
  return compactionStatusText(obj)
}
