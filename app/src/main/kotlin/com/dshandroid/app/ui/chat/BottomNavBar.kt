package com.dshandroid.app.ui.chat

import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Bottom navigation destinations, mirroring the reference mobile shell
 * (Sessions / Files / Home-activity / Plugins / Settings). The center
 * "Attention" item carries the pending badge, like the web `nav-pending`.
 */
enum class BottomNavDest(@StringRes val labelRes: Int, val glyph: String) {
  SESSIONS(R.string.i18n_nav_sessions, "💬"),
  FILES(R.string.i18n_files, "📁"),
  ATTENTION(R.string.i18n_nav_attention, "◎"),
  PLUGINS(R.string.i18n_nav_plugins, "🧩"),
  SETTINGS(R.string.i18n_nav_settings, "⚙"),
}

/**
 * Material bottom navigation bar shared by the sessions home and the chat
 * screen. [pendingAttention] badges the Attention item when > 0.
 */
@Composable
fun BottomNavBar(
  selected: BottomNavDest,
  pendingAttention: Int = 0,
  onSelect: (BottomNavDest) -> Unit,
  modifier: Modifier = Modifier,
) {
  NavigationBar(modifier = modifier) {
    for (dest in BottomNavDest.entries) {
      NavigationBarItem(
        selected = selected == dest,
        onClick = { onSelect(dest) },
        icon = {
          if (dest == BottomNavDest.ATTENTION && pendingAttention > 0) {
            BadgedBox(badge = { Badge { Text(pendingAttention.toString()) } }) {
              Text(dest.glyph, style = MaterialTheme.typography.titleMedium)
            }
          } else {
            Text(dest.glyph, style = MaterialTheme.typography.titleMedium)
          }
        },
        label = { Text(stringResource(dest.labelRes)) },
      )
    }
  }
}
