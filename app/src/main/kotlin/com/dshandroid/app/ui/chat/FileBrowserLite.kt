package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/**
 * Lite file browser sheet for the gateway `GET /fs/list` endpoint.
 *
 * Verified contract (dsh-Remote/gateway.js in the reference checkout;
 * line numbers refer to that file):
 * - Routing: paths under `/fs/` are dispatched to `serveFs`
 *   (gateway.js:8724), which
 *   maps sub-path `/list` to `fsList` (gateway.js:7513; `fsList` is defined
 *   at gateway.js:6655).
 * - Request: GET only — any other method gets 405 (gateway.js:6656-6660).
 *   The directory is the `path` query parameter
 *   (`url.searchParams.get('path') ?? ''`, gateway.js:6662). An empty path
 *   (or `~`) resolves to the first configured FS root, a relative path
 *   resolves against that first root, and the result must lie inside a
 *   configured root or a registered DSH workspace, otherwise the gateway
 *   answers 403 `{"error":"forbidden"}` (gateway.js:6586-6601, 6663).
 *   The desktop client omits the parameter entirely for the default root
 *   (public/desktop/desktop.js:3915, via `fsApiUrl` at desktop.js:3725-3731).
 * - Auth: `fsAuthorized` (gateway.js:6661, 6502-6511) requires the same
 *   Bearer token as the rest of the gateway (`authorized`/`tokenOf`,
 *   gateway.js:2411-2444); failure is 401 `{"error":"unauthorized"}`.
 *   The desktop client sends `Authorization: Bearer <token>` plus
 *   `x-dsh-remote-client: web` (desktop.js:3732-3734); Android callers use
 *   the app's standard gateway headers instead (`x-dsh-remote-client: app`,
 *   built by net/NetSupport.kt).
 * - Success (200, gateway.js:6706-6712):
 *   `{"path": <abs dir>, "entries": [{"name": String, "path": <abs path>,
 *   "type": "dir"|"file", "size": <bytes, 0 for dirs>, "mtimeMs": Long}],
 *   "roots": [String], "platform": String, "separator": "/"|"\\"}`
 *   Entries are sorted directories-first, then by name (gateway.js:6702-6705);
 *   non-file/non-directory entries and symlinks escaping the roots are
 *   skipped server-side (gateway.js:6683-6688). The desktop client renders
 *   `data.entries` with `e.type === 'dir'`, `e.path`, and `fmtSize(e.size)`
 *   (desktop.js:3920-3935).
 * - Errors are JSON `{"error": String}` (fsJson, gateway.js:6496-6500):
 *   403 forbidden/permission-denied, 404 not-found, 400 not-a-directory
 *   (gateway.js:6663-6675).
 *
 * Networking (the OkHttp call to `{base}/fs/list?path=...`) lives in the
 * caller's client layer; this file only parses the response body defensively
 * ([parseFsList]) and renders it ([FileBrowserLite]).
 */

/** One row of a `/fs/list` response. [sizeBytes] is null when the wire omitted it. */
data class FsEntry(
  val name: String,
  val path: String,
  val isDir: Boolean,
  val sizeBytes: Long?,
)

private val fsListJson = Json {
  ignoreUnknownKeys = true
  isLenient = true
}

/**
 * Parses a `/fs/list` response body into entries. Never throws: malformed
 * JSON or an unrecognized shape yields an empty list.
 *
 * Accepts the verified gateway shape (`{"entries":[...]}` — see the file
 * header) plus plausible variants: a bare top-level array, or the array
 * under `items`/`files`/`list`/`children`/`data`, optionally wrapped in
 * `value`/`result` envelopes. Per entry: name from `name` (falling back to
 * the basename of `path`), path from `path` (falling back to joining the
 * envelope's directory path), directory-ness from a boolean
 * `isDir`/`isDirectory`/`dir` field or the `type`/`kind` string
 * (`"dir"`/`"directory"`/`"folder"` vs `"file"`), and size from
 * `sizeBytes`/`size`/`bytes`/`length`. Bare string elements are treated as
 * file paths. Duplicate paths are dropped (first wins) and `.`/`..` rows
 * are skipped.
 */
fun parseFsList(jsonText: String): List<FsEntry> {
  if (jsonText.isBlank()) return emptyList()
  val root = try {
    fsListJson.parseToJsonElement(jsonText)
  } catch (_: Exception) {
    return emptyList()
  }
  return try {
    val (elements, parentPath, separator) = extractFsListArray(root, depth = 0) ?: return emptyList()
    val seen = HashSet<String>()
    val out = ArrayList<FsEntry>(elements.size)
    for (el in elements) {
      val entry = parseFsEntry(el, parentPath, separator) ?: continue
      if (seen.add(entry.path)) out += entry
    }
    out
  } catch (_: Exception) {
    emptyList()
  }
}

/**
 * Locates the entry array in a `/fs/list` body, unwrapping `value`/`result`
 * envelopes. Returns the array plus the envelope's directory path and path
 * separator (used only as fallbacks for entries missing their own path).
 */
private fun extractFsListArray(el: JsonElement, depth: Int): Triple<JsonArray, String, String>? {
  if (depth > 4) return null
  return when (el) {
    is JsonArray -> Triple(el, "", "")
    is JsonObject -> {
      val parentPath = el.fsStr("path") ?: ""
      val separator = el.fsStr("separator") ?: ""
      val direct = listOf("entries", "items", "files", "list", "children", "data")
        .firstNotNullOfOrNull { name -> el[name] as? JsonArray }
      if (direct != null) {
        Triple(direct, parentPath, separator)
      } else {
        val next = el["value"]
          ?: (el["result"] as? JsonObject)?.let { it["value"] ?: it }
          ?: el["result"]
        val inner = next?.let { extractFsListArray(it, depth + 1) }
        inner?.let { (arr, p, s) -> Triple(arr, p.ifBlank { parentPath }, s.ifBlank { separator }) }
      }
    }
    else -> null
  }
}

private fun parseFsEntry(el: JsonElement, parentPath: String, separator: String): FsEntry? {
  return when (el) {
    is JsonPrimitive -> {
      // Bare string element: a file path (or a directory if it ends with a separator).
      val raw = el.contentOrNull?.trim().orEmpty()
      if (raw.isEmpty()) null else FsEntry(
        name = fsBaseName(raw).ifBlank { raw },
        path = raw,
        isDir = raw.endsWith("/") || raw.endsWith("\\"),
        sizeBytes = null,
      )
    }
    is JsonObject -> {
      val rawPath = el.fsFirstStr("path", "fullPath", "location") ?: ""
      val rawName = el.fsFirstStr("name", "fileName", "title") ?: ""
      val name = rawName.ifBlank { fsBaseName(rawPath) }
      if (name.isBlank() || name == "." || name == "..") return null
      val path = rawPath.ifBlank { joinFsPath(parentPath, name, separator) }
      if (path.isBlank()) return null
      val typeText = el.fsFirstStr("type", "kind", "entryType")?.trim()?.lowercase()
      val isDir = el.fsBool("isDir", "isDirectory", "is_dir", "dir", "directory")
        ?: when (typeText) {
          "dir", "directory", "folder" -> true
          "file" -> false
          else -> null
        }
        ?: (path.endsWith("/") || path.endsWith("\\"))
      FsEntry(
        name = name,
        path = path,
        isDir = isDir,
        // The gateway reports size 0 for directories; keep the wire value.
        sizeBytes = el.fsLong("sizeBytes", "size", "bytes", "length", "fileSize"),
      )
    }
    else -> null
  }
}

private fun JsonObject.fsStr(name: String): String? =
  (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.fsFirstStr(vararg names: String): String? =
  names.firstNotNullOfOrNull { fsStr(it)?.takeIf { s -> s.isNotBlank() } }

private fun JsonObject.fsLong(vararg names: String): Long? {
  for (name in names) {
    val prim = this[name] as? JsonPrimitive ?: continue
    prim.longOrNull?.let { return it }
    prim.doubleOrNull?.let { return it.toLong() }
    prim.content.toLongOrNull()?.let { return it }
    prim.content.toDoubleOrNull()?.let { return it.toLong() }
  }
  return null
}

private fun JsonObject.fsBool(vararg names: String): Boolean? {
  for (name in names) {
    val prim = this[name] as? JsonPrimitive ?: continue
    prim.booleanOrNull?.let { return it }
    when (prim.content.trim().lowercase()) {
      "true", "1" -> return true
      "false", "0" -> return false
    }
  }
  return null
}

private fun fsBaseName(path: String): String =
  path.trim().trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')

private fun joinFsPath(parent: String, name: String, separator: String): String {
  if (parent.isBlank()) return name
  val sep = separator.ifBlank { "/" }
  return if (parent.endsWith("/") || parent.endsWith("\\")) parent + name else parent + sep + name
}

/** Formats a byte count for display ("512 B", "1.5 KB", ...); "" when unknown. */
fun formatFsSize(sizeBytes: Long?): String {
  val bytes = sizeBytes ?: return ""
  if (bytes < 0) return ""
  if (bytes < 1024L) return "$bytes B"
  val units = arrayOf("KB", "MB", "GB", "TB", "PB")
  var value = bytes.toDouble() / 1024.0
  var unit = units[0]
  var i = 0
  while (value >= 1024.0 && i < units.lastIndex) {
    value /= 1024.0
    i++
    unit = units[i]
  }
  return String.format(Locale.US, "%.1f %s", value, unit)
}

/**
 * True when [currentPath] is a filesystem root (blank — the gateway default
 * root — `~`, `/`, or a Windows drive root like `C:\`), so there is nowhere
 * to navigate up to. The caller owns the real root set (gateway `roots`);
 * this is purely a display heuristic for the up row.
 */
private fun isFsRootPath(currentPath: String): Boolean {
  val trimmed = currentPath.trim()
  if (trimmed.isEmpty() || trimmed == "~" || trimmed == ".") return true
  val normalized = trimmed.replace('\\', '/')
  if (normalized == "/" || normalized == "//") return true
  return normalized.matches(Regex("^[A-Za-z]:/?$"))
}

/**
 * Bottom-sheet file browser: a path header, an optional up-navigation row,
 * and a lazy list of [entries] (directories open via [onOpenDir], files are
 * handed to [onPickFile]). The sheet itself is included here; swipe-dismiss
 * and the close button both call [onClose].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileBrowserLite(
  entries: List<FsEntry>,
  currentPath: String,
  loading: Boolean,
  error: String?,
  onOpenDir: (FsEntry) -> Unit,
  onPickFile: (FsEntry) -> Unit,
  onNavigateUp: () -> Unit,
  onClose: () -> Unit,
  onCreateFolder: ((String) -> Unit)? = null,
  onPreviewFile: ((FsEntry) -> Unit)? = null,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.i18n_files),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Text(
            currentPath.ifBlank { "~" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (onCreateFolder != null) {
          var folderOpen by remember { mutableStateOf(false) }
          var folderName by remember { mutableStateOf("") }
          IconButton(onClick = { folderOpen = true }) { Text("＋📁") }
          if (folderOpen) {
            androidx.compose.material3.AlertDialog(
              onDismissRequest = { folderOpen = false },
              title = { Text(stringResource(R.string.i18n_new_folder)) },
              text = {
                androidx.compose.material3.OutlinedTextField(
                  value = folderName,
                  onValueChange = { folderName = it },
                  label = { Text(stringResource(R.string.i18n_folder_name)) },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth(),
                )
              },
              confirmButton = {
                androidx.compose.material3.TextButton(
                  onClick = { folderOpen = false; onCreateFolder(folderName.trim()); folderName = "" },
                  enabled = folderName.isNotBlank(),
                ) { Text(stringResource(R.string.i18n_create)) }
              },
              dismissButton = { androidx.compose.material3.TextButton(onClick = { folderOpen = false }) { Text(stringResource(R.string.common_cancel)) } },
            )
          }
        }
        IconButton(onClick = onClose) { Text("✕") }
      }
      HorizontalDivider()
      LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        if (loading) {
          item(key = "__loading__", contentType = "loading") {
            Box(
              modifier = Modifier.fillMaxWidth().padding(24.dp),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator()
            }
          }
        }
        if (!error.isNullOrBlank()) {
          item(key = "__error__", contentType = "error") {
            Text(
              error,
              color = MaterialTheme.colorScheme.error,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
          }
        }
        if (!isFsRootPath(currentPath)) {
          item(key = "__up__", contentType = "up") {
            FsUpRow(onNavigateUp = onNavigateUp)
          }
        }
        if (!loading && error.isNullOrBlank() && entries.isEmpty()) {
          item(key = "__empty__", contentType = "empty") {
            Text(stringResource(R.string.i18n_folder_is_empty),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
          }
        }
        items(
          items = entries,
          key = { it.path },
          contentType = { entry -> if (entry.isDir) "dir" else "file" },
        ) { entry ->
          FsEntryRow(entry = entry, onOpenDir = onOpenDir, onPickFile = onPickFile, onPreviewFile = onPreviewFile)
        }
      }
    }
  }
}

@Composable
private fun FsUpRow(onNavigateUp: () -> Unit) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth()
      .clickable(onClick = onNavigateUp)
      .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Text(
      "↑",
      style = MaterialTheme.typography.titleMedium,
      textAlign = TextAlign.Center,
      modifier = Modifier.width(36.dp),
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(stringResource(R.string.i18n_up_one_level), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
      Text(stringResource(R.string.i18n_parent_directory),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun FsEntryRow(
  entry: FsEntry,
  onOpenDir: (FsEntry) -> Unit,
  onPickFile: (FsEntry) -> Unit,
  onPreviewFile: ((FsEntry) -> Unit)? = null,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth()
      .clickable { if (entry.isDir) onOpenDir(entry) else onPickFile(entry) }
      .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Text(
      if (entry.isDir) "📁" else "📄",
      textAlign = TextAlign.Center,
      modifier = Modifier.width(36.dp),
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        entry.name,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        if (entry.isDir) stringResource(R.string.i18n_folder) else formatFsSize(entry.sizeBytes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
    if (entry.isDir) {
      Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else if (onPreviewFile != null) {
      androidx.compose.material3.TextButton(onClick = { onPreviewFile(entry) }) { Text(stringResource(R.string.i18n_preview)) }
    }
  }
}

/**
 * Text preview sheet for one host file (backlog B16, GET /fs/preview). The
 * body is shown verbatim (monospace, scrollable); [onSave] downloads the raw
 * file via /fs/file. Shown by the caller when a preview is loaded.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FsPreviewSheet(
  name: String,
  content: String,
  sizeBytes: Long?,
  loading: Boolean,
  error: String?,
  onSave: (() -> Unit)? = null,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
          val sizeLabel = formatFsSize(sizeBytes)
          val previewFallback = stringResource(R.string.i18n_text_preview)
          Text(
            sizeLabel.ifBlank { previewFallback },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (onSave != null) {
          androidx.compose.material3.TextButton(onClick = onSave) { Text(stringResource(R.string.models_save_btn)) }
        }
        IconButton(onClick = onDismiss) { Text("✕") }
      }
      HorizontalDivider()
      when {
        loading -> Text(stringResource(R.string.i18n_loading_preview), modifier = Modifier.padding(24.dp))
        !error.isNullOrBlank() -> Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(24.dp))
        content.isBlank() -> Text(stringResource(R.string.i18n_empty_file), modifier = Modifier.padding(24.dp))
        else -> androidx.compose.foundation.lazy.LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
          item(key = "__body__", contentType = "body") {
            Text(
              content,
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            )
          }
        }
      }
    }
  }
}
