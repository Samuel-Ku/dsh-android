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
import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R
import com.dshandroid.app.data.SessionSummary
import com.dshandroid.app.data.WorkspaceMgmtInfo
import com.dshandroid.app.data.removeWorkspaceConfirmation
import com.dshandroid.app.data.validateWorkspaceTitle
import com.dshandroid.app.data.workspaceImpact

/**
 * Workspace management (spec #20 ticket 14): rename, registration removal
 * with an impact confirmation, and one-step / move-to-top reordering — all written to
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
  onMoveWorkspaceStep: (String, Boolean) -> Unit = { _, _ -> },
  onMoveSessionStep: (String, String, Boolean) -> Unit = { _, _, _ -> },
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
          Text(stringResource(R.string.sheet_workspace_mgmt), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            stringResource(R.string.ws_mgmt_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
          )
        }
        TextButton(onClick = onRefresh, enabled = !loading && busyId == null) { Text(stringResource(R.string.common_refresh)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }
      SheetErrorText(error, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
      feedback?.let {
        Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
      }
      if (loading) {
        Text(stringResource(R.string.ws_loading), modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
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
              stringResource(R.string.ws_none),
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
                    append(
                      stringResource(
                        R.string.ws_conversations_count,
                        impact.total,
                        stringResource(
                          if (impact.total == 1) R.string.ws_conversation_word else R.string.ws_conversations_word,
                        ),
                      ),
                    )
                    if (impact.archivedCount > 0) append(stringResource(R.string.ws_archived_suffix, impact.archivedCount))
                    if (impact.pinnedCount > 0) append(stringResource(R.string.ws_pinned_suffix, impact.pinnedCount))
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
              ) { Text(stringResource(R.string.ws_rename_btn)) }
              TextButton(
                onClick = { onMoveWorkspaceStep(ws.workspaceId, true) },
                enabled = index > 0 && busyId == null,
              ) { Text(stringResource(R.string.ws_move_up)) }
              TextButton(
                onClick = { onMoveWorkspaceStep(ws.workspaceId, false) },
                enabled = index < workspaces.lastIndex && busyId == null,
              ) { Text(stringResource(R.string.ws_move_down)) }
              TextButton(
                onClick = { onMoveWorkspaceTop(ws.workspaceId) },
                enabled = index > 0 && busyId == null,
              ) { Text(stringResource(R.string.ws_move_top)) }
              TextButton(
                onClick = { removeTarget = ws },
                enabled = busyId == null,
              ) { Text(stringResource(R.string.ws_remove_btn), color = MaterialTheme.colorScheme.error) }
            }
            if (isOpen) {
              val orderedSessions = ws.sessionIds.mapNotNull { sessionsById[it] }
              if (orderedSessions.isEmpty()) {
                Text(
                  stringResource(R.string.ws_no_conversations),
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
                    (if (session.running) "● " else "") + session.title.ifBlank { stringResource(R.string.common_untitled_session) },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable { onOpenSession(session.sessionId) }.padding(vertical = 6.dp),
                  )
                  if (session.sessionId in archivedIds) {
                    Text(stringResource(R.string.ws_archived_label), style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.padding(horizontal = 4.dp))
                  }
                  if (session.sessionId in pinnedIds) {
                    Text(stringResource(R.string.ws_pinned_label), style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.padding(horizontal = 4.dp))
                  }
                  TextButton(
                    onClick = { onMoveSessionStep(ws.workspaceId, session.sessionId, true) },
                    enabled = sIndex > 0 && busyId == null,
                  ) { Text("↑") }
                  TextButton(
                    onClick = { onMoveSessionStep(ws.workspaceId, session.sessionId, false) },
                    enabled = sIndex < orderedSessions.lastIndex && busyId == null,
                  ) { Text("↓") }
                  TextButton(
                    onClick = { onMoveSessionTop(ws.workspaceId, session.sessionId) },
                    enabled = sIndex > 0 && busyId == null,
                  ) { Text(stringResource(R.string.ws_move_session_top)) }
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
      title = { Text(stringResource(R.string.ws_rename_title)) },
      text = {
        Column {
          Text(ws.name, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
          OutlinedTextField(
            value = renameText,
            onValueChange = { renameText = it },
            label = { Text(stringResource(R.string.ws_name_label)) },
            singleLine = true,
            isError = !validation.ok,
            modifier = Modifier.fillMaxWidth(),
          )
          if (!validation.ok) {
            SheetErrorText(validation.message)
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = { onRename(ws.workspaceId, renameText); renameTarget = null },
          enabled = validation.ok && busyId == null,
        ) { Text(stringResource(R.string.ws_rename_btn)) }
      },
      dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.common_cancel)) } },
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
      dismissButton = { TextButton(onClick = { removeTarget = null }) { Text(stringResource(R.string.common_cancel)) } },
    )
  }
}
