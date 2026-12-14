package com.dshandroid.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.AppUpdateInfo
import com.dshandroid.app.data.DoctorTarget
import com.dshandroid.app.data.FEEDBACK_MAX_MESSAGE
import com.dshandroid.app.data.PluginInfo
import com.dshandroid.app.data.PluginPreflightPlan
import com.dshandroid.app.data.isNewerVersion

@Composable
private fun SupportHeader(title: String, subtitle: String?, onDismiss: () -> Unit) {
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
    TextButton(onClick = onDismiss) { Text("Close") }
  }
}

// ---------------------------------------------------------------------------
// B9: general feedback form
// ---------------------------------------------------------------------------

/**
 * General feedback form (backlog B9, web modal-feedback parity): type chips
 * (bug/suggestion/other), message + optional contact, and opt-in diagnostic /
 * crash-log attachment flags. The draft stays in the sheet until the host
 * confirms; failures keep the text for retry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedbackSheet(
  sending: Boolean,
  result: String?,
  onSubmit: (type: String, message: String, contact: String, includeDiagnostics: Boolean, includeCrashLogs: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var type by remember { mutableStateOf("bug") }
  var message by remember { mutableStateOf("") }
  var contact by remember { mutableStateOf("") }
  var includeDiagnostics by remember { mutableStateOf(false) }
  var includeCrashLogs by remember { mutableStateOf(false) }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SupportHeader("Send feedback", "Goes to the gateway feedback collector", onDismiss)
      Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("bug" to "Bug", "suggestion" to "Suggestion", "other" to "Other").forEach { (value, label) ->
          TextButton(onClick = { type = value }) {
            Text(if (type == value) "● $label" else label)
          }
        }
      }
      OutlinedTextField(
        value = message,
        onValueChange = { message = it },
        label = { Text("What happened?") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        minLines = 4,
        maxLines = 8,
      )
      Text(
        "${message.trim().length} / $FEEDBACK_MAX_MESSAGE characters",
        style = MaterialTheme.typography.bodySmall,
        color = if (message.trim().length > FEEDBACK_MAX_MESSAGE) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
      )
      OutlinedTextField(
        value = contact,
        onValueChange = { contact = it },
        label = { Text("Contact (optional)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      )
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Attach gateway diagnostics", modifier = Modifier.weight(1f))
        Switch(checked = includeDiagnostics, onCheckedChange = { includeDiagnostics = it }, enabled = !sending)
      }
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Attach crash logs", modifier = Modifier.weight(1f))
        Switch(checked = includeCrashLogs, onCheckedChange = { includeCrashLogs = it }, enabled = !sending)
      }
      result?.let {
        Text(
          it,
          color = if (it.contains("sent", ignoreCase = true)) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp),
        )
      }
      Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onDismiss, enabled = !sending) { Text("Cancel") }
        Button(
          onClick = { onSubmit(type, message, contact, includeDiagnostics, includeCrashLogs) },
          enabled = !sending && message.isNotBlank() && message.trim().length <= FEEDBACK_MAX_MESSAGE,
        ) { Text(if (sending) "Sending…" else "Send feedback") }
      }
      if (sending) CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
    }
  }
}

// ---------------------------------------------------------------------------
// B10: doctor / AI troubleshooter
// ---------------------------------------------------------------------------

/**
 * Doctor troubleshooter (backlog B10): pick a target (loaded plugin directory
 * or a registered workspace), describe the symptom, optionally attach the
 * sanitized diagnostics snapshot, and start a fresh read-only diagnosis
 * session. The prompt text stays available for copy/manual send.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoctorSheet(
  target: DoctorTarget?,
  loading: Boolean,
  error: String?,
  starting: Boolean,
  promptFallback: String?,
  onStart: (symptom: String, workspaceId: String?, cwd: String?, includeDiagnostics: Boolean) -> Unit,
  onCopyPrompt: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var symptom by remember { mutableStateOf("") }
  var includeDiagnostics by remember { mutableStateOf(true) }
  // selection: "plugin" or a workspaceId; default plugin when available.
  var selection by remember(target) { mutableStateOf("plugin") }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SupportHeader(
        "AI troubleshooter",
        if (target?.skillStatus == "registered") "Doctor skill is registered on the host"
        else "Starts a fresh read-only diagnosis session with /dsh-remote-doctor",
        onDismiss,
      )
      if (loading) {
        Text("Locating the plugin…", modifier = Modifier.padding(horizontal = 16.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
      }
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      Text("Diagnosis target", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp))
      if (target != null) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable { selection = "plugin" }.padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          Text(if (selection == "plugin") "● " else "○ ")
          Column {
            Text("Loaded plugin", fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(target.pluginPath, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
        target.workspaces.forEach { ws ->
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { selection = ws.workspaceId }
              .padding(horizontal = 16.dp, vertical = 4.dp),
          ) {
            Text(if (selection == ws.workspaceId) "● " else "○ ")
            Column {
              Text("Workspace · ${ws.title}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(ws.path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      } else if (!loading) {
        Text("No target located — the session will start in the default workspace.", style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      OutlinedTextField(
        value = symptom,
        onValueChange = { symptom = it },
        label = { Text("What's wrong? (repro steps, when it started…)") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        minLines = 3,
        maxLines = 6,
      )
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Attach sanitized diagnostics snapshot", modifier = Modifier.weight(1f))
        Switch(checked = includeDiagnostics, onCheckedChange = { includeDiagnostics = it }, enabled = !starting)
      }
      Text(
        "Read-only by design: the doctor session must not change config, rotate credentials, or restart anything without your approval.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
      )
      Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
        promptFallback?.let { prompt ->
          TextButton(onClick = { onCopyPrompt(prompt) }) { Text("Copy prompt") }
        }
        Button(
          onClick = {
            val ws = target?.workspaces?.firstOrNull { it.workspaceId == selection }
            onStart(
              symptom,
              ws?.workspaceId,
              if (ws == null) target?.pluginPath else null,
              includeDiagnostics,
            )
          },
          enabled = !starting,
        ) { Text(if (starting) "Starting…" else "Start diagnosis") }
      }
      if (starting) CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
    }
  }
}

// ---------------------------------------------------------------------------
// B23: plugins preflight diagnostics
// ---------------------------------------------------------------------------

/**
 * Plugins preflight diagnostics (backlog B23): runs the read-only preflight
 * plan for one installed plugin/action and shows blockers, rule changes, and
 * targets. Executing an install/update stays desktop-side — this sheet never
 * submits an operation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsPreflightSheet(
  plugins: List<PluginInfo>,
  plan: PluginPreflightPlan?,
  loading: Boolean,
  error: String?,
  onRun: (action: String, name: String, version: String?) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var selected by remember { mutableStateOf<String?>(null) }
  var action by remember { mutableStateOf("update") }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      SupportHeader("Plugin preflight", "Read-only plan check · installs stay on the desktop", onDismiss)
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      Row(modifier = Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("update", "remove", "install").forEach { a ->
          TextButton(onClick = { action = a }) { Text(if (action == a) "● $a" else a) }
        }
      }
      if (plugins.isEmpty()) {
        Text("No installed plugins reported — open Diagnostics first to load plugin state.", style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      plugins.take(20).forEach { plugin ->
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable { selected = plugin.name }.padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          Text(if (selected == plugin.name) "● " else "○ ")
          Column(modifier = Modifier.weight(1f)) {
            Text(plugin.displayName ?: plugin.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(
              listOfNotNull(plugin.version?.let { "v$it" }, if (plugin.enabled) "enabled" else "disabled").joinToString(" · "),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
      Row(modifier = Modifier.padding(horizontal = 16.dp)) {
        Button(
          onClick = { selected?.let { onRun(action, it, null) } },
          enabled = !loading && selected != null,
        ) { Text(if (loading) "Preflight running…" else "Run preflight") }
      }
      if (loading) CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
      plan?.let { p ->
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        Text("Plan ${p.key}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 16.dp))
        p.baselineWarning?.let {
          Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (p.blockers.isNotEmpty()) {
          Text(
            "Blocked by release-age policy${p.minutes?.let { " ($it min)" } ?: ""}:",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
          )
          p.blockers.forEach { b ->
            Text("· ${b.name}${b.version?.let { "@$it" } ?: ""}", style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
          }
        }
        if (p.ruleChanges.isNotEmpty()) {
          Text("Exact-version rules on approval:", style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp))
          p.ruleChanges.forEach { rule ->
            Text("· $rule", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
          }
        }
        if (p.targets.isNotEmpty()) {
          Text("Targets:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
          p.targets.forEach { t ->
            Text(
              "· ${t.name} ${t.fromVersion ?: "?"} → ${t.version ?: "?"}",
              style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
            )
          }
        }
        if (p.blockers.isEmpty() && p.ruleChanges.isEmpty() && p.targets.isEmpty()) {
          Text("No blockers or rule changes in this plan.", style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp))
        }
      }
    }
  }
}

// ---------------------------------------------------------------------------
// B7: app update check
// ---------------------------------------------------------------------------

/**
 * App update check (backlog B7): current vs latest GitHub release with notes
 * and a download link. The APK is never auto-installed (sideload installs
 * stay an explicit user action).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
  currentVersion: String,
  update: AppUpdateInfo?,
  checking: Boolean,
  error: String?,
  onCheck: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val ctx = LocalContext.current
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SupportHeader("App update", "Current v$currentVersion · checks GitHub Releases for ${com.dshandroid.app.data.APP_UPDATE_REPO}", onDismiss)
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      when {
        checking -> {
          Text("Checking for updates…", modifier = Modifier.padding(horizontal = 16.dp))
          CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
        }
        update == null -> Text("Not checked yet.", modifier = Modifier.padding(horizontal = 16.dp))
        isNewerVersion(currentVersion, update.version) -> {
          Text("DSH Android ${update.version} is available.", fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp))
          update.notes?.takeIf { it.isNotBlank() }?.let { notes ->
            Text("Release notes", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 16.dp))
            Text(notes.take(4000), style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(horizontal = 16.dp))
          }
          Row(modifier = Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            update.apkUrl?.let { url ->
              Button(onClick = {
                runCatching {
                  ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri()))
                }
              }) { Text("Download APK") }
            }
            update.htmlUrl?.let { url ->
              TextButton(onClick = {
                runCatching {
                  ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri()))
                }
              }) { Text("Release page") }
            }
          }
          Text("The APK downloads in your browser; installs are never automatic.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        }
        else -> Text("You are on the latest version (v${update.version}).", modifier = Modifier.padding(horizontal = 16.dp))
      }
      Row(modifier = Modifier.padding(horizontal = 16.dp)) {
        Checkbox(checked = false, onCheckedChange = null, enabled = false)
        Text("Auto-check on start: off (manual check only)", style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Row(modifier = Modifier.padding(horizontal = 16.dp)) {
        TextButton(onClick = onCheck, enabled = !checking) { Text("Check again") }
        TextButton(onClick = onDismiss) { Text("Close") }
      }
    }
  }
}
