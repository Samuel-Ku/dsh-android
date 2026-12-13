package com.dshandroid.app.data.cache

import com.dshandroid.app.data.lan.RelayConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persists per-profile relay configs in `dir/relays.json`:
 * {profileId: {relayUrl, routeToken, certBase64, fingerprint, encrypted}}.
 *
 * Pure JVM (same pattern as [SessionCache]): synchronized read-modify-write,
 * atomic tmp+rename, IO failures swallowed on writes; loads degrade to
 * null/empty on missing/corrupt storage or malformed entries.
 */
class RelayStore(private val dir: File) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "relays.json")

  /** Stored config for [profileId], or null when absent/malformed. */
  fun load(profileId: String): RelayConfig? = synchronized(lock) {
    readAll()[profileId]
  }

  /** Stores (replacing) the config for [profileId]. */
  fun save(profileId: String, cfg: RelayConfig) {
    synchronized(lock) {
      try {
        val next = readAll().toMutableMap()
        next[profileId] = cfg
        writeAll(next)
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** Removes the config for [profileId]. */
  fun delete(profileId: String) {
    synchronized(lock) {
      try {
        val next = readAll().toMutableMap()
        if (next.remove(profileId) != null) writeAll(next)
      } catch (_: Exception) {
        // Swallowed.
      }
    }
  }

  /** All stored configs by profile id (malformed entries skipped). */
  fun all(): Map<String, RelayConfig> = synchronized(lock) { readAll() }

  private fun readAll(): Map<String, RelayConfig> {
    val f = file
    if (!f.isFile) return emptyMap()
    return try {
      val root = json.parseToJsonElement(f.readText()) as? JsonObject ?: return emptyMap()
      val out = LinkedHashMap<String, RelayConfig>()
      for ((profileId, el) in root) {
        parseConfig(el as? JsonObject)?.let { out[profileId] = it }
      }
      out
    } catch (_: Exception) {
      emptyMap()
    }
  }

  private fun parseConfig(o: JsonObject?): RelayConfig? {
    if (o == null) return null
    fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)
      ?.takeIf { it.isString }?.content
    val relayUrl = str("relayUrl")?.takeIf { it.isNotBlank() } ?: return null
    val routeToken = str("routeToken") ?: return null
    val certBase64 = str("certBase64") ?: return null
    val fingerprint = str("fingerprint") ?: return null
    val encrypted = (o["encrypted"] as? kotlinx.serialization.json.JsonPrimitive)
      ?.takeIf { !it.isString }?.let { it.content == "true" } ?: true
    val deviceSecret = str("deviceSecret")?.takeIf { it.isNotBlank() }
    val deviceId = str("deviceId")?.takeIf { it.isNotBlank() }
    return RelayConfig(relayUrl, routeToken, certBase64, fingerprint, encrypted, deviceSecret, deviceId)
  }

  private fun writeAll(map: Map<String, RelayConfig>) {
    dir.mkdirs()
    val content = buildJsonObject {
      for ((profileId, cfg) in map) {
        put(profileId, buildJsonObject {
          put("relayUrl", cfg.relayUrl)
          put("routeToken", cfg.routeToken)
          put("certBase64", cfg.certBase64)
          put("fingerprint", cfg.fingerprint)
          put("encrypted", cfg.encrypted)
          cfg.deviceSecret?.let { put("deviceSecret", it) }
          cfg.deviceId?.let { put("deviceId", it) }
        })
      }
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
