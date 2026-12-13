package com.dshandroid.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ApprovalJournalTest {
  private lateinit var root: File
  private lateinit var journal: ApprovalJournal

  @Before fun setUp() {
    root = Files.createTempDirectory("approval-journal-test").toFile()
    journal = ApprovalJournal(File(root, "cache"))
  }

  private fun rec(ts: Long, outcome: String = "allowed-once") = ApprovalRecord(
    ts = ts,
    sessionId = "s1",
    kind = "approval",
    toolName = "bash",
    outcome = outcome,
    detail = "detail-$ts",
  )

  @Test fun appendLoadNewestFirst() {
    journal.append(rec(100))
    journal.append(rec(200, outcome = "rejected"))
    journal.append(rec(300))
    assertEquals(listOf(300L, 200L, 100L), journal.load().map { it.ts })
    assertEquals(listOf(300L, 200L), journal.load(limit = 2).map { it.ts })
  }

  @Test fun roundtripPreservesAllFields() {
    val r = ApprovalRecord(42L, "sess", "question", null, "answered", null)
    journal.append(r)
    assertEquals(listOf(r), journal.load())
    assertTrue(File(File(root, "cache"), "approvals.jsonl").isFile)
  }

  @Test fun identicalRecordsAreKeptNoDedupe() {
    journal.append(rec(1))
    journal.append(rec(1))
    assertEquals(2, journal.load().size)
  }

  @Test fun capDropsOldest() {
    repeat(505) { journal.append(rec(it.toLong())) }
    val loaded = journal.load(limit = 1000)
    assertEquals(500, loaded.size)
    assertEquals(504L, loaded.first().ts)
    assertEquals(5L, loaded.last().ts)
  }

  @Test fun corruptLinesSkippedOnLoad() {
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "approvals.jsonl").writeText(
      listOf(
        """{"ts":1,"sessionId":"s1","kind":"approval","outcome":"allowed-once"}""",
        "garbage",
        """{"ts":2,"kind":"approval","outcome":"rejected"}""",
        """{"ts":3,"sessionId":"s1","kind":"approval","toolName":"read","outcome":"rejected","detail":"no"}""",
      ).joinToString("\n")
    )
    val loaded = journal.load()
    assertEquals(listOf(3L, 1L), loaded.map { it.ts })
    assertEquals("read", loaded[0].toolName)
    assertEquals("no", loaded[0].detail)
  }

  @Test fun missingFileLoadsEmptyAndClearWorks() {
    assertEquals(emptyList<ApprovalRecord>(), journal.load())
    journal.append(rec(1))
    journal.clear()
    assertEquals(emptyList<ApprovalRecord>(), journal.load())
    // Appending after clear starts a fresh journal.
    journal.append(rec(9))
    assertEquals(listOf(9L), journal.load().map { it.ts })
  }
}
