package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.PermissionCatalog
import com.dshandroid.app.data.QueueItem
import com.dshandroid.app.data.QueueSnapshot
import com.dshandroid.app.data.SessionCostInsights
import com.dshandroid.app.data.formatUsd
import com.dshandroid.app.data.isGatedPermissionPreset
import com.dshandroid.app.data.permissionPresetRows
import com.dshandroid.app.data.queueItemActionable
import com.dshandroid.app.data.queueItemEditable

@Composable
private fun SheetHeader(title: String, subtitle: String?, onDismiss: () -> Unit) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      subtitle?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
  }
}

// ---------------------------------------------------------------------------
// B4: permission presets
// ---------------------------------------------------------------------------

/**
 * Permission-preset selector (backlog B4). Rows come from the host catalog
 * (or the sandbox-mode fallback); `auto` / `danger-full-access` ask for an
 * explicit acknowledgement first, mirroring the web client. Applying a row
 * sends `/permission <value>` through the existing command path.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionPresetsSheet(
  catalog: PermissionCatalog?,
  currentValue: String?,
  loading: Boolean,
  error: String?,
  feedback: String?,
  onSelect: (String) -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var confirmValue by remember { mutableStateOf<String?>(null) }
  val rows = catalog?.let { permissionPresetRows(it) } ?: emptyList()
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      SheetHeader(
        title = stringResource(R.string.i18n_permission_preset),
        subtitle = if (currentValue != null) stringResource(R.string.i18n_current_value, currentValue) else stringResource(R.string.i18n_host_presets_subtitle),
        onDismiss = onDismiss,
      )
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      }
      feedback?.let {
        Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      }
      if (loading && rows.isEmpty()) {
        Text(stringResource(R.string.i18n_loading_presets), modifier = Modifier.padding(24.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 24.dp))
      }
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        items(rows, key = { it.value }, contentType = { "preset" }) { option ->
          val isCurrent = option.value == currentValue
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
              .clickable(enabled = !isCurrent && !loading) {
                if (isGatedPermissionPreset(option.value)) confirmValue = option.value else onSelect(option.value)
              }
              .padding(horizontal = 12.dp, vertical = 10.dp),
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                (if (isCurrent) "● " else "") + option.name + if (option.value == "auto") " · auto-review" else "",
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (option.description.isNotBlank()) {
                Text(option.description, style = MaterialTheme.typography.bodySmall, maxLines = 2)
              }
              if (isGatedPermissionPreset(option.value)) {
                Text(stringResource(R.string.i18n_runs_without_sandbox_confirmation_required), style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error)
              }
            }
            if (isCurrent) Text(stringResource(R.string.i18n_current), style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      Row(modifier = Modifier.padding(horizontal = 16.dp)) {
        TextButton(onClick = onRefresh, enabled = !loading) { Text(stringResource(R.string.i18n_refresh_catalog)) }
      }
    }
  }
  confirmValue?.let { value ->
    AlertDialog(
      onDismissRequest = { confirmValue = null },
      title = { Text(stringResource(R.string.i18n_enable_arg, value)) },
      text = {
        Text(
          if (value == "auto") "Auto-review lets the host approve tool calls automatically. Only enable it if you trust this session."
          else "This preset runs without a sandbox. The agent will have full access to this machine."
        )
      },
      confirmButton = {
        TextButton(onClick = { confirmValue = null; onSelect(value) }) { Text(stringResource(R.string.i18n_enable)) }
      },
      dismissButton = { TextButton(onClick = { confirmValue = null }) { Text(stringResource(R.string.common_cancel)) } },
    )
  }
}

// ---------------------------------------------------------------------------
// B8: prompt queue
// ---------------------------------------------------------------------------

/**
 * Host prompt-queue viewer/editor (backlog B8). Shows the queueState snapshot
 * (queued / steering / context rows) with per-item Edit (text-only), Remove,
 * and Steer actions, plus Steer-all. Writes go through updateQueue with the
 * snapshot's expectedContent guard; nothing here retries a failed write.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptQueueSheet(
  snapshot: QueueSnapshot?,
  loading: Boolean,
  error: String?,
  feedback: String?,
  onSteer: (QueueItem) -> Unit,
  onRemove: (QueueItem) -> Unit,
  onEdit: (QueueItem, String) -> Unit,
  onSteerAll: () -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var editing by remember { mutableStateOf<QueueItem?>(null) }
  var editText by remember { mutableStateOf("") }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      SheetHeader(
        title = stringResource(R.string.i18n_prompt_queue),
        subtitle = if (snapshot != null) {
          if (snapshot.running) stringResource(R.string.i18n_queue_pending_running, snapshot.items.size)
          else stringResource(R.string.i18n_queue_pending_idle, snapshot.items.size)
        } else stringResource(R.string.i18n_queue_subtitle_empty),
        onDismiss = onDismiss,
      )
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      }
      feedback?.let {
        Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      }
      if (loading && snapshot == null) {
        Text(stringResource(R.string.i18n_loading_queue), modifier = Modifier.padding(24.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 24.dp))
      }
      val items = snapshot?.items ?: emptyList()
      val queuedCount = items.count { it.placement == "queued" }
      Row(modifier = Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
          onClick = onSteerAll,
          enabled = !loading && queuedCount > 0 && snapshot?.running == true,
        ) { Text(stringResource(R.string.i18n_steer_all_queued)) }
        TextButton(onClick = onRefresh, enabled = !loading) { Text(stringResource(R.string.common_refresh)) }
      }
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        items(items, key = { it.id }, contentType = { it.placement }) { item ->
          QueueRow(
            item = item,
            enabled = !loading,
            onSteer = { onSteer(item) },
            onRemove = { onRemove(item) },
            onEdit = { editing = item; editText = item.text },
          )
        }
        if (!loading && items.isEmpty() && snapshot != null) {
          item(key = "__empty__", contentType = "empty") {
            Text(stringResource(R.string.i18n_the_host_queue_is_empty),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
          }
        }
      }
    }
  }
  editing?.let { item ->
    AlertDialog(
      onDismissRequest = { editing = null },
      title = { Text(stringResource(R.string.i18n_edit_queued_message)) },
      text = {
        OutlinedTextField(
          value = editText,
          onValueChange = { editText = it },
          label = { Text(stringResource(R.string.i18n_message)) },
          modifier = Modifier.fillMaxWidth(),
          maxLines = 6,
        )
      },
      confirmButton = {
        TextButton(
          onClick = { editing = null; onEdit(item, editText) },
          enabled = editText.isNotBlank(),
        ) { Text(stringResource(R.string.models_save_btn)) }
      },
      dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.common_cancel)) } },
    )
  }
}

@Composable
private fun QueueRow(
  item: QueueItem,
  enabled: Boolean,
  onSteer: () -> Unit,
  onRemove: () -> Unit,
  onEdit: () -> Unit,
) {
  val label = when (item.placement) {
    "queued" -> "Waiting for next turn"
    "steering" -> "Steered · awaiting injection"
    "context" -> "Pending host context"
    else -> item.placement
  }
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(item.text.ifBlank { stringResource(R.string.i18n_attachment_paren) }, style = MaterialTheme.typography.bodyMedium, maxLines = 4)
    if (queueItemActionable(item)) {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onEdit, enabled = enabled && queueItemEditable(item)) { Text(stringResource(R.string.models_edit_btn)) }
        TextButton(
          onClick = onRemove, enabled = enabled,
          colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.error,
          ),
        ) { Text(stringResource(R.string.i18n_remove)) }
        if (item.placement == "queued") {
          TextButton(onClick = onSteer, enabled = enabled) { Text(stringResource(R.string.i18n_steer_now)) }
        }
      }
      if (!queueItemEditable(item)) {
        Text(stringResource(R.string.i18n_attachments_can_t_be_preserved_by_a_host_edit), style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

// ---------------------------------------------------------------------------
// B11: session notes (device-local)
// ---------------------------------------------------------------------------

/** Editor for the device-local per-session note (backlog B11). Saves on dismiss-close via Save button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionNoteSheet(
  initialText: String,
  updatedAt: Long?,
  onSave: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var text by remember(initialText) { mutableStateOf(initialText) }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
      val savedNoteText = if (updatedAt != null) stringResource(R.string.i18n_note_saved, formatEpoch(updatedAt)) else null
      SheetHeader(
        title = stringResource(R.string.i18n_session_note),
        subtitle = listOfNotNull(
          stringResource(R.string.i18n_note_subtitle),
          savedNoteText,
        ).joinToString(" · "),
        onDismiss = onDismiss,
      )
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(stringResource(R.string.i18n_note_for_this_session)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        minLines = 4,
        maxLines = 10,
      )
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.End,
      ) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        Button(onClick = { onSave(text); onDismiss() }) { Text(stringResource(R.string.i18n_save_note)) }
      }
    }
  }
}

private fun formatEpoch(ms: Long): String =
  java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(ms))

// ---------------------------------------------------------------------------
// B20: per-session cost insights
// ---------------------------------------------------------------------------

/** Per-session cost sheet (backlog B20): session/today costs, balance, plan windows, 7-day ledger. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionCostSheet(
  cost: SessionCostInsights?,
  loading: Boolean,
  error: String?,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      SheetHeader(title = stringResource(R.string.i18n_session_cost), subtitle = stringResource(R.string.i18n_cost_subtitle), onDismiss = onDismiss)
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      }
      if (loading && cost == null) {
        Text(stringResource(R.string.i18n_loading_cost_insights), modifier = Modifier.padding(24.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 24.dp))
      }
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        when {
          cost == null && !loading -> Text(stringResource(R.string.i18n_no_cost_data_loaded))
          cost != null && !cost.available -> Text(stringResource(R.string.i18n_cost_data_is_unavailable_on_this_connection_no_dsh_cost))
          cost != null -> {
            CostMetric(stringResource(R.string.i18n_session_api_cost), cost.sessionApiCost?.let { formatUsd(it) } ?: stringResource(R.string.i18n_no_ledger_record))
            if (cost.sessionEquivalentCost != null && cost.sessionEquivalentCost != cost.sessionApiCost) {
              CostMetric(stringResource(R.string.i18n_session_plan_equivalent), formatUsd(cost.sessionEquivalentCost))
            }
            if (cost.subagentCount > 0) {
              CostMetric(stringResource(R.string.i18n_subagent_api_cost_count, cost.subagentCount), formatUsd(cost.subagentApiCost))
            }
            CostMetric(stringResource(R.string.i18n_today_api_cost), formatUsd(cost.todayApiCost))
            CostMetric(stringResource(R.string.i18n_today_plan_equivalent), formatUsd(cost.todayPlanEquivalent))
            cost.todayTotalTokens?.let { CostMetric(stringResource(R.string.i18n_today_tokens), it.toString()) }
            if (cost.balanceStatus == "ok" && cost.balanceTotal != null) {
              CostMetric(stringResource(R.string.i18n_account_balance), "${cost.balanceCurrency ?: "USD"} ${"%.2f".format(cost.balanceTotal)}")
            } else if (cost.balanceStatus != null) {
              CostMetric(stringResource(R.string.i18n_account_balance), stringResource(R.string.i18n_balance_unavailable, cost.balanceStatus))
            }
            if (cost.plans.isNotEmpty()) {
              HorizontalDivider()
              Text(stringResource(R.string.i18n_plan_quotas_used), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              cost.plans.forEach { plan ->
                Text(plan.name, fontWeight = FontWeight.SemiBold)
                if (plan.status != "ok") {
                  Text(plan.status ?: stringResource(R.string.i18n_unknown), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                plan.windows.forEach { window ->
                  val localTokensSuffix = if (window.localTokens != null) " · " + stringResource(R.string.i18n_local_tokens_count, window.localTokens) else ""
                  Text(
                    stringResource(R.string.i18n_cost_window, window.name, if (window.unlimited) stringResource(R.string.i18n_unlimited) else window.percent?.let { "%.1f%%".format(it) } ?: "—") + localTokensSuffix,
                    style = MaterialTheme.typography.bodySmall,
                  )
                }
              }
            }
            if (cost.history.isNotEmpty()) {
              HorizontalDivider()
              Text(stringResource(R.string.i18n_last_7_ledger_days), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              cost.history.forEach { day ->
                Text(
                  stringResource(R.string.i18n_cost_day_line, day.date, day.tokens?.toString() ?: "—", formatUsd(day.apiCost), formatUsd(day.planCost)),
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
              }
            }
            CostMetric(stringResource(R.string.i18n_source_assembled), cost.generatedAt?.let { formatEpoch(it) } ?: "—")
          }
        }
        Row {
          TextButton(onClick = onRefresh, enabled = !loading) { Text(stringResource(R.string.common_refresh)) }
          TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
      }
    }
  }
}

@Composable
private fun CostMetric(label: String, value: String) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    Text(value, fontWeight = FontWeight.SemiBold)
  }
}
