package com.dshandroid.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R
import com.dshandroid.app.data.DiscoveredModel
import com.dshandroid.app.data.EditableProviderModel
import com.dshandroid.app.data.ModelProviderRow
import com.dshandroid.app.data.ModelSettingsSnapshot
import com.dshandroid.app.data.ProviderEditDraft
import com.dshandroid.app.data.ReasoningEffortEdit
import com.dshandroid.app.data.addDiscoveredModels
import com.dshandroid.app.data.buildProviderSettingsOps
import com.dshandroid.app.data.providerEditValidationError

/**
 * "Models & providers" sheet (spec #20 tickets #15 + #16).
 *
 * Renders the joined snapshot from llm.providers + settings.describe +
 * credentials presence: display name, active badge, configured state, key
 * presence (Set / Missing / Unknown — never a credential value or even the
 * ref name), effective endpoint/protocol/models, and the namespace
 * revision + applies indicators.
 *
 * For providers with an edit draft (namespace present) an Edit button opens
 * the editor (ticket #16): base URL / protocol / models+reasoning editing,
 * masked API-key entry (the typed key lives only in this composable's local
 * state until the confirmed save forwards it once to the ViewModel — it is
 * never rendered again, logged, or persisted; discovery deliberately does
 * not forward the unsaved draft), model discovery with
 * explicit-selection add, and a per-save confirmation dialog summarizing
 * the changed fields before anything is written. Revision conflicts come
 * back as [editError] hard errors; the editor stays open with its local
 * edits until dismissed.
 *
 * `settings.openDocument` ("open config on host") is deliberately omitted:
 * it has no phone-safe equivalent — it would make the host desktop open
 * its settings document (ticket #16 scope note).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSettingsSheet(
  snapshot: ModelSettingsSnapshot?,
  loading: Boolean,
  error: String?,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
  editDrafts: List<ProviderEditDraft> = emptyList(),
  saving: Boolean = false,
  editError: String? = null,
  editNotice: String? = null,
  discoveredModels: List<DiscoveredModel> = emptyList(),
  discoveredFor: String? = null,
  discoverBusy: Boolean = false,
  discoverError: String? = null,
  onDiscover: (ProviderEditDraft, String, String) -> Unit = { _, _, _ -> },
  onSaveEdit: (ProviderEditDraft, String?, Boolean) -> Unit = { _, _, _ -> },
  onClearDiscovered: () -> Unit = {},
  onClearEditFeedback: () -> Unit = {},
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var editingProvider by remember { mutableStateOf<String?>(null) }

  // A completed save closes the editor; the VM reloads the snapshot behind it.
  LaunchedEffect(editNotice) {
    if (editNotice != null) {
      editingProvider = null
      onClearEditFeedback()
    }
  }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.sheet_models_providers),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh) { Text(stringResource(R.string.common_refresh)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }

      SheetErrorText(error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

      if (loading && snapshot == null) {
        Row(
          Modifier.fillMaxWidth().padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(Modifier.size(20.dp))
          Text(
            text = stringResource(R.string.common_loading),
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      } else if (snapshot == null || snapshot.rows.isEmpty()) {
        Text(
          text = if (loading) stringResource(R.string.common_loading) else stringResource(R.string.models_no_providers),
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
      } else {
        Text(
          text = stringResource(
            if (snapshot.writable) R.string.models_edit_intro else R.string.models_read_only,
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        val draftsByProvider = editDrafts.associateBy { it.provider }
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(snapshot.rows, key = { it.provider }) { row ->
            val draft = draftsByProvider[row.provider]
            ModelProviderRowCard(
              row = row,
              onEdit = draft?.let {
                {
                  onClearEditFeedback()
                  onClearDiscovered()
                  editingProvider = row.provider
                }
              },
            ) {
              if (editingProvider == row.provider) draft?.let { currentDraft ->
                ModelProviderEditor(
                  draft = currentDraft,
                  writable = snapshot.writable,
                  saving = saving,
                  editError = editError,
                  discoveredModels = if (discoveredFor == row.provider) discoveredModels else emptyList(),
                  discoverBusy = discoverBusy && discoveredFor == row.provider,
                  discoverError = if (discoveredFor == row.provider) discoverError else null,
                  onDiscover = { baseURL, api ->
                    onDiscover(currentDraft, baseURL, api)
                  },
                  onSave = { edited, keyDraft, clearKey -> onSaveEdit(edited, keyDraft, clearKey) },
                  onConsumeDiscovered = onClearDiscovered,
                  onClose = {
                    editingProvider = null
                    onClearDiscovered()
                    onClearEditFeedback()
                  },
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ModelProviderRowCard(
  row: ModelProviderRow,
  onEdit: (() -> Unit)? = null,
  editor: @Composable () -> Unit = {},
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = row.displayName,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        if (row.active) {
          Text(
            text = stringResource(R.string.models_active),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        if (onEdit != null) {
          TextButton(onClick = onEdit) { Text(stringResource(R.string.models_edit_btn)) }
        }
      }
      Text(
        text = row.provider,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      ModelSettingLine(stringResource(R.string.models_configured), if (row.configured) stringResource(R.string.models_yes) else stringResource(R.string.models_no))
      ModelSettingLine(
        stringResource(R.string.models_key_label),
        when (row.credentialPresent) {
          true -> stringResource(R.string.models_key_set)
          false -> stringResource(R.string.models_key_missing)
          null -> if (row.keyRef != null) stringResource(R.string.models_key_unknown) else "—"
        },
      )
      row.baseURL?.let { ModelSettingLine(stringResource(R.string.models_endpoint_label), it) }
      row.api?.let { ModelSettingLine(stringResource(R.string.models_protocol_label), it) }
      if (row.models.isNotEmpty()) {
        val shown = row.models.take(12).joinToString(", ") { model ->
          if (model.name != null) "${model.id} · ${model.name}" else model.id
        }
        val suffix = if (row.models.size > 12) stringResource(R.string.models_more_suffix, row.models.size - 12) else ""
        ModelSettingLine(stringResource(R.string.models_label), shown + suffix)
      }
      val meta = listOfNotNull(
        row.revision?.let { rev -> stringResource(R.string.models_rev_format, rev) },
        row.applies?.let { applies -> stringResource(R.string.models_applies_format, applies) },
      )
      if (meta.isNotEmpty()) {
        ModelSettingLine(stringResource(R.string.models_settings_label), meta.joinToString(" · "))
      }
      editor()
    }
  }
}

@Composable
private fun ModelSettingLine(label: String, value: String) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

/**
 * Provider editor (ticket #16). All edits — including the masked API-key
 * draft — live in local composable state and are disposed when the editor
 * closes; only the confirmed save forwards them (key once, to
 * credentials.set via callbacks; discovery never forwards the key draft).
 */
@Composable
private fun ModelProviderEditor(
  draft: ProviderEditDraft,
  writable: Boolean,
  saving: Boolean,
  editError: String?,
  discoveredModels: List<DiscoveredModel>,
  discoverBusy: Boolean,
  discoverError: String?,
  onDiscover: (baseURL: String, api: String) -> Unit,
  onSave: (draft: ProviderEditDraft, keyDraft: String?, clearKey: Boolean) -> Unit,
  onConsumeDiscovered: () -> Unit,
  onClose: () -> Unit,
) {
  var baseURL by remember(draft.provider) { mutableStateOf(draft.baseURL) }
  var api by remember(draft.provider) { mutableStateOf(draft.api) }
  var keyDraft by remember(draft.provider) { mutableStateOf("") }
  var clearKey by remember(draft.provider) { mutableStateOf(false) }
  var models by remember(draft.provider) { mutableStateOf(draft.models) }
  var localError by remember(draft.provider) { mutableStateOf<String?>(null) }
  var confirmOpen by remember(draft.provider) { mutableStateOf(false) }
  var selectedDiscovered by remember(draft.provider, discoveredModels) {
    mutableStateOf<Set<String>>(emptySet())
  }

  val readOnly = !writable || saving
  val readOnlyText = stringResource(R.string.models_read_only)
  fun editedDraft(): ProviderEditDraft = draft.copy(baseURL = baseURL, api = api, models = models)
  val pendingKeyPresent = keyDraft.isNotBlank()
  val clearKeyEffective = !pendingKeyPresent && clearKey && draft.keyConfigured == true

  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = stringResource(R.string.models_edit_title, draft.displayName),
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
    )
    if (!writable) {
      Text(
        text = stringResource(R.string.models_read_only),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    // API key: masked entry only; a stored key is never shown.
    OutlinedTextField(
      value = keyDraft,
      onValueChange = {
        keyDraft = it
        if (it.isNotEmpty()) clearKey = false
      },
      label = {
        Text(
          stringResource(
            if (draft.keyConfigured == true) R.string.models_api_key_label_stored else R.string.models_api_key_label,
          ),
        )
      },
      visualTransformation = PasswordVisualTransformation(),
      singleLine = true,
      enabled = !readOnly,
      modifier = Modifier.fillMaxWidth(),
    )
    if (draft.keyConfigured == true && !readOnly) {
      TextButton(onClick = { keyDraft = ""; clearKey = true }) { Text(stringResource(R.string.models_clear_key_btn)) }
    }
    if (clearKeyEffective) {
      Text(
        text = stringResource(R.string.models_key_will_clear),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    OutlinedTextField(
      value = baseURL,
      onValueChange = { baseURL = it },
      label = { Text(stringResource(R.string.models_base_url_label)) },
      singleLine = true,
      enabled = !readOnly,
      modifier = Modifier.fillMaxWidth(),
    )
    // Web parity: the protocol field is shown only when the provider has one.
    if (draft.initialApi.isNotEmpty()) {
      OutlinedTextField(
        value = api,
        onValueChange = { api = it },
        label = { Text(stringResource(R.string.models_api_label)) },
        singleLine = true,
        enabled = !readOnly,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    // Model catalog with per-model reasoning efforts.
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = stringResource(R.string.models_label),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.weight(1f),
      )
      TextButton(
        onClick = { onDiscover(baseURL, api) },
        enabled = !readOnly && !discoverBusy,
      ) { Text(stringResource(if (discoverBusy) R.string.models_fetching else R.string.models_fetch_btn)) }
      TextButton(
        onClick = { models = models + EditableProviderModel(id = "") },
        enabled = !readOnly,
      ) { Text(stringResource(R.string.models_add_model)) }
    }
    if (discoverBusy) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp))
        Text(stringResource(R.string.models_discovering), style = MaterialTheme.typography.bodySmall)
      }
    }
    SheetErrorText(discoverError)
    if (discoveredModels.isNotEmpty()) {
      Text(
        text = stringResource(R.string.models_discovered_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
      ) {
        for (candidate in discoveredModels) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
              checked = candidate.id in selectedDiscovered,
              onCheckedChange = { checked ->
                selectedDiscovered = if (checked) {
                  selectedDiscovered + candidate.id
                } else {
                  selectedDiscovered - candidate.id
                }
              },
              enabled = !readOnly,
            )
            Text(
              text = if (candidate.name != null) "${candidate.id} · ${candidate.name}" else candidate.id,
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      }
      TextButton(
        onClick = {
          models = addDiscoveredModels(models, discoveredModels, selectedDiscovered)
          selectedDiscovered = emptySet()
          onConsumeDiscovered()
        },
        enabled = !readOnly && selectedDiscovered.isNotEmpty(),
      ) { Text(stringResource(R.string.models_add_selected, selectedDiscovered.size)) }
    }

    if (models.isEmpty()) {
      Text(
        text = stringResource(R.string.models_no_models_profile),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    models.forEachIndexed { index, model ->
      ModelCatalogRowEditor(
        model = model,
        enabled = !readOnly,
        onModelChange = { updated ->
          models = models.mapIndexed { i, current -> if (i == index) updated else current }
        },
        onRemove = { models = models.filterIndexed { i, _ -> i != index } },
      )
    }

    SheetErrorText(editError ?: localError)

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = stringResource(
          if (draft.applies == "restart") R.string.models_applies_restart_short else R.string.models_applies_live_short,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      if (saving) CircularProgressIndicator(Modifier.size(16.dp))
      TextButton(onClick = onClose, enabled = !saving) { Text(stringResource(R.string.common_cancel)) }
      TextButton(
        onClick = {
          val edited = editedDraft()
          val validation = when {
            !writable -> readOnlyText
            else -> providerEditValidationError(edited, pendingKeyPresent)
          }
          val ops = if (validation == null) buildProviderSettingsOps(edited, pendingKeyPresent) else emptyList()
          when {
            validation != null -> localError = validation
            ops.isEmpty() && !pendingKeyPresent && !clearKeyEffective -> onClose()
            else -> {
              localError = null
              confirmOpen = true
            }
          }
        },
        enabled = !readOnly,
      ) { Text(stringResource(if (saving) R.string.models_saving else R.string.models_save_btn)) }
    }
  }

  if (confirmOpen) {
    val edited = editedDraft()
    val changedFields = buildProviderSettingsOps(edited, pendingKeyPresent).map { it.path.last() }
    AlertDialog(
      onDismissRequest = { confirmOpen = false },
      title = { Text(stringResource(R.string.models_save_confirm_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(stringResource(R.string.models_provider_line, draft.displayName, draft.provider))
          if (changedFields.isNotEmpty()) {
            Text(stringResource(R.string.models_changed_format, changedFields.joinToString(", ")))
          }
          when {
            pendingKeyPresent -> Text(stringResource(R.string.models_confirm_key_set))
            clearKeyEffective -> Text(stringResource(R.string.models_confirm_key_clear))
          }
          Text(
            stringResource(
              if (draft.applies == "restart") R.string.models_confirm_restart else R.string.models_confirm_live,
            ),
          )
          draft.revision?.let { rev -> Text(stringResource(R.string.models_settings_revision_format, rev)) }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            confirmOpen = false
            onSave(edited, keyDraft, clearKey)
          },
        ) { Text(stringResource(R.string.models_save_btn)) }
      },
      dismissButton = {
        TextButton(onClick = { confirmOpen = false }) { Text(stringResource(R.string.common_cancel)) }
      },
    )
  }
}

@Composable
private fun ModelCatalogRowEditor(
  model: EditableProviderModel,
  enabled: Boolean,
  onModelChange: (EditableProviderModel) -> Unit,
  onRemove: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      OutlinedTextField(
        value = model.id,
        onValueChange = { onModelChange(model.copy(id = it)) },
        label = { Text(stringResource(R.string.models_model_id_label)) },
        singleLine = true,
        enabled = enabled,
        modifier = Modifier.weight(1f),
      )
      OutlinedTextField(
        value = model.name.orEmpty(),
        onValueChange = { onModelChange(model.copy(name = it)) },
        label = { Text(stringResource(R.string.models_name_label)) },
        singleLine = true,
        enabled = enabled,
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onRemove, enabled = enabled) { Text("×") }
    }

    // Reasoning efforts for this model.
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = stringResource(R.string.models_reasoning_label),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      TextButton(
        onClick = {
          onModelChange(model.copy(reasoningEfforts = model.reasoningEfforts + ReasoningEffortEdit(id = "")))
        },
        enabled = enabled && model.reasoningEfforts.size < 12,
      ) { Text(stringResource(R.string.models_add_effort)) }
      if (model.reasoningEfforts.isNotEmpty()) {
        TextButton(
          onClick = { onModelChange(model.copy(reasoningEfforts = emptyList(), reasoningDefault = null)) },
          enabled = enabled,
        ) { Text(stringResource(R.string.models_clear_btn)) }
      }
    }
    model.reasoningEfforts.forEachIndexed { effortIndex, effort ->
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          OutlinedTextField(
            value = effort.id,
            onValueChange = { value ->
              onModelChange(
                model.copy(
                  reasoningEfforts = model.reasoningEfforts.mapIndexed { i, current ->
                    if (i == effortIndex) current.copy(id = value) else current
                  },
                ),
              )
            },
            label = { Text(stringResource(R.string.models_effort_id_label)) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.weight(1f),
          )
          OutlinedTextField(
            value = effort.name,
            onValueChange = { value ->
              onModelChange(
                model.copy(
                  reasoningEfforts = model.reasoningEfforts.mapIndexed { i, current ->
                    if (i == effortIndex) current.copy(name = value) else current
                  },
                ),
              )
            },
            label = { Text(stringResource(R.string.models_name_label)) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = {
              onModelChange(
                model.copy(
                  reasoningEfforts = model.reasoningEfforts.filterIndexed { i, _ -> i != effortIndex },
                  reasoningDefault = model.reasoningDefault?.takeIf { it != effort.id },
                ),
              )
            },
            enabled = enabled,
          ) { Text("×") }
        }
        OutlinedTextField(
          value = effort.description,
          onValueChange = { value ->
            onModelChange(
              model.copy(
                reasoningEfforts = model.reasoningEfforts.mapIndexed { i, current ->
                  if (i == effortIndex) current.copy(description = value) else current
                },
              ),
            )
          },
          label = { Text(stringResource(R.string.models_description_label)) },
          singleLine = true,
          enabled = enabled,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
    if (model.reasoningEfforts.isNotEmpty()) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = stringResource(R.string.models_default_label),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
          onClick = { onModelChange(model.copy(reasoningDefault = null)) },
          enabled = enabled,
        ) {
          Text(
            if (model.reasoningDefault.isNullOrBlank()) "● " + stringResource(R.string.models_reasoning_none_short) else stringResource(R.string.models_reasoning_none_short),
            style = MaterialTheme.typography.bodySmall,
          )
        }
        for (effort in model.reasoningEfforts) {
          val label = effort.id.trim()
          TextButton(
            onClick = { onModelChange(model.copy(reasoningDefault = label)) },
            enabled = enabled && label.isNotEmpty(),
          ) {
            Text(
              if (model.reasoningDefault == label) "● $label" else label.ifEmpty { "?" },
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      }
    }
  }
}
