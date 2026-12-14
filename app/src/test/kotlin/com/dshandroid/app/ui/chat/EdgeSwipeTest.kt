package com.dshandroid.app.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeSwipeTest {
  @Test fun opensFromLeftEdgeBeyondThreshold() {
    assertTrue(edgeSwipeShouldOpen(startXPx = 4f, totalDragXPx = 80f, edgeWidthPx = 60f))
    assertTrue(edgeSwipeShouldOpen(startXPx = 60f, totalDragXPx = 48f, edgeWidthPx = 60f))
  }

  @Test fun doesNotOpenFromContentArea() {
    assertFalse(edgeSwipeShouldOpen(startXPx = 200f, totalDragXPx = 120f, edgeWidthPx = 60f))
  }

  @Test fun doesNotOpenBelowThresholdOrBackwards() {
    assertFalse(edgeSwipeShouldOpen(startXPx = 4f, totalDragXPx = 20f, edgeWidthPx = 60f))
    assertFalse(edgeSwipeShouldOpen(startXPx = 4f, totalDragXPx = -60f, edgeWidthPx = 60f))
  }
}
