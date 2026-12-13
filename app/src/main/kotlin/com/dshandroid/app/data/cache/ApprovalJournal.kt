package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One durable approval audit entry (asked/decided/outcome). */
data class ApprovalRecord(
  val ts: Long,
  val sessionId: String,
  val kind: String,
  val toolName: String?,
  val outcome: String,
  val detail: String?,
)

/** Parses one approvals.jsonl line object; null when structurally unusable. */
fun parseApprovalRecord(obj: JsonObject?): ApprovalRecord? {
  if (obj == null) return null
  val sessionId = (obj["sessionId"] as? kotlinx.serialization.json.JsonPrimitive)
    ?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: return null
  fun str(k: String) = (obj[k] as? kotlinx.serialization.json.JsonPrimitive)
    ?.takeIf { it.isString }?.content
  fun lng(k: String) = (obj[k] as? kotlinx.serialization.json.JsonPrimitive)?.let {
    it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.content.toLongOrNull()
  }
  return ApprovalRecord(
    ts = lng("ts") ?: 0L,
    sessionId = sessionId,
    kind = str("kind") ?: "",
    toolName = str("toolName"),
    outcome = str("outcome") ?: "",
    detail = str("detail"),
  )
}

/**
 * Append-only approval audit journal: `dir/approvals.jsonl`, one JSON object
 * per line {ts,sessionId,kind,toolName,outcome,detail}. Pure JVM, same
 * pattern as [SessionCache]: single lock, cap [MAX_RECORDS] (oldest dropped),
 * tmp+rename rewrites, corrupt lines skipped on load, IO failures swallowed
 * (an audit write must never crash or block the approval flow).
 *
 * No dedupe: identical decisions are distinct audit facts and are kept.
 */
class ApprovalJournal(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "approvals.jsonl")

  /** Appends one record, trimming to the newest [MAX_RECORDS]. */
  fun append(r: ApprovalRecord) {
    synchronized(lock) {
      try {
        val merged = (readAll() + r).takeLast(MAX_RECORDS)
        dir.mkdirs()
        writeAtomically(merged.joinToString("") { recordToLine(it) })
      } catch (_: Exception) {
        // Audit failures must never crash the approval flow.
      }
    }
  }

  /** Newest-first records, at most [limit]. */
  fun load(limit: Int = 100): List<ApprovalRecord> = synchronized(lock) {
    readAll().asReversed().take(limit.coerceAtLeast(0))
  }

  /** Deletes the journal file. */
  fun clear() {
    synchronized(lock) {
      try {
        file.delete()
      } catch (_: Exception) {
        // Swallowed: clearing is best-effort.
      }
    }
  }

  private fun readAll(): List<ApprovalRecord> {
    val f = file
    if (!f.isFile) return emptyList()
    val out = mutableListOf<ApprovalRecord>()
    try {
      f.forEachLine { line ->
        val t = line.trim()
        if (t.isEmpty()) return@forEachLine
        val el = runCatching { json.parseToJsonElement(t) }.getOrNull() as? JsonObject ?: return@forEachLine
        parseApprovalRecord(el)?.let { out += it }
      }
    } catch (_: Exception) {
      // Partial read: keep what parsed.
    }
    return out
  }

  private fun recordToLine(r: ApprovalRecord): String {
    val obj = buildJsonObject {
      put("ts", r.ts)
      put("sessionId", r.sessionId)
      put("kind", r.kind)
      r.toolName?.let { put("toolName", it) }
      put("outcome", r.outcome)
      r.detail?.let { put("detail", it) }
    }
    return obj.toString() + "\n"
  }

  private fun writeAtomically(content: String) {
    val tmp = File(dir, file.name + ".tmp")
    tmp.writeText(content)
    try {
      Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: Exception) {
      Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
  }

  companion object {
    /** Hard cap of journal lines (oldest dropped). */
    const val MAX_RECORDS: Int = 500
  }
}
