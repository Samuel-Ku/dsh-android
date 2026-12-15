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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import com.dshandroid.app.data.AttentionEntry
import com.dshandroid.app.data.AttentionInbox
import com.dshandroid.app.data.AttentionKind
import com.dshandroid.app.ui.HostOverviewRow

/**
 * Attention inbox home (backlog B5): pending approvals/questions that need a
 * reply first, then running sessions. Built from the pure
 * `buildAttentionInbox` reducer; tapping an entry deep-links into its session.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttentionInboxSheet(
  inbox: AttentionInbox,
  onOpenSession: (String) -> Unit,
  onDismiss: () -> Unit,
  otherProfiles: List<ProfileRow> = emptyList(),
  onSwitchProfile: ((String) -> Unit)? = null,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.i18n_needs_attention), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            when {
              inbox.needsReplyCount > 0 -> stringResource(R.string.i18n_attention_waiting_running, inbox.needsReplyCount, inbox.running.size)
              inbox.running.isNotEmpty() -> stringResource(R.string.i18n_attention_running_nothing, inbox.running.size)
              else -> stringResource(R.string.i18n_attention_nothing)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }
      HorizontalDivider()
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        if (inbox.totalCount == 0) {
          item(key = "__empty__", contentType = "empty") {
            Text(stringResource(R.string.i18n_all_clear_no_pending_approvals_questions_or_running_sess),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
          }
        }
        item(key = "__approvals__", contentType = "header") {
          AttentionHeader(stringResource(R.string.i18n_attention_approvals_count, inbox.approvals.size))
        }
        items(inbox.approvals, key = { "a:${it.sessionId}:${it.detail}" }, contentType = { "approval" }) { entry ->
          AttentionRow(entry) { onOpenSession(entry.sessionId) }
        }
        item(key = "__questions__", contentType = "header") {
          AttentionHeader(stringResource(R.string.i18n_attention_questions_count, inbox.questions.size))
        }
        items(inbox.questions, key = { "q:${it.sessionId}:${it.detail}" }, contentType = { "question" }) { entry ->
          AttentionRow(entry) { onOpenSession(entry.sessionId) }
        }
        item(key = "__running__", contentType = "header") {
          AttentionHeader(stringResource(R.string.i18n_attention_running_count, inbox.running.size))
        }
        items(inbox.running, key = { "r:${it.sessionId}" }, contentType = { "running" }) { entry ->
          AttentionRow(entry) { onOpenSession(entry.sessionId) }
        }
        if (otherProfiles.isNotEmpty() && onSwitchProfile != null) {
          item(key = "__profiles__", contentType = "header") {
            AttentionHeader(stringResource(R.string.i18n_attention_other_hosts_count, otherProfiles.size))
          }
          items(otherProfiles, key = { "p:${it.id}" }, contentType = { "profile" }) { profile ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.fillMaxWidth().clickable { onSwitchProfile(profile.id) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(profile.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(profile.baseUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
              Text(stringResource(R.string.i18n_switch), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AttentionHeader(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    fontWeight = FontWeight.Bold,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
  )
}

@Composable
private fun AttentionRow(entry: AttentionEntry, onClick: () -> Unit) {
  val dot = when (entry.kind) {
    AttentionKind.APPROVAL -> "🛂 "
    AttentionKind.QUESTION -> "❓ "
    AttentionKind.RUNNING -> "● "
  }
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Text(dot, color = MaterialTheme.colorScheme.primary)
    Column(modifier = Modifier.weight(1f)) {
      Text(entry.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (entry.detail.isNotBlank()) {
        Text(entry.detail, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
    }
    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * Multi-host unified overview (backlog B18): every saved profile with its
 * live probe result (reachable/auth/latency/session count) and one-tap
 * switching. Pull-down switching on the sessions home opens this sheet via
 * the edge-swipe drawer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostsOverviewSheet(
  rows: List<HostOverviewRow>,
  loading: Boolean,
  onSwitch: (String) -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.i18n_hosts), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(stringResource(R.string.i18n_all_saved_gateways_with_live_probe_results),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        TextButton(onClick = onRefresh, enabled = !loading) { Text(if (loading) stringResource(R.string.i18n_probing) else stringResource(R.string.i18n_re_probe)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }
      HorizontalDivider()
      if (loading && rows.isEmpty()) {
        Text(stringResource(R.string.i18n_probing_hosts), modifier = Modifier.padding(24.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 24.dp))
      }
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        items(rows, key = { it.profileId }, contentType = { "host" }) { row ->
          HostRow(row = row, onSwitch = onSwitch)
        }
        if (!loading && rows.isEmpty()) {
          item(key = "__empty__", contentType = "empty") {
            Text(stringResource(R.string.i18n_no_saved_gateways_yet),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun HostRow(row: HostOverviewRow, onSwitch: (String) -> Unit) {
  val status = when {
    row.reachable && row.authOk ->
      if (row.latencyMs >= 0) stringResource(R.string.i18n_host_reachable_ms, row.latencyMs)
      else stringResource(R.string.i18n_host_reachable)
    row.reachable -> stringResource(R.string.i18n_host_reachable_auth_failed)
    else -> stringResource(R.string.i18n_host_unreachable)
  }
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth()
      .then(if (row.active) Modifier else Modifier.clickable { onSwitch(row.profileId) })
      .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        (if (row.active) "● " else "") + row.name,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(row.baseUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
      val sessionsCountText = if (row.sessionCount != null) stringResource(R.string.i18n_host_sessions_count, row.sessionCount) else null
      Text(
        listOfNotNull(status, sessionsCountText, row.error?.takeIf { row.reachable.not() })
          .joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = if (row.reachable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
      )
    }
    if (!row.active) Text(stringResource(R.string.i18n_switch), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    else Text(stringResource(R.string.models_active), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
