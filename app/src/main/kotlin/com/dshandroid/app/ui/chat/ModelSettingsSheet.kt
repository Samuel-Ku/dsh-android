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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.ModelProviderRow
import com.dshandroid.app.data.ModelSettingsSnapshot

/**
 * Read-only "Models & providers" sheet (spec #20 ticket #15).
 *
 * Renders the joined snapshot from llm.providers + settings.describe +
 * credentials presence: display name, active badge, configured state, key
 * presence (Set / Missing / Unknown — never a credential value or even the
 * ref name), effective endpoint/protocol/models, and the namespace
 * revision + applies indicators. Editing stays desktop-side in this slice.
 *
 * [error] renders above the list; [loading] shows a spinner while there is
 * no snapshot yet. The caller owns fetching/refreshing and dismissing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSettingsSheet(
  snapshot: ModelSettingsSnapshot?,
  loading: Boolean,
  error: String?,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_models_providers),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh) { Text("↻ Refresh") }
        TextButton(onClick = onDismiss) { Text("✕ Close") }
      }

      error?.let { errorText ->
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      if (loading && snapshot == null) {
        Row(
          Modifier.fillMaxWidth().padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(Modifier.size(20.dp))
          Text(
            text = "Loading…",
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      } else if (snapshot == null || snapshot.rows.isEmpty()) {
        Text(
          text = if (loading) "Loading…" else "No providers reported by this host.",
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
      } else {
        Text(
          text = if (snapshot.writable) {
            "Read-only view — editing stays on the desktop."
          } else {
            "Read-only on this host."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(snapshot.rows, key = { it.provider }) { row ->
            ModelProviderRowCard(row)
          }
        }
      }
    }
  }
}

@Composable
private fun ModelProviderRowCard(row: ModelProviderRow) {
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
            text = "Active",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }
      Text(
        text = row.provider,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      ModelSettingLine("Configured", if (row.configured) "Yes" else "No")
      ModelSettingLine(
        "Key",
        when (row.credentialPresent) {
          true -> "Set"
          false -> "Missing"
          null -> if (row.keyRef != null) "Unknown" else "—"
        },
      )
      row.baseURL?.let { ModelSettingLine("Endpoint", it) }
      row.api?.let { ModelSettingLine("Protocol", it) }
      if (row.models.isNotEmpty()) {
        val shown = row.models.take(12).joinToString(", ") { model ->
          if (model.name != null) "${model.id} · ${model.name}" else model.id
        }
        val suffix = if (row.models.size > 12) " (+${row.models.size - 12} more)" else ""
        ModelSettingLine("Models", shown + suffix)
      }
      val meta = listOfNotNull(
        row.revision?.let { "rev $it" },
        row.applies?.let { "applies: $it" },
      )
      if (meta.isNotEmpty()) {
        ModelSettingLine("Settings", meta.joinToString(" · "))
      }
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
