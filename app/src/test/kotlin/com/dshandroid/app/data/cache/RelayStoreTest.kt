package com.dshandroid.app.data.cache

import com.dshandroid.app.data.lan.RelayConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RelayStoreTest {
  private lateinit var root: File
  private lateinit var store: RelayStore

  @Before fun setUp() {
    root = Files.createTempDirectory("relay-store-test").toFile()
    store = RelayStore(File(root, "cache"))
  }

  private val enc = RelayConfig(
    relayUrl = "https://relay.example.com/relay/v1/e2ee",
    routeToken = "a".repeat(43),
    certBase64 = "MIIB-cert",
    fingerprint = "b".repeat(64),
    encrypted = true,
  )
  private val plain = RelayConfig(
    relayUrl = "https://relay.example.com/relay/v1/plain",
    routeToken = "c".repeat(43),
    certBase64 = "",
    fingerprint = "",
    encrypted = false,
  )

  @Test fun deviceSecretRoundtrip() {
    val withSecret = enc.copy(deviceSecret = "s3cr3t-device-value", deviceId = "0123456789abcdef0123456789abcdef")
    store.save("p1", withSecret)
    assertEquals(withSecret, store.load("p1"))
    assertEquals("s3cr3t-device-value", store.load("p1")?.deviceSecret)
    assertEquals("0123456789abcdef0123456789abcdef", store.load("p1")?.deviceId)
    store.save("p2", plain)
    assertNull(store.load("p2")?.deviceSecret)
    assertNull(store.load("p2")?.deviceId)
  }

  @Test fun roundtripSaveLoadAll() {
    store.save("p1", enc)
    store.save("p2", plain)
    assertEquals(enc, store.load("p1"))
    assertEquals(plain, store.load("p2"))
    assertEquals(mapOf("p1" to enc, "p2" to plain), store.all())
    assertTrue(File(File(root, "cache"), "relays.json").isFile)
  }

  @Test fun overwriteSameId() {
    store.save("p1", enc)
    val updated = enc.copy(routeToken = "d".repeat(43))
    store.save("p1", updated)
    assertEquals(updated, store.load("p1"))
    assertEquals(1, store.all().size)
  }

  @Test fun deleteRemovesOnlyThatProfile() {
    store.save("p1", enc)
    store.save("p2", plain)
    store.delete("p1")
    assertNull(store.load("p1"))
    assertEquals(plain, store.load("p2"))
    store.delete("ghost") // no-op, never throws
    assertEquals(mapOf("p2" to plain), store.all())
  }

  @Test fun missingAndCorruptDegrade() {
    assertNull(store.load("nope"))
    assertEquals(emptyMap<String, RelayConfig>(), store.all())
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "relays.json").writeText("{broken")
    assertNull(store.load("p1"))
    assertEquals(emptyMap<String, RelayConfig>(), store.all())
    // Malformed entries skipped; valid kept; encrypted defaults true when absent.
    File(dir, "relays.json").writeText(
      """{"good":{"relayUrl":"https://h/relay/v1/e2ee","routeToken":"t","certBase64":"Y2VydA==","fingerprint":"f"},"bad":{"routeToken":"x"},"num":42}"""
    )
    val all = store.all()
    assertEquals(1, all.size)
    assertEquals(RelayConfig("https://h/relay/v1/e2ee", "t", "Y2VydA==", "f", true), all["good"])
  }
}
