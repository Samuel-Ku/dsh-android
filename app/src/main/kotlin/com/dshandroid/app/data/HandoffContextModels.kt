package com.dshandroid.app.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Wire models + pure decisions for spec #20 ticket #18 (docs/SPEC-UPSTREAM-GAPS.md):
 *
 * - Handoff pointer (gateway.js `serveHandoff`): GET /handoff ->
 *   {ok:true, handoff:{sessionId,title,device,clientId,at} | null}; PUT /handoff
 *   {sessionId,title,device,clientId} when *leaving* a session; the gateway
 *   stamps `at` server-side and enforces a 7-day max age on GET. Only a
 *   pointer is stored, never message content. Client-side freshness mirrors
 *   the gateway check (`now - at > maxAge` is stale) so server-stamped
 *   pointers survive a phone clock that lags the gateway's.
 * - Context detail (web insights.js `loadContext`): POST /api/dsh-context/detail
 *   {sessionId} -> {ok:true, value:{rev, head, events}}; events are
 *   {kind,time,name|sub,tokens} with kind in compaction|prune|inject|model|mode.
 *   The projection's `contextTimeline.detailRev` is the revision the detail
 *   was fetched against: mismatch -> refetch exactly once -> a still-mismatched
 *   detail is shown with a stale warning, never silently trusted.
 *
 * All parsing is defensive (unknown keys ignored, malformed rows skipped,
 * caps applied, gateway truncations mirrored) and never throws.
 */

// ---------------------------------------------------------------------------
// Handoff
// ---------------------------------------------------------------------------

/** Gateway max age for a handoff pointer (7 days, enforced gateway-side too). */
const val HANDOFF_MAX_AGE_MS: Long = 7L * 24 * 60 * 60 * 1000

data class HandoffPointer(
  val sessionId: String,
  val title: String = "",
  val device: String = "",
  val clientId: String = "",
  val at: Long = 0L,
)

/**
 * Parses a GET /handoff body ({ok, handoff}) or a bare pointer object.
 * Null when there is no usable pointer (absent, null, or no sessionId).
 */
fun parseHandoff(el: JsonElement?): HandoffPointer? {
  val root = el as? JsonObject ?: return null
  val obj = if (root.containsKey("handoff")) root["handoff"] as? JsonObject ?: return null else root
  val sessionId = obj.str("sessionId")?.trim()?.take(128).orEmpty()
  if (sessionId.isEmpty()) return null
  return HandoffPointer(
    sessionId = sessionId,
    title = obj.str("title")?.trim()?.take(200).orEmpty(),
    device = obj.str("device")?.trim()?.take(80).orEmpty(),
    clientId = obj.str("clientId")?.trim()?.take(96).orEmpty(),
    at = obj.lng("at")?.takeIf { it > 0 } ?: 0L,
  )
}

/** Fresh when stamped and no older than [maxAgeMs] (gateway-mirrored, see file doc). */
fun isHandoffFresh(pointer: HandoffPointer?, nowMs: Long, maxAgeMs: Long = HANDOFF_MAX_AGE_MS): Boolean {
  if (pointer == null || pointer.sessionId.isBlank() || pointer.at <= 0) return false
  return nowMs - pointer.at <= maxAgeMs
}

/**
 * True when the pointer was written by this install. Identity prefers the
 * stable per-install clientId: when both the pointer and our own clientId
 * are present, only the clientId decides (two same-model devices must not
 * suppress each other's card). The device label is compared only when the
 * clientId is absent on either side.
 */
fun isHandoffFromThisDevice(pointer: HandoffPointer?, thisDevice: String, thisClientId: String): Boolean {
  if (pointer == null) return false
  val pointerClientId = pointer.clientId.trim()
  val ownClientId = thisClientId.trim()
  if (pointerClientId.isNotEmpty() && ownClientId.isNotEmpty()) {
    return pointerClientId.equals(ownClientId, ignoreCase = true)
  }
  val device = thisDevice.trim()
  if (device.isEmpty()) return false
  return pointer.device.trim().equals(device, ignoreCase = true)
}

/** Label-only identity check (no own clientId known); see the clientId overload. */
fun isHandoffFromThisDevice(pointer: HandoffPointer?, thisDevice: String): Boolean =
  isHandoffFromThisDevice(pointer, thisDevice, "")

/**
 * Continue card shows only for a fresh pointer proven to come from another
 * device/install. With no usable identity on our side (neither clientId nor
 * device label) the pointer cannot be proven foreign, so it stays hidden.
 */
fun shouldShowHandoffContinue(
  pointer: HandoffPointer?,
  thisDevice: String,
  thisClientId: String,
  nowMs: Long,
  maxAgeMs: Long = HANDOFF_MAX_AGE_MS,
): Boolean {
  if (thisDevice.isBlank() && thisClientId.isBlank()) return false
  return isHandoffFresh(pointer, nowMs, maxAgeMs) && !isHandoffFromThisDevice(pointer, thisDevice, thisClientId)
}

/** Label-only variant kept for callers without an own clientId. */
fun shouldShowHandoffContinue(
  pointer: HandoffPointer?,
  thisDevice: String,
  nowMs: Long,
  maxAgeMs: Long = HANDOFF_MAX_AGE_MS,
): Boolean = shouldShowHandoffContinue(pointer, thisDevice, "", nowMs, maxAgeMs)

/** Stable device label for handoff writes (Build.MODEL); never blank. */
fun handoffDeviceLabel(model: String?): String {
  val clean = model?.trim()?.replace(Regex("\\s+"), " ")?.take(80).orEmpty()
  return clean.ifBlank { "Android device" }
}

// ---------------------------------------------------------------------------
// Context detail
// ---------------------------------------------------------------------------

/** Event kinds the reference UI renders; anything else is skipped defensively. */
val CONTEXT_EVENT_KINDS: Set<String> = setOf("compaction", "prune", "inject", "model", "mode")

data class ContextEventRow(
  val kind: String,
  val timeMs: Long? = null,
  val name: String = "",
  val tokens: Long? = null,
)

data class ContextHeadSummary(
  val model: String? = null,
  val provider: String? = null,
  val contextWindow: Long? = null,
  val totalTokens: Long? = null,
)

data class ContextDetail(
  val rev: Long,
  val head: ContextHeadSummary? = null,
  val events: List<ContextEventRow> = emptyList(),
)

/**
 * Parses a /api/dsh-context/detail body ({ok, value:{rev,head,events}}) or the
 * bare value object. Null when rev or the events array is unusable; an empty
 * events array is a valid detail. Latest [CONTEXT_DETAIL_EVENT_CAP] events kept.
 */
fun parseContextDetail(el: JsonElement?): ContextDetail? {
  val root = el as? JsonObject ?: return null
  val obj = root.obj("value") ?: root
  val rev = obj.lng("rev")?.takeIf { it >= 0 } ?: return null
  val eventEls = obj.arr("events") ?: return null
  val head = obj.obj("head")?.let { h ->
    ContextHeadSummary(
      model = h.str("model")?.trim()?.takeIf { it.isNotEmpty() }?.take(120),
      provider = h.str("provider")?.trim()?.takeIf { it.isNotEmpty() }?.take(120),
      contextWindow = h.lng("contextWindow")?.takeIf { it > 0 },
      totalTokens = h.obj("current")?.lng("total")?.takeIf { it >= 0 },
    )
  }
  val events = eventEls.mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    val kind = o.str("kind")?.trim()?.lowercase() ?: return@mapNotNull null
    if (kind !in CONTEXT_EVENT_KINDS) return@mapNotNull null
    ContextEventRow(
      kind = kind,
      timeMs = o.lng("time")?.takeIf { it > 0 },
      name = (o.str("name") ?: o.str("sub"))?.trim()?.take(240).orEmpty(),
      tokens = o.lng("tokens")?.takeIf { it >= 0 },
    )
  }.takeLast(CONTEXT_DETAIL_EVENT_CAP)
  return ContextDetail(rev = rev, head = head, events = events)
}

const val CONTEXT_DETAIL_EVENT_CAP: Int = 500

/** `contextTimeline.detailRev` from a projections values object; null when absent. */
fun JsonObject?.contextTimelineDetailRev(): Long? = runCatching {
  this?.obj("contextTimeline")?.lng("detailRev")
}.getOrNull()

enum class ContextDetailAction { ACCEPT, REFETCH_ONCE, ACCEPT_STALE }

/**
 * Revision-compatibility decision: equal revisions accept; a proven mismatch
 * refetches exactly once, and a still-mismatched detail accepts as stale (the
 * caller shows the stale warning UI). An unknown revision on either side
 * cannot prove the detail is current, so it also accepts as stale — shown
 * with the warning rather than silently trusted (no refetch: a refetch
 * cannot manufacture a projection revision the host did not report).
 */
fun contextDetailAction(
  projectionRev: Long?,
  detailRev: Long?,
  alreadyRefetched: Boolean,
): ContextDetailAction = when {
  projectionRev == null || detailRev == null -> ContextDetailAction.ACCEPT_STALE
  projectionRev == detailRev -> ContextDetailAction.ACCEPT
  alreadyRefetched -> ContextDetailAction.ACCEPT_STALE
  else -> ContextDetailAction.REFETCH_ONCE
}
