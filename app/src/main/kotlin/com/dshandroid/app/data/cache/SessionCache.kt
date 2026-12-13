package com.dshandroid.app.data.cache

import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.SessionSummary
import com.dshandroid.app.data.parseChatEvent
import com.dshandroid.app.data.parseSessionSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * On-device cache for session lists and per-session event history.
 *
 * Pure JVM (java.io.File + kotlinx.serialization only, no Android imports) so
 * the whole cache unit-tests on the JVM. This deliberately replaces Room for
 * v1: append-only JSONL per session is simpler and debuggable.
 *
 * Storage format:
 * - Events: `dir/events/<sanitizedSessionId>.jsonl`, one JSON object per line
 *   `{"seq":N,"type":"...","time":N,"data":{...}}` (numbers as numbers).
 *   Reading reuses [parseChatEvent]; writing mirrors the same shape.
 * - Sessions: `dir/sessions.json`, a JSON array reconstructed so the existing
 *   [parseSessionSummary] works unchanged — each item carries
 *   {sessionId,cwd,workspaceId,running,blank,origin,parentSessionId,createdAt,
 *   updatedAt, projections:{values:{...}}}. The values object contains the
 *   full retained projections when present (title plus goal/todos/plan/…),
 *   otherwise just {title} — a superset of the minimal shape, same parsing.
 *
 * Tradeoffs vs Room/SQLite:
 * - Wins: zero schema/migration machinery, files are inspectable with
 *   cat/grep, corruption blast radius is one session file, appends are
 *   sequential writes, implementation is ~200 auditable lines.
 * - Costs: every append rewrites the session file (bounded: 2000 lines,
 *   typically a few hundred KB — fine for a phone cache), no indexed queries
 *   (seq scans are O(n) with n ≤ 2000), no cross-file transactions between
 *   the events file and sessions.json, dedupe is in-memory.
 *
 * Failure policy: the cache must never crash the UI. IO failures are
 * swallowed silently; loads degrade to empty/partial results.
 * All public methods are thread-safe via a single lock.
 */
class SessionCache(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }

  private val eventsDir: File get() = File(dir, "events")
  private val sessionsFile: File get() = File(dir, "sessions.json")

  /**
   * Loads cached events for [sessionId]: bad lines skipped, deduped by seq
   * (first occurrence wins), sorted by seq, last [limit] kept.
   * Missing file/dir -> empty list.
   */
  fun loadEvents(sessionId: String, limit: Int = 500): List<ChatEvent> = synchronized(lock) {
    val file = eventFile(sessionId)
    if (!file.isFile) return@synchronized emptyList()
    val parsed = readEventsFile(file)
    parsed.takeLast(limit.coerceAtLeast(0))
  }

  /**
   * Appends [events] for [sessionId], deduped by seq against what is already
   * stored (and within the batch, first win), trimmed to the last
   * [MAX_EVENTS_PER_SESSION] by seq. No-op for an empty list. Creates
   * directories lazily. IO failures are swallowed.
   */
  fun appendEvents(sessionId: String, events: List<ChatEvent>) {
    if (events.isEmpty()) return
    synchronized(lock) {
      try {
        val file = eventFile(sessionId)
        val existing = if (file.isFile) readEventsFile(file) else emptyList()
        val bySeq = LinkedHashMap<Long, ChatEvent>()
        for (e in existing) bySeq.putIfAbsent(e.seq, e)
        for (e in events) bySeq.putIfAbsent(e.seq, e)
        val merged = bySeq.values.sortedBy { it.seq }.takeLast(MAX_EVENTS_PER_SESSION)
        eventsDir.mkdirs()
        writeTextAtomically(file, merged.joinToString("") { eventToLine(it) })
      } catch (_: Exception) {
        // Cache failures must never crash the UI.
      }
    }
  }

  /** Persists the session list (see class KDoc for the on-disk shape). */
  fun saveSessions(sessions: List<SessionSummary>) {
    synchronized(lock) {
      try {
        dir.mkdirs()
        val root = buildJsonArray {
          for (s in sessions) {
            add(buildJsonObject {
              put("sessionId", s.sessionId)
              s.cwd?.let { put("cwd", it) }
              s.workspaceId?.let { put("workspaceId", it) }
              put("running", s.running)
              put("blank", s.blank)
              s.origin?.let { put("origin", it) }
              s.parentSessionId?.let { put("parentSessionId", it) }
              put("createdAt", s.createdAt)
              put("updatedAt", s.updatedAt)
              val values = s.projections ?: buildJsonObject { put("title", s.title) }
              put("projections", buildJsonObject { put("values", values) })
            })
          }
        }
        writeTextAtomically(sessionsFile, root.toString())
      } catch (_: Exception) {
        // Cache failures must never crash the UI.
      }
    }
  }

  /** Loads the cached session list; empty on missing/corrupt storage. */
  fun loadSessions(): List<SessionSummary> = synchronized(lock) {
    try {
      val file = sessionsFile
      if (!file.isFile) return@synchronized emptyList()
      val root = json.parseToJsonElement(file.readText())
      val arr = root as? JsonArray ?: return@synchronized emptyList()
      arr.mapNotNull { el -> (el as? JsonObject)?.let { parseSessionSummary(it) } }
    } catch (_: Exception) {
      emptyList()
    }
  }

  /** Deletes cached events for one session. */
  fun clearSession(sessionId: String) {
    synchronized(lock) {
      try {
        eventFile(sessionId).delete()
      } catch (_: Exception) {
        // Cache failures must never crash the UI.
      }
    }
  }

  /** Deletes all cached data (events and sessions). Directories recreate lazily. */
  fun clearAll() {
    synchronized(lock) {
      try {
        dir.deleteRecursively()
      } catch (_: Exception) {
        // Cache failures must never crash the UI.
      }
    }
  }

  // -- internals ---------------------------------------------------------------

  private fun eventFile(sessionId: String): File = File(eventsDir, sanitize(sessionId) + ".jsonl")

  private fun readEventsFile(file: File): List<ChatEvent> {
    val bySeq = LinkedHashMap<Long, ChatEvent>()
    try {
      file.forEachLine { line ->
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return@forEachLine
        val el = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return@forEachLine
        // Cache lines must at least carry a type; anything else is corruption, skip it.
        val ev = parseChatEvent(el)?.takeIf { it.type.isNotBlank() } ?: return@forEachLine
        bySeq.putIfAbsent(ev.seq, ev)
      }
    } catch (_: Exception) {
      // Partial read: keep whatever was parsed before the failure.
    }
    return bySeq.values.sortedBy { it.seq }
  }

  private fun eventToLine(e: ChatEvent): String {
    val obj = buildJsonObject {
      put("seq", e.seq)
      put("type", e.type)
      put("time", e.time)
      put("data", e.data)
    }
    return obj.toString() + "\n"
  }

  /** Writes [content] to a sibling tmp file then moves it over [target]. */
  private fun writeTextAtomically(target: File, content: String) {
    val tmp = File(target.parentFile, target.name + ".tmp")
    tmp.writeText(content)
    try {
      Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: Exception) {
      Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
  }

  companion object {
    /** Hard cap of cached event lines per session (oldest dropped). */
    const val MAX_EVENTS_PER_SESSION: Int = 2000

    /** Maps any session id to a safe single file-name segment. */
    fun sanitize(sessionId: String): String {
      val cleaned = sessionId.map { c ->
        if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-') c else '_'
      }.joinToString("")
      return cleaned.ifBlank { "_" }
    }
  }
}
