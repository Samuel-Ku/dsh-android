package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffContextModelsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private fun el(text: String): JsonElement = json.parseToJsonElement(text)

  private val now = 1_800_000_000_000L

  // -- handoff parse ---------------------------------------------------------

  @Test fun parseHandoffWrappedGatewayShape() {
    val pointer = parseHandoff(el("""
      {"ok":true,"handoff":{"sessionId":"sess-1","title":"Ship it","device":"Pixel 8","clientId":"abc-123","at":1799999000000}}
    """))
    assertEquals(HandoffPointer("sess-1", "Ship it", "Pixel 8", "abc-123", 1799999000000L), pointer)
  }

  @Test fun parseHandoffBarePointerShape() {
    val pointer = parseHandoff(el("""{"sessionId":"sess-2","title":"T","device":"Desktop","at":42}"""))
    assertEquals("sess-2", pointer?.sessionId)
    assertEquals("Desktop", pointer?.device)
    assertEquals("", pointer?.clientId)
    assertEquals(42L, pointer?.at)
  }

  @Test fun parseHandoffNullAndMalformedYieldNull() {
    assertNull(parseHandoff(el("""{"ok":true,"handoff":null}""")))
    assertNull(parseHandoff(el("""{}""")))
    assertNull(parseHandoff(el("""{"ok":true,"handoff":{"title":"no id"}}""")))
    assertNull(parseHandoff(el("""{"sessionId":"  "}""")))
    assertNull(parseHandoff(el("""["not-an-object"]""")))
    assertNull(parseHandoff(null))
  }

  @Test fun parseHandoffTruncatesLikeGateway() {
    val longTitle = "x".repeat(500)
    val pointer = parseHandoff(el("""{"sessionId":"s","title":"$longTitle","device":"d","clientId":"c"}"""))
    assertEquals(200, pointer?.title?.length)
  }

  // -- freshness -------------------------------------------------------------

  @Test fun handoffFreshnessBoundaryIsSevenDays() {
    fun at(ageMs: Long) = HandoffPointer("s", at = now - ageMs)
    assertTrue(isHandoffFresh(at(0), now))
    assertTrue(isHandoffFresh(at(HANDOFF_MAX_AGE_MS - 1), now))
    assertTrue(isHandoffFresh(at(HANDOFF_MAX_AGE_MS), now))
    assertFalse(isHandoffFresh(at(HANDOFF_MAX_AGE_MS + 1), now))
    assertFalse(isHandoffFresh(HandoffPointer("s", at = 0), now))
    assertFalse(isHandoffFresh(null, now))
    assertFalse(isHandoffFresh(HandoffPointer("", at = now), now))
  }

  @Test fun handoffFreshnessMirrorsGatewayFutureTimestamps() {
    // The gateway stamps `at` server-side and its own freshness check only
    // rejects `now - at > maxAge`, so a phone clock behind the gateway's
    // still shows the pointer.
    assertTrue(isHandoffFresh(HandoffPointer("s", at = now + 60_000), now))
  }

  // -- device compare / continue visibility -----------------------------------

  @Test fun sameDevicePointerIsIgnoredOtherDeviceShown() {
    val own = HandoffPointer("s", device = "Pixel 8", at = now - 1000)
    val other = HandoffPointer("s", device = "Desktop-PC", at = now - 1000)
    assertTrue(isHandoffFromThisDevice(own, "Pixel 8"))
    assertTrue(isHandoffFromThisDevice(own, "  pixel 8 "))
    assertFalse(isHandoffFromThisDevice(other, "Pixel 8"))
    assertTrue(shouldShowHandoffContinue(other, "Pixel 8", now))
    assertFalse(shouldShowHandoffContinue(own, "Pixel 8", now))
  }

  @Test fun clientIdDecidesIdentityWhenPresentOnBothSides() {
    // Same device model label, different installs: must NOT suppress the card.
    val sameModelOtherInstall = HandoffPointer("s", device = "Pixel 8", clientId = "other-install", at = now - 1000)
    assertFalse(isHandoffFromThisDevice(sameModelOtherInstall, "Pixel 8", "my-install"))
    assertTrue(shouldShowHandoffContinue(sameModelOtherInstall, "Pixel 8", "my-install", now))
    // Own install under a different label (renamed/multi-profile): suppressed.
    val ownInstall = HandoffPointer("s", device = "Something Else", clientId = "my-install", at = now - 1000)
    assertTrue(isHandoffFromThisDevice(ownInstall, "Pixel 8", "my-install"))
    assertFalse(shouldShowHandoffContinue(ownInstall, "Pixel 8", "my-install", now))
    // ClientId comparison is case-insensitive (UUID spellings vary by writer).
    val ownUpper = ownInstall.copy(clientId = "MY-INSTALL")
    assertTrue(isHandoffFromThisDevice(ownUpper, "Pixel 8", "my-install"))
  }

  @Test fun deviceLabelIsFallbackWhenClientIdAbsentOnEitherSide() {
    // Pointer carries no clientId: label decides, as before.
    val noClientId = HandoffPointer("s", device = "Pixel 8", at = now - 1000)
    assertTrue(isHandoffFromThisDevice(noClientId, "Pixel 8", "my-install"))
    assertFalse(shouldShowHandoffContinue(noClientId, "Pixel 8", "my-install", now))
    // Own clientId unknown: label decides.
    val foreign = HandoffPointer("s", device = "Desktop", clientId = "other-install", at = now - 1000)
    assertTrue(shouldShowHandoffContinue(foreign, "Pixel 8", "", now))
    assertFalse(isHandoffFromThisDevice(foreign, "Pixel 8", ""))
    // No identity at all on our side: cannot proven foreign -> hidden.
    val ownLabel = HandoffPointer("s", device = "Pixel 8", clientId = "other-install", at = now - 1000)
    assertFalse(shouldShowHandoffContinue(ownLabel, " ", " ", now))
    // ClientId alone (no device label available) still decides.
    assertTrue(shouldShowHandoffContinue(foreign, " ", "my-install", now))
    assertFalse(shouldShowHandoffContinue(ownLabel, " ", "other-install", now))
  }

  @Test fun continueCardHiddenWhenStaleNullOrDeviceUnknown() {
    val stale = HandoffPointer("s", device = "Desktop", at = now - HANDOFF_MAX_AGE_MS - 1)
    assertFalse(shouldShowHandoffContinue(stale, "Pixel 8", now))
    assertFalse(shouldShowHandoffContinue(null, "Pixel 8", now))
    val foreign = HandoffPointer("s", device = "Desktop", at = now - 1000)
    assertFalse(shouldShowHandoffContinue(foreign, "  ", now))
    assertFalse(shouldShowHandoffContinue(foreign.copy(at = 0), "Pixel 8", now))
  }

  @Test fun deviceLabelFallsBackAndTrims() {
    assertEquals("Android device", handoffDeviceLabel(null))
    assertEquals("Android device", handoffDeviceLabel("   "))
    assertEquals("Pixel 8", handoffDeviceLabel("  Pixel 8  "))
    assertEquals(80, handoffDeviceLabel("x".repeat(200)).length)
  }

  // -- context detail parse ----------------------------------------------------

  @Test fun parseContextDetailWrappedGatewayShape() {
    val detail = parseContextDetail(el("""
      {"ok":true,"value":{"rev":12,
        "head":{"model":"m1","provider":"p1","contextWindow":200000,"current":{"total":5000,"system":100}},
        "events":[
          {"kind":"compaction","time":1700000001000,"name":"compacted","tokens":1200},
          {"kind":"model","time":1700000002000,"sub":"switched to m1"}
        ]}}
    """))
    assertEquals(12L, detail?.rev)
    assertEquals("m1", detail?.head?.model)
    assertEquals("p1", detail?.head?.provider)
    assertEquals(200000L, detail?.head?.contextWindow)
    assertEquals(5000L, detail?.head?.totalTokens)
    assertEquals(listOf("compaction", "model"), detail?.events?.map { it.kind })
    assertEquals(1200L, detail?.events?.first()?.tokens)
    assertEquals("switched to m1", detail?.events?.get(1)?.name)
  }

  @Test fun parseContextDetailBareValueAndDefensiveFiltering() {
    val detail = parseContextDetail(el("""
      {"rev":3,"head":{},"events":[
        {"kind":"prune","time":0,"tokens":-5},
        {"kind":"unknown-kind","time":5},
        {"time":5},
        "junk",
        {"kind":"inject","name":"  seeded  ","tokens":7}
      ]}
    """))
    assertEquals(3L, detail?.rev)
    assertEquals(listOf("prune", "inject"), detail?.events?.map { it.kind })
    assertNull(detail?.events?.first()?.timeMs)
    assertNull(detail?.events?.first()?.tokens)
    assertEquals("seeded", detail?.events?.get(1)?.name)
    assertEquals(7L, detail?.events?.get(1)?.tokens)
  }

  @Test fun parseContextDetailRequiresRevAndEventsArray() {
    assertNull(parseContextDetail(el("""{"head":{},"events":[]}""")))
    assertNull(parseContextDetail(el("""{"rev":1}""")))
    assertNull(parseContextDetail(el("""{"rev":"x","events":[]}""")))
    assertNull(parseContextDetail(el("""{"ok":true,"value":null}""")))
    assertNull(parseContextDetail(null))
    // Empty events is a valid detail (session with no changes yet).
    assertEquals(0, parseContextDetail(el("""{"rev":1,"events":[]}"""))?.events?.size)
  }

  @Test fun parseContextDetailCapsEventsAtLatest500() {
    val rows = (0 until 501).joinToString(",") { """{"kind":"prune","time":$it}""" }
    val detail = parseContextDetail(el("""{"rev":1,"events":[$rows]}"""))
    assertEquals(500, detail?.events?.size)
    assertEquals(1L, detail?.events?.first()?.timeMs)
    assertEquals(500L, detail?.events?.last()?.timeMs)
  }

  // -- rev compatibility --------------------------------------------------------

  @Test fun projectionDetailRevExtraction() {
    val values = el("""{"contextTimeline":{"detailRev":42,"current":{"total":1}}}""") as kotlinx.serialization.json.JsonObject
    assertEquals(42L, values.contextTimelineDetailRev())
    assertNull((el("""{"contextTimeline":{"current":{}}}""") as kotlinx.serialization.json.JsonObject).contextTimelineDetailRev())
    assertNull((el("""{}""") as kotlinx.serialization.json.JsonObject).contextTimelineDetailRev())
    assertNull((null as kotlinx.serialization.json.JsonObject?).contextTimelineDetailRev())
  }

  @Test fun revCompatibilityDecisionRefetchesOnceThenStale() {
    assertEquals(ContextDetailAction.ACCEPT, contextDetailAction(12, 12, alreadyRefetched = false))
    assertEquals(ContextDetailAction.REFETCH_ONCE, contextDetailAction(13, 12, alreadyRefetched = false))
    assertEquals(ContextDetailAction.ACCEPT_STALE, contextDetailAction(13, 12, alreadyRefetched = true))
    // Unknown projection revision cannot verify the detail: show it WITH the
    // stale warning instead of silently accepting it. Same for a missing
    // detail revision. The mismatch path above stays unchanged.
    assertEquals(ContextDetailAction.ACCEPT_STALE, contextDetailAction(null, 12, alreadyRefetched = false))
    assertEquals(ContextDetailAction.ACCEPT_STALE, contextDetailAction(12, null, alreadyRefetched = false))
    assertEquals(ContextDetailAction.ACCEPT_STALE, contextDetailAction(null, null, alreadyRefetched = true))
    assertEquals(ContextDetailAction.ACCEPT_STALE, contextDetailAction(null, 12, alreadyRefetched = true))
  }
}
