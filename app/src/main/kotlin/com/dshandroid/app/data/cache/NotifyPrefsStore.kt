package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Notification category toggles. Defaults: approvals/questions/task-done on; peaks off. */
data class NotifyPrefs(
  val approvals: Boolean = true,
  val questions: Boolean = true,
  val taskDone: Boolean = true,
  val peaks: Boolean = false,
  val suppressWhenForeground: Boolean = false,
)

/**
 * Persists [NotifyPrefs] as `dir/notify-prefs.json`
 * {approvals,questions,taskDone,peaks,suppressWhenForeground}.
 * Pure JVM (same pattern as [SessionCache]): synchronized, atomic
 * tmp+rename writes, IO failures swallowed on save. [load] falls back
 * per-field to defaults when the file is missing/corrupt.
 */
class NotifyPrefsStore(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "notify-prefs.json")

  fun load(): NotifyPrefs = synchronized(lock) {
    val d = NotifyPrefs()
    try {
      val f = file
      if (!f.isFile) return@synchronized d
      val o = runCatching { json.parseToJsonElement(f.readText()) }.getOrNull() as? JsonObject
        ?: return@synchronized d
      fun bool(k: String, fallback: Boolean): Boolean {
        val v = o[k] as? kotlinx.serialization.json.JsonPrimitive ?: return fallback
        return when {
          !v.isString && v.content == "true" -> true
          !v.isString && v.content == "false" -> false
          else -> fallback
        }
      }
      NotifyPrefs(
        approvals = bool("approvals", d.approvals),
        questions = bool("questions", d.questions),
        taskDone = bool("taskDone", d.taskDone),
        peaks = bool("peaks", d.peaks),
        suppressWhenForeground = bool("suppressWhenForeground", d.suppressWhenForeground),
      )
    } catch (_: Exception) {
      d
    }
  }

  fun save(p: NotifyPrefs) {
    synchronized(lock) {
      try {
        dir.mkdirs()
        val content = buildJsonObject {
          put("approvals", p.approvals)
          put("questions", p.questions)
          put("taskDone", p.taskDone)
          put("peaks", p.peaks)
          put("suppressWhenForeground", p.suppressWhenForeground)
        }.toString()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(content)
        try {
          Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
          Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
      } catch (_: Exception) {
        // Swallowed: prefs failures must never crash the caller.
      }
    }
  }
}
