package com.dshandroid.app.data.cache

import com.dshandroid.app.data.lan.RelayConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.dshandroid.app.data.security.TokenVault
import com.dshandroid.app.data.security.VaultStatus
import java.io.File

/**
 * Persists per-profile relay configs in `dir/relays.json`:
 * {profileId: {relayUrl, routeToken, certBase64, fingerprint, encrypted}}.
 *
 * Pure JVM (same pattern as [SessionCache]): synchronized read-modify-write,
 * atomic tmp+rename, IO failures swallowed on writes; loads degrade to
 * null/empty on missing/corrupt storage or malformed entries.
 */
class RelayStore(
  private val dir: File,
  private val vault: TokenVault = TokenVault.production(),
) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "relays.json")
  private val backupFile: File get() = File(dir, file.name + ".plain-backup")
  private var migrating = false

  /** Stored config for [profileId], or null when absent/malformed. */
  fun load(profileId: String): RelayConfig? = synchronized(lock) {
    readAll()[profileId]
  }

  /** Stores (replacing) the config for [profileId]. @return true when written. */
  fun save(profileId: String, cfg: RelayConfig): Boolean = synchronized(lock) {
    try {
      val next = readAll().toMutableMap()
      next[profileId] = cfg
      writeAll(next)
      true
    } catch (_: Exception) {
      false
    }
  }

  /** Current at-rest state for diagnostics (never triggers migration). */
  fun vaultStatus(): VaultStatus = synchronized(lock) {
    val raw = readRaw().values
    val secrets = raw.flatMap { listOf(it.routeToken) + listOfNotNull(it.deviceSecret) }
    if (secrets.none { vault.isEncrypted(it) }) return@synchronized VaultStatus.PLAIN_FALLBACK
    if (secrets.any { vault.isEncrypted(it) && vault.decryptField(it) == null }) {
      return@synchronized VaultStatus.UNDECRYPTABLE
    }
    if (backupFile.exists()) VaultStatus.KEYSTORE_WITH_PLAIN_BACKUP else VaultStatus.KEYSTORE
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

  /** Raw parse: secrets exactly as stored (plain or `enc:v1:`). */
  private fun readRaw(): Map<String, RelayConfig> {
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

  private fun readAll(): Map<String, RelayConfig> {
    val raw = readRaw()
    val secrets = raw.values.flatMap { listOf(it.routeToken) + listOfNotNull(it.deviceSecret) }
    if (!migrating && vault.available &&
      secrets.any { it.isNotBlank() && !vault.isEncrypted(it) }
    ) {
      migrating = true
      try {
        val plains = secrets.filter { it.isNotBlank() }
        if (plains.all { vault.verifyRoundTrip(it) }) {
          if (!backupFile.exists() && file.isFile) file.copyTo(backupFile, overwrite = false)
          writeAll(raw)
        }
      } catch (_: Exception) {
        // Best-effort: plain file remains readable either way.
      } finally {
        migrating = false
      }
    }
    // 1.4.0: drop the one-release plain backup once every stored secret is
    // encrypted and decryptable on re-read (same policy as ProfilesStore).
    if (backupFile.exists()) {
      val currentSecrets = readRaw().values.flatMap { listOf(it.routeToken) + listOfNotNull(it.deviceSecret) }
      if (currentSecrets.isNotEmpty() && currentSecrets.all {
          it.isBlank() || (vault.isEncrypted(it) && vault.decryptField(it) != null)
        }
      ) {
        runCatching { backupFile.delete() }
      }
    }
    return raw.mapValues { (_, cfg) ->
      cfg.copy(
        routeToken = vault.decryptField(cfg.routeToken) ?: "",
        deviceSecret = cfg.deviceSecret?.let { vault.decryptField(it) ?: "" }?.takeIf { it.isNotBlank() },
      )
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
          put("routeToken", vault.encryptField(cfg.routeToken))
          put("certBase64", cfg.certBase64)
          put("fingerprint", cfg.fingerprint)
          put("encrypted", cfg.encrypted)
          cfg.deviceSecret?.let { put("deviceSecret", vault.encryptField(it)) }
          cfg.deviceId?.let { put("deviceId", it) }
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
  }
}
