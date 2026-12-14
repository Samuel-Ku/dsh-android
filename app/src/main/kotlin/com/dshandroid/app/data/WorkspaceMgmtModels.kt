package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Spec #20 ticket #14 — workspace management (rename / remove registration /
 * host-canonical reorder).
 *
 * Wire shapes verified live against gateway 8788 on 2026-12-14 with scratch
 * workspaces (create -> rename -> insertBefore -> insertSessionBefore ->
 * delete; original workspace order and scratch files confirmed untouched):
 * - workspace.rename {workspaceId, title} -> {workspace:{workspaceId,path,title,sessionIds,...}}
 * - workspace.delete {workspaceId} -> {deleted:true} (registration only)
 * - workspace.insertBefore {workspaceId, beforeWorkspaceId?} -> {workspaceIds:[...complete order]}
 *   (omitted anchor appends at the end)
 * - workspace.insertSessionBefore {workspaceId, sessionId, beforeSessionId?}
 *   -> {workspace:{...sessionIds in manual order}} (omitted anchor appends)
 * - workspace.list items carry {workspaceId,path,title,sessionIds,createdAt,updatedAt}
 *
 * Validation/impact semantics mirror the reference web client
 * (session-management.js validateWorkspaceTitle / workspaceImpact /
 * removeWorkspaceConfirmation / applyRenameResult / applyDeleteResult),
 * reimplemented idiomatically.
 */

/** One registered workspace as the host reports it, including its title. */
data class WorkspaceMgmtInfo(
  val workspaceId: String,
  val path: String,
  val title: String,
  val sessionIds: List<String> = emptyList(),
) {
  /** Display name: title, else the final path segment, else the path (web parity). */
  val name: String get() = title.ifBlank { workspaceBaseName(path) }.ifBlank { path }
}

private fun workspaceBaseName(path: String): String {
  val clean = path.trimEnd('/', '\\')
  return clean.substringAfterLast('/').substringAfterLast('\\')
}

// ---------------------------------------------------------------------------
// Payload builders (exact live-verified shapes; omitted anchor = append)
// ---------------------------------------------------------------------------

fun buildWorkspaceRenamePayload(workspaceId: String, title: String): JsonObject = buildJsonObject {
  put("workspaceId", workspaceId)
  put("title", title)
}

fun buildWorkspaceDeletePayload(workspaceId: String): JsonObject = buildJsonObject {
  put("workspaceId", workspaceId)
}

fun buildWorkspaceInsertBeforePayload(workspaceId: String, beforeWorkspaceId: String?): JsonObject =
  buildJsonObject {
    put("workspaceId", workspaceId)
    if (beforeWorkspaceId != null) put("beforeWorkspaceId", beforeWorkspaceId)
  }

fun buildWorkspaceInsertSessionBeforePayload(
  workspaceId: String,
  sessionId: String,
  beforeSessionId: String?,
): JsonObject = buildJsonObject {
  put("workspaceId", workspaceId)
  put("sessionId", sessionId)
  if (beforeSessionId != null) put("beforeSessionId", beforeSessionId)
}

// ---------------------------------------------------------------------------
// Parsers (defensive: id-less rows skipped, unknown keys ignored)
// ---------------------------------------------------------------------------

/** Parses one workspace row object; null when it carries no workspaceId. */
fun parseWorkspaceMgmtInfo(obj: JsonObject?): WorkspaceMgmtInfo? {
  val o = obj ?: return null
  val id = o.str("workspaceId")?.takeIf { it.isNotBlank() } ?: return null
  val sessionIds = (o["sessionIds"] as? JsonArray)
    ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    ?.filter { it.isNotBlank() }
    ?: emptyList()
  return WorkspaceMgmtInfo(
    workspaceId = id,
    path = o.str("path") ?: "",
    title = o.str("title")?.trim() ?: "",
    sessionIds = sessionIds,
  )
}

/**
 * Parses a workspace.list value {items|workspaces:[...]}. Row order is the
 * host registry order and is preserved. Duplicate ids keep the first row.
 */
fun parseWorkspaceMgmtList(value: JsonElement?): List<WorkspaceMgmtInfo> {
  val arr = (value as? JsonObject)?.let { it["items"] ?: it["workspaces"] } as? JsonArray
    ?: return emptyList()
  val seen = HashSet<String>()
  return arr.mapNotNull { el ->
    parseWorkspaceMgmtInfo(el as? JsonObject)?.takeIf { seen.add(it.workspaceId) }
  }
}

/**
 * Verifies a workspace.rename value the way the web client does
 * (applyRenameResult): the returned row must name the requested workspace
 * and carry the requested (trimmed) title. Null on any mismatch.
 */
fun parseRenamedWorkspace(value: JsonElement?, workspaceId: String, title: String): WorkspaceMgmtInfo? {
  val info = parseWorkspaceMgmtInfo((value as? JsonObject)?.obj("workspace")) ?: return null
  if (info.workspaceId != workspaceId) return null
  if (info.title != title.trim()) return null
  return info
}

/** workspace.delete verification (applyDeleteResult): only {deleted:true} confirms. */
fun parseWorkspaceDeleteValue(value: JsonElement?): Boolean =
  (value as? JsonObject)?.bool("deleted") == true

/** workspace.insertBefore value: the complete resulting host order. */
fun parseWorkspaceOrderValue(value: JsonElement?): List<String> {
  val arr = (value as? JsonObject)?.get("workspaceIds") as? JsonArray ?: return emptyList()
  return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    .filter { it.isNotBlank() }
}

/** workspace.insertSessionBefore value {workspace:{...}}; id must match. */
fun parseInsertedSessionWorkspace(value: JsonElement?, workspaceId: String): WorkspaceMgmtInfo? {
  val info = parseWorkspaceMgmtInfo((value as? JsonObject)?.obj("workspace")) ?: return null
  return info.takeIf { it.workspaceId == workspaceId }
}

// ---------------------------------------------------------------------------
// Title validation (mirror of web validateWorkspaceTitle)
// ---------------------------------------------------------------------------

/**
 * Local rename validation, applied before any RPC: trimmed, non-blank, not
 * the workspace's current title, and no clash with another workspace's
 * title (exact, case-sensitive — matching the host/web semantics).
 * [errorCode] is "blank" | "unchanged" | "conflict" on failure.
 */
data class WorkspaceTitleValidation(
  val ok: Boolean,
  val title: String,
  val errorCode: String? = null,
  val message: String = "",
)

fun validateWorkspaceTitle(
  rawValue: String?,
  workspaces: List<WorkspaceMgmtInfo>,
  currentWorkspaceId: String?,
): WorkspaceTitleValidation {
  val title = rawValue?.trim().orEmpty()
  if (title.isEmpty()) {
    return WorkspaceTitleValidation(false, title, "blank", "A workspace name cannot be blank.")
  }
  val current = workspaces.firstOrNull { it.workspaceId == currentWorkspaceId }
  if (current != null && current.title == title) {
    return WorkspaceTitleValidation(false, title, "unchanged", "The name is unchanged.")
  }
  if (workspaces.any { it.workspaceId != currentWorkspaceId && it.title == title }) {
    return WorkspaceTitleValidation(
      false, title, "conflict",
      "The name \"$title\" is already used by another workspace.",
    )
  }
  return WorkspaceTitleValidation(true, title)
}

// ---------------------------------------------------------------------------
// Removal impact (mirror of web workspaceImpact / sessionBelongsToWorkspace)
// ---------------------------------------------------------------------------

data class WorkspaceImpactSession(
  val sessionId: String,
  val title: String,
  val archived: Boolean,
  val pinned: Boolean,
)

/** Everything shown before a workspace registration is removed. */
data class WorkspaceImpact(
  val workspaceId: String,
  val name: String,
  val path: String,
  val total: Int,
  val archivedCount: Int,
  val pinnedCount: Int,
  val sessions: List<WorkspaceImpactSession>,
)

private fun workspacePathKey(value: String?): String {
  val raw = value ?: ""
  var key = raw.replace('\\', '/').replace(Regex("/+"), "/")
  if (key.length > 1) key = key.trimEnd('/')
  val windows = Regex("^[A-Za-z]:/").containsMatchIn(key) || raw.contains('\\')
  return if (windows) key.lowercase() else key
}

/**
 * A session belongs to a workspace by explicit workspaceId, by the host's
 * accounted sessionIds membership, or by cwd equal to / under its path —
 * the same ownership cascade as the web client.
 */
private fun sessionBelongsToWorkspace(workspace: WorkspaceMgmtInfo, session: SessionSummary): Boolean {
  if (session.workspaceId != null && session.workspaceId == workspace.workspaceId) return true
  if (session.sessionId in workspace.sessionIds) return true
  val cwdKey = workspacePathKey(session.cwd)
  val wsKey = workspacePathKey(workspace.path)
  if (cwdKey.isEmpty() || wsKey.isEmpty()) return false
  return cwdKey == wsKey || cwdKey.startsWith(if (wsKey.endsWith("/")) wsKey else "$wsKey/")
}

/** Impact of removing [workspace]'s registration (sessions themselves stay). */
fun workspaceImpact(
  workspace: WorkspaceMgmtInfo,
  sessions: List<SessionSummary>,
  archivedIds: Set<String>,
  pinnedIds: Set<String>,
): WorkspaceImpact {
  val seen = HashSet<String>()
  val rows = sessions.filter { sessionBelongsToWorkspace(workspace, it) }
    .filter { seen.add(it.sessionId) }
    .map { s ->
      WorkspaceImpactSession(
        sessionId = s.sessionId,
        title = s.title.ifBlank { "Untitled conversation · " + s.sessionId.takeLast(8) },
        archived = s.sessionId in archivedIds,
        pinned = s.sessionId in pinnedIds,
      )
    }
  return WorkspaceImpact(
    workspaceId = workspace.workspaceId,
    name = workspace.name,
    path = workspace.path,
    total = rows.size,
    archivedCount = rows.count { it.archived },
    pinnedCount = rows.count { it.pinned },
    sessions = rows,
  )
}

/** Confirmation copy for registration removal (web removeWorkspaceConfirmation). */
data class WorkspaceRemovalConfirmation(
  val title: String,
  val message: String,
  val confirmLabel: String,
)

fun removeWorkspaceConfirmation(workspace: WorkspaceMgmtInfo, impact: WorkspaceImpact): WorkspaceRemovalConfirmation {
  val lines = mutableListOf<String>()
  lines += "Remove workspace registration \"${workspace.name}\"?"
  if (impact.path.isNotBlank()) lines += "Path: ${impact.path}"
  lines += if (impact.total > 0) {
    "Impact: ${impact.total} ${if (impact.total == 1) "conversation is" else "conversations are"} " +
      "registered to this workspace; after removal they no longer belong to it."
  } else {
    "Impact: no conversations are registered to this workspace."
  }
  val sample = impact.sessions.take(8)
  if (sample.isNotEmpty()) {
    lines += "Example conversations:"
    for (s in sample) {
      val t = s.title
      lines += "- " + if (t.length > 80) t.take(80) + "…" else t
    }
  }
  if (impact.archivedCount > 0) lines += "${impact.archivedCount} of them are archived."
  if (impact.pinnedCount > 0) lines += "${impact.pinnedCount} of them are pinned."
  lines += ""
  lines += "This only removes the workspace registration in DSH. The directory, files and " +
    "conversation history on disk are not deleted, and conversations themselves are not deleted."
  return WorkspaceRemovalConfirmation(
    title = "Remove workspace registration",
    message = lines.joinToString("\n"),
    confirmLabel = "Remove registration only",
  )
}

// ---------------------------------------------------------------------------
// Move-to-top anchor (insertBefore with the current head as anchor)
// ---------------------------------------------------------------------------

/**
 * Anchor for "move to top": the first id in the current host order that is
 * not the moving id. Null when nothing else exists to anchor before —
 * a single-entry (or already-first-and-only) move is a no-op for callers.
 */
fun firstOtherId(orderedIds: List<String>, movingId: String): String? =
  orderedIds.firstOrNull { it != movingId }

// ---------------------------------------------------------------------------
// One-step reorder anchors (move up/down by one position)
// ---------------------------------------------------------------------------

/**
 * Insert-before anchor for a one-step reorder: [beforeId] null means append
 * at the end (the host's omitted-anchor semantics). A null return from
 * [reorderAnchor] means the move is a no-op in that direction.
 */
data class ReorderAnchor(val beforeId: String?)

/**
 * Anchor that moves [movingId] exactly one position in [orderedIds]:
 * - up: insert before the immediate predecessor (no-op when already first);
 * - down: insert before the entry after the immediate successor, or append
 *   (null anchor) when the successor is last (no-op when already last).
 * Null when [movingId] is absent or already at the boundary in that
 * direction. ReorderAnchor(null) is the append case, distinct from no-op.
 */
fun reorderAnchor(orderedIds: List<String>, movingId: String, moveUp: Boolean): ReorderAnchor? {
  val index = orderedIds.indexOf(movingId)
  if (index < 0) return null
  return if (moveUp) {
    if (index == 0) null else ReorderAnchor(orderedIds[index - 1])
  } else {
    if (index == orderedIds.lastIndex) {
      null
    } else if (index + 2 < orderedIds.size) {
      ReorderAnchor(orderedIds[index + 2])
    } else {
      ReorderAnchor(null)
    }
  }
}
