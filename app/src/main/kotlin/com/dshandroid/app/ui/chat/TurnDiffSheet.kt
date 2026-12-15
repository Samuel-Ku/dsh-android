package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One file changed by a turn, flattened for display in [TurnDiffSheet].
 *
 * [index] is the Host summary index used to fetch the per-file diff.
 * [kind] is the wire kind (`added`, `deleted`, `modified`, `binary`,
 * `oversized`, or anything else/null when unknown).
 */
data class TurnFileRow(
  val index: Int,
  val path: String,
  val kind: String?,
)

/**
 * Bottom-sheet viewer for the files changed by one turn.
 *
 * With [selectedIndex] null it lists [files] keyed by [TurnFileRow.index]:
 * the bold basename, the full path beneath it, a kind chip (added in the
 * primary colors, deleted in the error colors, modified in the tertiary
 * colors, and neutral for binary/oversized/unknown), and a trailing `›`.
 * Tapping a row calls [onSelectFile].
 *
 * With [selectedIndex] set it shows the diff of that file: a `‹ Files`
 * affordance calling [onBackToFiles] above the diff body. The body is
 * [diffText] split into lines (at most the first 2000 are rendered, with a
 * truncation note), each in monospace `bodySmall`, colored by prefix
 * (`+` additions, `-` deletions, `@@` hunk headers; the `+++`/`---` file
 * headers are not treated as additions/deletions), and scrolled both
 * vertically and horizontally.
 * While [diffLoading] a spinner replaces the body; a null/blank [diffText]
 * shows "No diff available.".
 *
 * While [loading] a spinner row heads the (possibly stale) list and row
 * taps are disabled. A non-blank [error] is shown above the content in the
 * error color. With no files and nothing loading or failed, an empty-state
 * line is shown. The caller owns fetching the summary and the diffs and
 * dismissing the sheet (typically in response to [onDismiss]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnDiffSheet(
  turnLabel: String?,
  files: List<TurnFileRow>,
  loading: Boolean,
  error: String?,
  diffText: String?,
  diffLoading: Boolean,
  selectedIndex: Int?,
  onSelectFile: (TurnFileRow) -> Unit,
  onBackToFiles: () -> Unit,
  onDismiss: () -> Unit,
  onForkFromHere: (() -> Unit)? = null,
  onAskRevert: (() -> Unit)? = null,
  actionFeedback: String? = null,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = turnLabel ?: androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_turn_changes),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }

      error?.takeIf { it.isNotBlank() }?.let { errorText ->
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      // Decision actions (backlog B19): fork at this turn, or ask the agent
      // to revert it (the host has no revert RPC — revert-ask is a prompt).
      if (selectedIndex == null && (onForkFromHere != null || onAskRevert != null)) {
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
          horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
          if (onForkFromHere != null) {
            TextButton(onClick = onForkFromHere) { Text(stringResource(R.string.i18n_fork_from_here)) }
          }
          if (onAskRevert != null) {
            TextButton(onClick = onAskRevert) { Text(stringResource(R.string.i18n_ask_agent_to_revert_2)) }
          }
        }
      }
      actionFeedback?.takeIf { it.isNotBlank() }?.let { feedbackText ->
        Text(
          text = feedbackText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      if (selectedIndex == null) {
        TurnFileList(
          files = files,
          loading = loading,
          hasError = !error.isNullOrBlank(),
          onSelectFile = onSelectFile,
        )
      } else {
        // Reset the diff scroll position whenever another file is opened.
        key(selectedIndex) {
          TurnDiffBody(
            file = files.firstOrNull { it.index == selectedIndex },
            diffText = diffText,
            diffLoading = diffLoading,
            onBackToFiles = onBackToFiles,
          )
        }
      }
    }
  }
}

@Composable
private fun TurnFileList(
  files: List<TurnFileRow>,
  loading: Boolean,
  hasError: Boolean,
  onSelectFile: (TurnFileRow) -> Unit,
) {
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
          Text(text = stringResource(R.string.common_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    if (!loading && !hasError && files.isEmpty()) {
      item(key = "empty", contentType = "empty") {
        Text(text = stringResource(R.string.i18n_no_recorded_file_changes_for_this_turn),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      }
    }
    items(files, key = { it.index }, contentType = { "file" }) { file ->
      TurnFileRowItem(file = file, enabled = !loading, onSelectFile = onSelectFile)
    }
  }
}

@Composable
private fun TurnFileRowItem(
  file: TurnFileRow,
  enabled: Boolean,
  onSelectFile: (TurnFileRow) -> Unit,
) {
  Row(
    Modifier.fillMaxWidth()
      .clickable(enabled = enabled, role = Role.Button) { onSelectFile(file) }
      .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        text = basename(file.path),
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = file.path,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    KindChip(kind = file.kind)
    Spacer(Modifier.width(8.dp))
    Text(
      text = "›",
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun TurnDiffBody(
  file: TurnFileRow?,
  diffText: String?,
  diffLoading: Boolean,
  onBackToFiles: () -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    TextButton(onClick = onBackToFiles) { Text(stringResource(R.string.i18n_files_2)) }
    if (file != null) {
      Column(Modifier.weight(1f)) {
        Text(
          text = basename(file.path),
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = file.path,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.width(8.dp))
      KindChip(kind = file.kind)
    }
  }

  when {
    diffLoading -> {
      Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(12.dp))
        Text(text = stringResource(R.string.i18n_loading_diff),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    diffText.isNullOrBlank() -> {
      Text(text = stringResource(R.string.i18n_no_diff_available),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
      )
    }

    else -> {
      val allLines = remember(diffText) { diffText.split('\n') }
      val shownLines = remember(allLines) { allLines.take(MAX_DIFF_LINES) }
      Column(
        Modifier.fillMaxWidth()
          .heightIn(max = 560.dp)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Column(
          Modifier.horizontalScroll(rememberScrollState()).width(IntrinsicSize.Max),
        ) {
          shownLines.forEach { line ->
            Text(
              text = line.ifEmpty { " " },
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = diffLineColor(line),
              softWrap = false,
              maxLines = 1,
            )
          }
        }
        if (allLines.size > MAX_DIFF_LINES) {
          Spacer(Modifier.height(8.dp))
          Text(text = stringResource(R.string.i18n_showing_the_first_arg_of_arg_lines, MAX_DIFF_LINES, allLines.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(Modifier.height(16.dp))
      }
    }
  }
}

@Composable
private fun KindChip(kind: String?) {
  val colors = MaterialTheme.colorScheme
  val normalized = kind?.trim()?.lowercase()
  val (container, content) = when (normalized) {
    "added" -> colors.primaryContainer to colors.onPrimaryContainer
    "deleted" -> colors.errorContainer to colors.onErrorContainer
    "modified" -> colors.tertiaryContainer to colors.onTertiaryContainer
    else -> colors.surfaceVariant to colors.onSurfaceVariant
  }
  val label = normalized?.takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() }
    ?: "Changed"
  Box(
    modifier = Modifier
      .background(container, CircleShape)
      .padding(horizontal = 8.dp, vertical = 2.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = content,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}

@Composable
private fun diffLineColor(line: String) = when {
  line.startsWith("@@") -> MaterialTheme.colorScheme.tertiary
  line.startsWith("+") && !line.startsWith("+++") -> MaterialTheme.colorScheme.primary
  line.startsWith("-") && !line.startsWith("---") -> MaterialTheme.colorScheme.error
  else -> MaterialTheme.colorScheme.onSurface
}

private fun basename(path: String): String {
  val trimmed = path.trimEnd('/', '\\')
  val at = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
  return if (at == -1) trimmed.ifEmpty { path } else trimmed.substring(at + 1)
}

private const val MAX_DIFF_LINES = 2000
