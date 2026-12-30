package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.ChannelSnapshot
import com.example.data.DataViewport
import com.example.data.LiveStatus
import com.example.data.MonitorConfig
import com.example.data.PlotSeriesProcessor
import com.example.data.SampleWindow
import com.example.data.SavedPressureYState
import com.example.data.ScientificFormatter
import com.example.data.ThingSpeakParser
import com.example.data.YAxisMode
import com.example.ui.theme.HeroReadoutTextStyle
import com.example.ui.theme.LocalPlotColors
import com.example.ui.theme.MonoNumericStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@Composable
fun TorrMonitorRoute(
  launchMonitorId: Long? = null,
  viewModel: MonitorViewModel =
    viewModel(factory = MonitorViewModel.createFactory(LocalContext.current)),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  LaunchedEffect(launchMonitorId, uiState.isStoreReady) {
    if (launchMonitorId != null && uiState.isStoreReady) {
      viewModel.selectMonitor(launchMonitorId)
    }
  }

  TorrMonitorAppShell(
    uiState = uiState,
    onSelectMonitor = viewModel::selectMonitor,
    onAddMonitor = { form ->
      viewModel.addMonitor(
        name = form.name,
        channelId = form.channelId,
        readApiKey = form.readApiKey,
        fieldNumber = form.fieldNumber,
        multiplier = form.multiplier,
        unitLabel = form.unitLabel,
        alertEnabled = form.alertEnabled,
        alertThreshold = form.alertThreshold,
        livePassword = form.livePassword,
      )
    },
    onUpdateMonitor = { form ->
      val existingId = form.id ?: return@TorrMonitorAppShell
      viewModel.updateMonitor(
        MonitorConfig(
          id = existingId,
          name = form.name,
          channelId = form.channelId,
          readApiKey = form.readApiKey,
          fieldNumber = form.fieldNumber,
          multiplier = form.multiplier,
          unitLabel = form.unitLabel,
          createdAtMillis = form.createdAtMillis,
          alertEnabled = form.alertEnabled,
          alertThreshold = form.alertThreshold,
          livePassword = form.livePassword,
        ),
      )
    },
    onUpdateMonitorAlert = viewModel::updateMonitorAlert,
    onDuplicateMonitor = viewModel::duplicateMonitor,
    onDeleteMonitor = viewModel::deleteMonitor,
    onRefresh = viewModel::refreshNow,
    onToggleAutoRefresh = viewModel::toggleAutoRefresh,
    onSelectWindow = viewModel::selectWindow,
    onViewField = viewModel::viewField,
  )
}

@Composable
fun TorrMonitorAppShell(
  uiState: MonitorUiState,
  onSelectMonitor: (Long) -> Unit,
  onAddMonitor: (MonitorFormSubmission) -> Unit,
  onUpdateMonitor: (MonitorFormSubmission) -> Unit,
  onUpdateMonitorAlert: (Long, Boolean, Double?) -> Unit = { _, _, _ -> },
  onDuplicateMonitor: (MonitorConfig) -> Unit = {},
  onDeleteMonitor: (Long) -> Unit,
  onRefresh: () -> Unit,
  onToggleAutoRefresh: () -> Unit,
  onSelectWindow: (SampleWindow) -> Unit,
  onViewField: (Int) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
  val scope = rememberCoroutineScope()

  var showAddDialog by remember { mutableStateOf(false) }
  var editingMonitor by remember { mutableStateOf<MonitorConfig?>(null) }
  var deletingMonitor by remember { mutableStateOf<MonitorConfig?>(null) }
  var alertDialogMonitor by remember { mutableStateOf<MonitorConfig?>(null) }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val usePermanentDrawer = maxWidth >= 840.dp

    if (!usePermanentDrawer) {
      BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
      }
    }

    val handleSelectMonitor: (MonitorConfig) -> Unit = { monitor ->
      onSelectMonitor(monitor.id)
      if (!usePermanentDrawer) {
        scope.launch { drawerState.close() }
      }
    }

    val handleAddClick: () -> Unit = {
      if (!usePermanentDrawer) {
        scope.launch { drawerState.close() }
      }
      showAddDialog = true
    }

    val handleEditClick: (MonitorConfig) -> Unit = { monitor ->
      if (!usePermanentDrawer) {
        scope.launch { drawerState.close() }
      }
      editingMonitor = monitor
    }

    val handleDeleteClick: (MonitorConfig) -> Unit = { monitor ->
      deletingMonitor = monitor
    }

    if (usePermanentDrawer) {
      PermanentNavigationDrawer(
        drawerContent = {
          PermanentMonitorDrawerSheet(
            monitors = uiState.monitors,
            activeMonitorId = uiState.activeMonitorId,
            onSelectMonitor = handleSelectMonitor,
            onAddMonitorClick = handleAddClick,
            onEditMonitorClick = handleEditClick,
            onDuplicateMonitorClick = onDuplicateMonitor,
            onDeleteMonitorClick = handleDeleteClick,
          )
        },
      ) {
        TorrMonitorScreen(
          uiState = uiState,
          showMenuButton = false,
          onOpenDrawer = {},
          onAddMonitorClick = { showAddDialog = true },
          onAlertSettingsClick = { alertDialogMonitor = uiState.activeMonitor },
          onRefresh = onRefresh,
          onToggleAutoRefresh = onToggleAutoRefresh,
          onSelectWindow = onSelectWindow,
          onViewField = onViewField,
        )
      }
    } else {
      ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
          ModalMonitorDrawerSheet(
            monitors = uiState.monitors,
            activeMonitorId = uiState.activeMonitorId,
            onSelectMonitor = handleSelectMonitor,
            onAddMonitorClick = handleAddClick,
            onEditMonitorClick = handleEditClick,
            onDuplicateMonitorClick = onDuplicateMonitor,
            onDeleteMonitorClick = handleDeleteClick,
          )
        },
      ) {
        TorrMonitorScreen(
          uiState = uiState,
          showMenuButton = true,
          onOpenDrawer = { scope.launch { drawerState.open() } },
          onAddMonitorClick = { showAddDialog = true },
          onAlertSettingsClick = { alertDialogMonitor = uiState.activeMonitor },
          onRefresh = onRefresh,
          onToggleAutoRefresh = onToggleAutoRefresh,
          onSelectWindow = onSelectWindow,
          onViewField = onViewField,
        )
      }
    }
  }

  if (showAddDialog) {
    MonitorEditorDialog(
      initialMonitor = null,
      onDismiss = { showAddDialog = false },
      onSave = { form ->
        showAddDialog = false
        onAddMonitor(form)
      },
    )
  }

  editingMonitor?.let { target ->
    MonitorEditorDialog(
      initialMonitor = target,
      onDismiss = { editingMonitor = null },
      onSave = { form ->
        editingMonitor = null
        onUpdateMonitor(form)
      },
    )
  }

  deletingMonitor?.let { target ->
    DeleteMonitorDialog(
      monitor = target,
      onDismiss = { deletingMonitor = null },
      onConfirmDelete = {
        deletingMonitor = null
        onDeleteMonitor(target.id)
      },
    )
  }

  alertDialogMonitor?.let { target ->
    val currentTarget = uiState.monitors.firstOrNull { it.id == target.id } ?: target
    val latestValue =
      uiState.snapshot?.takeIf { it.monitorId == currentTarget.id }?.latestPoint?.scaledValue
    ThresholdAlertDialog(
      monitor = currentTarget,
      latestScaledValue = latestValue,
      onDismiss = { alertDialogMonitor = null },
      onSave = { enabled, threshold ->
        alertDialogMonitor = null
        onUpdateMonitorAlert(currentTarget.id, enabled, threshold)
      },
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrMonitorScreen(
  uiState: MonitorUiState,
  showMenuButton: Boolean = true,
  onOpenDrawer: () -> Unit = {},
  onAddMonitorClick: () -> Unit = {},
  onAlertSettingsClick: () -> Unit = {},
  onRefresh: () -> Unit,
  onToggleAutoRefresh: () -> Unit,
  onSelectWindow: (SampleWindow) -> Unit,
  onViewField: (Int) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val activeMonitor = uiState.activeMonitor
  val shownMonitor = uiState.shownMonitor
  var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(uiState.snapshot?.latestPoint?.timestampMillis) {
    while (true) {
      nowMillis = System.currentTimeMillis()
      delay(1_000L)
    }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      TopAppBar(
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
          ),
        navigationIcon = {
          if (showMenuButton) {
            IconButton(
              onClick = onOpenDrawer,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("open_drawer_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = stringResource(R.string.cd_open_drawer),
                tint = MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        },
        title = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text =
                activeMonitor?.displayTitle(uiState.snapshot?.channelName)
                  ?: stringResource(R.string.app_name),
              style = MaterialTheme.typography.titleLarge,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false).testTag("top_bar_monitor_title"),
            )
            if (activeMonitor != null) {
              Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  if (activeMonitor.isPrivate) {
                    Icon(
                      imageVector = Icons.Outlined.Lock,
                      contentDescription = stringResource(R.string.cd_private_channel),
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(12.dp),
                    )
                  }
                  Text(
                    text = stringResource(R.string.channel_badge_format, activeMonitor.channelId),
                    style =
                      MonoNumericStyle.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                      ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                  )
                }
              }
            }
          }
        },
        actions = {
          if (activeMonitor != null) {
            IconButton(
              onClick = onAlertSettingsClick,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("alert_settings_button"),
            ) {
              Icon(
                imageVector =
                  if (activeMonitor.hasActiveAlert) {
                    Icons.Filled.NotificationsActive
                  } else {
                    Icons.Outlined.NotificationsNone
                  },
                contentDescription = stringResource(R.string.cd_alert_settings),
                tint =
                  if (activeMonitor.hasActiveAlert) {
                    MaterialTheme.colorScheme.tertiary
                  } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                  },
              )
            }

            IconButton(
              onClick = onToggleAutoRefresh,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("auto_refresh_toggle"),
            ) {
              Icon(
                imageVector =
                  if (uiState.isAutoRefreshEnabled) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription =
                  stringResource(
                    if (uiState.isAutoRefreshEnabled) {
                      R.string.cd_pause_auto_refresh
                    } else {
                      R.string.cd_resume_auto_refresh
                    },
                  ),
                tint =
                  if (uiState.isAutoRefreshEnabled) {
                    MaterialTheme.colorScheme.primary
                  } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                  },
              )
            }

            IconButton(
              onClick = onRefresh,
              enabled = !uiState.isRefreshing,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("refresh_button"),
            ) {
              if (uiState.isRefreshing && uiState.snapshot != null) {
                CircularProgressIndicator(
                  modifier = Modifier.size(20.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.primary,
                )
              } else {
                Icon(
                  imageVector = Icons.Outlined.Refresh,
                  contentDescription = stringResource(R.string.cd_refresh),
                  tint = MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          }
        },
      )
    },
  ) { innerPadding ->
    BoxWithConstraints(
      modifier =
        Modifier.fillMaxSize()
          .padding(innerPadding)
          .padding(horizontal = 16.dp, vertical = 8.dp),
      contentAlignment = Alignment.TopCenter,
    ) {
      val isWide = maxWidth >= 600.dp
      val needsScroll = !isWide && maxHeight < 580.dp

      Column(
        modifier = Modifier.widthIn(max = 1120.dp).fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        AnimatedVisibility(visible = uiState.errorMessage != null && activeMonitor != null) {
          ErrorStatusBanner(
            message =
              if (uiState.errorMessage == MonitorViewModel.NETWORK_ERROR_KEY) {
                stringResource(R.string.error_network_generic)
              } else {
                uiState.errorMessage ?: stringResource(R.string.error_network_generic)
              },
            onRetry = onRefresh,
          )
        }

        if (uiState.isStoreReady && activeMonitor == null) {
          NoMonitorsEmptyState(
            onAddMonitorClick = onAddMonitorClick,
            modifier = Modifier.fillMaxSize(),
          )
        } else if (activeMonitor == null || shownMonitor == null || (uiState.isLoading && uiState.snapshot == null)) {
          LoadingMonitorState(
            channelId = activeMonitor?.channelId,
            modifier = Modifier.fillMaxSize(),
          )
        } else if (isWide) {
          Row(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            HeroReadoutCard(
              monitor = activeMonitor,
              shownMonitor = shownMonitor,
              snapshot = uiState.snapshot,
              nowMillis = nowMillis,
              onAlertClick = onAlertSettingsClick,
              onViewField = onViewField,
              modifier = Modifier.weight(0.42f).fillMaxHeight(),
            )
            PlotVsTimeCard(
              monitor = shownMonitor,
              snapshot = uiState.snapshot?.forField(shownMonitor.fieldNumber),
              selectedWindow = uiState.selectedWindow,
              onSelectWindow = onSelectWindow,
              modifier = Modifier.weight(0.58f).fillMaxHeight(),
            )
          }
        } else {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .weight(1f)
                .then(if (needsScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            HeroReadoutCard(
              monitor = activeMonitor,
              shownMonitor = shownMonitor,
              snapshot = uiState.snapshot,
              nowMillis = nowMillis,
              onAlertClick = onAlertSettingsClick,
              onViewField = onViewField,
              modifier = Modifier.fillMaxWidth(),
            )
            PlotVsTimeCard(
              monitor = shownMonitor,
              snapshot = uiState.snapshot?.forField(shownMonitor.fieldNumber),
              selectedWindow = uiState.selectedWindow,
              onSelectWindow = onSelectWindow,
              modifier =
                if (needsScroll) {
                  Modifier.fillMaxWidth().height(340.dp)
                } else {
                  Modifier.fillMaxWidth().weight(1f).heightIn(min = 260.dp)
                },
            )
          }
        }
      }
    }
  }
}

/** The big number. Swiping sideways slides through the channel's fields. */
@Composable
private fun HeroReadoutCard(
  monitor: MonitorConfig,
  shownMonitor: MonitorConfig,
  snapshot: ChannelSnapshot?,
  nowMillis: Long,
  onAlertClick: () -> Unit,
  onViewField: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val fields = snapshot?.fieldNumbers ?: listOf(monitor.fieldNumber)
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border =
      BorderStroke(
        width = 1.dp,
        color = LocalPlotColors.current.cardBorder,
      ),
  ) {
    key(monitor.id) {
      val pagerState =
        rememberPagerState(
          initialPage = fields.indexOf(shownMonitor.fieldNumber).coerceAtLeast(0),
        ) {
          fields.size
        }
      val currentFields by rememberUpdatedState(fields)
      val currentOnViewField by rememberUpdatedState(onViewField)
      LaunchedEffect(pagerState) {
        // Only once the slide has come to rest: redrawing the plot mid-swipe would make it stutter.
        snapshotFlow { pagerState.settledPage }
          .drop(1)
          .collect { page -> currentFields.getOrNull(page)?.let(currentOnViewField) }
      }

      Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
          state = pagerState,
          beyondViewportPageCount = 1, // the neighbours are drawn before the finger moves
          key = { page -> fields.getOrElse(page) { -page } },
          modifier = Modifier.fillMaxWidth().testTag("hero_field_pager"),
        ) { page ->
          val field = fields.getOrElse(page) { monitor.fieldNumber }
          HeroReadoutPage(
            monitor =
              if (field == monitor.fieldNumber) {
                monitor
              } else {
                monitor.copy(fieldNumber = field, alertEnabled = false)
              },
            snapshot = snapshot?.forField(field),
            nowMillis = nowMillis,
            onAlertClick = onAlertClick,
            reserveAlertSpace = monitor.hasActiveAlert,
            tagSuffix = if (page == pagerState.currentPage) "" else "_field_$field",
          )
        }
        if (fields.size > 1) {
          Row(
            modifier =
              Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("hero_field_dots"),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
          ) {
            fields.indices.forEach { index ->
              Box(
                modifier =
                  Modifier.size(6.dp)
                    .background(
                      color =
                        if (index == pagerState.currentPage) {
                          MaterialTheme.colorScheme.primary
                        } else {
                          MaterialTheme.colorScheme.outlineVariant
                        },
                      shape = CircleShape,
                    ),
              )
            }
          }
        }
      }
    }
  }
}

/** Every page has the same height, whatever it shows, so nothing below moves during a swipe. */
@Composable
private fun HeroReadoutPage(
  monitor: MonitorConfig,
  snapshot: ChannelSnapshot?,
  nowMillis: Long,
  onAlertClick: () -> Unit,
  reserveAlertSpace: Boolean,
  tagSuffix: String,
) {
  val latest = snapshot?.latestPoint
  val scientificParts =
    remember(latest?.scaledValue) {
      latest?.let { ScientificFormatter.decompose(it.scaledValue, decimals = 2) }
    }
  val multiplierLabel = remember(monitor.multiplier) { ThingSpeakParser.formatMultiplierCompact(monitor.multiplier) }
  val fieldName = snapshot?.fieldLabel?.takeIf { it != "Field ${monitor.fieldNumber}" }
  val subtitleText =
    if (fieldName != null && monitor.multiplier == 1.0) {
      stringResource(R.string.field_named_subtitle, fieldName, monitor.fieldNumber)
    } else if (fieldName != null) {
      stringResource(
        R.string.field_named_scaled_subtitle,
        fieldName,
        monitor.fieldNumber,
        multiplierLabel,
      )
    } else if (monitor.multiplier == 1.0) {
      stringResource(R.string.field_only_subtitle, monitor.fieldNumber)
    } else {
      stringResource(R.string.field_scaled_subtitle, monitor.fieldNumber, multiplierLabel)
    }

  val trimmedUnit = monitor.unitLabel.trim()
  val dynamicUnitBadge =
    remember(scientificParts?.exponent, trimmedUnit) {
      if (scientificParts != null && scientificParts.mantissa.isFinite()) {
        ScientificFormatter.annotatedScaleAndUnit(scientificParts.exponent, trimmedUnit)
      } else {
        AnnotatedString(trimmedUnit)
      }
    }

  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = subtitleText,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      when (snapshot?.liveStatus) {
        LiveStatus.LIVE ->
          Text(
            text = stringResource(R.string.live_badge),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("live_badge$tagSuffix"),
          )
        LiveStatus.WRONG_PASSWORD ->
          Text(
            text = stringResource(R.string.live_wrong_password),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("live_wrong_password$tagSuffix"),
          )
        else -> Unit
      }
    }

    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.Start,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val displayString =
        scientificParts?.mantissaText ?: stringResource(R.string.no_reading_placeholder)
      val dynamicFontSize =
        when {
          displayString.length <= 5 -> 64.sp
          displayString.length <= 7 -> 52.sp
          else -> 42.sp
        }

      val numberHeight = with(LocalDensity.current) { (64.sp * 1.05f).toDp() }
      Box(
        modifier = Modifier.heightIn(min = numberHeight),
        contentAlignment = Alignment.CenterStart,
      ) {
        Text(
          text = displayString,
          style = HeroReadoutTextStyle.copy(fontSize = dynamicFontSize, lineHeight = dynamicFontSize * 1.05f),
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.testTag("hero_value_text$tagSuffix"),
        )
      }

      val alertThreshold = monitor.alertThreshold
      val isBelowAlert =
        monitor.hasActiveAlert &&
          alertThreshold != null &&
          latest != null &&
          latest.scaledValue < alertThreshold

      // Scrolls only when the badges do not fit; otherwise it would take swipes from the pager.
      val badgeScroll = rememberScrollState()
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = if (reserveAlertSpace) 48.dp else 32.dp)
            .horizontalScroll(badgeScroll, enabled = badgeScroll.maxValue in 1 until Int.MAX_VALUE),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (dynamicUnitBadge.isNotEmpty()) {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
          ) {
            Text(
              text = dynamicUnitBadge,
              style =
                MonoNumericStyle.copy(
                  fontSize = 14.sp,
                  fontWeight = FontWeight.SemiBold,
                ),
              modifier =
                Modifier.padding(horizontal = 11.dp, vertical = 5.dp).testTag("hero_unit_text$tagSuffix"),
            )
          }
        }

        if (monitor.hasActiveAlert && alertThreshold != null) {
          val annotatedThreshold = ScientificFormatter.annotatedCompact(alertThreshold, trimmedUnit)
          val alertPrefix =
            stringResource(
              if (isBelowAlert) {
                R.string.hero_alert_triggered_format
              } else {
                R.string.hero_alert_armed_format
              },
              "",
            ).trim()
          val alertBadgeText =
            remember(alertPrefix, annotatedThreshold) {
              buildAnnotatedString {
                append(alertPrefix)
                if (alertPrefix.isNotEmpty()) append(' ')
                append(annotatedThreshold)
              }
            }
          Surface(
            onClick = onAlertClick,
            shape = RoundedCornerShape(10.dp),
            color =
              if (isBelowAlert) {
                MaterialTheme.colorScheme.errorContainer
              } else {
                MaterialTheme.colorScheme.tertiaryContainer
              },
            contentColor =
              if (isBelowAlert) {
                MaterialTheme.colorScheme.onErrorContainer
              } else {
                MaterialTheme.colorScheme.onTertiaryContainer
              },
            modifier = Modifier.minimumInteractiveComponentSize().testTag("hero_alert_pill"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector =
                  if (isBelowAlert) {
                    Icons.Filled.NotificationsActive
                  } else {
                    Icons.Outlined.NotificationsActive
                  },
                contentDescription = null,
                tint =
                  if (isBelowAlert) {
                    MaterialTheme.colorScheme.onErrorContainer
                  } else {
                    MaterialTheme.colorScheme.tertiary
                  },
                modifier = Modifier.size(15.dp),
              )
              Text(
                text = alertBadgeText,
                style = MonoNumericStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }

    val timestampLine =
      if (latest != null) {
        val exact = ThingSpeakParser.formatExactTimestamp(latest.timestampMillis, nowMillis)
        val relative = formatRelativeAge(latest.timestampMillis, nowMillis)
        "${stringResource(R.string.updated_at_format, exact)} · $relative"
      } else {
        stringResource(R.string.empty_feed_title, monitor.fieldNumber)
      }

    Text(
      text = timestampLine,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun PlotVsTimeCard(
  monitor: MonitorConfig,
  snapshot: ChannelSnapshot?,
  selectedWindow: SampleWindow,
  onSelectWindow: (SampleWindow) -> Unit,
  modifier: Modifier = Modifier,
) {
  var showDerivative by rememberSaveable { mutableStateOf(false) }
  var smooth by rememberSaveable { mutableStateOf(false) }
  var isLogScale by rememberSaveable { mutableStateOf(false) }
  val activeYMode =
    when {
      showDerivative -> YAxisMode.LINEAR_DERIVATIVE
      isLogScale -> YAxisMode.LOG_PRESSURE
      else -> YAxisMode.LINEAR_PRESSURE
    }

  // Viewport is keyed ONLY by monitor, field and sample window — Smooth, Derivative, and Log Y preserve zoom!
  var viewport by remember(monitor.id, monitor.fieldNumber, selectedWindow) { mutableStateOf<DataViewport?>(null) }
  var savedPressureY by
    remember(monitor.id, monitor.fieldNumber, selectedWindow) {
      mutableStateOf<SavedPressureYState?>(null)
    }
  var lastDataBounds by remember(monitor.id, monitor.fieldNumber, selectedWindow) { mutableStateOf<Pair<Long, Long>?>(null) }

  val rawPoints = snapshot?.points.orEmpty()
  val displayedSegments =
    remember(rawPoints, showDerivative, smooth, activeYMode) {
      PlotSeriesProcessor.processSegments(
        points = rawPoints,
        showDerivative = showDerivative,
        smooth = smooth,
        isLogScale = activeYMode == YAxisMode.LOG_PRESSURE,
      )
    }
  val displayedPoints = remember(displayedSegments) { displayedSegments.flatten() }

  // Reconcile viewport seamlessly when initial data loads or live 15s polling appends new samples
  LaunchedEffect(displayedPoints) {
    if (displayedPoints.isEmpty()) return@LaunchedEffect
    val newMin = displayedPoints.first().timestampMillis
    val newMax = displayedPoints.last().timestampMillis
    val currentVp = viewport
    val prevBounds = lastDataBounds
    viewport =
      if (currentVp == null || !currentVp.isInitialized || prevBounds == null) {
        DataViewport.fitToData(
          points = displayedPoints,
          yMode = activeYMode,
        )
      } else {
        currentVp.reconcileWithData(
          points = displayedPoints,
          previousDataMinMillis = prevBounds.first,
          previousDataMaxMillis = prevBounds.second,
        )
      }
    lastDataBounds = newMin to newMax
  }

  val activeViewport =
    viewport
      ?: remember(displayedPoints, activeYMode) {
        DataViewport.fitToData(
          points = displayedPoints,
          yMode = activeYMode,
        )
      }

  val dataMinTime = displayedPoints.firstOrNull()?.timestampMillis ?: activeViewport.xMinMillis
  val dataMaxTime = displayedPoints.lastOrNull()?.timestampMillis ?: activeViewport.xMaxMillis
  val isDefaultView = activeViewport.isAtDefault(dataMinTime, dataMaxTime)

  val trimmedUnit = monitor.unitLabel.trim()
  val effectiveUnit =
    remember(trimmedUnit, showDerivative) {
      PlotSeriesProcessor.effectiveUnitLabel(trimmedUnit, showDerivative)
    }

  val toggleSmooth: () -> Unit = {
    val nextSmooth = !smooth
    smooth = nextSmooth
    val nextPoints =
      PlotSeriesProcessor.processSegments(
        points = rawPoints,
        showDerivative = showDerivative,
        smooth = nextSmooth,
        isLogScale = activeYMode == YAxisMode.LOG_PRESSURE,
      ).flatten()
    val cur = viewport
    if (cur != null && nextPoints.isNotEmpty() && cur.autoY) {
      val (yMin, yMax) =
        DataViewport.computeAutoYBounds(
          points = nextPoints,
          xMinMillis = cur.xMinMillis,
          xMaxMillis = cur.xMaxMillis,
          yMode = cur.yMode,
        )
      viewport = cur.copy(yMinDisplay = yMin, yMaxDisplay = yMax)
    }
  }

  val toggleDerivative: () -> Unit = {
    val nextDeriv = !showDerivative
    val cur = viewport ?: activeViewport
    if (nextDeriv) {
      val nextDerivPoints =
        PlotSeriesProcessor.processSegments(
          points = rawPoints,
          showDerivative = true,
          smooth = smooth,
          isLogScale = false,
        ).flatten()
      val (derivViewport, saved) = cur.enterDerivative(nextDerivPoints)
      savedPressureY = saved
      viewport = derivViewport
      showDerivative = true
    } else {
      val restoreLog = savedPressureY?.wasLog ?: isLogScale
      val nextPressurePoints =
        PlotSeriesProcessor.processSegments(
          points = rawPoints,
          showDerivative = false,
          smooth = smooth,
          isLogScale = restoreLog,
        ).flatten()
      val restoredViewport = cur.exitDerivative(nextPressurePoints, savedPressureY)
      savedPressureY = null
      isLogScale = restoredViewport.yMode == YAxisMode.LOG_PRESSURE
      viewport = restoredViewport
      showDerivative = false
    }
  }

  val toggleLogScale: () -> Unit = {
    if (!showDerivative) {
      val nextLog = !isLogScale
      isLogScale = nextLog
      val nextPoints =
        PlotSeriesProcessor.processSegments(
          points = rawPoints,
          showDerivative = false,
          smooth = smooth,
          isLogScale = nextLog,
        ).flatten()
      val cur = viewport ?: activeViewport
      viewport =
        if (nextLog) {
          cur.toLogSpace(nextPoints)
        } else {
          cur.toLinearSpace(nextPoints)
        }
    }
  }

  val toggleAutoY: () -> Unit = {
    val cur = viewport ?: activeViewport
    viewport = cur.withAutoY(enabled = !cur.autoY, points = displayedPoints)
  }

  val resetView: () -> Unit = {
    if (displayedPoints.isNotEmpty()) {
      viewport =
        DataViewport.fitToData(
          points = displayedPoints,
          yMode = activeYMode,
        )
    }
  }

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border =
      BorderStroke(
        width = 1.dp,
        color = LocalPlotColors.current.cardBorder,
      ),
  ) {
    Column(
      modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              stringResource(
                if (showDerivative) R.string.plot_title_derivative else R.string.plot_title,
              ),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("plot_card_title"),
          )
          Text(
            text = effectiveUnit.ifEmpty { stringResource(R.string.plot_raw_unit_hint) },
            style = MonoNumericStyle.copy(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("plot_unit_subtitle"),
          )
        }

        FilledTonalButton(
          onClick = resetView,
          enabled = !isDefaultView,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          shape = RoundedCornerShape(999.dp),
          modifier = Modifier.minimumInteractiveComponentSize().testTag("plot_reset_view_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.RestartAlt,
            contentDescription = stringResource(R.string.cd_reset_view),
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.action_reset_view),
            style = MaterialTheme.typography.labelMedium,
          )
        }
      }

      Spacer(modifier = Modifier.height(6.dp))

      // Row 1: Sample window chips
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        SampleWindow.entries.forEach { window ->
          FilterChip(
            selected = window == selectedWindow,
            onClick = { onSelectWindow(window) },
            label = {
              Text(
                text = stringResource(R.string.points_suffix, window.count),
                style = MonoNumericStyle.copy(fontSize = 12.sp),
              )
            },
            modifier = Modifier.minimumInteractiveComponentSize().testTag("window_chip_${window.count}"),
          )
        }
      }

      // Row 2: Plot analysis & scale toggles (Smooth, Derivative, Log Y, Auto-Y) — never reset zoom!
      val toggleChipColors =
        FilterChipDefaults.filterChipColors(
          selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
          selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilterChip(
          selected = smooth,
          onClick = toggleSmooth,
          colors = toggleChipColors,
          label = {
            Text(
              text = stringResource(R.string.option_smooth),
              style = MaterialTheme.typography.labelMedium,
            )
          },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("checkbox_smooth"),
        )
        FilterChip(
          selected = showDerivative,
          onClick = toggleDerivative,
          colors = toggleChipColors,
          label = {
            Text(
              text = stringResource(R.string.option_derivative),
              style = MaterialTheme.typography.labelMedium,
            )
          },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("checkbox_derivative"),
        )
        FilterChip(
          selected = activeYMode == YAxisMode.LOG_PRESSURE,
          enabled = !showDerivative,
          onClick = toggleLogScale,
          colors = toggleChipColors,
          label = {
            Text(
              text = stringResource(R.string.option_log_scale),
              style = MaterialTheme.typography.labelMedium,
            )
          },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("checkbox_log_scale"),
        )
        FilterChip(
          selected = activeViewport.autoY,
          onClick = toggleAutoY,
          colors = toggleChipColors,
          label = {
            Text(
              text = stringResource(R.string.option_auto_y),
              style = MaterialTheme.typography.labelMedium,
            )
          },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("checkbox_auto_y"),
        )
      }

      Spacer(modifier = Modifier.height(4.dp))

      PressureTimePlot(
        segments = displayedSegments,
        unitLabel = effectiveUnit,
        alertThreshold = if (monitor.hasActiveAlert && !showDerivative) monitor.alertThreshold else null,
        viewport = activeViewport,
        onViewportChange = { viewport = it },
        onResetView = resetView,
        channelId = monitor.channelId,
        fieldNumber = monitor.fieldNumber,
        modifier = Modifier.fillMaxWidth().weight(1f),
      )
    }
  }
}

@Composable
private fun NoMonitorsEmptyState(
  onAddMonitorClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Surface(
      shape = RoundedCornerShape(20.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      modifier = Modifier.size(64.dp),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          imageVector = Icons.Outlined.Sensors,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(30.dp),
        )
      }
    }
    Spacer(modifier = Modifier.height(16.dp))
    Text(
      text = stringResource(R.string.empty_monitors_title),
      style = MaterialTheme.typography.titleLarge,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text = stringResource(R.string.empty_monitors_body),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(20.dp))
    Button(
      onClick = onAddMonitorClick,
      shape = RoundedCornerShape(999.dp),
      modifier = Modifier.heightIn(min = 48.dp).testTag("empty_add_monitor_button"),
    ) {
      Icon(
        imageVector = Icons.Outlined.Add,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(text = stringResource(R.string.empty_monitors_cta))
    }
  }
}

@Composable
private fun ErrorStatusBanner(
  message: String,
  onRetry: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.errorContainer,
    contentColor = MaterialTheme.colorScheme.onErrorContainer,
    modifier = Modifier.fillMaxWidth().testTag("error_banner"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.WarningAmber,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = message,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      TextButton(
        onClick = onRetry,
        colors =
          ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
          ),
        modifier = Modifier.minimumInteractiveComponentSize().testTag("retry_button"),
      ) {
        Text(
          text = stringResource(R.string.action_retry),
          style = MaterialTheme.typography.labelLarge,
        )
      }
    }
  }
}

@Composable
private fun LoadingMonitorState(
  channelId: Long?,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    if (channelId != null) {
      Spacer(modifier = Modifier.height(16.dp))
      Text(
        text = stringResource(R.string.loading_channel_format, channelId),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun formatRelativeAge(timestampMillis: Long, nowMillis: Long): String {
  val diffSeconds = ((nowMillis - timestampMillis) / 1000L).coerceAtLeast(0L)
  return when {
    diffSeconds < 5L -> stringResource(R.string.relative_just_now)
    diffSeconds < 60L -> stringResource(R.string.relative_seconds_ago, diffSeconds.toInt())
    diffSeconds < 3600L -> stringResource(R.string.relative_minutes_ago, (diffSeconds / 60L).toInt())
    else -> stringResource(R.string.relative_hours_ago, (diffSeconds / 3600L).toInt())
  }
}
