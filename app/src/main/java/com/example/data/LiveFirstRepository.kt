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
    private var run: String? = null
    private var lastSample = 0L
    private var points: List<PressurePoint> = emptyList()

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
      if (run != null && reply.run != run) {
        // The logger restarted and counts from 1 again.
        reply = live.readingsAfter(address, monitor.livePassword, 0L)
      }
      val fresh = toPoints(reply)
      val merged =
        if (run == null) {
          // ThingSpeak times are cut to whole seconds, hence the 1 s margin against duplicates.
          val firstLive = fresh.firstOrNull()?.timestampMillis ?: Long.MAX_VALUE
          cloudSnapshot.points.filter { it.timestampMillis < firstLive - 1_000L } + fresh
        } else {
          val newest = points.lastOrNull()?.timestampMillis ?: Long.MIN_VALUE
          points + fresh.filter { it.timestampMillis > newest }
        }
      points = merged.takeLast(window)
      if (reply.run != run) lastSample = 0L
      run = reply.run
      lastSample = reply.samples.lastOrNull()?.firstOrNull()?.toLong() ?: lastSample

      return cloudSnapshot.copy(
        latestPoint = points.lastOrNull(),
        points = points.takeLast(results),
        fetchedAtMillis = System.currentTimeMillis(),
        liveStatus = LiveStatus.LIVE,
      )
    }

    private fun toPoints(reply: LiveReadings): List<PressurePoint> {
      val (gauge, factor) = checkNotNull(LiveGauge.gaugeForField(monitor.fieldNumber))
      val column = reply.gauges.indexOf(gauge)
      if (column < 0) throw IOException("The gauge PC does not report $gauge.")
      return reply.samples.mapNotNull { sample ->
        val seconds = sample.getOrNull(1) ?: return@mapNotNull null
        val torr = sample.getOrNull(2 + column) ?: return@mapNotNull null
        val (raw, scaled) =
          ThingSpeakParser.parseFieldScaled((torr * factor).toString(), monitor.multiplier)
            ?: return@mapNotNull null
        val timestamp = (seconds * 1000.0).roundToLong()
        // The time doubles as the id: sample numbers could clash with ThingSpeak entry ids.
        PressurePoint(timestamp, timestamp, raw, scaled)
      }
    }
  }
}
