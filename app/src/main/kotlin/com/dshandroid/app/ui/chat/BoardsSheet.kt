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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.TaskBoard
import com.dshandroid.app.data.Team
import com.dshandroid.app.data.TeamsBoard
import com.dshandroid.app.data.Workspace

/**
 * Read-only task board + teams board (backlog B12). Workspace-scoped, with a
 * text/status filter for tasks; execution sessions and team captains open
 * through [onOpenSession]. Boards come from the host plugins
 * (/remote/api/task-board, /remote/api/teams) and stay read-only by design.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardsSheet(
  workspaces: List<Workspace>,
  selectedWorkspaceId: String?,
  taskBoard: TaskBoard?,
  teamsBoard: TeamsBoard?,
  loading: Boolean,
  error: String?,
  onSelectWorkspace: (String) -> Unit,
  onRefresh: () -> Unit,
  onOpenSession: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var tab by remember { mutableIntStateOf(0) }
  var query by remember { mutableStateOf("") }
  var showArchived by remember { mutableStateOf(false) }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.i18n_work_overview), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(stringResource(R.string.i18n_read_only_host_boards), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onRefresh, enabled = !loading) { Text(stringResource(R.string.common_refresh)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      }
      Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { tab = 0 }) { Text(if (tab == 0) stringResource(R.string.i18n_tab_tasks_selected) else stringResource(R.string.i18n_tasks)) }
        TextButton(onClick = { tab = 1 }) { Text(if (tab == 1) stringResource(R.string.i18n_tab_teams_selected) else stringResource(R.string.i18n_teams)) }
      }
      if (workspaces.isEmpty()) {
        Text(stringResource(R.string.i18n_register_a_workspace_first_boards_are_workspace_scoped), modifier = Modifier.padding(24.dp))
      } else {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(stringResource(R.string.i18n_workspace), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
          workspaces.take(8).forEach { ws ->
            val selected = ws.workspaceId == selectedWorkspaceId
            Text(
              (if (selected) "● " else "") + ws.path,
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.fillMaxWidth().clickable { onSelectWorkspace(ws.workspaceId) }.padding(vertical = 4.dp),
            )
          }
        }
      }
      if (loading) {
        Text(stringResource(R.string.i18n_loading_boards), modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 24.dp))
      }
      if (tab == 0) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          label = { Text(stringResource(R.string.i18n_search_tasks)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Row(modifier = Modifier.padding(horizontal = 16.dp)) {
          TextButton(onClick = { showArchived = !showArchived }) {
            Text(if (showArchived) stringResource(R.string.i18n_show_archived_selected) else stringResource(R.string.sessions_hide_archived))
          }
        }
        val board = taskBoard
        val tasks = board?.tasks.orEmpty().filter { task ->
          (showArchived || task.archivedAt == null) &&
            (query.isBlank() || task.title.contains(query, ignoreCase = true) ||
              task.description.contains(query, ignoreCase = true))
        }
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          if (board != null && !board.available) {
            item(key = "__unavailable__", contentType = "empty") {
              Text(stringResource(R.string.i18n_no_compatible_task_board_service_on_this_host), modifier = Modifier.padding(24.dp))
            }
          }
          items(tasks, key = { it.id }, contentType = { "task" }) { task ->
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
              Row {
                Text(task.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2)
                Text(
                  task.status + if (task.archivedAt != null) stringResource(R.string.i18n_archived_suffix) else "",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (task.description.isNotBlank()) {
                Text(task.description, style = MaterialTheme.typography.bodySmall, maxLines = 3)
              }
              val latestRunFmt = stringResource(R.string.i18n_latest_run)
              val scheduleFmt = stringResource(R.string.i18n_schedule_mode)
              val enabledSuffix = stringResource(R.string.i18n_enabled_suffix)
              val errorFmt = stringResource(R.string.i18n_error_prefix)
              val latest = listOfNotNull(
                task.latestResult?.let { latestRunFmt.format(it) },
                task.latestSummary?.take(120),
                task.scheduleMode?.let { scheduleFmt.format(it) + if (task.scheduleEnabled == true) enabledSuffix else "" },
                task.latestError?.take(120)?.let { errorFmt.format(it) },
              ).joinToString("\n")
              if (latest.isNotBlank()) {
                Text(latest, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              task.parentId?.let {
                Text(stringResource(R.string.i18n_parent_arg, it), style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
              }
              task.latestSessionId?.let { sid ->
                TextButton(onClick = { onOpenSession(sid) }) { Text(stringResource(R.string.i18n_open_execution_session)) }
              }
            }
          }
          if (!loading && board?.available == true && tasks.isEmpty()) {
            item(key = "__empty__", contentType = "empty") {
              Text(stringResource(R.string.i18n_no_matching_tasks), modifier = Modifier.padding(24.dp))
            }
          }
        }
      } else {
        val board = teamsBoard
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          if (board != null && !board.available) {
            item(key = "__unavailable__", contentType = "empty") {
              Text(
                if (board.code == "endpoint-missing") stringResource(R.string.i18n_teams_endpoint_missing)
                else stringResource(R.string.i18n_no_teams_service),
                modifier = Modifier.padding(24.dp),
              )
            }
          }
          items(board?.teams.orEmpty(), key = { it.teamId }, contentType = { "team" }) { team ->
            TeamCard(team = team, onOpenSession = onOpenSession)
          }
          if (!loading && board?.available == true && board.teams.isEmpty()) {
            item(key = "__empty__", contentType = "empty") {
              Text(stringResource(R.string.i18n_no_teams_in_this_workspace), modifier = Modifier.padding(24.dp))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TeamCard(team: Team, onOpenSession: (String) -> Unit) {
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
    Row {
      Text(team.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
      Text(
        when {
          team.halted -> stringResource(R.string.i18n_halted)
          team.phase != null -> team.phase
          else -> ""
        },
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    HorizontalDivider()
    Text(
      if (team.deliverable && team.deliveryOk == true) stringResource(R.string.i18n_team_counts_deliverable, team.members.size, team.tasks.size)
      else stringResource(R.string.i18n_team_counts_unconfirmed, team.members.size, team.tasks.size),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (team.blockers.isNotEmpty() || team.warnings.isNotEmpty()) {
      val blockedFmt = stringResource(R.string.i18n_blocked_prefix)
      val warningFmt = stringResource(R.string.i18n_warning_prefix)
      Text(
        (team.blockers.map { blockedFmt.format(it) } + team.warnings.map { warningFmt.format(it) }).joinToString("\n"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
      )
    }
    team.members.forEach { member ->
      Text(
        "· ${member.name}" + listOfNotNull(member.role.takeIf { it.isNotBlank() }, member.activity, member.status)
          .joinToString(" · ").let { if (it.isNotBlank()) " — $it" else "" },
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
      )
    }
    team.tasks.take(10).forEach { task ->
      Text(
        "· ${task.subject.ifBlank { task.id }} [${task.state}]",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
      )
    }
    team.captainSessionId?.let { sid ->
      TextButton(onClick = { onOpenSession(sid) }) { Text(stringResource(R.string.i18n_open_captain_session)) }
    }
  }
}
