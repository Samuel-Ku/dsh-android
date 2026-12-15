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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One file waiting in the inbox, flattened for display in [FileInboxSheet].
 *
 * [sizeBytes] is formatted by the sheet (KB/MB); [phase] is the wire phase
 * string shown verbatim under the size when present. Terminal phases
 * (`complete`, `downloaded`, `expired`, `rejected`) are display-only: the
 * sheet shows no Receive/Reject actions for them.
 */
data class InboxRow(
  val id: String,
  val fileName: String,
  val sizeBytes: Long,
  val phase: String?,
)

/**
 * One recorded approval decision, flattened for display in
 * [ApprovalHistorySheet].
 *
 * [ts] is the decision time as epoch millis; [outcome] is the wire outcome
 * (`allowed-once`/`allowed`, `rejected`, or anything else, which renders
 * neutral). [detail] renders as small text under the row when present.
 */
data class ApprovalRow(
  val ts: Long,
  val sessionId: String,
  val kind: String,
  val toolName: String?,
  val outcome: String,
  val detail: String?,
)

/**
 * Bottom-sheet browser for files waiting in the inbox.
 *
 * Lists [rows] keyed by [InboxRow.id]; each row shows the file name, its
 * size formatted in KB/MB, and the phase label when one is present. Rows
 * whose phase is not terminal offer a primary Receive action and an
 * error-colored Reject action; terminal rows (complete / downloaded /
 * expired / rejected) show no actions.
 *
 * While [loading], the refresh and row actions are disabled: with no rows
 * yet a centered spinner replaces the list, otherwise a spinner row heads
 * the (stale) list. A non-blank [error] renders above the list in the error
 * color. With no rows and nothing loading, an empty-state line is shown.
 * The caller owns fetching the data and dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileInboxSheet(
  rows: List<InboxRow>,
  loading: Boolean,
  error: String?,
  onReceive: (InboxRow) -> Unit,
  onReject: (InboxRow) -> Unit,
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
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_file_inbox),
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
            Text(text = stringResource(R.string.i18n_loading_files),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        rows.isEmpty() -> {
          Text(text = stringResource(R.string.i18n_no_files_in_inbox),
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
            items(rows, key = { it.id }, contentType = { "inbox-file" }) { row ->
              InboxFileRowItem(row = row, loading = loading, onReceive = onReceive, onReject = onReject)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun InboxFileRowItem(
  row: InboxRow,
  loading: Boolean,
  onReceive: (InboxRow) -> Unit,
  onReject: (InboxRow) -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        text = row.fileName,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = formatFileSize(row.sizeBytes),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        row.phase?.takeIf { it.isNotBlank() }?.let { phase ->
          Text(
            text = " · ",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = phase,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    if (!isTerminalPhase(row.phase)) {
      Column(horizontalAlignment = Alignment.End) {
        Button(onClick = { onReceive(row) }, enabled = !loading) { Text(stringResource(R.string.i18n_receive)) }
        TextButton(
          onClick = { onReject(row) },
          enabled = !loading,
          colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
          Text(stringResource(R.string.i18n_reject))
        }
      }
    }
  }
}

/** Terminal inbox phases carry no actions: complete / downloaded / expired / rejected. */
private fun isTerminalPhase(phase: String?): Boolean {
  val normalized = phase?.trim()?.lowercase(Locale.US) ?: return false
  return normalized == "complete" ||
    normalized == "downloaded" ||
    normalized == "expired" ||
    normalized == "rejected"
}

private fun formatFileSize(sizeBytes: Long): String = when {
  sizeBytes < 1024 -> "$sizeBytes B"
  sizeBytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", sizeBytes / 1024.0)
  else -> String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
}

/**
 * Bottom-sheet audit trail of approval decisions.
 *
 * Lists [rows] newest-first (the caller supplies that order), keyed by
 * `"$ts-$index"` since timestamps alone need not be unique. Each row shows
 * the kind (plus tool name when present) as its title, the decision time
 * formatted `MM-dd HH:mm`, an outcome chip — primary for
 * `allowed-once`/`allowed`, error for `rejected`, neutral otherwise — and
 * the detail in small text when present. [onClear] is offered in the header
 * only while [rows] is non-empty; the caller owns clearing the history and
 * dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalHistorySheet(
  rows: List<ApprovalRow>,
  onClear: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val timeFormat = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_approval_history),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        if (rows.isNotEmpty()) {
          TextButton(onClick = onClear) { Text(stringResource(R.string.models_clear_btn)) }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }

      if (rows.isEmpty()) {
        Text(text = stringResource(R.string.i18n_no_approval_decisions_recorded_yet),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      } else {
        LazyColumn(
          Modifier.fillMaxWidth().heightIn(max = 520.dp),
          contentPadding = PaddingValues(bottom = 16.dp),
        ) {
          itemsIndexed(rows, key = { index, row -> "${row.ts}-$index" }) { _, row ->
            ApprovalRowItem(
              row = row,
              timeText = timeFormat.format(Date(row.ts)),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ApprovalRowItem(
  row: ApprovalRow,
  timeText: String,
) {
  val title = listOfNotNull(
    row.kind.takeIf { it.isNotBlank() },
    row.toolName?.takeIf { it.isNotBlank() },
  ).joinToString(" · ").ifBlank { row.kind }

  val normalizedOutcome = row.outcome.trim().lowercase(Locale.US)
  val chipContainerColor = when (normalizedOutcome) {
    "allowed-once", "allowed" -> MaterialTheme.colorScheme.primaryContainer
    "rejected" -> MaterialTheme.colorScheme.errorContainer
    else -> MaterialTheme.colorScheme.surfaceVariant
  }
  val chipTextColor = when (normalizedOutcome) {
    "allowed-once", "allowed" -> MaterialTheme.colorScheme.primary
    "rejected" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
  }

  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Row(
        Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = timeText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Surface(shape = RoundedCornerShape(50), color = chipContainerColor) {
          Text(
            text = row.outcome,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = chipTextColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
          )
        }
      }
      row.detail?.takeIf { it.isNotBlank() }?.let { detail ->
        Text(
          text = detail,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 2.dp),
        )
      }
    }
  }
}
