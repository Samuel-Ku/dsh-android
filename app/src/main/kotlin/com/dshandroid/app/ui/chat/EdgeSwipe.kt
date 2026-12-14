package com.dshandroid.app.ui.chat

/**
 * Edge-swipe drawer gate (backlog B24): a rightward drag that starts inside
 * the left edge strip and exceeds [thresholdPx] opens the drawer. Pure so
 * the gesture policy is unit-testable without Compose.
 */
fun edgeSwipeShouldOpen(
  startXPx: Float,
  totalDragXPx: Float,
  edgeWidthPx: Float,
  thresholdPx: Float = 48f,
): Boolean = startXPx <= edgeWidthPx && totalDragXPx >= thresholdPx
