package com.dshandroid.app.settings

import android.content.Context
import java.util.UUID

/** Persists the gateway connection config (base URL + token + stable client id).
 *  Plain MODE_PRIVATE prefs for MVP; token-at-rest encryption is a follow-up
 *  (see docs/DESKTOP-PARITY.md / roadmap). */
class ConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("dsh_android_config", Context.MODE_PRIVATE)

    data class Config(val baseUrl: String, val token: String, val clientId: String)

    fun load(): Config? {
        val base = prefs.getString(KEY_BASE, null)?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: return null
        val token = prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() } ?: return null
        val clientId = prefs.getString(KEY_CLIENT_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_CLIENT_ID, it).apply()
        }
        return Config(baseUrl = base, token = token, clientId = clientId)
    }

    fun clientId(): String =
        prefs.getString(KEY_CLIENT_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_CLIENT_ID, it).apply()
        }

    fun save(baseUrl: String, token: String) {
        prefs.edit()
            .putString(KEY_BASE, baseUrl.trim().trimEnd('/'))
            .putString(KEY_TOKEN, token.trim())
            .putString(KEY_CLIENT_ID, clientId())
            .apply()
    }

    /** Stable per-install file-inbox device key (32 hex chars), persisted. */
    fun inboxKey(): String =
        prefs.getString(KEY_INBOX_KEY, null) ?: UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString(KEY_INBOX_KEY, it).apply()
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
        prefs.edit().remove(KEY_BASE).remove(KEY_TOKEN).apply()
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
    }
}
