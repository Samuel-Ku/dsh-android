package com.dshandroid.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.SessionSummary
import com.dshandroid.app.data.WorkspaceMgmtInfo
import com.dshandroid.app.data.removeWorkspaceConfirmation
import com.dshandroid.app.data.validateWorkspaceTitle
import com.dshandroid.app.data.workspaceImpact

/**
 * Workspace management (spec #20 ticket 14): rename, registration removal
 * with an impact confirmation, and move-to-top reordering — all written to
 * the host registry, with the client-local order re-synced from host order
 * on refresh. Removal deletes the registration only: directories, files and
 * conversation history on disk are untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceMgmtSheet(
  workspaces: List<WorkspaceMgmtInfo>,
  sessions: List<SessionSummary>,
  archivedIds: Set<String>,
  pinnedIds: Set<String>,
  loading: Boolean,
  error: String?,
  feedback: String?,
  busyId: String?,
  onRefresh: () -> Unit,
  onRename: (String, String) -> Unit,
  onRemove: (String) -> Unit,
  onMoveWorkspaceTop: (String) -> Unit,
  onMoveSessionTop: (String, String) -> Unit,
  onOpenSession: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
  var renameTarget by remember { mutableStateOf<WorkspaceMgmtInfo?>(null) }
  var renameText by remember { mutableStateOf("") }
  var removeTarget by remember { mutableStateOf<WorkspaceMgmtInfo?>(null) }
  val sessionsById = remember(sessions) { sessions.associateBy { it.sessionId } }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Manage workspaces", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            "Rename and removal are written to the Host. Removal deletes the registration only — " +
              "not directories, files or conversation history. Order shown is the Host order.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
          )
        }
        TextButton(onClick = onRefresh, enabled = !loading && busyId == null) { Text("Refresh") }
        TextButton(onClick = onDismiss) { Text("Close") }
      }
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
      }
      feedback?.let {
        Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
      }
      if (loading) {
        Text("Loading workspaces…", modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 24.dp))
      }
      HorizontalDivider()
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        if (!loading && workspaces.isEmpty()) {
          item(key = "__empty__", contentType = "empty") {
            Text(
              "No registered workspaces.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
          }
        }
        itemsIndexed(workspaces, key = { _, ws -> ws.workspaceId }, contentType = { _, _ -> "workspace" }) { index, ws ->
          val impact = remember(ws.workspaceId, workspaces, sessions, archivedIds, pinnedIds) {
            workspaceImpact(ws, sessions, archivedIds, pinnedIds)
          }
          val isOpen = ws.workspaceId in expanded
          val busy = busyId == ws.workspaceId
          Column(modifier = Modifier.fillMaxWidth()) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.fillMaxWidth()
                .clickable { expanded = if (isOpen) expanded - ws.workspaceId else expanded + ws.workspaceId }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
              Text(if (isOpen) "▾ " else "▸ ")
              Column(modifier = Modifier.weight(1f)) {
                Text(ws.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ws.path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                  color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                  buildString {
                    append("${impact.total} ${if (impact.total == 1) "conversation" else "conversations"}")
                    if (impact.archivedCount > 0) append(" · ${impact.archivedCount} archived")
                    if (impact.pinnedCount > 0) append(" · ${impact.pinnedCount} pinned")
                  },
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (busy) {
                CircularProgressIndicator(modifier = Modifier.padding(horizontal = 8.dp))
              }
            }
            Row(modifier = Modifier.padding(start = 12.dp, end = 8.dp)) {
              TextButton(
                onClick = { renameTarget = ws; renameText = ws.title },
                enabled = busyId == null,
              ) { Text("Rename") }
              TextButton(
                onClick = { onMoveWorkspaceTop(ws.workspaceId) },
                enabled = index > 0 && busyId == null,
              ) { Text("Move to top") }
              TextButton(
                onClick = { removeTarget = ws },
                enabled = busyId == null,
              ) { Text("Remove registration", color = MaterialTheme.colorScheme.error) }
            }
            if (isOpen) {
              val orderedSessions = ws.sessionIds.mapNotNull { sessionsById[it] }
              if (orderedSessions.isEmpty()) {
                Text(
                  "No conversations accounted to this workspace.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(start = 24.dp, bottom = 6.dp),
                )
              }
              orderedSessions.forEachIndexed { sIndex, session ->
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
                  if (session.sessionId in archivedIds) {
                    Text("archived", style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.padding(horizontal = 4.dp))
                  }
                  if (session.sessionId in pinnedIds) {
                    Text("pinned", style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.padding(horizontal = 4.dp))
                  }
                  TextButton(
                    onClick = { onMoveSessionTop(ws.workspaceId, session.sessionId) },
                    enabled = sIndex > 0 && busyId == null,
                  ) { Text("↑ Top") }
                }
              }
            }
          }
        }
      }
    }
  }

  renameTarget?.let { ws ->
    val validation = validateWorkspaceTitle(renameText, workspaces, ws.workspaceId)
    AlertDialog(
      onDismissRequest = { renameTarget = null },
      title = { Text("Rename workspace") },
      text = {
        Column {
          Text(ws.name, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
          OutlinedTextField(
            value = renameText,
            onValueChange = { renameText = it },
            label = { Text("Workspace name") },
            singleLine = true,
            isError = !validation.ok,
            modifier = Modifier.fillMaxWidth(),
          )
          if (!validation.ok) {
            Text(validation.message, color = MaterialTheme.colorScheme.error,
              style = MaterialTheme.typography.bodySmall)
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = { onRename(ws.workspaceId, renameText); renameTarget = null },
          enabled = validation.ok && busyId == null,
        ) { Text("Rename") }
      },
      dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
    )
  }

  removeTarget?.let { ws ->
    val confirmation = remember(ws.workspaceId, workspaces, sessions, archivedIds, pinnedIds) {
      removeWorkspaceConfirmation(ws, workspaceImpact(ws, sessions, archivedIds, pinnedIds))
    }
    AlertDialog(
      onDismissRequest = { removeTarget = null },
      title = { Text(confirmation.title) },
      text = { Text(confirmation.message) },
      confirmButton = {
        TextButton(
          onClick = { onRemove(ws.workspaceId); removeTarget = null },
          enabled = busyId == null,
        ) { Text(confirmation.confirmLabel, color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = { TextButton(onClick = { removeTarget = null }) { Text("Cancel") } },
    )
  }
}
