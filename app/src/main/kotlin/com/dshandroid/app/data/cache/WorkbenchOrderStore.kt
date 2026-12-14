package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File

/** Client-local workbench reorder state (backlog B17, desktop workbenchOrderV1 parity). */
data class WorkbenchOrder(
  val workspaceIds: List<String> = emptyList(),
  val sessionIds: Map<String, List<String>> = emptyMap(),
)

/**
 * Persists the workbench order as `dir/workbench-order.json`
 * ({workspaceIds:[...], sessionIds:{workspaceId:[...]}}), scoped per gateway
 * profile id in memory by the caller storing one file per profile
 * (`workbench-order-<profile>.json` via [fileFor]). Pure JVM, same pattern
 * as [ComposerPrefsStore].
 */
class WorkbenchOrderStore(private val dir: File, private val profileId: String) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = fileFor(dir, profileId)

  fun load(): WorkbenchOrder = synchronized(lock) {
    try {
      val f = file
      if (!f.isFile) return@synchronized WorkbenchOrder()
      val o = runCatching { json.parseToJsonElement(f.readText()) }.getOrNull() as? JsonObject
        ?: return@synchronized WorkbenchOrder()
      fun ids(el: kotlinx.serialization.json.JsonElement?): List<String> =
        (el as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
      val sessions = mutableMapOf<String, List<String>>()
      val byWorkspace = o["sessionIds"] as? JsonObject
      if (byWorkspace != null) {
        for ((wsId, el) in byWorkspace) sessions[wsId] = ids(el)
      }
      WorkbenchOrder(workspaceIds = ids(o["workspaceIds"]), sessionIds = sessions)
    } catch (_: Exception) {
      WorkbenchOrder()
    }
  }

  /** Persists [order] (IO failures swallowed). */
  fun save(order: WorkbenchOrder) {
    synchronized(lock) {
      try {
        dir.mkdirs()
        val content = buildJsonObject {
          put("workspaceIds", buildJsonArray {
            order.workspaceIds.forEach { add(JsonPrimitive(it)) }
          })
          put("sessionIds", buildJsonObject {
            for ((wsId, ids) in order.sessionIds) {
              put(wsId, buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
            }
          })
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
        // Swallowed: order failures must never crash the caller.
      }
    }
  }

  companion object {
    fun fileFor(dir: File, profileId: String?): File {
      val safe = profileId?.replace(Regex("[^A-Za-z0-9_-]"), "_")?.takeIf { it.isNotEmpty() } ?: "default"
      return File(dir, "workbench-order-$safe.json")
    }
  }
}
