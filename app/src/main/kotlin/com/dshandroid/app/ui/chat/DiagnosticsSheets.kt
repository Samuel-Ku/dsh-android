package com.dshandroid.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import com.dshandroid.app.data.CrashLogEntry
import com.dshandroid.app.data.CrashLogs
import com.dshandroid.app.data.GatewayDiagnostics
import com.dshandroid.app.data.HostDescribe
import com.dshandroid.app.data.recentKindSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One diagnostics line, flattened for display in [DiagnosticsSheet].
 *
 * [ok] is the health verdict: `true` renders a primary dot, `false` an
 * error dot, and `null` (neutral) no dot.
 */
data class DiagRow(
  val label: String,
  val value: String,
  val ok: Boolean?,
)

/**
 * One saved gateway, flattened for display in [ProfilesSheet].
 *
 * [active] marks the currently selected gateway; the sheet also honours
 * the `activeId` it is handed, so either source alone is enough.
 */
data class ProfileRow(
  val id: String,
  val name: String,
  val baseUrl: String,
  val active: Boolean,
)

/**
 * Bottom sheet showing key-value diagnostics under [title].
 *
 * The header offers Refresh ([onRefresh]), Share ([onShare], disabled while
 * [rows] is empty), and Close ([onDismiss]). A non-blank [error] renders in
 * the error color above the list. Rows are keyed by [DiagRow.label]: the
 * label renders small in the variant color, the value below it in
 * bodyMedium semibold, preceded by a primary dot when [DiagRow.ok] is
 * `true`, an error dot when `false`, and no dot when `null`.
 *
 * While [loading] with no rows yet, a centered spinner replaces the list;
 * while loading with rows present, a plain "Updating…" line heads the
 * (stale) list. With no rows and nothing loading, an empty-state line
 * pointing at pull-to-refresh is shown. The caller owns fetching the
 * diagnostics, sharing them, and dismissing the sheet.
 *
 * Ticket #9 additions: when [onSendTestNotification] is provided, a
 * "Send test notification" section (with caption and optional
 * [testNotificationFeedback]) sits above the list; below the diagnostic
 * rows, a crash-logs section lists [crashLogs] entries (title/snippet rows,
 * tap to expand the full record, "—" placeholders for missing fields) with
 * its own loading/error/empty states driven by [crashLogsLoading] /
 * [crashLogsError]. All new parameters default, so existing callers keep
 * compiling unchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsSheet(
  title: String,
  rows: List<DiagRow>,
  loading: Boolean,
  error: String?,
  crashLogs: CrashLogs? = null,
  crashLogsLoading: Boolean = false,
  crashLogsError: String? = null,
  onSendTestNotification: (() -> Unit)? = null,
  testNotificationFeedback: String? = null,
  hostDescribe: HostDescribe? = null,
  hostDescribeError: String? = null,
  gatewayDiagnostics: GatewayDiagnostics? = null,
  gatewayDiagnosticsError: String? = null,
  hostGatewayLoading: Boolean = false,
  onRefresh: () -> Unit,
  onShare: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh) { Text(stringResource(R.string.i18n_refresh)) }
        TextButton(onClick = onShare, enabled = rows.isNotEmpty()) { Text(stringResource(R.string.i18n_share)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.i18n_close)) }
      }

      SheetErrorText(error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

      if (onSendTestNotification != null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
          Button(onClick = onSendTestNotification, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.i18n_send_test_notification))
          }
          Text(text = stringResource(R.string.i18n_test_checks_permission_channel_service_delivery),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
          )
          testNotificationFeedback?.takeIf { it.isNotBlank() }?.let { feedback ->
            Text(
              text = feedback,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(top = 4.dp),
            )
          }
        }
      }

      when {
        loading && rows.isEmpty() && crashLogs?.records.isNullOrEmpty() && !crashLogsLoading -> {
          Column(
            Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            CircularProgressIndicator()
          }
        }

        else -> {
          LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
          ) {
            if (loading) {
              item(key = "updating", contentType = "updating") {
                Text(text = stringResource(R.string.market_updating),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
              }
            }
            if (rows.isEmpty()) {
              item(key = "empty", contentType = "empty") {
                Text(text = stringResource(R.string.i18n_no_diagnostics_yet_pull_refresh),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(16.dp),
                )
              }
            } else {
              items(rows, key = { it.label }, contentType = { "diagnostic" }) { row ->
                DiagnosticRowItem(row = row)
              }
            }

            // Ticket #17: host.describe + gateway /diagnostics rows under the local rows.
            item(key = "host-gateway-header", contentType = "host-gateway-header") {
              Text(
                text = stringResource(R.string.diag_host_gateway_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
              )
            }
            if (hostGatewayLoading) {
              item(key = "host-gateway-loading", contentType = "host-gateway-loading") {
                Text(
                  text = stringResource(R.string.diag_host_gateway_loading),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
              }
            }
            hostDescribeError?.takeIf { it.isNotBlank() }?.let { hostError ->
              item(key = "host-describe-error", contentType = "host-gateway-error") {
                SheetErrorText(
                  stringResource(R.string.diag_host_unavailable, hostError),
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
              }
            }
            gatewayDiagnosticsError?.takeIf { it.isNotBlank() }?.let { gatewayError ->
              item(key = "gateway-diag-error", contentType = "host-gateway-error") {
                SheetErrorText(
                  stringResource(R.string.diag_gateway_unavailable, gatewayError),
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
              }
            }
            if (hostDescribe == null && gatewayDiagnostics == null && !hostGatewayLoading &&
              hostDescribeError.isNullOrBlank() && gatewayDiagnosticsError.isNullOrBlank()
            ) {
              item(key = "host-gateway-unavailable", contentType = "host-gateway-unavailable") {
                Text(
                  text = stringResource(R.string.diag_host_gateway_unavailable),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
              }
            }
            hostDescribe?.let { host ->
              item(key = "host-version", contentType = "host-gateway-row") {
                DiagnosticRowItem(DiagRow(stringResource(R.string.diag_host_version), host.version ?: "—", host.version != null))
              }
              item(key = "host-cwd", contentType = "host-gateway-row") {
                DiagnosticRowItem(DiagRow(stringResource(R.string.diag_host_cwd), host.cwd ?: "—", null))
              }
              item(key = "host-sessions", contentType = "host-gateway-row") {
                DiagnosticRowItem(
                  DiagRow(stringResource(R.string.diag_attached_sessions), host.attachedSessions?.toString() ?: "—", null),
                )
              }
              host.home?.let { home ->
                item(key = "host-home", contentType = "host-gateway-row") {
                  DiagnosticRowItem(DiagRow(stringResource(R.string.diag_host_home), home, null))
                }
              }
              if (host.canOpenPath != null || host.metadataOnly != null) {
                item(key = "host-open-path", contentType = "host-gateway-row") {
                  DiagnosticRowItem(
                    DiagRow(
                      stringResource(R.string.diag_host_open_path),
                      "${host.canOpenPath ?: "—"} · ${host.metadataOnly ?: "—"}",
                      null,
                    ),
                  )
                }
              }
            }
            gatewayDiagnostics?.let { diag ->
              item(key = "gateway-version-diag", contentType = "host-gateway-row") {
                DiagnosticRowItem(
                  DiagRow(stringResource(R.string.diag_gateway_version), diag.gatewayVersion ?: "—", diag.gatewayVersion != null),
                )
              }
              item(key = "gateway-runtime", contentType = "host-gateway-row") {
                // Computed inside the item content (a @Composable context);
                // the LazyColumn scope lambda above is not one.
                val runtime = listOfNotNull(
                  diag.gatewayProtocol?.let { protocol -> stringResource(R.string.diag_protocol_format, protocol) },
                  diag.gatewayPlatform,
                  diag.gatewayNode?.let { node -> stringResource(R.string.diag_node_format, node) },
                ).joinToString(" · ")
                if (runtime.isNotBlank()) {
                  DiagnosticRowItem(DiagRow(stringResource(R.string.diag_gateway_runtime), runtime, null))
                }
              }
              item(key = "gateway-upstream", contentType = "host-gateway-row") {
                DiagnosticRowItem(
                  DiagRow(
                    stringResource(R.string.diag_upstream_flavor),
                    diag.upstreamFlavor ?: "—",
                    diag.upstreamFlavor != null,
                  ),
                )
              }
              item(key = "gateway-mux", contentType = "host-gateway-row") {
                DiagnosticRowItem(
                  DiagRow(
                    stringResource(R.string.diag_mux_reconnects),
                    buildString {
                      append(diag.muxReconnects?.toString() ?: "—")
                      diag.muxConnected?.let { connected -> append(stringResource(R.string.diag_connected_format, connected.toString())) }
                      diag.muxLastError?.takeIf { e -> e.isNotBlank() }?.let { append(" · $it") }
                    },
                    diag.muxConnected,
                  ),
                )
              }
              item(key = "gateway-host-reconnects", contentType = "host-gateway-row") {
                DiagnosticRowItem(
                  DiagRow(
                    stringResource(R.string.diag_host_reconnects),
                    buildString {
                      append(diag.hostReconnects?.toString() ?: "—")
                      diag.hostConnected?.let { connected -> append(stringResource(R.string.diag_connected_format, connected.toString())) }
                      diag.hostLastError?.takeIf { e -> e.isNotBlank() }?.let { append(" · $it") }
                    },
                    diag.hostConnected,
                  ),
                )
              }
              item(key = "gateway-recent", contentType = "host-gateway-row") {
                DiagnosticRowItem(
                  DiagRow(stringResource(R.string.diag_recent_events), diag.recentKindSummary() ?: "—", null),
                )
              }
            }

            item(key = "crash-header", contentType = "crash-header") {
              Text(text = stringResource(R.string.i18n_gateway_crash_logs),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
              )
            }
            crashLogs?.recovery?.let { recovery ->
              item(key = "crash-recovery", contentType = "crash-recovery") {
                Text(
                  text = stringResource(R.string.i18n_recovery_line, recovery.enabled ?: "—", recovery.supervised ?: "—", recovery.supervisorPid ?: "—"),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
              }
            }
            when {
              crashLogsLoading -> {
                item(key = "crash-loading", contentType = "crash-loading") {
                  Text(text = stringResource(R.string.i18n_loading_crash_logs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                  )
                }
              }
              crashLogsError != null -> {
                item(key = "crash-error", contentType = "crash-error") {
                  Text(
                    text = crashLogsError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                  )
                }
              }
              crashLogs == null -> {
                item(key = "crash-unavailable", contentType = "crash-unavailable") {
                  Text(text = stringResource(R.string.i18n_crash_logs_unavailable_pull_refresh),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                  )
                }
              }
              crashLogs.records.isEmpty() -> {
                item(key = "crash-empty", contentType = "crash-empty") {
                  Text(text = stringResource(R.string.i18n_no_crash_records),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                  )
                }
              }
              else -> {
                itemsIndexed(
                  crashLogs.records,
                  key = { index, _ -> "crash-$index" },
                  contentType = { _, _ -> "crash-entry" },
                ) { _, entry ->
                  CrashLogRowItem(entry = entry)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DiagnosticRowItem(row: DiagRow) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    when (row.ok) {
      true -> {
        Text(
          text = "●",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
      }
      false -> {
        Text(
          text = "●",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(10.dp))
      }
      null -> Unit
    }
    Column(Modifier.weight(1f)) {
      Text(
        text = row.label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = row.value,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/** Epoch-millis crash time for display; "—" when the row carried no usable time. */
private fun formatCrashTime(at: Long): String =
  if (at <= 0L) "—" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(at))

/**
 * One gateway crash-log row: component/kind title, formatted time and a
 * one-line snippet (code · error · signal · exit · attempt, "—" when the
 * row carries none of them). Tapping expands the full record; absent
 * optional fields render as "—" placeholders, never crash the sheet.
 */
@Composable
private fun CrashLogRowItem(entry: CrashLogEntry) {
  var expanded by remember { mutableStateOf(false) }
  val snippet = listOfNotNull(
    entry.code,
    entry.errorName,
    entry.signal,
    entry.exitCode?.let { "exit $it" },
    entry.attempt?.let { "attempt $it" },
  ).joinToString(" · ").ifBlank { "—" }
  Column(
    Modifier
      .fillMaxWidth()
      .clickable { expanded = !expanded }
      .padding(horizontal = 16.dp, vertical = 10.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(
          text = "${entry.component.ifBlank { "—" }} · ${entry.kind.ifBlank { "—" }}",
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = formatCrashTime(entry.at),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
        Text(
          text = snippet,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        text = if (expanded) "▾" else "▸",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (expanded) {
      Column(Modifier.padding(top = 8.dp)) {
        CrashDetailLine("Time", if (entry.at > 0L) "${formatCrashTime(entry.at)} (${entry.at})" else "—")
        CrashDetailLine("Component", entry.component.ifBlank { "—" })
        CrashDetailLine("Kind", entry.kind.ifBlank { "—" })
        CrashDetailLine("Code", entry.code ?: "—")
        CrashDetailLine("Error", entry.errorName ?: "—")
        CrashDetailLine("Signal", entry.signal ?: "—")
        CrashDetailLine("Exit code", entry.exitCode?.toString() ?: "—")
        CrashDetailLine("Attempt", entry.attempt?.toString() ?: "—")
        CrashDetailLine(
          "Frames",
          if (entry.frames.isEmpty()) "—"
          else entry.frames.joinToString("\n") { "${it.file}:${it.line}:${it.column}" },
        )
      }
    }
  }
}

@Composable
private fun CrashDetailLine(label: String, value: String) {
  Text(
    text = label,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
  )
  Text(
    text = value,
    style = MaterialTheme.typography.bodySmall,
    modifier = Modifier.padding(bottom = 6.dp),
  )
}

/**
 * Bottom-sheet picker for the saved gateways ("profiles").
 *
 * The header offers Auto-select ([onAutoSelect], labelled "Auto-select
 * fastest", disabled while [autoSelecting] or when fewer than two profiles
 * exist, and relabelled "Probing…" while probing) and Close ([onDismiss]).
 * A non-blank [error] renders in the error color above the list.
 *
 * Rows are keyed by [ProfileRow.id] and show the name with the base URL in
 * small text below it. The active row (matched by [activeId] or
 * [ProfileRow.active]) is highlighted with the primaryContainer card color
 * and an "Active" chip. Inactive rows offer Switch ([onSwitch]);
 * Delete ([onDelete], in the error color) is offered only
 * when more than one profile exists and the row is not active. With no
 * profiles, an empty-state line is shown. The caller owns switching,
 * deleting, probing, and dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesSheet(
  profiles: List<ProfileRow>,
  activeId: String?,
  autoSelecting: Boolean,
  error: String?,
  onSwitch: (ProfileRow) -> Unit,
  onDelete: (ProfileRow) -> Unit,
  onAutoSelect: () -> Unit,
  onDismiss: () -> Unit,
  onEditRelay: ((ProfileRow) -> Unit)? = null,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_gateways),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(
          onClick = onAutoSelect,
          enabled = !autoSelecting && profiles.size >= 2,
        ) {
          Text(if (autoSelecting) stringResource(R.string.i18n_probing) else stringResource(R.string.i18n_auto_select_fastest))
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.i18n_close)) }
      }

      SheetErrorText(error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

      if (profiles.isEmpty()) {
        Text(text = stringResource(R.string.i18n_no_saved_gateways),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      } else {
        LazyColumn(
          Modifier.fillMaxWidth().heightIn(max = 520.dp),
          contentPadding = PaddingValues(bottom = 16.dp),
        ) {
          items(profiles, key = { it.id }, contentType = { "gateway" }) { profile ->
            val isActive = profile.active || profile.id == activeId
            ProfileRowItem(
              profile = profile,
              isActive = isActive,
              canDelete = !isActive && profiles.size > 1,
              onSwitch = onSwitch,
              onDelete = onDelete,
              onEditRelay = onEditRelay,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ProfileRowItem(
  profile: ProfileRow,
  isActive: Boolean,
  canDelete: Boolean,
  onSwitch: (ProfileRow) -> Unit,
  onDelete: (ProfileRow) -> Unit,
  onEditRelay: ((ProfileRow) -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (isActive) colors.primaryContainer else colors.surfaceVariant,
      contentColor = if (isActive) colors.onPrimaryContainer else colors.onSurfaceVariant,
    ),
  ) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(
          text = profile.name,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
          color = colors.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = profile.baseUrl,
          style = MaterialTheme.typography.bodySmall,
          color = if (isActive) {
            colors.onPrimaryContainer.copy(alpha = 0.75f)
          } else {
            colors.onSurfaceVariant
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (isActive) {
        ActiveChip()
      } else {
        TextButton(onClick = { onSwitch(profile) }) { Text(stringResource(R.string.i18n_switch)) }
      }
      onEditRelay?.let { edit ->
        TextButton(onClick = { edit(profile) }) { Text(stringResource(R.string.i18n_e2ee)) }
      }
      if (canDelete) {
        TextButton(
          onClick = { onDelete(profile) },
          colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
        ) {
          Text(stringResource(R.string.i18n_delete))
        }
      }
    }
  }
}

@Composable
private fun ActiveChip() {
  val colors = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .background(colors.primary, CircleShape)
      .padding(horizontal = 8.dp, vertical = 2.dp),
  ) {
    Text(text = stringResource(R.string.models_active),
      style = MaterialTheme.typography.labelSmall,
      color = colors.onPrimary,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}
