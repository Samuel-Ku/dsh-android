package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #17 parser tests built from shapes recorded live against gateway
 * 8788 on 2026-12-14 (see docs/SPEC-UPSTREAM-GAPS.md) plus the field usage
 * in the reference web client (public/plugin-center.js ~313, ~360-410):
 * market items carry localized title/description objects, categories carry
 * {id, title}, details return {item:{...}}, and README returns
 * {available, content, version, truncated}.
 */
class MarketCatalogModelsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private fun el(text: String): JsonElement = json.parseToJsonElement(text)

  // -- market sort enum (UI-state layer; wire stays String) -----------------------

  @Test fun marketSortWireValuesAndParsing() {
    assertEquals("index", MarketSort.INDEX.wire)
    assertEquals("relevance", MarketSort.RELEVANCE.wire)
    assertEquals("published", MarketSort.PUBLISHED.wire)
    assertEquals(MarketSort.INDEX, MarketSort.fromWire("index"))
    assertEquals(MarketSort.RELEVANCE, MarketSort.fromWire(" Relevance "))
    assertEquals(MarketSort.PUBLISHED, MarketSort.fromWire("PUBLISHED"))
    assertNull(MarketSort.fromWire(""))
    assertNull(MarketSort.fromWire(null))
    assertNull(MarketSort.fromWire("bogus"))
  }

  // -- market indexes ---------------------------------------------------------

  @Test fun marketIndexesLiveEmptyShape() {
    val parsed = parseMarketIndexes(el("""{"ok":true,"source":"official","indexes":[],"available":true}"""))
    assertTrue(parsed.available)
    assertEquals("official", parsed.source)
    assertNull(parsed.code)
    assertTrue(parsed.indexes.isEmpty())
  }

  @Test fun marketIndexesLocalizedTitlesAndErrorCodes() {
    val parsed = parseMarketIndexes(el("""
      {"ok":true,"source":"official","available":true,"indexes":[
        {"url":"https://example.com/index.json","title":{"zh-CN":"官方索引","en":"Official"}},
        {"url":"https://mirror.example.com/i.json","title":{"en":"Mirror"},"code":"unavailable"},
        {"url":"https://plain.example.com/i.json","title":"Plain"},
        "junk",
        {"url":""}
      ]}
    """))
    assertEquals(3, parsed.indexes.size)
    assertEquals("https://example.com/index.json", parsed.indexes[0].url)
    assertEquals("官方索引", parsed.indexes[0].title)
    assertNull(parsed.indexes[0].code)
    assertEquals("Mirror", parsed.indexes[1].title)
    assertEquals("unavailable", parsed.indexes[1].code)
    assertEquals("Plain", parsed.indexes[2].title)
  }

  @Test fun marketIndexesMalformedYieldsUnavailable() {
    val parsed = parseMarketIndexes(null)
    assertFalse(parsed.available)
    assertTrue(parsed.indexes.isEmpty())
    assertFalse(parseMarketIndexes(el("""{"ok":true,"indexes":[{"url":"https://x.example/i.json"}]}""")).available)
  }

  // -- market list ------------------------------------------------------------

  @Test fun marketPageLiveNoIndexesShape() {
    val page = parseMarketPage(el("""
      {"ok":true,"available":false,"source":"official","items":[],"total":0,"nextOffset":null,"code":"no-indexes"}
    """))
    assertFalse(page.available)
    assertEquals("no-indexes", page.code)
    assertEquals("official", page.source)
    assertEquals(0, page.total)
    assertNull(page.nextOffset)
    assertTrue(page.items.isEmpty())
  }

  @Test fun marketPageItemsCategoriesAndPaging() {
    val page = parseMarketPage(el("""
      {"ok":true,"available":true,"source":"official","fetchedAt":1720000000000,
       "nextOffset":20,"total":42,
       "index":{"title":{"en":"Official index"}},
       "categories":[
         {"id":"ai","title":{"en":"AI"}},
         {"id":"tools","title":"Tools"},
         {"title":"no-id"}
       ],
       "items":[
         {"name":"@scope/demo","version":"1.2.3",
          "title":{"zh":"演示","en":"Demo"},"description":{"en":"Does things"},
          "installSupported":false,
          "installation":{"status":"update-available"},
          "compatibility":{"compatible":false}},
         {"name":"plain","version":"0.1.0","description":"Plain desc",
          "installation":{"status":"not-installed"},
          "compatibility":{"compatible":true}},
         {"version":"9","title":"no name"}
       ]}
    """))
    assertTrue(page.available)
    assertEquals("Official index", page.indexTitle)
    assertEquals(1720000000000L, page.fetchedAt)
    assertEquals(42, page.total)
    assertEquals(20, page.nextOffset)
    assertEquals(listOf("ai", "tools"), page.categories.map { it.id })
    assertEquals("AI", page.categories[0].title)
    assertEquals("Tools", page.categories[1].title)
    assertEquals(2, page.items.size)

    val first = page.items[0]
    assertEquals("@scope/demo", first.name)
    assertEquals("1.2.3", first.version)
    assertEquals("演示", first.title)
    assertEquals("Does things", first.description)
    assertEquals("update-available", first.installationStatus)
    assertEquals(false, first.compatible)
    assertEquals(false, first.installSupported)

    val second = page.items[1]
    assertEquals("plain", second.name)
    assertEquals("Plain desc", second.description)
    assertEquals("not-installed", second.installationStatus)
    assertEquals(true, second.compatible)
    assertNull(second.installSupported)
  }

  // -- plugin details ---------------------------------------------------------

  @Test fun pluginDetailsLiveShape() {
    val details = parsePluginDetails(el("""
      {"ok":true,"item":{
        "name":"@deepseek-ai/dsh-session","version":"0.0.1-rc.1",
        "description":"Event-sourced session store for the DeepSeek Harness",
        "bundle":false,"license":"BSD-3-Clause",
        "homepage":"https://github.com/deepseek-ai/deepseek-harness#readme",
        "engines":{},
        "peers":{"@deepseek-ai/cordis":"^4.0.1-rc.1","@deepseek-ai/dsh-llm":"^0.0.1-rc.1"},
        "protected":true,"source":"https://registry.npmjs.org"}}
    """))
    assertEquals("@deepseek-ai/dsh-session", details?.name)
    assertEquals("0.0.1-rc.1", details?.version)
    assertEquals("Event-sourced session store for the DeepSeek Harness", details?.description)
    assertEquals(false, details?.bundle)
    assertEquals("BSD-3-Clause", details?.license)
    assertEquals("https://github.com/deepseek-ai/deepseek-harness#readme", details?.homepage)
    assertEquals(true, details?.isProtected)
    assertEquals("https://registry.npmjs.org", details?.source)
    assertTrue(details?.engines.isNullOrEmpty())
    assertEquals("^4.0.1-rc.1", details?.peers?.get("@deepseek-ai/cordis"))
    assertEquals("^0.0.1-rc.1", details?.peers?.get("@deepseek-ai/dsh-llm"))
  }

  @Test fun pluginDetailsMissingItemIsNull() {
    assertNull(parsePluginDetails(el("""{"ok":true}""")))
    assertNull(parsePluginDetails(null))
    assertNull(parsePluginDetails(el("""{"item":{"version":"1.0.0"}}""")))
  }

  // -- plugin README ------------------------------------------------------------

  @Test fun pluginReadmeAvailableShape() {
    val readme = parsePluginReadme(el("""
      {"ok":true,"available":true,"source":"npm","content":"# dsh-remote-plugin\n\nbody",
       "truncated":false,"version":"0.9.3","versionBasis":"dist-tag:latest"}
    """))
    assertTrue(readme.available)
    assertEquals("# dsh-remote-plugin\n\nbody", readme.content)
    assertEquals("0.9.3", readme.version)
    assertEquals("dist-tag:latest", readme.versionBasis)
    assertEquals("npm", readme.source)
    assertFalse(readme.truncated)
  }

  @Test fun pluginReadmeUnavailableVariants() {
    val noReadme = parsePluginReadme(el("""{"ok":true,"available":false,"code":"no-readme"}"""))
    assertFalse(noReadme.available)
    assertNull(noReadme.content)
    assertEquals("no-readme", noReadme.code)

    val unavailable = parsePluginReadme(el("""{"ok":false,"code":"readme-unavailable"}"""))
    assertFalse(unavailable.available)
    assertNull(unavailable.content)
    assertEquals("readme-unavailable", unavailable.code)
  }

  @Test fun pluginReadmeContentIsCappedAndMarkedTruncated() {
    val big = "x".repeat(300_000)
    val readme = parsePluginReadme(el("""{"ok":true,"available":true,"content":"$big","truncated":false}"""))
    assertTrue(readme.available)
    assertEquals(262_144, readme.content?.length)
    assertTrue(readme.truncated)
  }

  // -- host.describe --------------------------------------------------------------

  @Test fun hostDescribeLiveShape() {
    val host = parseHostDescribe(el("""
      {"version":null,"cwd":"/home/stealth","attachedSessions":6,
       "home":"/home/stealth","canOpenPath":false,"metadataOnly":true}
    """))
    assertNull(host?.version)
    assertEquals("/home/stealth", host?.cwd)
    assertEquals(6, host?.attachedSessions)
    assertEquals("/home/stealth", host?.home)
    assertEquals(false, host?.canOpenPath)
    assertEquals(true, host?.metadataOnly)
  }

  @Test fun hostDescribeVersionStringVariant() {
    val host = parseHostDescribe(el("""{"version":"0.2.1","cwd":"/work","attachedSessions":0}"""))
    assertEquals("0.2.1", host?.version)
    assertEquals(0, host?.attachedSessions)
    assertNull(parseHostDescribe(null))
    assertNull(parseHostDescribe(el("""[1,2]""")))
  }

  // -- gateway /diagnostics ---------------------------------------------------------

  @Test fun gatewayDiagnosticsLiveShapeAndRecentKinds() {
    val diag = parseGatewayDiagnostics(el("""
      {"schema":1,"capturedAt":"2026-12-14T10:32:20.767Z",
       "gateway":{"version":"0.9.0","protocol":1,"platform":"linux","node":"26.13.1"},
       "upstream":{"apiFlavor":"modern","checkedAt":"2026-12-14T10:25:15.907Z",
                   "changedAt":"2026-12-13T07:19:30.916Z","collectorFlavor":"modern"},
       "events":{
         "mux":{"connected":true,"reconnects":630,"lastError":"","lastCloseCode":0},
         "host":{"connected":true,"reconnects":634,"lastError":"","lastCloseCode":0}},
       "recent":[
         {"at":"2026-12-14T09:31:53.182Z","kind":"protocol-probe-failed","detail":"The operation was aborted due to timeout"},
         {"at":"2026-12-14T09:35:04.480Z","kind":"protocol-probe-failed","detail":"The operation was aborted due to timeout"},
         {"at":"2026-12-14T10:23:12.541Z","kind":"modern-legacy-fallback","method":"commands.list","detail":"session id required"}
       ]}
    """))
    assertEquals(1, diag?.schema)
    assertEquals("2026-12-14T10:32:20.767Z", diag?.capturedAt)
    assertEquals("0.9.0", diag?.gatewayVersion)
    assertEquals(1, diag?.gatewayProtocol)
    assertEquals("linux", diag?.gatewayPlatform)
    assertEquals("26.13.1", diag?.gatewayNode)
    assertEquals("modern", diag?.upstreamFlavor)
    assertEquals(true, diag?.muxConnected)
    assertEquals(630, diag?.muxReconnects)
    assertEquals("", diag?.muxLastError)
    assertEquals(0, diag?.muxLastCloseCode)
    assertEquals(true, diag?.hostConnected)
    assertEquals(634, diag?.hostReconnects)
    assertEquals(3, diag?.recent?.size)
    assertEquals("commands.list", diag?.recent?.get(2)?.method)
    assertEquals(
      "protocol-probe-failed ×2 · modern-legacy-fallback ×1",
      diag?.recentKindSummary(),
    )
  }

  @Test fun gatewayDiagnosticsMalformedIsNullOrEmpty() {
    assertNull(parseGatewayDiagnostics(null))
    assertNull(parseGatewayDiagnostics(el("""[1,2]""")))
    val empty = parseGatewayDiagnostics(el("""{}"""))
    assertNull(empty?.gatewayVersion)
    assertTrue(empty?.recent.isNullOrEmpty())
    assertNull(empty?.recentKindSummary())
  }
}
