package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One saved gateway connection (URL + credentials + stable client id). */
data class GatewayProfile(
  val id: String,
  val name: String,
  val baseUrl: String,
  val token: String,
  val clientId: String,
)

/**
 * Persists gateway profiles + the active selection in `dir/profiles.json`:
 * {"activeId": "...", "profiles": [{id,name,baseUrl,token,clientId}]}.
 *
 * Pure JVM (same pattern as [SessionCache]): synchronized, atomic
 * tmp+rename writes, IO failures swallowed on writes, loads degrade to
 * empty/defaults. Active-id resolution is self-healing: a stored id that no
 * longer matches any profile resolves to the first profile (or null when
 * the list is empty), so deleting the active profile never strands the UI.
 * [save] likewise preserves the current active id when it still exists in
 * the new list, otherwise falls back to the first entry.
 *
 * Note: tokens live in this private-store file as-is for v1 (same posture as
 * the rest of the cache layer; Keystore-backed encryption is a follow-up).
 */
class ProfilesStore(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "profiles.json")

  fun load(): List<GatewayProfile> = synchronized(lock) { readAll().second }

  fun save(profiles: List<GatewayProfile>) {
    synchronized(lock) {
      try {
        val (storedActive, _) = readAll()
        writeAll(resolveActive(storedActive, profiles), profiles)
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** Inserts or replaces (by id, position preserved); returns the new list. */
  fun upsert(p: GatewayProfile): List<GatewayProfile> = synchronized(lock) {
    val cur = loadLocked()
    val exists = cur.any { it.id == p.id }
    val next = if (exists) cur.map { if (it.id == p.id) p else it } else cur + p
    persistLocked(next)
    next
  }

  /** Removes by id (active falls back to first remaining); returns the new list. */
  fun delete(id: String): List<GatewayProfile> = synchronized(lock) {
    val next = loadLocked().filter { it.id != id }
    persistLocked(next)
    next
  }

  /** Resolved active profile id (stored if valid, else first profile, else null). */
  fun activeId(): String? = synchronized(lock) {
    val (stored, profiles) = readAll()
    resolveActive(stored, profiles)
  }

  fun setActiveId(id: String) {
    synchronized(lock) {
      try {
        writeAll(id, loadLocked())
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** The active profile (resolved id), or null when no profiles exist. */
  fun loadActive(): GatewayProfile? = synchronized(lock) {
    val (stored, profiles) = readAll()
    val aid = resolveActive(stored, profiles) ?: return@synchronized null
    profiles.firstOrNull { it.id == aid }
  }

  // -- internals ---------------------------------------------------------------

  private fun loadLocked(): List<GatewayProfile> = readAll().second

  private fun persistLocked(profiles: List<GatewayProfile>) {
    try {
      // Callers hold the lock: read the pre-write active id before overwriting.
      val (stored, _) = readAll()
      writeAll(resolveActive(stored, profiles), profiles)
    } catch (_: Exception) {
      // Swallowed: callers still get the in-memory result list.
    }
  }

  private fun resolveActive(stored: String?, profiles: List<GatewayProfile>): String? =
    stored?.takeIf { id -> profiles.any { it.id == id } } ?: profiles.firstOrNull()?.id

  private fun readAll(): Pair<String?, List<GatewayProfile>> {
    val f = file
    if (!f.isFile) return null to emptyList()
    return try {
      val o = json.parseToJsonElement(f.readText()) as? JsonObject ?: return null to emptyList()
      val active = (o["activeId"] as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
      val arr = o["profiles"] as? JsonArray ?: return active to emptyList()
      val profiles = arr.mapNotNull { el ->
        val p = el as? JsonObject ?: return@mapNotNull null
        fun str(k: String) = (p[k] as? kotlinx.serialization.json.JsonPrimitive)
          ?.takeIf { it.isString }?.content
        val id = str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val baseUrl = str("baseUrl")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        GatewayProfile(
          id = id,
          name = str("name")?.takeIf { it.isNotBlank() } ?: id,
          baseUrl = baseUrl,
          token = str("token") ?: "",
          clientId = str("clientId") ?: "",
        )
      }
      active to profiles
    } catch (_: Exception) {
      null to emptyList()
    }
  }

  private fun writeAll(activeId: String?, profiles: List<GatewayProfile>) {
    dir.mkdirs()
    val content = buildJsonObject {
      if (activeId != null) put("activeId", activeId)
      put("profiles", buildJsonArray {
        for (p in profiles) {
          add(buildJsonObject {
            put("id", p.id)
            put("name", p.name)
            put("baseUrl", p.baseUrl)
            put("token", p.token)
            put("clientId", p.clientId)
          })
        }
      })
    }.toString()
    val tmp = File(dir, file.name + ".tmp")
    tmp.writeText(content)
    try {
      Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: Exception) {
      Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
  }
}
