package com.dshandroid.app.data.security

import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Pluggable symmetric cipher for stored secrets (production: AndroidKeyStore AES-GCM). */
interface SecretCipher {
  /** Returns Base64 (standard, no wrap) of IV+ciphertext for [plain]. Throws on failure. */
  fun encrypt(plain: String): String

  /** Inverse of [encrypt]. Throws on failure. */
  fun decrypt(b64: String): String
}

/**
 * AndroidKeyStore-backed AES-256-GCM cipher. The key is generated lazily on
 * first use so constructing this class on a JVM (unit tests) never touches
 * the AndroidKeyStore provider.
 */
class KeystoreSecretCipher(private val alias: String = ALIAS) : SecretCipher {
  @Volatile
  private var cachedKey: SecretKey? = null

  private fun key(): SecretKey {
    cachedKey?.let { return it }
    val ks = KeyStore.getInstance("AndroidKeyStore")
    ks.load(null)
    val existing = ks.getKey(alias, null) as? SecretKey
    if (existing != null) {
      cachedKey = existing
      return existing
    }
    val gen = KeyGenerator.getInstance("AES", "AndroidKeyStore")
    val spec = android.security.keystore.KeyGenParameterSpec.Builder(
      alias,
      android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
        android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    gen.init(spec)
    val generated = gen.generateKey()
    cachedKey = generated
    return generated
  }

  override fun encrypt(plain: String): String {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key())
    val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(cipher.iv + ct, Base64.NO_WRAP)
  }

  override fun decrypt(b64: String): String {
    val raw = Base64.decode(b64, Base64.NO_WRAP)
    require(raw.size > IV_BYTES) { "ciphertext too short" }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
      Cipher.DECRYPT_MODE,
      key(),
      GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, IV_BYTES)),
    )
    val pt = cipher.doFinal(raw.copyOfRange(IV_BYTES, raw.size))
    return String(pt, Charsets.UTF_8)
  }

  companion object {
    const val ALIAS = "dsh_tokens_v1"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
  }
}

/** Where stored secrets currently live (for diagnostics). */
enum class VaultStatus {
  KEYSTORE,
  KEYSTORE_WITH_PLAIN_BACKUP,
  PLAIN_FALLBACK,
  UNDECRYPTABLE,
}

/**
 * Format + availability layer over [SecretCipher].
 *
 * Stored format: `enc:v1:<base64>` for encrypted values; anything without
 * the prefix is a legacy plain value and decrypts as-is. When no cipher is
 * available (no Keystore — JVM tests, broken provider), encryption degrades
 * to plain storage and [available] reports false so callers/diagnostics can
 * distinguish fallback from success.
 */
class TokenVault(private val cipherProvider: () -> SecretCipher?) {
  private val cipher: SecretCipher? by lazy { runCatching { cipherProvider() }.getOrNull() }

  val available: Boolean get() = cipher != null

  fun isEncrypted(stored: String): Boolean = stored.startsWith(PREFIX)

  /** Encrypts [plain] (blank stays blank); plain passthrough when no cipher. */
  fun encryptField(plain: String): String {
    if (plain.isEmpty()) return plain
    val c = cipher ?: return plain
    return PREFIX + c.encrypt(plain)
  }

  /**
   * Decrypts [stored]. Legacy plain values return as-is. Returns null when
   * the value is encrypted but cannot be decrypted (no cipher, key lost,
   * tampered) — callers map null to "no usable secret".
   */
  fun decryptField(stored: String): String? {
    if (!isEncrypted(stored)) return stored
    val c = cipher ?: return null
    return try {
      c.decrypt(stored.removePrefix(PREFIX))
    } catch (_: Exception) {
      null
    }
  }

  /** Round-trip check used before erasing any plain copy during migration. */
  fun verifyRoundTrip(plain: String): Boolean {
    val c = cipher ?: return false
    if (plain.isEmpty()) return true
    return try {
      c.decrypt(c.encrypt(plain)) == plain
    } catch (_: Exception) {
      false
    }
  }

  companion object {
    const val PREFIX = "enc:v1:"

    /**
     * Production vault: Keystore cipher when the provider actually works,
     * else plain fallback. Probing the provider up front matters: merely
     * constructing the cipher succeeds even where it cannot encrypt
     * (e.g. JVM stubs), which would break every write.
     */
    fun production(): TokenVault = TokenVault {
      runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        KeystoreSecretCipher()
      }.getOrNull()
    }
  }
}
