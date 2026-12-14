package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModelsTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun obj(s: String): JsonObject = json.parseToJsonElement(s).let { it as JsonObject }
  private fun el(s: String): JsonElement = json.parseToJsonElement(s)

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

  // -- Batch 1: projections retention + accessors -----------------------------

  @Test fun projections_retainedOnSessionSummary() {
    val item = obj(
      """{"sessionId":"s1","projections":{"kind":"sequenced","asOfSeq":3,"values":{"title":"T","goal":{"objective":"ship it","phase":"active"},"todos":{"items":[{"content":"one","status":"completed"},{"content":"two","status":"in_progress"}]},"contextPressure":{"pressureTokens":500,"contextWindow":1000},"tokenUsage":{"inputTokens":12000,"outputTokens":4500},"sessionStats":{"turns":3,"steps":9}}}}"""
    )
    val s = parseSessionSummary(item)!!
    assertEquals("T", s.title)
    val values = s.projectionsValues()
    assertEquals("ship it", values.goalText())
    assertEquals("active", values.goalPhase())
    assertEquals(listOf(TodoItem("one", true), TodoItem("two", false)), values.todos())
    assertEquals(0.5, values.contextPressure()!!, 1e-9)
    assertEquals("in 12k · out 4.5k · turns 3 · steps 9", values.tokenUsageText())
  }

  @Test fun projections_absentAndMalformedAreNull() {
    val noProj = parseSessionSummary(obj("""{"sessionId":"s2"}"""))!!
    assertNull(noProj.projections)
    assertNull(noProj.projectionsValues().goalText())
    assertEquals(emptyList<TodoItem>(), noProj.projectionsValues().todos())
    assertNull(projectionsValuesOf(json.parseToJsonElement("\"nope\"")))
    assertNull(projectionsValuesOf(json.parseToJsonElement("42")))
    assertNull(projectionsValuesOf(null))
    // Direct values map (no wrapper) is accepted as-is.
    assertEquals("active", projectionsValuesOf(obj("""{"goalPhase":"active"}""")).goalPhase())
  }

  @Test fun accessors_nullReceiverNeverThrows() {
    val none: JsonObject? = null
    assertNull(none.goalText())
    assertNull(none.goalPhase())
    assertEquals(emptyList<TodoItem>(), none.todos())
    assertNull(none.planJson())
    assertNull(none.contextPressure())
    assertNull(none.tokenUsageText())
  }

  @Test fun accessors_goalWrappedDirectAndAbsent() {
    assertEquals("obj", obj("""{"goal":{"goal":{"objective":"obj","phase":"paused"}}}""").goalText())
    assertEquals("paused", obj("""{"goal":{"goal":{"objective":"obj","phase":"paused"}}}""").goalPhase())
    assertEquals("direct string", obj("""{"goal":"direct string"}""").goalText())
    assertEquals("t", obj("""{"goal":{"text":"t"}}""").goalText())
    // Session title must never be mistaken for a goal.
    assertNull(obj("""{"title":"My session"}""").goalText())
    assertNull(obj("""{"goal":{"phase":"active"}}""").goalText())
    assertNull(obj("""{"goal":42}""").goalText())
    assertNull(obj("""{}""").goalPhase())
  }

  @Test fun accessors_todosShapes() {
    assertEquals(
      listOf(TodoItem("a", true), TodoItem("b", false), TodoItem("c", true)),
      obj("""{"todos":[{"text":"a","done":true},{"title":"b"},{"content":"c","status":"done"}]}""").todos(),
    )
    assertEquals(emptyList<TodoItem>(), obj("""{"todos":{"items":[]}}""").todos())
    assertEquals(emptyList<TodoItem>(), obj("""{"todos":"broken"}""").todos())
    assertEquals(emptyList<TodoItem>(), obj("""{}""").todos())
  }

  @Test fun accessors_planAndPressureVariants() {
    assertTrue(obj("""{"plan":{"steps":[1,2]}}""").planJson()?.get("steps") is kotlinx.serialization.json.JsonArray)
    assertNull(obj("""{}""").planJson())
    assertNull(obj("""{"plan":"nope"}""").planJson())

    assertEquals(0.42, obj("""{"contextPressure":0.42}""").contextPressure()!!, 1e-9)
    assertEquals(0.73, obj("""{"contextPressure":73}""").contextPressure()!!, 1e-9)
    assertEquals(0.25, obj("""{"contextPressure":{"ratio":0.25}}""").contextPressure()!!, 1e-9)
    assertEquals(0.8, obj("""{"contextPressure":{"percent":80}}""").contextPressure()!!, 1e-9)
    assertEquals(0.5, obj("""{"contextPressure":{"value":50}}""").contextPressure()!!, 1e-9)
    assertNull(obj("""{"contextPressure":{"pressureTokens":5}}""").contextPressure())
    assertNull(obj("""{"contextPressure":"high"}""").contextPressure())
    assertNull(obj("""{}""").contextPressure())
  }

  @Test fun tokenUsageText_absentIsNull() {
    assertNull(obj("""{}""").tokenUsageText())
    assertNull(obj("""{"tokenUsage":{"other":1}}""").tokenUsageText())
    assertEquals("in 900", obj("""{"tokenUsage":{"inputTokens":900}}""").tokenUsageText())
  }

  @Test fun toolResult_messageEnvelopeBlocks() {
    val ev = parseChatEvent(
      obj("""{"seq":5,"type":"tool/result","time":0,"data":{"callId":"c1","message":{"source":{"callId":"c1"},"content":[{"type":"tool-result","text":"line one"},{"type":"text","text":" line two"}]}}}""")
    )!!
    val r = ev.toolResult()!!
    assertEquals("c1", r.callId)
    assertEquals("line one line two", r.resultText)
    assertEquals(false, r.isError)
  }

  @Test fun toolResult_envelopeErrorAndContentArrayFallback() {
    val ev = parseChatEvent(
      obj("""{"seq":6,"type":"tool/result","time":0,"data":{"message":{"content":[{"type":"tool-result","content":[{"type":"text","text":"part1"},{"type":"text","text":"part2"}],"error":true}]}}}""")
    )!!
    val r = ev.toolResult()!!
    assertEquals("part1part2", r.resultText)
    assertTrue(r.isError)
  }

  @Test fun toolResult_plainResultStillWorks() {
    val ev = parseChatEvent(obj("""{"seq":7,"type":"tool/result","time":0,"data":{"result":"plain","ok":true}}"""))!!
    assertEquals("plain", ev.toolResult()!!.resultText)
    assertEquals(false, ev.toolResult()!!.isError)
  }

  // -- Batch 2: /fs/list parsing ------------------------------------------------

  @Test fun parseFsList_exactGatewayShape() {
    val result = parseFsListResult(
      obj(
        """{"path":"/home/user/proj","entries":[{"name":"src","path":"/home/user/proj/src","type":"dir","size":0,"mtimeMs":1700000000000},{"name":"main.kt","path":"/home/user/proj/main.kt","type":"file","size":1234,"mtimeMs":1700000001000},{"name":"README.md","path":"/home/user/proj/README.md","type":"file","size":55,"mtimeMs":1700000002000}],"roots":[{"path":"/home/user"}],"platform":"linux","separator":"/"}"""
      )
    )
    assertEquals("/home/user/proj", result.path)
    assertEquals(3, result.entries.size)
    // Server order (dirs first) preserved verbatim.
    assertEquals(FsEntryData("src", "/home/user/proj/src", true, 0L), result.entries[0])
    assertEquals(FsEntryData("main.kt", "/home/user/proj/main.kt", false, 1234L), result.entries[1])
    assertEquals(55L, result.entries[2].sizeBytes)
  }

  // -- Batch 2b: skills/subagents/workspace/fork/goal-ref parsing ---------------

  @Test fun parseSkills_shapesDedupeAndSkip() {
    val skills = parseSkills(
      obj("""{"skills":[{"name":"review","description":"Review code"},{"name":"plan","hint":"Make a plan"},{"name":"review","description":"dupe"},{"description":"nameless"},{"name":"  "},42]}""")
    )
    assertEquals(listOf(SkillInfo("review", "Review code"), SkillInfo("plan", "Make a plan")), skills)
    assertEquals(listOf(SkillInfo("a", null)), parseSkills(obj("""{"items":[{"name":"a"}]}""")))
    assertEquals(listOf(SkillInfo("b", "bee")), parseSkills(json.parseToJsonElement("""[{"name":"b","description":"bee"}]""")))
    assertEquals(emptyList<SkillInfo>(), parseSkills(null))
    assertEquals(emptyList<SkillInfo>(), parseSkills(obj("""{"skills":"broken"}""")))
  }

  @Test fun parseSubagents_shapesAndLabelFallbacks() {
    val subs = parseSubagents(
      obj(
        """{"entries":[{"id":"child-000000000001","label":"Researcher","activity":"running","completed":false,"kind":"task","mode":"async","hasChildren":true},{"id":"child-000000000002","name":"Coder"},{"id":"child-000000000003","completed":true,"reason":"done"},{"sessionId":"child-000000000004"},{}]}"""
      )
    )
    assertEquals(4, subs.size)
    assertEquals(SubagentInfo("child-000000000001", "Researcher", "running", false, "task", "async", true), subs[0])
    assertEquals(SubagentInfo("child-000000000002", "Coder", null, false, null, null, false), subs[1])
    assertEquals("child-000000", subs[2].label)
    assertTrue(subs[2].completed)
    assertEquals("child-000000000004", subs[3].id)
    assertEquals(emptyList<SubagentInfo>(), parseSubagents(null))
  }

  @Test fun parseWorkspaceValue_shapes() {
    assertEquals(
      Workspace("w1", "/p/one"),
      parseWorkspaceValue(obj("""{"workspace":{"workspaceId":"w1","path":"/p/one"}}"""), "/fallback"),
    )
    assertEquals(Workspace("w2", "/p/two"), parseWorkspaceValue(obj("""{"workspaceId":"w2","path":"/p/two"}"""), "/fallback"))
    assertEquals(Workspace("w3", "/fallback"), parseWorkspaceValue(obj("""{"id":"w3"}"""), "/fallback"))
    assertEquals(Workspace("w4", "/fallback"), parseWorkspaceValue(obj("""{"workspace":{"id":"w4"}}"""), "/fallback"))
    assertNull(parseWorkspaceValue(obj("""{"path":"/p"}"""), "/fallback"))
    assertNull(parseWorkspaceValue(null, "/p"))
  }

  @Test fun extractForkedSessionId_allShapes() {
    assertEquals("a", extractForkedSessionId(obj("""{"sessionId":"a"}""")))
    assertEquals("b", extractForkedSessionId(obj("""{"id":"b"}""")))
    assertEquals("c", extractForkedSessionId(obj("""{"childSessionId":"c"}""")))
    assertEquals("d", extractForkedSessionId(obj("""{"session":{"sessionId":"d"}}""")))
    assertEquals("e", extractForkedSessionId(obj("""{"session":{"id":"e"}}""")))
    assertEquals("f", extractForkedSessionId(obj("""{"fork":{"sessionId":"f"}}""")))
    assertEquals("g", extractForkedSessionId(obj("""{"fork":{"id":"g"}}""")))
    assertNull(extractForkedSessionId(obj("""{"ok":true}""")))
    assertNull(extractForkedSessionId(null))
  }

  @Test fun goalRef_wrappedDirectAndAbsent() {
    assertEquals("g1", obj("""{"goal":{"goal":{"id":"g1","revision":7}}}""").goalRefId())
    assertEquals(7L, obj("""{"goal":{"goal":{"id":"g1","revision":7}}}""").goalRefRevision())
    assertEquals("g2", obj("""{"goal":{"id":"g2","revision":"9"}}""").goalRefId())
    assertEquals(9L, obj("""{"goal":{"id":"g2","revision":"9"}}""").goalRefRevision())
    assertNull(obj("""{"goal":{"objective":"x"}}""").goalRefId())
    assertNull(obj("""{}""").goalRefRevision())
    val none: JsonObject? = null
    assertNull(none.goalRefId())
    assertNull(none.goalRefRevision())
  }

  // -- Batch 3b: workspace meta / turn changes / inbox parsing ------------------

  @Test fun parseWorkspaceMeta_shapes() {
    val meta = parseWorkspaceMeta(obj("""{"pinnedSessionIds":["a","b",42,""],"archivedSessionIds":["c"]}"""))
    assertEquals(setOf("a", "b"), meta.pinned)
    assertEquals(setOf("c"), meta.archived)
    val alias = parseWorkspaceMeta(obj("""{"pinned":["x"],"archived":["y"]}"""))
    assertEquals(setOf("x"), alias.pinned)
    assertEquals(setOf("y"), alias.archived)
    assertEquals(WorkspaceMeta(emptySet(), emptySet()), parseWorkspaceMeta(obj("""{}""")))
    assertEquals(WorkspaceMeta(emptySet(), emptySet()), parseWorkspaceMeta(null))
  }

  @Test fun parsePinnedSessionIds_fallback() {
    assertEquals(setOf("a", "b"), parsePinnedSessionIds(obj("""{"pinnedSessionIds":["a","b"]}"""), fallbackId = "zzz"))
    assertEquals(setOf("s1"), parsePinnedSessionIds(obj("""{}"""), fallbackId = "s1"))
    assertEquals(emptySet<String>(), parsePinnedSessionIds(obj("""{}"""), fallbackId = null))
  }

  @Test fun parseTurnChanges_flatAndKindAliases() {
    val flat = parseTurnChanges(
      obj("""{"turn":4,"files":[{"index":0,"path":"/a.kt","kind":"modified"},{"path":"/b.kt","status":"added"},{"index":5,"path":"/c.kt","change":"deleted"},{"index":6,"path":"/d.kt","type":"renamed"}]}""")
    )
    assertEquals(4, flat.turn)
    assertEquals(
      listOf(
        TurnChangeFile(0, "/a.kt", "modified"),
        TurnChangeFile(1, "/b.kt", "added"),
        TurnChangeFile(5, "/c.kt", "deleted"),
        TurnChangeFile(6, "/d.kt", "renamed"),
      ),
      flat.files,
    )
  }

  @Test fun parseTurnChanges_turnsArrayTakesLast() {
    val multi = parseTurnChanges(
      obj("""{"turns":[{"turn":1,"files":[{"index":0,"path":"/old","kind":"modified"}]},{"turn":3,"files":[{"index":0,"path":"/new","kind":"added"}]}]}""")
    )
    assertEquals(3, multi.turn)
    assertEquals(listOf(TurnChangeFile(0, "/new", "added")), multi.files)
    assertEquals(TurnChanges(null, emptyList()), parseTurnChanges(obj("""{"turns":[]}""")))
    assertEquals(TurnChanges(null, emptyList()), parseTurnChanges(null))
    assertEquals(TurnChanges(2, emptyList()), parseTurnChanges(obj("""{"turn":2}""")))
  }

  @Test fun extractChangesDiffText_fieldsAndFallback() {
    assertEquals("D", extractChangesDiffText(obj("""{"diff":"D","text":"T"}""")))
    assertEquals("T", extractChangesDiffText(obj("""{"patch":42,"text":"T"}""")))
    assertEquals("U", extractChangesDiffText(obj("""{"unifiedDiff":"U"}""")))
    assertEquals("C", extractChangesDiffText(obj("""{"content":"C"}""")))
    assertNull(extractChangesDiffText(obj("""{"other":1}""")))
    assertNull(extractChangesDiffText(null))
  }

  @Test fun parseInbox_shapes() {
    val transfers = parseInboxTransfers(
      obj("""{"transfers":[{"id":"t1","fileName":"a.log","size":123,"phase":"pending"},{"id":"t2","name":"b.txt","sizeBytes":9,"status":"done"},{"fileName":"no-id"},{"id":"t3","bytes":"77"}]}""")
    )
    assertEquals(
      listOf(
        InboxTransfer("t1", "a.log", 123L, "pending"),
        InboxTransfer("t2", "b.txt", 9L, "done"),
        InboxTransfer("t3", "", 77L, null),
      ),
      transfers,
    )
    assertEquals(emptyList<InboxTransfer>(), parseInboxTransfers(null))

    val accept = parseInboxAccept(obj("""{"ticket":"tk1","fileName":"a.log","size":123,"sha256":"abc"}"""))!!
    assertEquals(InboxAccept("tk1", "a.log", 123L, "abc"), accept)
    assertEquals(InboxAccept("tk2", "b", 5L, null), parseInboxAccept(obj("""{"ticket":"tk2","name":"b","sizeBytes":5}""")))
    assertNull(parseInboxAccept(obj("""{"fileName":"a.log"}""")))
    assertNull(parseInboxAccept(null))
  }

  // -- Batch 5a: health extensions ----------------------------------------------

  @Test fun parseHealthInfo_eventsAndVersion() {
    val full = parseHealthInfo(
      obj("""{"ok":true,"service":"dsh-remote","status":"ok","upstreamOk":true,"version":"1.2.3","capabilities":{"operations":1},"events":{"mux":{"connected":true},"host":{"connected":false}}}"""),
      200,
    )
    assertEquals("1.2.3", full.version)
    assertEquals(true, full.muxConnected)
    assertEquals(false, full.hostConnected)
    assertTrue(full.operationsSupported)
    assertEquals(true, full.upstreamOk)

    val absent = parseHealthInfo(obj("""{"ok":true,"service":"dsh-remote"}"""), 200)
    assertNull(absent.version)
    assertNull(absent.muxConnected)
    assertNull(absent.hostConnected)
    assertFalse(absent.operationsSupported)
  }

  @Test fun parseHealthInfo_capabilityVariants() {
    fun ops(cap: String) = parseHealthInfo(
      obj("""{"ok":true,"capabilities":$cap}"""), 200
    ).operationsSupported
    assertTrue(ops("""{"operations":1}"""))
    assertTrue(ops("""{"operations":true}"""))
    assertFalse(ops("""{"operations":0}"""))
    assertFalse(ops("""{"operations":false}"""))
    assertFalse(ops("""{}"""))
    assertFalse(parseHealthInfo(obj("""{"ok":true}"""), 200).operationsSupported)
    // ok absent falls back to HTTP status class.
    assertTrue(parseHealthInfo(obj("""{}"""), 200).ok)
    assertFalse(parseHealthInfo(obj("""{}"""), 500).ok)
    assertEquals(true, parseHealthInfo(obj("""{"upstreamReachable":true}"""), 200).upstreamOk)
  }

  // -- Batch 7b: search hits + skills center ------------------------------------

  @Test fun parseSessionHits_dedupeClipAndSkip() {
    val longSnippet = "x".repeat(300)
    val hits = parseSessionHits(
      obj("""{"items":[{"sessionId":"s1","snippet":"first"},{"sessionId":"s1","snippet":"dupe"},{"snippet":"no id"},{"sessionId":"s2","snippet":"$longSnippet"}],"hasMore":true}""")
    )
    assertEquals(2, hits.size)
    assertEquals(SessionHit("s1", "first"), hits[0])
    assertEquals("s2", hits[1].sessionId)
    assertEquals(240, hits[1].snippet.length)
    // hits alias + bare array both accepted; missing snippet -> "".
    assertEquals(listOf(SessionHit("s9", "")), parseSessionHits(obj("""{"hits":[{"sessionId":"s9"}]}""")))
    assertEquals(listOf(SessionHit("s3", "t")), parseSessionHits(json.parseToJsonElement("""[{"sessionId":"s3","text":"t"}]""")))
    assertEquals(emptyList<SessionHit>(), parseSessionHits(null))
    assertEquals(emptyList<SessionHit>(), parseSessionHits(obj("""{"items":"broken"}""")))
  }

  @Test fun parseSkillsCenterList_shapesAndFallbacks() {
    val list = parseSkillsCenterList(
      obj(
        """{"ok":true,"items":[{"id":"sk1","name":"Review","description":"desc","whenToUse":"before PR","workspace":"/w","source":"user","modelInvocable":true,"userInvocable":false},{"name":"ByName"},{"id":"sk3"},42]}"""
      )
    )
    assertEquals(
      listOf(
        SkillCenterItem("sk1", "Review", "desc", "before PR", "/w", "user", true),
        SkillCenterItem("ByName", "ByName", null, null, null, null, null),
        SkillCenterItem("sk3", "sk3", null, null, null, null, null),
      ),
      list,
    )
    assertEquals(
      listOf(SkillCenterItem("a", "a", null, null, null, null, null)),
      parseSkillsCenterList(obj("""{"skills":[{"id":"a"}]}""")),
    )
    assertEquals(emptyList<SkillCenterItem>(), parseSkillsCenterList(null))
    assertEquals(emptyList<SkillCenterItem>(), parseSkillsCenterList(obj("""{}""")))
  }

  @Test fun parseSkillDetail_shapes() {
    val full = parseSkillDetail(
      obj("""{"item":{"id":"sk1","name":"Review","modelInvocable":false},"content":"# Skill body","truncated":true}""")
    )
    assertEquals(SkillCenterItem("sk1", "Review", null, null, null, null, false), full.item)
    assertEquals("# Skill body", full.content)
    assertTrue(full.truncated)

    val nonStringContent = parseSkillDetail(obj("""{"item":{"id":"x"},"content":42}"""))
    assertNull(nonStringContent.content)
    assertFalse(nonStringContent.truncated)

    val objectContent = parseSkillDetail(obj("""{"content":{"nested":1}}"""))
    assertNull(objectContent.content)
    assertNull(objectContent.item)

    assertEquals(SkillDetail(null, null, false), parseSkillDetail(null))
    assertEquals(SkillDetail(null, "c", false), parseSkillDetail(obj("""{"content":"c"}""")))
  }

  // -- Batch 7c: schedule + stats parsing ---------------------------------------

  @Test fun parseSchedulePage_shapesAndFallbacks() {
    val longPrompt = "p".repeat(50)
    val page = parseSchedulePage(
      obj(
        """{"total":9,"items":[{"id":"t1","title":"Nightly","prompt":"do x","kind":"cron","status":"active","scheduledAt":"2026-01-01T02:00:00Z","target":"sess-1","timeZone":"Europe/Warsaw","updatedAt":12345,"executionActive":true},{"id":"t2","prompt":"$longPrompt"},{"id":"t3"},{"title":"no id"},{"id":"  "},42]}"""
      )
    )
    assertEquals(9, page.total)
    assertEquals(3, page.items.size)
    assertEquals(
      ScheduleTask("t1", "Nightly", "do x", "cron", "active", "2026-01-01T02:00:00Z", "sess-1", "Europe/Warsaw", 12345L, true),
      page.items[0],
    )
    assertEquals(longPrompt.take(40), page.items[1].title)
    assertEquals("t3", page.items[2].title)
    assertEquals(false, page.items[2].executionActive)

    // Missing total -> items.size; missing items -> empty page.
    assertEquals(1, parseSchedulePage(obj("""{"items":[{"id":"x"}]}""")).total)
    assertEquals(SchedulePage(emptyList(), 0), parseSchedulePage(obj("""{}""")))
    assertEquals(SchedulePage(emptyList(), 0), parseSchedulePage(null))
  }

  @Test fun parseHostDayStats_sumsAndCosts() {
    val stats = parseHostDayStats(
      obj(
        """{"ok":true,"days":[{"date":"2026-12-12","input":100,"output":200,"cacheRead":30,"cacheWrite":4,"cost":1.23456,"byModel":{"m1":{"total":{"input":9999,"output":9999}}}},{"date":"2026-12-13","total":{"input":"50","output":60},"totalCost":2.0},{"date":"2026-12-14","usage":{"input":7,"output":8},"costUsd":"0.5000"},42]}"""
      )
    )
    assertEquals(3, stats.size)
    // Day-level sum only; byModel subtree ignored (no double-count).
    assertEquals(HostDayStat("2026-12-12", 334L, "1.2346"), stats[0])
    // total bucket + totalCost at day level; "%.4f" trimmed -> "2".
    assertEquals(HostDayStat("2026-12-13", 110L, "2"), stats[1])
    // Recursive nested usage found within depth; string cost parsed + trimmed.
    assertEquals(HostDayStat("2026-12-14", 15L, "0.5"), stats[2])
  }

  @Test fun parseHostDayStats_malformedIsEmpty() {
    assertEquals(emptyList<HostDayStat>(), parseHostDayStats(null))
    assertEquals(emptyList<HostDayStat>(), parseHostDayStats(obj("""{"days":"broken"}""")))
    assertEquals(emptyList<HostDayStat>(), parseHostDayStats(json.parseToJsonElement("\"nope\"")))
    // Bare array accepted; missing date -> "".
    assertEquals(
      listOf(HostDayStat("", 5L, null)),
      parseHostDayStats(json.parseToJsonElement("""[{"input":5}]""")),
    )
  }

  // -- Batch 7d: schedule timing + patches --------------------------------------

  private fun prim(o: JsonObject, k: String): kotlinx.serialization.json.JsonPrimitive? =
    o[k] as? kotlinx.serialization.json.JsonPrimitive

  private fun assertIae(msgPart: String, block: () -> Unit) {
    try {
      block()
      fail("expected IllegalArgumentException containing '$msgPart'")
    } catch (e: IllegalArgumentException) {
      assertTrue("message '${e.message}' should contain '$msgPart'", (e.message ?: "").contains(msgPart))
    }
  }

  @Test fun timingAfterEvery() {
    val after = ScheduleTiming.build("after", "60", "", "")
    assertEquals("after", prim(after, "kind")?.content)
    assertEquals("60", prim(after, "after_seconds")?.content)
    assertEquals(false, prim(after, "after_seconds")?.isString)
    assertEquals("120", prim(ScheduleTiming.build("every", " 120 ", "", ""), "every_seconds")?.content)

    assertIae("Enter a trigger time or repeat rule.") { ScheduleTiming.build("after", " ", "", "") }
    assertIae("Enter valid seconds") { ScheduleTiming.build("after", "0", "", "") }
    assertIae("Enter valid seconds") { ScheduleTiming.build("every", "59", "", "") }
    assertIae("Enter valid seconds") { ScheduleTiming.build("every", "12x", "", "") }
    assertIae("Enter valid seconds") { ScheduleTiming.build("after", "-5", "", "") }
  }

  @Test fun timingRruleAndAt() {
    val rr = ScheduleTiming.build("rrule", "FREQ=DAILY\r\nCOUNT=3", "", "")
    assertEquals("FREQ=DAILY\nCOUNT=3", prim(rr, "rrule")?.content)

    val offset = ScheduleTiming.build("at", "2026-01-01T10:00:00Z", "", "")
    assertEquals("2026-01-01T10:00:00Z", prim(offset, "at")?.content)
    val offset2 = ScheduleTiming.build("at", "2026-01-01T10:00:00+02:00", "", "")
    assertEquals("2026-01-01T10:00:00+02:00", prim(offset2, "at")?.content)

    val local = ScheduleTiming.build("at", "2026-01-01 10:30", "Europe/Warsaw", "")
    val atObj = local["at"] as JsonObject
    assertEquals("2026-01-01", prim(atObj, "date")?.content)
    assertEquals("10:30:00", prim(atObj, "time")?.content)
    assertEquals("Europe/Warsaw", prim(atObj, "time_zone")?.content)

    val withSeconds = ScheduleTiming.build("at", "2026-01-01T10:30:45.500", "UTC", "")
    assertEquals("10:30:45.500", prim(withSeconds["at"] as JsonObject, "time")?.content)

    assertIae("Use YYYY-MM-DD") { ScheduleTiming.build("at", "tomorrow", "UTC", "") }
    assertIae("IANA time zone") { ScheduleTiming.build("at", "2026-01-01 10:30", "", "") }
  }

  @Test fun timingCronDailyWeekly() {
    val cron = ScheduleTiming.build("cron", "0 2 * * *", "UTC", "")
    assertEquals("0 2 * * *", prim(cron["cron"] as JsonObject, "expression")?.content)

    val daily = ScheduleTiming.build("daily", "08:15", "Asia/Tokyo", "")
    assertEquals("08:15:00", prim(daily["daily"] as JsonObject, "time")?.content)

    val weekly = ScheduleTiming.build("weekly", "09:00", "UTC", "5,1,3")
    val w = weekly["weekly"] as JsonObject
    assertEquals("09:00:00", prim(w, "time")?.content)
    val days = (w["weekdays"] as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).content }
    assertEquals(listOf("1", "3", "5"), days)

    // Fullwidth comma separator is accepted too.
    val fw = ScheduleTiming.build("weekly", "09:00:00", "UTC", "2，4")
    assertEquals(2, ((fw["weekly"] as JsonObject)["weekdays"] as kotlinx.serialization.json.JsonArray).size)

    // Offset zone forms pass client validation (host remains final validator).
    assertEquals("08:15:00", prim(ScheduleTiming.build("daily", "08:15", "+02:00", "")["daily"] as JsonObject, "time")?.content)
    assertEquals("08:15:00", prim(ScheduleTiming.build("daily", "08:15", "Z", "")["daily"] as JsonObject, "time")?.content)
    assertEquals("08:15:00", prim(ScheduleTiming.build("daily", "08:15", "GMT+02:00", "")["daily"] as JsonObject, "time")?.content)

    assertIae("Unrecognized IANA time zone") { ScheduleTiming.build("cron", "0 2 * * *", "Mars/Olympus", "") }
    assertIae("Enter an IANA time zone") { ScheduleTiming.build("daily", "08:15", "", "") }
    assertIae("distinct weekday") { ScheduleTiming.build("weekly", "09:00", "UTC", "1,1") }
    assertIae("distinct weekday") { ScheduleTiming.build("weekly", "09:00", "UTC", "8") }
    assertIae("distinct weekday") { ScheduleTiming.build("weekly", "09:00", "UTC", "Mon") }
    assertIae("distinct weekday") { ScheduleTiming.build("weekly", "09:00", "UTC", "") }
    assertIae("Unsupported rule kind") { ScheduleTiming.build("monthly", "1", "UTC", "") }
  }

  @Test fun scheduleCreatePatchShapes() {
    val timing = ScheduleTiming.build("daily", "08:15", "UTC", "")
    val sessionPatch = scheduleCreatePatch("  T  ", " P ", timing, "session", "sess-1", "/ignored")
    assertEquals("T", prim(sessionPatch, "title")?.content)
    assertEquals("P", prim(sessionPatch, "prompt")?.content)
    assertEquals(timing, sessionPatch["timing"])
    val sessionTarget = sessionPatch["target"] as JsonObject
    assertEquals("session", prim(sessionTarget, "kind")?.content)
    assertEquals("sess-1", prim(sessionTarget, "sessionId")?.content)

    val newPatch = scheduleCreatePatch("T", "P", timing, "new_once", "", "/work", agentPreset = "preset-a")
    val create = (newPatch["target"] as JsonObject)["create"] as JsonObject
    assertEquals("/work", prim(create, "cwd")?.content)
    assertEquals("preset-a", prim(create, "agentPreset")?.content)

    val bareCreate = scheduleCreatePatch("T", "P", timing, "new", "", "  ")
    assertEquals(JsonObject(emptyMap()), (bareCreate["target"] as JsonObject)["create"])

    assertIae("Enter a name and task instructions") { scheduleCreatePatch(" ", "P", timing, "new", "", "") }
    assertIae("Choose a session to reuse") { scheduleCreatePatch("T", "P", timing, "session", " ", "") }
    assertIae("Choose a delivery target") { scheduleCreatePatch("T", "P", timing, "weekly", "", "") }
  }

  @Test fun scheduleEditPatchDiffs() {
    val timing = ScheduleTiming.build("every", "3600", "", "")
    val task = ScheduleTask(
      id = "t1", title = "Old", prompt = "old prompt", kind = "daily", status = "active",
      scheduledAt = null, target = null, timeZone = "UTC", updatedAt = 5L, executionActive = false,
      targetAgentPreset = "preset-x",
    )
    val onlyPrompt = scheduleEditPatch(task, "Old", "new prompt", timingChanged = false, timing, targetChanged = false, "new_once", "", "/w")
    assertEquals(setOf("prompt"), onlyPrompt.keys)
    assertEquals("new prompt", prim(onlyPrompt, "prompt")?.content)

    val nothing = scheduleEditPatch(task, "Old", "old prompt", false, timing, false, "new_once", "", "/w")
    assertEquals(0, nothing.size)

    val full = scheduleEditPatch(task, "New", "old prompt", timingChanged = true, timing, targetChanged = true, "new", "", "/proj")
    assertEquals(setOf("title", "timing", "target"), full.keys)
    val create = (full["target"] as JsonObject)["create"] as JsonObject
    assertEquals("/proj", prim(create, "cwd")?.content)
    // Existing agent preset preserved through the edit target build.
    assertEquals("preset-x", prim(create, "agentPreset")?.content)

    assertIae("Enter a name and task instructions") {
      scheduleEditPatch(task, "", "p", false, timing, false, "new", "", "")
    }
    assertIae("Choose a session to reuse") {
      scheduleEditPatch(task, "Old", "old prompt", false, timing, true, "session", "", "")
    }
  }

  @Test fun parseScheduleTaskViewFields() {
    val task = parseScheduleTask(
      obj(
        """{"id":"t9","title":"Job","kind":"weekly","status":"active","updatedAt":99,"target":{"kind":"new_once","create":{"cwd":"/work","agentPreset":"p1"}},"time":"09:00:00","weekdays":[1,3,5],"expression":"0 9 * * 1"}"""
      )
    )!!
    assertEquals("new_once", task.targetKind)
    assertEquals("/work", task.targetCwd)
    assertEquals("p1", task.targetAgentPreset)
    assertEquals("09:00:00", task.time)
    assertEquals(listOf(1, 3, 5), task.weekdays)
    assertEquals("0 9 * * 1", task.expression)
    assertEquals(99L, task.updatedAt)

    val sessionTask = parseScheduleTask(
      obj("""{"id":"t10","target":{"kind":"session","sessionId":"sess-7"},"afterSeconds":300}""")
    )!!
    assertEquals("session", sessionTask.targetKind)
    assertEquals("sess-7", sessionTask.targetSessionId)
    assertEquals(300L, sessionTask.afterSeconds)
    assertEquals(listOf(2, 4), parseScheduleTask(obj("""{"id":"t11","weekdays":"2,4"}"""))!!.weekdays)
    assertNull(parseScheduleTask(obj("""{"title":"no id"}""")))
    assertNull(parseScheduleTask(null))
  }

  // -- Batch 7f: schedule history / delivery / presets / plugins ------------------

  @Test fun parseScheduleHistory_shapes() {
    val page = parseScheduleHistory(
      obj(
        """{"records":[{"messageId":"m1","targetSessionId":"s1","scheduledAt":1700000000000,"deliveredAt":"2023-11-14T22:13:20Z","prompt":"hi"},{"prompt":"no id"},{"messageId":"m2"}],"nextBefore":"cur-2","earlierRecordsPruned":true}"""
      )
    )
    assertEquals(2, page.records.size)
    assertEquals(DeliveryRecord("m1", "s1", 1_700_000_000_000L, 1_700_000_000_000L, "hi"), page.records[0])
    assertEquals(DeliveryRecord("m2", null, null, null, null), page.records[1])
    assertEquals("cur-2", page.nextBefore)
    assertTrue(page.partial)

    val unavailable = parseScheduleHistory(obj("""{"records":[],"earlierRecordsUnavailable":true}"""))
    assertTrue(unavailable.partial)
    assertNull(unavailable.nextBefore)
    val clean = parseScheduleHistory(obj("""{"records":[]}"""))
    assertFalse(clean.partial)
    // Garbage time values parse to 0 via the shared time parser.
    val garbled = parseScheduleHistory(obj("""{"records":[{"messageId":"m","scheduledAt":"soon"}]}"""))
    assertEquals(0L, garbled.records[0].scheduledAt)
  }

  @Test fun parseScheduleHistory_missingRecordsThrows() {
    for (bad in listOf("""{}""", """{"records":"broken"}""", """[]""")) {
      try {
        parseScheduleHistory(el(bad))
        fail("expected GatewayException for $bad")
      } catch (e: GatewayException) {
        assertEquals("bad-schedule-history", e.code)
      }
    }
    try {
      parseScheduleHistory(null)
      fail("expected GatewayException for null")
    } catch (e: GatewayException) {
      assertEquals("bad-schedule-history", e.code)
    }
  }

  @Test fun parseDeliveryStatusShapes() {
    assertEquals("delivered", parseDeliveryStatus(obj("""{"status":"delivered"}""")))
    assertEquals("queued", parseDeliveryStatus(el("\"queued\"")))
    assertNull(parseDeliveryStatus(obj("""{}""")))
    assertNull(parseDeliveryStatus(obj("""{"status":42}""")))
    assertNull(parseDeliveryStatus(null))
  }

  @Test fun parseAgentPresets_filterDedupeCap() {
    val longId = "x".repeat(201)
    val presets = parseAgentPresets(
      obj(
        """{"presets":[{"id":"p1","name":"Planner","description":"d","isDefault":true},{"id":"p1","name":"dupe"},{"id":"$longId"},{"name":"no-id"},{"id":"p2","broken":true}]}"""
      )
    )
    assertEquals(
      listOf(
        AgentPreset("p1", "Planner", "d", true, false),
        AgentPreset("p2", "p2", null, false, true),
      ),
      presets,
    )
    assertEquals(emptyList<AgentPreset>(), parseAgentPresets(obj("""{}""")))
    assertEquals(emptyList<AgentPreset>(), parseAgentPresets(null))

    val many = (0 until 105).joinToString(",") { """{"id":"p$it"}""" }
    val capped = parseAgentPresets(el("""{"presets":[$many]}"""))
    assertEquals(100, capped.size)
    assertEquals("p0", capped.first().id)
    assertEquals("p99", capped.last().id)
  }

  @Test fun parsePluginsState_shapes() {
    val plugins = parsePluginsState(
      obj(
        """{"ok":true,"items":[{"name":"core","displayName":"Core","version":"1.2","enabled":true},{"name":"extra"},42,{"displayName":"nameless"}]}"""
      )
    )
    assertEquals(
      listOf(
        PluginInfo("core", "Core", "1.2", true),
        PluginInfo("extra", null, null, false),
      ),
      plugins,
    )
    assertEquals(emptyList<PluginInfo>(), parsePluginsState(obj("""{}""")))
    assertEquals(emptyList<PluginInfo>(), parsePluginsState(null))
  }

  // -- Batch 7h: admin summary parsers -------------------------------------------

  @Test fun parseRelayStatusSummaryShapes() {
    assertEquals("enabled · 2 devices", parseRelayStatusSummary(obj("""{"enabled":true,"devices":[1,2]}""")))
    assertEquals("disabled", parseRelayStatusSummary(obj("""{"enabled":false}""")))
    assertEquals("active · 1 clients", parseRelayStatusSummary(obj("""{"state":"active","clients":[1]}""")))
    assertEquals("0 devices · 3 routes", parseRelayStatusSummary(obj("""{"devices":[],"routes":[1,2,3]}""")))
    assertEquals("running", parseRelayStatusSummary(obj("""{"status":"running"}""")))
    assertNull(parseRelayStatusSummary(obj("""{}""")))
    assertNull(parseRelayStatusSummary(obj("""{"foo":1}""")))
    assertNull(parseRelayStatusSummary(null))
    // Non-array devices field is ignored, not counted.
    assertEquals("enabled", parseRelayStatusSummary(obj("""{"enabled":true,"devices":"many"}""")))
  }

  @Test fun parseDshAdminSummaryShapes() {
    assertEquals("DSH 1.2.3", parseDshAdminSummary(obj("""{"version":"1.2.3"}""")))
    assertEquals("DSH Remote 2.0.0", parseDshAdminSummary(obj("""{"name":"DSH Remote","version":"2.0.0"}""")))
    assertEquals("Custom", parseDshAdminSummary(obj("""{"name":"Custom"}""")))
    assertEquals("DSH 3.1", parseDshAdminSummary(obj("""{"dshVersion":"3.1"}""")))
    assertEquals("DSH 3", parseDshAdminSummary(obj("""{"version":3}""")))
    assertEquals("MyApp 4.0", parseDshAdminSummary(obj("""{"appName":"MyApp","version":"4.0"}""")))
    assertNull(parseDshAdminSummary(obj("""{}""")))
    assertNull(parseDshAdminSummary(obj("""{"other":1}""")))
    assertNull(parseDshAdminSummary(null))
  }

  // -- Batch 7i: live-shape fixes (plugins runtime, admin systemd, stats precedence) --

  @Test fun parsePluginsState_runtimeShape() {
    val live = parsePluginsState(
      obj(
        """{"ok":true,"writable":true,"runtime":[{"id":"core","name":"Core","enabled":true,"phase":"ready"},{"id":"extra","enabled":false}]}"""
      )
    )
    assertEquals(
      listOf(
        PluginInfo("Core", null, null, true),
        PluginInfo("extra", null, null, false),
      ),
      live,
    )
    // items wins over runtime when both present; profiles is last fallback.
    val both = parsePluginsState(
      obj("""{"items":[{"name":"from-items"}],"runtime":[{"name":"from-runtime"}]}""")
    )
    assertEquals(listOf("from-items"), both.map { it.name })
    // Empty items array falls through to runtime (live server shape).
    val emptyItems = parsePluginsState(
      obj("""{"items":[],"runtime":[{"id":"rt1","name":"FromRuntime","enabled":true}]}""")
    )
    assertEquals(listOf(PluginInfo("FromRuntime", null, null, true)), emptyItems)
    // All empty -> empty; empty items+runtime fall through to profiles.
    assertEquals(emptyList<PluginInfo>(), parsePluginsState(obj("""{"items":[],"runtime":[]}""")))
    val profFallback = parsePluginsState(obj("""{"items":[],"runtime":[],"profiles":[{"name":"P"}]}"""))
    assertEquals(listOf("P"), profFallback.map { it.name })
    val profiles = parsePluginsState(obj("""{"profiles":[{"id":"pp","name":"Prof"}]}"""))
    assertEquals(listOf("Prof"), profiles.map { it.name })
  }

  @Test fun parseDshAdminSummary_systemdShape() {
    assertEquals(
      "active · dsh-web.service",
      parseDshAdminSummary(
        obj("""{"supported":true,"running":true,"service":"dsh-web.service","state":"active","loadState":"loaded","activeState":"active","subState":"running","mainPid":42}""")
      ),
    )
    assertEquals("running · svc", parseDshAdminSummary(obj("""{"running":true,"service":"svc"}""")))
    assertEquals("active", parseDshAdminSummary(obj("""{"state":"active"}""")))
    // Name/version logic still wins when present.
    assertEquals(
      "DSH Remote 2.0.0",
      parseDshAdminSummary(obj("""{"name":"DSH Remote","version":"2.0.0","state":"active","service":"s"}""")),
    )
    // Service alone (no state, not running) is not recognizable.
    assertNull(parseDshAdminSummary(obj("""{"service":"dsh-web.service"}""")))
    assertNull(parseDshAdminSummary(obj("""{"running":false,"service":"s"}""")))
  }

  @Test fun parseHostDayStats_totalPrecedenceNoTripleCount() {
    val live = parseHostDayStats(
      obj(
        """{"ok":true,"days":[{"date":"2026-12-13","peak":{"input":100,"output":50,"cacheRead":10,"cacheWrite":1,"cost":0.6},"off":{"input":20,"output":10,"cacheRead":2,"cacheWrite":0,"cost":0.4},"total":{"input":111,"output":55,"cacheRead":11,"cacheWrite":1,"cost":0.99},"byModel":{"m":{"input":9999,"output":9999}}}]}"""
      )
    )
    // total bucket only: 111+55+11+1=178 (not peak+off+total=371); cost from total.
    assertEquals(listOf(HostDayStat("2026-12-13", 178L, "0.99")), live)

    val noTotal = parseHostDayStats(
      obj(
        """{"days":[{"date":"2026-12-13","peak":{"input":100,"output":50,"cacheRead":10,"cacheWrite":1,"cost":0.6},"off":{"input":20,"output":10,"cacheRead":2,"cacheWrite":0,"cost":0.4}}]}"""
      )
    )
    // peak+off: tokens 161+32=193; cost 0.6+0.4=1.0 -> "1".
    assertEquals(listOf(HostDayStat("2026-12-13", 193L, "1")), noTotal)
  }

  @Test fun parseFsList_defensiveVariants() {
    val result = parseFsListResult(
      obj(
        """{"entries":[{"path":"/x/y.txt","type":"file","sizeBytes":9},"garbage",{"name":"nope"},{"path":"/x/dir2","isDir":true,"bytes":7}]}"""
      )
    )
    assertEquals("", result.path)
    // "garbage" skipped; name-less entry derives name from path; isDir honored.
    assertEquals(3, result.entries.size)
    assertEquals(FsEntryData("y.txt", "/x/y.txt", false, 9L), result.entries[0])
    assertEquals(FsEntryData("nope", "", false, null), result.entries[1])
    assertEquals(FsEntryData("dir2", "/x/dir2", true, 7L), result.entries[2])
    assertEquals(0, parseFsListResult(obj("""{"path":"/x"}""")).entries.size)
    assertEquals(0, parseFsListResult(obj("""{}""")).entries.size)
  }

  // -- Ticket #9: /crash-logs parsing -------------------------------------------

  @Test fun parseCrashLogs_exactGatewayShape() {
    val logs = parseCrashLogs(
      obj(
        """{"schema":1,"recovery":{"enabled":true,"supervised":false,"supervisorPid":0},"records":[{"at":1700000000000,"component":"gateway","kind":"fatal","code":"EADDRINUSE","errorName":"Error","frames":[{"file":"gateway.js","line":8733,"column":14}]},{"at":1700000001000,"component":"dsh","kind":"exit","exitCode":1,"signal":"SIGTERM","attempt":2}],"upload":{"schema":1,"records":[{"at":1700000001000,"component":"dsh","kind":"exit"}]}}"""
      )
    )
    assertEquals(1, logs.schema)
    assertEquals(CrashRecovery(true, false, 0), logs.recovery)
    assertEquals(
      listOf(
        CrashLogEntry(
          1_700_000_000_000L, "gateway", "fatal", null, null, "EADDRINUSE", "Error", null,
          listOf(CrashFrame("gateway.js", 8733, 14)),
        ),
        CrashLogEntry(1_700_000_001_000L, "dsh", "exit", 1, "SIGTERM", null, null, 2, emptyList()),
      ),
      logs.records,
    )
    assertEquals(
      listOf(CrashLogEntry(1_700_000_001_000L, "dsh", "exit", null, null, null, null, null, emptyList())),
      logs.uploadRecords,
    )
  }

  @Test fun parseCrashLogs_missingFieldsDefault() {
    val bare = parseCrashLogs(obj("""{"records":[{}]}"""))
    assertNull(bare.schema)
    assertNull(bare.recovery)
    assertEquals(emptyList<CrashLogEntry>(), bare.uploadRecords)
    assertEquals(
      listOf(CrashLogEntry(0L, "gateway", "fatal", null, null, null, null, null, emptyList())),
      bare.records,
    )
    // Partial recovery keeps what arrived; the rest stays null.
    assertEquals(CrashRecovery(true, null, null), parseCrashLogs(obj("""{"recovery":{"enabled":true}}""")).recovery)
    assertEquals(CrashLogs(null, null, emptyList(), emptyList()), parseCrashLogs(obj("""{}""")))
  }

  @Test fun parseCrashLogs_malformedRowsSkippedOrDefaulted() {
    val logs = parseCrashLogs(
      obj(
        """{"records":["garbage",42,null,{"kind":42,"component":true,"at":"soon","signal":7},{"component":"future","kind":"future-kind","at":"2023-11-14T22:13:20Z","exitCode":"2","attempt":"3","frames":[{"file":"gateway.js","line":10,"column":5},{"line":3},{"file":"index.js"}]}]}"""
      )
    )
    assertEquals(2, logs.records.size)
    // Non-string identity fields fall back to gateway defaults; bad time -> 0.
    assertEquals(
      CrashLogEntry(0L, "gateway", "fatal", null, null, null, null, null, emptyList()),
      logs.records[0],
    )
    // Unknown future component/kind preserved verbatim; numeric strings parsed;
    // ISO time parsed; frameless rows dropped per-frame, missing line/col -> 0.
    assertEquals(
      CrashLogEntry(
        1_700_000_000_000L, "future", "future-kind", 2, null, null, null, 3,
        listOf(CrashFrame("gateway.js", 10, 5), CrashFrame("index.js", 0, 0)),
      ),
      logs.records[1],
    )
    assertNull(parseCrashLogEntry(null))
    assertNull(parseCrashLogEntry(el("\"nope\"")))
    assertNull(parseCrashLogEntry(el("42")))
  }

  @Test fun parseCrashLogs_malformedTopLevelIsEmpty() {
    val empty = CrashLogs(null, null, emptyList(), emptyList())
    assertEquals(empty, parseCrashLogs(null))
    assertEquals(empty, parseCrashLogs(el("\"nope\"")))
    assertEquals(empty, parseCrashLogs(el("42")))
    assertEquals(empty, parseCrashLogs(obj("""{"records":"broken","recovery":"broken","upload":42}""")))
    assertEquals(CrashRecovery(null, null, null), parseCrashLogs(obj("""{"recovery":{}}""")).recovery)
    // Bare records array accepted.
    val bare = parseCrashLogs(el("""[{"at":5,"kind":"startup"}]"""))
    assertEquals(listOf(CrashLogEntry(5L, "gateway", "startup", null, null, null, null, null, emptyList())), bare.records)
  }
}
