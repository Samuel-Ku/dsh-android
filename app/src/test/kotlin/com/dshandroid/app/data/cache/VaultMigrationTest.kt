package com.dshandroid.app.data.cache

import com.dshandroid.app.data.lan.RelayConfig
import com.dshandroid.app.data.security.FakeSecretCipher
import com.dshandroid.app.data.security.TokenVault
import com.dshandroid.app.data.security.VaultStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VaultMigrationTest {
  private lateinit var root: File
  private val noVault = TokenVault { null }
  private val fakeVault = TokenVault { FakeSecretCipher() }

  @Before fun setUp() {
    root = Files.createTempDirectory("vault-migration-test").toFile()
  }

  private fun dir(name: String): File = File(root, name).apply { mkdirs() }

  @Test fun profilesMigratePlainToEncryptedWithBackup() {
    val d = dir("profiles")
    val plain = ProfilesStore(d, noVault)
    val profile = GatewayProfile("id1", "Default", "http://h:8788", "secret-token-1", "client-1")
    assertTrue(plain.save(listOf(profile)))
    val file = File(d, "profiles.json")
    assertTrue(file.readText().contains("secret-token-1"))
    assertEquals(VaultStatus.PLAIN_FALLBACK, plain.vaultStatus())

    val migrated = ProfilesStore(d, fakeVault)
    val loaded = migrated.load()
    assertEquals("secret-token-1", loaded.single().token)
    val stored = file.readText()
    assertTrue(stored.contains("enc:v1:"))
    assertFalse(stored.contains("secret-token-1"))
    assertTrue(File(d, "profiles.json.plain-backup").readText().contains("secret-token-1"))
    assertEquals(VaultStatus.KEYSTORE_WITH_PLAIN_BACKUP, migrated.vaultStatus())

    // Second load is stable (no re-migration loop) and values survive.
    assertEquals("secret-token-1", ProfilesStore(d, fakeVault).load().single().token)
  }

  @Test fun profilesUndecryptableStatus() {
    val d = dir("profiles-bad")
    val plain = ProfilesStore(d, noVault)
    plain.save(listOf(GatewayProfile("id1", "Default", "http://h:8788", "secret-token-1", "c1")))
    ProfilesStore(d, fakeVault).load() // migrates
    val file = File(d, "profiles.json")
    file.writeText(file.readText().replace(Regex("enc:v1:[A-Za-z0-9+/=]+"), "enc:v1:!!!"))
    val broken = ProfilesStore(d, fakeVault)
    assertEquals(VaultStatus.UNDECRYPTABLE, broken.vaultStatus())
    assertEquals("", broken.load().single().token)
  }

  @Test fun relaySecretsMigrateRouteTokenAndDeviceSecret() {
    val d = dir("relay")
    val cfg = RelayConfig(
      relayUrl = "https://relay.example.com/relay/v1/e2ee",
      routeToken = "route-secret-9",
      certBase64 = "Q0VSVA==",
      fingerprint = "a".repeat(64),
      encrypted = true,
      deviceSecret = "device-secret-7",
      deviceId = "dev-1",
    )
    val plain = RelayStore(d, noVault)
    assertTrue(plain.save("p1", cfg))
    val file = File(d, "relays.json")
    assertTrue(file.readText().contains("route-secret-9"))

    val migrated = RelayStore(d, fakeVault)
    val loaded = migrated.load("p1")
    assertEquals("route-secret-9", loaded?.routeToken)
    assertEquals("device-secret-7", loaded?.deviceSecret)
    assertEquals("Q0VSVA==", loaded?.certBase64) // cert is not a secret: stays plain
    val stored = file.readText()
    assertFalse(stored.contains("route-secret-9"))
    assertFalse(stored.contains("device-secret-7"))
    assertTrue(File(d, "relays.json.plain-backup").exists())
    assertEquals(VaultStatus.KEYSTORE_WITH_PLAIN_BACKUP, migrated.vaultStatus())
  }
}
