package com.dshandroid.app.data.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Reversible JVM fake: Base64 of the reversed bytes (test-only). */
class FakeSecretCipher : SecretCipher {
  override fun encrypt(plain: String): String =
    Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8).reversedArray())

  override fun decrypt(b64: String): String =
    String(Base64.getDecoder().decode(b64).reversedArray(), Charsets.UTF_8)
}

class TokenVaultTest {
  private val vault = TokenVault { FakeSecretCipher() }
  private val noVault = TokenVault { null }

  @Test fun roundTrip() {
    val stored = vault.encryptField("s3cr3t-token")
    assertTrue(vault.isEncrypted(stored))
    assertEquals("s3cr3t-token", vault.decryptField(stored))
    assertTrue(vault.verifyRoundTrip("s3cr3t-token"))
    assertTrue(vault.available)
  }

  @Test fun blankPassthrough() {
    assertEquals("", vault.encryptField(""))
    assertEquals("", vault.decryptField(""))
  }

  @Test fun legacyPlainDecryptsAsIs() {
    assertEquals("legacy-token", vault.decryptField("legacy-token"))
    assertFalse(vault.isEncrypted("legacy-token"))
  }

  @Test fun noCipherFallbackAndUndecryptable() {
    assertFalse(noVault.available)
    assertEquals("plain", noVault.encryptField("plain"))
    val encrypted = vault.encryptField("s3cr3t")
    assertNull(noVault.decryptField(encrypted))
  }

  @Test fun tamperedCiphertextDecryptsNull() {
    assertNull(vault.decryptField(TokenVault.PREFIX + "!!!not-base64!!!"))
  }
}
