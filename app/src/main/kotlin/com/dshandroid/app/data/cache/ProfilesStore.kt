package com.dshandroid.app.data.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.dshandroid.app.data.security.TokenVault
import com.dshandroid.app.data.security.VaultStatus
import java.io.File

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
 * Tokens are encrypted at rest via [TokenVault] (`enc:v1:` values) when a
 * Keystore cipher is available; legacy plain values transparently migrate
 * on first read. The migration-time plain backup file is dropped on the
 * first verified encrypted read (1.4.0).
 */
class ProfilesStore(
  private val dir: File,
  private val vault: TokenVault = TokenVault.production(),
) {
  private val lock = Any()
  private val json = Json { ignoreUnknownKeys = true }
  private val file: File get() = File(dir, "profiles.json")
  private val backupFile: File get() = File(dir, file.name + ".plain-backup")
  private var migrating = false

  fun load(): List<GatewayProfile> = synchronized(lock) { readAll().second }

  /** @return true when the new list was written. */
  fun save(profiles: List<GatewayProfile>): Boolean = synchronized(lock) {
    try {
      val (storedActive, _) = readAll()
      writeAll(resolveActive(storedActive, profiles), profiles)
      true
    } catch (_: Exception) {
      false
    }
  }

  /** Current at-rest state for diagnostics (never triggers migration). */
  fun vaultStatus(): VaultStatus = synchronized(lock) {
    val rawTokens = readRaw().second.map { it.token }
    if (rawTokens.none { vault.isEncrypted(it) }) return@synchronized VaultStatus.PLAIN_FALLBACK
    if (rawTokens.any { vault.isEncrypted(it) && vault.decryptField(it) == null }) {
      return@synchronized VaultStatus.UNDECRYPTABLE
    }
    if (backupFile.exists()) VaultStatus.KEYSTORE_WITH_PLAIN_BACKUP else VaultStatus.KEYSTORE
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

  /** Raw parse: tokens exactly as stored (plain or `enc:v1:`). */
  private fun readRaw(): Pair<String?, List<GatewayProfile>> {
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

  private fun readAll(): Pair<String?, List<GatewayProfile>> {
    val (active, rawProfiles) = readRaw()
    // Migrate legacy plain tokens once a cipher is available: verify a
    // round-trip, keep a plain backup file, then rewrite encrypted.
    // Any failure aborts migration and leaves the plain file untouched.
    if (!migrating && vault.available &&
      rawProfiles.any { it.token.isNotBlank() && !vault.isEncrypted(it.token) }
    ) {
      migrating = true
      try {
        val plains = rawProfiles.filter { it.token.isNotBlank() }
        if (plains.all { vault.verifyRoundTrip(it.token) }) {
          if (!backupFile.exists()) file.copyTo(backupFile, overwrite = false)
          writeAll(active, rawProfiles)
        }
      } catch (_: Exception) {
        // Best-effort: plain file remains readable either way.
      } finally {
        migrating = false
      }
    }
    // 1.4.0: drop the one-release plain backup once every stored secret is
    // encrypted and decryptable on re-read. Any plain or undecryptable token
    // keeps the backup (diagnostics still reports the problem state).
    if (backupFile.exists()) {
      val current = readRaw().second
      if (current.isNotEmpty() && current.all {
          it.token.isBlank() || (vault.isEncrypted(it.token) && vault.decryptField(it.token) != null)
        }
      ) {
        runCatching { backupFile.delete() }
      }
    }
    val profiles = rawProfiles.map { it.copy(token = vault.decryptField(it.token) ?: "") }
    return active to profiles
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
            put("token", vault.encryptField(p.token))
            put("clientId", p.clientId)
          })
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
  }
}
