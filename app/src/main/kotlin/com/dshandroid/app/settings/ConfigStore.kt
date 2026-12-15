package com.dshandroid.app.settings

import android.content.Context
import com.dshandroid.app.data.security.TokenVault
import com.dshandroid.app.data.security.VaultStatus
import java.io.File
import java.util.UUID

/** Persists the gateway connection config (base URL + token + stable client id).
 *  Token and inbox key are encrypted at rest via [TokenVault] (`enc:v1:`
 *  values) when a Keystore cipher is available; legacy plain values migrate
 *  on first load. The migration-time plain backup file is dropped on the
 *  first verified encrypted read (1.4.0). */
class ConfigStore(
    context: Context,
    private val vault: TokenVault = TokenVault.production(),
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("dsh_android_config", Context.MODE_PRIVATE)
    private val backupFile: File get() = File(appContext.filesDir, "config.plain-backup")

    data class Config(val baseUrl: String, val token: String, val clientId: String)

    fun load(): Config? {
        val base = prefs.getString(KEY_BASE, null)?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: return null
        val storedToken = prefs.getString(KEY_TOKEN, null).orEmpty()
        val token = vault.decryptField(storedToken)?.takeIf { it.isNotBlank() } ?: return null
        if (storedToken.isNotBlank() && !vault.isEncrypted(storedToken)) migratePlainSecrets()
        val clientId = prefs.getString(KEY_CLIENT_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_CLIENT_ID, it).apply()
        }
        deletePlainBackupIfVerified()
        return Config(baseUrl = base, token = token, clientId = clientId)
    }

    /**
     * 1.4.0: drop the one-release plain backup once the migration flag is set
     * and every stored secret is encrypted and decryptable. Any plain or
     * undecryptable secret keeps the backup.
     */
    private fun deletePlainBackupIfVerified() {
        if (!backupFile.exists()) return
        if (!prefs.getBoolean(KEY_VAULT_MIGRATED, false)) return
        val token = prefs.getString(KEY_TOKEN, null).orEmpty()
        val inbox = prefs.getString(KEY_INBOX_KEY, null).orEmpty()
        val tokenOk = token.isBlank() || (vault.isEncrypted(token) && vault.decryptField(token) != null)
        val inboxOk = inbox.isBlank() || (vault.isEncrypted(inbox) && vault.decryptField(inbox) != null)
        if (tokenOk && inboxOk && (vault.isEncrypted(token) || vault.isEncrypted(inbox))) {
            runCatching { backupFile.delete() }
        }
    }

    /** Current at-rest state of the stored token (never triggers migration). */
    fun vaultStatus(): VaultStatus {
        val stored = prefs.getString(KEY_TOKEN, null).orEmpty()
        if (!vault.isEncrypted(stored)) return VaultStatus.PLAIN_FALLBACK
        if (vault.decryptField(stored) == null) return VaultStatus.UNDECRYPTABLE
        return if (backupFile.exists()) VaultStatus.KEYSTORE_WITH_PLAIN_BACKUP else VaultStatus.KEYSTORE
    }

    /**
     * One-shot plain -> encrypted migration for token + inbox key: verify a
     * round-trip first, keep a plain backup file, then overwrite with
     * encrypted values (synchronous commit). Any failure leaves plain values
     * untouched. ProfilesStore migrates independently on its own first load;
     * each store verifies before erasing its own plain copy, so neither
     * depends on the other having migrated first.
     */
    private fun migratePlainSecrets() {
        if (!vault.available) return
        val plainToken = prefs.getString(KEY_TOKEN, null)
            ?.takeIf { it.isNotBlank() && !vault.isEncrypted(it) }
        val plainInbox = prefs.getString(KEY_INBOX_KEY, null)
            ?.takeIf { it.isNotBlank() && !vault.isEncrypted(it) }
        if (plainToken == null && plainInbox == null) return
        val plains = listOfNotNull(plainToken, plainInbox)
        if (!plains.all { vault.verifyRoundTrip(it) }) return
        try {
            if (!backupFile.exists()) {
                backupFile.writeText(buildString {
                    plainToken?.let { append("token=").append(it).append('\n') }
                    plainInbox?.let { append("inboxKey=").append(it).append('\n') }
                })
            }
            val edit = prefs.edit()
            plainToken?.let { edit.putString(KEY_TOKEN, vault.encryptField(it)) }
            plainInbox?.let { edit.putString(KEY_INBOX_KEY, vault.encryptField(it)) }
            edit.putBoolean(KEY_VAULT_MIGRATED, true)
            edit.commit()
        } catch (_: Exception) {
            // Best-effort: plain values remain readable either way.
        }
    }

    fun clientId(): String =
        prefs.getString(KEY_CLIENT_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_CLIENT_ID, it).apply()
        }

    fun save(baseUrl: String, token: String) {
        prefs.edit()
            .putString(KEY_BASE, baseUrl.trim().trimEnd('/'))
            .putString(KEY_TOKEN, vault.encryptField(token.trim()))
            .putString(KEY_CLIENT_ID, clientId())
            .apply()
    }

    /** Stable per-install file-inbox device key (32 hex chars), persisted. */
    fun inboxKey(): String {
        val stored = prefs.getString(KEY_INBOX_KEY, null)
        if (stored != null) {
            vault.decryptField(stored)?.let { if (it.isNotBlank()) {
                if (!vault.isEncrypted(stored)) migratePlainSecrets()
                return it
            } }
        }
        return UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString(KEY_INBOX_KEY, vault.encryptField(it)).apply()
        }
    }

    /** Theme seed index (0 = default scheme). Applied on app restart. */
    var themeSeed: Int
        get() = prefs.getInt(KEY_THEME_SEED, 0)
        set(value) { prefs.edit().putInt(KEY_THEME_SEED, value).apply() }

    var onboardingSeen: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_SEEN, false)
        set(value) { prefs.edit().putBoolean(KEY_ONBOARDING_SEEN, value).apply() }

    var seenAnnouncements: Set<String>
        get() = prefs.getStringSet(KEY_SEEN_ANNOUNCEMENTS, emptySet())?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet(KEY_SEEN_ANNOUNCEMENTS, value).apply() }

    var votedAnnouncements: Set<String>
        get() = prefs.getStringSet(KEY_VOTED_ANNOUNCEMENTS, emptySet())?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet(KEY_VOTED_ANNOUNCEMENTS, value).apply() }

    fun clear() {
        prefs.edit().remove(KEY_BASE).remove(KEY_TOKEN).remove(KEY_VAULT_MIGRATED).apply()
        runCatching { backupFile.delete() }
    }

    private companion object {
        const val KEY_BASE = "base_url"
        const val KEY_TOKEN = "token"
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_INBOX_KEY = "inbox_key"
        const val KEY_ONBOARDING_SEEN = "onboarding_seen"
        const val KEY_THEME_SEED = "theme_seed"
        const val KEY_SEEN_ANNOUNCEMENTS = "seen_announcements"
        const val KEY_VOTED_ANNOUNCEMENTS = "voted_announcements"
        const val KEY_VAULT_MIGRATED = "vault_migrated"
    }
}
