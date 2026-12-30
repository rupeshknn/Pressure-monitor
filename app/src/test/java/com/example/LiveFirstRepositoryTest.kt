package com.example

import com.example.data.ChannelSnapshot
import com.example.data.HttpLiveSource
import com.example.data.LiveFirstRepository
import com.example.data.LiveGauge
import com.example.data.LivePasswordRejectedException
import com.example.data.LiveReadings
import com.example.data.LiveSource
import com.example.data.LiveStatus
import com.example.data.MonitorConfig
import com.example.data.MonitorRepository
import com.example.data.ThingSpeakFeedDto
import com.example.data.ThingSpeakFeedResponse
import com.example.data.ThingSpeakParser
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ADDRESS = "10.1.2.3:8765"
private const val START = 1_700_000_000L // 2023-11-14T22:13:20Z

class LiveFirstRepositoryTest {
  private val monitor =
    MonitorConfig(id = 1L, channelId = 42L, fieldNumber = 3, livePassword = "offline test")

  private var cloudFails = false
  private var cloudRequests = 0
  private val cloud =
    object : MonitorRepository {
      override suspend fun fetchChannelSnapshot(
        monitor: MonitorConfig,
        results: Int,
      ): Result<ChannelSnapshot> {
        cloudRequests++
        if (cloudFails) return Result.failure(IOException("offline"))
        val feeds =
          listOf(
            feed(1L, "2023-11-14T22:13:00Z", "5.0"),
            // The same reading as the first live sample; ThingSpeak cuts the time to seconds.
            feed(2L, "2023-11-14T22:13:20Z", "1.0"),
          )
        return Result.success(ThingSpeakParser.toSnapshot(ThingSpeakFeedResponse(feeds = feeds), monitor))
      }
    }

  private fun feed(id: Long, time: String, value: String) =
    ThingSpeakFeedDto(time, id, field1 = value, field2 = value, field3 = value, status = "PG1: x | live=$ADDRESS")

  private class FakeLive : LiveSource {
    var run = "a"
    var failure: IOException? = null
    val samples = mutableListOf<List<Double?>>()
    val requests = mutableListOf<Long>()

    fun add(number: Int, secondsAfterStart: Double, pg1: Double?) {
      samples += listOf(number.toDouble(), START + secondsAfterStart, 1e-8, pg1, 7e-4)
    }

    override suspend fun readingsAfter(address: String, password: String, after: Long): LiveReadings {
      assertEquals(ADDRESS, address)
      assertEquals("offline test", password)
      requests += after
      failure?.let { throw it }
      return LiveReadings(run, listOf("IG1", "PG1", "PG2"), samples.filter { it[0]!! > after })
    }
  }

  private val live = FakeLive()
  private val repository = LiveFirstRepository(cloud, live)

  private fun fetch(config: MonitorConfig = monitor, results: Int = 60) = runBlocking {
    repository.fetchChannelSnapshot(config, results)
  }

  private fun values(result: Result<ChannelSnapshot>) = result.getOrThrow().points.map { it.scaledValue }

  @Test
  fun `live readings follow the older ThingSpeak points and only new samples are requested`() {
    live.add(1, 0.7, 1.0)
    live.add(2, 1.7, null)
    val first = fetch()
    assertEquals(LiveStatus.LIVE, first.getOrThrow().liveStatus)
    assertEquals(listOf(5.0, 1.0), values(first))

    live.add(3, 2.7, 3.0)
    val second = fetch()
    assertEquals(listOf(5.0, 1.0, 3.0), values(second))
    assertEquals(START * 1000 + 2_700L, second.getOrThrow().latestPoint!!.timestampMillis)
    assertEquals(listOf(0L, 2L), live.requests)
    assertEquals(1, cloudRequests)

    assertEquals(listOf(1.0, 3.0), values(fetch(results = 2)))
    fetch(results = 120) // a longer window needs older points from ThingSpeak again
    assertEquals(2, cloudRequests)
  }

  @Test
  fun `a logger restart starts again from sample zero`() {
    live.add(1, 0.7, 1.0)
    live.add(2, 1.7, 2.0)
    fetch()
    live.run = "b"
    live.samples.clear()
    live.add(1, 9.0, 4.0)
    assertEquals(listOf(5.0, 1.0, 2.0, 4.0), values(fetch()))
    live.add(2, 10.0, 6.0)
    assertEquals(listOf(5.0, 1.0, 2.0, 4.0, 6.0), values(fetch()))
    assertEquals(listOf(0L, 2L, 0L, 1L), live.requests)
  }

  @Test
  fun `falls back to ThingSpeak out of reach and returns to live afterwards`() {
    live.add(1, 0.7, 1.0)
    live.failure = IOException("timeout")
    val away = fetch()
    assertEquals(LiveStatus.OFF, away.getOrThrow().liveStatus)
    assertEquals(listOf(5.0, 1.0), values(away))

    live.failure = null
    assertEquals(LiveStatus.LIVE, fetch().getOrThrow().liveStatus)

    live.failure = IOException("left the building")
    assertEquals(LiveStatus.OFF, fetch().getOrThrow().liveStatus)

    // Internet down, lab network up: the known address still works.
    live.failure = null
    cloudFails = true
    assertEquals(listOf(1.0), values(fetch()))
    live.failure = IOException("both down")
    assertTrue(fetch().isFailure)
  }

  @Test
  fun `a rejected password is reported next to the ThingSpeak data`() {
    live.failure = LivePasswordRejectedException()
    val snapshot = fetch().getOrThrow()
    assertEquals(LiveStatus.WRONG_PASSWORD, snapshot.liveStatus)
    assertEquals(2, snapshot.points.size)
  }

  @Test
  fun `no password or an unknown field means ThingSpeak only`() {
    fetch(monitor.copy(livePassword = ""))
    fetch(monitor.copy(fieldNumber = 5))
    assertEquals(emptyList<Long>(), live.requests)
  }

  @Test
  fun `field 2 is IG1 in nTorr and the monitor multiplier applies`() {
    live.add(1, 0.7, 1.0)
    val point = fetch(monitor.copy(fieldNumber = 2, multiplier = 2.0)).getOrThrow().latestPoint!!
    assertEquals(10.0, point.rawValue, 1e-9)
    assertEquals(20.0, point.scaledValue, 1e-9)
  }

  @Test
  fun `only private addresses are accepted from the status text`() {
    assertEquals("10.140.0.9:8765", LiveGauge.addressFromStatus("IG1: 4E-8 Torr | live=10.140.0.9:8765"))
    assertEquals("192.168.1.5:80", LiveGauge.addressFromStatus("live=192.168.1.5:80"))
    for (status in
      listOf(
        null,
        "",
        "IG1: 4E-8 Torr",
        "live=8.8.8.8:8765",
        "live=172.32.0.1:8765",
        "live=10.0.0.999:8765",
        "live=10.0.0.1:99999",
        "live=example.com:8765",
      )) {
      assertNull(status, LiveGauge.addressFromStatus(status))
    }
  }

  @Test
  fun `http client sends the password and reads the logger's reply`() {
    val requests = mutableListOf<String>()
    val replies =
      listOf(
        "200 OK" to
          """{"run": "17.5", "now": 1.5, "gauges": ["IG1", "PG1"], "samples": [[8, 1700000000.25, 4.7e-08, null]]}""",
        "401 Unauthorized" to "Password required",
      )
    ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
      val serving = thread {
        for ((status, body) in replies) {
          server.accept().use { socket ->
            val reader = socket.getInputStream().bufferedReader()
            requests += generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }.joinToString("\n")
            socket.getOutputStream().write(
              "HTTP/1.0 $status\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray(),
            )
          }
        }
      }
      val address = "127.0.0.1:${server.localPort}"
      val source = HttpLiveSource()
      val readings = runBlocking { source.readingsAfter(address, "pässword", 7L) }
      assertEquals(listOf(8.0, 1700000000.25, 4.7e-8, null), readings.samples.single())
      assertEquals("17.5", readings.run)
      assertThrows(LivePasswordRejectedException::class.java) {
        runBlocking { source.readingsAfter(address, "wrong", 0L) }
      }
      serving.join(5_000)
    }
    assertTrue(requests[0], requests[0].startsWith("GET /data?after=7 "))
    val login = Base64.getEncoder().encodeToString("app:pässword".toByteArray())
    assertTrue(requests[0], requests[0].contains("Authorization: Basic $login"))
  }
}
