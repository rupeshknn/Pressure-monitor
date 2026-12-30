package com.example.data

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.round

object ThingSpeakParser {
  private val utcTimeZone: TimeZone = TimeZone.getTimeZone("UTC")

  private val isoFormats =
    listOf(
      "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
      "yyyy-MM-dd'T'HH:mm:ss'Z'",
      "yyyy-MM-dd'T'HH:mm:ssXXX",
      "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
    )

  fun parseIso8601UtcMillis(rawTimestamp: String?): Long? {
    val trimmed = rawTimestamp?.trim().orEmpty()
    if (trimmed.isEmpty()) return null

    for (pattern in isoFormats) {
      val formatter =
        SimpleDateFormat(pattern, Locale.US).apply {
          isLenient = false
          timeZone = utcTimeZone
        }
      try {
        val parsed = formatter.parse(trimmed)
        if (parsed != null) return parsed.time
      } catch (_: ParseException) {
        // Try next ISO-8601 variant
      }
    }
    return null
  }

  fun parseFieldScaled(
    rawFieldValue: String?,
    multiplier: Double = ThingSpeakConfig.DEFAULT_MULTIPLIER,
  ): Pair<Double, Double>? {
    val raw = rawFieldValue?.trim()?.toDoubleOrNull() ?: return null
    if (raw.isNaN() || raw.isInfinite()) return null
    if (multiplier.isNaN() || multiplier.isInfinite() || multiplier == 0.0) return null
    val scaled = raw * multiplier
    if (scaled.isNaN() || scaled.isInfinite()) return null
    val normalizedScaled = if (scaled == 0.0) 0.0 else scaled
    return raw to normalizedScaled
  }

  fun toSnapshot(
    response: ThingSpeakFeedResponse,
    monitor: MonitorConfig = MonitorConfig.defaultMonitor(),
    fetchedAtMillis: Long = System.currentTimeMillis(),
  ): ChannelSnapshot {
    val fieldNumber =
      monitor.fieldNumber.coerceIn(
        ThingSpeakConfig.MIN_FIELD_NUMBER,
        ThingSpeakConfig.MAX_FIELD_NUMBER,
      )
    val channelName =
      response.channel?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Channel ${monitor.channelId}"
    val feeds = response.feeds.orEmpty()
    val timestamps = feeds.map { parseIso8601UtcMillis(it.createdAt) }
    val fields =
      (ThingSpeakConfig.MIN_FIELD_NUMBER..ThingSpeakConfig.MAX_FIELD_NUMBER).mapNotNull { number ->
        val label = response.channel?.fieldLabel(number)?.trim()?.takeIf { it.isNotEmpty() }
        // ThingSpeak names only the fields that are switched on.
        if (label == null && number != fieldNumber) return@mapNotNull null
        FieldSeries(number, label ?: "Field $number", parsePoints(feeds, timestamps, monitor, number))
      }
    val ownField = fields.first { it.fieldNumber == fieldNumber }

    return ChannelSnapshot(
      monitorId = monitor.id,
      channelId = response.channel?.id ?: monitor.channelId,
      channelName = channelName,
      fieldNumber = fieldNumber,
      fieldLabel = ownField.label,
      multiplier = monitor.multiplier,
      unitLabel = monitor.unitLabel.trim(),
      latestPoint = ownField.points.lastOrNull(),
      points = ownField.points,
      fetchedAtMillis = fetchedAtMillis,
      liveAddress =
        LiveGauge.addressFromStatus(
          response.feeds?.lastOrNull { !it.status.isNullOrBlank() }?.status,
        ),
      fields = fields,
    )
  }

  private fun parsePoints(
    feeds: List<ThingSpeakFeedDto>,
    timestamps: List<Long?>,
    monitor: MonitorConfig,
    fieldNumber: Int,
  ): List<PressurePoint> =
    feeds
      .mapIndexedNotNull { index, feed ->
        val (raw, scaled) =
          parseFieldScaled(feed.fieldValue(fieldNumber), monitor.multiplier)
            ?: return@mapIndexedNotNull null
        val timestamp = timestamps[index] ?: return@mapIndexedNotNull null
        PressurePoint(
          entryId = feed.entryId ?: index.toLong(),
          timestampMillis = timestamp,
          rawValue = raw,
          scaledValue = scaled,
        )
      }
      .sortedWith(compareBy<PressurePoint> { it.timestampMillis }.thenBy { it.entryId })

  fun formatMultiplierCompact(multiplier: Double): String {
    if (multiplier == 1.0) return "1"
    val absVal = abs(multiplier)
    if (absVal >= 1e4 || absVal < 1e-3) {
      val logVal = log10(absVal)
      val roundedExp = round(logVal).toInt()
      val pow10 = Math.pow(10.0, roundedExp.toDouble())
      if (abs(absVal - pow10) / pow10 < 1e-9) {
        val sign = if (multiplier < 0) "-" else ""
        return "${sign}1e$roundedExp"
      }
      return String.format(Locale.US, "%.2e", multiplier)
    }
    return if (multiplier == multiplier.toLong().toDouble()) {
      multiplier.toLong().toString()
    } else {
      multiplier.toBigDecimal().stripTrailingZeros().toPlainString()
    }
  }

  fun formatScaledPressure(value: Double): String =
    ScientificFormatter.formatCompact(value = value, unitLabel = "", decimals = 2)

  fun formatAxisTick(value: Double): String {
    val clean = if (value == 0.0) 0.0 else value
    val magnitude = abs(clean)
    return when {
      clean == 0.0 -> "0"
      magnitude >= 10_000.0 || magnitude < 0.01 -> ScientificFormatter.formatCompact(clean, decimals = 1)
      magnitude >= 100.0 -> String.format(Locale.US, "%.0f", clean)
      magnitude >= 10.0 -> String.format(Locale.US, "%.1f", clean)
      else -> String.format(Locale.US, "%.2f", clean)
    }
  }

  fun formatAxisTime(
    timestampMillis: Long,
    spanMillis: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
  ): String {
    val pattern =
      when {
        spanMillis >= 24L * 60L * 60L * 1000L -> "MMM d, H:mm"
        spanMillis < 3L * 60L * 1000L -> "H:mm:ss"
        else -> "H:mm"
      }
    val formatter = SimpleDateFormat(pattern, Locale.getDefault()).apply { this.timeZone = timeZone }
    return formatter.format(Date(timestampMillis))
  }

  fun formatRangeEdgeTimestamp(
    timestampMillis: Long,
    spanMillis: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
  ): String {
    val pattern =
      if (spanMillis < 3L * 60L * 1000L) "MMM d, H:mm:ss" else "MMM d, H:mm"
    val formatter = SimpleDateFormat(pattern, Locale.getDefault()).apply { this.timeZone = timeZone }
    return formatter.format(Date(timestampMillis))
  }

  fun formatExactTimestamp(
    timestampMillis: Long,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault(),
  ): String {
    val calNow = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
    val calTarget = Calendar.getInstance(timeZone).apply { timeInMillis = timestampMillis }
    val sameDay =
      calNow.get(Calendar.YEAR) == calTarget.get(Calendar.YEAR) &&
        calNow.get(Calendar.DAY_OF_YEAR) == calTarget.get(Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "HH:mm:ss" else "MMM d, HH:mm:ss"
    val formatter = SimpleDateFormat(pattern, Locale.getDefault()).apply { this.timeZone = timeZone }
    return formatter.format(Date(timestampMillis))
  }
}
