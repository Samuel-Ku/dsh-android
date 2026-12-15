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
    TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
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
      SupportHeader(stringResource(R.string.i18n_send_feedback), stringResource(R.string.i18n_feedback_subtitle), onDismiss)
      Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("bug" to R.string.i18n_feedback_bug, "suggestion" to R.string.i18n_feedback_suggestion, "other" to R.string.i18n_feedback_other).forEach { (value, labelRes) ->
          TextButton(onClick = { type = value }) {
            Text(if (type == value) "● " + stringResource(labelRes) else stringResource(labelRes))
          }
        }
      }
      OutlinedTextField(
        value = message,
        onValueChange = { message = it },
        label = { Text(stringResource(R.string.i18n_what_happened)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        minLines = 4,
        maxLines = 8,
      )
      Text(stringResource(R.string.i18n_arg_arg_characters, message.trim().length, FEEDBACK_MAX_MESSAGE),
        style = MaterialTheme.typography.bodySmall,
        color = if (message.trim().length > FEEDBACK_MAX_MESSAGE) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
      )
      OutlinedTextField(
        value = contact,
        onValueChange = { contact = it },
        label = { Text(stringResource(R.string.i18n_contact_optional)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      )
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.i18n_attach_gateway_diagnostics), modifier = Modifier.weight(1f))
        Switch(checked = includeDiagnostics, onCheckedChange = { includeDiagnostics = it }, enabled = !sending)
      }
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.i18n_attach_crash_logs), modifier = Modifier.weight(1f))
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
        TextButton(onClick = onDismiss, enabled = !sending) { Text(stringResource(R.string.common_cancel)) }
        Button(
          onClick = { onSubmit(type, message, contact, includeDiagnostics, includeCrashLogs) },
          enabled = !sending && message.isNotBlank() && message.trim().length <= FEEDBACK_MAX_MESSAGE,
        ) { Text(if (sending) stringResource(R.string.i18n_sending) else stringResource(R.string.i18n_send_feedback)) }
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
        stringResource(R.string.i18n_ai_troubleshooter),
        if (target?.skillStatus == "registered") stringResource(R.string.i18n_doctor_skill_registered)
        else stringResource(R.string.i18n_doctor_subtitle_default),
        onDismiss,
      )
      if (loading) {
        Text(stringResource(R.string.i18n_locating_the_plugin), modifier = Modifier.padding(horizontal = 16.dp))
        CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
      }
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      Text(stringResource(R.string.i18n_diagnosis_target), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp))
      if (target != null) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable { selection = "plugin" }.padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          Text(if (selection == "plugin") "● " else "○ ")
          Column {
            Text(stringResource(R.string.i18n_loaded_plugin), fontWeight = FontWeight.SemiBold, maxLines = 1)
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
              Text(stringResource(R.string.i18n_workspace_arg, ws.title), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(ws.path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      } else if (!loading) {
        Text(stringResource(R.string.i18n_no_target_located_the_session_will_start_in_the_default), style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      OutlinedTextField(
        value = symptom,
        onValueChange = { symptom = it },
        label = { Text(stringResource(R.string.i18n_what_s_wrong_repro_steps_when_it_started)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        minLines = 3,
        maxLines = 6,
      )
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.i18n_attach_sanitized_diagnostics_snapshot), modifier = Modifier.weight(1f))
        Switch(checked = includeDiagnostics, onCheckedChange = { includeDiagnostics = it }, enabled = !starting)
      }
      Text(stringResource(R.string.i18n_read_only_by_design_the_doctor_session_must_not_change_c),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
      )
      Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
        promptFallback?.let { prompt ->
          TextButton(onClick = { onCopyPrompt(prompt) }) { Text(stringResource(R.string.i18n_copy_prompt)) }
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
        ) { Text(if (starting) stringResource(R.string.i18n_starting) else stringResource(R.string.i18n_start_diagnosis)) }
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
      SupportHeader(stringResource(R.string.i18n_plugin_preflight_title), stringResource(R.string.i18n_plugin_preflight_subtitle), onDismiss)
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
        Text(stringResource(R.string.i18n_no_installed_plugins_reported_open_diagnostics_first_to), style = MaterialTheme.typography.bodySmall,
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
        ) { Text(if (loading) stringResource(R.string.i18n_preflight_running) else stringResource(R.string.i18n_run_preflight)) }
      }
      if (loading) CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
      plan?.let { p ->
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        Text(stringResource(R.string.i18n_plan_arg, p.key), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 16.dp))
        p.baselineWarning?.let {
          Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (p.blockers.isNotEmpty()) {
          val minutesSuffix = if (p.minutes != null) stringResource(R.string.i18n_minutes_suffix, p.minutes) else ""
          Text(
            stringResource(R.string.i18n_blocked_by_release_age, minutesSuffix),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
          )
          p.blockers.forEach { b ->
            Text("· ${b.name}${b.version?.let { "@$it" } ?: ""}", style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
          }
        }
        if (p.ruleChanges.isNotEmpty()) {
          Text(stringResource(R.string.i18n_exact_version_rules_on_approval), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp))
          p.ruleChanges.forEach { rule ->
            Text("· $rule", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
          }
        }
        if (p.targets.isNotEmpty()) {
          Text(stringResource(R.string.i18n_targets), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
          p.targets.forEach { t ->
            Text(
              "· ${t.name} ${t.fromVersion ?: "?"} → ${t.version ?: "?"}",
              style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
            )
          }
        }
        if (p.blockers.isEmpty() && p.ruleChanges.isEmpty() && p.targets.isEmpty()) {
          Text(stringResource(R.string.i18n_no_blockers_or_rule_changes_in_this_plan), style = MaterialTheme.typography.bodySmall,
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
      SupportHeader(stringResource(R.string.i18n_app_update), stringResource(R.string.i18n_app_update_subtitle, currentVersion, com.dshandroid.app.data.APP_UPDATE_REPO), onDismiss)
      error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 16.dp))
      }
      when {
        checking -> {
          Text(stringResource(R.string.i18n_checking_for_updates), modifier = Modifier.padding(horizontal = 16.dp))
          CircularProgressIndicator(modifier = Modifier.padding(horizontal = 16.dp))
        }
        update == null -> Text(stringResource(R.string.i18n_not_checked_yet), modifier = Modifier.padding(horizontal = 16.dp))
        isNewerVersion(currentVersion, update.version) -> {
          Text(stringResource(R.string.i18n_dsh_android_arg_is_available, update.version), fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp))
          update.notes?.takeIf { it.isNotBlank() }?.let { notes ->
            Text(stringResource(R.string.i18n_release_notes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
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
              }) { Text(stringResource(R.string.i18n_download_apk)) }
            }
            update.htmlUrl?.let { url ->
              TextButton(onClick = {
                runCatching {
                  ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri()))
                }
              }) { Text(stringResource(R.string.i18n_release_page)) }
            }
          }
          Text(stringResource(R.string.i18n_the_apk_downloads_in_your_browser_installs_are_never_aut), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        }
        else -> Text(stringResource(R.string.i18n_you_are_on_the_latest_version_varg, update.version), modifier = Modifier.padding(horizontal = 16.dp))
      }
      Row(modifier = Modifier.padding(horizontal = 16.dp)) {
        Checkbox(checked = false, onCheckedChange = null, enabled = false)
        Text(stringResource(R.string.i18n_auto_check_on_start_off_manual_check_only), style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Row(modifier = Modifier.padding(horizontal = 16.dp)) {
        TextButton(onClick = onCheck, enabled = !checking) { Text(stringResource(R.string.i18n_check_again)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }
    }
  }
}
