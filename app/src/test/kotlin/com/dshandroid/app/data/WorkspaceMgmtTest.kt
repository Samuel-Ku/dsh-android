package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec #20 ticket #14 — workspace management payload builders, parsers and
 * pure validation/impact logic. Recorded shapes are from the live gateway
 * probe (2026-12-14, scratch workspaces created/renamed/reordered/removed
 * via workspace.create/rename/insertBefore/insertSessionBefore/delete).
 */
class WorkspaceMgmtTest {
  private val json = Json { ignoreUnknownKeys = true }
  private fun el(text: String): JsonElement = json.parseToJsonElement(text)

  private fun ws(id: String, title: String, path: String = "/home/x/$id", sessionIds: List<String> = emptyList()) =
    WorkspaceMgmtInfo(workspaceId = id, path = path, title = title, sessionIds = sessionIds)

  private fun session(id: String, title: String = "", cwd: String? = null, wsId: String? = null) = SessionSummary(
    sessionId = id, title = title, cwd = cwd, workspaceId = wsId, running = false, blank = false,
    origin = null, createdAt = 0L, updatedAt = 0L,
  )

  // -- payload builders (verified live) ---------------------------------------

  @Test fun renamePayloadIsWorkspaceIdAndTitle() {
    val p = buildWorkspaceRenamePayload("w1", "New name")
    assertEquals("w1", (p["workspaceId"] as JsonPrimitive).content)
    assertEquals("New name", (p["title"] as JsonPrimitive).content)
    assertEquals(2, p.size)
  }

  @Test fun deletePayloadIsWorkspaceIdOnly() {
    val p = buildWorkspaceDeletePayload("w1")
    assertEquals("w1", (p["workspaceId"] as JsonPrimitive).content)
    assertEquals(1, p.size)
  }

  @Test fun insertBeforePayloadOmitsAnchorWhenAppending() {
    val withAnchor = buildWorkspaceInsertBeforePayload("w2", "w1")
    assertEquals("w2", (withAnchor["workspaceId"] as JsonPrimitive).content)
    assertEquals("w1", (withAnchor["beforeWorkspaceId"] as JsonPrimitive).content)
    val append = buildWorkspaceInsertBeforePayload("w2", null)
    assertEquals("w2", (append["workspaceId"] as JsonPrimitive).content)
    assertFalse("omitted anchor must be absent, not null", append.containsKey("beforeWorkspaceId"))
    assertEquals(1, append.size)
  }

  @Test fun insertSessionBeforePayloadOmitsAnchorWhenAppending() {
    val withAnchor = buildWorkspaceInsertSessionBeforePayload("w1", "s2", "s1")
    assertEquals("w1", (withAnchor["workspaceId"] as JsonPrimitive).content)
    assertEquals("s2", (withAnchor["sessionId"] as JsonPrimitive).content)
    assertEquals("s1", (withAnchor["beforeSessionId"] as JsonPrimitive).content)
    val append = buildWorkspaceInsertSessionBeforePayload("w1", "s2", null)
    assertFalse(append.containsKey("beforeSessionId"))
    assertEquals(2, append.size)
  }

  // -- parsers (recorded live shapes) ------------------------------------------

  @Test fun mgmtListParsesItemsWithTitleAndSessionIds() {
    val rows = parseWorkspaceMgmtList(el("""
      {"items":[
        {"workspaceId":"4e3f7960-182a-446e-ac13-c12b034d51fe","path":"/home/stealth/.dsh-tmp/opencode/spec14-scratch/a","title":"spec14-scratch-A-renamed","sessionIds":["session-873b","session-17db"],"createdAt":"2026-12-14T10:33:41.418Z","updatedAt":"2026-12-14T10:34:55.112Z"},
        {"workspaceId":"962942c8-5058-4b6d-bae0-4a50023ac8aa","path":"/home/stealth/.dsh-tmp/opencode/spec14-scratch/b","title":"b","sessionIds":[],"createdAt":"2026-12-14T10:33:41.585Z","updatedAt":"2026-12-14T10:33:41.585Z"}
      ],"archivedSessionIds":[],"pinnedSessionIds":[]}
    """))
    assertEquals(2, rows.size)
    assertEquals("spec14-scratch-A-renamed", rows[0].title)
    assertEquals("spec14-scratch-A-renamed", rows[0].name)
    assertEquals(listOf("session-873b", "session-17db"), rows[0].sessionIds)
    assertEquals("b", rows[1].name)
  }

  @Test fun mgmtListSkipsIdlessAndDupesAndFallsBackNameToBasename() {
    val rows = parseWorkspaceMgmtList(el("""
      {"workspaces":[
        {"path":"/home/x/no-id","title":"skipme"},
        {"workspaceId":"w1","path":"/home/x/proj","title":"  ","sessionIds":"junk"},
        {"workspaceId":"w1","path":"/home/x/proj","title":"dupe"},
        42
      ]}
    """))
    assertEquals(1, rows.size)
    assertEquals("proj", rows[0].name)
    assertEquals(emptyList<String>(), rows[0].sessionIds)
    assertEquals(emptyList<WorkspaceMgmtInfo>(), parseWorkspaceMgmtList(null))
    assertEquals(emptyList<WorkspaceMgmtInfo>(), parseWorkspaceMgmtList(el("""{"items":"junk"}""")))
  }

  @Test fun renameResultVerifiesIdAndTitle() {
    val value = el("""{"workspace":{"workspaceId":"w1","path":"/home/x/proj","title":"New","sessionIds":[]}}""")
    val ok = parseRenamedWorkspace(value, "w1", "New")
    assertEquals("w1", ok?.workspaceId)
    assertEquals("New", ok?.title)
    assertNull(parseRenamedWorkspace(value, "w1", "Other"))
    assertNull(parseRenamedWorkspace(value, "w2", "New"))
    assertNull(parseRenamedWorkspace(el("""{"something":1}"""), "w1", "New"))
    assertNull(parseRenamedWorkspace(null, "w1", "New"))
  }

  @Test fun deleteResultRequiresDeletedTrue() {
    assertTrue(parseWorkspaceDeleteValue(el("""{"deleted":true}""")))
    assertFalse(parseWorkspaceDeleteValue(el("""{"deleted":false}""")))
    assertFalse(parseWorkspaceDeleteValue(el("""{}""")))
    assertFalse(parseWorkspaceDeleteValue(null))
  }

  @Test fun orderValueParsesCompleteWorkspaceIds() {
    val ids = parseWorkspaceOrderValue(el("""{"workspaceIds":["962942c8","4e3f7960","5f5a45e8"]}"""))
    assertEquals(listOf("962942c8", "4e3f7960", "5f5a45e8"), ids)
    assertEquals(listOf("a"), parseWorkspaceOrderValue(el("""{"workspaceIds":["a","","b",7]}""")).filter { it == "a" })
    assertEquals(emptyList<String>(), parseWorkspaceOrderValue(el("""{}""")))
    assertEquals(emptyList<String>(), parseWorkspaceOrderValue(null))
  }

  @Test fun insertSessionResultParsesWorkspaceRow() {
    val value = el("""{"workspace":{"workspaceId":"w1","path":"/home/x/proj","title":"Proj","sessionIds":["s2","s1"]}}""")
    val row = parseInsertedSessionWorkspace(value, "w1")
    assertEquals(listOf("s2", "s1"), row?.sessionIds)
    assertNull(parseInsertedSessionWorkspace(value, "w2"))
    assertNull(parseInsertedSessionWorkspace(null, "w1"))
  }

  // -- title validation (mirror of web validateWorkspaceTitle) -----------------

  @Test fun titleValidationTrimsAndAcceptsNewName() {
    val all = listOf(ws("w1", "Old"), ws("w2", "Other"))
    val v = validateWorkspaceTitle("  New name  ", all, "w1")
    assertTrue(v.ok)
    assertEquals("New name", v.title)
    assertNull(v.errorCode)
  }

  @Test fun titleValidationRejectsBlankUnchangedAndConflict() {
    val all = listOf(ws("w1", "Old"), ws("w2", "Other"))
    assertEquals("blank", validateWorkspaceTitle("   ", all, "w1").errorCode)
    assertEquals("blank", validateWorkspaceTitle("", all, "w1").errorCode)
    assertEquals("unchanged", validateWorkspaceTitle("Old", all, "w1").errorCode)
    assertEquals("unchanged", validateWorkspaceTitle("  Old ", all, "w1").errorCode)
    assertEquals("conflict", validateWorkspaceTitle("Other", all, "w1").errorCode)
    // Case differs from every existing title: host treats titles case-sensitively.
    assertTrue(validateWorkspaceTitle("other", all, "w1").ok)
    assertFalse(validateWorkspaceTitle("Other", all, "w1").ok)
  }

  // -- impact (mirror of web workspaceImpact / sessionBelongsToWorkspace) ------

  @Test fun impactCountsByWorkspaceIdMembershipAndCwd() {
    val w = ws("w1", "Proj", path = "/home/x/proj", sessionIds = listOf("s-member"))
    val sessions = listOf(
      session("s-byid", title = "By id", wsId = "w1"),
      session("s-member", title = "Member", wsId = null, cwd = "/elsewhere"),
      session("s-cwd", title = "Cwd under", cwd = "/home/x/proj/sub/dir"),
      session("s-cwdexact", title = "Cwd exact", cwd = "/home/x/proj"),
      session("s-out", title = "Outside", cwd = "/home/x/proj2"),
      session("s-other", title = "Other ws", wsId = "w2"),
      session("s-byid", title = "Dupe id", wsId = "w1"),
    )
    val impact = workspaceImpact(w, sessions, archivedIds = setOf("s-byid", "s-out"), pinnedIds = setOf("s-cwd"))
    assertEquals("w1", impact.workspaceId)
    assertEquals("Proj", impact.name)
    assertEquals("/home/x/proj", impact.path)
    assertEquals(4, impact.total)
    assertEquals(1, impact.archivedCount)
    assertEquals(1, impact.pinnedCount)
    assertEquals(listOf("s-byid", "s-member", "s-cwd", "s-cwdexact"), impact.sessions.map { it.sessionId })
    assertTrue(impact.sessions[0].archived)
    assertTrue(impact.sessions[2].pinned)
  }

  @Test fun impactForUnknownOrEmptyIsZeroed() {
    val w = ws("w9", "Empty", path = "/home/x/empty")
    val impact = workspaceImpact(w, emptyList(), emptySet(), emptySet())
    assertEquals(0, impact.total)
    assertEquals(0, impact.archivedCount)
    assertEquals(0, impact.pinnedCount)
    assertTrue(impact.sessions.isEmpty())
  }

  // -- removal confirmation text (mirror of web removeWorkspaceConfirmation) ---

  @Test fun removalConfirmationNamesImpactAndRegistrationOnly() {
    val w = ws("w1", "Proj", path = "/home/x/proj")
    val impact = workspaceImpact(
      w,
      listOf(session("s1", title = "First chat", wsId = "w1"), session("s2", title = "Second", wsId = "w1")),
      archivedIds = setOf("s2"), pinnedIds = emptySet(),
    )
    val conf = removeWorkspaceConfirmation(w, impact)
    assertEquals("Remove workspace registration", conf.title)
    assertEquals("Remove registration only", conf.confirmLabel)
    assertTrue(conf.message.contains("\"Proj\"") || conf.message.contains("Proj"))
    assertTrue(conf.message.contains("/home/x/proj"))
    assertTrue(conf.message.contains("2 conversations are registered"))
    assertTrue(conf.message.contains("First chat"))
    assertTrue(conf.message.contains("1 of them are archived"))
    assertTrue(conf.message.contains("not deleted"))
  }

  @Test fun removalConfirmationWithNoSessionsSaysSo() {
    val w = ws("w1", "Proj", path = "/home/x/proj")
    val conf = removeWorkspaceConfirmation(w, workspaceImpact(w, emptyList(), emptySet(), emptySet()))
    assertTrue(conf.message.contains("no conversations are registered"))
  }

  // -- move-to-top anchors ------------------------------------------------------

  // -- one-step reorder anchors ----------------------------------------------------

  @Test fun moveUpAnchorIsImmediatePredecessor() {
    val ids = listOf("w1", "w2", "w3")
    assertEquals(ReorderAnchor("w1"), reorderAnchor(ids, "w2", moveUp = true))
    assertEquals(ReorderAnchor("w2"), reorderAnchor(ids, "w3", moveUp = true))
    // Already first: no-op.
    assertNull(reorderAnchor(ids, "w1", moveUp = true))
  }

  @Test fun moveDownAnchorIsEntryAfterSuccessorOrAppend() {
    val ids = listOf("w1", "w2", "w3", "w4")
    // Down by one: insert before the entry after the successor.
    assertEquals(ReorderAnchor("w3"), reorderAnchor(ids, "w1", moveUp = false))
    assertEquals(ReorderAnchor("w4"), reorderAnchor(ids, "w2", moveUp = false))
    // Second-to-last down: append (null anchor), distinct from no-op.
    assertEquals(ReorderAnchor(null), reorderAnchor(ids, "w3", moveUp = false))
    // Already last: no-op.
    assertNull(reorderAnchor(ids, "w4", moveUp = false))
    // Unknown id: no-op both ways.
    assertNull(reorderAnchor(ids, "ghost", moveUp = true))
    assertNull(reorderAnchor(ids, "ghost", moveUp = false))
    assertNull(reorderAnchor(emptyList(), "w1", moveUp = false))
  }

  @Test fun moveToTopAnchorIsFirstOtherId() {
    assertEquals("s1", firstOtherId(listOf("s2", "s1", "s3"), "s2"))
    assertEquals("s2", firstOtherId(listOf("s2", "s1"), "s1"))
    assertNull(firstOtherId(listOf("only"), "only"))
    assertNull(firstOtherId(emptyList(), "x"))
    // Moving id absent from the list: the head is still a valid anchor.
    assertEquals("s1", firstOtherId(listOf("s1", "s2"), "sx"))
  }
}
