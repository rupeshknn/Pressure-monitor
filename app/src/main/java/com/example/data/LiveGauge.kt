package com.example.data

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request

/** The gauge logger's live data, served on the lab network at one reading per second. */
object LiveGauge {
  const val POLL_INTERVAL_MS = 1_000L

  /** Which gauge the logger writes to each ThingSpeak field, in Torr. */
  private val gaugeByField = mapOf(1 to "IG1", 2 to "PG1", 3 to "PG2")

  private val addressInStatus = Regex("""\blive=(\d{1,3}(?:\.\d{1,3}){3}):(\d{1,5})\b""")

  fun gaugeForField(fieldNumber: Int): String? = gaugeByField[fieldNumber]

  /** The fields that [gauges] can fill, each with its gauge's position in that list. */
  fun columnByField(gauges: List<String>): Map<Int, Int> =
    gaugeByField.mapValues { gauges.indexOf(it.value) }.filterValues { it >= 0 }

  /**
   * Finds "live=host:port" in a ThingSpeak status text. Only private network addresses count, so
   * the password can never be sent to a server on the internet.
   */
  fun addressFromStatus(status: String?): String? {
    val match = addressInStatus.find(status.orEmpty()) ?: return null
    val (host, port) = match.destructured
    val octets = host.split('.').map { it.toInt() }
    val isPrivate =
      octets.all { it <= 255 } &&
        (octets[0] == 10 ||
          (octets[0] == 172 && octets[1] in 16..31) ||
          (octets[0] == 192 && octets[1] == 168))
    return if (isPrivate && port.toInt() in 1..65_535) "$host:$port" else null
  }
}

/** Each sample is [number, unix time in seconds, one pressure in Torr per gauge (null = no reading)]. */
@JsonClass(generateAdapter = true)
data class LiveReadings(
  val run: String,
  val gauges: List<String>,
  val samples: List<List<Double?>>,
)

class LivePasswordRejectedException : IOException("The gauge PC did not accept the live password.")

fun interface LiveSource {
  suspend fun readingsAfter(address: String, password: String, after: Long): LiveReadings
}

class HttpLiveSource(
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LiveSource {
  // Short connect timeout: away from the lab network the address simply never answers.
  private val client =
    OkHttpClient.Builder()
      .connectTimeout(1, TimeUnit.SECONDS)
      .callTimeout(5, TimeUnit.SECONDS)
      .followRedirects(false)
      .build()
  private val adapter =
    Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build().adapter(LiveReadings::class.java)

  override suspend fun readingsAfter(address: String, password: String, after: Long): LiveReadings =
    withContext(ioDispatcher) {
      val request =
        Request.Builder()
          .url("http://$address/data?after=$after")
          .header("Authorization", Credentials.basic("app", password, Charsets.UTF_8))
          .build()
      client.newCall(request).execute().use { response ->
        if (response.code == 401) throw LivePasswordRejectedException()
        if (!response.isSuccessful) throw IOException("Gauge PC returned HTTP ${response.code}.")
        response.body?.source()?.let { adapter.fromJson(it) } ?: throw IOException("Empty live reply.")
      }
    }
}
