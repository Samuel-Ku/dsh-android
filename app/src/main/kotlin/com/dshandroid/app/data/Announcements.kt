package com.dshandroid.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI

data class AnnOption(val id: String, val label: String, val description: String)

data class AnnQuestion(
  val id: String,
  val question: String,
  val type: String,
  val required: Boolean,
  val options: List<AnnOption>,
  val min: Int,
  val max: Int,
  val placeholder: String,
)

data class AnnouncementPoll(
  val id: String,
  val legacy: Boolean,
  val question: String,
  val options: List<AnnOption>,
  val questions: List<AnnQuestion>,
)

data class AnnSection(val title: String, val content: String, val expanded: Boolean)

data class Announcement(
  val id: String,
  val title: String,
  val content: String,
  val summary: String?,
  val sections: List<AnnSection>,
  val actionUrl: String?,
  val actionText: String,
  val publishedAt: Long,
  val force: Boolean,
  val poll: AnnouncementPoll?,
)

data class AnnAnswer(
  val questionId: String,
  val optionIds: List<String> = emptyList(),
  val text: String = "",
)

// -- version comparison (semver-core + prerelease segments) ----------------------

private data class ParsedVersion(val core: List<Int>, val pre: String?)

private val VERSION_REGEX = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?$""")
private val NUMERIC_SEGMENT = Regex("""^\d+$""")

private fun parseVersionCore(v: String): ParsedVersion {
  val m = VERSION_REGEX.matchEntire(v.trim()) ?: return ParsedVersion(listOf(0, 0, 0), null)
  return ParsedVersion(
    core = listOf(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()),
    pre = m.groupValues[4].takeIf { it.isNotEmpty() },
  )
}

/**
 * Compares two version strings (own implementation of the wire rules):
 * 3 numeric core segments (unparseable → 0.0.0), then prerelease:
 * no-prerelease > prerelease; both prerelease compare segment-wise —
 * equal segments skip, both-numeric compare numerically, numeric <
 * non-numeric, else lexicographically; missing segment counts as "".
 * Returns a negative/zero/positive diff (sign is the contract).
 */
fun cmpVersion(a: String, b: String): Int {
  val pa = parseVersionCore(a)
  val pb = parseVersionCore(b)
  for (i in 0..2) {
    val d = pa.core[i] - pb.core[i]
    if (d != 0) return d
  }
  if (pa.pre == null && pb.pre == null) return 0
  if (pa.pre == null) return 1
  if (pb.pre == null) return -1
  val sa = pa.pre.split('.')
  val sb = pb.pre.split('.')
  for (i in 0 until maxOf(sa.size, sb.size)) {
    val x = sa.getOrElse(i) { "" }
    val y = sb.getOrElse(i) { "" }
    if (x == y) continue
    val nx = NUMERIC_SEGMENT.matches(x)
    val ny = NUMERIC_SEGMENT.matches(y)
    if (nx && ny) {
      val d = x.toInt() - y.toInt()
      if (d != 0) return d
    } else if (nx != ny) {
      return if (nx) -1 else 1
    } else {
      val d = x.compareTo(y)
      if (d != 0) return d
    }
  }
  return 0
}

/** Announcement version gate: blank local version always fails; else min/max window. */
private fun announcementVersionMatch(item: JsonObject, localVersion: String): Boolean {
  if (localVersion.isBlank()) return false
  fun gateField(vararg keys: String): String {
    for (k in keys) {
      val v = item[k]?.primText()?.trim()
      if (!v.isNullOrEmpty()) return v
    }
    return ""
  }
  val min = gateField("minVersion", "minAppVersion")
  val max = gateField("maxVersion", "maxAppVersion")
  if (min.isNotEmpty() && cmpVersion(localVersion, min) < 0) return false
  if (max.isNotEmpty() && cmpVersion(localVersion, max) > 0) return false
  return true
}

// -- small helpers (mirroring the wire schema's string() bounds) ----------------

/** Trimmed string when it is a string of trimmed length ≤ max, else "" (reject semantics). */
private fun JsonElement?.boundedStr(max: Int): String {
  val p = this as? JsonPrimitive ?: return ""
  if (!p.isString) return ""
  val t = p.content.trim()
  return if (t.length <= max) t else ""
}

/** Trimmed + truncated-to-max string from any primitive (truncate semantics). */
private fun JsonElement?.trimTake(max: Int): String {
  val p = this as? JsonPrimitive ?: return ""
  return p.content.trim().take(max)
}

private fun JsonElement?.primText(): String? = (this as? JsonPrimitive)?.content

/** Strict integer: numbers with integral value only (1.5 → null), never strings. */
private fun JsonElement?.intStrict(): Int? {
  val p = this as? JsonPrimitive ?: return null
  if (p.isString) return null
  val d = p.doubleOrNullCompat() ?: return null
  if (d % 1.0 != 0.0) return null
  return d.toInt()
}

private fun JsonPrimitive.doubleOrNullCompat(): Double? = content.toDoubleOrNull()

private fun JsonObject?.arr(key: String): JsonArray? = this?.get(key) as? JsonArray

// -- poll normalization -----------------------------------------------------------

/**
 * Normalizes a poll payload into [AnnouncementPoll], or null when anything
 * is structurally invalid (the whole poll is dropped, never partially kept).
 * Rules mirror the host schema bounds: ≤8 questions, unique ids, typed
 * min/max per question type, 2..12 unique options for choice questions.
 */
fun parseAnnouncementPoll(el: JsonElement?, announcementId: String): AnnouncementPoll? {
  val value = el as? JsonObject ?: return null
  val id = if (value.containsKey("id")) value["id"].boundedStr(120) else announcementId.trim().take(120)
  if (id.isEmpty()) return null
  val questionsArr = value["questions"] as? JsonArray
  val legacy = (questionsArr == null && value["type"] == null) || value.bool("legacy") == true
  val rows: List<JsonObject> = if (questionsArr != null) {
    questionsArr.map { it as? JsonObject ?: return null }
  } else {
    listOf(buildJsonObject { for ((k, v) in value) put(k, v); put("id", JsonPrimitive("answer")) })
  }
  if (rows.isEmpty() || rows.size > 8) return null

  val seenIds = HashSet<String>()
  val questions = mutableListOf<AnnQuestion>()
  for (row in rows) {
    val questionId = row["id"].boundedStr(120)
    val questionText = (row["question"] ?: row["label"]).boundedStr(300)
    val type = row["type"]?.primText()?.takeIf { it.isNotBlank() } ?: "single"
    if (questionId.isEmpty() || !seenIds.add(questionId) || questionText.isEmpty()) return null
    if (type != "single" && type != "multiple" && type != "text") return null
    val required = row.bool("required") != false

    val options = mutableListOf<AnnOption>()
    if (type != "text") {
      val opts = row.arr("options") ?: return null
      if (opts.size < 2 || opts.size > 12) return null
      val seenOpts = HashSet<String>()
      for (optEl in opts) {
        val o = optEl as? JsonObject ?: return null
        val optionId = o["id"].boundedStr(120)
        val label = o["label"].boundedStr(200)
        if (optionId.isEmpty() || label.isEmpty() || !seenOpts.add(optionId)) return null
        options += AnnOption(id = optionId, label = label, description = o["description"].boundedStr(500))
      }
    }

    // Present-but-non-integer min/max invalidates the poll (mirrors the JS
    // Number.isInteger checks) instead of falling back to defaults.
    fun strictIntField(vararg names: String): Int? {
      for (n in names) {
        val el = row[n] ?: continue
        return el.intStrict() ?: -1_000_000
      }
      return null
    }
    val min: Int
    val max: Int
    if (type == "text") {
      min = if (required) 1 else 0
      max = strictIntField("maxLength", "max") ?: 600
    } else {
      min = strictIntField("minSelections", "min") ?: if (required) 1 else 0
      max = if (type == "single") 1 else strictIntField("maxSelections", "max") ?: options.size
    }
    if (min == -1_000_000 || max == -1_000_000) return null
    if (min < 0 || max < maxOf(1, min) || max > if (type == "text") 1200 else options.size) return null

    questions += AnnQuestion(
      id = questionId,
      question = questionText,
      type = type,
      required = required,
      options = options,
      min = min,
      max = max,
      placeholder = row["placeholder"].boundedStr(200),
    )
  }

  val topQuestion = (value["question"] ?: value["title"]).boundedStr(300).takeIf { it.isNotEmpty() }
    ?: questions.first().question
  return AnnouncementPoll(
    id = id,
    legacy = legacy,
    question = topQuestion,
    options = if (questions.size == 1) questions[0].options else emptyList(),
    questions = questions,
  )
}

// -- announcement normalization ---------------------------------------------------

private fun parsePresentation(item: JsonObject): Pair<String?, List<AnnSection>> {
  val summaryRaw = item["summary"] as? JsonPrimitive ?: return null to emptyList()
  if (!summaryRaw.isString) return null to emptyList()
  val sectionsArr = item.arr("sections") ?: return null to emptyList()
  if (sectionsArr.isEmpty() || sectionsArr.size > 8) return null to emptyList()
  val summary = summaryRaw.content.trim()
  if (summary.isEmpty() || summary.length > 2000) return null to emptyList()
  var length = summary.length
  val sections = mutableListOf<AnnSection>()
  for (rowEl in sectionsArr) {
    val row = rowEl as? JsonObject ?: return null to emptyList()
    val titleEl = row["title"] as? JsonPrimitive ?: return null to emptyList()
    val contentEl = row["content"] as? JsonPrimitive ?: return null to emptyList()
    if (!titleEl.isString || !contentEl.isString) return null to emptyList()
    val title = titleEl.content.trim()
    val content = contentEl.content.trim()
    if (title.isEmpty() || title.length > 160 || content.isEmpty() || content.length > 10_000) {
      return null to emptyList()
    }
    length += title.length + content.length
    if (length > 20_000) return null to emptyList()
    sections += AnnSection(title = title, content = content, expanded = row.bool("expanded") == true)
  }
  return summary to sections
}

/**
 * Normalizes one announcement payload. Drops (null) when: id/title/content
 * empty after trim, publishedAt/startsAt in the future, expiresAt passed.
 * Presentation (summary/sections) is all-or-nothing: invalid presentation
 * drops only those fields, the announcement itself stays valid.
 * actionUrl resolves relative to [baseUrl] and must end up http/https.
 */
fun parseAnnouncement(el: JsonElement?, baseUrl: String, now: Long, localVersion: String = ""): Announcement? {
  val item = el as? JsonObject ?: return null
  if (!announcementVersionMatch(item, localVersion)) return null
  return parseAnnouncementUngated(item, baseUrl, now)
}

/**
 * Internal ungated parse (version gate skipped) for vote-submission poll
 * lookup inside the client, where the poll schema — not display gating —
 * is what matters. Public callers must use [parseAnnouncement].
 */
internal fun parseAnnouncementUngated(item: JsonObject, baseUrl: String, now: Long): Announcement? {
  val id = item["id"].trimTake(120)
  val title = item["title"].trimTake(160)
  val content = (item["content"] ?: item["body"]).trimTake(20_000)
  if (id.isEmpty() || title.isEmpty() || content.isEmpty()) return null

  val startsAt = parseTimeToEpochMs(item["publishedAt"] ?: item["startsAt"])
  if (startsAt > now) return null
  val expiresEl = item["expiresAt"]
  if (expiresEl != null) {
    val expiresAt = parseTimeToEpochMs(expiresEl)
    if (expiresAt != 0L && expiresAt <= now) return null
  }

  var actionUrl: String? = null
  val rawAction = item["actionUrl"]?.primText()?.trim()?.takeIf { it.isNotEmpty() }
    ?: item["url"]?.primText()?.trim()?.takeIf { it.isNotEmpty() }
  if (rawAction != null) {
    actionUrl = try {
      val resolved = URI(baseUrl.trimEnd('/') + "/").resolve(rawAction)
      if (resolved.scheme.equals("http", ignoreCase = true) || resolved.scheme.equals("https", ignoreCase = true)) {
        resolved.toString()
      } else null
    } catch (_: Exception) {
      null
    }
  }

  val (summary, sections) = parsePresentation(item)
  return Announcement(
    id = id,
    title = title,
    content = content,
    summary = summary,
    sections = sections,
    actionUrl = actionUrl,
    actionText = item["actionText"].trimTake(80),
    publishedAt = startsAt,
    force = item.bool("force") == true,
    poll = parseAnnouncementPoll(item["poll"], announcementId = id),
  )
}

/** Parses an announcements payload (array | {items} | single object), newest first. */
fun parseAnnouncements(el: JsonElement?, baseUrl: String, now: Long, localVersion: String = ""): List<Announcement> {
  val items: List<JsonElement> = when (el) {
    is JsonArray -> el.toList()
    is JsonObject -> (el["items"] as? JsonArray)?.toList() ?: listOf(el)
    else -> return emptyList()
  }
  return items.mapNotNull { parseAnnouncement(it, baseUrl, now, localVersion) }
    .sortedByDescending { it.publishedAt }
}

/** Ungated bulk parse for internal vote-submission poll lookup (see [parseAnnouncementUngated]). */
internal fun parseAnnouncementsUngated(el: JsonElement?, baseUrl: String, now: Long): List<Announcement> {
  val items: List<JsonElement> = when (el) {
    is JsonArray -> el.toList()
    is JsonObject -> (el["items"] as? JsonArray)?.toList() ?: listOf(el)
    else -> return emptyList()
  }
  return items.mapNotNull { (it as? JsonObject)?.let { item -> parseAnnouncementUngated(item, baseUrl, now) } }
    .sortedByDescending { it.publishedAt }
}

// -- answer validation + encoding ---------------------------------------------------

/**
 * Validates [answers] against [poll] and builds the wire answer object:
 * legacy → {optionId}; otherwise {answers:[{questionId, optionIds?|text?}]}.
 * Option order is normalized to poll order; text is trimmed and only
 * included when non-blank after trimming.
 * @throws IllegalArgumentException with messages: "invalid answers" /
 *   "invalid question" / "invalid text" / "invalid selection count" /
 *   "poll option not found" / "answer required".
 */
fun validateAnnouncementAnswer(poll: AnnouncementPoll, answers: List<AnnAnswer>): JsonObject {
  val rows: List<AnnAnswer> = if (poll.legacy) {
    val first = answers.firstOrNull()?.optionIds?.firstOrNull()
    if (first != null && poll.questions.isNotEmpty()) {
      listOf(AnnAnswer(questionId = poll.questions[0].id, optionIds = listOf(first)))
    } else {
      answers
    }
  } else {
    answers
  }
  if (rows.size > poll.questions.size) throw IllegalArgumentException("invalid answers")

  val byId = HashMap<String, AnnAnswer>()
  for (row in rows) {
    if (row.questionId.isBlank() || byId.containsKey(row.questionId) ||
      poll.questions.none { it.id == row.questionId }
    ) {
      throw IllegalArgumentException("invalid question")
    }
    byId[row.questionId] = row
  }

  val out = mutableListOf<JsonObject>()
  for (q in poll.questions) {
    val row = byId[q.id]
    if (q.type == "text") {
      val value = row?.text ?: ""
      val trimmed = value.trim()
      val hasControl = value.any { c ->
        c.code in 0x00..0x08 || c.code == 0x0B || c.code == 0x0C || c.code in 0x0E..0x1F
      }
      if (trimmed.length < q.min || trimmed.length > q.max || hasControl) {
        throw IllegalArgumentException("invalid text")
      }
      if (trimmed.isNotEmpty()) {
        out += buildJsonObject {
          put("questionId", q.id)
          put("text", trimmed)
        }
      }
    } else {
      val values = row?.optionIds ?: emptyList()
      if (values.size < q.min || values.size > q.max || values.distinct().size != values.size) {
        throw IllegalArgumentException("invalid selection count")
      }
      if (values.any { v -> q.options.none { it.id == v } }) {
        throw IllegalArgumentException("poll option not found")
      }
      if (values.isNotEmpty()) {
        out += buildJsonObject {
          put("questionId", q.id)
          put("optionIds", buildJsonArray {
            for (opt in q.options) if (opt.id in values) add(JsonPrimitive(opt.id))
          })
        }
      }
    }
  }
  if (out.isEmpty()) throw IllegalArgumentException("answer required")

  return if (poll.legacy) {
    val firstOption = (out.firstOrNull()?.get("optionIds") as? JsonArray)
      ?.firstOrNull()?.let { (it as? JsonPrimitive)?.content }
      ?: throw IllegalArgumentException("answer required")
    buildJsonObject { put("optionId", firstOption) }
  } else {
    buildJsonObject { put("answers", JsonArray(out)) }
  }
}

/**
 * Encodes a validated answer as the feedback message:
 * "POLL " + JSON {announcementId, pollId, ...answer}.
 * Returns null when the encoded message exceeds 2000 chars.
 */
fun announcementPollMessage(announcementId: String, pollId: String, answer: JsonObject): String? {
  val obj = buildJsonObject {
    put("announcementId", announcementId)
    put("pollId", pollId)
    for ((k, v) in answer) put(k, v)
  }
  val message = "POLL " + obj.toString()
  return if (message.length <= 2000) message else null
}
