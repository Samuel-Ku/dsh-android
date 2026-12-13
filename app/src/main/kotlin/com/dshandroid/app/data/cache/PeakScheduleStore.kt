package com.dshandroid.app.data.cache

import com.dshandroid.app.data.PeakEvent
import com.dshandroid.app.data.PeakSchedule
import com.dshandroid.app.data.PeakTransition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persists the last validated [PeakSchedule] plus notification bookkeeping in
 * `dir/peak-schedule.json`:
 * {syncedAt, lastFiredAt, enabled, generatedAt, validUntil, intoPeakNow,
 *  transitions:[{at,intoPeak}], events:[{at,intoPeak,notifyAt}]}.
 *
 * Pure JVM (same pattern as [SessionCache]): synchronized, atomic
 * tmp+rename writes, IO failures swallowed. [load] returns null when the
 * file is absent/corrupt or the stored schedule has expired
 * (validUntil ≤ now) — the caller then re-fetches from the gateway.
 * [clear] deletes the whole file, which also resets lastFiredAt to 0.
 * [save] preserves a previously recorded lastFiredAt.
 */
class PeakScheduleStore(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "peak-schedule.json")

  fun save(s: PeakSchedule, syncedAt: Long) {
    synchronized(lock) {
      try {
        val preservedLastFired = readObject()?.let { lng(it, "lastFiredAt") } ?: 0L
        dir.mkdirs()
        writeAtomically(buildJsonObject {
          put("syncedAt", syncedAt)
          put("lastFiredAt", preservedLastFired)
          put("enabled", s.enabled)
          put("generatedAt", s.generatedAt)
          put("validUntil", s.validUntil)
          put("intoPeakNow", s.intoPeakNow)
          put("transitions", buildJsonArray {
            for (t in s.transitions) {
              add(buildJsonObject { put("at", t.at); put("intoPeak", t.intoPeak) })
            }
          })
          put("events", buildJsonArray {
            for (e in s.events) {
              add(buildJsonObject {
                put("at", e.at); put("intoPeak", e.intoPeak); put("notifyAt", e.notifyAt)
              })
            }
          })
        }.toString())
      } catch (_: Exception) {
        // Swallowed: cache failures must never crash the caller.
      }
    }
  }

  /** Stored schedule, or null when absent/corrupt/expired at [now]. */
  fun load(now: Long): PeakSchedule? = synchronized(lock) {
    try {
      val o = readObject() ?: return@synchronized null
      val enabled = bool(o, "enabled") ?: return@synchronized null
      val generatedAt = lng(o, "generatedAt") ?: return@synchronized null
      val validUntil = lng(o, "validUntil") ?: return@synchronized null
      if (validUntil <= now) return@synchronized null
      val transitions = (o["transitions"] as? JsonArray)?.mapNotNull { el ->
        val t = el as? JsonObject ?: return@mapNotNull null
        val at = lng(t, "at") ?: return@mapNotNull null
        val intoPeak = bool(t, "intoPeak") ?: return@mapNotNull null
        PeakTransition(at, intoPeak)
      } ?: return@synchronized null
      val events = (o["events"] as? JsonArray)?.mapNotNull { el ->
        val e = el as? JsonObject ?: return@mapNotNull null
        val at = lng(e, "at") ?: return@mapNotNull null
        val intoPeak = bool(e, "intoPeak") ?: return@mapNotNull null
        val notifyAt = lng(e, "notifyAt") ?: return@mapNotNull null
        PeakEvent(at, intoPeak, notifyAt)
      } ?: return@synchronized null
      PeakSchedule(
        enabled = enabled,
        generatedAt = generatedAt,
        validUntil = validUntil,
        intoPeakNow = bool(o, "intoPeakNow") ?: false,
        transitions = transitions,
        events = events,
      )
    } catch (_: Exception) {
      null
    }
  }

  /** Last fired event timestamp (0 when never fired / no file). */
  fun lastFiredAt(): Long = synchronized(lock) {
    try {
      readObject()?.let { lng(it, "lastFiredAt") } ?: 0L
    } catch (_: Exception) {
      0L
    }
  }

  /** Records a fired event timestamp, preserving any stored schedule. */
  fun setLastFiredAt(at: Long) {
    synchronized(lock) {
      try {
        dir.mkdirs()
        val base = readObject()
        val merged = buildJsonObject {
          base?.let { for ((k, v) in it) put(k, v) }
          put("lastFiredAt", at)
          if (base == null) put("syncedAt", 0L)
        }
        writeAtomically(merged.toString())
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** Deletes the stored schedule and lastFiredAt. */
  fun clear() {
    synchronized(lock) {
      try {
        file.delete()
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  private fun readObject(): JsonObject? {
    val f = file
    if (!f.isFile) return null
    return runCatching { json.parseToJsonElement(f.readText()) }.getOrNull() as? JsonObject
  }

  private fun lng(o: JsonObject, k: String): Long? =
    (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.let {
      it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.content.toLongOrNull()
    }

  private fun bool(o: JsonObject, k: String): Boolean? =
    (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.let {
      if (!it.isString && it.content == "true") true
      else if (!it.isString && it.content == "false") false
      else null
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
}
