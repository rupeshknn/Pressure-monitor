package com.example

import androidx.compose.ui.text.style.BaselineShift
import com.example.data.AxisTickEngine
import com.example.data.ScientificFormatter
import kotlin.math.log10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScientificFormatterTest {

  @Test
  fun `decompose enforces strictly 1 digit before decimal across all decades and handles edge values`() {
    val uhv = ScientificFormatter.decompose(2.45e-8)
    assertEquals("2.45", uhv.mantissaText)
    assertEquals(-8, uhv.exponent)
    assertEquals("×10⁻⁸ torr", ScientificFormatter.scaleAndUnit(uhv.exponent, "torr"))

    val highVacuum = ScientificFormatter.decompose(3.42e-5)
    assertEquals("3.42", highVacuum.mantissaText)
    assertEquals(-5, highVacuum.exponent)
    assertEquals("×10⁻⁵ torr", ScientificFormatter.scaleAndUnit(highVacuum.exponent, "torr"))

    val atm = ScientificFormatter.decompose(760.0)
    assertEquals("7.60", atm.mantissaText)
    assertEquals(2, atm.exponent)
    assertEquals("×10² torr", ScientificFormatter.scaleAndUnit(atm.exponent, "torr"))

    val unitOrder = ScientificFormatter.decompose(4.15)
    assertEquals("4.15", unitOrder.mantissaText)
    assertEquals(0, unitOrder.exponent)
    assertEquals("torr", ScientificFormatter.scaleAndUnit(unitOrder.exponent, "torr"))

    val zero = ScientificFormatter.decompose(0.0, decimals = 2)
    assertEquals("0.00", zero.mantissaText)
    assertEquals(0, zero.exponent)

    val negative = ScientificFormatter.decompose(-2.45e-8, decimals = 2)
    assertEquals("-2.45", negative.mantissaText)
    assertEquals(-8, negative.exponent)

    // Non-finite inputs must return em-dash placeholder
    assertEquals("—", ScientificFormatter.decompose(Double.NaN).mantissaText)
    assertEquals("—", ScientificFormatter.decompose(Double.POSITIVE_INFINITY).mantissaText)
    assertEquals("—", ScientificFormatter.formatCompact(Double.NEGATIVE_INFINITY, "torr"))
    assertEquals("—", ScientificFormatter.annotatedCompact(Double.NaN, "torr").text)

    // Rounding rollover: 9.996e-8 -> 1.00 x 10^-7, never 10.00 x 10^-8!
    val rollover = ScientificFormatter.decompose(9.996e-8, decimals = 2)
    assertEquals("1.00", rollover.mantissaText)
    assertEquals(-7, rollover.exponent)
  }

  @Test
  fun `annotated helpers apply true BaselineShift Superscript spans`() {
    val scale = ScientificFormatter.annotatedScaleAndUnit(-8, "torr")
    assertEquals("×10-8 torr", scale.text)
    assertTrue(
      "Expected Superscript span on exponent",
      scale.spanStyles.any { it.item.baselineShift == BaselineShift.Superscript },
    )

    val compact = ScientificFormatter.annotatedCompact(2.45e-8, "torr")
    assertEquals("2.45×10-8 torr", compact.text)
    assertTrue(compact.spanStyles.any { it.item.baselineShift == BaselineShift.Superscript })
  }

  @Test
  fun `linear Y ticks show dynamic top power-of-10 scale and unique plateau decimals without negatives`() {
    val uhvTicks =
      AxisTickEngine.computeLinearYTicks(
        yMin = 0.0,
        yMax = 3.6e-8,
        unitLabel = "torr",
        allowNegativeY = false,
      )
    assertEquals("×10⁻⁸ torr", uhvTicks.topScaleHeader)
    assertEquals("×10-8 torr", uhvTicks.annotatedTopScaleHeader.text)
    assertTrue(uhvTicks.majorTicks.all { it.coordinate >= 0.0 })
    assertTrue(uhvTicks.majorTicks.size >= 3)

    val highTicks =
      AxisTickEngine.computeLinearYTicks(
        yMin = 1.0e-5,
        yMax = 8.5e-5,
        unitLabel = "torr",
        allowNegativeY = false,
      )
    assertEquals("×10⁻⁵ torr", highTicks.topScaleHeader)
    assertTrue(highTicks.majorTicks.all { it.coordinate >= 0.0 })

    // Tight flat plateau: must use dynamic 0-4 decimals so tick labels never duplicate!
    val plateauTicks =
      AxisTickEngine.computeLinearYTicks(
        yMin = 2.410e-8,
        yMax = 2.415e-8,
        unitLabel = "torr",
        allowNegativeY = false,
      )
    val labels = plateauTicks.majorTicks.map { it.label }
    assertTrue("Expected at least 3 ticks on plateau, got $labels", labels.size >= 3)
    assertEquals("Tight plateau must never emit duplicate tick labels: $labels", labels.size, labels.toSet().size)
  }

  @Test
  fun `log Y ticks hide top scale header, frame full decades cleanly, cover sub-decades without blank halves, and fall back to nice linear steps`() {
    val multiDecade =
      AxisTickEngine.computeLogYTicks(
        logMin = -9.2,
        logMax = -5.8,
        unitLabel = "torr",
      )
    assertEquals("Log Y must hide top scale header", "", multiDecade.topScaleHeader)
    assertEquals(listOf("10⁻⁹", "10⁻⁸", "10⁻⁷", "10⁻⁶"), multiDecade.majorTicks.map { it.label })
    assertTrue("Expected logarithmic 2..9 minor gridlines", multiDecade.minorGridCoordinates.size >= 16)

    // Single full decade [-8.0, -7.0]: must label both powers of 10 plus 2x and 5x!
    val singleDecade =
      AxisTickEngine.computeLogYTicks(
        logMin = -8.0,
        logMax = -7.0,
        unitLabel = "torr",
      )
    assertEquals(
      listOf("10⁻⁸", "2×10⁻⁸", "5×10⁻⁸", "10⁻⁷"),
      singleDecade.majorTicks.map { it.label },
    )
    assertEquals(6, singleDecade.minorGridCoordinates.size)

    // Zoomed sub-decade [2.2e-8, 9.5e-8]: must label upper half too (not just 3x and 5x!)
    val screenshotRange =
      AxisTickEngine.computeLogYTicks(
        logMin = log10(2.2e-8),
        logMax = log10(9.5e-8),
        unitLabel = "torr",
      )
    val subLabels = screenshotRange.majorTicks.map { it.label }
    assertEquals(listOf("3×10⁻⁸", "5×10⁻⁸", "7×10⁻⁸"), subLabels)
    assertEquals(4, screenshotRange.minorGridCoordinates.size)

    // Tight UHV Auto-Y band [4.07e-8, 4.73e-8]: clean 4.2, 4.4, 4.6 x 10^-8 ticks
    val tightBand =
      AxisTickEngine.computeLogYTicks(
        logMin = log10(4.07e-8),
        logMax = log10(4.73e-8),
        unitLabel = "torr",
      )
    assertEquals(listOf("4.2×10⁻⁸", "4.4×10⁻⁸", "4.6×10⁻⁸"), tightBand.majorTicks.map { it.label })

    // Narrow band [4.07e-8, 4.58e-8]: steps down cleanly so >= 3 ticks cover the axis
    val narrowBand =
      AxisTickEngine.computeLogYTicks(
        logMin = log10(4.07e-8),
        logMax = log10(4.58e-8),
        unitLabel = "torr",
      )
    assertTrue("Expected >= 3 ticks on [4.07e-8, 4.58e-8], got ${narrowBand.majorTicks}", narrowBand.majorTicks.size >= 3)

    // Tight band crossing 10^-7: each tick keeps 1-digit mantissa and exact 10^-7 power
    val crossingDecade =
      AxisTickEngine.computeLogYTicks(
        logMin = log10(9.2e-8),
        logMax = log10(1.08e-7),
        unitLabel = "torr",
      )
    assertEquals(listOf("9.5×10⁻⁸", "10⁻⁷", "1.05×10⁻⁷"), crossingDecade.majorTicks.map { it.label })

    // Deep zoom inside [2.1e-8, 2.4e-8] where integer multipliers yield < 3 labels:
    // must fall back to nice linear physical sub-steps positioned at log10(v)!
    val deepMin = log10(2.1e-8)
    val deepMax = log10(2.4e-8)
    val deepZoom = AxisTickEngine.computeLogYTicks(logMin = deepMin, logMax = deepMax, unitLabel = "torr")
    assertTrue("Deep log zoom must produce >= 2 nice linear sub-step ticks, got ${deepZoom.majorTicks}", deepZoom.majorTicks.size >= 2)
    assertTrue(deepZoom.majorTicks.all { it.coordinate in (deepMin - 1e-6)..(deepMax + 1e-6) })
    assertEquals(deepZoom.majorTicks.size, deepZoom.majorTicks.map { it.label }.toSet().size)
  }
}
