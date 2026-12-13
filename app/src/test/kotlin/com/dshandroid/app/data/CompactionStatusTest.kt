package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ticket #10: session.getCompactionStatus payload -> compact human line.
 *
 * Reference shapes: the web client's command-status operation
 * ({active, phase, startedAt, message, command, compactionId}) and the
 * spec's scheduled/done/none variants. All parsing is defensive:
 * missing/malformed fields degrade to a placeholder, never throw.
 */
class CompactionStatusTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun obj(s: String): JsonObject = json.parseToJsonElement(s) as JsonObject
  private fun el(s: String): JsonElement = json.parseToJsonElement(s)

  // 2023-11-14T22:13:20Z == 1700000000000 epoch millis.

  @Test fun scheduledInSteps_variants() {
    assertEquals(
      "Compaction: scheduled in 3 steps",
      compactionStatusText(obj("""{"state":"scheduled","stepsUntilCompaction":3}""")),
    )
    assertEquals(
      "Compaction: scheduled in 1 step",
      compactionStatusText(obj("""{"phase":"scheduled","scheduledInSteps":1}""")),
    )
    assertEquals(
      "Compaction: scheduled in 5 steps",
      compactionStatusText(obj("""{"stepsUntilCompaction":5}""")),
    )
    assertEquals(
      "Compaction: scheduled in 0 steps",
      compactionStatusText(obj("""{"status":"pending","stepsUntil":0}""")),
    )
    // String numbers are accepted leniently, like elsewhere in Models.kt.
    assertEquals(
      "Compaction: scheduled in 7 steps",
      compactionStatusText(obj("""{"scheduledInSteps":"7"}""")),
    )
    // Scheduled phase without a count still reads sensibly.
    assertEquals(
      "Compaction: scheduled",
      compactionStatusText(obj("""{"state":"scheduled"}""")),
    )
  }

  @Test fun doneAt_variants() {
    assertEquals(
      "Compaction: done at 2023-11-14 22:13 UTC",
      compactionStatusText(obj("""{"phase":"complete","completedAt":1700000000000}""")),
    )
    assertEquals(
      "Compaction: done at 2023-11-14 22:13 UTC",
      compactionStatusText(obj("""{"active":false,"state":"done","finishedAt":"2023-11-14T22:13:20Z"}""")),
    )
    assertEquals(
      "Compaction: done at 2023-11-14 22:13 UTC",
      compactionStatusText(obj("""{"lastCompactedAt":1700000000000}""")),
    )
    // Complete phase without any timestamp: no fabricated time.
    assertEquals(
      "Compaction: done",
      compactionStatusText(obj("""{"phase":"completed"}""")),
    )
  }

  @Test fun runningAndFailed_fromWebOperationShape() {
    assertEquals(
      "Compaction: running",
      compactionStatusText(obj("""{"active":true,"phase":"running","startedAt":1700000000000,"compactionId":"c1"}""")),
    )
    assertEquals(
      "Compaction: running",
      compactionStatusText(obj("""{"active":true,"startedAt":1700000000000}""")),
    )
    assertEquals(
      "Compaction: failed",
      compactionStatusText(obj("""{"active":false,"phase":"failed","startedAt":1700000000000}""")),
    )
    assertEquals(
      "Compaction: failed — boom",
      compactionStatusText(obj("""{"phase":"failed","message":"boom"}""")),
    )
    // Interrupted (session/end-seed in the web client) reads as failed-ish placeholder.
    assertEquals(
      "Compaction: unknown",
      compactionStatusText(obj("""{"phase":"interrupted"}""")),
    )
  }

  @Test fun none_variants() {
    assertEquals("Compaction: none", compactionStatusText(obj("""{"active":false}""")))
    assertEquals("Compaction: none", compactionStatusText(obj("""{"state":"none"}""")))
    assertEquals("Compaction: none", compactionStatusText(obj("""{"phase":"idle"}""")))
    assertEquals("Compaction: none", compactionStatusText(obj("""{"status":"not_scheduled"}""")))
  }

  @Test fun nestedOperationWrapper_unwrapped() {
    // Web command-status body shape: {ok, operation:{...}} (alias: {compact:{...}}).
    assertEquals(
      "Compaction: running",
      compactionStatusText(obj("""{"ok":true,"operation":{"active":true,"phase":"running","startedAt":1700000000000}}""")),
    )
    assertEquals(
      "Compaction: none",
      compactionStatusText(obj("""{"compact":{"active":false}}""")),
    )
    assertEquals(
      "Compaction: scheduled in 2 steps",
      compactionStatusText(obj("""{"compaction":{"state":"scheduled","stepsUntilCompaction":2}}""")),
    )
  }

  @Test fun missingAndMalformed_isUnknownNeverThrows() {
    assertEquals("Compaction: unknown", compactionStatusText(null as JsonElement?))
    assertEquals("Compaction: unknown", compactionStatusText(null as CommandOperation?))
    assertEquals("Compaction: unknown", compactionStatusText(el("null")))
    assertEquals("Compaction: unknown", compactionStatusText(obj("""{}""")))
    assertEquals("Compaction: unknown", compactionStatusText(obj("""{"unrelated":1}""")))
    assertEquals("Compaction: unknown", compactionStatusText(el("42")))
    assertEquals("Compaction: unknown", compactionStatusText(el("""["running"]""")))
    assertEquals("Compaction: unknown", compactionStatusText(el("\"garbage\"")))
    // Malformed field types are ignored, not coerced into a false reading.
    assertEquals("Compaction: unknown", compactionStatusText(obj("""{"active":"yes"}""")))
    assertEquals("Compaction: unknown", compactionStatusText(obj("""{"stepsUntilCompaction":-3}""")))
    assertEquals("Compaction: unknown", compactionStatusText(obj("""{"stepsUntilCompaction":"soon"}""")))
    assertEquals("Compaction: unknown", compactionStatusText(obj("""{"phase":42}""")))
    assertEquals("Compaction: unknown", compactionStatusText(obj("""{"startedAt":1700000000000}""")))
  }

  @Test fun bareStringState() {
    assertEquals("Compaction: none", compactionStatusText(el("\"none\"")))
    assertEquals("Compaction: running", compactionStatusText(el("\"running\"")))
  }

  @Test fun precedence_activeAndDoneBeatNoneScheduledStepsBeatNone() {
    // active:false + scheduled steps -> scheduled (not none).
    assertEquals(
      "Compaction: scheduled in 4 steps",
      compactionStatusText(obj("""{"active":false,"stepsUntilCompaction":4}""")),
    )
    // Complete beats inactive.
    assertEquals(
      "Compaction: done",
      compactionStatusText(obj("""{"active":false,"phase":"complete"}""")),
    )
    // Running beats a stale scheduled count.
    assertEquals(
      "Compaction: running",
      compactionStatusText(obj("""{"active":true,"stepsUntilCompaction":4}""")),
    )
  }
}
