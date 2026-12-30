package com.example.data

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

interface MonitorRepository {
  suspend fun fetchChannelSnapshot(
    monitor: MonitorConfig,
    results: Int,
  ): Result<ChannelSnapshot>
}

class ThingSpeakRepository(
  private val api: ThingSpeakApi = createDefaultApi(),
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : MonitorRepository {

  override suspend fun fetchChannelSnapshot(
    monitor: MonitorConfig,
    results: Int,
  ): Result<ChannelSnapshot> =
    withContext(ioDispatcher) {
      runCatching {
        val apiKeyParam = monitor.readApiKey.trim().takeIf { it.isNotEmpty() }
        val response =
          api.getChannelFeeds(
            channelId = monitor.channelId,
            results = results,
            apiKey = apiKeyParam,
          )
        ThingSpeakParser.toSnapshot(response = response, monitor = monitor)
      }.recoverCatching { throwable ->
        throw mapFriendlyException(throwable, monitor)
      }
    }

  private fun mapFriendlyException(throwable: Throwable, monitor: MonitorConfig): Throwable {
    if (throwable is HttpException) {
      val msg =
        when (throwable.code()) {
          400, 401, 403, 404 ->
            if (monitor.isPrivate) {
              "Channel ${monitor.channelId} rejected the request (HTTP ${throwable.code()}). Check the Channel ID and Read API key."
            } else {
              "Channel ${monitor.channelId} not found or private (HTTP ${throwable.code()}). Add a Read API key if it is private."
            }
          429 -> "ThingSpeak rate limit reached. Retrying shortly."
          else -> "ThingSpeak returned HTTP ${throwable.code()}."
        }
      return IOException(msg, throwable)
    }
    return throwable
  }

  companion object {
    fun createDefaultApi(): ThingSpeakApi {
      val client =
        OkHttpClient.Builder()
          .connectTimeout(10, TimeUnit.SECONDS)
          .readTimeout(15, TimeUnit.SECONDS)
          .addNetworkInterceptor { chain ->
            val request =
              chain.request().newBuilder().header("Cache-Control", "no-cache").build()
            chain.proceed(request)
          }
          .build()

      val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

      return Retrofit.Builder()
        .baseUrl(ThingSpeakConfig.BASE_URL)
        .client(client)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(ThingSpeakApi::class.java)
    }
  }
}
