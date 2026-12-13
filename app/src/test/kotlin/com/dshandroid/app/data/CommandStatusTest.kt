package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Command-status polling seam tests (issue #11).
 *
 * Wire shapes recorded from the reference gateway/web client:
 * - POST /remote/api/command -> {ok, executed, accepted, operation?|compact?}
 *   where operation = {id, active, phase, startedAt, executed?, message?, command?}
 * - GET /remote/api/command-status?sessionId= -> {ok, operation?|compact?}
 */
class CommandStatusTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun obj(s: String): JsonObject = json.parseToJsonElement(s).let { it as JsonObject }

  private fun op(
    id: String? = "op-1",
    startedAt: Long? = 1L,
    active: Boolean? = true,
    phase: String? = "running",
    executed: Boolean? = null,
    message: String? = null,
    command: String? = null,
  ) = CommandOperation(
    id = id, startedAt = startedAt, active = active, phase = phase,
    executed = executed, message = message, command = command,
  )

  // -- submit response parsing ------------------------------------------------

  @Test fun parseSubmit_asyncAcceptedOperation() {
    val r = parseCommandSubmit(
      obj("""{"ok":true,"executed":true,"accepted":true,"operation":{"id":"op-1","active":true,"phase":"running","startedAt":1,"command":"slow"}}""")
    )
    assertTrue(r.ok)
    assertEquals(true, r.executed)
    assertTrue(r.accepted)
    assertEquals("op-1", r.operation?.id)
    assertEquals(1L, r.operation?.startedAt)
    assertEquals(true, r.operation?.active)
    assertEquals("running", r.operation?.phase)
    assertEquals("slow", r.operation?.command)
  }

  @Test fun parseSubmit_compactAcceptedFallsBackToCompactKey() {
    val r = parseCommandSubmit(
      obj("""{"ok":true,"executed":true,"accepted":true,"compact":{"active":true,"phase":"running","startedAt":1000}}""")
    )
    assertTrue(r.accepted)
    assertNull(r.operation?.id)
    assertEquals(1000L, r.operation?.startedAt)
    assertEquals(true, r.operation?.active)
  }

  @Test fun parseSubmit_synchronousExecutedNoOperation() {
    val r = parseCommandSubmit(obj("""{"ok":true,"executed":true}"""))
    assertTrue(r.ok)
    assertEquals(true, r.executed)
    assertFalse(r.accepted)
    assertNull(r.operation)
  }

  @Test fun parseSubmit_notExecutedAndRejected() {
    val notExecuted = parseCommandSubmit(obj("""{"ok":true,"executed":false}"""))
    assertEquals(false, notExecuted.executed)
    val rejected = parseCommandSubmit(obj("""{"ok":false,"error":"nope"}"""))
    assertFalse(rejected.ok)
  }

  // -- status response parsing -------------------------------------------------

  @Test fun parseStatus_operationFields() {
    val op = parseCommandStatus(
      obj("""{"ok":true,"operation":{"id":"op-1","startedAt":1,"active":false,"phase":"complete","executed":true,"message":"slow command complete","command":"slow"}}""")
    )!!
    assertEquals("op-1", op.id)
    assertEquals(1L, op.startedAt)
    assertEquals(false, op.active)
    assertEquals("complete", op.phase)
    assertEquals(true, op.executed)
    assertEquals("slow command complete", op.message)
    assertEquals("slow", op.command)
  }

  @Test fun parseStatus_compactFallbackAndMissing() {
    val compact = parseCommandStatus(
      obj("""{"ok":true,"compact":{"active":false,"phase":"complete","startedAt":1000}}""")
    )!!
    assertEquals(false, compact.active)
    assertEquals("complete", compact.phase)
    assertNull(parseCommandStatus(obj("""{"ok":true}""")))
    assertNull(parseCommandStatus(obj("""{"ok":true,"operation":"nope"}""")))
    assertNull(parseCommandStatus(null))
    assertNull(parseCommandOperation(null))
  }

  // -- status mapping: phase + stop-or-retry -----------------------------------

  @Test fun verdict_pendingAndRunningRetry() {
    val pending = verdictFor(op(active = true, phase = "pending"), expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.PENDING, pending.phase)
    assertEquals(PollDecision.RETRY, pending.decision)
    assertFalse(pending.phase.isTerminal())

    val queued = verdictFor(op(active = null, phase = "queued"), expectedId = null, expectedStartedAt = null)
    assertEquals(CommandPhase.PENDING, queued.phase)
    assertEquals(PollDecision.RETRY, queued.decision)

    val running = verdictFor(op(active = true, phase = "running"), expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.RUNNING, running.phase)
    assertEquals(PollDecision.RETRY, running.decision)
    assertFalse(running.phase.isTerminal())
  }

  @Test fun verdict_completedIsTerminalStop() {
    val v = verdictFor(
      op(active = false, phase = "complete", executed = true, message = "done"),
      expectedId = "op-1", expectedStartedAt = 1L,
    )
    assertEquals(CommandPhase.COMPLETED, v.phase)
    assertEquals(PollDecision.STOP, v.decision)
    assertTrue(v.phase.isTerminal())

    // Phase-only shape (no active flag) maps the same way.
    val phaseOnly = verdictFor(op(active = null, phase = "completed"), expectedId = null, expectedStartedAt = null)
    assertEquals(CommandPhase.COMPLETED, phaseOnly.phase)
    assertEquals(PollDecision.STOP, phaseOnly.decision)
  }

  @Test fun verdict_failedIsTerminalStop() {
    val v = verdictFor(
      op(active = false, phase = "failed", executed = true, message = "boom"),
      expectedId = "op-1", expectedStartedAt = 1L,
    )
    assertEquals(CommandPhase.FAILED, v.phase)
    assertEquals(PollDecision.STOP, v.decision)
    assertTrue(v.phase.isTerminal())
  }

  @Test fun verdict_notExecutedDominatesAsFailed() {
    val v = verdictFor(
      op(active = false, phase = "failed", executed = false),
      expectedId = "op-1", expectedStartedAt = 1L,
    )
    assertEquals(CommandPhase.FAILED, v.phase)
    assertEquals(PollDecision.STOP, v.decision)
  }

  @Test fun verdict_unknownPhaseActiveRetriesInactiveStops() {
    val active = verdictFor(op(active = true, phase = "frobnicate"), expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.UNKNOWN, active.phase)
    assertEquals(PollDecision.RETRY, active.decision)

    val inactive = verdictFor(op(active = false, phase = "frobnicate"), expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.UNKNOWN, inactive.phase)
    assertEquals(PollDecision.STOP, inactive.decision)
    assertFalse(inactive.phase.isTerminal())

    val missingPhaseInactive = verdictFor(op(active = false, phase = null), expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.UNKNOWN, missingPhaseInactive.phase)
    assertEquals(PollDecision.STOP, missingPhaseInactive.decision)
  }

  @Test fun verdict_missingPhaseActiveIsRunning() {
    val v = verdictFor(op(active = true, phase = null), expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.RUNNING, v.phase)
    assertEquals(PollDecision.RETRY, v.decision)
  }

  @Test fun verdict_nullOperationIsUnknownStop() {
    val v = verdictFor(null, expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.UNKNOWN, v.phase)
    assertEquals(PollDecision.STOP, v.decision)
  }

  @Test fun verdict_identityMismatchIsUnknownStop() {
    // A different operation's terminal state must never be reported as ours.
    val byId = verdictFor(
      op(id = "other", active = false, phase = "complete", executed = true),
      expectedId = "op-1", expectedStartedAt = 1L,
    )
    assertEquals(CommandPhase.UNKNOWN, byId.phase)
    assertEquals(PollDecision.STOP, byId.decision)

    // Compact-style operations carry startedAt but no id.
    val byStartedAt = verdictFor(
      op(id = null, startedAt = 999L, active = false, phase = "complete"),
      expectedId = null, expectedStartedAt = 1000L,
    )
    assertEquals(CommandPhase.UNKNOWN, byStartedAt.phase)
    assertEquals(PollDecision.STOP, byStartedAt.decision)

    val matchingStartedAt = verdictFor(
      op(id = null, startedAt = 1000L, active = false, phase = "complete"),
      expectedId = null, expectedStartedAt = 1000L,
    )
    assertEquals(CommandPhase.COMPLETED, matchingStartedAt.phase)
    assertEquals(PollDecision.STOP, matchingStartedAt.decision)
  }

  @Test fun verdict_phaseNamesAreCaseAndSeparatorTolerant() {
    val v = verdictFor(op(active = true, phase = "In-Progress"), expectedId = "op-1", expectedStartedAt = 1L)
    assertEquals(CommandPhase.RUNNING, v.phase)
    assertEquals(PollDecision.RETRY, v.decision)
  }

  // -- bounded backoff policy ----------------------------------------------------

  @Test fun pollDelay_doublesToCapAndStaysBounded() {
    assertEquals(250L, commandPollDelayMs(0))
    assertEquals(500L, commandPollDelayMs(1))
    assertEquals(1000L, commandPollDelayMs(2))
    assertEquals(2000L, commandPollDelayMs(3))
    var prev = 0L
    for (attempt in 0..40) {
      val d = commandPollDelayMs(attempt)
      assertTrue("delay must be monotonic non-decreasing", d >= prev)
      assertTrue("delay must stay within cap", d in 1..COMMAND_POLL_MAX_DELAY_MS)
      prev = d
    }
    assertEquals(250L, commandPollDelayMs(-3))
    assertTrue(COMMAND_POLL_MAX_ATTEMPTS > 0)
    assertTrue(COMMAND_POLL_MAX_DURATION_MS > 0)
  }

  // -- outcome entry text --------------------------------------------------------

  @Test fun outcomeText_completedFailedUnknown() {
    assertEquals(
      "Command completed: /slow — slow command complete",
      commandOutcomeText("/slow", CommandPhase.COMPLETED, "slow command complete"),
    )
    assertEquals(
      "Command completed: /status",
      commandOutcomeText("/status", CommandPhase.COMPLETED, null),
    )
    assertEquals(
      "Command failed: /slow — boom",
      commandOutcomeText("/slow", CommandPhase.FAILED, "boom"),
    )
    assertEquals(
      "Command outcome unknown: /slow",
      commandOutcomeText("/slow", CommandPhase.UNKNOWN, null),
    )
  }

  @Test fun outcomeText_timedOutSaysNotConfirmedAndNotResent() {
    assertEquals(
      "Command accepted but outcome not confirmed: /slow (still running when polling stopped; the command was not re-sent)",
      commandOutcomeText("/slow", CommandPhase.RUNNING, null, timedOut = true),
    )
  }
}
