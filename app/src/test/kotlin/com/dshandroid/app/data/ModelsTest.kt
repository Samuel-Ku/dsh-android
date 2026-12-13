package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun obj(s: String): JsonObject = json.parseToJsonElement(s).let { it as JsonObject }

  @Test fun parseSessionSummary_titleFromProjectionsOnly() {
    val item = obj(
      """{"sessionId":"s1","cwd":"/work","workspaceId":"w1","running":true,"blank":false,"origin":"user",""" +
        """"createdAt":1700000000000,"updatedAt":1700000001000,"parentSessionId":"p0",""" +
        """"projections":{"values":{"title":"My session"}}}"""
    )
    val s = parseSessionSummary(item)!!
    assertEquals("s1", s.sessionId)
    assertEquals("My session", s.title)
    assertEquals("/work", s.cwd)
    assertEquals("w1", s.workspaceId)
    assertTrue(s.running)
    assertEquals(1_700_000_000_000L, s.createdAt)
    assertEquals("p0", s.parentSessionId)
  }

  @Test fun parseSessionSummary_missingTitleAndId() {
    assertEquals("", parseSessionSummary(obj("""{"sessionId":"s2"}"""))!!.title)
    assertNull(parseSessionSummary(obj("""{"cwd":"/x"}""")))
  }

  @Test fun parseMessage_textThinkingAndInlineImage() {
    val ev = parseChatEvent(
      obj("""{"seq":7,"type":"assistant/message","time":1700000000000,"data":{"message":{"role":"assistant","content":[{"type":"text","text":"hi"},{"type":"thinking","text":"hmm"},{"type":"image","mediaType":"image/png","data":"QUJD"}]}}}""")
    )!!
    assertEquals(7L, ev.seq)
    val parsed = ev.parseMessage()!!
    assertEquals("assistant", parsed.role)
    assertEquals(3, parsed.blocks.size)
    assertEquals(ParsedBlock.Text("hi"), parsed.blocks[0])
    assertEquals(ParsedBlock.Thinking("hmm"), parsed.blocks[1])
    assertEquals(ParsedBlock.ImageInline("image/png", "QUJD"), parsed.blocks[2])
  }

  @Test fun parseMessage_imageRefAndFileRef() {
    val ev = parseChatEvent(
      obj("""{"seq":1,"type":"user/message","time":0,"data":{"content":[{"type":"image","attachment":{"attachmentId":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","mediaType":"image/jpeg","bytes":12,"width":3,"height":4,"name":"a.jpg"}},{"type":"file","attachment":{"attachmentId":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","name":"notes.txt"},"receiptId":"rcpt1"}]}}""")
    )!!
    val blocks = ev.parseMessage()!!.blocks
    val image = blocks[0] as ParsedBlock.ImageRef
    assertEquals("image/jpeg", image.ref.mediaType)
    assertEquals(12L, image.ref.bytes)
    assertEquals(3, image.ref.width)
    val file = blocks[1] as ParsedBlock.FileRef
    assertEquals("notes.txt", file.name)
    assertEquals("rcpt1", file.receiptId)
  }

  @Test fun parseMessage_nonMessageEventIsNull() {
    val ev = parseChatEvent(obj("""{"seq":2,"type":"tool/call","time":0,"data":{"name":"read"}}"""))!!
    assertNull(ev.parseMessage())
    assertEquals("read", ev.toolCall()?.name)
  }

  @Test fun toolResult_errorAndCallIdFromSource() {
    val ev = parseChatEvent(
      obj("""{"seq":3,"type":"tool/result","time":0,"data":{"message":{"source":{"callId":"c9"}},"result":"boom","ok":false}}""")
    )!!
    val r = ev.toolResult()!!
    assertEquals("c9", r.callId)
    assertEquals("boom", r.resultText)
    assertTrue(r.isError)
  }

  @Test fun reasoningDelta_legacyChunks() {
    val start = parseChatEvent(obj("""{"seq":1,"type":"assistant/chunk","time":0,"data":{"turn":2,"step":1,"chunk":{"type":"block-start","blockType":"reasoning","index":0}}}"""))!!
    assertEquals("", start.reasoningDelta()!!.text)
    val delta = parseChatEvent(obj("""{"seq":2,"type":"assistant/chunk","time":0,"data":{"turn":2,"step":1,"chunk":{"type":"reasoning-delta","index":0,"text":"think"}}}"""))!!
    val rb = delta.reasoningDelta()!!
    assertEquals(2, rb.turn)
    assertEquals("think", rb.text)
    val chunks = parseChatEvent(obj("""{"seq":3,"type":"reasoning-chunks","time":0,"data":{"turn":1,"step":0,"index":2,"texts":["a","b"]}}"""))!!
    assertEquals("ab", chunks.reasoningDelta()!!.text)
  }

  @Test fun classifyFrames_mainKinds() {
    val approval = classifyFrame(
      "rpc-1",
      obj("""{"type":"approval/requested","sessionId":"s1","approvalId":"a1","toolName":"bash","reason":"run it"}"""),
    ) as RealtimeFrame.ApprovalRequested
    assertEquals("rpc-1", approval.rpcId)
    assertEquals("bash", approval.toolName)

    val question = classifyFrame(
      null,
      obj("""{"type":"question/requested","rpcId":"rpc-2","sessionId":"s1","questions":[{"id":"q1","question":"Pick?","header":"Choice","multiSelect":true,"options":[{"label":"One","description":"first"}]}]}"""),
    ) as RealtimeFrame.QuestionRequested
    assertEquals("rpc-2", question.rpcId)
    assertEquals("One", question.questions[0].options[0].label)
    assertTrue(question.questions[0].multiSelect)

    val sessionEvent = classifyFrame(
      null,
      obj("""{"type":"session/event","sessionId":"s1","replay":true,"event":{"seq":9,"type":"user/message","time":5,"data":{}}}"""),
    ) as RealtimeFrame.SessionEvent
    assertEquals(9L, sessionEvent.event.seq)
    assertTrue(sessionEvent.replay)

    val reasoning = classifyFrame(
      null,
      obj("""{"type":"session/reasoning","sessionId":"s1","partialReasoning":[{"turn":1,"step":2,"index":0,"text":"t"}]}"""),
    ) as RealtimeFrame.Reasoning
    assertEquals("t", reasoning.blocks[0].text)

    val host = classifyFrame(null, obj("""{"type":"host/session-status","sessionId":"s1","running":true}"""))
    assertTrue(host is RealtimeFrame.HostChanged)

    val other = classifyFrame("r3", obj("""{"type":"session/queue","sessionId":"s1","items":[]}"""))
    assertTrue(other is RealtimeFrame.Other)
    assertEquals("r3", other.rpcId)
  }

  @Test fun parseTime_isoAndEpoch() {
    assertEquals(1_700_000_000_000L, parseTimeToEpochMs(json.parseToJsonElement("1700000000000")))
    assertEquals(1_700_000_000_000L, parseTimeToEpochMs(json.parseToJsonElement("\"2023-11-14T22:13:20Z\"")))
    assertEquals(1_700_000_000_500L, parseTimeToEpochMs(json.parseToJsonElement("\"2023-11-14T22:13:20.500+00:00\"")))
    assertEquals(0L, parseTimeToEpochMs(null))
    assertEquals(0L, parseTimeToEpochMs(json.parseToJsonElement("\"not-a-time\"")))
  }

  @Test fun slashCommand_detection() {
    assertTrue(isSlashCommandText("/compact"))
    assertTrue(isSlashCommandText("  /model x"))
    assertEquals(false, isSlashCommandText("/compact", hasAttachments = true))
    assertEquals(false, isSlashCommandText("hello"))
  }
}
