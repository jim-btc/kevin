package dev.kevin.android

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import dev.kevin.android.service.KevinMonitorService
import dev.kevin.android.ui.KevinApp
import dev.kevin.android.ui.theme.KevinTheme

class MainActivity : ComponentActivity() {
    private val pendingSurfaceId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleNotificationIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            KevinTheme {
                KevinApp(
                    deepLinkSurfaceId = pendingSurfaceId.value,
                    onConsumeDeepLink = { pendingSurfaceId.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val sid = intent?.getStringExtra(KevinMonitorService.EXTRA_SURFACE_ID)
        if (!sid.isNullOrBlank()) {
            pendingSurfaceId.value = sid
        }
    }
}
