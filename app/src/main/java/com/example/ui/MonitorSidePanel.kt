package com.example.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ControlPointDuplicate
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.MonitorConfig
import com.example.ui.theme.MonoNumericStyle

@Composable
fun ModalMonitorDrawerSheet(
  monitors: List<MonitorConfig>,
  activeMonitorId: Long?,
  onSelectMonitor: (MonitorConfig) -> Unit,
  onAddMonitorClick: () -> Unit,
  onEditMonitorClick: (MonitorConfig) -> Unit,
  onDuplicateMonitorClick: (MonitorConfig) -> Unit,
  onDeleteMonitorClick: (MonitorConfig) -> Unit,
) {
  ModalDrawerSheet(
    drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    drawerContentColor = MaterialTheme.colorScheme.onSurface,
    windowInsets = WindowInsets.safeDrawing,
    modifier = Modifier.width(308.dp),
  ) {
    MonitorSidePanelContent(
      monitors = monitors,
      activeMonitorId = activeMonitorId,
      onSelectMonitor = onSelectMonitor,
      onAddMonitorClick = onAddMonitorClick,
      onEditMonitorClick = onEditMonitorClick,
      onDuplicateMonitorClick = onDuplicateMonitorClick,
      onDeleteMonitorClick = onDeleteMonitorClick,
    )
  }
}

@Composable
fun PermanentMonitorDrawerSheet(
  monitors: List<MonitorConfig>,
  activeMonitorId: Long?,
  onSelectMonitor: (MonitorConfig) -> Unit,
  onAddMonitorClick: () -> Unit,
  onEditMonitorClick: (MonitorConfig) -> Unit,
  onDuplicateMonitorClick: (MonitorConfig) -> Unit,
  onDeleteMonitorClick: (MonitorConfig) -> Unit,
) {
  PermanentDrawerSheet(
    drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    drawerContentColor = MaterialTheme.colorScheme.onSurface,
    windowInsets = WindowInsets.safeDrawing,
    modifier = Modifier.width(296.dp),
  ) {
    MonitorSidePanelContent(
      monitors = monitors,
      activeMonitorId = activeMonitorId,
      onSelectMonitor = onSelectMonitor,
      onAddMonitorClick = onAddMonitorClick,
      onEditMonitorClick = onEditMonitorClick,
      onDuplicateMonitorClick = onDuplicateMonitorClick,
      onDeleteMonitorClick = onDeleteMonitorClick,
    )
  }
}

@Composable
private fun MonitorSidePanelContent(
  monitors: List<MonitorConfig>,
  activeMonitorId: Long?,
  onSelectMonitor: (MonitorConfig) -> Unit,
  onAddMonitorClick: () -> Unit,
  onEditMonitorClick: (MonitorConfig) -> Unit,
  onDuplicateMonitorClick: (MonitorConfig) -> Unit,
  onDeleteMonitorClick: (MonitorConfig) -> Unit,
) {
  Column(
    modifier =
      Modifier.fillMaxHeight()
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 14.dp)
        .navigationBarsPadding(),
  ) {
    // Gemini-style prominent "New monitor" pill button at the top
    FilledTonalButton(
      onClick = onAddMonitorClick,
      shape = RoundedCornerShape(999.dp),
      contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = 50.dp)
          .testTag("drawer_add_monitor_button"),
    ) {
      Icon(
        imageVector = Icons.Outlined.Add,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.width(10.dp))
      Text(
        text = stringResource(R.string.drawer_new_monitor),
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
        maxLines = 1,
      )
    }

    Spacer(modifier = Modifier.height(20.dp))

    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = stringResource(R.string.drawer_section_monitors),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (monitors.isNotEmpty()) {
        Text(
          text = monitors.size.toString(),
          style = MonoNumericStyle.copy(fontSize = 11.sp),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    Spacer(modifier = Modifier.height(8.dp))

    if (monitors.isEmpty()) {
      Box(
        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 24.dp),
        contentAlignment = Alignment.TopStart,
      ) {
        Text(
          text = stringResource(R.string.drawer_empty_hint),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else {
      LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth().testTag("drawer_monitors_list"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        items(items = monitors, key = { it.id }) { monitor ->
          MonitorDrawerItem(
            monitor = monitor,
            isSelected = monitor.id == activeMonitorId,
            onClick = { onSelectMonitor(monitor) },
            onEdit = { onEditMonitorClick(monitor) },
            onDuplicate = { onDuplicateMonitorClick(monitor) },
            onDelete = { onDeleteMonitorClick(monitor) },
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(8.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    Spacer(modifier = Modifier.height(10.dp))

    Text(
      text = stringResource(R.string.drawer_long_press_hint),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MonitorDrawerItem(
  monitor: MonitorConfig,
  isSelected: Boolean,
  onClick: () -> Unit,
  onEdit: () -> Unit,
  onDuplicate: () -> Unit,
  onDelete: () -> Unit,
) {
  val haptic = LocalHapticFeedback.current
  val context = LocalContext.current
  var menuExpanded by remember { mutableStateOf(false) }

  val containerColor =
    if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
  val primaryTextColor =
    if (isSelected) {
      MaterialTheme.colorScheme.onSecondaryContainer
    } else {
      MaterialTheme.colorScheme.onSurface
    }
  val secondaryTextColor =
    if (isSelected) {
      MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
    } else {
      MaterialTheme.colorScheme.onSurfaceVariant
    }

  val metadataText =
    buildString {
      append("CH ${monitor.channelId} · F${monitor.fieldNumber}")
      if (monitor.unitLabel.isNotBlank()) {
        append(" · ${monitor.unitLabel}")
      }
    }

  Box(modifier = Modifier.fillMaxWidth()) {
    Surface(
      shape = RoundedCornerShape(24.dp),
      color = containerColor,
      modifier =
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(24.dp))
          .combinedClickable(
            onClick = onClick,
            onLongClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              menuExpanded = true
            },
          )
          .testTag("drawer_monitor_item_${monitor.id}"),
    ) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(
          imageVector =
            if (monitor.isPrivate) Icons.Outlined.Lock else Icons.Outlined.Sensors,
          contentDescription =
            if (monitor.isPrivate) stringResource(R.string.cd_private_channel) else null,
          tint =
            if (isSelected) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
          modifier = Modifier.size(18.dp),
        )

        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = monitor.displayTitle(),
            style =
              MaterialTheme.typography.bodyLarge.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
              ),
            color = primaryTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = metadataText,
            style = MonoNumericStyle.copy(fontSize = 11.sp),
            color = secondaryTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        if (monitor.hasActiveAlert) {
          Icon(
            imageVector = Icons.Outlined.NotificationsActive,
            contentDescription = stringResource(R.string.cd_alert_active_indicator),
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(16.dp).testTag("drawer_alert_indicator_${monitor.id}"),
          )
        }

        if (monitor.isPrivate) {
          IconButton(
            onClick = { copyReadApiKeyToClipboard(context, monitor.readApiKey) },
            modifier =
              Modifier.minimumInteractiveComponentSize()
                .testTag("drawer_copy_api_key_${monitor.id}"),
          ) {
            Icon(
              imageVector = Icons.Outlined.ContentCopy,
              contentDescription = stringResource(R.string.cd_copy_read_api_key),
              tint = secondaryTextColor,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    DropdownMenu(
      expanded = menuExpanded,
      onDismissRequest = { menuExpanded = false },
      modifier = Modifier.testTag("monitor_context_menu_${monitor.id}"),
    ) {
      if (monitor.isPrivate) {
        DropdownMenuItem(
          text = { Text(text = stringResource(R.string.drawer_action_copy_api_key)) },
          leadingIcon = {
            Icon(
              imageVector = Icons.Outlined.ContentCopy,
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
          },
          onClick = {
            menuExpanded = false
            copyReadApiKeyToClipboard(context, monitor.readApiKey)
          },
          modifier = Modifier.testTag("monitor_menu_copy_key_${monitor.id}"),
        )
      }
      DropdownMenuItem(
        text = { Text(text = stringResource(R.string.drawer_action_edit)) },
        leadingIcon = {
          Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
        },
        onClick = {
          menuExpanded = false
          onEdit()
        },
        modifier = Modifier.testTag("monitor_menu_edit_${monitor.id}"),
      )
      DropdownMenuItem(
        text = { Text(text = stringResource(R.string.drawer_action_duplicate)) },
        leadingIcon = {
          Icon(
            imageVector = Icons.Outlined.ControlPointDuplicate,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
        },
        onClick = {
          menuExpanded = false
          onDuplicate()
        },
        modifier = Modifier.testTag("monitor_menu_duplicate_${monitor.id}"),
      )
      DropdownMenuItem(
        text = {
          Text(
            text = stringResource(R.string.drawer_action_delete),
            color = MaterialTheme.colorScheme.error,
          )
        },
        leadingIcon = {
          Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
          )
        },
        onClick = {
          menuExpanded = false
          onDelete()
        },
        modifier = Modifier.testTag("monitor_menu_delete_${monitor.id}"),
      )
    }
  }
}
