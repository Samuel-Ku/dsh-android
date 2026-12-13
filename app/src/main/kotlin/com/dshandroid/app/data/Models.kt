package com.dshandroid.app.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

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
)

/**
 * One row of session.list. [title] comes ONLY from projections.values.title
 * (there is no top-level title on the wire). [parentSessionId] is a trailing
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
)

data class Workspace(val workspaceId: String, val path: String)

/** session.history value, reduced to what the phone UI renders. */
data class HistoryPage(
  val events: List<ChatEvent>,
  val hasMore: Boolean,
  val partialReasoning: List<ReasoningBlock>,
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
  val era = Math.floorDiv(y, 400).toLong()
  val yoe = (y - era * 400).toLong()
  val mp = ((m + 9) % 12).toLong()
  val doy = (153L * mp + 2L) / 5L + d - 1L
  val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
  return era * 146_097L + doe - 719_468L
}

// ---------------------------------------------------------------------------
// Entity parsing (pure, unit-testable)
// ---------------------------------------------------------------------------

/** Parses one session.list item; null when it has no usable session id. */
fun parseSessionSummary(item: JsonObject): SessionSummary? {
  val sessionId = item.str("sessionId") ?: item.str("id") ?: return null
  val titleEl = item.obj("projections")?.obj("values")?.get("title")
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

/** tool/result event -> ParsedBlock.ToolResult, else null. */
fun ChatEvent.toolResult(): ParsedBlock.ToolResult? {
  if (type != "tool/result") return null
  val errEl = data["error"]
  val isError = (errEl != null && errEl !is kotlinx.serialization.json.JsonNull) ||
    data.bool("ok") == false || data.bool("isError") == true
  val callId = data.str("callId") ?: data.obj("message")?.obj("source")?.str("callId")
  return ParsedBlock.ToolResult(
    callId = callId,
    resultText = (data["result"] ?: data["output"] ?: data["message"] ?: data).stringify(),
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
    resultText = (b["result"] ?: b["output"] ?: b["content"] ?: b).stringify(),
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
