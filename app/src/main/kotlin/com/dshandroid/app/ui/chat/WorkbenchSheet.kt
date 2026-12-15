package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.SessionSummary
import com.dshandroid.app.data.WorkbenchBinding
import com.dshandroid.app.data.Workspace
import com.dshandroid.app.data.cache.WorkbenchOrder
import com.dshandroid.app.data.orderedByIds
import com.dshandroid.app.data.workbenchProjects

/**
 * Workbench (backlog B17): the bound root folder with its project workspaces
 * expanded to sessions. Bind/unbind goes to the gateway; project and session
 * order is the client-local, profile-scoped order store (move up/down),
 * mirroring the desktop workbench's local reorder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkbenchSheet(
  binding: WorkbenchBinding?,
  workspaces: List<Workspace>,
  sessions: List<SessionSummary>,
  archivedIds: Set<String>,
  order: WorkbenchOrder,
  loading: Boolean,
  error: String?,
  onBind: (String) -> Unit,
  onUnbind: () -> Unit,
  onSetOrder: (WorkbenchOrder) -> Unit,
  onOpenSession: (String) -> Unit,
  onCreateSession: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var pathText by remember { mutableStateOf("") }
  var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
  val projects = remember(binding?.path, workspaces, order.workspaceIds) {
    orderedByIds(workbenchProjects(workspaces, binding?.path), order.workspaceIds) { it.workspaceId }
  }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.i18n_workbench), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            if (binding?.bound == true) stringResource(R.string.i18n_bound_to, binding.title ?: binding.path ?: "")
            else stringResource(R.string.i18n_no_folder_bound),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
          )
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
      }
      if (loading) {
        Text(stringResource(R.string.i18n_loading_workbench), modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 24.dp))
      }
      Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
          value = pathText,
          onValueChange = { pathText = it },
          label = { Text(stringResource(R.string.i18n_absolute_folder_path_on_the_host)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = { onBind(pathText) }, enabled = pathText.isNotBlank() && !loading) { Text(stringResource(R.string.i18n_bind)) }
          if (binding?.bound == true) {
            OutlinedButton(onClick = onUnbind, enabled = !loading) { Text(stringResource(R.string.i18n_unbind)) }
          }
        }
      }
      HorizontalDivider()
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        if (binding?.bound == true && projects.isEmpty()) {
          item(key = "__empty__", contentType = "empty") {
            Text(stringResource(R.string.i18n_no_registered_workspaces_under_this_folder_yet),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
          }
        }
        itemsIndexed(projects, key = { _, ws -> ws.workspaceId }, contentType = { _, _ -> "project" }) { index, ws ->
          val projectSessions = orderedByIds(
            sessions.filter { it.workspaceId == ws.workspaceId && it.sessionId !in archivedIds },
            order.sessionIds[ws.workspaceId].orEmpty(),
          ) { it.sessionId }
          val isOpen = ws.workspaceId in expanded
          Column(modifier = Modifier.fillMaxWidth()) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.fillMaxWidth()
                .clickable { expanded = if (isOpen) expanded - ws.workspaceId else expanded + ws.workspaceId }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
              Text(if (isOpen) "▾ " else "▸ ")
              Column(modifier = Modifier.weight(1f)) {
                Text(ws.path.substringAfterLast('/').ifBlank { ws.path }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(ws.path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                  color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              Text("${projectSessions.size}", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
              TextButton(
                onClick = {
                  if (index > 0) {
                    val ids = projects.map { it.workspaceId }.toMutableList()
                    ids.add(index - 1, ids.removeAt(index))
                    onSetOrder(order.copy(workspaceIds = ids))
                  }
                },
                enabled = index > 0,
              ) { Text("↑") }
              TextButton(
                onClick = {
                  if (index < projects.lastIndex) {
                    val ids = projects.map { it.workspaceId }.toMutableList()
                    ids.add(index + 1, ids.removeAt(index))
                    onSetOrder(order.copy(workspaceIds = ids))
                  }
                },
                enabled = index < projects.lastIndex,
              ) { Text("↓") }
            }
            if (isOpen) {
              TextButton(onClick = { onCreateSession(ws.workspaceId) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.i18n_new_session))
              }
              projectSessions.forEachIndexed { sIndex, session ->
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp),
                ) {
                  Text(
                    (if (session.running) "● " else "") + session.title.ifBlank { "Untitled session" },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable { onOpenSession(session.sessionId) }.padding(vertical = 6.dp),
                  )
                  TextButton(
                    onClick = {
                      if (sIndex > 0) {
                        val ids = projectSessions.map { it.sessionId }.toMutableList()
                        ids.add(sIndex - 1, ids.removeAt(sIndex))
                        onSetOrder(order.copy(sessionIds = order.sessionIds + (ws.workspaceId to ids)))
                      }
                    },
                    enabled = sIndex > 0,
                  ) { Text("↑") }
                  TextButton(
                    onClick = {
                      if (sIndex < projectSessions.lastIndex) {
                        val ids = projectSessions.map { it.sessionId }.toMutableList()
                        ids.add(sIndex + 1, ids.removeAt(sIndex))
                        onSetOrder(order.copy(sessionIds = order.sessionIds + (ws.workspaceId to ids)))
                      }
                    },
                    enabled = sIndex < projectSessions.lastIndex,
                  ) { Text("↓") }
                }
              }
            }
          }
        }
      }
    }
  }
}
