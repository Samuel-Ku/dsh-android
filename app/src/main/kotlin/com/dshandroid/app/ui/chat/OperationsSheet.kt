package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One pending durable-write operation (a receipts-journal entry whose
 * outcome the gateway has not confirmed), flattened for display in
 * [OperationsSheet].
 *
 * [method] is the wire method name shown bold; [sessionId] renders as small
 * text when non-blank; [createdAt] is the write time as epoch millis, shown
 * as a relative age ("just now" / "3m ago" / "2h ago"); [phase] is the wire
 * phase string — `unknown` renders as "Unconfirmed", anything else verbatim;
 * [receiptMissing] marks a write with no receipt on the gateway, shown as
 * "No receipt on gateway".
 */
data class OpRow(
  val id: String,
  val method: String,
  val sessionId: String,
  val createdAt: Long,
  val phase: String,
  val receiptMissing: Boolean,
)

/**
 * Bottom-sheet browser for pending durable-write operations.
 *
 * Lists [rows] keyed by [OpRow.id]; each row shows the method in bold, the
 * session id in small text (hidden when blank), the age relative to sheet
 * open, the phase label, and the first 8 characters of the id in small
 * monospace. Every row offers a Check action; [checkingId] names the row
 * whose check is in flight (its button reads "Checking…" and is disabled).
 * Rows whose phase is `unknown` additionally offer an error-colored Dismiss
 * action.
 *
 * When [rows] is non-empty an explanation line warns that the writes may
 * already have been applied. With no rows, an empty-state line is shown.
 * The caller owns checking/dismissing operations, refreshing the list, and
 * dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationsSheet(
  rows: List<OpRow>,
  checkingId: String?,
  onCheck: (OpRow) -> Unit,
  onDismiss: (OpRow) -> Unit,
  onRefresh: () -> Unit,
  onDismissSheet: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val now = remember { System.currentTimeMillis() }

  ModalBottomSheet(onDismissRequest = onDismissSheet, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_pending_ops),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh) { Text(stringResource(R.string.i18n_refresh)) }
        TextButton(onClick = onDismissSheet) { Text(stringResource(R.string.i18n_close)) }
      }

      if (rows.isNotEmpty()) {
        Text(text = stringResource(R.string.i18n_these_writes_may_already_have_been_applied_check_before),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      if (rows.isEmpty()) {
        Text(text = stringResource(R.string.i18n_no_pending_operations),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      } else {
        LazyColumn(
          Modifier.fillMaxWidth().heightIn(max = 520.dp),
          contentPadding = PaddingValues(bottom = 16.dp),
        ) {
          items(rows, key = { it.id }, contentType = { "operation" }) { row ->
            OperationRowItem(
              row = row,
              ageText = formatAge(row.createdAt, now),
              checking = checkingId == row.id,
              onCheck = onCheck,
              onDismiss = onDismiss,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun OperationRowItem(
  row: OpRow,
  ageText: String,
  checking: Boolean,
  onCheck: (OpRow) -> Unit,
  onDismiss: (OpRow) -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        text = row.method,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (row.sessionId.isNotBlank()) {
        Text(
          text = row.sessionId,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = ageText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        phaseLabel(row.phase).takeIf { it.isNotBlank() }?.let { phaseText ->
          Text(
            text = " · ",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = phaseText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (row.receiptMissing) {
        Text(text = stringResource(R.string.i18n_no_receipt_on_gateway),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Text(
        text = row.id.take(8),
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    TextButton(onClick = { onCheck(row) }, enabled = !checking) {
      Text(if (checking) stringResource(R.string.i18n_checking) else stringResource(R.string.i18n_check))
    }
    if (row.phase == "unknown") {
      TextButton(
        onClick = { onDismiss(row) },
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
      ) {
        Text(stringResource(R.string.i18n_dismiss))
      }
    }
  }
}

@Composable
private fun phaseLabel(phase: String): String =
  if (phase == "unknown") stringResource(R.string.i18n_unconfirmed) else phase

@Composable
private fun formatAge(createdAt: Long, now: Long): String {
  val diffMillis = (now - createdAt).coerceAtLeast(0L)
  val minutes = diffMillis / 60_000L
  return when {
    minutes < 1L -> stringResource(R.string.i18n_just_now)
    minutes < 60L -> stringResource(R.string.i18n_minutes_ago, minutes)
    else -> stringResource(R.string.i18n_hours_ago, minutes / 60L)
  }
}
