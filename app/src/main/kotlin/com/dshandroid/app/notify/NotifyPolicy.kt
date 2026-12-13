package com.dshandroid.app.notify

import com.dshandroid.app.data.RealtimeFrame
import com.dshandroid.app.data.cache.NotifyPrefs
import com.dshandroid.app.data.parseTimeToEpochMs
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure notification policy for the background receiver: which realtime
 * frames deserve a user-visible alert, what stable identity each alert
 * carries, and how the service backs off when the stream keeps failing.
 *
 * Deliberately free of Android imports so every rule here is unit-testable
 * on the JVM with plain frames and sets. The service ([RemoteNotifyService])
 * owns all Android effects (channels, posting, sockets); this object only
 * decides.
 *
 * Rules, distilled from the original Java receiver's behaviour:
 * - Approvals and questions are actionable and rare: they notify even while
 *   the app is foregrounded (the user may be looking at a different session),
 *   but only once per dedupe key while the service lives.
 * - Task completions (turn end / goal completed / error) notify only in the
 *   background, only for live (non-replay) events, and only for a session
 *   the service actually observed running. That last gate is what stops a
 *   poll-reset baseline replayed after a process restart from re-announcing
 *   finished turns: no observed start, no "done" alert.
 * - Resolved frames never notify; the service turns them into cancels.
 */
object NotifyPolicy {

  enum class Decision {
    NOTIFY,
    SUPPRESS_FOREGROUND,
    SUPPRESS_DUPLICATE,
    SUPPRESS_REPLAY,
    SUPPRESS_NO_PRIOR_RUN,
    IGNORE,
  }

  enum class Kind { APPROVAL, QUESTION, TASK_DONE, TASK_GOAL, TASK_ERROR }

  /** Foreground-service notification id. Reserved; never derived from a key. */
  const val FOREGROUND_NOTIFICATION_ID = 1001

  /** Collapsed "several sessions finished" notification id. Reserved. */
  const val SUMMARY_NOTIFICATION_ID = 1002

  /** Diagnostics test-notification id (ticket #9). Reserved; never derived from a key. */
  const val TEST_NOTIFICATION_ID = 1003

  /** How long the service holds a burst of frames before flushing alerts. */
  const val BATCH_WINDOW_MS: Long = 750L

  /** Upper bound on remembered dedupe keys; the oldest are forgotten first. */
  const val MAX_SEEN_KEYS = 512

  /** Reconnect backoff curve: 1.5s * 2^attempt, +/-20% jitter, capped. */
  const val BASE_BACKOFF_MS: Long = 1_500L
  const val MAX_BACKOFF_MS: Long = 60_000L

  /** Battery-saver stretches the same curve: x3, capped at 5 minutes. */
  const val POWER_SAVER_FACTOR = 3.0
  const val POWER_SAVER_MAX_BACKOFF_MS: Long = 300_000L

  private const val NOTIFICATION_ID_BASE = 10_000
  private const val NOTIFICATION_ID_MASK = 0x1FFFFF // ~2.1M ids, above the reserved block
  private const val MAX_ID_LENGTH = 1000

  /** Maps a wire frame/event type to its notification kind, or null if it never alerts. */
  fun kindOf(frameType: String): Kind? = when (frameType.trim()) {
    "approval/requested" -> Kind.APPROVAL
    "question/requested" -> Kind.QUESTION
    "turn/end" -> Kind.TASK_DONE
    "goal/completed" -> Kind.TASK_GOAL
    "agent/error", "host/agent-error" -> Kind.TASK_ERROR
    else -> null
  }

  fun isTaskCompletion(frameType: String): Boolean = when (kindOf(frameType)) {
    Kind.TASK_DONE, Kind.TASK_GOAL, Kind.TASK_ERROR -> true
    else -> false
  }

  /** Collapse severity for bursts: error beats goal beats plain turn end. */
  fun taskSeverity(frameType: String): Int = when (kindOf(frameType)) {
    Kind.TASK_ERROR -> 3
    Kind.TASK_GOAL -> 2
    Kind.TASK_DONE -> 1
    else -> 0
  }

  /**
   * Stable identity of one alertable (or resolvable) frame, or null when the
   * frame can never alert. Approval ids win over rpcIds; task keys carry the
   * durable event seq so an exact replay collides with itself and nothing else.
   */
  fun dedupeKeyOf(frame: RealtimeFrame): String? = when (frame) {
    is RealtimeFrame.ApprovalRequested -> prefixedKey("a:", frame.approvalId.ifBlank { frame.rpcId })
    is RealtimeFrame.QuestionRequested -> prefixedKey("q:", frame.rpcId)
    is RealtimeFrame.ApprovalResolved -> prefixedKey("a:", frame.approvalId)
    is RealtimeFrame.QuestionResolved -> prefixedKey("q:", frame.questionRpcId)
    is RealtimeFrame.SessionEvent ->
      if (isTaskCompletion(frame.event.type)) {
        taskDedupeKey(frame.sessionId, frame.event.type, frame.event.seq)
      } else {
        null
      }
    is RealtimeFrame.HostChanged -> {
      if (kindOf(frame.type) != Kind.TASK_ERROR) {
        null
      } else {
        val sessionId = (frame.payload["sessionId"] as? JsonPrimitive)
          ?.contentOrNull?.takeIf { it.isNotBlank() }
        val at = parseTimeToEpochMs(frame.payload["time"])
        sessionId?.let { taskDedupeKey(it, frame.type, at.takeIf { t -> t > 0L }) }
      }
    }
    else -> null
  }

  /** Task-completion identity. [seq] is the durable event seq when one exists. */
  fun taskDedupeKey(sessionId: String, frameType: String, seq: Long?): String =
    if (seq != null) "t:$sessionId:$seq:$frameType" else "t:$sessionId:$frameType"

  /**
   * The core rule, on plain values. [effectiveFrameType] lets the service map
   * a `turn/end` whose reason is an error onto `agent/error` before deciding.
   *
   * Order matters: duplicate and structural suppressions win over the
   * foreground rule, and approvals/questions are exempt from the foreground
   * and replay suppressions (a still-pending approval replayed after a
   * reconnect is exactly what the user must hear about).
   */
  fun shouldNotify(
    effectiveFrameType: String,
    appInForeground: Boolean,
    dedupeKey: String?,
    seen: Set<String>,
    isReplay: Boolean = false,
    priorRunObserved: Boolean = true,
    prefs: NotifyPrefs = NotifyPrefs(),
  ): Decision {
    val kind = kindOf(effectiveFrameType) ?: return Decision.IGNORE
    val key = dedupeKey?.takeIf { it.isNotBlank() && it.length <= MAX_ID_LENGTH + 64 }
      ?: return Decision.IGNORE
    if (key in seen) return Decision.SUPPRESS_DUPLICATE
    val task = kind == Kind.TASK_DONE || kind == Kind.TASK_GOAL || kind == Kind.TASK_ERROR
    // Presence preferences (Claude Remote Control-style toggles): a disabled
    // kind never alerts; suppressWhenForeground silences actionable alerts
    // while the user is already looking at the app.
    when (kind) {
      Kind.APPROVAL -> if (!prefs.approvals) return Decision.IGNORE
      Kind.QUESTION -> if (!prefs.questions) return Decision.IGNORE
      else -> if (task && !prefs.taskDone) return Decision.IGNORE
    }
    if (!task && prefs.suppressWhenForeground && appInForeground) return Decision.SUPPRESS_FOREGROUND
    if (task && !priorRunObserved) return Decision.SUPPRESS_NO_PRIOR_RUN
    if (task && isReplay) return Decision.SUPPRESS_REPLAY
    if (task && appInForeground) return Decision.SUPPRESS_FOREGROUND
    return Decision.NOTIFY
  }

  /** [shouldNotify] lifted onto a classified frame. */
  fun decide(
    frame: RealtimeFrame,
    appInForeground: Boolean,
    seen: Set<String>,
    priorRunObserved: Boolean = true,
    prefs: NotifyPrefs = NotifyPrefs(),
  ): Decision = when (frame) {
    is RealtimeFrame.ApprovalRequested ->
      shouldNotify("approval/requested", appInForeground, dedupeKeyOf(frame), seen, prefs = prefs)
    is RealtimeFrame.QuestionRequested ->
      shouldNotify("question/requested", appInForeground, dedupeKeyOf(frame), seen, prefs = prefs)
    is RealtimeFrame.SessionEvent ->
      shouldNotify(frame.event.type, appInForeground, dedupeKeyOf(frame), seen, frame.replay, priorRunObserved, prefs)
    is RealtimeFrame.HostChanged ->
      shouldNotify(frame.type, appInForeground, dedupeKeyOf(frame), seen, isReplay = false, priorRunObserved = priorRunObserved, prefs = prefs)
    else -> Decision.IGNORE
  }

  /**
   * Stable notification id for a dedupe key. [String.hashCode] is specified
   * by the Java contract, so ids survive process restarts without any
   * per-event digest work; a rare collision merely replaces the older alert
   * under the same id, which is acceptable for a face-up notification.
   */
  fun notificationId(dedupeKey: String): Int =
    NOTIFICATION_ID_BASE + (dedupeKey.hashCode() and NOTIFICATION_ID_MASK)

  /**
   * Reconnect delay for the [attempt]-th consecutive failure (0-based):
   * 1.5s * 2^attempt capped at [MAX_BACKOFF_MS] (or [POWER_SAVER_MAX_BACKOFF_MS]
   * with the power-saver factor applied), scaled by 0.8 + 0.2 * [random01]
   * for +/-20% jitter. [random01] is injected so tests are deterministic.
   */
  fun backoffDelayMs(attempt: Int, random01: Double, powerSaver: Boolean = false): Long {
    val cap = if (powerSaver) POWER_SAVER_MAX_BACKOFF_MS.toDouble() else MAX_BACKOFF_MS.toDouble()
    val factor = if (powerSaver) POWER_SAVER_FACTOR else 1.0
    val grown = BASE_BACKOFF_MS * factor * 2.0.pow(min(attempt.coerceAtLeast(0), 12))
    val base = min(grown, cap)
    val jittered = base * (0.8 + 0.2 * random01.coerceIn(0.0, 1.0))
    return jittered.toLong().coerceIn(1L, cap.toLong())
  }

  private fun prefixedKey(prefix: String, id: String?): String? =
    id?.takeIf { it.isNotBlank() && it.length <= MAX_ID_LENGTH }?.let { prefix + it }
}
