package com.example

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChannelSnapshot
import com.example.data.FieldSeries
import com.example.data.MonitorConfig
import com.example.data.MonitorDatabase
import com.example.data.PressurePoint
import com.example.data.RoomMonitorStore
import com.example.data.SampleWindow
import com.example.data.ThingSpeakConfig
import com.example.ui.MonitorFormSubmission
import com.example.ui.MonitorUiState
import com.example.ui.TorrMonitorAppShell
import com.example.ui.TorrMonitorScreen
import com.example.ui.theme.TorrMonitorTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ExampleRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Torr Monitor", appName)
  }

  @Test
  fun `room store seeds default channel 3540733 once and respects deletion`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, MonitorDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    try {
      val store = RoomMonitorStore(db.monitorDao())
      store.ensureDefaultSeeded()
      val seeded = store.observeMonitors().first()
      assertEquals(1, seeded.size)
      assertEquals(ThingSpeakConfig.DEFAULT_CHANNEL_ID, seeded.first().channelId)
      assertEquals("torr", seeded.first().unitLabel)

      // Deleting the default monitor and calling ensureDefaultSeeded again should NOT re-add it
      store.deleteMonitor(seeded.first().id)
      store.ensureDefaultSeeded()
      val afterDelete = store.observeMonitors().first()
      assertEquals(0, afterDelete.size)
    } finally {
      db.close()
    }
  }

  @Test
  fun `monitor screen renders 1-digit scientific hero, dynamic power of 10, log Y, and preserves zoom`() {
    val defaultMonitor = MonitorConfig.defaultMonitor().copy(id = 1L)
    val points =
      listOf(
        PressurePoint(1L, 1_700_000_000_000L, 2.1e-8, 2.1e-8),
        PressurePoint(2L, 1_700_000_060_000L, 2.45e-8, 2.45e-8),
      )
    val snapshot =
      ChannelSnapshot(
        monitorId = 1L,
        channelId = ThingSpeakConfig.DEFAULT_CHANNEL_ID,
        channelName = "Channel 3540733",
        fieldNumber = 1,
        fieldLabel = "Field 1",
        multiplier = 1.0,
        unitLabel = "torr",
        latestPoint = points.last(),
        points = points,
        fetchedAtMillis = 1_700_000_060_000L,
      )

    var selectedWindow: SampleWindow? = null

    composeTestRule.setContent {
      TorrMonitorTheme(dynamicColor = false) {
        TorrMonitorScreen(
          uiState =
            MonitorUiState(
              monitors = listOf(defaultMonitor),
              activeMonitorId = 1L,
              isStoreReady = true,
              isLoading = false,
              isRefreshing = false,
              snapshot = snapshot,
              selectedWindow = SampleWindow.LAST_60,
              isAutoRefreshEnabled = true,
            ),
          onRefresh = {},
          onToggleAutoRefresh = {},
          onSelectWindow = { selectedWindow = it },
        )
      }
    }

    // 2.45e-8 torr renders as 1-digit hero "2.45" + AnnotatedString "×10-8 torr" badge
    composeTestRule.onNodeWithTag("hero_value_text").assertIsDisplayed().assertTextEquals("2.45")
    composeTestRule.onNodeWithTag("hero_unit_text").assertIsDisplayed().assertTextEquals("×10-8 torr")
    composeTestRule.onNodeWithText("LIVE · 15s").assertDoesNotExist()
    composeTestRule.onNodeWithTag("pressure_plot_canvas").assertIsDisplayed()
    composeTestRule.onNodeWithTag("plot_y_scale_header").assertIsDisplayed()

    // Reset starts disabled at default view; toggling Auto-Y off enables Reset, and toggling Smooth preserves state!
    composeTestRule.onNodeWithTag("plot_reset_view_button").assertIsDisplayed().assertIsNotEnabled()
    composeTestRule.onNodeWithTag("checkbox_auto_y").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("plot_reset_view_button").assertIsEnabled()

    // Smooth does NOT reset zoom/manual-Y state
    composeTestRule.onNodeWithTag("checkbox_smooth").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("plot_reset_view_button").assertIsEnabled()

    // Log Y toggle preserves state AND hides top-left scale header (since log ticks carry their own 10^k)
    composeTestRule.onNodeWithTag("checkbox_log_scale").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("plot_reset_view_button").assertIsEnabled()
    composeTestRule.onNodeWithTag("plot_y_scale_header").assertDoesNotExist()

    // Reset restores default view
    composeTestRule.onNodeWithTag("plot_reset_view_button").performClick()
    composeTestRule.onNodeWithTag("plot_reset_view_button").assertIsNotEnabled()

    // Derivative updates title and unit subtitle and suspends Log Y
    composeTestRule.onNodeWithTag("checkbox_derivative").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("plot_card_title").assertTextEquals("d/dt vs. Time")
    composeTestRule.onNodeWithTag("plot_unit_subtitle").assertTextEquals("torr/s")
    composeTestRule.onNodeWithTag("checkbox_log_scale").assertIsNotEnabled()

    composeTestRule.onNodeWithTag("window_chip_120").performClick()
    assertEquals(SampleWindow.LAST_120, selectedWindow)
  }

  @Test
  fun `swiping the number card slides through the fields without moving the layout`() {
    // PG1 is the monitor's own field and has an alert, which makes its page the fullest one.
    val monitor =
      MonitorConfig.defaultMonitor()
        .copy(id = 1L, fieldNumber = 2, alertEnabled = true, alertThreshold = 1e-4)
    fun series(field: Int, label: String, value: Double) =
      FieldSeries(field, label, listOf(PressurePoint(1L, 1_700_000_000_000L, value, value)))
    val fields =
      listOf(series(1, "IG Pressure", 3.8e-8), series(2, "PG1", 9.4e-4), series(3, "PG2", 6.7e-4))
    val snapshot =
      ChannelSnapshot(
        monitorId = 1L,
        channelId = monitor.channelId,
        channelName = "GaugeLogger",
        fieldNumber = 2,
        fieldLabel = "PG1",
        multiplier = 1.0,
        unitLabel = "torr",
        latestPoint = fields[1].points.last(),
        points = fields[1].points,
        fetchedAtMillis = 1_700_000_000_000L,
        fields = fields,
      )
    var state by
      mutableStateOf(
        MonitorUiState(
          monitors = listOf(monitor),
          activeMonitorId = 1L,
          isStoreReady = true,
          isLoading = false,
          snapshot = snapshot,
        ),
      )
    composeTestRule.setContent {
      TorrMonitorTheme(dynamicColor = false) {
        TorrMonitorScreen(
          uiState = state,
          onRefresh = {},
          onToggleAutoRefresh = {},
          onSelectWindow = {},
          onViewField = { state = state.copy(viewedField = it) },
        )
      }
    }
    fun pagerHeight() =
      composeTestRule.onNodeWithTag("hero_field_pager").fetchSemanticsNode().size.height

    composeTestRule.onNodeWithTag("hero_value_text").assertTextEquals("9.40")
    composeTestRule.onNodeWithTag("hero_alert_pill").assertIsDisplayed()
    val height = pagerHeight()

    composeTestRule.onNodeWithTag("hero_field_pager").performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    assertEquals(3, state.shownMonitor?.fieldNumber)
    composeTestRule.onNodeWithTag("hero_value_text").assertTextEquals("6.70")
    assertEquals(height, pagerHeight())

    repeat(2) {
      composeTestRule.onNodeWithTag("hero_field_pager").performTouchInput { swipeRight() }
      composeTestRule.waitForIdle()
    }
    assertEquals(1, state.shownMonitor?.fieldNumber)
    composeTestRule.onNodeWithTag("hero_value_text").assertTextEquals("3.80")
    composeTestRule.onNodeWithText("IG Pressure · Field 1").assertIsDisplayed()
    assertEquals(height, pagerHeight())
  }

  @Test
  fun `side panel supports adding new monitor with read key and long-press edit or delete`() {
    val mon1 = MonitorConfig.defaultMonitor().copy(id = 1L, name = "Main Chamber")
    val mon2 =
      MonitorConfig(
        id = 2L,
        name = "Roughing Pump",
        channelId = 445566L,
        readApiKey = "PRIVATEKEY99",
        fieldNumber = 2,
        multiplier = 1.0,
        unitLabel = "mbar",
      )

    var addedForm: MonitorFormSubmission? = null
    var duplicatedMonitor: MonitorConfig? = null
    var deletedId: Long? = null
    var selectedId: Long? = null

    composeTestRule.setContent {
      TorrMonitorTheme(dynamicColor = false) {
        TorrMonitorAppShell(
          uiState =
            MonitorUiState(
              monitors = listOf(mon1, mon2),
              activeMonitorId = 1L,
              isStoreReady = true,
              isLoading = false,
              snapshot =
                ChannelSnapshot(
                  monitorId = 1L,
                  channelId = mon1.channelId,
                  channelName = "Main Chamber",
                  fieldNumber = 1,
                  fieldLabel = "Field 1",
                  multiplier = 1e8,
                  unitLabel = "1e-8 torr",
                  latestPoint = PressurePoint(1L, 1_700_000_000_000L, 1.2e-8, 1.20),
                  points = listOf(PressurePoint(1L, 1_700_000_000_000L, 1.2e-8, 1.20)),
                  fetchedAtMillis = 1_700_000_000_000L,
                ),
            ),
          onSelectMonitor = { selectedId = it },
          onAddMonitor = { addedForm = it },
          onUpdateMonitor = {},
          onDuplicateMonitor = { duplicatedMonitor = it },
          onDeleteMonitor = { deletedId = it },
          onRefresh = {},
          onToggleAutoRefresh = {},
          onSelectWindow = {},
        )
      }
    }

    // Open side panel via top-left menu button
    composeTestRule.onNodeWithTag("open_drawer_button").performClick()
    composeTestRule.onNodeWithTag("drawer_add_monitor_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("drawer_monitor_item_1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("drawer_monitor_item_2").assertIsDisplayed()

    // Tap inline copy Read API key button on private monitor 2 -> copies key to clipboard
    composeTestRule.onNodeWithTag("drawer_copy_api_key_2").assertIsDisplayed().performClick()
    val context = ApplicationProvider.getApplicationContext<Context>()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    assertEquals("PRIVATEKEY99", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

    // Long-press second monitor -> Copy Read API key, Edit, Duplicate, and Delete menu appears
    composeTestRule.onNodeWithTag("drawer_monitor_item_2").performTouchInput { longClick() }
    composeTestRule.onNodeWithTag("monitor_menu_copy_key_2").assertIsDisplayed()
    composeTestRule.onNodeWithTag("monitor_menu_edit_2").assertIsDisplayed()
    composeTestRule.onNodeWithTag("monitor_menu_duplicate_2").assertIsDisplayed()
    composeTestRule.onNodeWithTag("monitor_menu_delete_2").assertIsDisplayed()

    // Tap Duplicate -> triggers duplicate callback for monitor 2
    composeTestRule.onNodeWithTag("monitor_menu_duplicate_2").performClick()
    assertEquals(mon2, duplicatedMonitor)

    // Long-press again and tap Delete -> confirm dialog -> deletes monitor 2
    composeTestRule.onNodeWithTag("drawer_monitor_item_2").performTouchInput { longClick() }
    composeTestRule.onNodeWithTag("monitor_menu_delete_2").performClick()
    composeTestRule.onNodeWithTag("confirm_delete_monitor_button").performClick()
    assertEquals(2L, deletedId)

    // Tap monitor 2 in drawer -> selects it
    composeTestRule.onNodeWithTag("drawer_monitor_item_2").performClick()
    assertEquals(2L, selectedId)

    // Re-open drawer and tap New monitor -> opens MonitorEditorDialog
    composeTestRule.onNodeWithTag("open_drawer_button").performClick()
    composeTestRule.onNodeWithTag("drawer_add_monitor_button").performClick()
    composeTestRule.onNodeWithTag("monitor_editor_dialog").assertIsDisplayed()
  }

  @Test
  fun `monitor editor dialog validates, copies read key, and submits form`() {
    var submitted: MonitorFormSubmission? = null

    composeTestRule.setContent {
      TorrMonitorTheme(dynamicColor = false) {
        com.example.ui.MonitorEditorDialog(
          initialMonitor = null,
          onDismiss = {},
          onSave = { submitted = it },
        )
      }
    }

    composeTestRule.onNodeWithTag("input_monitor_name").performTextInput("Ion Gauge 2")
    composeTestRule.onNodeWithTag("input_channel_id").performTextInput("888999")
    composeTestRule.onNodeWithTag("input_read_api_key").performTextInput("MY_SECRET_READ_KEY")
    composeTestRule.onNodeWithTag("dialog_copy_api_key_button").assertIsDisplayed().performClick()

    val context = ApplicationProvider.getApplicationContext<Context>()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    assertEquals("MY_SECRET_READ_KEY", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

    composeTestRule.onNodeWithTag("input_live_password").performTextInput("offline test password")
    composeTestRule.onNodeWithTag("input_field_3").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("input_unit_label").performScrollTo().performTextInput("torr")
    composeTestRule.onNodeWithTag("dialog_save_monitor_button").performScrollTo().performClick()

    assertNotNull(submitted)
    assertEquals("Ion Gauge 2", submitted!!.name)
    assertEquals(888999L, submitted!!.channelId)
    assertEquals("MY_SECRET_READ_KEY", submitted!!.readApiKey)
    assertEquals("offline test password", submitted!!.livePassword)
    assertEquals(3, submitted!!.fieldNumber)
    assertEquals("torr", submitted!!.unitLabel)
  }

  @Test
  fun `room store persists low pressure threshold settings and triggered state`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, MonitorDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    try {
      val store = RoomMonitorStore(db.monitorDao())
      val id =
        store.insertMonitor(
          MonitorConfig.defaultMonitor().copy(
            name = "UHV Main",
            alertEnabled = true,
            alertThreshold = 1.75,
          ),
        )
      val saved = store.observeMonitors().first().first { it.id == id }
      assertEquals(true, saved.alertEnabled)
      assertEquals(1.75, saved.alertThreshold ?: 0.0, 1e-9)

      assertEquals(false, store.isAlertTriggered(id))
      store.setAlertTriggered(id, true)
      assertEquals(true, store.isAlertTriggered(id))
      store.setAlertTriggered(id, false)
      assertEquals(false, store.isAlertTriggered(id))
    } finally {
      db.close()
    }
  }

  @Test
  fun `top bar bell button opens threshold alert dialog and saves threshold`() {
    val mon =
      MonitorConfig.defaultMonitor().copy(
        id = 1L,
        name = "Main Chamber",
        alertEnabled = false,
        alertThreshold = null,
      )
    var savedAlert: Triple<Long, Boolean, Double?>? = null

    composeTestRule.setContent {
      TorrMonitorTheme(dynamicColor = false) {
        TorrMonitorAppShell(
          uiState =
            MonitorUiState(
              monitors = listOf(mon),
              activeMonitorId = 1L,
              isStoreReady = true,
              isLoading = false,
              snapshot =
                ChannelSnapshot(
                  monitorId = 1L,
                  channelId = mon.channelId,
                  channelName = "Main Chamber",
                  fieldNumber = 1,
                  fieldLabel = "Field 1",
                  multiplier = 1e8,
                  unitLabel = "1e-8 torr",
                  latestPoint = PressurePoint(1L, 1_700_000_000_000L, 2.4e-8, 2.40),
                  points = listOf(PressurePoint(1L, 1_700_000_000_000L, 2.4e-8, 2.40)),
                  fetchedAtMillis = 1_700_000_000_000L,
                ),
            ),
          onSelectMonitor = {},
          onAddMonitor = {},
          onUpdateMonitor = {},
          onUpdateMonitorAlert = { id, enabled, threshold ->
            savedAlert = Triple(id, enabled, threshold)
          },
          onDeleteMonitor = {},
          onRefresh = {},
          onToggleAutoRefresh = {},
          onSelectWindow = {},
        )
      }
    }

    composeTestRule.onNodeWithTag("alert_settings_button").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("threshold_alert_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("alert_enable_switch").performClick()
    composeTestRule.onNodeWithTag("input_alert_threshold").performTextInput("1.5")
    composeTestRule.onNodeWithTag("dialog_save_alert_button").performClick()

    assertEquals(Triple(1L, true, 1.5), savedAlert)
  }

  @Test
  fun `room migration 2 to 3 normalizes legacy 3540733 channel and alertThreshold without touching custom monitors`() =
    runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      val dbName = "migration_2_3_test.db"
      context.deleteDatabase(dbName)

      // Seed a real SQLite v2 database with legacy 3540733 rows (non-null and NULL alertThreshold)
      // plus custom private monitors that must stay completely untouched.
      val v2Db = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
      try {
        v2Db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `monitors` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `name` TEXT NOT NULL,
            `channelId` INTEGER NOT NULL,
            `readApiKey` TEXT NOT NULL,
            `fieldNumber` INTEGER NOT NULL,
            `multiplier` REAL NOT NULL,
            `unitLabel` TEXT NOT NULL,
            `createdAtMillis` INTEGER NOT NULL,
            `alertEnabled` INTEGER NOT NULL DEFAULT 0,
            `alertThreshold` REAL
          )
          """.trimIndent(),
        )
        v2Db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `app_meta` (
            `key` TEXT NOT NULL,
            `value` TEXT NOT NULL,
            PRIMARY KEY(`key`)
          )
          """.trimIndent(),
        )
        v2Db.execSQL(
          """
          INSERT INTO monitors (id, name, channelId, readApiKey, fieldNumber, multiplier, unitLabel, createdAtMillis, alertEnabled, alertThreshold)
          VALUES
            (1, 'Main UHV', 3540733, '', 1, 100000000.0, ' 1e-8 Torr ', 1000, 1, 1.5),
            (2, 'Backup UHV', 3540733, '', 1, 100000000.25, '1e-8 torr', 2000, 0, NULL),
            (3, 'Private Cryo', 999888, 'SECRET_READ_KEY_42', 2, 100000000.0, '1e-8 torr', 3000, 1, 2.5),
            (4, 'Custom 3540733', 3540733, 'KEY_CUSTOM', 3, 1000.0, 'mTorr', 4000, 1, 5.0)
          """.trimIndent(),
        )
        v2Db.version = 2
      } finally {
        v2Db.close()
      }

      val migratedRoomDb =
        Room.databaseBuilder(context, MonitorDatabase::class.java, dbName)
          .addMigrations(
            MonitorDatabase.MIGRATION_1_2,
            MonitorDatabase.MIGRATION_2_3,
            MonitorDatabase.MIGRATION_3_4,
          )
          .allowMainThreadQueries()
          .build()
      try {
        val store = RoomMonitorStore(migratedRoomDb.monitorDao())
        val rows = store.observeMonitors().first().associateBy { it.id }
        assertEquals(4, rows.size)

        // Row 1: legacy 3540733 with threshold -> converted to 1.0, "torr", 1.5e-8
        val row1 = rows.getValue(1L)
        assertEquals(1.0, row1.multiplier, 1e-12)
        assertEquals("torr", row1.unitLabel)
        assertEquals(1.5e-8, row1.alertThreshold ?: 0.0, 1e-16)
        assertEquals("", row1.livePassword)
        store.updateMonitor(row1.copy(livePassword = " kept as typed "))
        assertEquals(
          " kept as typed ",
          store.observeMonitors().first().first { it.id == 1L }.livePassword,
        )

        // Row 2: legacy 3540733 with float jitter & NULL alertThreshold -> converted, NULL preserved
        val row2 = rows.getValue(2L)
        assertEquals(1.0, row2.multiplier, 1e-12)
        assertEquals("torr", row2.unitLabel)
        assertEquals(null, row2.alertThreshold)

        // Row 3: custom channel with private Read API key -> completely untouched
        val row3 = rows.getValue(3L)
        assertEquals("SECRET_READ_KEY_42", row3.readApiKey)
        assertEquals(100000000.0, row3.multiplier, 1e-9)
        assertEquals("1e-8 torr", row3.unitLabel)
        assertEquals(2.5, row3.alertThreshold ?: 0.0, 1e-12)

        // Row 4: custom multiplier on 3540733 -> completely untouched
        val row4 = rows.getValue(4L)
        assertEquals("KEY_CUSTOM", row4.readApiKey)
        assertEquals(1000.0, row4.multiplier, 1e-9)
        assertEquals("mTorr", row4.unitLabel)
        assertEquals(5.0, row4.alertThreshold ?: 0.0, 1e-12)
      } finally {
        migratedRoomDb.close()
        context.deleteDatabase(dbName)
      }
    }
}
