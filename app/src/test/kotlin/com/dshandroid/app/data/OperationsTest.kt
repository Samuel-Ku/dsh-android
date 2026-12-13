package com.dshandroid.app.data

import com.dshandroid.app.data.cache.OpRecord
import com.dshandroid.app.data.cache.OperationsJournal
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OperationsTest {
  private lateinit var root: File
  private lateinit var journal: OperationsJournal
  private var clockMs = 1_000_000L

  @Before fun setUp() {
    root = Files.createTempDirectory("ops-executor-test").toFile()
    journal = OperationsJournal(File(root, "cache"))
    clockMs = 1_000_000L
  }

  private class FakeTransport : OperationsTransport {
    var postStatus: OpStatus = OpStatus("running", null)
    var postError: Exception? = null
    var getError: Exception? = null
    val getScript = ArrayDeque<OpStatus?>()
    var posts = 0
    var gets = 0

    override suspend fun post(id: String, method: String, payload: JsonObject): OpStatus {
      posts++
      postError?.let { throw it }
      return postStatus
    }

    override suspend fun get(id: String): OpStatus? {
      gets++
      getError?.let { throw it }
      if (getScript.isEmpty()) return OpStatus("running", null)
      return if (getScript.size == 1) getScript.first() else getScript.removeFirst()
    }
  }

  private fun executor(transport: FakeTransport) = OperationsExecutor(
    transport = transport,
    journal = journal,
    scope = "scope-test",
    now = { clockMs },
    delayFn = { ms -> clockMs += ms },
  )

  private fun payload() = buildJsonObject {
    put("sessionId", "s1")
    put("content", JsonArray(listOf(JsonPrimitive("hi"))))
  }

  // -- parsing / hashing --------------------------------------------------------

  @Test fun parseOpStatusShapes() {
    val complete = parseOpStatus(buildJsonObject {
      put("phase", "complete"); put("result", buildJsonObject { put("v", 1) })
    })!!
    assertEquals("complete", complete.phase)
    assertEquals(buildJsonObject { put("v", 1) }, complete.result)

    assertEquals("running", parseOpStatus(buildJsonObject { put("phase", "running") })!!.phase)
    assertNull(parseOpStatus(buildJsonObject { put("phase", "running") })!!.result)
    assertNull(parseOpStatus(buildJsonObject { put("result", 1) }))
    assertNull(parseOpStatus(buildJsonObject { put("phase", "  ") }))
    assertNull(parseOpStatus(null))
    assertNull(parseOpStatus(JsonArray(emptyList())))
  }

  @Test fun hashesStableAndSensitive() {
    val a = opIntentHash("session.prompt", payload())
    val b = opIntentHash("session.prompt", payload())
    assertEquals(a, b)
    assertEquals(64, a.length)
    assertTrue(a.matches(Regex("[0-9a-f]{64}")))
    assertFalse(a == opIntentHash("session.cancel", payload()))
    assertFalse(a == opIntentHash("session.prompt", buildJsonObject { put("sessionId", "s2") }))

    assertEquals(opScopeHash("http://h:1"), opScopeHash("http://h:1"))
    assertFalse(opScopeHash("http://h:1") == opScopeHash("http://h:2"))
    assertEquals(64, opScopeHash("http://h:1").length)
  }

  // -- executor flows -------------------------------------------------------------

  @Test fun happyPostRunningThenComplete() = runBlocking {
    val transport = FakeTransport()
    val expected = buildJsonObject { put("v", 1) }
    transport.postStatus = OpStatus("running", null)
    transport.getScript.add(OpStatus("complete", expected))
    val result = executor(transport).execute("session.prompt", payload(), sessionId = "s1")
    assertEquals(expected, result)
    assertEquals(1, transport.posts)
    assertTrue(journal.loadActive(clockMs).isEmpty())
  }

  @Test fun postCompletesImmediately() = runBlocking {
    val transport = FakeTransport()
    transport.postStatus = OpStatus("complete", JsonPrimitive("ok"))
    val result = executor(transport).execute("session.prompt", payload())
    assertEquals(JsonPrimitive("ok"), result)
    assertEquals(0, transport.gets)
    assertTrue(journal.loadActive(clockMs).isEmpty())
  }

  @Test fun completeWithoutResultReturnsJsonNull() = runBlocking {
    val transport = FakeTransport()
    transport.postStatus = OpStatus("complete", null)
    assertEquals(JsonNull, executor(transport).execute("session.prompt", payload()))
  }

  @Test fun dedupeIntentUsesGetFirstNoSecondPost() = runBlocking {
    val p = payload()
    journal.put(
      OpRecord(
        id = "existing-1", scope = "scope-test", intent = opIntentHash("session.prompt", p),
        method = "session.prompt", sessionId = "s1", createdAt = clockMs, phase = "running",
      )
    )
    val transport = FakeTransport()
    transport.getScript.add(OpStatus("complete", JsonPrimitive("deduped")))
    val result = executor(transport).execute("session.prompt", p)
    assertEquals(JsonPrimitive("deduped"), result)
    assertEquals(0, transport.posts)
    assertTrue(journal.loadActive(clockMs).isEmpty())
  }

  @Test fun rejectedForgetsAndThrows() = runBlocking {
    val transport = FakeTransport()
    transport.postStatus = OpStatus("rejected", JsonPrimitive("nope"))
    try {
      executor(transport).execute("session.prompt", payload())
      fail("expected GatewayException")
    } catch (e: GatewayException) {
      assertEquals("rpc-rejected", e.code)
      assertTrue(e.message!!.contains("nope"))
    }
    assertTrue(journal.loadActive(clockMs).isEmpty())
  }

  @Test fun unknownPhaseMarksUnknownPending() = runBlocking {
    val transport = FakeTransport()
    transport.postStatus = OpStatus("unknown", null)
    try {
      executor(transport).execute("session.prompt", payload())
      fail("expected OperationsPendingException")
    } catch (e: OperationsPendingException) {
      assertFalse(e.receiptMissing)
      assertEquals("unconfirmed:${e.operationId}", e.message)
    }
    val rows = journal.loadActive(clockMs)
    assertEquals(1, rows.size)
    assertEquals("unknown", rows[0].phase)
  }

  @Test fun get404ForExistingMarksReceiptMissing() = runBlocking {
    val p = payload()
    journal.put(
      OpRecord(
        id = "existing-2", scope = "scope-test", intent = opIntentHash("session.prompt", p),
        method = "session.prompt", sessionId = "s1", createdAt = clockMs, phase = "running",
      )
    )
    val transport = FakeTransport()
    transport.getScript.add(null)
    try {
      executor(transport).execute("session.prompt", p)
      fail("expected OperationsPendingException")
    } catch (e: OperationsPendingException) {
      assertTrue(e.receiptMissing)
    }
    val rows = journal.loadActive(clockMs)
    assertEquals(1, rows.size)
    assertTrue(rows[0].receiptMissing)
    assertEquals("unknown", rows[0].phase)
  }

  @Test fun auth401ForgetsAndRethrows() = runBlocking {
    val transport = FakeTransport()
    transport.postError = GatewayException(code = "AUTH", httpStatus = 401, message = "Unauthorized")
    try {
      executor(transport).execute("session.prompt", payload())
      fail("expected GatewayException 401")
    } catch (e: GatewayException) {
      assertEquals(401, e.httpStatus)
    }
    assertTrue(journal.loadActive(clockMs).isEmpty())
  }

  @Test fun serverErrorOnPostIsAmbiguousPending() = runBlocking {
    val transport = FakeTransport()
    transport.postError = GatewayException(code = "http-500", httpStatus = 500, message = "boom")
    try {
      executor(transport).execute("session.prompt", payload())
      fail("expected OperationsPendingException")
    } catch (e: OperationsPendingException) {
      assertFalse(e.receiptMissing)
    }
    assertEquals("unknown", journal.loadActive(clockMs).single().phase)
  }

  @Test fun pollDeadlineLandsPending() = runBlocking {
    val transport = FakeTransport() // get defaults to running forever
    val exec = executor(transport)
    val start = clockMs
    try {
      exec.execute("session.prompt", payload())
      fail("expected OperationsPendingException at deadline")
    } catch (e: OperationsPendingException) {
      assertFalse(e.receiptMissing)
    }
    assertTrue("clock advanced past deadline: ${clockMs - start}", clockMs - start >= 90_000L)
    assertEquals("unknown", journal.loadActive(clockMs).single().phase)
  }

  @Test fun checkFlows() = runBlocking {
    val exec = executor(FakeTransport())
    fun seed(id: String) = journal.put(
      OpRecord(id, "scope-test", "intent-$id", "m", "s1", clockMs, "running")
    )
    // complete -> forget + return status
    seed("c1")
    val t1 = FakeTransport().apply { getScript.add(OpStatus("complete", JsonPrimitive(1))) }
    assertEquals("complete", executor(t1).check("c1")!!.phase)
    assertTrue(journal.loadActive(clockMs).none { it.id == "c1" })
    // missing -> mark receiptMissing + null
    seed("c2")
    val t2 = FakeTransport().apply { getScript.add(null) }
    assertNull(executor(t2).check("c2"))
    assertTrue(journal.loadActive(clockMs).single { it.id == "c2" }.receiptMissing)
    // running -> mark unknown + return status
    seed("c3")
    val t3 = FakeTransport().apply { getScript.add(OpStatus("running", null)) }
    assertEquals("running", executor(t3).check("c3")!!.phase)
    assertEquals("unknown", journal.loadActive(clockMs).single { it.id == "c3" }.phase)
  }

  @Test fun dismissOnlyUnknownRows() {
    val exec = executor(FakeTransport())
    journal.put(OpRecord("u1", "scope-test", "i1", "m", "s1", clockMs, "unknown"))
    journal.put(OpRecord("r1", "scope-test", "i2", "m", "s1", clockMs, "running"))
    assertFalse(exec.dismiss("r1"))
    assertTrue(exec.dismiss("u1"))
    assertFalse(exec.dismiss("u1"))
    assertEquals(listOf("r1"), exec.pending().map { it.id })
  }
}
