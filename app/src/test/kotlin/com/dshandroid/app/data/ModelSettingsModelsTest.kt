package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #15 (spec #20): recorded-shape tests for the read-only model
 * settings slice. Shapes mirror the live-verified gateway payloads
 * (docs/UPSTREAM-GAP-ANALYSIS.md, research.md #15) and the web client's
 * loadModelSettings join semantics (app.js): configured = namespace found
 * AND settingsPath resolves in its value; credential = presence only.
 */
class ModelSettingsModelsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private fun el(text: String): JsonElement = json.parseToJsonElement(text)

  // -- llm.providers ---------------------------------------------------------

  @Test fun providersParseRecordedShapeAndSkipMalformedRows() {
    val providers = parseLlmProviders(el("""
      {"providers":[
        {"provider":"deepseek","displayName":"DeepSeek","settingsNs":"llm-deepseek","settingsPath":[],"active":true},
        {"provider":"openai","settingsNs":"llm-pi-ai","settingsPath":["providers","openai"],"active":false,"declared":true},
        {"provider":"deepseek","displayName":"Dupe"},
        {"displayName":"no provider id"},
        {"provider":"  "},
        "junk",
        {"provider":"custom","settingsPath":["providers",42,null,"x"]}
      ]}
    """))
    assertEquals(listOf("deepseek", "openai", "custom"), providers.map { it.provider })
    assertEquals("DeepSeek", providers[0].displayName)
    assertTrue(providers[0].active)
    assertNull(providers[0].declared)
    // displayName falls back to the provider id.
    assertEquals("openai", providers[1].displayName)
    assertFalse(providers[1].active)
    assertEquals(true, providers[1].declared)
    assertEquals(listOf("providers", "openai"), providers[1].settingsPath)
    // Non-string path segments are dropped defensively.
    assertEquals(listOf("providers", "x"), providers[2].settingsPath)
    assertEquals("", providers[2].settingsNs)
  }

  @Test fun providersEmptyOnMalformedInput() {
    assertTrue(parseLlmProviders(null).isEmpty())
    assertTrue(parseLlmProviders(el("""{"providers":{}}""")).isEmpty())
    assertTrue(parseLlmProviders(el("""[]""")).isEmpty())
  }

  // -- settings.describe -----------------------------------------------------

  @Test fun settingsDescribeParsesNamespacesAndRevision() {
    val described = parseSettingsDescribe(el("""
      {"writable":true,"hasDocument":true,"namespaces":[
        {"ns":"llm-deepseek","revision":7,"applies":"live","schema":{},
         "value":{"baseURL":"https://api.deepseek.com","models":[{"id":"deepseek-chat"}]},
         "user":{"apiKeyEnv":"MY_KEY"},"base":{},"secrets":["MY_KEY"]},
        {"ns":"llm-pi-ai","revision":"3","value":{"providers":{"openai":{"baseURL":"https://api.openai.com"}}}},
        {"revision":1},
        "junk"
      ]}
    """))
    assertTrue(described.writable)
    assertTrue(described.hasDocument)
    assertEquals(listOf("llm-deepseek", "llm-pi-ai"), described.namespaces.map { it.ns })
    assertEquals(7L, described.namespaces[0].revision)
    assertEquals("live", described.namespaces[0].applies)
    // String revisions parse leniently.
    assertEquals(3L, described.namespaces[1].revision)
  }

  @Test fun settingsDescribeDefaultsOnMalformedInput() {
    val empty = SettingsDescribe(writable = false, hasDocument = false, namespaces = emptyList())
    assertEquals(empty, parseSettingsDescribe(null))
    assertEquals(empty, parseSettingsDescribe(el("""{"writable":"yes","namespaces":{}}""")))
  }

  // -- credentials.describe (presence only) ----------------------------------

  @Test fun credentialsParsePresenceOnlyAndDiscardValues() {
    val present = parseCredentialsDescribe(el("""
      {"credentials":{
        "DEEPSEEK_API_KEY":{"configured":true,"writable":true,"value":"sk-should-never-survive"},
        "OPENAI_API_KEY":{"configured":false,"value":"sk-also-dropped"},
        "BOOL_KEY":true,
        "EMPTY_KEY":{},
        "": {"configured":true}
      }}
    """))
    assertEquals(
      mapOf(
        "DEEPSEEK_API_KEY" to true,
        "OPENAI_API_KEY" to false,
        "BOOL_KEY" to true,
        "EMPTY_KEY" to false,
      ),
      present,
    )
  }

  @Test fun credentialsEmptyOnMalformedInput() {
    assertTrue(parseCredentialsDescribe(null).isEmpty())
    assertTrue(parseCredentialsDescribe(el("""{}""")).isEmpty())
    assertTrue(parseCredentialsDescribe(el("""{"credentials":[]}""")).isEmpty())
    assertTrue(parseCredentialsDescribe(el("""{"credentials":null}""")).isEmpty())
  }

  @Test fun credentialsPayloadDedupesTrimsAndDropsBlanks() {
    val payload = credentialsDescribePayload(listOf(" A_KEY ", "", "A_KEY", "B_KEY"))
    val refs = (payload["refs"] as kotlinx.serialization.json.JsonArray)
      .map { (it as JsonPrimitive).content }
    assertEquals(listOf("A_KEY", "B_KEY"), refs)
  }

  // -- join: configured semantics (web parity) -------------------------------

  private fun providersFixture(): List<LlmProvider> = parseLlmProviders(el("""
    {"providers":[
      {"provider":"deepseek","displayName":"DeepSeek","settingsNs":"llm-deepseek","settingsPath":[],"active":true},
      {"provider":"openai","displayName":"OpenAI","settingsNs":"llm-pi-ai","settingsPath":["providers","openai"],"active":true},
      {"provider":"missing-ns","settingsNs":"llm-absent","settingsPath":[],"active":false},
      {"provider":"not-there","settingsNs":"llm-pi-ai","settingsPath":["providers","anthropic"],"active":false}
    ]}
  """))

  private fun settingsFixture(): SettingsDescribe = parseSettingsDescribe(el("""
    {"writable":false,"hasDocument":true,"namespaces":[
      {"ns":"llm-deepseek","revision":11,"applies":"restart",
       "value":{"baseURL":"https://api.deepseek.com","api":"openai-completions",
                "models":[{"id":"deepseek-chat","name":"DeepSeek Chat"},{"id":"deepseek-reasoner"},"deepseek-chat",{"id":""},{"name":"no-id"},42]},
       "user":{"apiKeyEnv":"  DS_USER_KEY  "}},
      {"ns":"llm-pi-ai","revision":5,
       "value":{"providers":{"openai":{"baseURL":"https://api.openai.com","models":[{"id":"gpt-x"}]}}}}
    ]}
  """))

  @Test fun joinMarksConfiguredByNamespaceAndPathResolution() {
    val snapshot = buildModelSettingsSnapshot(
      providers = providersFixture(),
      settings = settingsFixture(),
      credentialsPresent = mapOf("DS_USER_KEY" to true, "OPENAI_API_KEY" to false),
    )
    assertFalse(snapshot.writable)
    assertTrue(snapshot.hasDocument)
    val rows = snapshot.rows.associateBy { it.provider }
    // Empty settingsPath + namespace present -> configured (web semantics).
    assertTrue(rows.getValue("deepseek").configured)
    // Path resolves inside namespace value -> configured.
    assertTrue(rows.getValue("openai").configured)
    // Namespace absent -> not configured even with an empty path.
    assertFalse(rows.getValue("missing-ns").configured)
    // Namespace present but path missing in value -> not configured.
    assertFalse(rows.getValue("not-there").configured)
  }

  @Test fun joinResolvesNullPathValueAsConfigured() {
    val providers = parseLlmProviders(el("""
      {"providers":[{"provider":"p","settingsNs":"ns","settingsPath":["a","b"]}]}
    """))
    val settings = parseSettingsDescribe(el("""
      {"namespaces":[{"ns":"ns","value":{"a":{"b":null}}}]}
    """))
    val row = buildModelSettingsSnapshot(providers, settings, null).rows.single()
    assertTrue(row.configured)
  }

  // -- join: credential keyRef derivation + presence -------------------------

  @Test fun joinDerivesKeyRefsLikeTheWebClient() {
    val snapshot = buildModelSettingsSnapshot(
      providers = providersFixture(),
      settings = settingsFixture(),
      credentialsPresent = mapOf("DS_USER_KEY" to true, "OPENAI_API_KEY" to false),
    )
    val rows = snapshot.rows.associateBy { it.provider }
    // User-level apiKeyEnv wins (trimmed) over the effective value.
    assertEquals("DS_USER_KEY", rows.getValue("deepseek").keyRef)
    assertEquals(true, rows.getValue("deepseek").credentialPresent)
    // llm-pi-ai fallback: <PROVIDER>_API_KEY, presence false from the map.
    assertEquals("OPENAI_API_KEY", rows.getValue("openai").keyRef)
    assertEquals(false, rows.getValue("openai").credentialPresent)
    // No namespace at all -> no keyRef, presence unknown.
    assertNull(rows.getValue("missing-ns").keyRef)
    assertNull(rows.getValue("missing-ns").credentialPresent)
  }

  @Test fun joinFallsBackToDeepseekKeyAndEffectiveApiKeyEnv() {
    val providers = parseLlmProviders(el("""
      {"providers":[
        {"provider":"deepseek","settingsNs":"llm-deepseek","settingsPath":[]},
        {"provider":"custom","settingsNs":"llm-custom","settingsPath":["cfg"]}
      ]}
    """))
    val settings = parseSettingsDescribe(el("""
      {"namespaces":[
        {"ns":"llm-deepseek","value":{}},
        {"ns":"llm-custom","value":{"cfg":{"apiKeyEnv":"EFFECTIVE_KEY"}}}
      ]}
    """))
    val rows = buildModelSettingsSnapshot(providers, settings, emptyMap()).rows.associateBy { it.provider }
    assertEquals("DEEPSEEK_API_KEY", rows.getValue("deepseek").keyRef)
    // Queried but absent from the presence map -> missing (false), not unknown.
    assertEquals(false, rows.getValue("deepseek").credentialPresent)
    assertEquals("EFFECTIVE_KEY", rows.getValue("custom").keyRef)
  }

  @Test fun joinCredentialUnknownWhenPresenceNotQueried() {
    val rows = buildModelSettingsSnapshot(providersFixture(), settingsFixture(), null).rows
    val deepseek = rows.first { it.provider == "deepseek" }
    assertEquals("DS_USER_KEY", deepseek.keyRef)
    assertNull(deepseek.credentialPresent)
  }

  @Test fun modelSettingsRefsAreDedupedInProviderOrder() {
    // Web parity: every llm-pi-ai row derives a ref, configured or not.
    assertEquals(
      listOf("DS_USER_KEY", "OPENAI_API_KEY", "NOT_THERE_API_KEY"),
      modelSettingsRefs(providersFixture(), settingsFixture()),
    )
    assertTrue(modelSettingsRefs(emptyList(), settingsFixture()).isEmpty())
  }

  // -- join: effective profile info ------------------------------------------

  @Test fun joinCarriesEffectiveProfileRevisionAndModels() {
    val snapshot = buildModelSettingsSnapshot(providersFixture(), settingsFixture(), emptyMap())
    val rows = snapshot.rows.associateBy { it.provider }
    val deepseek = rows.getValue("deepseek")
    assertTrue(deepseek.active)
    assertEquals(11L, deepseek.revision)
    assertEquals("restart", deepseek.applies)
    assertEquals("https://api.deepseek.com", deepseek.baseURL)
    assertEquals("openai-completions", deepseek.api)
    // Object models keep id+name; string models use the string as id;
    // duplicates, blanks and junk are dropped.
    assertEquals(
      listOf(
        ProviderModel("deepseek-chat", "DeepSeek Chat"),
        ProviderModel("deepseek-reasoner", null),
      ),
      deepseek.models,
    )
    val openai = rows.getValue("openai")
    assertEquals(5L, openai.revision)
    assertEquals("https://api.openai.com", openai.baseURL)
    assertEquals(listOf(ProviderModel("gpt-x", null)), openai.models)
  }

  @Test fun joinFallsBackToUserProfileWhenEffectiveMissing() {
    val providers = parseLlmProviders(el("""
      {"providers":[{"provider":"p","settingsNs":"ns","settingsPath":["cfg"]}]}
    """))
    val settings = parseSettingsDescribe(el("""
      {"namespaces":[{"ns":"ns","value":{"cfg":{}},"user":{"cfg":{"baseURL":"https://u.example","models":[{"id":"m1"}]}}}]}
    """))
    val row = buildModelSettingsSnapshot(providers, settings, emptyMap()).rows.single()
    assertEquals("https://u.example", row.baseURL)
    assertEquals(listOf(ProviderModel("m1", null)), row.models)
  }

  @Test fun joinDegradesPerRowOnPartialPayloads() {
    val snapshot = buildModelSettingsSnapshot(
      providers = providersFixture(),
      settings = SettingsDescribe(writable = false, hasDocument = false, namespaces = emptyList()),
      credentialsPresent = null,
    )
    assertEquals(4, snapshot.rows.size)
    assertTrue(snapshot.rows.none { it.configured })
    assertTrue(snapshot.rows.all { it.models.isEmpty() && it.revision == null })
    val empty = buildModelSettingsSnapshot(emptyList(), settingsFixture(), emptyMap())
    assertTrue(empty.rows.isEmpty())
  }
}
