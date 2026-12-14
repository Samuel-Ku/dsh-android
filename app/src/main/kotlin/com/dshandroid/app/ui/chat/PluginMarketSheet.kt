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
import com.dshandroid.app.data.MarketCategory
import com.dshandroid.app.data.MarketIndex
import com.dshandroid.app.data.MarketIndexes
import com.dshandroid.app.data.MarketItem
import com.dshandroid.app.data.PluginDetails
import com.dshandroid.app.data.PluginReadme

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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginMarketSheet(
  indexes: MarketIndexes?,
  selectedIndexUrl: String?,
  indexTitle: String?,
  items: List<MarketItem>,
  categories: List<MarketCategory>,
  selectedCategory: String?,
  sort: String,
  query: String,
  offset: Int,
  nextOffset: Int?,
  loading: Boolean,
  error: String?,
  details: PluginDetails?,
  detailsLoading: Boolean,
  detailsError: String?,
  readme: PluginReadme?,
  readmeLoading: Boolean,
  readmeError: String?,
  onSearch: (String) -> Unit,
  onSelectIndex: (String) -> Unit,
  onSelectCategory: (String?) -> Unit,
  onSelectSort: (String) -> Unit,
  onOpenDetails: (MarketItem) -> Unit,
  onLoadReadme: (String) -> Unit,
  onPage: (Int) -> Unit,
  onBack: () -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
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
          TextButton(onClick = onBack) { Text("‹ Back") }
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Plugin market",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          if (!inDetail) {
            Text(
              text = "Read-only catalog · installs stay on the desktop",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (!inDetail) {
          TextButton(onClick = onRefresh, enabled = !loading) { Text("↻ Refresh") }
        }
        TextButton(onClick = onDismiss) { Text("✕ Close") }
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
        error?.takeIf { it.isNotBlank() }?.let { errorText ->
          Text(
            text = errorText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp),
          )
        }

        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
          OutlinedTextField(
            value = searchText,
            onValueChange = { searchText = it },
            label = { Text("Search or full package name") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = { onSearch(searchText.trim()) }, enabled = !loading) {
            Text("Search")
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
              Text("Loading market…", style = MaterialTheme.typography.bodyMedium)
            }
          }

          indexes != null && !indexes.available -> {
            Text(
              text = "This host has not enabled official plugin discovery. " +
                "You can still look up a full package name on the desktop host.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
          }

          indexes != null && indexes.indexes.isEmpty() -> {
            Text(
              text = "No index sources are configured on this host yet. " +
                "Add one on the desktop (host → plugins → discovery → index sources), then search here.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
          }

          else -> {
            indexes?.let { state ->
              if (state.indexes.isNotEmpty()) {
                Text(
                  text = "Index source",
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
                text = "Source: $title. Indexes are third-party claims, not a safety review.",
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
                MarketChip("All categories", selectedCategory == null) { onSelectCategory(null) }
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
              MarketChip("Index order", sort == "index" || sort.isBlank() && query.isBlank()) { onSelectSort("index") }
              MarketChip("Relevance", sort == "relevance" || sort.isBlank() && query.isNotBlank()) { onSelectSort("relevance") }
              MarketChip("Latest published", sort == "published") { onSelectSort("published") }
            }

            if (loading) {
              Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                CircularProgressIndicator(Modifier.size(16.dp))
                Spacer(Modifier.width(12.dp))
                Text("Updating…", style = MaterialTheme.typography.bodySmall)
              }
            }

            if (items.isEmpty() && !loading) {
              Text(
                text = "No plugins found. Try a different search, or a full package name.",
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
                ) { Text("‹ Prev") }
                TextButton(
                  onClick = { nextOffset?.let(onPage) },
                  enabled = !loading && nextOffset != null,
                ) { Text("Next ›") }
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
      true -> "compatible with this host"
      false -> "incompatible with this host"
      null -> "compatibility unknown"
    }
    val status = item.installationStatus?.let { raw ->
      when (raw) {
        "not-installed" -> "not installed"
        "installed" -> "installed"
        "update-available" -> "update available"
        "different-version" -> "different version installed"
        "provided" -> "provided by host"
        else -> raw
      }
    } ?: "install state unknown"
    val sourceNote = if (item.installSupported == false) " · non-npm source (desktop only)" else ""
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
          Text("Loading details…", style = MaterialTheme.typography.bodyMedium)
        }
      }

      !detailsError.isNullOrBlank() && details == null -> {
        Text(
          text = detailsError,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(vertical = 8.dp),
        )
        TextButton(onClick = onRetry) { Text("Back to list") }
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
          text = "License: ${details.license ?: "not declared"} · " +
            if (details.bundle == true) "DSH bundle" else "no DSH bundle declared",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (details.engines.isNotEmpty()) {
          Text(
            text = "Requires: ${details.engines.entries.joinToString(", ") { "${it.key} ${it.value}" }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (details.peers.isNotEmpty()) {
          Text(
            text = "Peers: ${details.peers.entries.joinToString(", ") { "${it.key} ${it.value}" }}",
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
          text = "Plugin code runs on the DSH host. Install scripts are disabled by default; " +
            "plugins needing extra configuration must be set up on the host. " +
            "Browsing only — installs stay on the desktop.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 6.dp),
        )

        Spacer(Modifier.height(10.dp))
        HorizontalDivider()
        Spacer(Modifier.height(10.dp))

        if (readme == null && !readmeLoading && readmeError.isNullOrBlank()) {
          Button(onClick = { onLoadReadme(details.name) }, modifier = Modifier.fillMaxWidth()) {
            Text("Read README")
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
              Text("Loading README…", style = MaterialTheme.typography.bodyMedium)
            }
          }

          !readmeError.isNullOrBlank() -> {
            Text(
              text = readmeError,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = { onLoadReadme(details.name) }) { Text("Retry README") }
          }

          readme != null && !readme.available -> {
            Text(
              text = "This plugin does not provide a README.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          readme != null -> {
            readme.version?.takeIf { it.isNotBlank() }?.let { version ->
              Text(
                text = "npm package README (latest tag: $version)${if (readme.truncated) " · truncated" else ""}",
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
