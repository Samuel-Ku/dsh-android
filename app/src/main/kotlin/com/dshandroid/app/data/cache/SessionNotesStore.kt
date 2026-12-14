package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File

/** One device-local session note (backlog B11). */
data class SessionNote(
  val text: String,
  val updatedAt: Long = 0L,
)

/**
 * Persists per-session notes as `dir/session-notes.json`
 * ({sessionId: {text, updatedAt}}). Pure JVM, same pattern as
 * [ComposerPrefsStore]: synchronized, atomic tmp+rename writes, IO failures
 * swallowed on save; [load] falls back to no note when the file is
 * missing/corrupt. Saving a blank text deletes the entry.
 *
 * Notes are device-local by design: the reference gateway has no per-session
 * notes backend (its `modal-notes` is the update/release-notes dialog, and
 * `device-notes.json` holds server-profile aliases), so a local store is the
 * narrowest faithful transport.
 */
class SessionNotesStore(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "session-notes.json")

  fun load(sessionId: String): SessionNote? = synchronized(lock) {
    loadAllLocked()[sessionId]
  }

  fun save(sessionId: String, text: String, updatedAt: Long = System.currentTimeMillis()) {
    if (sessionId.isBlank()) return
    synchronized(lock) {
      val all = loadAllLocked().toMutableMap()
      // Cap the store so a long-lived install cannot grow without bound.
      if (text.isBlank()) {
        all.remove(sessionId)
      } else {
        if (sessionId !in all && all.size >= MAX_NOTES) {
          val oldest = all.entries.minByOrNull { it.value.updatedAt }?.key
          if (oldest != null) all.remove(oldest)
        }
        all[sessionId] = SessionNote(text = text, updatedAt = updatedAt)
      }
      writeLocked(all)
    }
  }

  private fun loadAllLocked(): Map<String, SessionNote> {
    return try {
      val f = file
      if (!f.isFile) return emptyMap()
      val root = runCatching { json.parseToJsonElement(f.readText()) }.getOrNull() as? JsonObject
        ?: return emptyMap()
      val out = mutableMapOf<String, SessionNote>()
      for ((sessionId, el) in root) {
        val o = el as? JsonObject ?: continue
        val text = (o["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
        val updatedAt = (o["updatedAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
        out[sessionId] = SessionNote(text = text, updatedAt = updatedAt)
      }
      out
    } catch (_: Exception) {
      emptyMap()
    }
  }

  private fun writeLocked(all: Map<String, SessionNote>) {
    try {
      dir.mkdirs()
      val content = buildJsonObject {
        for ((sessionId, note) in all) {
          put(sessionId, buildJsonObject {
            put("text", note.text)
            put("updatedAt", note.updatedAt)
          })
        }
      }.toString()
      val tmp = File(dir, file.name + ".tmp")
      tmp.writeText(content)
      // Same-directory rename (API 24-safe, unlike java.nio.file.Files.move);
      // copy fallback only — never delete the target before a replacement copy succeeds.
      if (!tmp.renameTo(file)) {
        tmp.copyTo(file, overwrite = true)
        tmp.delete()
      }
    } catch (_: Exception) {
      // Swallowed: notes failures must never crash the caller.
    }
  }

  companion object {
    const val MAX_NOTES = 500
  }
}
