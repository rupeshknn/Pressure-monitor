package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.notifications.AndroidPressureAlertNotifier
import com.example.ui.TorrMonitorRoute
import com.example.ui.theme.TorrMonitorTheme

class MainActivity : ComponentActivity() {
  private var launchMonitorId by mutableStateOf<Long?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    launchMonitorId = extractMonitorId(intent)
    enableEdgeToEdge()
    setContent {
      TorrMonitorTheme {
        TorrMonitorRoute(launchMonitorId = launchMonitorId)
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    extractMonitorId(intent)?.let { launchMonitorId = it }
  }

  private fun extractMonitorId(intent: Intent?): Long? {
    if (intent == null || !intent.hasExtra(AndroidPressureAlertNotifier.EXTRA_MONITOR_ID)) {
      return null
    }
    return intent.getLongExtra(AndroidPressureAlertNotifier.EXTRA_MONITOR_ID, -1L)
      .takeIf { it > 0L }
  }
}
