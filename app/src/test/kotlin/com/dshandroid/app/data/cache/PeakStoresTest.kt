package com.dshandroid.app.data.cache

import com.dshandroid.app.data.PeakEvent
import com.dshandroid.app.data.PeakSchedule
import com.dshandroid.app.data.PeakTransition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PeakStoresTest {
  private lateinit var root: File
  private lateinit var peakStore: PeakScheduleStore
  private lateinit var prefsStore: NotifyPrefsStore

  @Before fun setUp() {
    root = Files.createTempDirectory("peak-stores-test").toFile()
    peakStore = PeakScheduleStore(File(root, "cache"))
    prefsStore = NotifyPrefsStore(File(root, "cache"))
  }

  private val schedule = PeakSchedule(
    enabled = true,
    generatedAt = 1_000L,
    validUntil = 10_000_000L,
    intoPeakNow = true,
    transitions = listOf(PeakTransition(2_000L, false), PeakTransition(3_000L, true)),
    events = listOf(PeakEvent(2_000L, false, 1_500L)),
  )

  @Test fun peakRoundtrip() {
    peakStore.save(schedule, syncedAt = 5_000L)
    assertEquals(schedule, peakStore.load(now = 9_999_999L))
  }

  @Test fun peakLoadExpiryAndMissing() {
    assertNull(peakStore.load(now = 0L))
    peakStore.save(schedule, syncedAt = 5_000L)
    assertNull(peakStore.load(now = 10_000_000L))
    assertEquals(schedule, peakStore.load(now = 9_999_999L))
  }

  @Test fun peakCorruptLoadsNull() {
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "peak-schedule.json").writeText("{broken json")
    assertNull(peakStore.load(now = 0L))
    assertEquals(0L, peakStore.lastFiredAt())
  }

  @Test fun lastFiredPreservedAcrossSaveAndSet() {
    assertEquals(0L, peakStore.lastFiredAt())
    peakStore.save(schedule, syncedAt = 5_000L)
    peakStore.setLastFiredAt(777L)
    assertEquals(777L, peakStore.lastFiredAt())
    assertEquals(schedule, peakStore.load(now = 9_000_000L))
    peakStore.save(schedule.copy(intoPeakNow = false), syncedAt = 6_000L)
    assertEquals(777L, peakStore.lastFiredAt())
    assertEquals(false, peakStore.load(now = 9_000_000L)!!.intoPeakNow)
  }

  @Test fun peakClearResetsEverything() {
    peakStore.save(schedule, syncedAt = 5_000L)
    peakStore.setLastFiredAt(42L)
    peakStore.clear()
    assertNull(peakStore.load(now = 0L))
    assertEquals(0L, peakStore.lastFiredAt())
    assertTrue(!File(File(root, "cache"), "peak-schedule.json").exists())
  }

  @Test fun prefsDefaultsWhenMissingAndCorrupt() {
    assertEquals(NotifyPrefs(), prefsStore.load())
    val dir = File(root, "cache").apply { mkdirs() }
    File(dir, "notify-prefs.json").writeText("not json at all")
    assertEquals(NotifyPrefs(), prefsStore.load())
  }

  @Test fun prefsRoundtripAndPartialFallback() {
    prefsStore.save(
      NotifyPrefs(approvals = false, questions = false, taskDone = false, peaks = true, suppressWhenForeground = true)
    )
    assertEquals(
      NotifyPrefs(false, false, false, true, true),
      prefsStore.load(),
    )
    // Partial file: present fields win, absent fields default.
    File(File(root, "cache"), "notify-prefs.json").writeText("""{"peaks":true,"approvals":false}""")
    assertEquals(NotifyPrefs(approvals = false, peaks = true), prefsStore.load())
  }
}
