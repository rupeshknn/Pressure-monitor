package com.example.data

object ThingSpeakConfig {
  const val BASE_URL = "https://api.thingspeak.com/"
  const val DEFAULT_CHANNEL_ID = 3540733L
  const val DEFAULT_FIELD_NUMBER = 1
  const val DEFAULT_MULTIPLIER = 1.0
  const val DEFAULT_UNIT_LABEL = "torr"
  const val MIN_FIELD_NUMBER = 1
  const val MAX_FIELD_NUMBER = 8
  const val POLL_INTERVAL_MS = 15_000L
}

data class MonitorConfig(
  val id: Long = 0L,
  val name: String = "",
  val channelId: Long,
  val readApiKey: String = "",
  val fieldNumber: Int = ThingSpeakConfig.DEFAULT_FIELD_NUMBER,
  val multiplier: Double = 1.0,
  val unitLabel: String = "",
  val createdAtMillis: Long = 0L,
  val alertEnabled: Boolean = false,
  val alertThreshold: Double? = null,
  /** Password for the gauge PC's live data; blank = ThingSpeak only. */
  val livePassword: String = "",
) {
  val isPrivate: Boolean
    get() = readApiKey.isNotBlank()

  val hasActiveAlert: Boolean
    get() = alertEnabled && alertThreshold != null && alertThreshold.isFinite()

  fun displayTitle(fallbackChannelName: String? = null): String {
    val custom = name.trim()
    if (custom.isNotEmpty()) return custom
    val live = fallbackChannelName?.trim().orEmpty()
    if (live.isNotEmpty()) return live
    return "Channel $channelId"
  }

  companion object {
    fun defaultMonitor(): MonitorConfig =
      MonitorConfig(
        name = "",
        channelId = ThingSpeakConfig.DEFAULT_CHANNEL_ID,
        readApiKey = "",
        fieldNumber = ThingSpeakConfig.DEFAULT_FIELD_NUMBER,
        multiplier = ThingSpeakConfig.DEFAULT_MULTIPLIER,
        unitLabel = ThingSpeakConfig.DEFAULT_UNIT_LABEL,
        createdAtMillis = 1L,
        alertEnabled = false,
        alertThreshold = null,
      )
  }
}

enum class SampleWindow(val count: Int) {
  LAST_30(30),
  LAST_60(60),
  LAST_120(120),
  LAST_240(240),
}

data class PressurePoint(
  val entryId: Long,
  val timestampMillis: Long,
  val rawValue: Double,
  val scaledValue: Double,
)

enum class LiveStatus {
  /** Reading ThingSpeak: live is not set up, or the gauge PC is out of reach. */
  OFF,
  LIVE,
  WRONG_PASSWORD,
}

/** One of the channel's fields, in the monitor's units. */
data class FieldSeries(
  val fieldNumber: Int,
  val label: String,
  val points: List<PressurePoint>,
)

data class ChannelSnapshot(
  val monitorId: Long,
  val channelId: Long,
  val channelName: String,
  val fieldNumber: Int,
  val fieldLabel: String,
  val multiplier: Double,
  val unitLabel: String,
  val latestPoint: PressurePoint?,
  val points: List<PressurePoint>,
  val fetchedAtMillis: Long,
  /** host:port of the gauge PC, when the channel's status text gives one. */
  val liveAddress: String? = null,
  val liveStatus: LiveStatus = LiveStatus.OFF,
  /** Every field of the channel, this one included, so the others can be shown without a request. */
  val fields: List<FieldSeries> = emptyList(),
) {
  val fieldNumbers: List<Int>
    get() = fields.map { it.fieldNumber }.ifEmpty { listOf(fieldNumber) }

  /** The same moment seen through another field; this field again if the channel lacks that one. */
  fun forField(number: Int): ChannelSnapshot {
    if (number == fieldNumber) return this
    val series = fields.firstOrNull { it.fieldNumber == number } ?: return this
    return copy(
      fieldNumber = number,
      fieldLabel = series.label,
      latestPoint = series.points.lastOrNull(),
      points = series.points,
    )
  }
}
