package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeakTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun body(
    ok: Boolean = true,
    schema: Long = 1,
    source: String = "dsh-cost-meter",
    available: Boolean = true,
    enabled: Boolean = true,
    generatedAt: Long = NOW - 60_000,
    validUntil: Long = NOW - 60_000 + 7 * DAY,
    phase: String = """{"intoPeak":false,"transitions":[{"at":${NOW + 3_600_000},"intoPeak":true},{"at":${NOW + 7_200_000},"intoPeak":false}]}""",
    events: String = """[{"at":${NOW + 3_600_000},"notifyAt":${NOW + 3_600_000 - 600_000},"intoPeak":true}]""",
  ): JsonElement = json.parseToJsonElement(
    """{"ok":$ok,"schema":$schema,"source":"$source","available":$available,"enabled":$enabled,"generatedAt":$generatedAt,"validUntil":$validUntil,"phase":$phase,"events":$events}"""
  )

  @Test fun parseValidEnabled() {
    val s = parsePeakSchedule(body(), NOW)!!
    assertTrue(s.enabled)
    assertEquals(NOW - 60_000, s.generatedAt)
    assertEquals(NOW - 60_000 + 7 * DAY, s.validUntil)
    assertFalse(s.intoPeakNow)
    assertEquals(2, s.transitions.size)
    assertEquals(PeakTransition(NOW + 3_600_000, true), s.transitions[0])
    assertEquals(1, s.events.size)
    assertEquals(NOW + 3_000_000, s.events[0].notifyAt)
  }

  @Test fun parseDisabledAvailable() {
    val s = parsePeakSchedule(body(enabled = false, phase = """{"intoPeak":true,"transitions":[]}""", events = "[]"), NOW)!!
    assertFalse(s.enabled)
    assertFalse(s.intoPeakNow)
    assertTrue(s.transitions.isEmpty())
    assertTrue(s.events.isEmpty())
  }

  @Test fun parseInvalidIdentityFields() {
    assertNull(parsePeakSchedule(body(ok = false), NOW))
    assertNull(parsePeakSchedule(body(schema = 2), NOW))
    assertNull(parsePeakSchedule(body(source = "other"), NOW))
    assertNull(parsePeakSchedule(body(available = false), NOW))
    assertNull(parsePeakSchedule(json.parseToJsonElement("""{"schema":1,"source":"dsh-cost-meter","available":true}"""), NOW))
  }

  @Test fun parseInvalidWindows() {
    assertNull(parsePeakSchedule(body(generatedAt = NOW - 25 * HOUR), NOW))
    assertNotNull(parsePeakSchedule(body(generatedAt = NOW - DAY), NOW))
    assertNull(parsePeakSchedule(body(generatedAt = NOW + 6 * 60_000L), NOW))
    assertNotNull(parsePeakSchedule(body(generatedAt = NOW + 5 * 60_000L, validUntil = NOW + 5 * 60_000L + DAY), NOW))
    assertNull(parsePeakSchedule(body(validUntil = NOW), NOW))
    assertNotNull(parsePeakSchedule(body(validUntil = NOW - 60_000 + 8 * DAY), NOW))
    assertNull(parsePeakSchedule(body(validUntil = NOW - 60_000 + 8 * DAY + 1), NOW))
  }

  @Test fun parseInvalidEvents() {
    val at = NOW + 3_600_000
    fun ev(json: String) = body(events = "[$json]")
    assertNull(parsePeakSchedule(ev("""{"at":0,"notifyAt":0,"intoPeak":true}"""), NOW))
    assertNull(parsePeakSchedule(ev("""{"at":${NOW - 60_000 + 8 * DAY},"notifyAt":${NOW - 60_000 + 8 * DAY},"intoPeak":true}"""), NOW))
    assertNull(parsePeakSchedule(ev("""{"at":$at,"notifyAt":${at - 31 * 60_000L},"intoPeak":true}"""), NOW))
    // notifyAt == at-30min is outside the open-left window (at-30min, at].
    assertNull(parsePeakSchedule(ev("""{"at":$at,"notifyAt":${at - 30 * 60_000L},"intoPeak":true}"""), NOW))
    assertNotNull(parsePeakSchedule(ev("""{"at":$at,"notifyAt":$at,"intoPeak":true}"""), NOW))
    assertNull(parsePeakSchedule(ev("""{"at":$at,"notifyAt":${at - 1}}"""), NOW))
    assertNull(parsePeakSchedule(ev("""{"at":$at,"notifyAt":${at + 1},"intoPeak":true}"""), NOW))

    val many = (1..65).joinToString(",") { i -> """{"at":${NOW + i * 60_000L},"notifyAt":${NOW + i * 60_000L},"intoPeak":true}""" }
    assertNull(parsePeakSchedule(body(events = "[$many]"), NOW))
    val max = (1..64).joinToString(",") { i -> """{"at":${NOW + i * 60_000L},"notifyAt":${NOW + i * 60_000L},"intoPeak":true}""" }
    assertEquals(64, parsePeakSchedule(body(events = "[$max]"), NOW)!!.events.size)
  }

  @Test fun parseInvalidTransitions() {
    fun ph(transitions: String) = body(phase = """{"intoPeak":false,"transitions":$transitions}""")
    assertNull(parsePeakSchedule(ph("""[{"at":${NOW + 1000},"intoPeak":true},{"at":${NOW + 1000},"intoPeak":false}]"""), NOW))
    assertNull(parsePeakSchedule(ph("""[{"at":${NOW + 2000},"intoPeak":true},{"at":${NOW + 1000},"intoPeak":false}]"""), NOW))
    assertNull(parsePeakSchedule(ph("""[{"at":${NOW - 60_000 + 8 * DAY},"intoPeak":true}]"""), NOW))
    assertNull(parsePeakSchedule(ph("""[{"at":${NOW + 1000}}]"""), NOW))
    val many513 = (1..513).joinToString(",") { i -> """{"at":${NOW + i * 1000L},"intoPeak":true}""" }
    assertNull(parsePeakSchedule(ph("[$many513]"), NOW))
    // Missing phase entirely: valid, defaults to off-peak with no transitions.
    val noPhase = parsePeakSchedule(body(phase = "null", events = "[]"), NOW)!!
    assertFalse(noPhase.intoPeakNow)
    assertTrue(noPhase.transitions.isEmpty())
  }

  @Test fun parseGarbageNeverThrows() {
    assertNull(parsePeakSchedule(null, NOW))
    assertNull(parsePeakSchedule(json.parseToJsonElement("\"text\""), NOW))
    assertNull(parsePeakSchedule(json.parseToJsonElement("[1,2]"), NOW))
    assertNull(parsePeakSchedule(json.parseToJsonElement("""{"ok":"yes","schema":"1","source":5,"available":1}"""), NOW))
    assertNull(parsePeakSchedule(JsonObject(emptyMap()), NOW))
  }

  // -- PeakPolicy ---------------------------------------------------------------

  private fun schedule(
    generatedAt: Long = NOW - 1000,
    validUntil: Long = NOW + 7 * DAY,
    intoPeakNow: Boolean = false,
    transitions: List<PeakTransition> = listOf(
      PeakTransition(NOW - 100, true),
      PeakTransition(NOW + 5000, false),
    ),
    events: List<PeakEvent> = emptyList(),
  ) = PeakSchedule(true, generatedAt, validUntil, intoPeakNow, transitions, events)

  @Test fun phaseAtReplay() {
    val s = schedule()
    assertEquals(1, PeakPolicy.phaseAt(NOW, s))
    assertEquals(1, PeakPolicy.phaseAt(NOW + 4999, s))
    assertEquals(0, PeakPolicy.phaseAt(NOW + 5000, s))
    assertEquals(0, PeakPolicy.phaseAt(NOW - 500, s))
    assertEquals(0, PeakPolicy.phaseAt(s.validUntil, s))
  }

  @Test fun phaseAtUnknownCases() {
    assertEquals(-1, PeakPolicy.phaseAt(NOW - 2000, schedule()))
    assertEquals(-1, PeakPolicy.phaseAt(NOW + 8 * DAY, schedule()))
    assertEquals(-1, PeakPolicy.phaseAt(NOW, schedule(generatedAt = 0)))
    assertEquals(
      -1,
      PeakPolicy.phaseAt(
        NOW,
        schedule(transitions = listOf(PeakTransition(NOW + 2000, true), PeakTransition(NOW + 1000, false))),
      )
    )
    assertEquals(-1, PeakPolicy.phaseAt(NOW, schedule(transitions = listOf(PeakTransition(NOW + 8 * DAY, true)))))
    assertEquals(-1, PeakPolicy.phaseAt(NOW, schedule(transitions = listOf(PeakTransition(0, true)))))
    assertEquals(1, PeakPolicy.phaseAt(NOW, schedule(intoPeakNow = true, transitions = emptyList())))
  }

  @Test fun isDueEdges() {
    val validUntil = NOW + 7 * DAY
    val e = PeakEvent(at = NOW + 600_000, intoPeak = true, notifyAt = NOW)
    assertTrue(PeakPolicy.isDue(NOW, e, validUntil, lastFiredAt = 0))
    assertTrue(PeakPolicy.isDue(e.at + 30 * 60_000L, e, validUntil, lastFiredAt = 0))
    assertFalse(PeakPolicy.isDue(e.at + 30 * 60_000L + 1, e, validUntil, lastFiredAt = 0))
    assertFalse(PeakPolicy.isDue(NOW - 1, e, validUntil, lastFiredAt = 0))
    assertFalse(PeakPolicy.isDue(NOW, e, validUntil, lastFiredAt = e.at))
    assertTrue(PeakPolicy.isDue(NOW, e, validUntil, lastFiredAt = e.at - 1))
    assertFalse(PeakPolicy.isDue(validUntil + 1, e, validUntil, lastFiredAt = 0))
    val malformed = PeakEvent(at = NOW, intoPeak = true, notifyAt = NOW + 1000)
    assertFalse(PeakPolicy.isDue(NOW + 1000, malformed, validUntil, lastFiredAt = 0))
  }

  @Test fun nextEventPicksEarliestUpcoming() {
    val past = PeakEvent(NOW - 3_600_000, true, NOW - 3_600_000)
    val grace = PeakEvent(NOW - 600_000, true, NOW - 900_000)
    val soon = PeakEvent(NOW + 600_000, true, NOW - 300_000)
    val later = PeakEvent(NOW + 7_200_000, false, NOW + 6_600_000)
    val s = schedule(events = listOf(later, past, soon))
    assertEquals(soon, PeakPolicy.nextEvent(s, NOW))
    val s2 = schedule(events = listOf(past, grace))
    assertEquals(grace, PeakPolicy.nextEvent(s2, NOW))
    val s3 = schedule(events = listOf(past))
    assertNull(PeakPolicy.nextEvent(s3, NOW))
    assertNull(PeakPolicy.nextEvent(schedule(events = emptyList()), NOW))
  }

  private companion object {
    const val NOW: Long = 1_700_000_000_000L
    const val DAY: Long = 86_400_000L
    const val HOUR: Long = 3_600_000L
  }
}
