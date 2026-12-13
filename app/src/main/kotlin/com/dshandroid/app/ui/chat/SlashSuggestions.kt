package com.dshandroid.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One slash-command suggestion shown while the user types a `/…` command.
 *
 * [command] is the bare command name (no leading slash, e.g. `compact`);
 * a leading slash in the value is tolerated and normalized away when
 * filtering/displaying. [hint] is an optional short usage hint shown after
 * the command. [source] identifies where the entry came from
 * (`"command"` for gateway commands, `"skill"` for `skills.list` entries),
 * displayed verbatim as a trailing label.
 */
data class SlashSuggestion(
    val command: String,
    val hint: String? = null,
    val source: String = "command",
)

/**
 * Filters [all] down to the suggestions shown for the in-progress [typed]
 * composer text.
 *
 * Rules (mirroring the desktop/web slash suggestions):
 * - [typed] must be a bare command token: after trimming surrounding
 *   whitespace it starts with `/` and contains no further whitespace or
 *   `/` (i.e. the user has not typed an argument yet). Anything else —
 *   plain text, `/cmd some argument`, `//x` — yields an empty list.
 * - Matching is a case-insensitive prefix match on the command name
 *   without its slash; a lone `/` therefore matches every entry.
 * - Blank command names are skipped and duplicates (case-insensitive)
 *   keep the first occurrence, so callers should pass higher-priority
 *   sources (commands) before lower-priority ones (skills).
 * - At most [MAX_SUGGESTIONS] (8) entries are returned, in input order.
 *
 * Pure and allocation-light: safe to call on every keystroke (e.g. inside
 * `remember(composerText, catalog)`), no I/O.
 */
fun filterSuggestions(all: List<SlashSuggestion>, typed: String): List<SlashSuggestion> {
    val query = typed.trim()
    if (!query.startsWith("/")) return emptyList()
    val prefix = query.removePrefix("/").lowercase()
    if (prefix.any { it.isWhitespace() || it == '/' }) return emptyList()

    val seen = HashSet<String>()
    val results = ArrayList<SlashSuggestion>(MAX_SUGGESTIONS)
    for (item in all) {
        val name = item.command.trim().trimStart('/').lowercase()
        if (name.isEmpty() || !name.startsWith(prefix)) continue
        if (!seen.add(name)) continue
        results.add(item)
        if (results.size >= MAX_SUGGESTIONS) break
    }
    return results
}

/** Maximum number of suggestions shown at once. */
const val MAX_SUGGESTIONS = 8

/**
 * Compact vertical list of tappable suggestion rows for placement directly
 * above the composer.
 *
 * Each row shows `/<command>` (monospace), the [SlashSuggestion.hint] when
 * present, and the [SlashSuggestion.source] as a trailing label; tapping a
 * row reports the picked [SlashSuggestion] via [onPick] (the caller
 * typically replaces the composer text with `/<command> `). Renders
 * nothing when [suggestions] is empty, so it can be placed
 * unconditionally and driven purely by [filterSuggestions].
 */
@Composable
fun SlashSuggestionRow(
    suggestions: List<SlashSuggestion>,
    onPick: (SlashSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (suggestions.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        suggestions.forEach { suggestion ->
            val displayName = suggestion.command.trim().trimStart('/')
            val hint = suggestion.hint?.trim()?.takeIf { it.isNotEmpty() }
            val source = suggestion.source.trim()
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(suggestion) }
                    .semantics {
                        contentDescription = buildString {
                            append("/")
                            append(displayName)
                            if (hint != null) {
                                append(" ")
                                append(hint)
                            }
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "/$displayName",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                )
                if (hint != null) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (source.isNotEmpty()) {
                    Text(
                        text = source,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
