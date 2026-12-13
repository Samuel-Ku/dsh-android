package com.dshandroid.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One diagnostics line, flattened for display in [DiagnosticsSheet].
 *
 * [ok] is the health verdict: `true` renders a primary dot, `false` an
 * error dot, and `null` (neutral) no dot.
 */
data class DiagRow(
  val label: String,
  val value: String,
  val ok: Boolean?,
)

/**
 * One saved gateway, flattened for display in [ProfilesSheet].
 *
 * [active] marks the currently selected gateway; the sheet also honours
 * the `activeId` it is handed, so either source alone is enough.
 */
data class ProfileRow(
  val id: String,
  val name: String,
  val baseUrl: String,
  val active: Boolean,
)

/**
 * Bottom sheet showing key-value diagnostics under [title].
 *
 * The header offers Refresh ([onRefresh]), Share ([onShare], disabled while
 * [rows] is empty), and Close ([onDismiss]). A non-blank [error] renders in
 * the error color above the list. Rows are keyed by [DiagRow.label]: the
 * label renders small in the variant color, the value below it in
 * bodyMedium semibold, preceded by a primary dot when [DiagRow.ok] is
 * `true`, an error dot when `false`, and no dot when `null`.
 *
 * While [loading] with no rows yet, a centered spinner replaces the list;
 * while loading with rows present, a plain "Updating…" line heads the
 * (stale) list. With no rows and nothing loading, an empty-state line
 * pointing at pull-to-refresh is shown. The caller owns fetching the
 * diagnostics, sharing them, and dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsSheet(
  title: String,
  rows: List<DiagRow>,
  loading: Boolean,
  error: String?,
  onRefresh: () -> Unit,
  onShare: () -> Unit,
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
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh) { Text("↻ Refresh") }
        TextButton(onClick = onShare, enabled = rows.isNotEmpty()) { Text("⤴ Share") }
        TextButton(onClick = onDismiss) { Text("✕ Close") }
      }

      error?.takeIf { it.isNotBlank() }?.let { errorText ->
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      when {
        loading && rows.isEmpty() -> {
          Column(
            Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            CircularProgressIndicator()
          }
        }

        rows.isEmpty() -> {
          Text(
            text = "No diagnostics yet — pull refresh.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }

        else -> {
          LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
          ) {
            if (loading) {
              item(key = "updating", contentType = "updating") {
                Text(
                  text = "Updating…",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
              }
            }
            items(rows, key = { it.label }, contentType = { "diagnostic" }) { row ->
              DiagnosticRowItem(row = row)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DiagnosticRowItem(row: DiagRow) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    when (row.ok) {
      true -> {
        Text(
          text = "●",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
      }
      false -> {
        Text(
          text = "●",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(10.dp))
      }
      null -> Unit
    }
    Column(Modifier.weight(1f)) {
      Text(
        text = row.label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = row.value,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/**
 * Bottom-sheet picker for the saved gateways ("profiles").
 *
 * The header offers Auto-select ([onAutoSelect], labelled "Auto-select
 * fastest", disabled while [autoSelecting] or when fewer than two profiles
 * exist, and relabelled "Probing…" while probing) and Close ([onDismiss]).
 * A non-blank [error] renders in the error color above the list.
 *
 * Rows are keyed by [ProfileRow.id] and show the name with the base URL in
 * small text below it. The active row (matched by [activeId] or
 * [ProfileRow.active]) is highlighted with the primaryContainer card color
 * and an "Active" chip. Inactive rows offer Switch ([onSwitch]);
 * Delete ([onDelete], in the error color) is offered only
 * when more than one profile exists and the row is not active. With no
 * profiles, an empty-state line is shown. The caller owns switching,
 * deleting, probing, and dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesSheet(
  profiles: List<ProfileRow>,
  activeId: String?,
  autoSelecting: Boolean,
  error: String?,
  onSwitch: (ProfileRow) -> Unit,
  onDelete: (ProfileRow) -> Unit,
  onAutoSelect: () -> Unit,
  onDismiss: () -> Unit,
  onEditRelay: ((ProfileRow) -> Unit)? = null,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_gateways),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(
          onClick = onAutoSelect,
          enabled = !autoSelecting && profiles.size >= 2,
        ) {
          Text(if (autoSelecting) "Probing…" else "Auto-select fastest")
        }
        TextButton(onClick = onDismiss) { Text("✕ Close") }
      }

      error?.takeIf { it.isNotBlank() }?.let { errorText ->
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      if (profiles.isEmpty()) {
        Text(
          text = "No saved gateways.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      } else {
        LazyColumn(
          Modifier.fillMaxWidth().heightIn(max = 520.dp),
          contentPadding = PaddingValues(bottom = 16.dp),
        ) {
          items(profiles, key = { it.id }, contentType = { "gateway" }) { profile ->
            val isActive = profile.active || profile.id == activeId
            ProfileRowItem(
              profile = profile,
              isActive = isActive,
              canDelete = !isActive && profiles.size > 1,
              onSwitch = onSwitch,
              onDelete = onDelete,
              onEditRelay = onEditRelay,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ProfileRowItem(
  profile: ProfileRow,
  isActive: Boolean,
  canDelete: Boolean,
  onSwitch: (ProfileRow) -> Unit,
  onDelete: (ProfileRow) -> Unit,
  onEditRelay: ((ProfileRow) -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (isActive) colors.primaryContainer else colors.surfaceVariant,
      contentColor = if (isActive) colors.onPrimaryContainer else colors.onSurfaceVariant,
    ),
  ) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(
          text = profile.name,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
          color = colors.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = profile.baseUrl,
          style = MaterialTheme.typography.bodySmall,
          color = if (isActive) {
            colors.onPrimaryContainer.copy(alpha = 0.75f)
          } else {
            colors.onSurfaceVariant
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (isActive) {
        ActiveChip()
      } else {
        TextButton(onClick = { onSwitch(profile) }) { Text("Switch") }
      }
      onEditRelay?.let { edit ->
        TextButton(onClick = { edit(profile) }) { Text("E2EE") }
      }
      if (canDelete) {
        TextButton(
          onClick = { onDelete(profile) },
          colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
        ) {
          Text("Delete")
        }
      }
    }
  }
}

@Composable
private fun ActiveChip() {
  val colors = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .background(colors.primary, CircleShape)
      .padding(horizontal = 8.dp, vertical = 2.dp),
  ) {
    Text(
      text = "Active",
      style = MaterialTheme.typography.labelSmall,
      color = colors.onPrimary,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}
