package com.dshandroid.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProfilesStoreTest {
  private lateinit var root: File
  private lateinit var store: ProfilesStore

  @Before fun setUp() {
    root = Files.createTempDirectory("profiles-test").toFile()
    store = ProfilesStore(File(root, "cache"))
  }

  private fun profile(id: String, name: String = "Server $id") =
    GatewayProfile(id, name, "http://host-$id:3080", "token-$id", "client-$id")

  @Test fun missingLoadsEmpty() {
    assertEquals(emptyList<GatewayProfile>(), store.load())
    assertNull(store.activeId())
    assertNull(store.loadActive())
  }

  @Test fun saveLoadRoundtripAndShape() {
    val profiles = listOf(profile("a"), profile("b"))
    store.save(profiles)
    assertEquals(profiles, store.load())
    assertEquals("a", store.activeId())
    assertEquals(profiles[0], store.loadActive())
    val raw = File(File(root, "cache"), "profiles.json").readText()
    assertTrue(raw.contains("\"activeId\":\"a\""))
    assertTrue(raw.contains("\"baseUrl\":\"http://host-a:3080\""))
  }

  @Test fun upsertAppendsAndReplacesInPlace() {
    store.save(listOf(profile("a"), profile("b")))
    val afterAdd = store.upsert(profile("c"))
    assertEquals(listOf("a", "b", "c"), afterAdd.map { it.id })
    val replacement = profile("b").copy(name = "Renamed", token = "tok2")
    val afterReplace = store.upsert(replacement)
    assertEquals(listOf("a", "b", "c"), afterReplace.map { it.id })
    assertEquals(replacement, store.load()[1])
    assertEquals(afterReplace, store.load())
  }

  @Test fun deleteActiveFallsBackToFirst() {
    store.save(listOf(profile("a"), profile("b"), profile("c")))
    store.setActiveId("b")
    assertEquals("b", store.activeId())
    val remaining = store.delete("b")
    assertEquals(listOf("a", "c"), remaining.map { it.id })
    assertEquals("a", store.activeId())
    assertEquals("a", store.loadActive()?.id)
    // Deleting everything leaves no active profile.
    store.delete("a")
    assertEquals(emptyList<GatewayProfile>(), store.delete("c"))
    assertNull(store.activeId())
    assertNull(store.loadActive())
  }

  @Test fun setActiveIdPersistsAndGhostFallsBack() {
    store.save(listOf(profile("a"), profile("b")))
    store.setActiveId("b")
    assertEquals("b", store.activeId())
    assertEquals("b", store.loadActive()?.id)
    // A stored id with no matching profile resolves to the first profile.
    val dir = File(root, "cache")
    File(dir, "profiles.json").writeText(
      """{"activeId":"ghost","profiles":[{"id":"a","name":"A","baseUrl":"http://h","token":"t","clientId":"c"}]}"""
    )
    assertEquals("a", store.activeId())
    assertEquals("a", store.loadActive()?.id)
  }

  @Test fun corruptFileLoadsEmpty() {
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "profiles.json").writeText("{broken")
    assertEquals(emptyList<GatewayProfile>(), store.load())
    assertNull(store.activeId())
    assertNull(store.loadActive())
    // Malformed entries skipped, valid ones kept; name defaults to id.
    File(dir, "profiles.json").writeText(
      """{"profiles":[{"id":"ok","baseUrl":"http://h"} ,{"name":"no-id"},{"id":"no-url"},42]}"""
    )
    val loaded = store.load()
    assertEquals(1, loaded.size)
    assertEquals(GatewayProfile("ok", "ok", "http://h", "", ""), loaded[0])
  }

  @Test fun saveEmptyClearsActive() {
    store.save(listOf(profile("a")))
    store.save(emptyList())
    assertEquals(emptyList<GatewayProfile>(), store.load())
    assertNull(store.activeId())
  }
}
