package com.dshandroid.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OutboxStoreTest {
  private lateinit var root: File
  private lateinit var store: OutboxStore

  @Before fun setUp() {
    root = Files.createTempDirectory("outbox-test").toFile()
    store = OutboxStore(File(root, "cache"))
  }

  private fun entry(id: String, sessionId: String = "s1", text: String = "msg-$id", createdAt: Long = 0L) =
    OutboxEntry(id, sessionId, text, createdAt)

  @Test fun roundtripPreservesOrderAndFields() {
    val a = entry("a", createdAt = 100)
    val b = entry("b", text = "hello \"world\"\nline2", createdAt = 200)
    val c = entry("c", sessionId = "s2", createdAt = 300)
    assertTrue(store.append(a))
    assertTrue(store.append(b))
    assertTrue(store.append(c))
    assertEquals(listOf(a, b, c), store.load())
    assertEquals(3, store.size())
  }

  @Test fun capRefusesNewestWithoutDroppingQueued() {
    repeat(100) { i -> assertTrue("append $i must succeed", store.append(entry("id-$i"))) }
    assertFalse(store.append(entry("overflow")))
    assertEquals(100, store.size())
    val loaded = store.load()
    assertEquals("id-0", loaded.first().id)
    assertEquals("id-99", loaded.last().id)
    // After one removal there is room again.
    store.remove("id-0")
    assertTrue(store.append(entry("overflow")))
    assertEquals("overflow", store.load().last().id)
  }

  @Test fun blankEntriesRefused() {
    assertFalse(store.append(entry("")))
    assertFalse(store.append(entry("x", sessionId = " ")))
    assertFalse(store.append(entry("x", text = "")))
    assertEquals(0, store.size())
  }

  @Test fun dedupeIdsNotEnforcedButRemoveWorks() {
    // Duplicate ids are caller's concern; remove(id) drops all matches.
    assertTrue(store.append(entry("dup", text = "one")))
    assertTrue(store.append(entry("dup", text = "two")))
    assertEquals(2, store.size())
    store.remove("dup")
    assertEquals(0, store.size())
  }

  @Test fun removeAndClearSessionIsolation() {
    store.append(entry("a", sessionId = "s1"))
    store.append(entry("b", sessionId = "s1"))
    store.append(entry("c", sessionId = "s2"))
    store.remove("a")
    assertEquals(listOf("b", "c"), store.load().map { it.id })
    store.clearSession("s1")
    assertEquals(listOf("c"), store.load().map { it.id })
    // Clearing a session with nothing queued is a no-op.
    store.clearSession("ghost")
    assertEquals(1, store.size())
    store.remove("ghost")
    assertEquals(1, store.size())
  }

  @Test fun corruptAndBlankLinesSkipped() {
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "outbox.jsonl").writeText(
      listOf(
        """{"id":"ok1","sessionId":"s1","text":"hi","createdAt":1}""",
        "garbage",
        "",
        """{"id":"","sessionId":"s1","text":"blank id"}""",
        """{"id":"ok2","sessionId":"s1","text":"  "}""",
        """{"id":"ok3","sessionId":"","text":"blank session"}""",
        """{"id":"ok4","sessionId":"s2","text":"kept"}""",
      ).joinToString("\n")
    )
    assertEquals(listOf("ok1", "ok4"), store.load().map { it.id })
    assertEquals(2, store.size())
  }

  @Test fun missingFileLoadsEmpty() {
    assertEquals(emptyList<OutboxEntry>(), store.load())
    assertEquals(0, store.size())
  }

  @Test fun loadCapEnforcedView() {
    // Hand-grown file beyond cap: load() still returns at most 100 (newest).
    val dir = File(root, "cache").apply { mkdirs() }
    val lines = (0 until 105).map { i ->
      """{"id":"id-$i","sessionId":"s1","text":"t$i","createdAt":$i}"""
    }
    File(dir, "outbox.jsonl").writeText(lines.joinToString("\n"))
    val loaded = store.load()
    assertEquals(100, loaded.size)
    assertEquals("id-5", loaded.first().id)
    assertEquals("id-104", loaded.last().id)
    // size() reports valid lines as stored; append refuses while at/over cap.
    assertFalse(store.append(entry("one-more")))
  }
}
