package com.dshandroid.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BacklogStoresTest {
  private lateinit var root: File

  @Before fun setUp() {
    root = Files.createTempDirectory("backlog-stores-test").toFile()
  }

  // -- B11 session notes -------------------------------------------------------

  @Test fun sessionNotesRoundtripAndBlankDeletes() {
    val store = SessionNotesStore(File(root, "cache"))
    assertNull(store.load("s1"))
    store.save("s1", "first note", updatedAt = 100L)
    assertEquals(SessionNote("first note", 100L), store.load("s1"))
    store.save("s1", "edited", updatedAt = 200L)
    assertEquals(SessionNote("edited", 200L), store.load("s1"))
    store.save("s2", "other", updatedAt = 300L)
    assertEquals("other", store.load("s2")?.text)
    store.save("s1", "   ")
    assertNull(store.load("s1"))
    assertEquals("other", store.load("s2")?.text)
  }

  @Test fun sessionNotesSurviveCorruptFile() {
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "session-notes.json").writeText("not json")
    val store = SessionNotesStore(dir)
    assertNull(store.load("s1"))
    store.save("s1", "recovered", updatedAt = 1L)
    assertEquals("recovered", store.load("s1")?.text)
  }

  @Test fun sessionNotesCapEvictsOldest() {
    val store = SessionNotesStore(File(root, "cache"))
    for (i in 0 until SessionNotesStore.MAX_NOTES) {
      store.save("s$i", "note $i", updatedAt = i.toLong())
    }
    store.save("s-new", "newest", updatedAt = 99999L)
    assertNull(store.load("s0"))
    assertEquals("newest", store.load("s-new")?.text)
  }

  // -- B17 workbench order --------------------------------------------------------

  @Test fun workbenchOrderRoundtripAndProfileScope() {
    val store = WorkbenchOrderStore(File(root, "cache"), "profileA")
    assertEquals(WorkbenchOrder(), store.load())
    val order = WorkbenchOrder(
      workspaceIds = listOf("w2", "w1"),
      sessionIds = mapOf("w1" to listOf("s9", "s8")),
    )
    store.save(order)
    assertEquals(order, store.load())
    // A different profile resolves a different file and does not see the order.
    val other = WorkbenchOrderStore(File(root, "cache"), "profileB")
    assertEquals(WorkbenchOrder(), other.load())
    assertTrue(WorkbenchOrderStore.fileFor(File(root, "cache"), "profileA").name.contains("profileA"))
  }
}
