package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.MonitorConfig
import com.example.data.ThingSpeakConfig
import com.example.data.ThingSpeakParser
import com.example.ui.theme.MonoNumericStyle
import kotlinx.coroutines.delay

fun copyReadApiKeyToClipboard(context: Context, readApiKey: String) {
  val trimmed = readApiKey.trim()
  if (trimmed.isEmpty()) return
  val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
  val clip = ClipData.newPlainText("ThingSpeak Read API Key", trimmed)
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    clip.description.extras =
      PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
      }
  }
  clipboard.setPrimaryClip(clip)
  Toast.makeText(context, R.string.toast_api_key_copied, Toast.LENGTH_SHORT).show()
}

data class MonitorFormSubmission(
  val id: Long?,
  val name: String,
  val channelId: Long,
  val readApiKey: String,
  val fieldNumber: Int,
  val multiplier: Double,
  val unitLabel: String,
  val createdAtMillis: Long,
  val alertEnabled: Boolean = false,
  val alertThreshold: Double? = null,
  val livePassword: String = "",
)

@Composable
fun MonitorEditorDialog(
  initialMonitor: MonitorConfig?,
  onDismiss: () -> Unit,
  onSave: (MonitorFormSubmission) -> Unit,
) {
  val isEditing = initialMonitor != null

  var nameInput by remember(initialMonitor) { mutableStateOf(initialMonitor?.name.orEmpty()) }
  var channelIdInput by
    remember(initialMonitor) {
      mutableStateOf(initialMonitor?.channelId?.toString().orEmpty())
    }
  var readApiKeyInput by
    remember(initialMonitor) { mutableStateOf(initialMonitor?.readApiKey.orEmpty()) }
  var showApiKey by remember { mutableStateOf(false) }
  var livePasswordInput by
    remember(initialMonitor) { mutableStateOf(initialMonitor?.livePassword.orEmpty()) }
  var showLivePassword by remember { mutableStateOf(false) }
  var justCopiedKey by remember { mutableStateOf(false) }
  val context = LocalContext.current

  LaunchedEffect(justCopiedKey) {
    if (justCopiedKey) {
      delay(1_500L)
      justCopiedKey = false
    }
  }
  var fieldNumber by
    remember(initialMonitor) {
      mutableIntStateOf(initialMonitor?.fieldNumber ?: ThingSpeakConfig.DEFAULT_FIELD_NUMBER)
    }
  var multiplierInput by
    remember(initialMonitor) {
      mutableStateOf(
        initialMonitor?.let { ThingSpeakParser.formatMultiplierCompact(it.multiplier) } ?: "1",
      )
    }
  var unitLabelInput by
    remember(initialMonitor) { mutableStateOf(initialMonitor?.unitLabel.orEmpty()) }
  var alertEnabled by
    remember(initialMonitor) { mutableStateOf(initialMonitor?.alertEnabled ?: false) }
  var alertThresholdInput by
    remember(initialMonitor) {
      mutableStateOf(
        initialMonitor?.alertThreshold?.let { ThingSpeakParser.formatMultiplierCompact(it) }.orEmpty(),
      )
    }

  var channelIdError by remember { mutableStateOf(false) }
  var multiplierError by remember { mutableStateOf(false) }
  var alertThresholdError by remember { mutableStateOf(false) }
  var permissionDenied by remember { mutableStateOf(false) }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      permissionDenied = !granted
    }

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
          .widthIn(max = 460.dp)
          .testTag("monitor_editor_dialog"),
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 22.dp),
      ) {
        Text(
          text =
            stringResource(
              if (isEditing) R.string.dialog_edit_monitor_title else R.string.dialog_add_monitor_title,
            ),
          style = MaterialTheme.typography.headlineMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
          value = nameInput,
          onValueChange = { nameInput = it },
          label = { Text(stringResource(R.string.label_monitor_name)) },
          placeholder = { Text(stringResource(R.string.placeholder_monitor_name)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("input_monitor_name"),
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = channelIdInput,
          onValueChange = { next ->
            channelIdInput = next.filter { it.isDigit() }
            if (channelIdError) channelIdError = false
          },
          label = { Text(stringResource(R.string.label_channel_id)) },
          placeholder = { Text(stringResource(R.string.placeholder_channel_id)) },
          isError = channelIdError,
          supportingText =
            if (channelIdError) {
              { Text(stringResource(R.string.error_channel_id_invalid)) }
            } else {
              null
            },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("input_channel_id"),
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = readApiKeyInput,
          onValueChange = { readApiKeyInput = it },
          label = { Text(stringResource(R.string.label_read_api_key)) },
          supportingText = { Text(stringResource(R.string.supporting_read_api_key)) },
          singleLine = true,
          visualTransformation =
            if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
              if (readApiKeyInput.isNotBlank()) {
                IconButton(
                  onClick = {
                    copyReadApiKeyToClipboard(context, readApiKeyInput)
                    justCopiedKey = true
                  },
                  modifier = Modifier.testTag("dialog_copy_api_key_button"),
                ) {
                  Icon(
                    imageVector =
                      if (justCopiedKey) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.cd_copy_read_api_key),
                    tint =
                      if (justCopiedKey) {
                        MaterialTheme.colorScheme.primary
                      } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                      },
                    modifier = Modifier.size(20.dp),
                  )
                }
              }
              IconButton(onClick = { showApiKey = !showApiKey }) {
                Icon(
                  imageVector =
                    if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                  contentDescription = stringResource(R.string.cd_toggle_api_key_visibility),
                )
              }
            }
          },
          modifier = Modifier.fillMaxWidth().testTag("input_read_api_key"),
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = livePasswordInput,
          onValueChange = { livePasswordInput = it },
          label = { Text(stringResource(R.string.label_live_password)) },
          supportingText = { Text(stringResource(R.string.supporting_live_password)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          visualTransformation =
            if (showLivePassword) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            IconButton(onClick = { showLivePassword = !showLivePassword }) {
              Icon(
                imageVector =
                  if (showLivePassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                contentDescription = stringResource(R.string.cd_toggle_live_password_visibility),
              )
            }
          },
          modifier = Modifier.fillMaxWidth().testTag("input_live_password"),
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
          text = stringResource(R.string.label_field_number),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(6.dp))

        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          listOf(1..4, 5..8).forEach { rowFields ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              rowFields.forEach { field ->
                FilterChip(
                  selected = fieldNumber == field,
                  onClick = { fieldNumber = field },
                  label = {
                    Text(
                      text = "F$field",
                      style = MonoNumericStyle,
                      textAlign = TextAlign.Center,
                      modifier = Modifier.fillMaxWidth(),
                    )
                  },
                  modifier = Modifier.weight(1f).testTag("input_field_$field"),
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = multiplierInput,
          onValueChange = {
            multiplierInput = it
            if (multiplierError) multiplierError = false
          },
          label = { Text(stringResource(R.string.label_multiplier)) },
          placeholder = { Text(stringResource(R.string.placeholder_multiplier)) },
          isError = multiplierError,
          supportingText =
            if (multiplierError) {
              { Text(stringResource(R.string.error_multiplier_invalid)) }
            } else {
              null
            },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("input_multiplier"),
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = unitLabelInput,
          onValueChange = { unitLabelInput = it },
          label = { Text(stringResource(R.string.label_unit)) },
          placeholder = { Text(stringResource(R.string.placeholder_unit)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("input_unit_label"),
        )

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Spacer(modifier = Modifier.height(12.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
              text = stringResource(R.string.section_low_pressure_alert),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = stringResource(R.string.label_enable_low_pressure_alert),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = alertEnabled,
            onCheckedChange = { checked ->
              alertEnabled = checked
              if (!checked) {
                alertThresholdError = false
                permissionDenied = false
              } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !isPostNotificationsGranted(context)
              ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              }
            },
            modifier = Modifier.testTag("editor_alert_enable_switch"),
          )
        }

        if (alertEnabled) {
          Spacer(modifier = Modifier.height(10.dp))
          val trimmedUnit = unitLabelInput.trim()
          OutlinedTextField(
            value = alertThresholdInput,
            onValueChange = { next ->
              alertThresholdInput = next
              if (alertThresholdError) alertThresholdError = false
            },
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
            isError = alertThresholdError,
            supportingText =
              if (alertThresholdError) {
                { Text(stringResource(R.string.error_alert_threshold_invalid)) }
              } else {
                null
              },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("editor_input_alert_threshold"),
          )

          if (permissionDenied) {
            Spacer(modifier = Modifier.height(8.dp))
            NotificationPermissionDeniedCard(
              onOpenSettings = { openAppNotificationSettings(context) },
            )
          }
        }

        Spacer(modifier = Modifier.height(22.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("dialog_cancel_monitor_button"),
          ) {
            Text(text = stringResource(R.string.action_cancel))
          }
          Spacer(modifier = Modifier.width(8.dp))
          Button(
            onClick = {
              val parsedChannel = channelIdInput.trim().toLongOrNull()
              val parsedMultiplier = multiplierInput.trim().toDoubleOrNull()
              val parsedThreshold = alertThresholdInput.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
              val isChannelValid = parsedChannel != null && parsedChannel > 0L
              val isMultiplierValid =
                parsedMultiplier != null &&
                  !parsedMultiplier.isNaN() &&
                  !parsedMultiplier.isInfinite() &&
                  parsedMultiplier != 0.0
              val isThresholdValid = !alertEnabled || parsedThreshold != null

              channelIdError = !isChannelValid
              multiplierError = !isMultiplierValid
              alertThresholdError = !isThresholdValid

              if (isChannelValid && isMultiplierValid && isThresholdValid) {
                onSave(
                  MonitorFormSubmission(
                    id = initialMonitor?.id,
                    name = nameInput.trim(),
                    channelId = parsedChannel!!,
                    readApiKey = readApiKeyInput.trim(),
                    fieldNumber = fieldNumber,
                    multiplier = parsedMultiplier!!,
                    unitLabel = unitLabelInput.trim(),
                    createdAtMillis = initialMonitor?.createdAtMillis ?: System.currentTimeMillis(),
                    alertEnabled = alertEnabled,
                    alertThreshold = parsedThreshold,
                    livePassword = livePasswordInput,
                  ),
                )
              }
            },
            modifier = Modifier.testTag("dialog_save_monitor_button"),
          ) {
            Text(
              text =
                stringResource(
                  if (isEditing) R.string.action_save else R.string.action_add,
                ),
            )
          }
        }
      }
    }
  }
}

@Composable
fun DeleteMonitorDialog(
  monitor: MonitorConfig,
  onDismiss: () -> Unit,
  onConfirmDelete: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = stringResource(R.string.dialog_delete_title)) },
    text = {
      Text(
        text =
          stringResource(
            R.string.dialog_delete_body,
            monitor.displayTitle(),
            monitor.channelId,
          ),
      )
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(text = stringResource(R.string.action_cancel))
      }
    },
    confirmButton = {
      TextButton(
        onClick = onConfirmDelete,
        colors =
          ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.error,
          ),
        modifier = Modifier.testTag("confirm_delete_monitor_button"),
      ) {
        Text(text = stringResource(R.string.drawer_action_delete))
      }
    },
  )
}
