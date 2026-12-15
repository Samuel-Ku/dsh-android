package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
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
 * One subagent of the current session, flattened for display in
 * [SubagentsSheet].
 *
 * [activity] is the wire activity (`running`, `waiting`, `inactive`, or
 * anything else/null when unknown); [completed] marks a finished task and is
 * only meaningful together with an inactive activity. [mode] is the wire
 * mode (`one-shot`, `continuable`, or anything else/null when unknown).
 * [hasChildren] records whether the task spawned subagents of its own; the
 * sheet lists a flat level, so it is carried for the caller but not rendered.
 */
data class SubagentRow(
  val id: String,
  val label: String,
  val activity: String?,
  val completed: Boolean,
  val mode: String?,
  val hasChildren: Boolean,
)

/**
 * Bottom-sheet browser for the subagents spawned by the current session.
 *
 * Lists [rows] keyed by [SubagentRow.id]; each row shows the label (at most
 * two lines), a status line derived from the activity (Running / Waiting /
 * Completed for an inactive completed task / Inactive / Unknown), and, for
 * known modes, a mode line (One-shot task / Continuable task). Every row can
 * be opened; running rows can additionally be interrupted. [onRefresh]
 * reloads the list and [onDismiss] closes the sheet.
 *
 * While [loading], the refresh and row actions are disabled: with no rows
 * yet a centered spinner replaces the list, otherwise a spinner row heads
 * the (stale) list. A non-blank [error] renders above the list in the error
 * color. With no rows and nothing loading, an empty-state line is shown.
 * The caller owns loading the data and dismissing the sheet (typically in
 * response to [onOpen]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubagentsSheet(
  rows: List<SubagentRow>,
  loading: Boolean,
  error: String?,
  onInterrupt: (SubagentRow) -> Unit,
  onOpen: (SubagentRow) -> Unit,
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
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_subagents),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh, enabled = !loading) { Text(stringResource(R.string.common_refresh)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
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
            Spacer(Modifier.height(12.dp))
            Text(text = stringResource(R.string.i18n_loading_subagents),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        rows.isEmpty() -> {
          Text(text = stringResource(R.string.i18n_no_subagents_for_this_session),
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
              item(key = "loading", contentType = "loading") {
                Row(
                  Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  CircularProgressIndicator(Modifier.size(18.dp))
                  Spacer(Modifier.width(12.dp))
                  Text(text = stringResource(R.string.common_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
            items(rows, key = { it.id }, contentType = { "subagent" }) { row ->
              SubagentRowItem(row = row, loading = loading, onOpen = onOpen, onInterrupt = onInterrupt)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SubagentRowItem(
  row: SubagentRow,
  loading: Boolean,
  onOpen: (SubagentRow) -> Unit,
  onInterrupt: (SubagentRow) -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        text = row.label,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = statusLabel(row),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      modeLabel(row.mode)?.let { modeText ->
        Text(
          text = modeText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    TextButton(onClick = { onOpen(row) }, enabled = !loading) { Text(stringResource(R.string.i18n_open)) }
    if (row.activity == "running") {
      TextButton(
        onClick = { onInterrupt(row) },
        enabled = !loading,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
      ) {
        Text(stringResource(R.string.i18n_interrupt))
      }
    }
  }
}

@Composable
private fun statusLabel(row: SubagentRow): String = when {
  row.activity == "running" -> stringResource(R.string.i18n_running_word)
  row.activity == "waiting" -> stringResource(R.string.i18n_waiting)
  row.activity == "inactive" && row.completed -> stringResource(R.string.i18n_completed_word)
  row.activity == "inactive" -> stringResource(R.string.i18n_inactive)
  else -> stringResource(R.string.i18n_unknown_word)
}

@Composable
private fun modeLabel(mode: String?): String? = when (mode) {
  "one-shot" -> stringResource(R.string.i18n_one_shot_task)
  "continuable" -> stringResource(R.string.i18n_continuable_task)
  else -> null
}
