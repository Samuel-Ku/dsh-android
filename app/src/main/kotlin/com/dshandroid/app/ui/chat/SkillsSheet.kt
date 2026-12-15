package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One host-provided skill, flattened for display in [SkillsSheet].
 *
 * [description] and [whenToUse] fall back to placeholder/metadata use when
 * null or blank; [workspace] renders as a small badge when present;
 * [source] renders as small text when non-blank; [modelInvocable] is the
 * host-reported model-call permission (`true` model-invocable, `false`
 * disabled, null unknown).
 */
data class SkillRow(
  val id: String,
  val name: String,
  val description: String?,
  val whenToUse: String?,
  val workspace: String?,
  val source: String?,
  val modelInvocable: Boolean?,
)

/**
 * The readable detail of one skill, flattened for display in [SkillsSheet].
 *
 * [content] is the skill body shown as plain text (never executed) and is
 * null when the host provided no readable body; [truncated] marks a body
 * cut short by the host. [description] and [whenToUse] render as metadata
 * sections when non-blank. [modelInvocable] / [userInvocable] are the
 * host-reported call permissions (`true` allowed, `false` disabled, null
 * unknown).
 */
data class SkillDetailUi(
  val content: String?,
  val truncated: Boolean,
  val modelInvocable: Boolean?,
  val userInvocable: Boolean?,
  val description: String?,
  val whenToUse: String?,
)

/**
 * Read-only bottom-sheet browser for the host's skills.
 *
 * Skill text is displayed as text and never executed. In list mode
 * ([detail] null and not [detailLoading]) the sheet lists [rows] keyed by
 * [SkillRow.id]: the name in bold, the source in small text when
 * non-blank, the description (at most two lines, falling back to
 * "No description"), a badges row (a primary "Model-invocable" chip when
 * [SkillRow.modelInvocable] is true, error-colored "Disabled" text when
 * false, nothing when unknown, plus the workspace in small text when
 * present). Tapping a row calls [onSelect]. With nothing loading, an
 * empty list shows "No skills provided by this host.".
 *
 * In detail mode ([detail] non-null or [detailLoading]) the sheet shows
 * a "Skill details" title (it does not know the selected row's name), the
 * description and "When to use" sections when present, an invocable meta
 * line (`Model: allowed/disabled/unknown · Manual: ...`), and the body
 * as scrollable monospace-ish text — or "No readable body for this
 * skill." when there is none, plus a truncation note when [SkillDetailUi]
 * is truncated. While [detailLoading] a spinner with "Loading skill…"
 * replaces the body; a non-blank [detailError] shows the error with a
 * Retry action calling [onRefresh].
 *
 * The header carries a Refresh action in list mode (hidden in detail)
 * and a Close action that always dismisses the sheet via [onDismiss];
 * detail mode additionally offers a "‹ Back" action calling [onBack].
 * A non-blank [error] renders above the list in the error color, and
 * [loading] shows a spinner row (as the only content while the list is
 * empty, otherwise heading the stale list). The caller owns loading the
 * list and detail, selecting rows, and dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillsSheet(
  rows: List<SkillRow>,
  loading: Boolean,
  error: String?,
  detail: SkillDetailUi?,
  detailLoading: Boolean,
  detailError: String?,
  onSelect: (SkillRow) -> Unit,
  onBack: () -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val inDetail = detail != null || detailLoading

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (inDetail) {
          TextButton(onClick = onBack) { Text(stringResource(R.string.market_back)) }
        }
        Text(
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.chat_menu_skills),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        if (!inDetail) {
          TextButton(onClick = onRefresh, enabled = !loading) { Text(stringResource(R.string.i18n_refresh)) }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.i18n_close)) }
      }

      if (inDetail) {
        SkillDetailContent(
          detail = detail,
          detailLoading = detailLoading,
          detailError = detailError,
          onRefresh = onRefresh,
        )
      } else {
        error?.takeIf { it.isNotBlank() }?.let { errorText ->
          Text(
            text = errorText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
          )
        }

        when {
          loading && rows.isEmpty() -> {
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

          rows.isEmpty() -> {
            Text(text = stringResource(R.string.i18n_no_skills_provided_by_this_host),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp),
            )
          }

          else -> {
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
              items(rows, key = { it.id }, contentType = { "skill" }) { row ->
                SkillRowItem(row = row, onSelect = onSelect)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SkillRowItem(
  row: SkillRow,
  onSelect: (SkillRow) -> Unit,
) {
  Row(
    Modifier.fillMaxWidth()
      .clickable { onSelect(row) }
      .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        text = row.name,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      row.source?.takeIf { it.isNotBlank() }?.let { sourceText ->
        Text(
          text = sourceText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      val descriptionText = row.description?.takeIf { it.isNotBlank() }
      Text(
        text = descriptionText ?: stringResource(R.string.i18n_no_description),
        style = MaterialTheme.typography.bodyMedium,
        color = if (descriptionText == null) {
          MaterialTheme.colorScheme.onSurfaceVariant
        } else {
          MaterialTheme.colorScheme.onSurface
        },
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      val workspaceText = row.workspace?.takeIf { it.isNotBlank() }
      if (row.modelInvocable != null || workspaceText != null) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          when (row.modelInvocable) {
            true -> {
              Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(percent = 50),
              ) {
                Text(text = stringResource(R.string.i18n_model_invocable),
                  style = MaterialTheme.typography.labelSmall,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
              }
            }
            false -> {
              Text(text = stringResource(R.string.i18n_disabled),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
              )
            }
            null -> Unit
          }
          if (row.modelInvocable != null && workspaceText != null) {
            Spacer(Modifier.width(8.dp))
          }
          workspaceText?.let { workspace ->
            Text(
              text = workspace,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
    Spacer(Modifier.width(8.dp))
    Text(
      text = "›",
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun SkillDetailContent(
  detail: SkillDetailUi?,
  detailLoading: Boolean,
  detailError: String?,
  onRefresh: () -> Unit,
) {
  val errorText = detailError?.takeIf { it.isNotBlank() }

  Column(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
  ) {
    Text(text = stringResource(R.string.i18n_skill_details),
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
    )

    when {
      detailLoading -> {
        Row(
          Modifier.fillMaxWidth().padding(vertical = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(Modifier.size(18.dp))
          Spacer(Modifier.width(12.dp))
          Text(text = stringResource(R.string.i18n_loading_skill),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      errorText != null -> {
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(vertical = 8.dp),
        )
        TextButton(onClick = onRefresh) { Text(stringResource(R.string.i18n_retry)) }
      }

      detail != null -> {
        detail.description?.takeIf { it.isNotBlank() }?.let { descriptionText ->
          Spacer(Modifier.height(8.dp))
          Text(
            text = descriptionText,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
        detail.whenToUse?.takeIf { it.isNotBlank() }?.let { whenToUseText ->
          Spacer(Modifier.height(12.dp))
          Text(text = stringResource(R.string.i18n_when_to_use),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          Spacer(Modifier.height(4.dp))
          Text(
            text = whenToUseText,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
        Spacer(Modifier.height(12.dp))
        Text(
          text = stringResource(R.string.i18n_skill_model_manual, invocableLabel(detail.modelInvocable), invocableLabel(detail.userInvocable)),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        val contentText = detail.content?.takeIf { it.isNotEmpty() }
        if (contentText == null) {
          Text(text = stringResource(R.string.i18n_no_readable_body_for_this_skill),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          Text(
            text = contentText,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth()
              .heightIn(max = 400.dp)
              .verticalScroll(rememberScrollState()),
          )
        }
        if (detail.truncated) {
          Spacer(Modifier.height(8.dp))
          Text(text = stringResource(R.string.i18n_showing_first_100_000_characters),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    Spacer(Modifier.height(16.dp))
  }
}

@Composable
private fun invocableLabel(value: Boolean?): String = when (value) {
  true -> stringResource(R.string.i18n_invocable_allowed)
  false -> stringResource(R.string.i18n_invocable_disabled)
  null -> stringResource(R.string.i18n_unknown)
}
