package com.dshandroid.app.ui.chat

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.ContextDetail
import com.dshandroid.app.data.ContextEventRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Read-only context-detail sheet (spec #20 ticket 18): the session's
 * compaction/prune/inject/model/mode events with token deltas, latest first.
 * A [stale] detail (revision mismatch after one refetch) is shown with a
 * warning rather than silently trusted. The caller owns loading via
 * `AppViewModel.loadContextDetail` and dismissing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextDetailSheet(
  detail: ContextDetail?,
  loading: Boolean,
  error: String?,
  stale: Boolean,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_context_details),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh, enabled = !loading) { Text("Refresh") }
        TextButton(onClick = onDismiss) { Text("Close") }
      }

      if (stale) {
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.context_detail_stale),
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      error?.takeIf { it.isNotBlank() }?.let { errorText ->
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      detail?.head?.let { head ->
        val parts = listOfNotNull(
          head.model?.takeIf { it.isNotBlank() },
          head.provider?.takeIf { it.isNotBlank() },
          head.totalTokens?.let { "$it tokens" },
          head.contextWindow?.let { "/ $it" },
        )
        if (parts.isNotEmpty()) {
          Text(
            text = parts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
          )
        }
      }

      when {
        loading && detail == null -> {
          Column(
            Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(
              text = "Loading context details…",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        detail == null -> {
          Text(
            text = "No context detail loaded.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }

        detail.events.isEmpty() -> {
          Text(
            text = "No compaction, pruning or injection records yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }

        else -> {
          val rows = remember(detail) { detail.events.asReversed() }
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
                  Text(
                    text = "Loading…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
            itemsIndexed(rows, key = { index, _ -> "ctx-$index" }, contentType = { _, _ -> "context-event" }) { _, row ->
              ContextEventItem(row = row)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ContextEventItem(row: ContextEventRow) {
  val timeText = remember(row.timeMs) { formatContextTime(row.timeMs) }
  val detailLine = listOfNotNull(
    row.name.takeIf { it.isNotBlank() },
    row.tokens?.let { "$it tokens" },
  ).joinToString(" · ")

  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = contextKindLabel(row.kind),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.weight(1f),
      )
      timeText?.let {
        Text(
          text = it,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    if (detailLine.isNotBlank()) {
      Text(
        text = detailLine,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

private fun contextKindLabel(kind: String): String = when (kind) {
  "compaction" -> "Compaction"
  "prune" -> "Pruning"
  "inject" -> "Inject"
  "model" -> "Model change"
  "mode" -> "Mode change"
  else -> kind
}

private fun formatContextTime(ms: Long?): String? =
  ms?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(it)) }
