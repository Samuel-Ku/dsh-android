package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Composer preferences (issue #6). Defaults preserve pre-feature behavior:
 * Enter inserts a newline, tool calls are visible.
 */
data class ComposerPrefs(
  val enterToSend: Boolean = false,
  val hideToolCalls: Boolean = false,
)

/**
 * Persists [ComposerPrefs] as `dir/composer-prefs.json`. Pure JVM, same
 * pattern as [NotifyPrefsStore]: synchronized, atomic tmp+rename writes,
 * IO failures swallowed on save; [load] falls back per-field to defaults
 * when the file is missing/corrupt or a value is not a boolean.
 */
class ComposerPrefsStore(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "composer-prefs.json")

  fun load(): ComposerPrefs = synchronized(lock) {
    val d = ComposerPrefs()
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
      ComposerPrefs(
        enterToSend = bool("enterToSend", d.enterToSend),
        hideToolCalls = bool("hideToolCalls", d.hideToolCalls),
      )
    } catch (_: Exception) {
      d
    }
  }

  fun save(p: ComposerPrefs) {
    synchronized(lock) {
      try {
        dir.mkdirs()
        val content = buildJsonObject {
          put("enterToSend", p.enterToSend)
          put("hideToolCalls", p.hideToolCalls)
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
