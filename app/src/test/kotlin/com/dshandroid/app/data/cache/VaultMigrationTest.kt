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
    // 1.4.0: plain backup is deleted on the first verified encrypted read.
    assertFalse(File(d, "profiles.json.plain-backup").exists())
    assertEquals(VaultStatus.KEYSTORE, migrated.vaultStatus())

    // Second load is stable (no re-migration loop) and values survive.
    assertEquals("secret-token-1", ProfilesStore(d, fakeVault).load().single().token)
  }

  @Test fun profilesUndecryptableStatus() {
    val d = dir("profiles-bad")
    val plain = ProfilesStore(d, noVault)
    plain.save(listOf(GatewayProfile("id1", "Default", "http://h:8788", "secret-token-1", "c1")))
    ProfilesStore(d, fakeVault).load() // migrates (1.4.0: backup already dropped)
    // Simulate a 1.3.0-era install state where the plain backup still exists.
    File(d, "profiles.json.plain-backup").writeText("legacy-plain-backup")
    val file = File(d, "profiles.json")
    file.writeText(file.readText().replace(Regex("enc:v1:[A-Za-z0-9+/=]+"), "enc:v1:!!!"))
    val broken = ProfilesStore(d, fakeVault)
    assertEquals(VaultStatus.UNDECRYPTABLE, broken.vaultStatus())
    assertEquals("", broken.load().single().token)
    // Undecryptable secrets keep the plain backup (recovery signal intact).
    assertTrue(File(d, "profiles.json.plain-backup").exists())
  }

  @Test fun verifiedEncryptedReadDeletesLegacyBackup() {
    val d = dir("profiles-legacy-backup")
    val plain = ProfilesStore(d, noVault)
    plain.save(listOf(GatewayProfile("id1", "Default", "http://h:8788", "secret-token-1", "client-1")))
    ProfilesStore(d, fakeVault).load() // migrates; backup dropped by the same read
    // Simulate a 1.3.0-era install: encrypted file + plain backup side by side.
    val backup = File(d, "profiles.json.plain-backup")
    backup.writeText("legacy-plain")
    assertEquals(VaultStatus.KEYSTORE_WITH_PLAIN_BACKUP, ProfilesStore(d, fakeVault).vaultStatus())

    val upgraded = ProfilesStore(d, fakeVault)
    assertEquals("secret-token-1", upgraded.load().single().token)
    assertFalse(backup.exists())
    assertEquals(VaultStatus.KEYSTORE, upgraded.vaultStatus())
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
    // 1.4.0: plain backup deleted on first verified encrypted read.
    assertFalse(File(d, "relays.json.plain-backup").exists())
    assertEquals(VaultStatus.KEYSTORE, migrated.vaultStatus())
  }
}
