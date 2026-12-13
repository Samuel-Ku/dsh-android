package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** One phase flip in a peak schedule (wire: phase.transitions[]). */
data class PeakTransition(val at: Long, val intoPeak: Boolean)

/** One notify-worthy transition (wire: events[]; notifyAt is when to fire). */
data class PeakEvent(val at: Long, val intoPeak: Boolean, val notifyAt: Long)

/**
 * Validated peak/off-peak schedule from the host cost-meter.
 * [intoPeakNow] is the phase at [generatedAt]; [transitions] replay forward from there.
 */
data class PeakSchedule(
  val enabled: Boolean,
  val generatedAt: Long,
  val validUntil: Long,
  val intoPeakNow: Boolean,
  val transitions: List<PeakTransition>,
  val events: List<PeakEvent>,
)

private const val DAY_MS: Long = 24L * 60 * 60 * 1000
private const val MINUTE_MS: Long = 60_000L
private const val HALF_HOUR_MS: Long = 30 * MINUTE_MS

/**
 * Strictly validates a peak-reminders body (own implementation of the wire
 * contract; behavior parity with the host validator, not a transliteration).
 *
 * Valid iff: ok==true, schema==1, source=="dsh-cost-meter", available==true;
 * generatedAt ∈ [now−24h, now+5min]; validUntil ∈ (now, generatedAt+8days];
 * events ≤ 64, each {at ∈ (0, validUntil], intoPeak present,
 * notifyAt ∈ (at−30min, at]}; phase.transitions ≤ 512 and strictly
 * increasing in at, each at ∈ (0, validUntil] with intoPeak present.
 * enabled=false (available but switched off) yields an empty schedule.
 * Any violation → null. Never throws.
 */
fun parsePeakSchedule(el: JsonElement?, now: Long): PeakSchedule? = runCatching {
  val o = el as? JsonObject ?: return null
  if (o.bool("ok") != true) return null
  if (o.lng("schema") != 1L) return null
  if (o.str("source") != "dsh-cost-meter") return null
  if (o.bool("available") != true) return null
  val generatedAt = o.lng("generatedAt") ?: return null
  if (generatedAt < now - DAY_MS || generatedAt > now + 5 * MINUTE_MS) return null
  val validUntil = o.lng("validUntil") ?: return null
  if (validUntil <= now || validUntil > generatedAt + 8 * DAY_MS) return null

  val enabled = o.bool("enabled") ?: false
  if (!enabled) {
    return PeakSchedule(
      enabled = false,
      generatedAt = generatedAt,
      validUntil = validUntil,
      intoPeakNow = false,
      transitions = emptyList(),
      events = emptyList(),
    )
  }

  val eventsArr = o["events"] as? JsonArray ?: JsonArray(emptyList())
  if (eventsArr.size > 64) return null
  val events = mutableListOf<PeakEvent>()
  for (item in eventsArr) {
    val e = item as? JsonObject ?: return null
    val at = e.lng("at") ?: return null
    val intoPeak = e.bool("intoPeak") ?: return null
    val notifyAt = e.lng("notifyAt") ?: return null
    if (at <= 0L || at > validUntil) return null
    if (notifyAt <= at - HALF_HOUR_MS || notifyAt > at) return null
    events += PeakEvent(at = at, intoPeak = intoPeak, notifyAt = notifyAt)
  }

  val phase = o.obj("phase")
  val transArr = phase?.get("transitions") as? JsonArray ?: JsonArray(emptyList())
  if (transArr.size > 512) return null
  val transitions = mutableListOf<PeakTransition>()
  var prevAt = Long.MIN_VALUE
  for (item in transArr) {
    val t = item as? JsonObject ?: return null
    val at = t.lng("at") ?: return null
    val intoPeak = t.bool("intoPeak") ?: return null
    if (at <= 0L || at > validUntil) return null
    if (at <= prevAt) return null
    prevAt = at
    transitions += PeakTransition(at = at, intoPeak = intoPeak)
  }

  PeakSchedule(
    enabled = true,
    generatedAt = generatedAt,
    validUntil = validUntil,
    intoPeakNow = phase?.bool("intoPeak") ?: false,
    transitions = transitions,
    events = events,
  )
}.getOrNull()

/**
 * Pure peak-phase policy over a validated [PeakSchedule].
 * Phase encoding: -1 unknown, 0 off-peak, 1 peak.
 */
object PeakPolicy {
  /**
   * Phase at [now]: replays [PeakSchedule.transitions] from intoPeakNow.
   * Unknown (-1) when generatedAt ≤ 0, now < generatedAt, now > validUntil,
   * or transitions are non-monotonic / out of (0, validUntil].
   */
  fun phaseAt(now: Long, s: PeakSchedule): Int {
    if (s.generatedAt <= 0L || now < s.generatedAt || now > s.validUntil) return -1
    var prevAt = Long.MIN_VALUE
    for (t in s.transitions) {
      if (t.at <= 0L || t.at > s.validUntil || t.at <= prevAt) return -1
      prevAt = t.at
    }
    var peak = s.intoPeakNow
    for (t in s.transitions) {
      if (t.at <= now) peak = t.intoPeak else break
    }
    return if (peak) 1 else 0
  }

  /**
   * True when [e] should fire at [now]: inside [notifyAt, at+30min], the
   * event itself well-formed (notifyAt ≤ at ≤ notifyAt+30min), not already
   * fired (at > lastFiredAt), and the schedule still valid (now ≤ validUntil).
   */
  fun isDue(now: Long, e: PeakEvent, validUntil: Long, lastFiredAt: Long): Boolean =
    now >= e.notifyAt &&
      now <= e.at + HALF_HOUR_MS &&
      e.notifyAt <= e.at &&
      e.at <= e.notifyAt + HALF_HOUR_MS &&
      e.at > lastFiredAt &&
      now <= validUntil

  /**
   * Next upcoming event: earliest `at` among events that are not already
   * long past — specifically notifyAt > now−30min AND at > now−30min (an
   * event stays "next" until 30 minutes after both timestamps, matching the
   * isDue firing window). Ties break by notifyAt. Null when none remain.
   */
  fun nextEvent(s: PeakSchedule, now: Long): PeakEvent? {
    val horizon = now - HALF_HOUR_MS
    return s.events
      .filter { it.notifyAt > horizon && it.at > horizon }
      .minWithOrNull(compareBy<PeakEvent>({ it.at }, { it.notifyAt }))
  }
}
