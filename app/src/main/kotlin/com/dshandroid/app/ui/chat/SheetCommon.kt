package com.dshandroid.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle

/**
 * Shared sheet error line: blank/null text renders nothing, otherwise the
 * message in the error color at [style] (bodySmall by default). Callers own
 * padding via [modifier] so each sheet keeps its exact layout.
 */
@Composable
fun SheetErrorText(
  text: String?,
  modifier: Modifier = Modifier,
  style: TextStyle = MaterialTheme.typography.bodySmall,
) {
  val shown = text?.takeIf { it.isNotBlank() } ?: return
  Text(
    text = shown,
    style = style,
    color = MaterialTheme.colorScheme.error,
    modifier = modifier,
  )
}
