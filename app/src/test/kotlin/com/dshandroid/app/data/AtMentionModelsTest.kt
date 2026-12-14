package com.dshandroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AtMentionModelsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private fun el(text: String): JsonElement = json.parseToJsonElement(text)

  // -- fileReferences.list -----------------------------------------------------

  @Test fun fileReferencesParseRecordedShape() {
    val refs = parseFileReferences(el("""
      [
        {"path":"src/Main.kt","kind":"file"},
        {"path":"docs","kind":"directory"},
        {"path":"my file.txt","kind":"file"}
      ]
    """))
    assertEquals(3, refs.size)
    assertEquals("src/Main.kt", refs[0].path)
    assertEquals("file", refs[0].kind)
    assertEquals("directory", refs[1].kind)
    assertEquals("@src/Main.kt", refs[0].mention)
    assertEquals("@docs/", refs[1].mention)
    assertEquals("@\"my file.txt\"", refs[2].mention)
  }

  @Test fun fileReferencesSkipMalformedRows() {
    val refs = parseFileReferences(el("""
      [
        {"path":"","kind":"file"},
        {"path":"bad\"quote.kt","kind":"file"},
        {"kind":"file"},
        {"path":"no-kind.txt"},
        {"path":"weird-kind.txt","kind":"socket"},
        "junk",
        42,
        {"path":"ok.kt","kind":"file"},
        {"path":"ok.kt","kind":"file"}
      ]
    """))
    assertEquals(listOf("ok.kt"), refs.map { it.path })
  }

  @Test fun fileReferencesNonArrayYieldsEmpty() {
    assertTrue(parseFileReferences(null).isEmpty())
    assertTrue(parseFileReferences(el("""{"path":"x","kind":"file"}""")).isEmpty())
    assertTrue(parseFileReferences(el("""[]""")).isEmpty())
  }

  @Test fun fileReferenceMentionMirrorsWeb() {
    // Directory paths gain a trailing slash exactly once.
    assertEquals("@docs/", fileReferenceMention("docs", "directory"))
    assertEquals("@docs/", fileReferenceMention("docs/", "directory"))
    assertEquals("@a/b.kt", fileReferenceMention("a/b.kt", "file"))
    // Whitespace paths are quoted (web composer-tools fileReferenceMention).
    assertEquals("@\"a b/c d.kt\"", fileReferenceMention("a b/c d.kt", "file"))
    // Empty / quote / control-char paths produce no mention.
    assertEquals("", fileReferenceMention("", "file"))
    assertEquals("", fileReferenceMention("a\"b", "file"))
    assertEquals("", fileReferenceMention("a\u0001b", "file"))
  }

  // -- sessionReferenceResolver.candidates --------------------------------------

  @Test fun sessionCandidatesParseRecordedShape() {
    val rows = parseSessionCandidates(el("""
      [
        {"sessionId":"s1","label":"Label 1","displayTitle":"Real Title","cwd":"/home/u/proj","sameWorkspace":true,"createdAt":"2026-12-14T10:00:00Z","mention":"@[Real Title](dsh-session:abc123)"},
        {"sessionId":"s2","label":"Second","displayTitle":"","cwd":"/home/u/other","sameWorkspace":false,"createdAt":1734000000000,"mention":"@[Second](dsh-session:xyz)"},
        {"sessionId":"s3","displayTitle":"NoAt","mention":"not-a-mention"},
        {"sessionId":"s4","displayTitle":"Empty","mention":""},
        {"sessionId":"s5","displayTitle":"Missing"},
        "junk",
        {"label":"NoIdRow","mention":"@[NoIdRow](dsh-session:q)"}
      ]
    """))
    assertEquals(3, rows.size)

    val first = rows[0]
    assertEquals("s1", first.sessionId)
    assertEquals("Real Title", first.displayTitle)
    assertEquals("Real Title", first.displayLabel)
    assertEquals("/home/u/proj", first.cwd)
    assertTrue(first.sameWorkspace)
    assertEquals("2026-12-14T10:00:00Z", first.createdAt)
    // Insert text is the host mention, verbatim.
    assertEquals("@[Real Title](dsh-session:abc123)", first.mention)

    val second = rows[1]
    assertEquals("Second", second.displayLabel)
    assertEquals("1734000000000", second.createdAt)

    val noId = rows[2]
    assertEquals("", noId.sessionId)
    assertEquals("NoIdRow", noId.displayLabel)
    assertEquals("", noId.cwd)
    assertEquals(false, noId.sameWorkspace)
  }

  @Test fun sessionCandidatesNonArrayYieldsEmpty() {
    assertTrue(parseSessionCandidates(null).isEmpty())
    assertTrue(parseSessionCandidates(el("""{"sessionId":"s1"}""")).isEmpty())
    assertTrue(parseSessionCandidates(el("""[]""")).isEmpty())
  }

  // -- merge: host first, /fs/list fallback per failed source --------------------

  private val sessionRow = AtSessionCandidate(
    sessionId = "s1", displayTitle = "Real Title", label = "Label 1",
    cwd = "/home/u/proj", sameWorkspace = true, createdAt = null,
    mention = "@[Real Title](dsh-session:abc123)",
  )
  private val fsMain = FsEntryData("MainActivity.kt", "src/MainActivity.kt", false, null)
  private val fsOther = FsEntryData("Other.kt", "src/Other.kt", false, null)

  @Test fun mergeHostFilesAndSessionsInOrder() {
    val out = mergeAtMentionSuggestions(
      hostFiles = listOf(
        AtFileReference("src/Main.kt", "file"),
        AtFileReference("docs", "directory"),
      ),
      hostSessions = listOf(sessionRow),
      fsEntries = listOf(fsMain),
      query = "ma",
    )
    assertEquals(
      listOf("@src/Main.kt", "@docs/", "@[Real Title](dsh-session:abc123)"),
      out.map { it.insertText },
    )
    assertEquals(
      listOf(AtMentionKind.FILE, AtMentionKind.FILE, AtMentionKind.SESSION),
      out.map { it.kind },
    )
    assertEquals("@docs/", out[1].label)
    assertEquals("Real Title", out[2].label)
    assertEquals("/home/u/proj", out[2].detail)
  }

  @Test fun mergeFallsBackToFsListingWhenHostFilesFail() {
    val out = mergeAtMentionSuggestions(
      hostFiles = null,
      hostSessions = listOf(sessionRow),
      fsEntries = listOf(fsMain, fsOther),
      query = "main",
    )
    assertEquals(
      listOf("@src/MainActivity.kt", "@[Real Title](dsh-session:abc123)"),
      out.map { it.insertText },
    )
    assertEquals(AtMentionKind.FS_ENTRY, out[0].kind)
    assertEquals("@MainActivity.kt", out[0].label)
  }

  @Test fun mergeBothHostSourcesFailKeepsTodayFsBehavior() {
    val out = mergeAtMentionSuggestions(
      hostFiles = null,
      hostSessions = null,
      fsEntries = listOf(fsMain, fsOther),
      query = "",
    )
    assertEquals(listOf("@src/MainActivity.kt", "@src/Other.kt"), out.map { it.insertText })
  }

  @Test fun mergeHostSuccessEmptyDoesNotFallBack() {
    val out = mergeAtMentionSuggestions(
      hostFiles = emptyList(),
      hostSessions = emptyList(),
      fsEntries = listOf(fsMain),
      query = "main",
    )
    assertTrue(out.isEmpty())
  }

  @Test fun mergeAppliesLimit() {
    val out = mergeAtMentionSuggestions(
      hostFiles = listOf(
        AtFileReference("a.kt", "file"),
        AtFileReference("b.kt", "file"),
        AtFileReference("c.kt", "file"),
      ),
      hostSessions = listOf(sessionRow),
      fsEntries = emptyList(),
      query = "",
      limit = 2,
    )
    assertEquals(listOf("@a.kt", "@b.kt"), out.map { it.insertText })
  }
}
