package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One selectable model, flattened for display.
 *
 * [id] is the wire model id and [provider] its wire provider id — together
 * they form the `{provider, model}` pair `session.selectModel` requires.
 * [label] is the display name. [subtitle] carries the provider display name
 * (or an explicit description/provider field from the wire) when the payload
 * offered one distinct from [label]; it is display-only.
 */
data class ModelOption(
  val id: String,
  val label: String,
  val subtitle: String? = null,
  val provider: String? = null,
)

/**
 * Parsed view of a `session.models` response value: the flat model list, the
 * currently selected model id (and its provider id — the `{provider, model}`
 * pair `session.selectModel` requires), the reasoning-effort options that
 * apply to the selected model, and the currently selected effort (when
 * known).
 */
data class ParsedModels(
  val models: List<ModelOption>,
  val selectedId: String?,
  val efforts: List<String>,
  val selectedEffort: String?,
  val selectedProvider: String? = null,
)

// ---------------------------------------------------------------------------
// session.models parsing (defensive: plausible shapes, never throws)
// ---------------------------------------------------------------------------

/**
 * Parses a `session.models` response value into [ParsedModels].
 *
 * Model lists are accepted in the two shapes seen on the wire:
 * - grouped: `groups[]` of `{id, name, models[]}` (the real gateway shape;
 *   groups are flattened in wire order, provider = group id with the group
 *   `provider`/`name` as fallback, group name becomes the subtitle)
 * - flat: `models[]` of objects or bare id strings (provider from the model's
 *   own `provider`/`providerId` field when present)
 *
 * Model objects read id from `id`/`modelId`/`model`/`value`/`key` and label
 * from `name`/`label`/`title`/`displayName`, falling back to each other.
 * Duplicate model ids keep the first occurrence.
 *
 * The selected model is read from `current`/`selected`/`selection` (object
 * `{modelId|model|selectedModel|id, ...}` or a bare string), then
 * `modelSelection` (`selectedModelId`/`selectedModel`/`modelId`/`model`/`id`),
 * then top-level `selectedModelId`/`currentModelId`/`selectedModel`/`modelId`.
 * Its provider is read from `current.selected.provider`, `current.provider`,
 * or `modelSelection.provider`, falling back to the selected model's own
 * provider.
 *
 * Efforts come from the selected model's own `efforts`/`reasoningEfforts`
 * (or its `reasoning.efforts`), falling back to top-level/`current`/
 * `modelSelection` effort lists; entries may be strings or `{id|value|name}`
 * objects. The selected effort is read from `reasoningEffort`/`effort`/
 * `selectedEffort` (several spellings, on `current`, `modelSelection`, or the
 * top level), falling back to the selected model's `defaultEffort`.
 *
 * Anything unrecognized yields empty lists/nulls — this never throws.
 */
fun parseModelsPayload(value: JsonObject): ParsedModels = runCatching {
  val grouped = rawModelsFromGroups(value)
  val raw = (if (grouped.isNotEmpty()) grouped else rawModelsFromFlat(value))
    .distinctBy { it.option.id }
  val selectedId = selectedIdFrom(value)
  val selectedRaw = raw.firstOrNull { it.option.id == selectedId }
  val efforts = selectedRaw?.efforts?.takeIf { it.isNotEmpty() } ?: topLevelEfforts(value)
  val selectedEffort = selectedEffortFrom(value) ?: selectedRaw?.defaultEffort
  val selectedProvider = selectedProviderFrom(value) ?: selectedRaw?.option?.provider
  ParsedModels(
    models = raw.map { it.option },
    selectedId = selectedId,
    efforts = efforts,
    selectedEffort = selectedEffort,
    selectedProvider = selectedProvider,
  )
}.getOrDefault(
  ParsedModels(
    models = emptyList(),
    selectedId = null,
    efforts = emptyList(),
    selectedEffort = null,
    selectedProvider = null,
  ),
)

private data class RawModel(
  val option: ModelOption,
  val efforts: List<String>,
  val defaultEffort: String?,
)

private fun JsonObject.mpStr(vararg keys: String): String? =
  keys.firstNotNullOfOrNull { key ->
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.trim()
  }

private fun JsonObject.mpObj(vararg keys: String): JsonObject? =
  keys.firstNotNullOfOrNull { key -> this[key] as? JsonObject }

private fun JsonObject.mpArr(vararg keys: String): JsonArray? =
  keys.firstNotNullOfOrNull { key -> this[key] as? JsonArray }

private fun JsonElement?.mpText(): String? =
  (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/** Effort ids from a string/object array (`"low"`, `{id:"low"}`, `{name:"low"}`...). */
private fun effortIdsFrom(arr: JsonArray?): List<String> =
  arr.orEmpty().mapNotNull { el ->
    when (el) {
      is JsonPrimitive -> el.mpText()
      is JsonObject -> el.mpStr("id", "value", "name", "label", "effort")
      else -> null
    }
  }.distinct()

private fun rawModelFrom(el: JsonElement, providerId: String?, providerLabel: String?): RawModel? = when (el) {
  is JsonPrimitive -> el.mpText()?.let { id ->
    RawModel(
      option = ModelOption(
        id = id,
        label = id,
        subtitle = providerLabel?.takeIf { it != id },
        provider = providerId,
      ),
      efforts = emptyList(),
      defaultEffort = null,
    )
  }

  is JsonObject -> {
    val model = el.mpObj("model")?.takeIf { it.mpStr("id", "modelId", "model") != null } ?: el
    val labelCandidate = model.mpStr("name", "label", "title", "displayName")
    val id = model.mpStr("id", "modelId", "model", "value", "key") ?: labelCandidate ?: return null
    val label = labelCandidate ?: id
    val reasoning = model.mpObj("reasoning", "reasoningConfig", "reasoningOptions")
    val efforts = effortIdsFrom(model.mpArr("efforts", "reasoningEfforts", "effortOptions", "availableEfforts"))
      .ifEmpty { effortIdsFrom(reasoning?.mpArr("efforts", "options", "values", "availableEfforts")) }
    val defaultEffort = reasoning?.mpStr("defaultEffort", "default", "defaultReasoningEffort")
      ?: model.mpStr("defaultEffort", "defaultReasoningEffort")
    val subtitle = model.mpStr("subtitle", "description", "providerName", "provider")
      ?: providerLabel?.takeIf { it != label }
    val provider = model.mpStr("provider", "providerId") ?: providerId
    RawModel(
      option = ModelOption(id = id, label = label, subtitle = subtitle, provider = provider),
      efforts = efforts,
      defaultEffort = defaultEffort,
    )
  }

  else -> null
}

private fun rawModelsFromGroups(value: JsonObject): List<RawModel> {
  val groups = value.mpArr("groups", "providers") ?: return emptyList()
  val out = mutableListOf<RawModel>()
  for (groupEl in groups) {
    val group = groupEl as? JsonObject ?: continue
    val providerId = group.mpStr("id", "providerId", "provider")
      ?: group.mpStr("name", "label", "title")
    val providerLabel = group.mpStr("name", "label", "title") ?: providerId
    val models = group.mpArr("models", "items", "options") ?: continue
    for (modelEl in models) {
      rawModelFrom(modelEl, providerId, providerLabel)?.let { out += it }
    }
  }
  return out
}

private fun rawModelsFromFlat(value: JsonObject): List<RawModel> {
  val arr = value.mpArr("models", "availableModels", "options") ?: return emptyList()
  return arr.mapNotNull { el ->
    val providerLabel = (el as? JsonObject)?.mpStr("providerName", "provider")
    rawModelFrom(el, providerId = null, providerLabel = providerLabel)
  }
}

private fun selectedIdFrom(value: JsonObject): String? {
  val currentEl = value["current"] ?: value["selected"] ?: value["selection"] ?: value["currentSelection"]
  val fromCurrent = when (currentEl) {
    is JsonObject -> currentEl.mpStr("modelId", "selectedModelId", "model", "selectedModel", "id")
    else -> currentEl.mpText()
  }
  if (fromCurrent != null) return fromCurrent
  value.mpObj("modelSelection", "modelConfig", "selectedModelConfig")
    ?.mpStr("selectedModelId", "selectedModel", "modelId", "model", "id")
    ?.let { return it }
  return value.mpStr("selectedModelId", "currentModelId", "selectedModel", "modelId", "currentModel")
}

/** Selected provider id from `current.selected.provider`, `current.provider`, or `modelSelection.provider`. */
private fun selectedProviderFrom(value: JsonObject): String? {
  value.mpObj("current")?.mpObj("selected", "selection")
    ?.mpStr("provider", "providerId")?.let { return it }
  value.mpObj("current", "selected", "selection", "currentSelection")
    ?.mpStr("provider", "providerId", "selectedProvider")?.let { return it }
  value.mpObj("modelSelection", "modelConfig", "selectedModelConfig")
    ?.mpStr("provider", "providerId", "selectedProvider")?.let { return it }
  return value.mpStr("selectedProvider", "provider")
}

private fun selectedEffortFrom(value: JsonObject): String? {
  value.mpObj("current", "selected", "selection", "currentSelection")
    ?.mpStr("reasoningEffort", "selectedEffort", "effort", "reasoning_effort", "selected_effort")
    ?.let { return it }
  value.mpObj("modelSelection", "modelConfig", "selectedModelConfig")
    ?.mpStr("selectedEffort", "reasoningEffort", "effort", "reasoning_effort")
    ?.let { return it }
  return value.mpStr("selectedEffort", "reasoningEffort", "currentEffort", "effort", "reasoning_effort")
}

private fun topLevelEfforts(value: JsonObject): List<String> {
  effortIdsFrom(value.mpArr("efforts", "reasoningEfforts", "effortOptions", "availableEfforts", "reasoningEffortOptions"))
    .takeIf { it.isNotEmpty() }?.let { return it }
  effortIdsFrom(value.mpObj("reasoning", "reasoningConfig")?.mpArr("efforts", "options", "values"))
    .takeIf { it.isNotEmpty() }?.let { return it }
  effortIdsFrom(value.mpObj("current", "selected", "selection")?.mpArr("efforts", "reasoningEfforts", "effortOptions"))
    .takeIf { it.isNotEmpty() }?.let { return it }
  return effortIdsFrom(
    value.mpObj("modelSelection", "modelConfig")?.mpArr("efforts", "reasoningEfforts", "effortOptions"),
  )
}

// ---------------------------------------------------------------------------
// Picker sheet
// ---------------------------------------------------------------------------

/**
 * Bottom-sheet model picker.
 *
 * Tapping a model row calls [onSelect] with that model and the effort to
 * apply with it: an explicitly chosen effort chip, otherwise the parsed
 * selected effort when re-tapping the current model, otherwise `null` (let
 * the server pick its default for the new model). Tapping an effort chip
 * updates the local selection and, mirroring the web client, immediately
 * calls [onSelect] with the currently selected model and the new effort when
 * a current model is present in [parsed]. The caller owns dismissing the
 * sheet (typically in response to [onSelect]).
 *
 * Rows and chips are disabled while [loading]; a spinner shows while loading
 * (full-area when there are no models yet, a thin bar over a stale list when
 * refreshing), and [error] renders in the error color when non-blank.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
  parsed: ParsedModels,
  loading: Boolean,
  error: String?,
  onSelect: (ModelOption, String?) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var chosenEffort by remember(parsed) { mutableStateOf(parsed.selectedEffort) }
  var effortExplicitlyChosen by remember(parsed) { mutableStateOf(false) }

  fun effortForModel(model: ModelOption): String? = when {
    effortExplicitlyChosen -> chosenEffort
    model.id == parsed.selectedId -> parsed.selectedEffort
    else -> null
  }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = stringResource(R.string.i18n_select_model),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }

      if (loading && parsed.models.isNotEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
      }

      error?.takeIf { it.isNotBlank() }?.let { errorText ->
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      if (parsed.efforts.isNotEmpty()) {
        Text(text = stringResource(R.string.i18n_reasoning_effort),
          style = MaterialTheme.typography.labelLarge,
          modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp),
        )
        LazyRow(
          Modifier.fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(parsed.efforts, key = { it }) { effort ->
            FilterChip(
              selected = effort == chosenEffort,
              onClick = {
                if (!loading) {
                  chosenEffort = effort
                  effortExplicitlyChosen = true
                  parsed.models.firstOrNull { it.id == parsed.selectedId }
                    ?.let { current -> onSelect(current, effort) }
                }
              },
              enabled = !loading,
              label = { Text(effort.replaceFirstChar { it.uppercaseChar() }) },
            )
          }
        }
        HorizontalDivider()
      }

      when {
        loading && parsed.models.isEmpty() -> {
          Column(
            Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(text = stringResource(R.string.i18n_loading_models),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        parsed.models.isEmpty() -> {
          if (error.isNullOrBlank()) {
            Text(text = stringResource(R.string.i18n_no_models_available),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp),
            )
          }
        }

        else -> {
          LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
          ) {
            items(parsed.models, key = { it.id }) { model ->
              val selected = model.id == parsed.selectedId
              Row(
                Modifier
                  .fillMaxWidth()
                  .selectable(
                    selected = selected,
                    enabled = !loading,
                    role = Role.RadioButton,
                    onClick = { onSelect(model, effortForModel(model)) },
                  )
                  .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                RadioButton(selected = selected, onClick = null, enabled = !loading)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                  Text(
                    text = model.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                  )
                  model.subtitle?.let { subtitle ->
                    Text(
                      text = subtitle,
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
