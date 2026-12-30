package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.MonitorConfig
import com.example.data.MonitorDatabase
import com.example.data.RoomMonitorStore
import com.example.data.ThingSpeakParser
import com.example.data.ThingSpeakRepository
import com.example.data.toDomain
import java.util.concurrent.TimeUnit

data class AlertEvaluation(
  val shouldNotify: Boolean,
  val nextBelowThreshold: Boolean,
)

object ThresholdAlertEvaluator {
  /**
   * Edge-triggered low-pressure threshold evaluator.
   * Fires once when a reading drops strictly below [MonitorConfig.alertThreshold],
   * suppresses duplicate alerts while remaining below threshold, and automatically
   * re-arms once the reading rises back to or above the threshold.
   */
  fun evaluate(
    monitor: MonitorConfig,
    latestValue: Double,
    wasBelowThreshold: Boolean,
  ): AlertEvaluation {
    if (!monitor.hasActiveAlert || !latestValue.isFinite()) {
      return AlertEvaluation(shouldNotify = false, nextBelowThreshold = false)
    }
    val threshold = monitor.alertThreshold ?: return AlertEvaluation(false, false)
    val isBelow = latestValue < threshold
    val shouldNotify = isBelow && !wasBelowThreshold
    return AlertEvaluation(
      shouldNotify = shouldNotify,
      nextBelowThreshold = isBelow,
    )
  }
}

interface PressureAlertNotifier {
  fun notifyLowPressure(
    monitor: MonitorConfig,
    currentValue: Double,
    threshold: Double,
  )

  fun syncBackgroundWorker(hasAnyActiveAlerts: Boolean)
}

object NoOpPressureAlertNotifier : PressureAlertNotifier {
  override fun notifyLowPressure(
    monitor: MonitorConfig,
    currentValue: Double,
    threshold: Double,
  ) = Unit

  override fun syncBackgroundWorker(hasAnyActiveAlerts: Boolean) = Unit
}

class AndroidPressureAlertNotifier(
  context: Context,
) : PressureAlertNotifier {
  private val appContext = context.applicationContext

  override fun notifyLowPressure(
    monitor: MonitorConfig,
    currentValue: Double,
    threshold: Double,
  ) {
    if (!hasNotificationPermission(appContext)) return
    ensureNotificationChannel(appContext)

    val launchIntent =
      Intent(appContext, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_MONITOR_ID, monitor.id)
      }

    val pendingIntent =
      PendingIntent.getActivity(
        appContext,
        notificationIdFor(monitor.id),
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val formattedCurrent =
      com.example.data.ScientificFormatter.formatCompact(currentValue, monitor.unitLabel)
    val formattedThreshold =
      com.example.data.ScientificFormatter.formatCompact(threshold, monitor.unitLabel)

    val title = appContext.getString(R.string.notification_low_pressure_title, monitor.displayTitle())
    val body =
      appContext.getString(
        R.string.notification_low_pressure_body,
        formattedCurrent,
        formattedThreshold,
      )

    val notification =
      NotificationCompat.Builder(appContext, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification_gauge)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)
        .build()

    runCatching {
      NotificationManagerCompat.from(appContext).notify(notificationIdFor(monitor.id), notification)
    }
  }

  override fun syncBackgroundWorker(hasAnyActiveAlerts: Boolean) {
    runCatching {
      val workManager = WorkManager.getInstance(appContext)
      if (hasAnyActiveAlerts) {
        val constraints =
          Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request =
          PeriodicWorkRequestBuilder<PressureAlertWorker>(
            BACKGROUND_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
          )
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
          UNIQUE_WORK_NAME,
          ExistingPeriodicWorkPolicy.KEEP,
          request,
        )
      } else {
        workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
      }
    }
  }

  companion object {
    const val CHANNEL_ID = "pressure_threshold_alerts"
    const val EXTRA_MONITOR_ID = "extra_monitor_id"
    const val UNIQUE_WORK_NAME = "torr_monitor_threshold_alert_check"
    private const val BACKGROUND_INTERVAL_MINUTES = 15L

    fun notificationIdFor(monitorId: Long): Int = 2000 + (monitorId % 10_000L).toInt()

    fun hasNotificationPermission(context: Context): Boolean {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted =
          ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
          ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return false
      }
      return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun ensureNotificationChannel(context: Context) {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      if (manager.getNotificationChannel(CHANNEL_ID) != null) return
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          context.getString(R.string.notification_channel_name),
          NotificationManager.IMPORTANCE_HIGH,
        ).apply {
          description = context.getString(R.string.notification_channel_description)
          enableVibration(true)
        }
      manager.createNotificationChannel(channel)
    }
  }
}

class PressureAlertWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

  override suspend fun doWork(): Result {
    val database = MonitorDatabase.getInstance(applicationContext)
    val dao = database.monitorDao()
    val store = RoomMonitorStore(dao)
    val monitorsWithAlerts = dao.getMonitorsWithActiveAlerts().map { it.toDomain() }
    if (monitorsWithAlerts.isEmpty()) {
      return Result.success()
    }

    val repository = ThingSpeakRepository()
    val notifier = AndroidPressureAlertNotifier(applicationContext)

    for (monitor in monitorsWithAlerts) {
      val threshold = monitor.alertThreshold ?: continue
      val snapshot = repository.fetchChannelSnapshot(monitor = monitor, results = 1).getOrNull() ?: continue
      val latestPoint = snapshot.latestPoint ?: continue
      val wasBelow = store.isAlertTriggered(monitor.id)
      val evaluation =
        ThresholdAlertEvaluator.evaluate(
          monitor = monitor,
          latestValue = latestPoint.scaledValue,
          wasBelowThreshold = wasBelow,
        )
      store.setAlertTriggered(monitor.id, evaluation.nextBelowThreshold)
      if (evaluation.shouldNotify) {
        notifier.notifyLowPressure(
          monitor = monitor,
          currentValue = latestPoint.scaledValue,
          threshold = threshold,
        )
      }
    }

    return Result.success()
  }
}
