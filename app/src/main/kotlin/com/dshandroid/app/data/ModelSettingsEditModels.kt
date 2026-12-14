package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Wire models + pure builders for spec issue #20 ticket #16: the
 * model-settings EDIT slice, built on ticket #15's read models/parsers.
 *
 * Wire shapes (web parity with dsh-Remote public/app.js saveModelEditor /
 * discoverModelSettings, verified live against gateway 8788 2026-12-14):
 * - `settings.mutate` {ns, ops:[{op:"set",path,value}|{op:"unset",path}],
 *   expectedRevision} -> updated namespace. Ops are diffs of changed
 *   fields only, in MODEL_SETTINGS_FIELDS order, paths prefixed by the
 *   provider's settingsPath; the revision comes from settings.describe
 *   and a host-side conflict surfaces as an RPC error (never retried).
 * - `credentials.set` {ref, value} / `credentials.unset` {ref}: the key
 *   value exists only inside the single call that sends it. Nothing in
 *   this file retains, logs, or persists a credential value; the ops
 *   builder is told only whether a key is pending ([pendingKeyPresent]).
 * - `llm.discoverModels` {settingsNs, provider?, baseURL?, api?}
 *   -> {models:[{id, name?, contextWindow?, maxTokens?, inputModalities?}]}.
 *   The unsaved key draft is deliberately NOT forwarded to discovery: the
 *   host must discover with its stored credentials (or fail as-is).
 *
 * Boundary decision (ticket #16 comment): this slice is allowed over the
 * client-authorized RPC surface the web editor uses — NOT the gateway
 * admin API — behind per-save confirmation in the UI.
 */

// ---------------------------------------------------------------------------
// Editable provider profile
// ---------------------------------------------------------------------------

/** Editable fields of settings in the web editor's diff order. */
val MODEL_SETTINGS_EDIT_FIELDS: List<String> =
  listOf("baseURL", "api", "apiKeyEnv", "displayName", "models")

private const val MAX_EDITABLE_MODELS = 100
private const val MAX_REASONING_EFFORTS_PARSED = 24

/** One editable reasoning effort row of a model (web modelReasoningRows). */
data class ReasoningEffortEdit(
  val id: String,
  val name: String = "",
  val description: String = "",
)

/**
 * One editable model row. [raw] is the original host model object (when the
 * catalog entry was an object) so untouched fields — contextWindow,
 * maxTokens, compat, extra reasoning keys — survive an id/name edit.
 * String catalog entries are kept as id-only rows (web drops them from the
 * editor; keeping them avoids silent data loss on save).
 */
data class EditableProviderModel(
  val id: String,
  val name: String? = null,
  val raw: JsonObject? = null,
  val reasoningEfforts: List<ReasoningEffortEdit> = emptyList(),
  val reasoningDefault: String? = null,
)

/** The five user-layer values the mutate diff compares (web `userProfile`). */
data class ProviderUserValues(
  val baseURL: String? = null,
  val api: String? = null,
  val apiKeyEnv: String? = null,
  val displayName: String? = null,
  val models: JsonArray? = null,
)

/**
 * Editable snapshot of one provider's settings profile. [baseURL]/[api]/
 * [settingDisplayName]/[models] are the current (possibly edited) values;
 * the `initial*` fields are the values the editor opened with
 * (user layer, else effective layer — web openModelEditor parity) and
 * [userValues] is the user layer the ops diff compares against.
 * [initialModels] is the catalog as opened, for dirty detection.
 *
 * Holds configuration only — never a credential value. [keyRef] is the
 * env-var style ref name from ticket #15's join; [keyConfigured] is the
 * credentials.describe presence flag (null = unknown).
 */
data class ProviderEditDraft(
  val provider: String,
  val displayName: String,
  val settingsNs: String,
  val settingsPath: List<String>,
  val revision: Long? = null,
  val applies: String? = null,
  val baseURL: String = "",
  val api: String = "",
  val settingDisplayName: String = "",
  val models: List<EditableProviderModel> = emptyList(),
  val keyRef: String? = null,
  val keyConfigured: Boolean? = null,
  val userValues: ProviderUserValues = ProviderUserValues(),
  val initialBaseURL: String = "",
  val initialApi: String = "",
  val initialSettingDisplayName: String = "",
  val initialModels: List<EditableProviderModel> = emptyList(),
)

/**
 * Builds one editable draft per provider whose settings namespace exists
 * (web openModelEditor requires the namespace). Editor-open values follow
 * the web: user layer wins, effective layer fills in; models come from
 * `user.models ?? effective.models`.
 */
fun buildProviderEditDrafts(
  providers: List<LlmProvider>,
  settings: SettingsDescribe,
  credentialsPresent: Map<String, Boolean>?,
): List<ProviderEditDraft> {
  val byNs = settings.namespaces.associateBy { it.ns }
  val out = mutableListOf<ProviderEditDraft>()
  for (provider in providers) {
    val namespace = byNs[provider.settingsNs] ?: continue
    val path = provider.settingsPath
    val effective = modelObjectAtPath(namespace.value, path)
    val user = modelObjectAtPath(namespace.user, path)
    fun scalar(obj: JsonObject, name: String): String? =
      obj.str(name)?.trim()?.takeIf { it.isNotEmpty() }
    val initialModels = parseEditableModels(user["models"] ?: effective["models"])
    val keyRef = modelSettingsKeyRef(provider, namespace)
    out += ProviderEditDraft(
      provider = provider.provider,
      displayName = provider.displayName,
      settingsNs = provider.settingsNs,
      settingsPath = path,
      revision = namespace.revision,
      applies = namespace.applies,
      baseURL = scalar(user, "baseURL") ?: scalar(effective, "baseURL") ?: "",
      api = scalar(user, "api") ?: scalar(effective, "api") ?: "",
      settingDisplayName = scalar(user, "displayName") ?: scalar(effective, "displayName") ?: "",
      models = initialModels,
      keyRef = keyRef,
      keyConfigured = when {
        keyRef == null -> null
        credentialsPresent == null -> null
        else -> credentialsPresent[keyRef] ?: false
      },
      userValues = ProviderUserValues(
        baseURL = scalar(user, "baseURL"),
        api = scalar(user, "api"),
        apiKeyEnv = scalar(user, "apiKeyEnv"),
        displayName = scalar(user, "displayName"),
        models = user["models"] as? JsonArray,
      ),
      initialBaseURL = scalar(user, "baseURL") ?: scalar(effective, "baseURL") ?: "",
      initialApi = scalar(user, "api") ?: scalar(effective, "api") ?: "",
      initialSettingDisplayName = scalar(user, "displayName") ?: scalar(effective, "displayName") ?: "",
      initialModels = initialModels,
    )
  }
  return out
}

/** Reasoning rows + default of a raw model object (web modelReasoningRows). */
private fun reasoningRowsOf(model: JsonObject): Pair<List<ReasoningEffortEdit>, String?> {
  val reasoning = model["reasoning"] as? JsonObject ?: JsonObject(emptyMap())
  val raw = reasoning.arr("efforts")?.takeIf { it.isNotEmpty() }
    ?: model.arr("reasoningEfforts")
    ?: emptyList()
  val efforts = raw.take(MAX_REASONING_EFFORTS_PARSED).map { item ->
    when (item) {
      is JsonPrimitive -> ReasoningEffortEdit(
        id = if (item.isString) item.content.trim() else "",
      )
      is JsonObject -> ReasoningEffortEdit(
        id = item.str("id")?.trim().orEmpty(),
        name = item.str("name")?.trim().orEmpty(),
        description = item.str("description")?.trim().orEmpty(),
      )
      else -> ReasoningEffortEdit(id = "")
    }
  }
  val default = reasoning.str("defaultEffort")?.trim()?.takeIf { it.isNotEmpty() }
  return efforts to default
}

/** Parses a settings `models` array into editable rows (defensive, capped). */
fun parseEditableModels(el: JsonElement?): List<EditableProviderModel> {
  val raw = el as? JsonArray ?: return emptyList()
  val out = mutableListOf<EditableProviderModel>()
  for (item in raw) {
    if (out.size >= MAX_EDITABLE_MODELS) break
    when (item) {
      is JsonObject -> {
        val (efforts, default) = reasoningRowsOf(item)
        out += EditableProviderModel(
          id = item.str("id")?.trim().orEmpty(),
          name = item.str("name")?.trim()?.takeIf { it.isNotEmpty() },
          raw = item,
          reasoningEfforts = efforts,
          reasoningDefault = default,
        )
      }
      is JsonPrimitive -> {
        if (!item.isString) continue
        val id = item.content.trim()
        if (id.isNotEmpty()) out += EditableProviderModel(id = id)
      }
      else -> continue
    }
  }
  return out
}

/**
 * Serializes one edited model back to a host object (web collectModelEditorForm
 * + withModelReasoning parity): starts from the preserved raw object, applies
 * id/name, rewrites reasoning as {efforts, defaultEffort?} (dropping the
 * legacy reasoningEfforts key and an emptied reasoning object), and leaves
 * every other raw field untouched.
 */
fun editableModelToJson(model: EditableProviderModel): JsonObject {
  val map = LinkedHashMap<String, JsonElement>()
  model.raw?.forEach { (key, value) -> map[key] = value }
  map["id"] = JsonPrimitive(model.id.trim())
  val name = model.name?.trim().orEmpty()
  if (name.isNotEmpty()) map["name"] = JsonPrimitive(name) else map.remove("name")
  map.remove("reasoningEfforts")
  val reasoning = ((map["reasoning"] as? JsonObject)?.toMutableMap() ?: mutableMapOf())
  val efforts = model.reasoningEfforts.map { row ->
    val effort = LinkedHashMap<String, JsonElement>()
    effort["id"] = JsonPrimitive(row.id.trim())
    if (row.name.isNotBlank()) effort["name"] = JsonPrimitive(row.name.trim())
    if (row.description.isNotBlank()) effort["description"] = JsonPrimitive(row.description.trim())
    JsonObject(effort)
  }
  if (efforts.isNotEmpty()) {
    reasoning["efforts"] = JsonArray(efforts)
    val selected = model.reasoningDefault?.trim().orEmpty()
    if (efforts.any { (it["id"] as? JsonPrimitive)?.content == selected } && selected.isNotEmpty()) {
      reasoning["defaultEffort"] = JsonPrimitive(selected)
    } else {
      reasoning.remove("defaultEffort")
    }
    map["reasoning"] = JsonObject(reasoning)
  } else {
    reasoning.remove("efforts")
    reasoning.remove("defaultEffort")
    if (reasoning.isNotEmpty()) map["reasoning"] = JsonObject(reasoning) else map.remove("reasoning")
  }
  return JsonObject(map)
}

/** Serializes the edited catalog as a `models` array value. */
fun editableModelsToJson(models: List<EditableProviderModel>): JsonArray =
  JsonArray(models.map { editableModelToJson(it) })

/** True when the edited catalog differs from the one the editor opened with. */
fun providerEditModelsDirty(draft: ProviderEditDraft): Boolean =
  editableModelsToJson(draft.models).toString() != editableModelsToJson(draft.initialModels).toString()

// ---------------------------------------------------------------------------
// settings.mutate ops diff
// ---------------------------------------------------------------------------

/** One `settings.mutate` op ({op, path[, value]}); paths are absolute. */
data class SettingsMutateOp(
  val op: String,
  val path: List<String>,
  val value: JsonElement? = null,
) {
  fun toJson(): JsonObject = buildJsonObject {
    put("op", op)
    put("path", buildJsonArray { for (segment in path) add(JsonPrimitive(segment)) })
    if (op == "set" && value != null) put("value", value)
  }
}

/**
 * Diffs [draft] against its user layer into mutate ops (web saveModelEditor
 * parity): a scalar field joins the after-profile only when its edited value
 * differs from the value the editor opened with; models join only when the
 * catalog changed; for llm-pi-ai a pending key also pins `apiKeyEnv` to the
 * provider's key ref when the user layer has none. Each changed field
 * becomes a set (value present) or unset (value cleared) op, in
 * MODEL_SETTINGS_EDIT_FIELDS order. [pendingKeyPresent] is a boolean only —
 * the key value itself never enters this builder.
 */
fun buildProviderSettingsOps(
  draft: ProviderEditDraft,
  pendingKeyPresent: Boolean,
): List<SettingsMutateOp> {
  fun afterScalar(current: String, initial: String, before: String?): String? =
    if (current.trim() == initial.trim()) before
    else current.trim().takeIf { it.isNotEmpty() }

  var afterApiKeyEnv = draft.userValues.apiKeyEnv
  if (
    draft.settingsNs == "llm-pi-ai" &&
    pendingKeyPresent &&
    afterApiKeyEnv.isNullOrBlank()
  ) {
    afterApiKeyEnv = draft.keyRef?.trim()?.takeIf { it.isNotEmpty() }
  }

  val before = LinkedHashMap<String, JsonElement>()
  val after = LinkedHashMap<String, JsonElement>()
  fun putField(target: MutableMap<String, JsonElement>, key: String, scalar: String?, models: JsonArray?) {
    when (key) {
      "models" -> if (models != null) target[key] = models
      else -> if (!scalar.isNullOrEmpty()) target[key] = JsonPrimitive(scalar)
    }
  }
  val beforeScalars = mapOf(
    "baseURL" to draft.userValues.baseURL,
    "api" to draft.userValues.api,
    "apiKeyEnv" to draft.userValues.apiKeyEnv,
    "displayName" to draft.userValues.displayName,
  )
  val afterScalars = mapOf(
    "baseURL" to afterScalar(draft.baseURL, draft.initialBaseURL, draft.userValues.baseURL),
    "api" to afterScalar(draft.api, draft.initialApi, draft.userValues.api),
    "apiKeyEnv" to afterApiKeyEnv,
    "displayName" to afterScalar(
      draft.settingDisplayName,
      draft.initialSettingDisplayName,
      draft.userValues.displayName,
    ),
  )
  val afterModels = if (providerEditModelsDirty(draft)) {
    editableModelsToJson(draft.models)
  } else {
    draft.userValues.models
  }
  for (key in MODEL_SETTINGS_EDIT_FIELDS) {
    if (key == "models") {
      putField(before, key, null, draft.userValues.models)
      putField(after, key, null, afterModels)
    } else {
      putField(before, key, beforeScalars[key], null)
      putField(after, key, afterScalars[key], null)
    }
  }

  val ops = mutableListOf<SettingsMutateOp>()
  for (key in MODEL_SETTINGS_EDIT_FIELDS) {
    val beforeValue = before[key]
    val afterValue = after[key]
    if (beforeValue?.toString() == afterValue?.toString()) continue
    val path = draft.settingsPath + key
    ops += if (afterValue == null) {
      SettingsMutateOp(op = "unset", path = path)
    } else {
      SettingsMutateOp(op = "set", path = path, value = afterValue)
    }
  }
  return ops
}

/** Builds a `settings.mutate` payload ({ns, ops[, expectedRevision]}). */
fun settingsMutatePayload(
  ns: String,
  ops: List<SettingsMutateOp>,
  expectedRevision: Long?,
): JsonObject = buildJsonObject {
  put("ns", ns.trim())
  put("ops", buildJsonArray { for (op in ops) add(op.toJson()) })
  if (expectedRevision != null) put("expectedRevision", expectedRevision)
}

// ---------------------------------------------------------------------------
// Save validation (web saveModelEditor preconditions, minus writable)
// ---------------------------------------------------------------------------

private const val MAX_REASONING_EFFORTS = 12
private val MODEL_REASONING_ID_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$")

/**
 * Pre-save validation error for [draft], or null when savable. Mirrors the
 * web editor: a pending key without a key ref is rejected; model ids and
 * reasoning rows are checked only when the catalog changed (so a baseURL-only
 * edit is never blocked by a host-supplied catalog quirk). [pendingKeyPresent]
 * is a boolean only — the key value never enters validation.
 */
fun providerEditValidationError(draft: ProviderEditDraft, pendingKeyPresent: Boolean): String? {
  if (pendingKeyPresent && draft.keyRef.isNullOrBlank()) {
    return "API key cannot be saved for this provider."
  }
  if (!providerEditModelsDirty(draft)) return null
  if (draft.models.any { it.id.isBlank() }) return "Each model needs an id."
  for (model in draft.models) {
    val rows = model.reasoningEfforts
    if (rows.size > MAX_REASONING_EFFORTS) {
      return "Reasoning efforts per model are limited to $MAX_REASONING_EFFORTS."
    }
    val ids = HashSet<String>()
    for (row in rows) {
      val id = row.id.trim()
      if (id.isEmpty()) return "Each reasoning effort needs an id."
      if (!MODEL_REASONING_ID_RE.matches(id)) return "Invalid reasoning effort id."
      if (!ids.add(id)) return "Duplicate reasoning effort id."
    }
    val default = model.reasoningDefault?.trim().orEmpty()
    if (default.isNotEmpty() && default !in ids) {
      return "Default reasoning effort is not in the list."
    }
  }
  return null
}

// ---------------------------------------------------------------------------
// credentials.set / credentials.unset payloads
// ---------------------------------------------------------------------------

/**
 * Builds a `credentials.set` payload ({ref, value}). The value is trimmed
 * here (web parity) and exists only for the single RPC that sends it —
 * callers must not log or persist the payload or the value.
 */
fun credentialsSetPayload(ref: String, value: String): JsonObject = buildJsonObject {
  put("ref", ref.trim())
  put("value", value.trim())
}

/** Builds a `credentials.unset` payload ({ref}). */
fun credentialsUnsetPayload(ref: String): JsonObject = buildJsonObject {
  put("ref", ref.trim())
}

// ---------------------------------------------------------------------------
// llm.discoverModels
// ---------------------------------------------------------------------------

private const val MAX_DISCOVERED_MODELS = 500

/**
 * One `llm.discoverModels` candidate. Live shape (gateway 8788, 2026-12-14):
 * {id, name?, contextWindow?, maxTokens?, inputModalities?}. Carried into the
 * editor catalog only on explicit user selection (see [addDiscoveredModels]).
 */
data class DiscoveredModel(
  val id: String,
  val name: String? = null,
  val contextWindow: Long? = null,
  val maxTokens: Long? = null,
  val inputModalities: List<String> = emptyList(),
)

/** Parses an `llm.discoverModels` value ({models:[...]}); defensive, capped. */
fun parseDiscoveredModels(el: JsonElement?): List<DiscoveredModel> {
  val o = el as? JsonObject ?: return emptyList()
  val raw = o.arr("models") ?: return emptyList()
  val seen = HashSet<String>()
  val out = mutableListOf<DiscoveredModel>()
  for (item in raw) {
    if (out.size >= MAX_DISCOVERED_MODELS) break
    val entry = item as? JsonObject ?: continue
    val id = entry.str("id")?.trim()?.takeIf { it.isNotEmpty() }?.take(200) ?: continue
    if (!seen.add(id)) continue
    val name = entry.str("name")?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
    out += DiscoveredModel(
      id = id,
      name = name?.takeIf { it != id },
      contextWindow = entry.lng("contextWindow")?.takeIf { it > 0 },
      maxTokens = entry.lng("maxTokens")?.takeIf { it > 0 },
      inputModalities = entry.arr("inputModalities").orEmpty()
        .mapNotNull { modality ->
          val primitive = modality as? JsonPrimitive ?: return@mapNotNull null
          if (!primitive.isString) return@mapNotNull null
          primitive.content.trim().takeIf { it.isNotEmpty() }?.take(32)
        }
        .take(8),
    )
  }
  return out
}

/**
 * Builds an `llm.discoverModels` payload: {settingsNs, provider?, baseURL?,
 * api?} with only non-blank optional fields. The unsaved API-key draft is
 * never included: discovery runs with the host's stored credentials, and
 * any host failure surfaces to the caller as-is.
 */
fun discoverModelsPayload(
  settingsNs: String,
  provider: String?,
  baseURL: String?,
  api: String?,
): JsonObject = buildJsonObject {
  put("settingsNs", settingsNs.trim())
  if (!provider.isNullOrBlank()) put("provider", provider.trim())
  if (!baseURL.isNullOrBlank()) put("baseURL", baseURL.trim())
  if (!api.isNullOrBlank()) put("api", api.trim())
}

/**
 * Appends explicitly selected discovered models to the editor catalog:
 * only ids in [selectedIds] that are not already present are added, in
 * discovery order, carrying name/contextWindow/maxTokens into the raw model
 * (web addDiscoveredModels parity, minus its pre-selection of unknown ids —
 * the phone picker starts with nothing selected).
 */
fun addDiscoveredModels(
  current: List<EditableProviderModel>,
  discovered: List<DiscoveredModel>,
  selectedIds: Set<String>,
): List<EditableProviderModel> {
  if (selectedIds.isEmpty()) return current
  val known = current.map { it.id.trim() }.toMutableSet()
  val out = current.toMutableList()
  for (candidate in discovered) {
    val id = candidate.id.trim()
    if (id.isEmpty() || id !in selectedIds || !known.add(id)) continue
    val raw = LinkedHashMap<String, JsonElement>()
    raw["id"] = JsonPrimitive(id)
    if (!candidate.name.isNullOrBlank()) raw["name"] = JsonPrimitive(candidate.name.trim())
    candidate.contextWindow?.let { raw["contextWindow"] = JsonPrimitive(it) }
    candidate.maxTokens?.let { raw["maxTokens"] = JsonPrimitive(it) }
    out += EditableProviderModel(
      id = id,
      name = candidate.name,
      raw = JsonObject(raw),
    )
  }
  return out
}

// ---------------------------------------------------------------------------
// Phased save reporting (settings.mutate first, then credentials.set/unset)
// ---------------------------------------------------------------------------

/** Outcome of one provider save, split by which phase committed. */
enum class ModelSettingsSaveOutcome {
  /** Every attempted phase committed. */
  SUCCESS,

  /** settings.mutate failed: nothing was committed; the key phase never ran. */
  SETTINGS_FAILED,

  /**
   * settings.mutate committed but the credential write failed afterwards.
   * The settings change IS live on the host, so this must never be reported
   * as a plain failure (a blind retry would re-apply the same diff).
   */
  PARTIAL_KEY_FAILED,

  /** No settings ops were involved and the credential write failed. */
  KEY_FAILED,
}

/**
 * Classifies a phased save from its phase results. [settingsError] non-null
 * means the mutate phase failed (total failure, key phase must not run).
 * [keyError] non-null after a committed mutate is a PARTIAL success; after
 * a key-only save it is a plain key failure.
 */
fun modelSettingsSaveOutcome(
  hasSettingsOps: Boolean,
  settingsError: String?,
  hasKeyAction: Boolean,
  keyError: String?,
): ModelSettingsSaveOutcome = when {
  settingsError != null -> ModelSettingsSaveOutcome.SETTINGS_FAILED
  keyError != null && hasKeyAction && hasSettingsOps -> ModelSettingsSaveOutcome.PARTIAL_KEY_FAILED
  keyError != null && hasKeyAction -> ModelSettingsSaveOutcome.KEY_FAILED
  else -> ModelSettingsSaveOutcome.SUCCESS
}

/**
 * User-facing report for a phased save: a notice on full success, a distinct
 * partial-success message when settings committed but the key write failed,
 * and the host error as-is for total failures. Null only when there is
 * nothing to report (see [modelSettingsSaveOutcome]).
 */
fun modelSettingsSaveMessage(
  outcome: ModelSettingsSaveOutcome,
  settingsError: String?,
  keyError: String?,
): String? = when (outcome) {
  ModelSettingsSaveOutcome.SUCCESS -> "Provider settings saved."
  ModelSettingsSaveOutcome.SETTINGS_FAILED -> settingsError ?: "Save failed"
  ModelSettingsSaveOutcome.PARTIAL_KEY_FAILED ->
    "Settings saved; key could not be saved: ${keyError ?: "unknown error"}"
  ModelSettingsSaveOutcome.KEY_FAILED ->
    "Key could not be saved: ${keyError ?: "unknown error"}"
}
