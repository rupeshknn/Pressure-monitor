package com.example.data

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

@JsonClass(generateAdapter = true)
data class ThingSpeakFeedResponse(
  val channel: ThingSpeakChannelDto? = null,
  val feeds: List<ThingSpeakFeedDto>? = null,
)

@JsonClass(generateAdapter = true)
data class ThingSpeakChannelDto(
  val id: Long? = null,
  val name: String? = null,
  val field1: String? = null,
  val field2: String? = null,
  val field3: String? = null,
  val field4: String? = null,
  val field5: String? = null,
  val field6: String? = null,
  val field7: String? = null,
  val field8: String? = null,
  @Json(name = "updated_at") val updatedAt: String? = null,
  @Json(name = "last_entry_id") val lastEntryId: Long? = null,
) {
  fun fieldLabel(fieldNumber: Int): String? =
    when (fieldNumber) {
      1 -> field1
      2 -> field2
      3 -> field3
      4 -> field4
      5 -> field5
      6 -> field6
      7 -> field7
      8 -> field8
      else -> null
    }
}

@JsonClass(generateAdapter = true)
data class ThingSpeakFeedDto(
  @Json(name = "created_at") val createdAt: String? = null,
  @Json(name = "entry_id") val entryId: Long? = null,
  val field1: String? = null,
  val field2: String? = null,
  val field3: String? = null,
  val field4: String? = null,
  val field5: String? = null,
  val field6: String? = null,
  val field7: String? = null,
  val field8: String? = null,
  val status: String? = null,
) {
  fun fieldValue(fieldNumber: Int): String? =
    when (fieldNumber) {
      1 -> field1
      2 -> field2
      3 -> field3
      4 -> field4
      5 -> field5
      6 -> field6
      7 -> field7
      8 -> field8
      else -> null
    }
}

interface ThingSpeakApi {
  @GET("channels/{channelId}/feeds.json")
  suspend fun getChannelFeeds(
    @Path("channelId") channelId: Long,
    @Query("results") results: Int,
    @Query("api_key") apiKey: String? = null,
    @Query("status") includeStatus: Boolean = true,
  ): ThingSpeakFeedResponse
}
