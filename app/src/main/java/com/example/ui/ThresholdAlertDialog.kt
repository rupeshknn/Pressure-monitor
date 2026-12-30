package com.example.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.MonitorConfig
import com.example.data.ThingSpeakParser
import com.example.ui.theme.MonoNumericStyle

internal fun isPostNotificationsGranted(context: Context): Boolean {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
  return ContextCompat.checkSelfPermission(
    context,
    Manifest.permission.POST_NOTIFICATIONS,
  ) == PackageManager.PERMISSION_GRANTED
}

internal fun openAppNotificationSettings(context: Context) {
  val intent =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
      }
    } else {
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
      }
    }
  intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  runCatching { context.startActivity(intent) }
}

@Composable
internal fun NotificationPermissionDeniedCard(
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.errorContainer,
    contentColor = MaterialTheme.colorScheme.onErrorContainer,
    modifier = modifier.fillMaxWidth().testTag("alert_permission_denied_banner"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.NotificationsOff,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = stringResource(R.string.alert_permission_denied_message),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.weight(1f),
      )
      TextButton(
        onClick = onOpenSettings,
        colors =
          ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
          ),
        modifier = Modifier.minimumInteractiveComponentSize().testTag("open_notification_settings_button"),
      ) {
        Text(text = stringResource(R.string.action_open_notification_settings))
      }
    }
  }
}

@Composable
fun ThresholdAlertDialog(
  monitor: MonitorConfig,
  latestScaledValue: Double?,
  onDismiss: () -> Unit,
  onSave: (enabled: Boolean, threshold: Double?) -> Unit,
) {
  val context = LocalContext.current
  var alertEnabled by remember(monitor) { mutableStateOf(monitor.alertEnabled) }
  var thresholdInput by
    remember(monitor) {
      mutableStateOf(
        monitor.alertThreshold?.let { ThingSpeakParser.formatMultiplierCompact(it) }.orEmpty(),
      )
    }
  var thresholdError by remember { mutableStateOf(false) }
  var permissionDenied by remember { mutableStateOf(false) }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      permissionDenied = !granted
    }

  val trimmedUnit = monitor.unitLabel.trim()

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 6.dp,
      modifier =
        Modifier.fillMaxWidth()
          .padding(horizontal = 20.dp)
          .widthIn(max = 440.dp)
          .testTag("threshold_alert_dialog"),
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 22.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.NotificationsActive,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(24.dp),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.dialog_alert_title),
              style = MaterialTheme.typography.headlineSmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = monitor.displayTitle(),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.label_enable_low_pressure_alert),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
          )
          Switch(
            checked = alertEnabled,
            onCheckedChange = { checked ->
              alertEnabled = checked
              if (!checked) {
                thresholdError = false
                permissionDenied = false
              } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !isPostNotificationsGranted(context)
              ) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              }
            },
            modifier = Modifier.testTag("alert_enable_switch"),
          )
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = thresholdInput,
          onValueChange = { next ->
            thresholdInput = next
            if (thresholdError) thresholdError = false
          },
          enabled = alertEnabled,
          label = { Text(stringResource(R.string.label_alert_threshold)) },
          placeholder = { Text(stringResource(R.string.placeholder_alert_threshold)) },
          suffix =
            if (trimmedUnit.isNotEmpty()) {
              {
                Text(
                  text = trimmedUnit,
                  style = MonoNumericStyle,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            } else {
              null
            },
          isError = thresholdError,
          supportingText = {
            when {
              thresholdError -> Text(stringResource(R.string.error_alert_threshold_invalid))
              latestScaledValue != null -> {
                val formattedCurrent =
                  com.example.data.ScientificFormatter.formatCompact(latestScaledValue, trimmedUnit)
                Text(stringResource(R.string.alert_current_reading_hint, formattedCurrent))
              }
            }
          },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("input_alert_threshold"),
        )

        if (permissionDenied) {
          Spacer(modifier = Modifier.height(12.dp))
          NotificationPermissionDeniedCard(
            onOpenSettings = { openAppNotificationSettings(context) },
          )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
          text = stringResource(R.string.alert_behavior_note),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(20.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("dialog_cancel_alert_button"),
          ) {
            Text(text = stringResource(R.string.action_cancel))
          }
          Spacer(modifier = Modifier.width(8.dp))
          Button(
            onClick = {
              val trimmed = thresholdInput.trim()
              val parsed = trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }
              if (alertEnabled && parsed == null) {
                thresholdError = true
                return@Button
              }
              if (alertEnabled &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !isPostNotificationsGranted(context)
              ) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              }
              onSave(alertEnabled, parsed)
            },
            modifier = Modifier.testTag("dialog_save_alert_button"),
          ) {
            Text(text = stringResource(R.string.action_save))
          }
        }
      }
    }
  }
}
