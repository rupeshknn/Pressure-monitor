package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ChannelSnapshot
import com.example.data.LiveFirstRepository
import com.example.data.LiveGauge
import com.example.data.LiveStatus
import com.example.data.MonitorConfig
import com.example.data.MonitorDatabase
import com.example.data.MonitorRepository
import com.example.data.MonitorStore
import com.example.data.RoomMonitorStore
import com.example.data.SampleWindow
import com.example.data.ThingSpeakConfig
import com.example.notifications.AndroidPressureAlertNotifier
import com.example.notifications.NoOpPressureAlertNotifier
import com.example.notifications.PressureAlertNotifier
import com.example.notifications.ThresholdAlertEvaluator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class MonitorUiState(
  val monitors: List<MonitorConfig> = emptyList(),
  val activeMonitorId: Long? = null,
  val isStoreReady: Boolean = false,
  val isLoading: Boolean = true,
  val isRefreshing: Boolean = false,
  val snapshot: ChannelSnapshot? = null,
  /** The field swiped to on the number card; null = the monitor's own. Never saved. */
  val viewedField: Int? = null,
  val selectedWindow: SampleWindow = SampleWindow.LAST_60,
  val isAutoRefreshEnabled: Boolean = true,
  val errorMessage: String? = null,
) {
  val activeMonitor: MonitorConfig?
    get() = monitors.firstOrNull { it.id == activeMonitorId }

  /** The active monitor as shown: another field after a swipe, without the own field's alert. */
  val shownMonitor: MonitorConfig?
    get() {
      val monitor = activeMonitor ?: return null
      val field = viewedField?.takeIf { it in snapshot?.fieldNumbers.orEmpty() }
      return if (field == null || field == monitor.fieldNumber) {
        monitor
      } else {
        monitor.copy(fieldNumber = field, alertEnabled = false)
      }
    }

  val isLive: Boolean
    get() = snapshot?.liveStatus == LiveStatus.LIVE
}

class MonitorViewModel(
  private val repository: MonitorRepository,
  private val monitorStore: MonitorStore,
  private val alertNotifier: PressureAlertNotifier = NoOpPressureAlertNotifier,
  private val pollIntervalMs: Long = ThingSpeakConfig.POLL_INTERVAL_MS,
  startPolling: Boolean = true,
) : ViewModel() {

  private val _uiState = MutableStateFlow(MonitorUiState())
  val uiState: StateFlow<MonitorUiState> = _uiState.asStateFlow()

  private var pollingJob: Job? = null
  private var activeFetchJob: Job? = null
  private var pendingSelectMonitorId: Long? = null
  private var lastFetchedSignature: FetchSignature? = null
  private var lastLiveAlertCheck: Pair<Long, Long>? = null // monitor id, time in ms

  private data class FetchSignature(
    val id: Long,
    val channelId: Long,
    val readApiKey: String,
    val fieldNumber: Int,
    val multiplier: Double,
    val unitLabel: String,
    val livePassword: String,
  )

  init {
    viewModelScope.launch {
      monitorStore.ensureDefaultSeeded()
      monitorStore.observeMonitors().collect { monitors ->
        handleMonitorsUpdated(monitors)
      }
    }
    if (startPolling) {
      startAutoPolling()
    }
  }

  private fun handleMonitorsUpdated(monitors: List<MonitorConfig>) {
    alertNotifier.syncBackgroundWorker(monitors.any { it.hasActiveAlert })

    val currentState = _uiState.value
    val requestedId = pendingSelectMonitorId
    val resolvedId =
      when {
        requestedId != null && monitors.any { it.id == requestedId } -> {
          pendingSelectMonitorId = null
          requestedId
        }
        currentState.activeMonitorId != null &&
          monitors.any { it.id == currentState.activeMonitorId } -> currentState.activeMonitorId
        else -> monitors.firstOrNull()?.id
      }

    val activeMonitor = monitors.firstOrNull { it.id == resolvedId }
    val newSignature = activeMonitor?.toSignature()
    val monitorChanged = newSignature != lastFetchedSignature

    if (activeMonitor == null) {
      activeFetchJob?.cancel()
      activeFetchJob = null
      lastFetchedSignature = null
      _uiState.update { state ->
        state.copy(
          monitors = monitors,
          activeMonitorId = null,
          isStoreReady = true,
          isLoading = false,
          isRefreshing = false,
          snapshot = null,
          errorMessage = null,
        )
      }
      return
    }

    val switchedChannelOrField =
      lastFetchedSignature == null ||
        lastFetchedSignature?.id != activeMonitor.id ||
        lastFetchedSignature?.channelId != activeMonitor.channelId ||
        lastFetchedSignature?.fieldNumber != activeMonitor.fieldNumber

    _uiState.update { state ->
      state.copy(
        monitors = monitors,
        activeMonitorId = activeMonitor.id,
        isStoreReady = true,
        isLoading = if (switchedChannelOrField) true else state.isLoading,
        snapshot = if (switchedChannelOrField) null else state.snapshot,
        viewedField = if (switchedChannelOrField) null else state.viewedField,
        errorMessage = if (monitorChanged) null else state.errorMessage,
      )
    }

    if (monitorChanged) {
      lastFetchedSignature = newSignature
      activeFetchJob?.cancel()
      activeFetchJob = null
      fetchForMonitor(activeMonitor)
    }
  }

  fun selectMonitor(monitorId: Long) {
    val currentState = _uiState.value
    if (currentState.activeMonitorId == monitorId) return
    val target = currentState.monitors.firstOrNull { it.id == monitorId } ?: return
    lastFetchedSignature = target.toSignature()
    activeFetchJob?.cancel()
    activeFetchJob = null
    _uiState.update { state ->
      state.copy(
        activeMonitorId = target.id,
        isLoading = true,
        isRefreshing = false,
        snapshot = null,
        viewedField = null,
        errorMessage = null,
      )
    }
    fetchForMonitor(target)
  }

  /** Shows another field of the active monitor's channel. Alerts stay with the monitor's own field. */
  fun viewField(fieldNumber: Int) {
    _uiState.update { it.copy(viewedField = fieldNumber) }
  }

  fun addMonitor(
    name: String,
    channelId: Long,
    readApiKey: String,
    fieldNumber: Int,
    multiplier: Double,
    unitLabel: String,
    alertEnabled: Boolean = false,
    alertThreshold: Double? = null,
    livePassword: String = "",
  ) {
    viewModelScope.launch {
      val sanitizedThreshold = alertThreshold?.takeIf { it.isFinite() }
      val config =
        MonitorConfig(
          name = name.trim(),
          channelId = channelId,
          readApiKey = readApiKey.trim(),
          fieldNumber = fieldNumber.coerceIn(
            ThingSpeakConfig.MIN_FIELD_NUMBER,
            ThingSpeakConfig.MAX_FIELD_NUMBER,
          ),
          multiplier = multiplier,
          unitLabel = unitLabel.trim(),
          createdAtMillis = System.currentTimeMillis(),
          alertEnabled = alertEnabled && sanitizedThreshold != null,
          alertThreshold = sanitizedThreshold,
          // One password per channel: a new monitor picks up the one already saved.
          livePassword =
            livePassword.ifBlank {
              _uiState.value.monitors.firstOrNull { it.channelId == channelId }?.livePassword.orEmpty()
            },
        )
      val insertedId = monitorStore.insertMonitor(config)
      pendingSelectMonitorId = insertedId
      val currentMonitors = _uiState.value.monitors
      if (currentMonitors.any { it.id == insertedId }) {
        selectMonitor(insertedId)
      }
    }
  }

  fun updateMonitor(config: MonitorConfig) {
    viewModelScope.launch {
      val previous = _uiState.value.monitors.firstOrNull { it.id == config.id }
      val alertSettingsChanged =
        previous == null ||
          previous.alertEnabled != config.alertEnabled ||
          previous.alertThreshold != config.alertThreshold ||
          previous.multiplier != config.multiplier ||
          previous.fieldNumber != config.fieldNumber ||
          previous.channelId != config.channelId
      if (alertSettingsChanged) {
        monitorStore.setAlertTriggered(config.id, false)
      }
      monitorStore.updateMonitor(config)
      if (previous != null && previous.livePassword != config.livePassword) {
        _uiState.value.monitors
          .filter { it.id != config.id && it.channelId == config.channelId }
          .forEach { monitorStore.updateMonitor(it.copy(livePassword = config.livePassword)) }
      }
      val currentSnapshot = _uiState.value.snapshot
      if (alertSettingsChanged && currentSnapshot != null && currentSnapshot.monitorId == config.id) {
        evaluateAndNotifyAlert(config, currentSnapshot)
      }
    }
  }

  fun updateMonitorAlert(
    monitorId: Long,
    enabled: Boolean,
    threshold: Double?,
  ) {
    val existing = _uiState.value.monitors.firstOrNull { it.id == monitorId } ?: return
    val sanitizedThreshold = threshold?.takeIf { it.isFinite() }
    val updated =
      existing.copy(
        alertEnabled = enabled && sanitizedThreshold != null,
        alertThreshold = sanitizedThreshold,
      )
    updateMonitor(updated)
  }

  fun duplicateMonitor(monitor: MonitorConfig) {
    viewModelScope.launch {
      val copy =
        monitor.copy(
          id = 0L,
          name = "${monitor.displayTitle()} (Copy)",
          createdAtMillis = System.currentTimeMillis(),
        )
      val insertedId = monitorStore.insertMonitor(copy)
      pendingSelectMonitorId = insertedId
      val currentMonitors = _uiState.value.monitors
      if (currentMonitors.any { it.id == insertedId }) {
        selectMonitor(insertedId)
      }
    }
  }

  fun deleteMonitor(monitorId: Long) {
    viewModelScope.launch {
      monitorStore.deleteMonitor(monitorId)
    }
  }

  fun refreshNow() {
    val activeMonitor = _uiState.value.activeMonitor ?: return
    if (activeFetchJob?.isActive == true) return
    fetchForMonitor(activeMonitor)
  }

  private fun fetchForMonitor(monitor: MonitorConfig) {
    val window = _uiState.value.selectedWindow
    activeFetchJob =
      viewModelScope.launch {
        _uiState.update { state ->
          if (state.activeMonitorId != monitor.id) return@update state
          state.copy(
            isLoading = state.snapshot == null,
            isRefreshing = !state.isLive, // once a second would only make the button flicker
          )
        }
        val result = repository.fetchChannelSnapshot(monitor = monitor, results = window.count)
        result.fold(
          onSuccess = { snapshot ->
            _uiState.update { state ->
              if (state.activeMonitorId != monitor.id) return@update state
              state.copy(
                isLoading = false,
                isRefreshing = false,
                snapshot = snapshot,
                errorMessage = null,
              )
            }
            val latestMonitorConfig =
              _uiState.value.monitors.firstOrNull { it.id == monitor.id } ?: monitor
            if (isAlertCheckDue(snapshot)) evaluateAndNotifyAlert(latestMonitorConfig, snapshot)
          },
          onFailure = { throwable ->
            _uiState.update { state ->
              if (state.activeMonitorId != monitor.id) return@update state
              state.copy(
                isLoading = false,
                isRefreshing = false,
                errorMessage = throwable.message?.takeIf { it.isNotBlank() } ?: NETWORK_ERROR_KEY,
              )
            }
          },
        )
      }
  }

  /** Live readings keep the usual alert pace, so noise around the threshold cannot alert every second. */
  private fun isAlertCheckDue(snapshot: ChannelSnapshot): Boolean {
    if (snapshot.liveStatus != LiveStatus.LIVE) return true
    val last = lastLiveAlertCheck
    if (last != null &&
      last.first == snapshot.monitorId &&
      snapshot.fetchedAtMillis - last.second in 0 until pollIntervalMs
    ) {
      return false
    }
    lastLiveAlertCheck = snapshot.monitorId to snapshot.fetchedAtMillis
    return true
  }

  private suspend fun evaluateAndNotifyAlert(
    monitor: MonitorConfig,
    snapshot: ChannelSnapshot,
  ) {
    val latestPoint = snapshot.latestPoint ?: return
    val wasBelow = monitorStore.isAlertTriggered(monitor.id)
    val evaluation =
      ThresholdAlertEvaluator.evaluate(
        monitor = monitor,
        latestValue = latestPoint.scaledValue,
        wasBelowThreshold = wasBelow,
      )
    if (evaluation.nextBelowThreshold != wasBelow) {
      monitorStore.setAlertTriggered(monitor.id, evaluation.nextBelowThreshold)
    }
    if (evaluation.shouldNotify) {
      val threshold = monitor.alertThreshold ?: return
      alertNotifier.notifyLowPressure(
        monitor = monitor,
        currentValue = latestPoint.scaledValue,
        threshold = threshold,
      )
    }
  }

  fun selectWindow(window: SampleWindow) {
    if (_uiState.value.selectedWindow == window) return
    activeFetchJob?.cancel()
    activeFetchJob = null
    _uiState.update { it.copy(selectedWindow = window) }
    refreshNow()
  }

  fun toggleAutoRefresh() {
    val nextEnabled = !_uiState.value.isAutoRefreshEnabled
    _uiState.update { it.copy(isAutoRefreshEnabled = nextEnabled) }
    if (nextEnabled) {
      refreshNow()
      startAutoPolling()
    } else {
      pollingJob?.cancel()
      pollingJob = null
    }
  }

  private fun startAutoPolling() {
    pollingJob?.cancel()
    pollingJob =
      viewModelScope.launch {
        while (isActive) {
          // Every second while live data is on screen, otherwise at the normal interval.
          withTimeoutOrNull(pollIntervalMs) {
            _uiState.first { it.isLive }
            delay(LiveGauge.POLL_INTERVAL_MS)
            _uiState.subscriptionCount.first { it > 0 }
          }
          if (_uiState.value.isAutoRefreshEnabled && _uiState.value.activeMonitor != null) {
            refreshNow()
          }
        }
      }
  }

  private fun MonitorConfig.toSignature() =
    FetchSignature(
      id = id,
      channelId = channelId,
      readApiKey = readApiKey,
      fieldNumber = fieldNumber,
      multiplier = multiplier,
      unitLabel = unitLabel,
      livePassword = livePassword,
    )

  companion object {
    const val NETWORK_ERROR_KEY = "NETWORK_ERROR"

    fun createFactory(context: Context): ViewModelProvider.Factory {
      val appContext = context.applicationContext
      return object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
          val database = MonitorDatabase.getInstance(appContext)
          val store = RoomMonitorStore(database.monitorDao())
          return MonitorViewModel(
            repository = LiveFirstRepository(),
            monitorStore = store,
            alertNotifier = AndroidPressureAlertNotifier(appContext),
          ) as T
        }
      }
    }
  }
}
