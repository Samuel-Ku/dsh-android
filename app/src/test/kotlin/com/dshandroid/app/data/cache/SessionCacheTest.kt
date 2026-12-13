package com.dshandroid.app.data.cache

import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.SessionSummary
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SessionCacheTest {
  private lateinit var root: File
  private lateinit var cache: SessionCache

  @Before fun setUp() {
    root = Files.createTempDirectory("session-cache-test").toFile()
    cache = SessionCache(File(root, "cache"))
  }

  private fun evt(seq: Long, type: String = "user/message", text: String = "m$seq") = ChatEvent(
    seq = seq,
    type = type,
    time = seq * 1000L,
    data = buildJsonObject { put("message", buildJsonObject { put("content", text) }) },
  )

  private fun summary(id: String, title: String, projections: JsonObject? = null) = SessionSummary(
    sessionId = id,
    title = title,
    cwd = "/work/$id",
    workspaceId = "w-$id",
    running = true,
    blank = false,
    origin = "user",
    createdAt = 111L,
    updatedAt = 222L,
    projections = projections,
  )

  @Test fun appendAndDedupeBySeq() {
    cache.appendEvents("s1", listOf(evt(1), evt(2), evt(3)))
    cache.appendEvents("s1", listOf(evt(2, text = "DUPE"), evt(4)))
    val loaded = cache.loadEvents("s1")
    assertEquals(listOf(1L, 2L, 3L, 4L), loaded.map { it.seq })
    // First occurrence wins: the dupe payload never replaces the original.
    assertTrue(loaded[1].data.toString().contains("\"m2\""))
    assertFalse(loaded[1].data.toString().contains("DUPE"))
  }

  @Test fun appendDedupesWithinBatch() {
    cache.appendEvents("s1", listOf(evt(5, text = "first"), evt(5, text = "second")))
    val loaded = cache.loadEvents("s1")
    assertEquals(1, loaded.size)
    assertTrue(loaded[0].data.toString().contains("first"))
  }

  @Test fun emptyAppendIsNoop() {
    cache.appendEvents("s1", emptyList())
    assertEquals(emptyList<ChatEvent>(), cache.loadEvents("s1"))
    assertFalse(File(File(root, "cache"), "events").exists())
  }

  @Test fun capTrimmingDropsOldest() {
    val many = (1L..2100L).map { evt(it) }
    cache.appendEvents("big", many)
    val loaded = cache.loadEvents("big", limit = 5000)
    assertEquals(2000, loaded.size)
    assertEquals(101L, loaded.first().seq)
    assertEquals(2100L, loaded.last().seq)
  }

  @Test fun loadLimitAndOrder() {
    cache.appendEvents("s1", listOf(evt(3), evt(1), evt(2)))
    assertEquals(listOf(1L, 2L, 3L), cache.loadEvents("s1").map { it.seq })
    assertEquals(listOf(2L, 3L), cache.loadEvents("s1", limit = 2).map { it.seq })
    assertEquals(emptyList<Long>(), cache.loadEvents("s1", limit = 0).map { it.seq })
  }

  @Test fun corruptLinesSkipped() {
    val dir = File(File(root, "cache"), "events").apply { mkdirs() }
    File(dir, "s1.jsonl").writeText(
      listOf(
        """{"seq":1,"type":"user/message","time":1000,"data":{}}""",
        "this is not json",
        "",
        """{"seq":2,"type":"assistant/message","time":2000,"data":{"x":1}}""",
        """{"broken":true}""",
        """{"seq":2,"type":"dupe","time":9999,"data":{}}""",
      ).joinToString("\n")
    )
    val loaded = cache.loadEvents("s1")
    assertEquals(listOf(1L, 2L), loaded.map { it.seq })
    assertEquals("assistant/message", loaded[1].type)
  }

  @Test fun dataRoundTripsNested() {
    val tricky = ChatEvent(
      seq = 9,
      type = "assistant/message",
      time = 123456789L,
      data = buildJsonObject {
        put("message", buildJsonObject { put("content", "nz: [1,2,{\"k\":\"v\"}]") })
        put("n", 42L)
      },
    )
    cache.appendEvents("s1", listOf(tricky))
    assertEquals(listOf(tricky), cache.loadEvents("s1"))
  }

  @Test fun sessionsRoundtripWithProjectionsShape() {
    val withGoal = summary(
      "s1", "First",
      projections = buildJsonObject {
        put("title", "First")
        put("goal", buildJsonObject { put("objective", "ship it") })
      },
    )
    val plain = summary("s2", "Second")
    cache.saveSessions(listOf(withGoal, plain))

    // On-disk: title nested under projections.values.title, as on the wire.
    val raw = File(File(root, "cache"), "sessions.json").readText()
    assertTrue(raw.contains("\"projections\""))
    assertTrue(raw.contains("\"values\""))
    assertTrue(raw.contains("\"title\":\"First\""))

    val loaded = cache.loadSessions()
    assertEquals(2, loaded.size)
    assertEquals("s1", loaded[0].sessionId)
    assertEquals("First", loaded[0].title)
    assertEquals("/work/s1", loaded[0].cwd)
    assertTrue(loaded[0].running)
    assertEquals(222L, loaded[0].updatedAt)
    // Retained projections survive the roundtrip (superset of the title shape).
    assertTrue(loaded[0].projections.toString().contains("ship it"))
    assertEquals("Second", loaded[1].title)
    assertEquals(buildJsonObject { put("title", "Second") }, loaded[1].projections)
  }

  @Test fun missingDirAndFilesLoadEmpty() {
    val fresh = SessionCache(File(root, "does-not-exist"))
    assertEquals(emptyList<ChatEvent>(), fresh.loadEvents("anything"))
    assertEquals(emptyList<SessionSummary>(), fresh.loadSessions())
    // Corrupt sessions file -> empty, no throw.
    val badDir = File(root, "bad").apply { mkdirs() }
    File(badDir, "sessions.json").writeText("{oops")
    assertEquals(emptyList<SessionSummary>(), SessionCache(badDir).loadSessions())
  }

  @Test fun sanitizedIdsStayInsideDir() {
    cache.appendEvents("../../x", listOf(evt(1)))
    val safe = cache.loadEvents("../../x")
    assertEquals(listOf(1L), safe.map { it.seq })
    // The traversal target must not exist outside the cache dir.
    assertFalse(File(root, "x.jsonl").exists())
    assertFalse(File(File(root, "cache"), "x.jsonl").exists())
    val inside = File(File(File(root, "cache"), "events"), SessionCache.sanitize("../../x") + ".jsonl")
    assertTrue(inside.isFile)
    assertEquals("______x", SessionCache.sanitize("../../x"))
    assertEquals("_", SessionCache.sanitize(""))
  }

  @Test fun clearSessionAndClearAll() {
    cache.appendEvents("s1", listOf(evt(1)))
    cache.appendEvents("s2", listOf(evt(1)))
    cache.saveSessions(listOf(summary("s1", "One")))
    cache.clearSession("s1")
    assertEquals(emptyList<ChatEvent>(), cache.loadEvents("s1"))
    assertEquals(1, cache.loadEvents("s2").size)
    cache.clearAll()
    assertEquals(emptyList<ChatEvent>(), cache.loadEvents("s2"))
    assertEquals(emptyList<SessionSummary>(), cache.loadSessions())
  }

  @Test fun saveSessionsEmptyClearsFile() {
    cache.saveSessions(listOf(summary("s1", "One")))
    cache.saveSessions(emptyList())
    assertEquals(emptyList<SessionSummary>(), cache.loadSessions())
  }
}
