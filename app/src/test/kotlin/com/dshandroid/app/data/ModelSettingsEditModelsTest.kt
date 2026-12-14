package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #16 (spec #20): ops-diff builder tests for the model-settings edit
 * slice. Expected mutate payloads are independent literals mirroring the web
 * client's saveModelEditor diff semantics (MODEL_SETTINGS_FIELDS order,
 * changed fields only, expectedRevision from settings.describe, llm-pi-ai
 * apiKeyEnv auto-set when a key is pending and the user layer has none).
 */
class ModelSettingsEditModelsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private fun el(text: String): JsonElement = json.parseToJsonElement(text)
  private fun arr(text: String): JsonArray = el(text) as JsonArray

  private fun baseDraft() = ProviderEditDraft(
    provider = "openai",
    displayName = "OpenAI",
    settingsNs = "llm-pi-ai",
    settingsPath = listOf("providers", "openai"),
    revision = 5L,
    baseURL = "https://api.openai.com",
    api = "openai-completions",
    models = listOf(
      EditableProviderModel(
        id = "gpt-x",
        name = "GPT X",
        raw = el("""{"id":"gpt-x","name":"GPT X","contextWindow":128000}""") as JsonObject,
      ),
    ),
    keyRef = "OPENAI_API_KEY",
    keyConfigured = false,
    userValues = ProviderUserValues(
      baseURL = "https://api.openai.com",
      api = "openai-completions",
      models = arr("""[{"id":"gpt-x","name":"GPT X","contextWindow":128000}]"""),
    ),
    initialBaseURL = "https://api.openai.com",
    initialApi = "openai-completions",
    initialModels = listOf(
      EditableProviderModel(
        id = "gpt-x",
        name = "GPT X",
        raw = el("""{"id":"gpt-x","name":"GPT X","contextWindow":128000}""") as JsonObject,
      ),
    ),
  )

  // -- settings.mutate ops diff ----------------------------------------------

  @Test fun unchangedDraftProducesNoOps() {
    assertTrue(buildProviderSettingsOps(baseDraft(), pendingKeyPresent = false).isEmpty())
  }

  @Test fun changedBaseUrlOnlyProducesSingleSetOpAtSettingsPath() {
    val draft = baseDraft().copy(baseURL = "https://proxy.example/v1")
    val ops = buildProviderSettingsOps(draft, pendingKeyPresent = false)
    assertEquals(1, ops.size)
    assertEquals("set", ops[0].op)
    assertEquals(listOf("providers", "openai", "baseURL"), ops[0].path)
    assertEquals(JsonPrimitive("https://proxy.example/v1"), ops[0].value)
    val payload = settingsMutatePayload(draft.settingsNs, ops, draft.revision)
    assertEquals(
      """{"ns":"llm-pi-ai","ops":[{"op":"set","path":["providers","openai","baseURL"],"value":"https://proxy.example/v1"}],"expectedRevision":5}""",
      payload.toString(),
    )
  }

  @Test fun clearedUserBaseUrlProducesUnsetOpWithoutValue() {
    val ops = buildProviderSettingsOps(baseDraft().copy(baseURL = "  "), pendingKeyPresent = false)
    assertEquals(1, ops.size)
    assertEquals("unset", ops[0].op)
    assertEquals(listOf("providers", "openai", "baseURL"), ops[0].path)
    assertNull(ops[0].value)
    assertFalse("value" in ops[0].toJson())
    assertEquals(
      """{"op":"unset","path":["providers","openai","baseURL"]}""",
      ops[0].toJson().toString(),
    )
  }

  @Test fun effectiveOnlyBaseUrlUnchangedProducesNoOpButChangedSets() {
    val draft = baseDraft().copy(
      userValues = ProviderUserValues(api = "openai-completions"),
      initialBaseURL = "https://api.openai.com",
      baseURL = "https://api.openai.com",
    )
    assertTrue(buildProviderSettingsOps(draft, pendingKeyPresent = false).isEmpty())
    val changed = buildProviderSettingsOps(
      draft.copy(baseURL = "https://other.example"),
      pendingKeyPresent = false,
    )
    assertEquals(1, changed.size)
    assertEquals("set", changed[0].op)
    assertEquals(JsonPrimitive("https://other.example"), changed[0].value)
  }

  @Test fun emptySettingsPathPrefixesJustTheField() {
    val draft = baseDraft().copy(
      provider = "deepseek-official",
      settingsNs = "llm-deepseek",
      settingsPath = emptyList(),
      baseURL = "https://api.deepseek.com/v2",
    )
    val ops = buildProviderSettingsOps(draft, pendingKeyPresent = false)
    assertEquals(listOf("baseURL"), ops.single().path)
  }

  @Test fun piAiPendingKeyAutoSetsApiKeyEnvOnlyWhenUserLayerHasNone() {
    val withKey = buildProviderSettingsOps(baseDraft(), pendingKeyPresent = true)
    assertEquals(
      listOf(SettingsMutateOp("set", listOf("providers", "openai", "apiKeyEnv"), JsonPrimitive("OPENAI_API_KEY"))),
      withKey,
    )
    // No pending key -> no apiKeyEnv op.
    assertTrue(buildProviderSettingsOps(baseDraft(), pendingKeyPresent = false).isEmpty())
    // User layer already names a key ref -> never overwritten.
    val named = baseDraft().copy(
      userValues = baseDraft().userValues.copy(apiKeyEnv = "MY_KEY"),
    )
    assertTrue(buildProviderSettingsOps(named, pendingKeyPresent = true).isEmpty())
  }

  @Test fun nonPiAiPendingKeyNeverAutoSetsApiKeyEnv() {
    val draft = baseDraft().copy(settingsNs = "llm-deepseek", settingsPath = emptyList())
    assertTrue(buildProviderSettingsOps(draft, pendingKeyPresent = true).isEmpty())
  }

  @Test fun changedSettingDisplayNameProducesSetOpInFieldOrder() {
    val draft = baseDraft().copy(settingDisplayName = "My OpenAI", baseURL = "https://x.example")
    val ops = buildProviderSettingsOps(draft, pendingKeyPresent = false)
    assertEquals(listOf("baseURL", "displayName"), ops.map { it.path.last() })
    assertEquals(JsonPrimitive("My OpenAI"), ops[1].value)
  }

  @Test fun payloadOmitsExpectedRevisionWhenNullButKeepsZero() {
    val op = SettingsMutateOp("set", listOf("baseURL"), JsonPrimitive("https://x.example"))
    val without = settingsMutatePayload("llm-deepseek", listOf(op), null)
    assertFalse("expectedRevision" in without)
    val zero = settingsMutatePayload("llm-deepseek", listOf(op), 0L)
    assertEquals(JsonPrimitive(0), zero["expectedRevision"])
    assertEquals("llm-deepseek", (zero["ns"] as JsonPrimitive).content)
  }

  // -- models: dirty detection + raw preservation + reasoning -----------------

  @Test fun unchangedModelsProduceNoModelsOpWhenOnlyBaseUrlChanges() {
    val ops = buildProviderSettingsOps(
      baseDraft().copy(baseURL = "https://x.example"),
      pendingKeyPresent = false,
    )
    assertEquals(listOf("baseURL"), ops.map { it.path.last() })
  }

  @Test fun changedModelsSetFullListPreservingRawFields() {
    val added = EditableProviderModel(
      id = "gpt-y",
      name = null,
      raw = el("""{"id":"gpt-y","contextWindow":64000,"maxTokens":4096}""") as JsonObject,
    )
    val draft = baseDraft().copy(models = baseDraft().models + added)
    val ops = buildProviderSettingsOps(draft, pendingKeyPresent = false)
    assertEquals(1, ops.size)
    assertEquals(listOf("providers", "openai", "models"), ops[0].path)
    // Existing model keeps contextWindow; added model keeps its raw fields.
    assertEquals(
      """[{"id":"gpt-x","name":"GPT X","contextWindow":128000},{"id":"gpt-y","contextWindow":64000,"maxTokens":4096}]""",
      ops[0].value.toString(),
    )
  }

  @Test fun blankModelNameRemovesNameAndBlankIdStaysForValidation() {
    val renamed = baseDraft().models.single().copy(name = " ")
    val json = editableModelToJson(renamed)
    assertFalse("name" in json)
    assertEquals("gpt-x", (json["id"] as JsonPrimitive).content)
  }

  @Test fun legacyReasoningEffortsNormalizeIntoReasoningObject() {
    val model = EditableProviderModel(
      id = "m1",
      raw = el("""{"id":"m1","reasoningEfforts":["low",{"id":"high","name":"High"}],"compat":{"x":1}}""") as JsonObject,
      reasoningEfforts = listOf(
        ReasoningEffortEdit("low"),
        ReasoningEffortEdit("high", "High"),
      ),
      reasoningDefault = "high",
    )
    val json = editableModelToJson(model)
    assertFalse("reasoningEfforts" in json)
    assertEquals("1", (json["compat"] as JsonObject)["x"].toString())
    assertEquals(
      """{"efforts":[{"id":"low"},{"id":"high","name":"High"}],"defaultEffort":"high"}""",
      json["reasoning"].toString(),
    )
  }

  @Test fun clearingReasoningRemovesEmptyReasoningObjectButKeepsOtherKeys() {
    val model = EditableProviderModel(
      id = "m1",
      raw = el("""{"id":"m1","reasoning":{"efforts":[{"id":"low"}],"defaultEffort":"low","supported":true}}""") as JsonObject,
      reasoningEfforts = emptyList(),
      reasoningDefault = null,
    )
    val json = editableModelToJson(model)
    assertEquals("""{"supported":true}""", json["reasoning"].toString())
    val bare = EditableProviderModel(
      id = "m1",
      raw = el("""{"id":"m1","reasoning":{"efforts":[{"id":"low"}]}}""") as JsonObject,
    )
    assertFalse("reasoning" in editableModelToJson(bare))
  }

  @Test fun defaultEffortOutsideListIsDroppedFromBuiltModel() {
    val model = EditableProviderModel(
      id = "m1",
      reasoningEfforts = listOf(ReasoningEffortEdit("low")),
      reasoningDefault = "nope",
    )
    assertEquals(
      """{"id":"m1","reasoning":{"efforts":[{"id":"low"}]}}""",
      editableModelToJson(model).toString(),
    )
  }

  // -- validation -------------------------------------------------------------

  @Test fun validationRejectsBlankModelIdOnlyWhenModelsDirty() {
    val clean = baseDraft()
    assertNull(providerEditValidationError(clean, pendingKeyPresent = false))
    val blanked = clean.copy(models = listOf(EditableProviderModel(id = " ")))
    assertEquals("Each model needs an id.", providerEditValidationError(blanked, pendingKeyPresent = false))
    // Same blank id in the opened catalog but untouched -> not dirty -> allowed.
    val untouched = clean.copy(
      models = listOf(EditableProviderModel(id = "")),
      initialModels = listOf(EditableProviderModel(id = "")),
    )
    assertNull(providerEditValidationError(untouched, pendingKeyPresent = false))
  }

  @Test fun validationChecksReasoningRowsWhenModelsDirty() {
    fun draftWith(efforts: List<ReasoningEffortEdit>, default: String? = null) = baseDraft().copy(
      models = listOf(
        EditableProviderModel(id = "m1", reasoningEfforts = efforts, reasoningDefault = default),
      ),
    )
    assertNull(providerEditValidationError(draftWith(listOf(ReasoningEffortEdit("low"))), false))
    assertEquals(
      "Each reasoning effort needs an id.",
      providerEditValidationError(draftWith(listOf(ReasoningEffortEdit(" "))), false),
    )
    assertEquals(
      "Invalid reasoning effort id.",
      providerEditValidationError(draftWith(listOf(ReasoningEffortEdit("-bad"))), false),
    )
    assertEquals(
      "Invalid reasoning effort id.",
      providerEditValidationError(draftWith(listOf(ReasoningEffortEdit("a".repeat(65)))), false),
    )
    assertEquals(
      "Duplicate reasoning effort id.",
      providerEditValidationError(
        draftWith(listOf(ReasoningEffortEdit("low"), ReasoningEffortEdit("low"))), false,
      ),
    )
    assertEquals(
      "Reasoning efforts per model are limited to 12.",
      providerEditValidationError(
        draftWith((1..13).map { ReasoningEffortEdit("e$it") }), false,
      ),
    )
    assertEquals(
      "Default reasoning effort is not in the list.",
      providerEditValidationError(draftWith(listOf(ReasoningEffortEdit("low")), default = "high"), false),
    )
  }

  @Test fun validationRejectsPendingKeyWithoutRef() {
    val noRef = baseDraft().copy(keyRef = null)
    assertEquals(
      "API key cannot be saved for this provider.",
      providerEditValidationError(noRef, pendingKeyPresent = true),
    )
    assertNull(providerEditValidationError(noRef, pendingKeyPresent = false))
    assertNull(providerEditValidationError(baseDraft(), pendingKeyPresent = true))
  }

  // -- draft builder (buildProviderEditDrafts) --------------------------------

  @Test fun draftsJoinUserEffectiveRevisionAndKeyPresence() {
    val providers = parseLlmProviders(el("""
      {"providers":[
        {"provider":"deepseek","displayName":"DeepSeek","settingsNs":"llm-deepseek","settingsPath":[],"active":true},
        {"provider":"openai","settingsNs":"llm-pi-ai","settingsPath":["providers","openai"]},
        {"provider":"ghost","settingsNs":"llm-absent","settingsPath":[]}
      ]}
    """))
    val settings = parseSettingsDescribe(el("""
      {"writable":true,"hasDocument":true,"namespaces":[
        {"ns":"llm-deepseek","revision":11,"applies":"restart",
         "value":{"baseURL":"https://eff.example","api":"deepseek-api","models":[{"id":"eff-m"}]},
         "user":{"baseURL":"https://user.example","models":[{"id":"user-m","reasoningEfforts":["low"]}]}},
        {"ns":"llm-pi-ai","revision":5,
         "value":{"providers":{"openai":{"baseURL":"https://api.openai.com","models":["str-m",{"id":"obj-m","contextWindow":10}]}}}}
      ]}
    """))
    val drafts = buildProviderEditDrafts(
      providers, settings, mapOf("DEEPSEEK_API_KEY" to true, "OPENAI_API_KEY" to false),
    )
    // Provider without a namespace gets no draft (web cannot open its editor).
    assertEquals(listOf("deepseek", "openai"), drafts.map { it.provider })
    val deepseek = drafts[0]
    assertEquals(11L, deepseek.revision)
    assertEquals("restart", deepseek.applies)
    // Editor opens on user layer; userValues keep the user layer for the diff.
    assertEquals("https://user.example", deepseek.baseURL)
    assertEquals("https://user.example", deepseek.userValues.baseURL)
    // api falls back to effective for editing but user layer has none.
    assertEquals("deepseek-api", deepseek.api)
    assertNull(deepseek.userValues.api)
    assertEquals(listOf("user-m"), deepseek.models.map { it.id })
    assertEquals(listOf(ReasoningEffortEdit("low")), deepseek.models.single().reasoningEfforts)
    assertEquals("DEEPSEEK_API_KEY", deepseek.keyRef)
    assertEquals(true, deepseek.keyConfigured)

    val openai = drafts[1]
    assertEquals("https://api.openai.com", openai.baseURL)
    assertNull(openai.userValues.baseURL)
    assertNull(openai.userValues.models)
    // Effective catalog: string entries kept as id-only rows, objects preserved.
    assertEquals(listOf("str-m", "obj-m"), openai.models.map { it.id })
    assertEquals("""{"id":"obj-m","contextWindow":10}""", openai.models[1].raw.toString())
    assertEquals("OPENAI_API_KEY", openai.keyRef)
    assertEquals(false, openai.keyConfigured)
    assertEquals(openai.models, openai.initialModels)
  }

  @Test fun draftsDegradeOnMissingSettingsAndUnknownPresence() {
    val providers = parseLlmProviders(el("""
      {"providers":[{"provider":"p","settingsNs":"llm-pi-ai","settingsPath":["providers","p"]}]}
    """))
    val settings = parseSettingsDescribe(el("""
      {"namespaces":[{"ns":"llm-pi-ai","value":{"providers":{"p":{}}}}]}
    """))
    val drafts = buildProviderEditDrafts(providers, settings, null)
    val draft = drafts.single()
    assertNull(draft.revision)
    assertNull(draft.keyConfigured)
    assertEquals("P_API_KEY", draft.keyRef)
    assertTrue(draft.models.isEmpty())
    assertTrue(buildProviderEditDrafts(emptyList(), settings, null).isEmpty())
  }

  // -- parseEditableModels ------------------------------------------------------

  @Test fun parseEditableModelsReadsReasoningAndKeepsStringRows() {
    val models = parseEditableModels(el("""
      [{"id":"a","name":"A","reasoning":{"defaultEffort":"high","efforts":[{"id":"low"},{"id":"high","name":"High","description":"slow"}]}},
       {"id":"b","reasoningEfforts":["off",{"id":"on"}]},
       "c",
       {"name":"no-id"},
       42,
       null]
    """))
    assertEquals(listOf("a", "b", "c", ""), models.map { it.id })
    assertEquals(
      listOf(ReasoningEffortEdit("low"), ReasoningEffortEdit("high", "High", "slow")),
      models[0].reasoningEfforts,
    )
    assertEquals("high", models[0].reasoningDefault)
    assertEquals(
      listOf(ReasoningEffortEdit("off"), ReasoningEffortEdit("on")),
      models[1].reasoningEfforts,
    )
    assertEquals("A", models[0].name)
    assertNull(models[2].raw)
    assertTrue(parseEditableModels(null).isEmpty())
    assertTrue(parseEditableModels(el("""{}""")).isEmpty())
  }

  // -- credentials payloads -----------------------------------------------------

  @Test fun credentialsPayloadsTrimRefAndValue() {
    assertEquals(
      """{"ref":"OPENAI_API_KEY","value":"test-key-123"}""",
      credentialsSetPayload(" OPENAI_API_KEY ", " test-key-123 ").toString(),
    )
    assertEquals(
      """{"ref":"OPENAI_API_KEY"}""",
      credentialsUnsetPayload(" OPENAI_API_KEY ").toString(),
    )
  }

  // -- llm.discoverModels ---------------------------------------------------------

  @Test fun discoverParsesRecordedLiveShapeAndSkipsJunk() {
    val models = parseDiscoveredModels(el("""
      {"models":[
        {"id":"deepseek-flash","name":"DeepSeek V4.1 Flash","contextWindow":1000000,"maxTokens":384000,"inputModalities":["text","image"]},
        {"id":"deepseek-v4-pro","name":"DeepSeek V4 Pro","contextWindow":1000000,"maxTokens":384000,"inputModalities":["text"]},
        {"id":"deepseek-flash","name":"Dupe"},
        {"name":"no-id"},
        {"id":"  "},
        "junk",
        {"id":"bare"}
      ]}
    """))
    assertEquals(listOf("deepseek-flash", "deepseek-v4-pro", "bare"), models.map { it.id })
    assertEquals("DeepSeek V4.1 Flash", models[0].name)
    assertEquals(1000000L, models[0].contextWindow)
    assertEquals(384000L, models[0].maxTokens)
    assertEquals(listOf("text", "image"), models[0].inputModalities)
    assertNull(models[2].name)
    assertNull(models[2].contextWindow)
    assertTrue(models[2].inputModalities.isEmpty())
  }

  @Test fun discoverEmptyOnMalformedInput() {
    assertTrue(parseDiscoveredModels(null).isEmpty())
    assertTrue(parseDiscoveredModels(el("""{}""")).isEmpty())
    assertTrue(parseDiscoveredModels(el("""{"models":{}}""")).isEmpty())
    assertTrue(parseDiscoveredModels(el("""[]""")).isEmpty())
  }

  @Test fun discoverPayloadIncludesOnlyNonBlankOptionalFields() {
    assertEquals(
      """{"settingsNs":"llm-pi-ai","provider":"deepseek"}""",
      discoverModelsPayload("llm-pi-ai", "deepseek", null, null).toString(),
    )
    assertEquals(
      """{"settingsNs":"llm-pi-ai","provider":"opencode-go","baseURL":"https://opencode.ai/inference/go/v1","api":"openai-completions"}""",
      discoverModelsPayload(
        "llm-pi-ai", "opencode-go", "https://opencode.ai/inference/go/v1", "openai-completions",
      ).toString(),
    )
    // The unsaved key draft is never a discover field (by construction) and
    // blank optionals stay out of the payload.
    val payload = discoverModelsPayload("llm-deepseek", " ", null, null)
    assertEquals("""{"settingsNs":"llm-deepseek"}""", payload.toString())
    assertFalse("apiKey" in payload)
  }

  // -- phased save reporting -------------------------------------------------------

  @Test fun saveOutcomeSuccessSettingsFailureAndKeyOnlyFailure() {
    assertEquals(
      ModelSettingsSaveOutcome.SUCCESS,
      modelSettingsSaveOutcome(hasSettingsOps = true, settingsError = null, hasKeyAction = true, keyError = null),
    )
    assertEquals(
      ModelSettingsSaveOutcome.SUCCESS,
      modelSettingsSaveOutcome(hasSettingsOps = false, settingsError = null, hasKeyAction = false, keyError = null),
    )
    // Mutate failed: total failure whatever the key phase would have done.
    assertEquals(
      ModelSettingsSaveOutcome.SETTINGS_FAILED,
      modelSettingsSaveOutcome(hasSettingsOps = true, settingsError = "revision conflict", hasKeyAction = true, keyError = null),
    )
    // Key-only save failed: plain key failure, no settings committed.
    assertEquals(
      ModelSettingsSaveOutcome.KEY_FAILED,
      modelSettingsSaveOutcome(hasSettingsOps = false, settingsError = null, hasKeyAction = true, keyError = "denied"),
    )
  }

  @Test fun saveOutcomePartialWhenKeyFailsAfterCommittedSettings() {
    val outcome = modelSettingsSaveOutcome(
      hasSettingsOps = true, settingsError = null, hasKeyAction = true, keyError = "store unavailable",
    )
    assertEquals(ModelSettingsSaveOutcome.PARTIAL_KEY_FAILED, outcome)
    assertEquals(
      "Settings saved; key could not be saved: store unavailable",
      modelSettingsSaveMessage(outcome, null, "store unavailable"),
    )
    // Total-failure messages stay distinct and carry the host error as-is.
    assertEquals(
      "revision conflict",
      modelSettingsSaveMessage(ModelSettingsSaveOutcome.SETTINGS_FAILED, "revision conflict", null),
    )
    assertEquals(
      "Key could not be saved: denied",
      modelSettingsSaveMessage(ModelSettingsSaveOutcome.KEY_FAILED, null, "denied"),
    )
    assertEquals(
      "Provider settings saved.",
      modelSettingsSaveMessage(ModelSettingsSaveOutcome.SUCCESS, null, null),
    )
  }

  @Test fun addDiscoveredModelsAddsOnlySelectedUnknownIds() {
    val existing = listOf(EditableProviderModel(id = "known"))
    val discovered = listOf(
      DiscoveredModel(id = "known", name = "Known"),
      DiscoveredModel(id = "new-1", name = "New One", contextWindow = 128000L, maxTokens = 4096L),
      DiscoveredModel(id = "new-2"),
    )
    // Explicit selection only: empty selection adds nothing.
    assertEquals(existing, addDiscoveredModels(existing, discovered, emptySet()))
    val added = addDiscoveredModels(existing, discovered, setOf("known", "new-1"))
    assertEquals(listOf("known", "new-1"), added.map { it.id })
    assertEquals(
      """{"id":"new-1","name":"New One","contextWindow":128000,"maxTokens":4096}""",
      added[1].raw.toString(),
    )
    assertEquals("New One", added[1].name)
  }
}
