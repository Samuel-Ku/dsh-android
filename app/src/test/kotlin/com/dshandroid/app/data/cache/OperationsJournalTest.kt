package com.dshandroid.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OperationsJournalTest {
  private lateinit var root: File
  private lateinit var journal: OperationsJournal

  @Before fun setUp() {
    root = Files.createTempDirectory("ops-journal-test").toFile()
    journal = OperationsJournal(File(root, "cache"))
  }

  private fun rec(id: String, createdAt: Long, phase: String = "running") = OpRecord(
    id = id,
    scope = "scope-1",
    intent = "intent-$id",
    method = "session.prompt",
    sessionId = "s1",
    createdAt = createdAt,
    phase = phase,
  )

  @Test fun putLoadActiveOldestFirst() {
    journal.put(rec("b", 200))
    journal.put(rec("a", 100))
    journal.put(rec("c", 300))
    assertEquals(listOf("a", "b", "c"), journal.loadActive(now = 1_000).map { it.id })
  }

  @Test fun putUpsertsById() {
    journal.put(rec("x", 100))
    journal.put(rec("x", 100, phase = "unknown"))
    val loaded = journal.loadActive(1_000)
    assertEquals(1, loaded.size)
    assertEquals("unknown", loaded[0].phase)
  }

  @Test fun expiry24hBoundary() {
    val now = 100L * 60 * 60 * 1000
    journal.put(rec("old", now - 25L * 60 * 60 * 1000))
    journal.put(rec("edge", now - OperationsJournal.ACTIVE_WINDOW_MS))
    journal.put(rec("fresh", now - 60_000))
    assertEquals(listOf("edge", "fresh"), journal.loadActive(now).map { it.id })
  }

  @Test fun cap100KeepsNewest() {
    repeat(105) { journal.put(rec("id$it", it.toLong())) }
    val loaded = journal.loadActive(now = 10_000)
    assertEquals(100, loaded.size)
    assertEquals("id5", loaded.first().id)
    assertEquals("id104", loaded.last().id)
  }

  @Test fun markUnknownAndForget() {
    journal.put(rec("x", 100))
    journal.markUnknown("x", receiptMissing = true)
    val marked = journal.loadActive(1_000).single()
    assertEquals("unknown", marked.phase)
    assertTrue(marked.receiptMissing)
    journal.forget("x")
    assertEquals(emptyList<OpRecord>(), journal.loadActive(1_000))
    // Forgetting/marking absent ids is a no-op, never throws.
    journal.forget("ghost")
    journal.markUnknown("ghost", receiptMissing = false)
  }

  @Test fun roundtripAllFields() {
    val r = OpRecord("id1", "scopeX", "intentY", "goal.pause", "sess9", 4242L, "unknown", receiptMissing = true)
    journal.put(r)
    assertEquals(listOf(r), journal.loadActive(10_000))
    assertTrue(File(File(root, "cache"), "ops.jsonl").isFile)
  }

  @Test fun corruptLinesSkipped() {
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "ops.jsonl").writeText(
      listOf(
        """{"id":"ok1","scope":"s","intent":"i","method":"m","sessionId":"s1","createdAt":100,"phase":"running","receiptMissing":false}""",
        "garbage{",
        """{"scope":"missing-id"}""",
        """{"id":"ok2","scope":"s","intent":"i","method":"m","sessionId":"s1","createdAt":200,"phase":"unknown"}""",
      ).joinToString("\n")
    )
    assertEquals(listOf("ok1", "ok2"), journal.loadActive(10_000).map { it.id })
  }

  @Test fun missingFileLoadsEmpty() {
    assertEquals(emptyList<OpRecord>(), journal.loadActive(123L))
  }
}
