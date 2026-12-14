package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BacklogModelsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private fun el(text: String): JsonElement = json.parseToJsonElement(text)

  // -- B4 permission presets ---------------------------------------------------

  @Test fun permissionCatalogFiltersCustomInvalidAndDupes() {
    val catalog = parsePermissionCatalog(el("""
      {"options":[
        {"value":"read-only","name":"Read only","description":"No writes"},
        {"value":"custom","name":"Custom"},
        {"value":"Bad_Value","name":"Bad"},
        {"value":"read-only","name":"Dupe"},
        {"value":"auto","name":"Auto"},
        "junk",
        {"name":"no-value"}
      ],"defaultOptions":[{"value":"workspace-write"}],"defaultPreset":"read-only"}
    """))
    assertTrue(catalog.known)
    assertEquals(listOf("read-only", "auto"), catalog.options.map { it.value })
    assertEquals("No writes", catalog.options[0].description)
    assertEquals(listOf("workspace-write"), catalog.defaultOptions.map { it.value })
    assertEquals("read-only", catalog.defaultPreset)
  }

  @Test fun permissionCatalogUnknownFallsBackToSandboxModes() {
    val catalog = parsePermissionCatalog(el("""{"options":[]}"""))
    assertFalse(catalog.known)
    assertEquals(
      listOf("read-only", "workspace-write", "danger-full-access"),
      permissionPresetRows(catalog).map { it.value },
    )
    assertEquals(PermissionCatalog(emptyList()), parsePermissionCatalog(null))
  }

  @Test fun gatedPresetsAndCurrentPreset() {
    assertTrue(isGatedPermissionPreset("auto"))
    assertTrue(isGatedPermissionPreset("danger-full-access"))
    assertFalse(isGatedPermissionPreset("read-only"))
    val values = el("""{"permissions":{"currentValue":"workspace-write"}}""") as kotlinx.serialization.json.JsonObject
    assertEquals("workspace-write", values.currentPermissionPreset())
    assertNull((el("""{"permissions":{}}""") as kotlinx.serialization.json.JsonObject).currentPermissionPreset())
    assertNull((null as kotlinx.serialization.json.JsonObject?).currentPermissionPreset())
  }

  // -- B8 prompt queue ----------------------------------------------------------

  @Test fun queueSnapshotParsesItemsTextAndRunning() {
    val snap = parseQueueSnapshot(el("""
      {"items":[
        {"id":"q1","placement":"queued","message":{"content":[{"type":"text","text":"first"},{"type":"text","text":"second"}]}},
        {"id":"q2","placement":"steering","content":[{"type":"image","data":"AA=="}]},
        {"placement":"queued","message":{"content":[]}}
      ],"seq":42,"running":true}
    """))
    assertEquals(42L, snap.seq)
    assertTrue(snap.running)
    assertEquals(2, snap.items.size)
    assertEquals("first\nsecond", snap.items[0].text)
    assertEquals("steering", snap.items[1].placement)
    assertEquals("", snap.items[1].text)
  }

  @Test fun queueSnapshotAcceptsCursorAndQueueKeysWithDefaultPlacement() {
    val snap = parseQueueSnapshot(el("""{"queue":[{"id":"x","content":[{"type":"text","text":"hi"}]}],"cursor":7}"""))
    assertEquals(7L, snap.seq)
    assertFalse(snap.running)
    assertEquals("queued", snap.items.single().placement)
  }

  @Test fun queueEditabilityAndActions() {
    val textOnly = QueueItem("a", "queued", "hi", el("""[{"type":"text","text":"hi"}]""") as kotlinx.serialization.json.JsonArray)
    val withImage = QueueItem("b", "queued", "", el("""[{"type":"image"}]""") as kotlinx.serialization.json.JsonArray)
    assertTrue(queueItemEditable(textOnly))
    assertFalse(queueItemEditable(withImage))
    assertFalse(queueItemEditable(textOnly.copy(content = null)))
    assertTrue(queueItemActionable(textOnly.copy(placement = "steering")))
    assertFalse(queueItemActionable(textOnly.copy(placement = "context")))
    val edit = queueActionObject("edit", "new body")
    assertEquals("edit", (edit["kind"] as kotlinx.serialization.json.JsonPrimitive).content)
    assertEquals("new body", ((edit["content"] as kotlinx.serialization.json.JsonArray)[0] as kotlinx.serialization.json.JsonObject)["text"].toString().trim('"'))
    assertEquals("steer", (queueActionObject("steer")["kind"] as kotlinx.serialization.json.JsonPrimitive).content)
    assertTrue(parseQueueUpdateAccepted(el("""{"accepted":true}""")))
    assertFalse(parseQueueUpdateAccepted(el("""{"accepted":false}""")))
    assertFalse(parseQueueUpdateAccepted(null))
  }

  // -- B13/B25 approval summary + outcomes -------------------------------------

  @Test fun autoReviewDenialEligibility() {
    assertTrue(isAutoReviewDenial("Auto review denied tool \"run_command\": reason"))
    assertTrue(isAutoReviewDenial("Auto review denied tool \"x\""))
    assertFalse(isAutoReviewDenial("Auto review denied tool run_command"))
    assertFalse(isAutoReviewDenial("User asked for approval"))
    assertFalse(isAutoReviewDenial(null))
  }

  @Test fun approvalSummaryParsing() {
    assertEquals("short why", parseApprovalSummary(el("""{"ok":true,"summary":"short why"}""")))
    assertNull(parseApprovalSummary(el("""{"ok":false,"summary":"x"}""")))
    assertNull(parseApprovalSummary(el("""{"ok":true,"summary":"${"x".repeat(241)}"}""")))
    assertNull(parseApprovalSummary(null))
  }

  @Test fun approvalOutcomesAreHostVocabularyOnly() {
    assertEquals("allowed-once", approvalOutcomeWire(allowed = true))
    assertEquals("rejected", approvalOutcomeWire(allowed = false))
    assertEquals("cancelled", approvalOutcomeWire(allowed = true, requestedOutcome = "cancelled"))
    // B25: no always-allow outcome exists host-side; the client refuses to send one.
    assertFalse("always-allow" in HOST_APPROVAL_OUTCOMES)
    assertThrows(IllegalArgumentException::class.java) {
      approvalOutcomeWire(allowed = true, requestedOutcome = "always-allow")
    }
  }

  // -- B9 feedback ---------------------------------------------------------------

  @Test fun feedbackBodyValidation() {
    val body = buildFeedbackBody("bug", " it broke ", "me@x.io", "1.2.0", true, false)
    assertEquals("bug", (body["type"] as kotlinx.serialization.json.JsonPrimitive).content)
    assertEquals("it broke", (body["message"] as kotlinx.serialization.json.JsonPrimitive).content)
    assertEquals(true, (body["includeDiagnostics"] as kotlinx.serialization.json.JsonPrimitive).content.toBoolean())
    assertNull(body["clientDiagnostics"])
    assertThrows(IllegalArgumentException::class.java) { buildFeedbackBody("poll", "m", "", "1", false, false) }
    assertThrows(IllegalArgumentException::class.java) { buildFeedbackBody("bug", "  ", "", "1", false, false) }
    assertThrows(IllegalArgumentException::class.java) {
      buildFeedbackBody("bug", "x".repeat(FEEDBACK_MAX_MESSAGE + 1), "", "1", false, false)
    }
    assertThrows(IllegalArgumentException::class.java) {
      buildFeedbackBody("bug", "m", "c".repeat(FEEDBACK_MAX_CONTACT + 1), "1", false, false)
    }
  }

  // -- B10 doctor ------------------------------------------------------------------

  @Test fun doctorTargetParsing() {
    val target = parseDoctorTarget(el("""
      {"ok":true,"schema":1,"plugin":{"path":"/opt/plugin","version":"0.4.0"},
       "workspaces":[{"workspaceId":"w1","title":"Proj","path":"/work/proj"}],
       "skill":{"status":"registered"}}
    """))
    assertEquals("/opt/plugin", target?.pluginPath)
    assertEquals("0.4.0", target?.pluginVersion)
    assertEquals("w1", target?.workspaces?.single()?.workspaceId)
    assertEquals("registered", target?.skillStatus)
    assertNull(parseDoctorTarget(el("""{"ok":true,"schema":2,"plugin":{"path":"/p"},"workspaces":[]}""")))
    assertNull(parseDoctorTarget(el("""{"ok":true,"schema":1,"plugin":{"path":""},"workspaces":[]}""")))
    assertNull(parseDoctorTarget(null))
  }

  @Test fun doctorPromptShapeAndCap() {
    val prompt = buildDoctorPrompt("chat freezes", listOf("DSH Android 1.2.0"), "Target: plugin", "diag-body")
    assertTrue(prompt.startsWith("/dsh-remote-doctor"))
    assertTrue(prompt.contains("chat freezes"))
    assertTrue(prompt.contains("Read-only by default"))
    assertTrue(prompt.contains("DSH Android 1.2.0"))
    assertTrue(prompt.contains("```text\ndiag-body"))
    val huge = buildDoctorPrompt("x".repeat(30000), emptyList(), null, null)
    assertTrue(huge.length <= 18000)
    assertTrue(buildDoctorPrompt("", emptyList(), null, null).contains("Ask one focused clarification"))
  }

  // -- B12 boards -------------------------------------------------------------------

  @Test fun taskBoardParsing() {
    val board = parseTaskBoard(el("""
      {"ok":true,"schema":1,"available":true,"source":"task-board","workspaceId":"w1","timeZone":"UTC","generatedAt":100,"truncated":false,
       "tasks":[{"id":"t1","title":"Fix","description":"d","status":"running","updatedAt":5,"parentId":"p0",
         "executions":[{"result":"succeeded","endedAt":9,"summary":"done","sessionId":"s1","error":"boom"}],
         "schedule":{"mode":"daily","enabled":true}}]}
    """))
    assertTrue(board.available)
    val task = board.tasks.single()
    assertEquals("s1", task.latestSessionId)
    assertEquals("boom", task.latestError)
    assertEquals("daily", task.scheduleMode)
    assertEquals(true, task.scheduleEnabled)
    assertFalse(parseTaskBoard(el("""{"schema":1,"available":false,"workspaceId":"w1"}""")).available)
    assertFalse(parseTaskBoard(el("""{"schema":9}""")).available)
  }

  @Test fun teamsParsing() {
    val board = parseTeams(el("""
      {"ok":true,"schema":1,"available":true,"workspaceId":"w1",
       "teams":[{"teamId":"team1","name":"Alpha","phase":"running","captainSessionId":"cap1","deliverable":true,
         "delivery":{"ok":true,"blockers":["b1"],"warnings":["w"]},
         "members":[{"name":"Ann","role":"lead","activity":"working"}],
         "tasks":[{"id":"tk1","subject":"Do it","state":"open"}]}]}
    """))
    assertTrue(board.available)
    val team = board.teams.single()
    assertEquals("cap1", team.captainSessionId)
    assertEquals(listOf("b1"), team.blockers)
    assertEquals("Ann", team.members.single().name)
    assertEquals("open", team.tasks.single().state)
    val missing = parseTeams(el("""{"schema":1,"available":false,"code":"endpoint-missing"}"""))
    assertFalse(missing.available)
    assertEquals("endpoint-missing", missing.code)
  }

  // -- B16 fs preview -----------------------------------------------------------------

  @Test fun fsPreviewParsing() {
    val preview = parseFsPreview(el("""{"name":"a.kt","path":"/x/a.kt","extension":".kt","size":42,"content":"code"}"""))
    assertEquals("a.kt", preview?.name)
    assertEquals(42L, preview?.size)
    assertEquals("code", preview?.content)
    assertNull(parseFsPreview(el("""{"path":"/x"}""")))
    assertNull(parseFsPreview(null))
  }

  // -- B17 workbench --------------------------------------------------------------------

  @Test fun workbenchBindingAndProjects() {
    val binding = parseWorkbench(el("""{"bound":true,"path":"/root","title":"root"}"""))
    assertTrue(binding.bound)
    assertEquals("/root", binding.path)
    assertFalse(parseWorkbench(null).bound)
    val workspaces = listOf(
      Workspace("a", "/root/proj-a"),
      Workspace("b", "/root"),            // equal to root: not strictly inside
      Workspace("c", "/root2/proj"),      // sibling prefix trick
      Workspace("d", "/elsewhere"),
      Workspace("e", "C:\\root\\proj-e"), // windows separators normalize
    )
    assertEquals(listOf("a"), workbenchProjects(workspaces, "/root").map { it.workspaceId })
    assertEquals(listOf("e"), workbenchProjects(workspaces, "C:\\root").map { it.workspaceId })
    assertTrue(workbenchProjects(workspaces, null).isEmpty())
  }

  @Test fun orderedByIdsReorderPolicy() {
    val items = listOf("a", "b", "c", "d")
    assertEquals(listOf("c", "a", "b", "d"), orderedByIds(items, listOf("c", "a", "zzz")) { it })
    assertEquals(items, orderedByIds(items, emptyList()) { it })
  }

  // -- B20 cost --------------------------------------------------------------------------

  @Test fun sessionCostParsing() {
    val cost = parseSessionCost(el("""
      {"schema":1,"available":true,"source":"dsh-cost-meter","currency":"USD","generatedAt":77,
       "session":{"apiCost":0.42,"cost":0.5,"subagentCount":2,"subagents":{"apiCost":0.1}},
       "today":{"apiCost":1.25,"planEquivalent":2.5,"totalTokens":9000},
       "balance":{"status":"ok","total":12.5,"currency":"USD"},
       "plans":[{"name":"Pro","status":"ok","windows":[{"name":"5h","percent":42.0,"resetsAt":999,"localTokens":100}]}],
       "history":[{"date":"2026-12-13","tokens":100,"apiCost":0.3,"planEquivalent":0.4}]}
    """))
    assertTrue(cost.available)
    assertEquals(0.42, cost.sessionApiCost)
    assertEquals(0.5, cost.sessionEquivalentCost)
    assertEquals(0.1, cost.subagentApiCost)
    assertEquals(2, cost.subagentCount)
    assertEquals(9000L, cost.todayTotalTokens)
    assertEquals(12.5, cost.balanceTotal)
    assertEquals(42.0, cost.plans.single().windows.single().percent)
    assertEquals(0.3, cost.history.single().apiCost)
    assertFalse(parseSessionCost(el("""{"schema":1,"available":true,"source":"other","currency":"USD"}""")).available)
    assertFalse(parseSessionCost(null).available)
    assertEquals("$0.42", formatUsd(0.42))
    assertEquals("—", formatUsd(null))
  }

  // -- B23 preflight -----------------------------------------------------------------------

  @Test fun pluginPreflightParsing() {
    val plan = parsePluginPreflight(el("""
      {"ok":true,"plan":{"key":"k1","minutes":60,"baselineWarning":"warn",
        "blockers":[{"name":"pkg","version":"1.0.0","publishedAt":1,"eligibleAt":2}],
        "ruleChanges":["pin pkg@1.0.0"],
        "targets":[{"name":"pkg","fromVersion":"0.9.0","version":"1.0.0"}]}}
    """))
    assertEquals("k1", plan?.key)
    assertEquals("pkg", plan?.blockers?.single()?.name)
    assertEquals(listOf("pin pkg@1.0.0"), plan?.ruleChanges)
    assertEquals("1.0.0", plan?.targets?.single()?.version)
    assertNull(parsePluginPreflight(el("""{"ok":true,"plan":{}}""")))
    assertNull(parsePluginPreflight(el("""{"ok":false}""")))
  }

  @Test fun pluginsRevisionParsing() {
    assertEquals("r9", pluginsRevisionOf(el("""{"revision":"r9"}""")))
    assertEquals("12", pluginsRevisionOf(el("""{"revision":12}""")))
    assertNull(pluginsRevisionOf(el("""{}""")))
    assertNull(pluginsRevisionOf(null))
  }

  // -- B3 export filename ---------------------------------------------------------------------

  @Test fun exportFileNameSanitizes() {
    assertEquals("dsh-session-abc_123.zip", sessionExportFileName("abc/123"))
    assertEquals("dsh-session-a_b.zip", sessionExportFileName("a b"))
  }

  // -- B5 attention reducer ---------------------------------------------------------------------

  @Test fun attentionInboxDedupesAndCounts() {
    fun entry(kind: AttentionKind, sid: String, detail: String = "") =
      AttentionEntry(kind, sid, "T-$sid", detail)
    val inbox = buildAttentionInbox(
      approvals = listOf(
        entry(AttentionKind.APPROVAL, "s1", "tool-a"),
        entry(AttentionKind.APPROVAL, "s1", "tool-a"),
        entry(AttentionKind.APPROVAL, "s1", "tool-b"),
        entry(AttentionKind.APPROVAL, "", "tool-x"),
      ),
      questions = listOf(entry(AttentionKind.QUESTION, "s2", "q?"), entry(AttentionKind.QUESTION, "s2", "q?")),
      runningSessions = listOf(
        entry(AttentionKind.RUNNING, "s3"),
        entry(AttentionKind.RUNNING, "s3"),
        entry(AttentionKind.APPROVAL, "s4"), // wrong kind filtered out of running
      ),
    )
    assertEquals(2, inbox.approvals.size)
    assertEquals(1, inbox.questions.size)
    assertEquals(1, inbox.running.size)
    assertEquals(3, inbox.needsReplyCount)
    assertEquals(4, inbox.totalCount)
  }

  // -- B7 update check ----------------------------------------------------------------------------

  @Test fun latestReleaseParsingAndVersionCompare() {
    val info = parseLatestRelease(el("""
      {"tag_name":"v1.3.0","name":"DSH Android 1.3.0","html_url":"https://example/r",
       "body":"notes",
       "assets":[{"name":"debug.apk","browser_download_url":"https://x/debug.apk"},
                 {"name":"dsh-android-release.apk","browser_download_url":"https://x/release.apk"}]}
    """))
    assertEquals("1.3.0", info?.version)
    assertEquals("https://x/release.apk", info?.apkUrl)
    assertNull(parseLatestRelease(el("""{"name":"x"}""")))
    assertTrue(isNewerVersion("1.2.0", "1.3.0"))
    assertTrue(isNewerVersion("1.2.0", "1.2.1"))
    assertFalse(isNewerVersion("1.2.0", "1.2.0"))
    assertFalse(isNewerVersion("1.3.0", "1.2.9"))
    assertTrue(isNewerVersion("1.3.0-rc1", "1.3.0"))
    assertEquals(0, compareVersions("1.2.0", "v1.2.0"))
    assertTrue(compareVersions("1.10.0", "1.9.0") > 0)
  }

  // -- Sessions home grouping by workspace ---------------------------------------

  private fun session(
    id: String,
    workspaceId: String? = null,
    cwd: String? = null,
    running: Boolean = false,
    updatedAt: Long = 0L,
    createdAt: Long = 0L,
  ) = SessionSummary(
    sessionId = id, title = "t-$id", cwd = cwd, workspaceId = workspaceId,
    running = running, blank = false, origin = null,
    createdAt = createdAt, updatedAt = updatedAt,
  )

  @Test fun sessionRowsGroupByWorkspaceOrderedByRecency() {
    val workspaces = listOf(Workspace("w1", "/home/u/proj-one"), Workspace("w2", "/home/u/proj-two"))
    val sessions = listOf(
      session("a", workspaceId = "w1", updatedAt = 100),
      session("b", workspaceId = "w2", updatedAt = 300, running = true),
      session("c", workspaceId = "w1", updatedAt = 200),
      session("d", cwd = "/elsewhere", updatedAt = 50),
      session("e", updatedAt = 10),
    )
    val rows = buildSessionRows(sessions, workspaces, pinnedIds = setOf("c"), collapsedKeys = emptySet())
    val headers = rows.filterIsInstance<SessionListRow.Header>()
    // w2 most recent activity (300) first, then w1 (200), cwd group (50), none (10).
    assertEquals(listOf("w2", "w1", "cwd:/elsewhere", "__none__"), headers.map { it.key })
    assertEquals("proj-two", headers[0].title)
    assertEquals("/home/u/proj-two", headers[0].subtitle)
    assertEquals("w2", headers[0].workspaceId)
    assertEquals(1, headers[0].runningCount)
    assertEquals(2, headers[1].count)
    assertEquals("No workspace", headers[3].title)
    // Pinned first within the group (stable otherwise).
    val w1Index = rows.indexOf(headers[1])
    val w1Items = rows.subList(w1Index + 1, rows.size)
      .takeWhile { it is SessionListRow.Item }
      .filterIsInstance<SessionListRow.Item>().map { it.session.sessionId }
    assertEquals(listOf("c", "a"), w1Items)
  }

  @Test fun sessionRowsCollapsedGroupRendersHeaderOnly() {
    val sessions = listOf(
      session("a", workspaceId = "w1", updatedAt = 10),
      session("b", workspaceId = "w1", updatedAt = 20),
    )
    val rows = buildSessionRows(sessions, emptyList(), emptySet(), collapsedKeys = setOf("w1"))
    assertEquals(1, rows.size)
    val header = rows.single() as SessionListRow.Header
    assertTrue(header.collapsed)
    assertEquals(2, header.count)
    assertEquals("w1", header.workspaceId)
  }

  @Test fun sessionRowsPendingCountsAndCwdWorkspaceResolution() {
    val workspaces = listOf(Workspace("w9", "/work/nine"))
    val sessions = listOf(
      session("a", cwd = "/work/nine", updatedAt = 5),
      session("b", cwd = "/work/nine", updatedAt = 6),
    )
    val rows = buildSessionRows(sessions, workspaces, emptySet(), emptySet(), pendingCounts = mapOf("a" to 2, "b" to 1))
    val header = rows.first() as SessionListRow.Header
    assertEquals(3, header.pendingCount)
    // cwd-only group resolves back to the registered workspace id for the + action.
    assertEquals("w9", header.workspaceId)
    assertEquals("nine", header.title)
  }

  @Test fun sessionRowsEmptyInput() {
    assertTrue(buildSessionRows(emptyList(), emptyList(), emptySet(), emptySet()).isEmpty())
  }
}
