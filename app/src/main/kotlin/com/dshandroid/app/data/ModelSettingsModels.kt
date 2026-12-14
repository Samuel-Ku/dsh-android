package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * Wire models + pure helpers for spec issue #20 ticket #15: the read-only
 * model-settings slice (providers / settings namespaces / credential
 * presence), built on the existing GatewayApi seam.
 *
 * Shapes verified live against gateway 8788 (2026-12-14,
 * docs/UPSTREAM-GAP-ANALYSIS.md) and against the web client's
 * loadModelSettings join (dsh-Remote public/app.js):
 * - `llm.providers` {} -> {providers:[{provider, displayName, settingsNs,
 *   settingsPath:[..], active, declared?}]}
 * - `settings.describe` {} -> {writable, hasDocument,
 *   namespaces:[{ns, schema, value, base, user, revision, applies, secrets}]}
 * - `credentials.describe` {refs:[..]} -> {credentials:{ref:{configured,...}}}
 *
 * Join semantics copied from the web client (do not "improve" unilaterally):
 * - configured = the provider's namespace is present AND (its settingsPath
 *   is empty OR the path resolves inside the namespace `value`).
 * - The credential ref for a provider is the user-level `apiKeyEnv`, else
 *   the effective `apiKeyEnv`, else DEEPSEEK_API_KEY for the llm-deepseek
 *   namespace, else `<PROVIDER>_API_KEY` for llm-pi-ai, else none.
 *
 * Secrets discipline: credentials.describe results are reduced to presence
 * booleans here and every other field is discarded — credential values are
 * never retained, rendered, or logged by this layer. [ModelProviderRow]
 * carries only the ref *name* (an env-var style identifier, not a secret)
 * so the join stays explainable/testable; the UI does not render it.
 * Namespace `value`/`user` objects are held transiently by the caller for
 * the join and are not persisted into UI state.
 *
 * All parsing is defensive (unknown keys ignored, malformed rows skipped,
 * caps applied) and never throws.
 */

// ---------------------------------------------------------------------------
// llm.providers
// ---------------------------------------------------------------------------

/** One `llm.providers` row. [settingsNs] is "" when the host sent none. */
data class LlmProvider(
  val provider: String,
  val displayName: String,
  val settingsNs: String = "",
  val settingsPath: List<String> = emptyList(),
  val active: Boolean = false,
  val declared: Boolean? = null,
)

private const val MAX_PROVIDERS = 50
private const val MAX_NAMESPACES = 50
private const val MAX_PATH_SEGMENTS = 8
private const val MAX_MODELS_PER_PROVIDER = 100
private const val MAX_CREDENTIAL_REFS = 100

/** Parses an `llm.providers` value ({providers:[...]}). */
fun parseLlmProviders(el: JsonElement?): List<LlmProvider> {
  val o = el as? JsonObject ?: return emptyList()
  val raw = o.arr("providers") ?: return emptyList()
  val seen = HashSet<String>()
  val out = mutableListOf<LlmProvider>()
  for (item in raw) {
    if (out.size >= MAX_PROVIDERS) break
    val entry = item as? JsonObject ?: continue
    val provider = entry.str("provider")?.trim()?.takeIf { it.isNotEmpty() }?.take(128) ?: continue
    if (!seen.add(provider)) continue
    val path = entry.arr("settingsPath").orEmpty()
      .mapNotNull { segment ->
        val primitive = segment as? JsonPrimitive ?: return@mapNotNull null
        if (!primitive.isString) return@mapNotNull null
        primitive.content.trim().takeIf { it.isNotEmpty() }?.take(128)
      }
      .take(MAX_PATH_SEGMENTS)
    out += LlmProvider(
      provider = provider,
      displayName = entry.str("displayName")?.trim()?.takeIf { it.isNotEmpty() }?.take(120) ?: provider,
      settingsNs = entry.str("settingsNs")?.trim()?.take(128).orEmpty(),
      settingsPath = path,
      active = entry.bool("active") ?: false,
      declared = entry.bool("declared"),
    )
  }
  return out
}

// ---------------------------------------------------------------------------
// settings.describe
// ---------------------------------------------------------------------------

/**
 * One settings namespace relevant to providers. [value] is the effective
 * (merged) document and [user] the user layer; both are retained only so
 * the join can resolve settingsPaths — callers must not persist them into
 * UI state. The host's `secrets` list is intentionally not retained.
 */
data class SettingsNamespace(
  val ns: String,
  val revision: Long? = null,
  val applies: String? = null,
  val value: JsonObject? = null,
  val user: JsonObject? = null,
)

/** Parsed `settings.describe` value. */
data class SettingsDescribe(
  val writable: Boolean,
  val hasDocument: Boolean,
  val namespaces: List<SettingsNamespace>,
)

/** Parses a `settings.describe` value ({writable, hasDocument, namespaces}). */
fun parseSettingsDescribe(el: JsonElement?): SettingsDescribe {
  val o = el as? JsonObject ?: return SettingsDescribe(false, false, emptyList())
  val seen = HashSet<String>()
  val namespaces = mutableListOf<SettingsNamespace>()
  for (item in o.arr("namespaces").orEmpty()) {
    if (namespaces.size >= MAX_NAMESPACES) break
    val entry = item as? JsonObject ?: continue
    val ns = entry.str("ns")?.trim()?.takeIf { it.isNotEmpty() }?.take(128) ?: continue
    if (!seen.add(ns)) continue
    namespaces += SettingsNamespace(
      ns = ns,
      revision = entry.lng("revision"),
      applies = entry.str("applies")?.trim()?.takeIf { it.isNotEmpty() }?.take(32),
      value = entry.obj("value"),
      user = entry.obj("user"),
    )
  }
  return SettingsDescribe(
    writable = o.bool("writable") == true,
    hasDocument = o.bool("hasDocument") == true,
    namespaces = namespaces,
  )
}

// ---------------------------------------------------------------------------
// credentials.describe (presence only)
// ---------------------------------------------------------------------------

/** Sanitizes credential refs: trimmed, non-blank, deduped, capped. */
fun sanitizeCredentialRefs(refs: List<String>): List<String> =
  refs.map { it.trim().take(256) }
    .filter { it.isNotEmpty() }
    .distinct()
    .take(MAX_CREDENTIAL_REFS)

/** Builds a `credentials.describe` payload ({refs:[...]}) from sanitized refs. */
fun credentialsDescribePayload(refs: List<String>): JsonObject = buildJsonObject {
  put("refs", buildJsonArray {
    for (ref in sanitizeCredentialRefs(refs)) add(JsonPrimitive(ref))
  })
}

/**
 * Parses a `credentials.describe` value ({credentials:{ref:{configured}}}).
 * Returns ref -> presence ONLY; every other field of each entry (including
 * any accidental secret material) is discarded. A bare boolean entry is
 * accepted as the presence flag itself; an object without `configured`
 * counts as not configured, matching the web client.
 */
fun parseCredentialsDescribe(el: JsonElement?): Map<String, Boolean> {
  val o = el as? JsonObject ?: return emptyMap()
  val credentials = when {
    "credentials" in o -> o.obj("credentials") ?: return emptyMap()
    else -> o
  }
  val out = LinkedHashMap<String, Boolean>()
  for ((ref, entry) in credentials) {
    if (out.size >= MAX_CREDENTIAL_REFS) break
    val name = ref.trim().take(256)
    if (name.isEmpty()) continue
    val present = when (entry) {
      is JsonObject -> entry.bool("configured") == true
      is JsonPrimitive -> entry.booleanOrNull == true
      else -> false
    }
    out[name] = present
  }
  return out
}

// ---------------------------------------------------------------------------
// Join: providers + namespaces + credential presence -> display rows
// ---------------------------------------------------------------------------

/** One displayable model of a provider's effective profile. */
data class ProviderModel(
  val id: String,
  val name: String? = null,
)

/**
 * One joined provider row for the read-only sheet. [credentialPresent] is
 * null when presence is unknown (no credential ref, or credentials were
 * not queried/successfully fetched), true/false when the host reported
 * the key as set/missing.
 */
data class ModelProviderRow(
  val provider: String,
  val displayName: String,
  val settingsNs: String,
  val settingsPath: List<String>,
  val active: Boolean,
  val declared: Boolean? = null,
  val configured: Boolean,
  val credentialPresent: Boolean? = null,
  /** Env-var style ref name used for the presence lookup; never a secret value. */
  val keyRef: String? = null,
  val revision: Long? = null,
  val applies: String? = null,
  val baseURL: String? = null,
  val api: String? = null,
  val models: List<ProviderModel> = emptyList(),
)

/** Joined read-only snapshot backing the Models & providers sheet. */
data class ModelSettingsSnapshot(
  val rows: List<ModelProviderRow>,
  val writable: Boolean = false,
  val hasDocument: Boolean = false,
)

/**
 * Resolves [path] inside [root] like the web client's modelValueAt:
 * walks objects (and arrays by numeric index); returns null when the path
 * does not resolve. A resolved JSON null is a present JsonNull, not null.
 */
internal fun modelValueAtPath(root: JsonElement?, path: List<String>): JsonElement? {
  var current: JsonElement? = root ?: return null
  for (part in path) {
    current = when (val node = current) {
      is JsonObject -> node[part] ?: return null
      is JsonArray -> {
        val index = part.toIntOrNull() ?: return null
        node.getOrNull(index) ?: return null
      }
      else -> return null
    }
  }
  return current
}

/** Object at [path], or an empty object when absent/not an object (web parity). */
internal fun modelObjectAtPath(root: JsonElement?, path: List<String>): JsonObject {
  val resolved = modelValueAtPath(root, path)
  return resolved as? JsonObject ?: JsonObject(emptyMap())
}

private val NON_REF_CHARS = Regex("[^A-Z0-9]+")

/**
 * The credential ref for a provider, derived exactly like the web client's
 * modelKeyRefFor: user `apiKeyEnv`, then effective `apiKeyEnv`, then the
 * llm-deepseek / llm-pi-ai namespace conventions. Null when none applies.
 */
fun modelSettingsKeyRef(provider: LlmProvider, namespace: SettingsNamespace?): String? {
  if (namespace == null) return null
  val path = provider.settingsPath
  val user = modelObjectAtPath(namespace.user, path)
  val effective = modelObjectAtPath(namespace.value, path)
  val named = user.str("apiKeyEnv")?.trim()?.takeIf { it.isNotEmpty() }
    ?: effective.str("apiKeyEnv")?.trim()?.takeIf { it.isNotEmpty() }
  if (named != null) return named.take(256)
  return when (namespace.ns) {
    "llm-deepseek" -> "DEEPSEEK_API_KEY"
    "llm-pi-ai" -> provider.provider.uppercase(Locale.ROOT).replace(NON_REF_CHARS, "_") + "_API_KEY"
    else -> null
  }?.take(256)
}

/** Deduped credential refs to query for these providers/settings, in provider order. */
fun modelSettingsRefs(providers: List<LlmProvider>, settings: SettingsDescribe): List<String> {
  val byNs = settings.namespaces.associateBy { it.ns }
  val refs = mutableListOf<String>()
  for (provider in providers) {
    val ref = modelSettingsKeyRef(provider, byNs[provider.settingsNs]) ?: continue
    if (ref !in refs) refs += ref
  }
  return refs.take(MAX_CREDENTIAL_REFS)
}

private fun providerModels(profile: JsonObject): List<ProviderModel> {
  val raw = profile["models"] as? JsonArray ?: return emptyList()
  val seen = HashSet<String>()
  val out = mutableListOf<ProviderModel>()
  for (item in raw) {
    if (out.size >= MAX_MODELS_PER_PROVIDER) break
    val model = when (item) {
      is JsonObject -> {
        val id = item.str("id")?.trim()?.takeIf { it.isNotEmpty() }?.take(200) ?: continue
        val name = item.str("name")?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
        ProviderModel(id = id, name = name?.takeIf { it != id })
      }
      is JsonPrimitive -> {
        if (!item.isString) continue
        val id = item.content.trim().takeIf { it.isNotEmpty() }?.take(200) ?: continue
        ProviderModel(id = id)
      }
      else -> continue
    }
    if (seen.add(model.id)) out += model
  }
  return out
}

/**
 * Joins providers + settings (+ optional credential presence) into display
 * rows, following the web client's loadModelSettings semantics:
 * configured = namespace found AND (empty path OR path resolves in value);
 * credential presence comes only from [credentialsPresent] (null = the
 * host was not asked, so presence stays unknown).
 */
fun buildModelSettingsSnapshot(
  providers: List<LlmProvider>,
  settings: SettingsDescribe,
  credentialsPresent: Map<String, Boolean>?,
): ModelSettingsSnapshot {
  val byNs = settings.namespaces.associateBy { it.ns }
  val rows = providers.map { provider ->
    val namespace = byNs[provider.settingsNs]
    val path = provider.settingsPath
    val configured = namespace != null &&
      (path.isEmpty() || modelValueAtPath(namespace.value, path) != null)
    val keyRef = modelSettingsKeyRef(provider, namespace)
    val credentialPresent = when {
      keyRef == null -> null
      credentialsPresent == null -> null
      else -> credentialsPresent[keyRef] ?: false
    }
    val effective = modelObjectAtPath(namespace?.value, path)
    val user = modelObjectAtPath(namespace?.user, path)
    val models = providerModels(effective).takeIf { it.isNotEmpty() } ?: providerModels(user)
    ModelProviderRow(
      provider = provider.provider,
      displayName = provider.displayName,
      settingsNs = provider.settingsNs,
      settingsPath = path,
      active = provider.active,
      declared = provider.declared,
      configured = configured,
      credentialPresent = credentialPresent,
      keyRef = keyRef,
      revision = namespace?.revision,
      applies = namespace?.applies,
      baseURL = effective.str("baseURL")?.trim()?.takeIf { it.isNotEmpty() }?.take(500)
        ?: user.str("baseURL")?.trim()?.takeIf { it.isNotEmpty() }?.take(500),
      api = effective.str("api")?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
        ?: user.str("api")?.trim()?.takeIf { it.isNotEmpty() }?.take(80),
      models = models,
    )
  }
  return ModelSettingsSnapshot(
    rows = rows,
    writable = settings.writable,
    hasDocument = settings.hasDocument,
  )
}
