package com.example

import com.example.data.ChannelSnapshot
import com.example.data.MonitorConfig
import com.example.data.MonitorRepository
import com.example.data.MonitorStore
import com.example.data.PressurePoint
import com.example.data.SampleWindow
import com.example.data.ThingSpeakConfig
import com.example.notifications.PressureAlertNotifier
import com.example.ui.MonitorViewModel
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

private class FakeMonitorStore : MonitorStore {
  private val items = MutableStateFlow<List<MonitorConfig>>(emptyList())
  private val triggered = mutableMapOf<Long, Boolean>()
  private var nextId = 1L
  private var seeded = false

  override fun observeMonitors(): Flow<List<MonitorConfig>> = items

  override suspend fun ensureDefaultSeeded() {
    if (!seeded) {
      seeded = true
      insertMonitor(MonitorConfig.defaultMonitor())
    }
  }

  override suspend fun insertMonitor(config: MonitorConfig): Long {
    val id = nextId++
    val assigned = config.copy(id = id)
    items.value = items.value + assigned
    return id
  }

  override suspend fun updateMonitor(config: MonitorConfig) {
    items.value = items.value.map { if (it.id == config.id) config else it }
  }

  override suspend fun deleteMonitor(id: Long) {
    items.value = items.value.filterNot { it.id == id }
    triggered.remove(id)
  }

  override suspend fun isAlertTriggered(monitorId: Long): Boolean = triggered[monitorId] == true

  override suspend fun setAlertTriggered(monitorId: Long, triggered: Boolean) {
    this.triggered[monitorId] = triggered
  }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MonitorViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `seeds default channel 3540733, supports adding private monitor, switching, editing, and deleting`() =
    runTest {
      val fetchedMonitors = mutableListOf<Pair<Long, String>>()
      val fakeRepo =
        object : MonitorRepository {
          override suspend fun fetchChannelSnapshot(
            monitor: MonitorConfig,
            results: Int,
          ): Result<ChannelSnapshot> {
            fetchedMonitors.add(monitor.channelId to monitor.readApiKey)
            val pt =
              PressurePoint(
                entryId = 10L,
                timestampMillis = 1_700_000_000_000L,
                rawValue = 3.2e-8,
                scaledValue = 3.2e-8 * monitor.multiplier,
              )
            return Result.success(
              ChannelSnapshot(
                monitorId = monitor.id,
                channelId = monitor.channelId,
                channelName = "Channel ${monitor.channelId}",
                fieldNumber = monitor.fieldNumber,
                fieldLabel = "Field ${monitor.fieldNumber}",
                multiplier = monitor.multiplier,
                unitLabel = monitor.unitLabel,
                latestPoint = pt,
                points = listOf(pt),
                fetchedAtMillis = 1_700_000_000_000L,
              ),
            )
          }
        }

      val store = FakeMonitorStore()
      val viewModel = MonitorViewModel(repository = fakeRepo, monitorStore = store, startPolling = false)
      advanceUntilIdle()

      // Default channel 3540733 is pre-loaded and active
      val initialState = viewModel.uiState.value
      assertFalse(initialState.isLoading)
      assertEquals(1, initialState.monitors.size)
      assertEquals(ThingSpeakConfig.DEFAULT_CHANNEL_ID, initialState.activeMonitor?.channelId)
      assertEquals(1.0, initialState.activeMonitor?.multiplier ?: 0.0, 1e-9)
      assertEquals("torr", initialState.activeMonitor?.unitLabel)

      // Add a second private monitor with Read API key, field 4, multiplier 1000, unit mPa
      viewModel.addMonitor(
        name = "Load Lock",
        channelId = 777888L,
        readApiKey = "READ_KEY_XYZ",
        fieldNumber = 4,
        multiplier = 1000.0,
        unitLabel = "mPa",
      )
      advanceUntilIdle()

      val afterAdd = viewModel.uiState.value
      assertEquals(2, afterAdd.monitors.size)
      assertEquals(777888L, afterAdd.activeMonitor?.channelId)
      assertEquals("READ_KEY_XYZ", afterAdd.activeMonitor?.readApiKey)
      assertEquals(4, afterAdd.activeMonitor?.fieldNumber)
      assertEquals(777888L to "READ_KEY_XYZ", fetchedMonitors.last())

      // Switch back to channel 3540733
      val defaultId = afterAdd.monitors.first().id
      viewModel.selectMonitor(defaultId)
      advanceUntilIdle()
      assertEquals(ThingSpeakConfig.DEFAULT_CHANNEL_ID, viewModel.uiState.value.activeMonitor?.channelId)

      // Edit active monitor
      val edited = viewModel.uiState.value.activeMonitor!!.copy(name = "Main UHV", fieldNumber = 2)
      viewModel.updateMonitor(edited)
      advanceUntilIdle()
      assertEquals("Main UHV", viewModel.uiState.value.activeMonitor?.name)
      assertEquals(2, viewModel.uiState.value.activeMonitor?.fieldNumber)

      // Duplicate second monitor (Load Lock) -> creates copy preserving channelId, readApiKey, field, multiplier, unit
      val loadLock = viewModel.uiState.value.monitors.first { it.channelId == 777888L }
      viewModel.duplicateMonitor(loadLock)
      advanceUntilIdle()
      assertEquals(3, viewModel.uiState.value.monitors.size)
      assertEquals("Load Lock (Copy)", viewModel.uiState.value.activeMonitor?.name)
      assertEquals("READ_KEY_XYZ", viewModel.uiState.value.activeMonitor?.readApiKey)
      assertEquals(4, viewModel.uiState.value.activeMonitor?.fieldNumber)

      // Delete the duplicate so remaining assertions match original sequence
      viewModel.deleteMonitor(viewModel.uiState.value.activeMonitor!!.id)
      advanceUntilIdle()

      // Delete default monitor -> falls back to remaining monitor (777888)
      viewModel.deleteMonitor(defaultId)
      advanceUntilIdle()
      assertEquals(1, viewModel.uiState.value.monitors.size)
      assertEquals(777888L, viewModel.uiState.value.activeMonitor?.channelId)

      // Delete last monitor -> clean empty state
      val lastId = viewModel.uiState.value.activeMonitor!!.id
      viewModel.deleteMonitor(lastId)
      advanceUntilIdle()
      assertEquals(0, viewModel.uiState.value.monitors.size)
      assertNull(viewModel.uiState.value.activeMonitor)
      assertNull(viewModel.uiState.value.snapshot)
    }

  @Test
  fun `refresh failure preserves prior snapshot and window change refetches`() = runTest {
    var shouldFail = false
    val requestedCounts = mutableListOf<Int>()
    val fakeRepo =
      object : MonitorRepository {
        override suspend fun fetchChannelSnapshot(
          monitor: MonitorConfig,
          results: Int,
        ): Result<ChannelSnapshot> {
          requestedCounts.add(results)
          if (shouldFail) return Result.failure(IOException("Timeout"))
          val pt =
            PressurePoint(
              entryId = 1L,
              timestampMillis = 1_700_000_000_000L,
              rawValue = 1.5e-8,
              scaledValue = 1.5,
            )
          return Result.success(
            ChannelSnapshot(
              monitorId = monitor.id,
              channelId = monitor.channelId,
              channelName = "Channel ${monitor.channelId}",
              fieldNumber = monitor.fieldNumber,
              fieldLabel = "Field 1",
              multiplier = monitor.multiplier,
              unitLabel = monitor.unitLabel,
              latestPoint = pt,
              points = listOf(pt),
              fetchedAtMillis = 1_700_000_000_000L,
            ),
          )
        }
      }

    val viewModel =
      MonitorViewModel(repository = fakeRepo, monitorStore = FakeMonitorStore(), startPolling = false)
    advanceUntilIdle()
    assertNotNull(viewModel.uiState.value.snapshot)

    viewModel.selectWindow(SampleWindow.LAST_120)
    advanceUntilIdle()
    assertEquals(listOf(60, 120), requestedCounts)

    shouldFail = true
    viewModel.refreshNow()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertNotNull(state.snapshot)
    assertEquals("Timeout", state.errorMessage)
  }

  @Test
  fun `low pressure threshold triggers notification once per crossing and syncs background worker`() =
    runTest {
      var nextScaledReading = 3.0
      val notifications = mutableListOf<Pair<Double, Double>>()
      val backgroundSyncHistory = mutableListOf<Boolean>()

      val fakeRepo =
        object : MonitorRepository {
          override suspend fun fetchChannelSnapshot(
            monitor: MonitorConfig,
            results: Int,
          ): Result<ChannelSnapshot> {
            val pt =
              PressurePoint(
                entryId = 1L,
                timestampMillis = 1_700_000_000_000L,
                rawValue = nextScaledReading / monitor.multiplier,
                scaledValue = nextScaledReading,
              )
            return Result.success(
              ChannelSnapshot(
                monitorId = monitor.id,
                channelId = monitor.channelId,
                channelName = "Channel ${monitor.channelId}",
                fieldNumber = monitor.fieldNumber,
                fieldLabel = "Field 1",
                multiplier = monitor.multiplier,
                unitLabel = monitor.unitLabel,
                latestPoint = pt,
                points = listOf(pt),
                fetchedAtMillis = 1_700_000_000_000L,
              ),
            )
          }
        }

      val fakeNotifier =
        object : PressureAlertNotifier {
          override fun notifyLowPressure(
            monitor: MonitorConfig,
            currentValue: Double,
            threshold: Double,
          ) {
            notifications.add(currentValue to threshold)
          }

          override fun syncBackgroundWorker(hasAnyActiveAlerts: Boolean) {
            backgroundSyncHistory.add(hasAnyActiveAlerts)
          }
        }

      val viewModel =
        MonitorViewModel(
          repository = fakeRepo,
          monitorStore = FakeMonitorStore(),
          alertNotifier = fakeNotifier,
          startPolling = false,
        )
      advanceUntilIdle()

      val monitorId = viewModel.uiState.value.activeMonitor!!.id
      assertFalse(backgroundSyncHistory.last())

      // Enable threshold alert at 2.0 while reading is 3.0 -> no alert yet, background sync enabled
      viewModel.updateMonitorAlert(monitorId = monitorId, enabled = true, threshold = 2.0)
      advanceUntilIdle()
      assertEquals(0, notifications.size)
      assertEquals(true, backgroundSyncHistory.last())

      // Drop below threshold -> fires once
      nextScaledReading = 1.6
      viewModel.refreshNow()
      advanceUntilIdle()
      assertEquals(listOf(1.6 to 2.0), notifications)

      // Remain below threshold on next poll -> no duplicate alert
      nextScaledReading = 1.4
      viewModel.refreshNow()
      advanceUntilIdle()
      assertEquals(1, notifications.size)

      // Rise above threshold -> re-arms
      nextScaledReading = 2.5
      viewModel.refreshNow()
      advanceUntilIdle()
      assertEquals(1, notifications.size)

      // Drop below threshold again -> fires second alert
      nextScaledReading = 1.9
      viewModel.refreshNow()
      advanceUntilIdle()
      assertEquals(2, notifications.size)
      assertEquals(1.9 to 2.0, notifications.last())
    }
}
