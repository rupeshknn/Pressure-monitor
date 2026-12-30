package com.example

import com.example.data.MonitorConfig
import com.example.data.ThingSpeakChannelDto
import com.example.data.ThingSpeakFeedDto
import com.example.data.ThingSpeakFeedResponse
import com.example.data.ThingSpeakParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ThingSpeakParserTest {

  @Test
  fun `parseFieldScaled applies 1e8 and custom multipliers accurately`() {
    val result = ThingSpeakParser.parseFieldScaled("2.45e-8", 1e8)
    assertNotNull(result)
    assertEquals(2.45e-8, result!!.first, 1e-15)
    assertEquals(2.45, result.second, 1e-9)

    val customResult = ThingSpeakParser.parseFieldScaled("12.5", 2.0)
    assertNotNull(customResult)
    assertEquals(25.0, customResult!!.second, 1e-9)
  }

  @Test
  fun `parseFieldScaled rejects blank, non-numeric, and zero multiplier`() {
    assertNull(ThingSpeakParser.parseFieldScaled(null))
    assertNull(ThingSpeakParser.parseFieldScaled("   "))
    assertNull(ThingSpeakParser.parseFieldScaled("NaN"))
    assertNull(ThingSpeakParser.parseFieldScaled("abc"))
    assertNull(ThingSpeakParser.parseFieldScaled("5.0", 0.0))
  }

  @Test
  fun `toSnapshot extracts configured field 1-8 and sorts chronologically`() {
    val monitor =
      MonitorConfig(
        id = 7L,
        name = "Backing Pump",
        channelId = 999999L,
        readApiKey = "SECRETKEY123",
        fieldNumber = 3,
        multiplier = 10.0,
        unitLabel = "mTorr",
      )

    val response =
      ThingSpeakFeedResponse(
        channel =
          ThingSpeakChannelDto(
            id = 999999L,
            name = "Lab Rack",
            field1 = "Ignored",
            field3 = "Foreline",
          ),
        feeds =
          listOf(
            ThingSpeakFeedDto(
              createdAt = "2026-11-16T12:05:00Z",
              entryId = 2L,
              field1 = "999",
              field3 = "1.8",
            ),
            ThingSpeakFeedDto(
              createdAt = "2026-11-16T12:02:00Z",
              entryId = 1L,
              field3 = null,
            ),
            ThingSpeakFeedDto(
              createdAt = "2026-11-16T12:00:00Z",
              entryId = 0L,
              field3 = "2.5",
            ),
          ),
      )

    val snapshot = ThingSpeakParser.toSnapshot(response = response, monitor = monitor, fetchedAtMillis = 999L)
    assertEquals(7L, snapshot.monitorId)
    assertEquals(3, snapshot.fieldNumber)
    assertEquals("Foreline", snapshot.fieldLabel)
    assertEquals("mTorr", snapshot.unitLabel)
    assertEquals(2, snapshot.points.size)
    assertEquals(0L, snapshot.points[0].entryId)
    assertEquals(25.0, snapshot.points[0].scaledValue, 1e-9)
    assertEquals(2L, snapshot.points[1].entryId)
    assertEquals(18.0, snapshot.points[1].scaledValue, 1e-9)
    assertEquals(18.0, snapshot.latestPoint!!.scaledValue, 1e-9)

    // Every field that is switched on comes along; the others are left out.
    assertEquals(listOf(1, 3), snapshot.fieldNumbers)
    assertEquals(snapshot, snapshot.forField(3))
    val first = snapshot.forField(1)
    assertEquals("Ignored", first.fieldLabel)
    assertEquals(9990.0, first.latestPoint!!.scaledValue, 1e-9)
    assertEquals(snapshot, snapshot.forField(5))
  }

  @Test
  fun `formatMultiplierCompact formats powers of ten and standard numbers`() {
    assertEquals("1", ThingSpeakParser.formatMultiplierCompact(1.0))
    assertEquals("1e8", ThingSpeakParser.formatMultiplierCompact(1e8))
    assertEquals("1e-5", ThingSpeakParser.formatMultiplierCompact(1e-5))
    assertEquals("2.5", ThingSpeakParser.formatMultiplierCompact(2.5))
  }

  @Test
  fun `formatScaledPressure formats normalized 1-digit scientific notation`() {
    assertEquals("2.45", ThingSpeakParser.formatScaledPressure(2.45))
    assertEquals("4.25×10⁻¹", ThingSpeakParser.formatScaledPressure(0.425))
    assertEquals("1.42×10²", ThingSpeakParser.formatScaledPressure(142.34))
    assertEquals("2.45×10⁻⁸", ThingSpeakParser.formatScaledPressure(2.45e-8))
    assertEquals("0.00", ThingSpeakParser.formatScaledPressure(0.0))
  }
}
