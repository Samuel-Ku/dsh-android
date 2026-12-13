package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One durable-write operation tracked across process death. */
data class OpRecord(
  val id: String,
  val scope: String,
  val intent: String,
  val method: String,
  val sessionId: String,
  val createdAt: Long,
  val phase: String,
  val receiptMissing: Boolean = false,
)

/** Parses one ops.jsonl line object; null when structurally unusable. */
fun parseOpRecord(obj: JsonObject?): OpRecord? {
  if (obj == null) return null
  fun str(k: String) = (obj[k] as? kotlinx.serialization.json.JsonPrimitive)
    ?.takeIf { it.isString }?.content
  fun lng(k: String) = (obj[k] as? kotlinx.serialization.json.JsonPrimitive)?.let {
    it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.content.toLongOrNull()
  }
  val id = str("id")?.takeIf { it.isNotBlank() } ?: return null
  return OpRecord(
    id = id,
    scope = str("scope") ?: "",
    intent = str("intent") ?: "",
    method = str("method") ?: "",
    sessionId = str("sessionId") ?: "",
    createdAt = lng("createdAt") ?: 0L,
    phase = str("phase") ?: "",
    receiptMissing = (obj["receiptMissing"] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull ?: false,
  )
}

/**
 * Append-style journal of in-flight durable-write operations:
 * `dir/ops.jsonl`, one JSON object per line
 * {id,scope,intent,method,sessionId,createdAt,phase,receiptMissing}.
 *
 * Purpose: a write whose acknowledgement was lost (network drop, process
 * death) must be recoverable by GET-only polling instead of blind re-POST
 * (which could duplicate the mutation). Rows live here until the operation
 * settles (complete/rejected), the user dismisses an unconfirmed row, or it
 * ages out.
 *
 * Pure JVM, same pattern as [SessionCache]/[ApprovalJournal]: single lock,
 * atomic tmp+rename rewrites, corrupt lines skipped, IO failures swallowed.
 * The file is capped at [MAX_RECORDS] rows (newest kept).
 */
class OperationsJournal(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "ops.jsonl")

  /**
   * Active records at [now]: created within the last 24h, at most
   * [MAX_RECORDS], ordered oldest → newest (by createdAt).
   */
  fun loadActive(now: Long): List<OpRecord> = synchronized(lock) {
    val cutoff = now - ACTIVE_WINDOW_MS
    readAll()
      .filter { it.createdAt >= cutoff }
      .sortedBy { it.createdAt }
      .takeLast(MAX_RECORDS)
  }

  /** Inserts or replaces (by id) a record; file trimmed to the newest [MAX_RECORDS]. */
  fun put(r: OpRecord) {
    synchronized(lock) {
      try {
        val merged = readAll().filter { it.id != r.id } + r
        val trimmed = merged.sortedBy { it.createdAt }.takeLast(MAX_RECORDS)
        dir.mkdirs()
        writeAtomically(trimmed.joinToString("") { recordToLine(it) })
      } catch (_: Exception) {
        // Journal failures must never crash the caller.
      }
    }
  }

  /** Removes a record (settled or dismissed). No-op when absent. */
  fun forget(id: String) {
    synchronized(lock) {
      try {
        if (!file.isFile) return@synchronized
        val kept = readAll().filter { it.id != id }
        writeAtomically(kept.joinToString("") { recordToLine(it) })
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** Marks a record phase="unknown", optionally flagging a missing receipt. */
  fun markUnknown(id: String, receiptMissing: Boolean) {
    synchronized(lock) {
      try {
        if (!file.isFile) return@synchronized
        val updated = readAll().map { rec ->
          if (rec.id == id) rec.copy(phase = "unknown", receiptMissing = receiptMissing) else rec
        }
        writeAtomically(updated.joinToString("") { recordToLine(it) })
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  private fun readAll(): List<OpRecord> {
    val f = file
    if (!f.isFile) return emptyList()
    val out = mutableListOf<OpRecord>()
    try {
      f.forEachLine { line ->
        val t = line.trim()
        if (t.isEmpty()) return@forEachLine
        val el = runCatching { json.parseToJsonElement(t) }.getOrNull() as? JsonObject ?: return@forEachLine
        parseOpRecord(el)?.let { out += it }
      }
    } catch (_: Exception) {
      // Partial read: keep what parsed.
    }
    return out
  }

  private fun recordToLine(r: OpRecord): String {
    val obj = buildJsonObject {
      put("id", r.id)
      put("scope", r.scope)
      put("intent", r.intent)
      put("method", r.method)
      put("sessionId", r.sessionId)
      put("createdAt", r.createdAt)
      put("phase", r.phase)
      put("receiptMissing", r.receiptMissing)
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
    /** Max journal rows kept on disk (newest kept). */
    const val MAX_RECORDS: Int = 100

    /** Active window: records older than 24h are treated as settled history. */
    const val ACTIVE_WINDOW_MS: Long = 24L * 60L * 60L * 1000L
  }
}
