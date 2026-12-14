package com.dshandroid.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.dshandroid.app.notify.RemoteNotifyService
import com.dshandroid.app.settings.ConfigStore
import com.dshandroid.app.ui.AppRoot
import com.dshandroid.app.ui.theme.DSHAndroidTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // B24: reserve the left edge strip for the navigation drawer swipe;
        // without the exclusion the system back gesture wins on
        // gesture-navigation devices. (Right-edge back still works.)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val stripPx = (32 * resources.displayMetrics.density).toInt()
            val exclusion = listOf(
                android.graphics.Rect(0, 0, stripPx, resources.displayMetrics.heightPixels),
            )
            // PhoneWindow rejects the call before the decor view is attached
            // ("view not added"), so apply it once the view is posted.
            window.decorView.post {
                runCatching { window.systemGestureExclusionRects = exclusion }
                runCatching { window.decorView.systemGestureExclusionRects = exclusion }
            }
        }
        requestNotificationPermissionIfConfigured()
        val seedIdx = ConfigStore(this).themeSeed
        val seedColor = com.dshandroid.app.ui.theme.ThemeSeedOptions.getOrNull(seedIdx)
            ?.second?.takeIf { it != 0L }?.let { androidx.compose.ui.graphics.Color(it) }
        setContent {
            DSHAndroidTheme(dynamicColor = true, seedColor = seedColor) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        RemoteNotifyService.setAppForeground(true)
    }

    override fun onStop() {
        RemoteNotifyService.setAppForeground(false)
        super.onStop()
    }

    private fun requestNotificationPermissionIfConfigured() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ConfigStore(this).load() == null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_POST_NOTIFICATIONS)
        }
    }

    private companion object {
        const val REQUEST_POST_NOTIFICATIONS = 42
    }
}
