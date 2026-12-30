package com.example.data

import java.io.IOException
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException

/**
 * Reads the gauge PC directly when a monitor has a live password and the PC is reachable, and
 * ThingSpeak otherwise. ThingSpeak also supplies the gauge PC's address and the older points.
 */
class LiveFirstRepository(
  private val cloud: MonitorRepository = ThingSpeakRepository(),
  private val live: LiveSource = HttpLiveSource(),
) : MonitorRepository {

  private val knownAddresses = mutableMapOf<Long, String>()
  private var session: Session? = null

  override suspend fun fetchChannelSnapshot(
    monitor: MonitorConfig,
    results: Int,
  ): Result<ChannelSnapshot> {
    if (monitor.livePassword.isBlank() || LiveGauge.gaugeForField(monitor.fieldNumber) == null) {
      session = null
      return cloud.fetchChannelSnapshot(monitor, results)
    }

    session
      ?.takeIf { it.covers(monitor, results) }
      ?.let { current ->
        // A second try, so that one dropped packet does not end live mode.
        repeat(2) { runLive { return Result.success(current.poll(results)) } }
      }
    session = null

    val cloudResult = cloud.fetchChannelSnapshot(monitor, results)
    val cloudSnapshot = cloudResult.getOrNull()
    val address =
      cloudSnapshot?.liveAddress ?: knownAddresses[monitor.channelId] ?: return cloudResult
    knownAddresses[monitor.channelId] = address

    val next = Session(monitor, address, results, cloudSnapshot ?: emptySnapshot(monitor))
    val failure = runLive {
      val snapshot = next.poll(results)
      session = next
      return Result.success(snapshot)
    }
    return if (failure is LivePasswordRejectedException) {
      cloudResult.map { it.copy(liveStatus = LiveStatus.WRONG_PASSWORD) }
    } else {
      cloudResult
    }
  }

  /** Runs [block], which returns from the caller on success, and hands back why it failed. */
  private inline fun runLive(block: () -> Nothing): Exception =
    try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      e
    }

  private fun emptySnapshot(monitor: MonitorConfig): ChannelSnapshot =
    ThingSpeakParser.toSnapshot(ThingSpeakFeedResponse(), monitor)

  /** One uninterrupted stretch of live reading for one monitor. */
  private inner class Session(
    private val monitor: MonitorConfig,
    private val address: String,
    private val window: Int,
    private val cloudSnapshot: ChannelSnapshot,
  ) {
    private var loggerRun: String? = null
    private var lastSample = 0L
    private var pointsByField: Map<Int, List<PressurePoint>> = emptyMap()

    fun covers(other: MonitorConfig, results: Int): Boolean =
      results <= window &&
        other.id == monitor.id &&
        other.channelId == monitor.channelId &&
        other.fieldNumber == monitor.fieldNumber &&
        other.multiplier == monitor.multiplier &&
        other.unitLabel == monitor.unitLabel &&
        other.livePassword == monitor.livePassword

    suspend fun poll(results: Int): ChannelSnapshot {
      var reply = live.readingsAfter(address, monitor.livePassword, lastSample)
      if (loggerRun != null && reply.run != loggerRun) {
        // The logger restarted and counts from 1 again.
        reply = live.readingsAfter(address, monitor.livePassword, 0L)
      }
      val columns = LiveGauge.columnByField(reply.gauges)
      if (monitor.fieldNumber !in columns) {
        throw IOException("The gauge PC does not report field ${monitor.fieldNumber}.")
      }
      pointsByField =
        columns.mapValues { (field, column) ->
          merge(field, toPoints(reply, column)).takeLast(window)
        }
      if (reply.run != loggerRun) lastSample = 0L
      loggerRun = reply.run
      lastSample = reply.samples.lastOrNull()?.firstOrNull()?.toLong() ?: lastSample

      val cloudFields = cloudSnapshot.fields.associateBy { it.fieldNumber }
      val fields =
        (cloudFields.keys + columns.keys).sorted().map { number ->
          FieldSeries(
            fieldNumber = number,
            label =
              cloudFields[number]?.label ?: LiveGauge.gaugeForField(number) ?: "Field $number",
            points = (pointsByField[number] ?: cloudPoints(number)).takeLast(results),
          )
        }
      val ownPoints = fields.first { it.fieldNumber == monitor.fieldNumber }.points
      return cloudSnapshot.copy(
        latestPoint = ownPoints.lastOrNull(),
        points = ownPoints,
        fields = fields,
        fetchedAtMillis = System.currentTimeMillis(),
        liveStatus = LiveStatus.LIVE,
      )
    }

    private fun cloudPoints(field: Int): List<PressurePoint> =
      cloudSnapshot.fields.firstOrNull { it.fieldNumber == field }?.points.orEmpty()

    /** Adds [fresh] to the field's points, which start out as the older ones from ThingSpeak. */
    private fun merge(field: Int, fresh: List<PressurePoint>): List<PressurePoint> {
      val known =
        pointsByField[field]
          ?: run {
            // ThingSpeak times are cut to whole seconds, hence the 1 s margin against duplicates.
            val firstLive = fresh.firstOrNull()?.timestampMillis ?: Long.MAX_VALUE
            cloudPoints(field).filter { it.timestampMillis < firstLive - 1_000L }
          }
      val newest = known.lastOrNull()?.timestampMillis ?: Long.MIN_VALUE
      return known + fresh.filter { it.timestampMillis > newest }
    }

    private fun toPoints(reply: LiveReadings, column: Int): List<PressurePoint> =
      reply.samples.mapNotNull { sample ->
        val seconds = sample.getOrNull(1) ?: return@mapNotNull null
        val torr = sample.getOrNull(2 + column) ?: return@mapNotNull null
        val (raw, scaled) =
          ThingSpeakParser.parseFieldScaled(torr.toString(), monitor.multiplier)
            ?: return@mapNotNull null
        val timestamp = (seconds * 1000.0).roundToLong()
        // The time doubles as the id: sample numbers could clash with ThingSpeak entry ids.
        PressurePoint(timestamp, timestamp, raw, scaled)
      }
  }
}
