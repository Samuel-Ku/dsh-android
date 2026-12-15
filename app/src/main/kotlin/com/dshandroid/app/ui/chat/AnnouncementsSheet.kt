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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.AnnAnswer
import com.dshandroid.app.data.AnnOption
import com.dshandroid.app.data.AnnQuestion
import com.dshandroid.app.data.AnnSection
import com.dshandroid.app.data.Announcement
import com.dshandroid.app.data.AnnouncementPoll
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bottom-sheet announcements board.
 *
 * Lists [announcements] keyed by [Announcement.id]: bold title, small
 * publication date (when published), summary text when present, expandable
 * sections (initially expanded per [AnnSection.expanded]), body content when
 * there is no summary, and an outlined action button when the announcement
 * carries a link.
 *
 * An announcement with a poll either shows a recorded-vote note (when its id
 * is in [votedIds]) or a voting form built from the poll questions — radio
 * rows for single-choice, checkbox rows for multiple-choice (bounded by the
 * question max), and a text field for free text. Submitting forwards the
 * collected [AnnAnswer]s to [onSubmitVote]; answer validation beyond the
 * required-question check computed here is the caller's responsibility.
 *
 * [error] is shown above the list, [loading] shows a spinner row, and an
 * empty list (while not loading) shows an empty-state line. The caller owns
 * refreshing, voting, opening links, and dismissing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnouncementsSheet(
  announcements: List<Announcement>,
  votedIds: Set<String>,
  loading: Boolean,
  error: String?,
  submitting: Boolean,
  onSubmitVote: (Announcement, List<AnnAnswer>) -> Unit,
  onOpenUrl: (String) -> Unit,
  onRefresh: () -> Unit,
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
          text = androidx.compose.ui.res.stringResource(com.dshandroid.app.R.string.sheet_announcements),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh) { Text(stringResource(R.string.i18n_refresh)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.i18n_close)) }
      }

      error?.let { errorText ->
        Text(
          text = errorText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      if (loading) {
        Row(
          Modifier.fillMaxWidth().padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(Modifier.size(20.dp))
          Text(text = stringResource(R.string.common_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (!loading && announcements.isEmpty()) {
        Text(text = stringResource(R.string.i18n_no_announcements),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      } else if (announcements.isNotEmpty()) {
        LazyColumn(
          Modifier.fillMaxWidth().heightIn(max = 520.dp),
          contentPadding = PaddingValues(bottom = 16.dp),
        ) {
          items(announcements, key = { it.id }, contentType = { "announcement" }) { announcement ->
            AnnouncementItem(
              announcement = announcement,
              voted = announcement.id in votedIds,
              submitting = submitting,
              onSubmitVote = onSubmitVote,
              onOpenUrl = onOpenUrl,
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
          }
        }
      }
    }
  }
}

@Composable
private fun AnnouncementItem(
  announcement: Announcement,
  voted: Boolean,
  submitting: Boolean,
  onSubmitVote: (Announcement, List<AnnAnswer>) -> Unit,
  onOpenUrl: (String) -> Unit,
) {
  var expandedIndices by remember(announcement.id) {
    mutableStateOf(
      announcement.sections.indices.filter { announcement.sections[it].expanded }.toSet()
    )
  }

  Column(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = announcement.title,
      style = MaterialTheme.typography.bodyLarge,
      fontWeight = FontWeight.Bold,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
    )

    if (announcement.publishedAt > 0L) {
      val dateText = remember(announcement.publishedAt) {
        SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(announcement.publishedAt))
      }
      Text(
        text = dateText,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    announcement.summary?.takeIf { it.isNotBlank() }?.let { summary ->
      Text(text = summary, style = MaterialTheme.typography.bodyMedium)
    }

    announcement.sections.forEachIndexed { index, section ->
      SectionRow(
        section = section,
        expanded = index in expandedIndices,
        onToggle = {
          expandedIndices = if (index in expandedIndices) {
            expandedIndices - index
          } else {
            expandedIndices + index
          }
        },
      )
    }

    if (announcement.summary == null && announcement.content.isNotBlank()) {
      Text(text = announcement.content, style = MaterialTheme.typography.bodyMedium)
    }

    announcement.actionUrl?.let { url ->
      OutlinedButton(
        onClick = { onOpenUrl(url) },
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(announcement.actionText.takeIf { it.isNotBlank() } ?: stringResource(R.string.i18n_open_link))
      }
    }

    announcement.poll?.let { poll ->
      if (voted) {
        Text(text = stringResource(R.string.i18n_thanks_vote_recorded),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        PollForm(
          announcement = announcement,
          poll = poll,
          submitting = submitting,
          onSubmitVote = onSubmitVote,
        )
      }
    }
  }
}

@Composable
private fun SectionRow(section: AnnSection, expanded: Boolean, onToggle: () -> Unit) {
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = if (expanded) "▾" else "▸",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(end = 8.dp),
      )
      Text(
        text = section.title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.weight(1f),
      )
    }
    if (expanded) {
      Text(
        text = section.content,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = 24.dp, top = 2.dp, bottom = 4.dp),
      )
    }
  }
}

@Composable
private fun PollForm(
  announcement: Announcement,
  poll: AnnouncementPoll,
  submitting: Boolean,
  onSubmitVote: (Announcement, List<AnnAnswer>) -> Unit,
) {
  val selected = remember(announcement.id) { mutableStateMapOf<String, Set<String>>() }
  val texts = remember(announcement.id) { mutableStateMapOf<String, String>() }

  val missingRequired = poll.questions.any { question ->
    if (!question.required) {
      false
    } else when (question.type) {
      "text" -> texts[question.id].isNullOrBlank()
      else -> selected[question.id].isNullOrEmpty()
    }
  }
  val canSubmit = !submitting && !missingRequired

  Column(
    Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    val pollHeading = poll.question.takeIf { heading ->
      heading.isNotBlank() &&
        (poll.questions.size > 1 || poll.questions.firstOrNull()?.question != heading)
    }
    pollHeading?.let { heading ->
      Text(
        text = heading,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
      )
    }

    poll.questions.forEach { question ->
      QuestionField(
        question = question,
        selectedIds = selected[question.id].orEmpty(),
        text = texts[question.id].orEmpty(),
        onSelectSingle = { option ->
          selected[question.id] = setOf(option.id)
        },
        onToggleMultiple = { option ->
          val current = selected[question.id].orEmpty()
          selected[question.id] = when {
            option.id in current -> current - option.id
            question.max <= 0 || current.size < question.max -> current + option.id
            else -> current
          }
        },
        onTextChange = { value -> texts[question.id] = value },
      )
    }

    Button(
      onClick = { onSubmitVote(announcement, collectAnswers(poll, selected, texts)) },
      enabled = canSubmit,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(if (submitting) stringResource(R.string.i18n_submitting) else stringResource(R.string.i18n_submit_vote))
    }
  }
}

@Composable
private fun QuestionField(
  question: AnnQuestion,
  selectedIds: Set<String>,
  text: String,
  onSelectSingle: (AnnOption) -> Unit,
  onToggleMultiple: (AnnOption) -> Unit,
  onTextChange: (String) -> Unit,
) {
  Column(
    Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = question.question + if (question.required) " *" else "",
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.SemiBold,
    )

    when (question.type) {
      "multiple" -> {
        Text(text = stringResource(R.string.i18n_choose_arg_arg, question.min, question.max),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        question.options.forEach { option ->
          OptionCheckRow(
            option = option,
            checked = option.id in selectedIds,
            onToggle = { onToggleMultiple(option) },
          )
        }
      }
      "text" -> {
        OutlinedTextField(
          value = text,
          onValueChange = onTextChange,
          placeholder = { Text(question.placeholder) },
          modifier = Modifier.fillMaxWidth(),
          maxLines = 3,
        )
      }
      else -> {
        question.options.forEach { option ->
          OptionRadioRow(
            option = option,
            selected = option.id in selectedIds,
            onSelect = { onSelectSingle(option) },
          )
        }
      }
    }
  }
}

@Composable
private fun OptionRadioRow(option: AnnOption, selected: Boolean, onSelect: () -> Unit) {
  Row(
    Modifier.fillMaxWidth()
      .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
      .padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null)
    Column(Modifier.weight(1f)) {
      Text(text = option.label, style = MaterialTheme.typography.bodyMedium)
      if (option.description.isNotBlank()) {
        Text(
          text = option.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun OptionCheckRow(option: AnnOption, checked: Boolean, onToggle: () -> Unit) {
  Row(
    Modifier.fillMaxWidth()
      .toggleable(value = checked, onValueChange = { onToggle() }, role = Role.Checkbox)
      .padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(checked = checked, onCheckedChange = null)
    Column(Modifier.weight(1f)) {
      Text(text = option.label, style = MaterialTheme.typography.bodyMedium)
      if (option.description.isNotBlank()) {
        Text(
          text = option.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

private fun collectAnswers(
  poll: AnnouncementPoll,
  selected: Map<String, Set<String>>,
  texts: Map<String, String>,
): List<AnnAnswer> = poll.questions.mapNotNull { question ->
  when (question.type) {
    "text" -> texts[question.id]?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
      AnnAnswer(questionId = question.id, text = value)
    }
    else -> {
      val selection = selected[question.id].orEmpty()
      if (selection.isEmpty()) {
        null
      } else {
        AnnAnswer(
          questionId = question.id,
          optionIds = question.options.map { it.id }.filter { it in selection },
        )
      }
    }
  }
}
