package com.dshandroid.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ComposerPrefsStoreTest {
  private lateinit var root: File
  private lateinit var store: ComposerPrefsStore

  @Before fun setUp() {
    root = Files.createTempDirectory("composer-prefs-test").toFile()
    store = ComposerPrefsStore(File(root, "cache"))
  }

  @Test fun defaultsPreserveCurrentBehaviorWhenMissing() {
    // Today's behavior: Enter inserts a newline, tool calls are visible.
    assertEquals(ComposerPrefs(enterToSend = false, hideToolCalls = false), store.load())
    assertEquals(ComposerPrefs(), store.load())
  }

  @Test fun defaultsWhenCorrupt() {
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "composer-prefs.json").writeText("not json at all")
    assertEquals(ComposerPrefs(), store.load())
    File(dir, "composer-prefs.json").writeText("{broken")
    assertEquals(ComposerPrefs(), store.load())
  }

  @Test fun roundtrip() {
    store.save(ComposerPrefs(enterToSend = true, hideToolCalls = true))
    assertEquals(ComposerPrefs(enterToSend = true, hideToolCalls = true), store.load())
    assertTrue(File(File(root, "cache"), "composer-prefs.json").isFile)
    store.save(ComposerPrefs(enterToSend = true, hideToolCalls = false))
    assertEquals(ComposerPrefs(enterToSend = true, hideToolCalls = false), store.load())
    store.save(ComposerPrefs(enterToSend = false, hideToolCalls = true))
    assertEquals(ComposerPrefs(enterToSend = false, hideToolCalls = true), store.load())
    store.save(ComposerPrefs())
    assertEquals(ComposerPrefs(), store.load())
  }

  @Test fun partialAndMalformedFallbackPerField() {
    val dir = File(root, "cache").apply { mkdirs() }
    // Present fields win, absent fields default (same pattern as NotifyPrefsStoreTest).
    File(dir, "composer-prefs.json").writeText("""{"enterToSend":true}""")
    assertEquals(ComposerPrefs(enterToSend = true, hideToolCalls = false), store.load())
    File(dir, "composer-prefs.json").writeText("""{"hideToolCalls":true}""")
    assertEquals(ComposerPrefs(enterToSend = false, hideToolCalls = true), store.load())
    // Non-boolean values fall back per field, never crash.
    File(dir, "composer-prefs.json").writeText("""{"enterToSend":"yes","hideToolCalls":true}""")
    assertEquals(ComposerPrefs(enterToSend = false, hideToolCalls = true), store.load())
  }

  @Test fun overwriteSameStore() {
    store.save(ComposerPrefs(enterToSend = true, hideToolCalls = true))
    store.save(ComposerPrefs(enterToSend = false, hideToolCalls = false))
    assertEquals(ComposerPrefs(), store.load())
  }
}
