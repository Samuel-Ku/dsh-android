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

/** One queued composer message awaiting exactly-once delivery. */
data class OutboxEntry(
  val id: String,
  val sessionId: String,
  val text: String,
  val createdAt: Long,
)

/** Parses one outbox.jsonl line; null when id/sessionId/text is blank or malformed. */
fun parseOutboxEntry(obj: JsonObject?): OutboxEntry? {
  if (obj == null) return null
  fun str(k: String) = (obj[k] as? kotlinx.serialization.json.JsonPrimitive)
    ?.takeIf { it.isString }?.content
  val id = str("id")?.takeIf { it.isNotBlank() } ?: return null
  val sessionId = str("sessionId")?.takeIf { it.isNotBlank() } ?: return null
  val text = str("text")?.takeIf { it.isNotBlank() } ?: return null
  val createdAt = (obj["createdAt"] as? kotlinx.serialization.json.JsonPrimitive)?.let {
    it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.content.toLongOrNull()
  } ?: 0L
  return OutboxEntry(id = id, sessionId = sessionId, text = text, createdAt = createdAt)
}

/**
 * Durable composer outbox: `dir/outbox.jsonl`, one JSON object per line
 * {id,sessionId,text,createdAt}. Messages are queued here before delivery so
 * a failed send can be retried exactly once instead of being lost or
 * duplicated.
 *
 * Pure JVM (same pattern as [SessionCache]): synchronized, atomic
 * tmp+rename rewrites, corrupt/blank-field lines skipped on load, IO
 * failures swallowed. [append] refuses (returns false) at [MAX_ENTRIES] —
 * queued user text is never silently dropped to make room; the caller must
 * surface the refusal instead.
 */
class OutboxStore(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "outbox.jsonl")

  /** Queued entries, oldest first; at most [MAX_ENTRIES] (newest kept). */
  fun load(): List<OutboxEntry> = synchronized(lock) {
    readAll().takeLast(MAX_ENTRIES)
  }

  /**
   * Queues [entry]. Returns false without queuing when the entry is invalid
   * (blank id/sessionId/text), the outbox is full ([MAX_ENTRIES]), or the
   * write fails — queued text is never dropped to make room.
   */
  fun append(entry: OutboxEntry): Boolean = synchronized(lock) {
    if (entry.id.isBlank() || entry.sessionId.isBlank() || entry.text.isBlank()) return@synchronized false
    try {
      val current = readAll()
      if (current.size >= MAX_ENTRIES) return@synchronized false
      dir.mkdirs()
      writeAtomically((current + entry).joinToString("") { entryToLine(it) })
      true
    } catch (_: Exception) {
      false
    }
  }

  /** Removes one entry by id. */
  fun remove(id: String) {
    synchronized(lock) {
      try {
        if (!file.isFile) return@synchronized
        writeAtomically(readAll().filter { it.id != id }.joinToString("") { entryToLine(it) })
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** Removes all queued entries for [sessionId]; other sessions untouched. */
  fun clearSession(sessionId: String) {
    synchronized(lock) {
      try {
        if (!file.isFile) return@synchronized
        writeAtomically(readAll().filter { it.sessionId != sessionId }.joinToString("") { entryToLine(it) })
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** Number of queued (valid) entries. */
  fun size(): Int = synchronized(lock) { readAll().size }

  private fun readAll(): List<OutboxEntry> {
    val f = file
    if (!f.isFile) return emptyList()
    val out = mutableListOf<OutboxEntry>()
    try {
      f.forEachLine { line ->
        val t = line.trim()
        if (t.isEmpty()) return@forEachLine
        val el = runCatching { json.parseToJsonElement(t) }.getOrNull() as? JsonObject ?: return@forEachLine
        parseOutboxEntry(el)?.let { out += it }
      }
    } catch (_: Exception) {
      // Partial read: keep what parsed.
    }
    return out
  }

  private fun entryToLine(e: OutboxEntry): String {
    val obj = buildJsonObject {
      put("id", e.id)
      put("sessionId", e.sessionId)
      put("text", e.text)
      put("createdAt", e.createdAt)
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
    /** Max queued entries; appends beyond this are refused, never evicting queued text. */
    const val MAX_ENTRIES: Int = 100
  }
}
