package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Host-backed `@` resolution models (spec #20 ticket 13).
 *
 * Wire shapes (verified live against gateway 8788, mirrors the web client's
 * `composerToolsHost.listReferences` in dsh-Remote public/app.js):
 * - RPC `fileReferences.list` {sessionId, query} -> array of
 *   {path, kind: "file"|"directory"} (relative, cwd-rooted paths).
 * - RPC `sessionReferenceResolver.candidates` {sessionId, query} -> array of
 *   {sessionId, label, displayTitle, cwd, sameWorkspace, createdAt, mention}
 *   where mention is the exact "@[Title](dsh-session:...)" text to insert.
 *
 * All parsing is defensive (unknown keys ignored, malformed rows skipped,
 * caps applied) and never throws — same discipline as BacklogModels.
 */

/** Host file-reference kind; [wire] is the exact wire value. */
enum class AtFileKind(val wire: String) {
  FILE("file"),
  DIRECTORY("directory");

  companion object {
    /** Null for any wire value the parser must skip defensively. */
    fun fromWire(value: String?): AtFileKind? = entries.firstOrNull { it.wire == value?.trim()?.lowercase() }
  }
}

/** One host file-reference row. [mention] is the exact insert text. */
data class AtFileReference(val path: String, val kind: AtFileKind) {
  val isDirectory: Boolean get() = kind == AtFileKind.DIRECTORY
  val mention: String get() = fileReferenceMention(path, kind)
  /** Display label: directories carry the trailing separator (web parity). */
  val label: String get() = if (isDirectory && !path.endsWith("/")) "$path/" else path
}

const val AT_FILE_REFERENCE_LIMIT = 50
const val AT_SESSION_CANDIDATE_LIMIT = 20

/**
 * Web `fileReferenceMention` (composer-tools.js), verbatim semantics:
 * empty paths and paths with control chars or quotes yield ""; directories
 * gain a trailing "/" once; whitespace paths are double-quoted.
 */
fun fileReferenceMention(path: String, kind: AtFileKind): String {
  if (path.isEmpty() || path.any { it.code < 0x20 || it.code in 0x7f..0x9f || it == '"' }) return ""
  val value = if (kind == AtFileKind.DIRECTORY && !path.endsWith("/")) "$path/" else path
  return if (value.any { it.isWhitespace() }) "@\"$value\"" else "@$value"
}

/** Wire-string overload kept for callers holding the raw host value. */
fun fileReferenceMention(path: String, kindWire: String): String {
  val kind = AtFileKind.fromWire(kindWire) ?: return ""
  return fileReferenceMention(path, kind)
}

/**
 * Parses the `fileReferences.list` value (bare JSON array). Returns null when
 * the body shape is unusable (not a JSON array at all): the caller must fall
 * back to /fs/list for this source. A genuine empty JSON array returns an
 * empty list (host answered "nothing", web parity — no fallback).
 */
fun parseFileReferencesOrNull(el: JsonElement?): List<AtFileReference>? {
  val arr = el as? JsonArray ?: return null
  val seen = HashSet<String>()
  val out = mutableListOf<AtFileReference>()
  for (item in arr) {
    if (out.size >= AT_FILE_REFERENCE_LIMIT) break
    val o = item as? JsonObject ?: continue
    val path = o.str("path") ?: continue
    val kind = AtFileKind.fromWire(o.str("kind")) ?: continue
    if (fileReferenceMention(path, kind).isEmpty()) continue
    if (!seen.add(path)) continue
    out += AtFileReference(path = path, kind = kind)
  }
  return out
}

/** Parses the `fileReferences.list` value; unusable shapes yield an empty list. */
fun parseFileReferences(el: JsonElement?): List<AtFileReference> =
  parseFileReferencesOrNull(el) ?: emptyList()

/**
 * One session-mention candidate. [mention] is the host-provided insert text
 * ("@[Title](dsh-session:...)"); the client never constructs it itself.
 */
data class AtSessionCandidate(
  val sessionId: String,
  val displayTitle: String,
  val label: String,
  val cwd: String,
  val sameWorkspace: Boolean,
  val createdAt: String?,
  val mention: String,
) {
  /** Web label fallback: displayTitle -> label -> sessionId. */
  val displayLabel: String get() = displayTitle.ifBlank { label.ifBlank { sessionId } }
}

/**
 * Parses the `sessionReferenceResolver.candidates` value (bare JSON array).
 * Only rows whose mention starts with "@" survive (web parity); the mention
 * is kept verbatim. Returns null when the body shape is unusable (not a JSON
 * array): callers drop session rows for this source (same visible result as
 * the pre-host composer, but kept distinct from a genuine empty array).
 */
fun parseSessionCandidatesOrNull(el: JsonElement?): List<AtSessionCandidate>? {
  val arr = el as? JsonArray ?: return null
  val seen = HashSet<String>()
  val out = mutableListOf<AtSessionCandidate>()
  for (item in arr) {
    if (out.size >= AT_SESSION_CANDIDATE_LIMIT) break
    val o = item as? JsonObject ?: continue
    val mention = o.str("mention") ?: continue
    if (mention.length < 2 || !mention.startsWith("@")) continue
    if (!seen.add(mention)) continue
    out += AtSessionCandidate(
      sessionId = o.str("sessionId")?.trim().orEmpty(),
      displayTitle = o.str("displayTitle")?.trim().orEmpty(),
      label = o.str("label")?.trim().orEmpty(),
      cwd = o.str("cwd")?.trim().orEmpty(),
      sameWorkspace = o.bool("sameWorkspace") ?: false,
      createdAt = o.strLenient("createdAt")?.take(64),
      mention = mention,
    )
  }
  return out
}

/** Parses the `sessionReferenceResolver.candidates` value; unusable shapes yield an empty list. */
fun parseSessionCandidates(el: JsonElement?): List<AtSessionCandidate> =
  parseSessionCandidatesOrNull(el) ?: emptyList()

// ---------------------------------------------------------------------------
// Composer suggestion merge (host first, directory listing as fallback)
// ---------------------------------------------------------------------------

enum class AtMentionKind { FILE, SESSION, FS_ENTRY }

/** One `@` suggestion row; [insertText] replaces the `@token` verbatim. */
data class AtMentionSuggestion(
  val insertText: String,
  val label: String,
  val detail: String = "",
  val kind: AtMentionKind,
)

const val AT_MENTION_SUGGESTION_LIMIT = 10

/**
 * Merges host `@` resolution with the /fs/list fallback (spec #20 ticket 13).
 *
 * A `null` host list means that source failed (RPC error/timeout, or an RPC
 * success whose body shape was unusable — see the `*OrNull` parsers) and falls
 * back independently: files fall back to [fsEntries] filtered exactly like
 * the pre-host composer (name/path contains the query, "@"+path insert);
 * sessions have no listing fallback. A non-null (even empty) host list is a
 * successful answer (a genuine empty JSON array from the host) and never
 * triggers the fallback. Result order mirrors
 * the web client: host files first, then session mentions; inserts are
 * deduped and the list is capped at [limit].
 */
fun mergeAtMentionSuggestions(
  hostFiles: List<AtFileReference>?,
  hostSessions: List<AtSessionCandidate>?,
  fsEntries: List<FsEntryData>,
  query: String,
  limit: Int = AT_MENTION_SUGGESTION_LIMIT,
): List<AtMentionSuggestion> {
  val cap = limit.coerceAtLeast(0)
  if (cap == 0) return emptyList()
  val seen = HashSet<String>()
  val out = mutableListOf<AtMentionSuggestion>()
  fun push(s: AtMentionSuggestion) {
    if (out.size >= cap || !seen.add(s.insertText)) return
    out += s
  }
  if (hostFiles != null) {
    for (ref in hostFiles) {
      push(AtMentionSuggestion(insertText = ref.mention, label = "@" + ref.label, kind = AtMentionKind.FILE))
    }
  } else {
    for (entry in fsEntries) {
      if (entry.name.contains(query, ignoreCase = true) || entry.path.contains(query, ignoreCase = true)) {
        push(
          AtMentionSuggestion(
            insertText = "@" + entry.path,
            label = "@" + entry.name,
            kind = AtMentionKind.FS_ENTRY,
          ),
        )
      }
    }
  }
  if (hostSessions != null) {
    for (row in hostSessions) {
      push(
        AtMentionSuggestion(
          insertText = row.mention,
          label = row.displayLabel,
          detail = row.cwd,
          kind = AtMentionKind.SESSION,
        ),
      )
    }
  }
  return out
}
