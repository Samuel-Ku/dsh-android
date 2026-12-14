package com.dshandroid.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R
import com.dshandroid.app.data.MarketCategory
import com.dshandroid.app.data.MarketIndex
import com.dshandroid.app.data.MarketIndexes
import com.dshandroid.app.data.MarketItem
import com.dshandroid.app.data.PluginDetails
import com.dshandroid.app.data.PluginReadme
import com.dshandroid.app.data.MarketSort

/**
 * Read-only plugin market browser (ticket #17): indexes selector, market
 * list, details view, and README rendered as plain text. Browsing only —
 * this sheet has no install/update/remove actions; execution stays on the
 * desktop by design. README text is shown as a plain [Text], never as
 * markup, exactly like the skills center.
 *
 * List mode shows the search field, the index-source chips (sources with
 * an error code are shown disabled), category and sort chips, and the
 * items; tapping a row calls [onOpenDetails]. When the host advertises no
 * usable index the sheet explains that instead of showing an empty list
 * as if it were a result. Detail mode ([details] non-null or loading)
 * shows the plugin facts and a "Read README" action calling [onLoadReadme]
 * for the details' package name; [onBack] returns to the list.
 */
/**
 * Read-only slice of the ViewModel market state, bundled so the sheet takes
 * two holders instead of 28 flat parameters. The VM's own flat state fields
 * and loader signatures stay unchanged (state restructuring is blueprint
 * S2-S4's job); AppRoot packs them here at the call site.
 */
data class PluginMarketUiState(
  val indexes: MarketIndexes?,
  val selectedIndexUrl: String?,
  val indexTitle: String?,
  val items: List<MarketItem>,
  val categories: List<MarketCategory>,
  val selectedCategory: String?,
  val sort: MarketSort?,
  val query: String,
  val offset: Int,
  val nextOffset: Int?,
  val loading: Boolean,
  val error: String?,
  val details: PluginDetails?,
  val detailsLoading: Boolean,
  val detailsError: String?,
  val readme: PluginReadme?,
  val readmeLoading: Boolean,
  val readmeError: String?,
)

/** Market sheet callbacks, bundled alongside [PluginMarketUiState]. */
data class PluginMarketActions(
  val onSearch: (String) -> Unit,
  val onSelectIndex: (String) -> Unit,
  val onSelectCategory: (String?) -> Unit,
  val onSelectSort: (MarketSort) -> Unit,
  val onOpenDetails: (MarketItem) -> Unit,
  val onLoadReadme: (String) -> Unit,
  val onPage: (Int) -> Unit,
  val onBack: () -> Unit,
  val onRefresh: () -> Unit,
  val onDismiss: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginMarketSheet(state: PluginMarketUiState, actions: PluginMarketActions) {
  val indexes = state.indexes
  val selectedIndexUrl = state.selectedIndexUrl
  val indexTitle = state.indexTitle
  val items = state.items
  val categories = state.categories
  val selectedCategory = state.selectedCategory
  val sort = state.sort
  val query = state.query
  val offset = state.offset
  val nextOffset = state.nextOffset
  val loading = state.loading
  val error = state.error
  val details = state.details
  val detailsLoading = state.detailsLoading
  val detailsError = state.detailsError
  val readme = state.readme
  val readmeLoading = state.readmeLoading
  val readmeError = state.readmeError
  val onSearch = actions.onSearch
  val onSelectIndex = actions.onSelectIndex
  val onSelectCategory = actions.onSelectCategory
  val onSelectSort = actions.onSelectSort
  val onOpenDetails = actions.onOpenDetails
  val onLoadReadme = actions.onLoadReadme
  val onPage = actions.onPage
  val onBack = actions.onBack
  val onRefresh = actions.onRefresh
  val onDismiss = actions.onDismiss
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val inDetail = details != null || detailsLoading || !detailsError.isNullOrBlank()
  var searchText by remember { mutableStateOf(query) }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        if (inDetail) {
          TextButton(onClick = onBack) { Text(stringResource(R.string.market_back)) }
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.sheet_plugin_market),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          if (!inDetail) {
            Text(
              text = stringResource(R.string.market_read_only_subtitle),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (!inDetail) {
          TextButton(onClick = onRefresh, enabled = !loading) { Text(stringResource(R.string.common_refresh)) }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
      }

      if (inDetail) {
        PluginDetailContent(
          details = details,
          detailsLoading = detailsLoading,
          detailsError = detailsError,
          readme = readme,
          readmeLoading = readmeLoading,
          readmeError = readmeError,
          onLoadReadme = onLoadReadme,
          onRetry = onBack,
        )
      } else {
        SheetErrorText(error, modifier = Modifier.padding(horizontal = 16.dp))

        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
          OutlinedTextField(
            value = searchText,
            onValueChange = { searchText = it },
            label = { Text(stringResource(R.string.market_search_label)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = { onSearch(searchText.trim()) }, enabled = !loading) {
            Text(stringResource(R.string.market_search_btn))
          }
        }

        when {
          loading && indexes == null && items.isEmpty() -> {
            Row(
              Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CircularProgressIndicator(Modifier.size(18.dp))
              Spacer(Modifier.width(12.dp))
              Text(stringResource(R.string.market_loading), style = MaterialTheme.typography.bodyMedium)
            }
          }

          indexes != null && !indexes.available -> {
            Text(
              text = stringResource(R.string.market_discovery_unavailable),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
          }

          indexes != null && indexes.indexes.isEmpty() -> {
            Text(
              text = stringResource(R.string.market_no_indexes),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
          }

          else -> {
            indexes?.let { state ->
              if (state.indexes.isNotEmpty()) {
                Text(
                  text = stringResource(R.string.market_index_source),
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(
                  modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  state.indexes.forEach { index -> MarketIndexChip(index, index.url == selectedIndexUrl, onSelectIndex) }
                }
              }
            }
            indexTitle?.takeIf { it.isNotBlank() }?.let { title ->
              Text(
                text = stringResource(R.string.market_source_note, title),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
              )
            }

            if (categories.isNotEmpty()) {
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                  .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                MarketChip(stringResource(R.string.market_all_categories), selectedCategory == null) { onSelectCategory(null) }
                categories.forEach { category ->
                  MarketChip(
                    label = category.title ?: category.id,
                    selected = category.id == selectedCategory,
                  ) { onSelectCategory(category.id) }
                }
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              MarketChip(stringResource(R.string.market_sort_index), sort == MarketSort.INDEX || sort == null && query.isBlank()) { onSelectSort(MarketSort.INDEX) }
              MarketChip(stringResource(R.string.market_sort_relevance), sort == MarketSort.RELEVANCE || sort == null && query.isNotBlank()) { onSelectSort(MarketSort.RELEVANCE) }
              MarketChip(stringResource(R.string.market_sort_published), sort == MarketSort.PUBLISHED) { onSelectSort(MarketSort.PUBLISHED) }
            }

            if (loading) {
              Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                CircularProgressIndicator(Modifier.size(16.dp))
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.market_updating), style = MaterialTheme.typography.bodySmall)
              }
            }

            if (items.isEmpty() && !loading) {
              Text(
                text = stringResource(R.string.market_no_results),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
              )
            }

            items.forEach { item ->
              MarketItemRow(item = item, onOpenDetails = onOpenDetails)
            }

            if (offset > 0 || nextOffset != null) {
              Row(modifier = Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                  onClick = { onPage(maxOf(0, offset - 20)) },
                  enabled = !loading && offset > 0,
                ) { Text(stringResource(R.string.market_prev)) }
                TextButton(
                  onClick = { nextOffset?.let(onPage) },
                  enabled = !loading && nextOffset != null,
                ) { Text(stringResource(R.string.market_next)) }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MarketChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
  TextButton(onClick = onClick, enabled = enabled) {
    Text(
      text = if (selected) "● $label" else label,
      color = if (enabled) {
        MaterialTheme.colorScheme.onSurface
      } else {
        MaterialTheme.colorScheme.onSurfaceVariant
      },
    )
  }
}

@Composable
private fun MarketIndexChip(index: MarketIndex, selected: Boolean, onSelect: (String) -> Unit) {
  val usable = index.code == null
  MarketChip(
    label = index.title ?: index.url,
    selected = selected && usable,
    enabled = usable,
    onClick = { onSelect(index.url) },
  )
}

@Composable
private fun MarketItemRow(item: MarketItem, onOpenDetails: (MarketItem) -> Unit) {
  Column(
    modifier = Modifier.fillMaxWidth().clickable { onOpenDetails(item) }
      .padding(horizontal = 16.dp, vertical = 8.dp),
  ) {
    Text(
      text = item.title ?: item.name,
      style = MaterialTheme.typography.bodyLarge,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    item.description?.takeIf { it.isNotBlank() }?.let { description ->
      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    val compat = when (item.compatible) {
      true -> stringResource(R.string.market_compatible)
      false -> stringResource(R.string.market_incompatible)
      null -> stringResource(R.string.market_compat_unknown)
    }
    val status = item.installationStatus?.let { raw ->
      when (raw) {
        "not-installed" -> stringResource(R.string.market_status_not_installed)
        "installed" -> stringResource(R.string.market_status_installed)
        "update-available" -> stringResource(R.string.market_status_update_available)
        "different-version" -> stringResource(R.string.market_status_different_version)
        "provided" -> stringResource(R.string.market_status_provided)
        else -> raw
      }
    } ?: stringResource(R.string.market_install_unknown)
    val sourceNote = if (item.installSupported == false) stringResource(R.string.market_non_npm_source) else ""
    Text(
      text = "${item.name} · ${item.version ?: "?"} · $status · $compat$sourceNote",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 2,
    )
  }
}

@Composable
private fun PluginDetailContent(
  details: PluginDetails?,
  detailsLoading: Boolean,
  detailsError: String?,
  readme: PluginReadme?,
  readmeLoading: Boolean,
  readmeError: String?,
  onLoadReadme: (String) -> Unit,
  onRetry: () -> Unit,
) {
  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
    when {
      detailsLoading -> {
        Row(
          Modifier.fillMaxWidth().padding(vertical = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(Modifier.size(18.dp))
          Spacer(Modifier.width(12.dp))
          Text(stringResource(R.string.market_details_loading), style = MaterialTheme.typography.bodyMedium)
        }
      }

      !detailsError.isNullOrBlank() && details == null -> {
        SheetErrorText(
          detailsError,
          modifier = Modifier.padding(vertical = 8.dp),
          style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.market_back_to_list)) }
      }

      details != null -> {
        Text(
          text = "${details.name} @ ${details.version ?: "?"}",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        details.description?.takeIf { it.isNotBlank() }?.let { description ->
          Spacer(Modifier.height(4.dp))
          Text(text = description, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(8.dp))
        Text(
          text = stringResource(R.string.market_license_format, details.license ?: stringResource(R.string.market_not_declared)) + " · " +
            stringResource(if (details.bundle == true) R.string.market_dsh_bundle else R.string.market_no_bundle),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (details.engines.isNotEmpty()) {
          Text(
            text = stringResource(R.string.market_requires_format, details.engines.entries.joinToString(", ") { "${it.key} ${it.value}" }),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (details.peers.isNotEmpty()) {
          Text(
            text = stringResource(R.string.market_peers_format, details.peers.entries.joinToString(", ") { "${it.key} ${it.value}" }),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        details.homepage?.takeIf { it.startsWith("https://") }?.let { homepage ->
          Text(
            text = homepage,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = stringResource(R.string.market_plugin_code_note),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 6.dp),
        )

        Spacer(Modifier.height(10.dp))
        HorizontalDivider()
        Spacer(Modifier.height(10.dp))

        if (readme == null && !readmeLoading && readmeError.isNullOrBlank()) {
          Button(onClick = { onLoadReadme(details.name) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.market_read_readme))
          }
        }
        when {
          readmeLoading -> {
            Row(
              Modifier.fillMaxWidth().padding(vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CircularProgressIndicator(Modifier.size(18.dp))
              Spacer(Modifier.width(12.dp))
              Text(stringResource(R.string.market_readme_loading), style = MaterialTheme.typography.bodyMedium)
            }
          }

          !readmeError.isNullOrBlank() -> {
            SheetErrorText(readmeError)
            TextButton(onClick = { onLoadReadme(details.name) }) { Text(stringResource(R.string.market_retry_readme)) }
          }

          readme != null && !readme.available -> {
            Text(
              text = stringResource(R.string.market_no_readme),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          readme != null -> {
            readme.version?.takeIf { it.isNotBlank() }?.let { version ->
              Text(
                text = stringResource(R.string.market_readme_header, version) +
                if (readme.truncated) stringResource(R.string.market_readme_truncated_suffix) else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(Modifier.height(6.dp))
            }
            Text(
              text = readme.content ?: "",
              style = MaterialTheme.typography.bodySmall,
              fontFamily = FontFamily.Monospace,
            )
          }
        }
      }
    }
  }
}
