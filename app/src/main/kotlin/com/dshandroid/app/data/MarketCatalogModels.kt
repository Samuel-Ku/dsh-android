package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Wire models + pure parsers for ticket #17 (spec #20): the read-only
 * plugin market, the `host.describe` RPC, and the gateway `/diagnostics`
 * summary. Shapes verified live against gateway 8788 on 2026-12-14 and
 * against the reference web client (public/plugin-center.js):
 *
 * - GET /remote/api/plugins/market/indexes ->
 *   {ok, source, available, indexes:[{url, title?, code?}]}; `title` may be
 *   a localized object, `code` marks an unusable source.
 * - GET /remote/api/plugins/market?q=&offset=&index=&sort=&category=&fetchedAt=
 *   -> {ok, available, source, code?, index:{title}, fetchedAt, total,
 *   nextOffset, categories:[{id, title}], items:[{name, version, title,
 *   description, installSupported?, installation:{status},
 *   compatibility:{compatible}}]}. Title/description are localized
 *   (string or {zh-CN|zh|en|...} object).
 * - GET /remote/api/plugins/details?name=&version= -> {ok, item:{name,
 *   version, description, bundle, license, homepage, engines, peers,
 *   protected, source}}.
 * - GET /remote/api/plugins/readme?name= ->
 *   {ok, available, source, content, truncated, version, versionBasis} or
 *   unavailable variants {available:false, code:"no-readme"} /
 *   {ok:false, code:"readme-unavailable"}.
 * - RPC host.describe {} -> {version, cwd, attachedSessions (int), home,
 *   canOpenPath, metadataOnly}.
 * - GET /diagnostics -> {schema, capturedAt, gateway:{version, protocol,
 *   platform, node}, upstream:{apiFlavor, checkedAt, changedAt},
 *   events:{mux:{connected, reconnects, lastError, lastCloseCode}, host:{...}},
 *   recent:[{at, kind, detail, method?}]}.
 *
 * All parsing is defensive (unknown keys ignored, malformed rows skipped,
 * caps applied) and never throws. Read-only: nothing here executes or
 * mutates anything on the host.
 */

/** Cap for a README body kept in memory (the gateway truncates too). */
private const val MARKET_README_MAX_CHARS = 262_144

/** Caps for market/index rows so one hostile body cannot flood the sheet. */
private const val MARKET_MAX_ITEMS = 100
private const val MARKET_MAX_CATEGORIES = 50
private const val MARKET_MAX_INDEXES = 50
private const val GATEWAY_DIAG_MAX_RECENT = 20

/**
 * Localized display text, mirroring the web client's `localText`:
 * a plain string as-is, or an object preferring zh-CN, then zh, then en,
 * then the first string value. Null when nothing usable exists.
 */
private fun marketLocalizedText(el: JsonElement?): String? = when (el) {
  is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }
  is JsonObject -> listOf("zh-CN", "zh", "en")
    .firstNotNullOfOrNull { key -> (el[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
    ?: el.values.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { v -> v.isNotBlank() } }
  else -> null
}

/**
 * Market sort order at the UI-state layer; [wire] stays a plain string on
 * the GatewayApi seam (the market endpoint takes `sort=` verbatim).
 * A null sort in UI state means auto (relevance with a query, index order
 * otherwise — web parity, resolved by the caller).
 */
enum class MarketSort(val wire: String) {
  INDEX("index"),
  RELEVANCE("relevance"),
  PUBLISHED("published");

  companion object {
    /** Null for blank/unknown wire values (callers treat null as auto). */
    fun fromWire(value: String?): MarketSort? = entries.firstOrNull { it.wire == value?.trim()?.lowercase() }
  }
}

/** One market index source; a non-null [code] marks it unusable (web parity). */
data class MarketIndex(
  val url: String,
  val title: String?,
  val code: String?,
)

/** Parsed `/market/indexes` body. [available] mirrors the wire flag (web parity). */
data class MarketIndexes(
  val available: Boolean,
  val source: String?,
  val code: String?,
  val indexes: List<MarketIndex>,
)

/** Parses a market/indexes body; malformed input yields an unavailable result. */
fun parseMarketIndexes(el: JsonElement?): MarketIndexes {
  val o = el as? JsonObject
    ?: return MarketIndexes(available = false, source = null, code = null, indexes = emptyList())
  val indexes = (o["indexes"] as? JsonArray)?.mapNotNull { entry ->
    val row = entry as? JsonObject ?: return@mapNotNull null
    val url = row.str("url")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    MarketIndex(
      url = url,
      title = marketLocalizedText(row["title"]),
      code = row.str("code")?.takeIf { it.isNotBlank() },
    )
  }?.take(MARKET_MAX_INDEXES) ?: emptyList()
  return MarketIndexes(
    available = o.bool("available") ?: false,
    source = o.str("source")?.takeIf { it.isNotBlank() },
    code = o.str("code")?.takeIf { it.isNotBlank() },
    indexes = indexes,
  )
}

/** One market category filter ({id, title}); title may be localized. */
data class MarketCategory(
  val id: String,
  val title: String?,
)

/**
 * One market listing. [compatible] is null when the host did not say;
 * [installSupported] is null unless the wire explicitly carried it
 * (the web client only special-cases an explicit `false`).
 */
data class MarketItem(
  val name: String,
  val version: String?,
  val title: String?,
  val description: String?,
  val installationStatus: String?,
  val compatible: Boolean?,
  val installSupported: Boolean?,
)

/** Parsed `/market` body (one page). [nextOffset] null marks the last page. */
data class MarketPage(
  val available: Boolean,
  val source: String?,
  val code: String?,
  val indexTitle: String?,
  val fetchedAt: Long?,
  val total: Int?,
  val nextOffset: Int?,
  val categories: List<MarketCategory>,
  val items: List<MarketItem>,
)

/** Parses a market page body; malformed input yields an unavailable page. */
fun parseMarketPage(el: JsonElement?): MarketPage {
  val o = el as? JsonObject
    ?: return MarketPage(
      available = false, source = null, code = null, indexTitle = null,
      fetchedAt = null, total = null, nextOffset = null,
      categories = emptyList(), items = emptyList(),
    )
  val categories = (o["categories"] as? JsonArray)?.mapNotNull { entry ->
    val row = entry as? JsonObject ?: return@mapNotNull null
    val id = row.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    MarketCategory(id = id, title = marketLocalizedText(row["title"]))
  }?.take(MARKET_MAX_CATEGORIES) ?: emptyList()
  val items = (o["items"] as? JsonArray)?.mapNotNull { entry ->
    val row = entry as? JsonObject ?: return@mapNotNull null
    val name = row.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    MarketItem(
      name = name,
      version = row.str("version")?.takeIf { it.isNotBlank() },
      title = marketLocalizedText(row["title"]),
      description = marketLocalizedText(row["description"]),
      installationStatus = row.obj("installation")?.str("status")?.takeIf { it.isNotBlank() },
      compatible = row.obj("compatibility")?.bool("compatible"),
      installSupported = row.bool("installSupported"),
    )
  }?.take(MARKET_MAX_ITEMS) ?: emptyList()
  return MarketPage(
    available = o.bool("available") ?: false,
    source = o.str("source")?.takeIf { it.isNotBlank() },
    code = o.str("code")?.takeIf { it.isNotBlank() },
    indexTitle = marketLocalizedText(o.obj("index")?.get("title")),
    fetchedAt = o.lng("fetchedAt"),
    total = o.int("total"),
    nextOffset = o.int("nextOffset"),
    categories = categories,
    items = items,
  )
}

/**
 * One plugin's details (the `item` of a `/details` body). [engines] and
 * [peers] are the wire string maps kept in wire order for display.
 */
data class PluginDetails(
  val name: String,
  val version: String?,
  val description: String?,
  val license: String?,
  val homepage: String?,
  val bundle: Boolean?,
  val isProtected: Boolean?,
  val source: String?,
  val engines: Map<String, String>,
  val peers: Map<String, String>,
)

/** Wire string map (engines/peers) rendered in wire order; non-string values stringify. */
private fun marketStringMap(el: JsonElement?): Map<String, String> {
  val o = el as? JsonObject ?: return emptyMap()
  val out = LinkedHashMap<String, String>()
  for ((key, value) in o) {
    out[key] = (value as? JsonPrimitive)?.contentOrNull ?: value.stringify()
  }
  return out
}

/**
 * Parses a `/details` body ({item:{...}}) or a bare item object; null when
 * there is no usable item name.
 */
fun parsePluginDetails(el: JsonElement?): PluginDetails? {
  val o = (el as? JsonObject)?.let { body -> body.obj("item") ?: body } ?: return null
  val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return null
  return PluginDetails(
    name = name,
    version = o.str("version")?.takeIf { it.isNotBlank() },
    description = o.str("description")?.takeIf { it.isNotBlank() },
    license = o.str("license")?.takeIf { it.isNotBlank() },
    homepage = o.str("homepage")?.takeIf { it.isNotBlank() },
    bundle = o.bool("bundle"),
    isProtected = o.bool("protected"),
    source = o.str("source")?.takeIf { it.isNotBlank() },
    engines = marketStringMap(o["engines"]),
    peers = marketStringMap(o["peers"]),
  )
}

/**
 * Parsed `/readme` body. [content] is plain text for display only — it is
 * never rendered as markup or executed. Capped at [MARKET_README_MAX_CHARS]
 * with [truncated] forced when the cap cuts the body.
 */
data class PluginReadme(
  val available: Boolean,
  val content: String?,
  val version: String?,
  val truncated: Boolean,
  val code: String?,
  val source: String?,
  val versionBasis: String?,
)

/** Parses a readme body, including both unavailable variants; never throws. */
fun parsePluginReadme(el: JsonElement?): PluginReadme {
  val o = el as? JsonObject
    ?: return PluginReadme(
      available = false, content = null, version = null, truncated = false,
      code = null, source = null, versionBasis = null,
    )
  val rawContent = o.str("content")
  val capped = rawContent?.take(MARKET_README_MAX_CHARS)
  val wasCapped = rawContent != null && capped != null && rawContent.length > capped.length
  return PluginReadme(
    available = o.bool("available") ?: (rawContent != null),
    content = capped,
    version = o.str("version")?.takeIf { it.isNotBlank() },
    truncated = (o.bool("truncated") ?: false) || wasCapped,
    code = o.str("code")?.takeIf { it.isNotBlank() },
    source = o.str("source")?.takeIf { it.isNotBlank() },
    versionBasis = o.str("versionBasis")?.takeIf { it.isNotBlank() },
  )
}

/**
 * Parsed `host.describe` RPC value. Every field is optional on older
 * hosts: [version] is null on the live host, [attachedSessions] is an int
 * count (the web client only accepts safe non-negative integers).
 */
data class HostDescribe(
  val version: String?,
  val cwd: String?,
  val attachedSessions: Int?,
  val home: String?,
  val canOpenPath: Boolean?,
  val metadataOnly: Boolean?,
)

/** Parses a host.describe value; null for non-object input. */
fun parseHostDescribe(el: JsonElement?): HostDescribe? {
  val o = el as? JsonObject ?: return null
  return HostDescribe(
    version = o.str("version")?.takeIf { it.isNotBlank() } ?: o.lng("version")?.toString(),
    cwd = o.str("cwd")?.takeIf { it.isNotBlank() },
    attachedSessions = o.int("attachedSessions")?.takeIf { it >= 0 },
    home = o.str("home")?.takeIf { it.isNotBlank() },
    canOpenPath = o.bool("canOpenPath"),
    metadataOnly = o.bool("metadataOnly"),
  )
}

/** One gateway `/diagnostics` recent-event row; [method] appears on fallback rows. */
data class GatewayDiagEvent(
  val at: String?,
  val kind: String,
  val detail: String?,
  val method: String?,
)

/**
 * Parsed gateway `GET /diagnostics` body: gateway/upstream identity, mux
 * and host reconnect counters, and the recent-event ring.
 */
data class GatewayDiagnostics(
  val schema: Int?,
  val capturedAt: String?,
  val gatewayVersion: String?,
  val gatewayProtocol: Int?,
  val gatewayPlatform: String?,
  val gatewayNode: String?,
  val upstreamFlavor: String?,
  val upstreamCheckedAt: String?,
  val upstreamChangedAt: String?,
  val muxConnected: Boolean?,
  val muxReconnects: Int?,
  val muxLastError: String?,
  val muxLastCloseCode: Int?,
  val hostConnected: Boolean?,
  val hostReconnects: Int?,
  val hostLastError: String?,
  val hostLastCloseCode: Int?,
  val recent: List<GatewayDiagEvent>,
)

/** Parses a /diagnostics body; null for non-object input, fields default individually. */
fun parseGatewayDiagnostics(el: JsonElement?): GatewayDiagnostics? {
  val o = el as? JsonObject ?: return null
  val gateway = o.obj("gateway")
  val upstream = o.obj("upstream")
  val mux = o.obj("events")?.obj("mux")
  val host = o.obj("events")?.obj("host")
  val recent = (o["recent"] as? JsonArray)?.mapNotNull { entry ->
    val row = entry as? JsonObject ?: return@mapNotNull null
    val kind = row.str("kind")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    GatewayDiagEvent(
      at = row.str("at")?.takeIf { it.isNotBlank() },
      kind = kind,
      detail = row.str("detail")?.takeIf { it.isNotBlank() },
      method = row.str("method")?.takeIf { it.isNotBlank() },
    )
  }?.take(GATEWAY_DIAG_MAX_RECENT) ?: emptyList()
  return GatewayDiagnostics(
    schema = o.int("schema"),
    capturedAt = o.str("capturedAt")?.takeIf { it.isNotBlank() },
    gatewayVersion = gateway?.str("version")?.takeIf { it.isNotBlank() },
    gatewayProtocol = gateway?.int("protocol"),
    gatewayPlatform = gateway?.str("platform")?.takeIf { it.isNotBlank() },
    gatewayNode = gateway?.str("node")?.takeIf { it.isNotBlank() }
      ?: gateway?.lng("node")?.toString(),
    upstreamFlavor = upstream?.str("apiFlavor")?.takeIf { it.isNotBlank() },
    upstreamCheckedAt = upstream?.str("checkedAt")?.takeIf { it.isNotBlank() },
    upstreamChangedAt = upstream?.str("changedAt")?.takeIf { it.isNotBlank() },
    muxConnected = mux?.bool("connected"),
    muxReconnects = mux?.int("reconnects"),
    muxLastError = mux?.str("lastError"),
    muxLastCloseCode = mux?.int("lastCloseCode"),
    hostConnected = host?.bool("connected"),
    hostReconnects = host?.int("reconnects"),
    hostLastError = host?.str("lastError"),
    hostLastCloseCode = host?.int("lastCloseCode"),
    recent = recent,
  )
}

/**
 * One-line summary of recent event kinds in first-appearance order, e.g.
 * "protocol-probe-failed ×2 · modern-legacy-fallback ×1"; null when empty.
 */
fun GatewayDiagnostics.recentKindSummary(): String? {
  if (recent.isEmpty()) return null
  val counts = LinkedHashMap<String, Int>()
  for (event in recent) counts[event.kind] = (counts[event.kind] ?: 0) + 1
  return counts.entries.joinToString(" · ") { (kind, count) -> "$kind ×$count" }
}
