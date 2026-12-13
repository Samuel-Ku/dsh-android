package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AnnouncementsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private val now = 1_800_000_000_000L
  private val base = "https://gw.example.com/remote"

  private fun obj(s: String): JsonObject = json.parseToJsonElement(s) as JsonObject
  private fun el(s: String): JsonElement = json.parseToJsonElement(s)

  private fun assertIae(msg: String, block: () -> Unit) {
    try {
      block()
      fail("expected IllegalArgumentException('$msg')")
    } catch (e: IllegalArgumentException) {
      assertEquals(msg, e.message)
    }
  }

  // -- poll normalization ---------------------------------------------------------

  @Test fun pollLegacySingle() {
    val poll = parseAnnouncementPoll(
      el("""{"question":"Pick one","options":[{"id":"a","label":"Alpha"},{"id":"b","label":"Beta","description":"second"}]}"""),
      announcementId = "ann1",
    )!!
    assertEquals("ann1", poll.id) // fell back to announcement id
    assertTrue(poll.legacy)
    assertEquals("Pick one", poll.question)
    assertEquals(1, poll.questions.size)
    val q = poll.questions[0]
    assertEquals("answer", q.id)
    assertEquals("single", q.type)
    assertEquals(1, q.min)
    assertEquals(1, q.max)
    assertEquals(2, poll.options.size)
    assertEquals("second", poll.options[1].description)
  }

  @Test fun pollMultiQuestion() {
    val poll = parseAnnouncementPoll(
      el(
        """{"id":"p1","title":"Survey","questions":[{"id":"q1","question":"Pick","type":"multiple","required":true,"minSelections":1,"maxSelections":2,"options":[{"id":"a","label":"A"},{"id":"b","label":"B"},{"id":"c","label":"C"}]},{"id":"q2","question":"Why?","type":"text","required":false,"maxLength":100,"placeholder":"type here"}]}"""
      ),
      announcementId = "ann1",
    )!!
    assertFalse(poll.legacy)
    assertEquals("Survey", poll.question) // title fallback
    assertTrue(poll.options.isEmpty()) // multi-question: no top-level options
    assertEquals(2, poll.questions.size)
    assertEquals(1, poll.questions[0].min)
    assertEquals(2, poll.questions[0].max)
    assertEquals(0, poll.questions[1].min)
    assertEquals(100, poll.questions[1].max)
    assertEquals("type here", poll.questions[1].placeholder)
  }

  @Test fun pollInvalidVariants() {
    fun poll(s: String) = parseAnnouncementPoll(el(s), "ann1")
    // Single option only.
    assertNull(poll("""{"questions":[{"id":"q","question":"Q","options":[{"id":"a","label":"A"}]}]}"""))
    // Duplicate option id.
    assertNull(poll("""{"questions":[{"id":"q","question":"Q","options":[{"id":"a","label":"A"},{"id":"a","label":"B"}]}]}"""))
    // Duplicate question id.
    assertNull(
      poll(
        """{"questions":[{"id":"q","question":"Q1","options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]},{"id":"q","question":"Q2","options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]}]}"""
      )
    )
    // Unknown type.
    assertNull(poll("""{"questions":[{"id":"q","question":"Q","type":"ranked","options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]}]}"""))
    // Blank question.
    assertNull(poll("""{"questions":[{"id":"q","question":"  ","options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]}]}"""))
    // min > max.
    assertNull(
      poll(
        """{"questions":[{"id":"q","question":"Q","type":"multiple","minSelections":3,"maxSelections":2,"options":[{"id":"a","label":"A"},{"id":"b","label":"B"},{"id":"c","label":"C"}]}]}"""
      )
    )
    // Text max beyond 1200 cap.
    assertNull(poll("""{"questions":[{"id":"q","question":"Q","type":"text","maxLength":1201}]}"""))
    // Non-integer min (1.5) is invalid.
    assertNull(
      poll(
        """{"questions":[{"id":"q","question":"Q","type":"multiple","minSelections":1.5,"options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]}]}"""
      )
    )
    // 9 questions exceeds the cap.
    val nine = (1..9).joinToString(",") {
      """{"id":"q$it","question":"Q$it","type":"text"}"""
    }
    assertNull(parseAnnouncementPoll(el("""{"questions":[$nine]}"""), "ann1"))
    assertNull(parseAnnouncementPoll(null, "ann1"))
    assertNull(parseAnnouncementPoll(el("\"str\""), "ann1"))
  }

  // -- announcement normalization ---------------------------------------------------

  @Test fun announcementValidAndActionUrl() {
    val a = parseAnnouncement(
      el(
        """{"id":"ann1","title":"Hello","content":"Body text","publishedAt":"2026-01-01T00:00:00Z","actionUrl":"/docs/x","actionText":"Read","force":true}"""
      ),
      base, now, "1.0.0",
    )!!
    assertEquals("ann1", a.id)
    assertEquals("https://gw.example.com/docs/x", a.actionUrl)
    assertEquals("Read", a.actionText)
    assertTrue(a.force)
    assertEquals(1_767_225_600_000L, a.publishedAt)
    assertNull(a.summary)
    assertTrue(a.sections.isEmpty())
    assertNull(a.poll)

    // Absolute https action URL passes through; javascript: is dropped.
    val abs = parseAnnouncement(
      el("""{"id":"a2","title":"T","content":"C","actionUrl":"https://example.com/x?y=1"}"""), base, now, "1.0.0",
    )!!
    assertEquals("https://example.com/x?y=1", abs.actionUrl)
    val js = parseAnnouncement(
      el("""{"id":"a3","title":"T","content":"C","actionUrl":"javascript:alert(1)"}"""), base, now, "1.0.0",
    )!!
    assertNull(js.actionUrl)
  }

  @Test fun announcementDateGatesAndRequiredFields() {
    fun ann(s: String) = parseAnnouncement(el(s), base, now, "1.0.0")
    // Future publish.
    assertNull(ann("""{"id":"a","title":"T","content":"C","publishedAt":"2999-01-01T00:00:00Z"}"""))
    // Expired.
    assertNull(ann("""{"id":"a","title":"T","content":"C","expiresAt":"2020-01-01T00:00:00Z"}"""))
    // Garbage expiresAt is ignored, announcement survives.
    assertEquals("a", ann("""{"id":"a","title":"T","content":"C","expiresAt":"soon"}""")!!.id)
    // Missing required fields.
    assertNull(ann("""{"title":"T","content":"C"}"""))
    assertNull(ann("""{"id":"a","content":"C"}"""))
    assertNull(ann("""{"id":"a","title":"T"}"""))
    assertNull(ann("""{"id":"a","title":"  ","content":"C"}"""))
    // body field accepted as content.
    assertEquals("from body", ann("""{"id":"a","title":"T","body":"from body"}""")!!.content)
  }

  @Test fun announcementPresentationRules() {
    val ok = parseAnnouncement(
      el(
        """{"id":"a","title":"T","content":"C","summary":"  Sum  ","sections":[{"title":"S1","content":"Body1","expanded":true},{"title":"S2","content":"Body2"}]}"""
      ),
      base, now, "1.0.0",
    )!!
    assertEquals("Sum", ok.summary)
    assertEquals(2, ok.sections.size)
    assertTrue(ok.sections[0].expanded)
    assertFalse(ok.sections[1].expanded)

    // Invalid presentation drops only summary/sections.
    val longSummary = "s".repeat(2001)
    val bad1 = parseAnnouncement(
      el("""{"id":"a","title":"T","content":"C","summary":"$longSummary","sections":[{"title":"S","content":"B"}]}"""),
      base, now, "1.0.0",
    )!!
    assertNull(bad1.summary)
    assertTrue(bad1.sections.isEmpty())

    val nine = (1..9).joinToString(",") { """{"title":"S$it","content":"B"}""" }
    val bad2 = parseAnnouncement(el("""{"id":"a","title":"T","content":"C","summary":"S","sections":[$nine]}"""), base, now, "1.0.0")!!
    assertNull(bad2.summary)

    val bigSection = "b".repeat(10_001)
    val bad3 = parseAnnouncement(
      el("""{"id":"a","title":"T","content":"C","summary":"S","sections":[{"title":"T","content":"$bigSection"}]}"""),
      base, now, "1.0.0",
    )!!
    assertNull(bad3.summary)
    assertTrue(bad3.sections.isEmpty())
  }

  @Test fun parseAnnouncementsSortAndFilter() {
    val list = parseAnnouncements(
      el(
        """{"items":[{"id":"old","title":"T","content":"C","publishedAt":"2026-01-01T00:00:00Z"},{"id":"new","title":"T","content":"C","publishedAt":"2026-06-01T00:00:00Z"},{"id":"future","title":"T","content":"C","publishedAt":"2999-01-01T00:00:00Z"}]}"""
      ),
      base, now, "1.0.0",
    )
    assertEquals(listOf("new", "old"), list.map { it.id })
    assertEquals(emptyList<Announcement>(), parseAnnouncements(el("\"junk\""), base, now, "1.0.0"))
    assertEquals(emptyList<Announcement>(), parseAnnouncements(null, base, now, "1.0.0"))
    val single = parseAnnouncements(el("""{"id":"one","title":"T","content":"C"}"""), base, now, "1.0.0")
    assertEquals(listOf("one"), single.map { it.id })
  }

  // -- answer validation ------------------------------------------------------------

  private fun multiPoll() = parseAnnouncementPoll(
    el(
      """{"id":"p1","questions":[{"id":"q1","question":"Pick","type":"multiple","required":true,"minSelections":1,"maxSelections":2,"options":[{"id":"a","label":"A"},{"id":"b","label":"B"},{"id":"c","label":"C"}]},{"id":"q2","question":"Why?","type":"text","required":false,"maxLength":10}]}"""
    ),
    "ann1",
  )!!

  @Test fun validateLegacyShape() {
    val legacy = parseAnnouncementPoll(
      el("""{"question":"Pick one","options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]}"""),
      "ann1",
    )!!
    val out = validateAnnouncementAnswer(legacy, listOf(AnnAnswer("whatever", listOf("b"))))
    assertEquals(JsonPrimitive("b"), out["optionId"])
    // Original JS validate(): per-question count check fires before the
    // aggregate "answer required" check, so empty legacy answers fail count.
    assertIae("invalid selection count") { validateAnnouncementAnswer(legacy, emptyList()) }
    assertIae("poll option not found") {
      validateAnnouncementAnswer(legacy, listOf(AnnAnswer("x", listOf("zzz"))))
    }
  }

  @Test fun validateModernRules() {
    val poll = multiPoll()
    // Option order normalized to poll order; text trimmed.
    val out = validateAnnouncementAnswer(
      poll,
      listOf(
        AnnAnswer("q2", text = "  because  "),
        AnnAnswer("q1", optionIds = listOf("c", "a")),
      ),
    )
    val answers = out["answers"] as kotlinx.serialization.json.JsonArray
    assertEquals(2, answers.size)
    val first = answers[0] as JsonObject
    assertEquals(JsonPrimitive("q1"), first["questionId"])
    assertEquals(
      listOf("a", "c"),
      (first["optionIds"] as kotlinx.serialization.json.JsonArray).map { (it as JsonPrimitive).content },
    )
    assertEquals(JsonPrimitive("because"), (answers[1] as JsonObject)["text"])

    assertIae("invalid selection count") {
      validateAnnouncementAnswer(poll, listOf(AnnAnswer("q1", optionIds = listOf("a", "b", "c"))))
    }
    assertIae("invalid selection count") {
      validateAnnouncementAnswer(poll, listOf(AnnAnswer("q1", optionIds = listOf("a", "a"))))
    }
    assertIae("invalid selection count") {
      validateAnnouncementAnswer(poll, listOf(AnnAnswer("q2", text = "hi"))) // required q1 missing
    }
    assertIae("poll option not found") {
      validateAnnouncementAnswer(poll, listOf(AnnAnswer("q1", optionIds = listOf("zzz"))))
    }
    assertIae("invalid text") {
      validateAnnouncementAnswer(
        poll,
        listOf(AnnAnswer("q1", optionIds = listOf("a")), AnnAnswer("q2", text = "x".repeat(11))),
      )
    }
    assertIae("invalid text") {
      validateAnnouncementAnswer(
        poll,
        listOf(AnnAnswer("q1", optionIds = listOf("a")), AnnAnswer("q2", text = "bad\u0001text")),
      )
    }
    assertIae("invalid question") {
      validateAnnouncementAnswer(poll, listOf(AnnAnswer("ghost", optionIds = listOf("a"))))
    }
    assertIae("invalid question") {
      validateAnnouncementAnswer(
        poll,
        listOf(AnnAnswer("q1", optionIds = listOf("a")), AnnAnswer("q1", optionIds = listOf("b"))),
      )
    }
    assertIae("invalid answers") {
      validateAnnouncementAnswer(
        poll,
        listOf(AnnAnswer("q1", optionIds = listOf("a")), AnnAnswer("q2", text = "ok"), AnnAnswer("q2", text = "dup")),
      )
    }
  }

  @Test fun validateAnswerRequiredWhenAllOptionalSkipped() {
    val poll = parseAnnouncementPoll(
      el("""{"questions":[{"id":"q1","question":"Opt?","type":"multiple","required":false,"options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]}]}"""),
      "ann1",
    )!!
    assertIae("answer required") { validateAnnouncementAnswer(poll, emptyList()) }
    assertIae("answer required") { validateAnnouncementAnswer(poll, listOf(AnnAnswer("q1"))) }
  }

  @Test fun pollMessageEncodeAndCap() {
    val answer = validateAnnouncementAnswer(multiPoll(), listOf(AnnAnswer("q1", optionIds = listOf("b"))))
    val msg = announcementPollMessage("ann1", "p1", answer)!!
    assertTrue(msg.startsWith("POLL {"))
    assertTrue(msg.contains("\"announcementId\":\"ann1\""))
    assertTrue(msg.contains("\"pollId\":\"p1\""))
    assertTrue(msg.contains("\"optionIds\":[\"b\"]"))

    val huge = buildJsonObjectText("x".repeat(3000))
    assertNull(announcementPollMessage("ann1", "p1", huge))
  }

  // -- Batch 7g: version comparison + gate -----------------------------------------

  @Test fun cmpVersionCoreAndPadding() {
    assertEquals(0, cmpVersion("1.2.3", "1.2.3"))
    assertTrue(cmpVersion("1.2.3", "1.2.4") < 0)
    assertTrue(cmpVersion("1.2.4", "1.2.3") > 0)
    assertTrue(cmpVersion("2.0.0", "1.9.9") > 0)
    // Numeric segments, not lexicographic.
    assertTrue(cmpVersion("1.10.0", "1.9.0") > 0)
    // Unparseable versions compare as 0.0.0.
    assertEquals(0, cmpVersion("1.2", "0.0.0"))
    assertEquals(0, cmpVersion("", "0.0.0"))
    assertEquals(0, cmpVersion("garbage", "0.0.0"))
    assertTrue(cmpVersion("1.2.3", "1.2") > 0)
    assertTrue(cmpVersion(" 1.2.3 ", "1.2.3") == 0)
  }

  @Test fun cmpVersionPrereleaseRules() {
    // Release > any prerelease of the same core.
    assertTrue(cmpVersion("1.2.3", "1.2.3-rc.1") > 0)
    assertTrue(cmpVersion("1.2.3-rc.1", "1.2.3") < 0)
    // Numeric prerelease segments compare numerically.
    assertTrue(cmpVersion("1.0.0-rc.1", "1.0.0-rc.2") < 0)
    assertTrue(cmpVersion("1.0.0-rc.10", "1.0.0-rc.2") > 0)
    // Alpha segments compare lexicographically.
    assertTrue(cmpVersion("1.0.0-alpha", "1.0.0-beta") < 0)
    // Numeric segment < alpha segment at same position.
    assertTrue(cmpVersion("1.0.0-1", "1.0.0-rc") < 0)
    assertTrue(cmpVersion("1.0.0-rc", "1.0.0-1") > 0)
    // Missing segment counts as "" (non-numeric): "rc.1" vs "rc.1.1" -> rc.1 greater.
    assertTrue(cmpVersion("1.0.0-rc.1", "1.0.0-rc.1.1") > 0)
    assertEquals(0, cmpVersion("1.0.0-rc.1", "1.0.0-rc.1"))
  }

  @Test fun announcementVersionGate() {
    fun gated(json: String, version: String) = parseAnnouncement(el(json), base, now, version)
    val minAnn = """{"id":"a","title":"T","content":"C","minVersion":"2.0.0"}"""
    assertNull(gated(minAnn, "1.0.0"))
    assertEquals("a", gated(minAnn, "2.0.0")!!.id)
    assertEquals("a", gated(minAnn, "2.5.1")!!.id)
    // minAppVersion alias.
    assertNull(gated("""{"id":"a","title":"T","content":"C","minAppVersion":"3.0.0"}""", "2.0.0"))
    // maxVersion / maxAppVersion.
    assertNull(gated("""{"id":"a","title":"T","content":"C","maxVersion":"1.5.0"}""", "2.0.0"))
    assertEquals("a", gated("""{"id":"a","title":"T","content":"C","maxVersion":"1.5.0"}""", "1.5.0")!!.id)
    assertNull(gated("""{"id":"a","title":"T","content":"C","maxAppVersion":"0.9.0"}""", "1.0.0"))
    // Blank local version invalidates everything (incl. ungated announcements).
    assertNull(gated("""{"id":"a","title":"T","content":"C"}""", ""))
    assertNull(gated("""{"id":"a","title":"T","content":"C"}""", "   "))
    // Default param (omitted) is blank -> invalid.
    assertNull(parseAnnouncement(el("""{"id":"a","title":"T","content":"C"}"""), base, now))
    // Unparseable gate bounds compare as 0.0.0.
    assertEquals("a", gated("""{"id":"a","title":"T","content":"C","minVersion":"soon"}""", "1.0.0")!!.id)
  }

  @Test fun parseAnnouncementsThreadsVersion() {
    val payload = """{"items":[{"id":"v1","title":"T","content":"C","minVersion":"2.0.0"},{"id":"v2","title":"T","content":"C"}]}"""
    assertEquals(listOf("v2"), parseAnnouncements(el(payload), base, now, "1.0.0").map { it.id })
    assertEquals(listOf("v1", "v2"), parseAnnouncements(el(payload), base, now, "2.0.0").map { it.id }.sorted())
    assertTrue(parseAnnouncements(el(payload), base, now).isEmpty())
  }

  private fun buildJsonObjectText(text: String): JsonObject =
    JsonObject(mapOf("answers" to kotlinx.serialization.json.JsonArray(
      listOf(JsonObject(mapOf("questionId" to JsonPrimitive("q2"), "text" to JsonPrimitive(text))))
    )))
}
