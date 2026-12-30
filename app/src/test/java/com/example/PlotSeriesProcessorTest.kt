package com.example

import com.example.data.AxisTickEngine
import com.example.data.DataViewport
import com.example.data.PinchAxisMode
import com.example.data.PlotSeriesProcessor
import com.example.data.PressurePoint
import com.example.data.YAxisMode
import kotlin.math.abs
import kotlin.math.log10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlotSeriesProcessorTest {

  private fun samplePressureSeries(): List<PressurePoint> =
    listOf(
      PressurePoint(1, 1_700_000_000_000L, 1.5e-8, 1.5e-8),
      PressurePoint(2, 1_700_000_060_000L, 2.2e-8, 2.2e-8),
      PressurePoint(3, 1_700_000_120_000L, 3.8e-8, 3.8e-8),
      PressurePoint(4, 1_700_000_180_000L, 2.0e-8, 2.0e-8),
      PressurePoint(5, 1_700_000_240_000L, 1.2e-8, 1.2e-8),
    )

  @Test
  fun `movingAverage uses symmetric 1-3-5 boundary windows for zero edge phase lag`() {
    val points =
      listOf(
        PressurePoint(1, 0L, 1.0, 1.0),
        PressurePoint(2, 15_000L, 2.0, 2.0),
        PressurePoint(3, 30_000L, 6.0, 6.0),
        PressurePoint(4, 45_000L, 2.0, 2.0),
        PressurePoint(5, 60_000L, 1.0, 1.0),
      )

    val smoothed = PlotSeriesProcessor.movingAverage(points, windowSize = 5)
    assertEquals(5, smoothed.size)
    // Index 0 -> radius 0 (1 pt): exact boundary value 1.0
    assertEquals(1.0, smoothed[0].scaledValue, 1e-9)
    // Index 1 -> radius 1 (3 pts: 1, 2, 6): avg 3.0
    assertEquals(3.0, smoothed[1].scaledValue, 1e-9)
    // Index 2 -> radius 2 (5 pts: 1, 2, 6, 2, 1): avg 2.4
    assertEquals(2.4, smoothed[2].scaledValue, 1e-9)
    // Index 3 -> radius 1 (3 pts: 6, 2, 1): avg 3.0
    assertEquals(3.0, smoothed[3].scaledValue, 1e-9)
    // Index 4 -> radius 0 (1 pt): exact boundary value 1.0
    assertEquals(1.0, smoothed[4].scaledValue, 1e-9)
  }

  @Test
  fun `gap splitter floors medianIntervalMs at 1s and breaks offline gaps without bridging`() {
    val burst =
      listOf(
        PressurePoint(1, 0L, 1.0e-8, 1.0e-8),
        PressurePoint(2, 200L, 2.0e-8, 2.0e-8),
        PressurePoint(3, 400L, 3.0e-8, 3.0e-8),
      )
    assertEquals(1_000L, PlotSeriesProcessor.computeMedianIntervalMs(burst))

    val withOutage =
      listOf(
        PressurePoint(1, 0L, 1.0e-8, 1.0e-8),
        PressurePoint(2, 15_000L, 1.2e-8, 1.2e-8),
        // 30 minute offline gap (> max(5*15s, 10m))
        PressurePoint(3, 15_000L + 30L * 60_000L, 4.0e-8, 4.0e-8),
        PressurePoint(4, 30_000L + 30L * 60_000L, 4.2e-8, 4.2e-8),
      )
    val segments = PlotSeriesProcessor.splitContiguousSegments(withOutage)
    assertEquals(2, segments.size)
    assertEquals(2, segments[0].size)
    assertEquals(2, segments[1].size)
  }

  @Test
  fun `effectiveLog filters non-positive samples before MA-5 only in Log Pressure, never in Derivative`() {
    val withZeroSentinel =
      listOf(
        PressurePoint(1, 0L, 2.0e-8, 2.0e-8),
        PressurePoint(2, 15_000L, 2.0e-8, 2.0e-8),
        PressurePoint(3, 30_000L, 0.0, 0.0), // invalid zero sentinel in Log Y
        PressurePoint(4, 45_000L, 4.0e-8, 4.0e-8),
        PressurePoint(5, 60_000L, 4.0e-8, 4.0e-8),
      )

    // Active Log Y Pressure: zero sentinel must break segment BEFORE MA-5 so neighbors stay pure
    val logSegments =
      PlotSeriesProcessor.processSegments(
        points = withZeroSentinel,
        showDerivative = false,
        smooth = true,
        isLogScale = true,
      )
    assertEquals(2, logSegments.size)
    assertEquals(2, logSegments[0].size)
    assertEquals(2, logSegments[1].size)
    assertEquals(2.0e-8, logSegments[0][1].scaledValue, 1e-15)
    assertEquals(4.0e-8, logSegments[1][0].scaledValue, 1e-15)

    // Derivative with raw isLogScale = true: effectiveLog is false so zero reading is NOT dropped!
    val derivWithLogFlag =
      PlotSeriesProcessor.processSegments(
        points = withZeroSentinel,
        showDerivative = true,
        smooth = false,
        isLogScale = true,
      )
    assertEquals(1, derivWithLogFlag.size)
    assertEquals(5, derivWithLogFlag[0].size)
  }

  @Test
  fun `derivativePerSecond handles non-uniform timestamps, skips 1-pt segments, and guards dt below 1000ms`() {
    // Non-uniform ramp with constant slope = 2.0 /s
    val ramp =
      listOf(
        PressurePoint(1, 0L, 5.0, 5.0),
        PressurePoint(2, 5_000L, 15.0, 15.0),
        PressurePoint(3, 20_000L, 45.0, 45.0),
        PressurePoint(4, 30_000L, 65.0, 65.0),
      )
    val deriv = PlotSeriesProcessor.derivativePerSecond(ramp)
    assertEquals(4, deriv.size)
    deriv.forEach { pt -> assertEquals(2.0, pt.scaledValue, 1e-9) }

    // 1-point segment must be skipped cleanly
    val singlePt = listOf(PressurePoint(1, 0L, 2.0e-8, 2.0e-8))
    assertTrue(PlotSeriesProcessor.derivativePerSecond(singlePt).isEmpty())

    // Burst with dt < 1000ms must be skipped so division-by-zero spikes never appear
    val subSecondBurst =
      listOf(
        PressurePoint(1, 0L, 1.0, 1.0),
        PressurePoint(2, 200L, 100.0, 100.0),
        PressurePoint(3, 400L, 1.0, 1.0),
      )
    assertTrue(PlotSeriesProcessor.derivativePerSecond(subSecondBurst).isEmpty())
  }

  @Test
  fun `process applies smooth prior to derivative when both enabled`() {
    val noisy =
      listOf(
        PressurePoint(1, 0L, 0.0, 0.0),
        PressurePoint(2, 10_000L, 5.0, 5.0),
        PressurePoint(3, 20_000L, 0.0, 0.0),
        PressurePoint(4, 30_000L, 5.0, 5.0),
        PressurePoint(5, 40_000L, 0.0, 0.0),
      )

    val rawDeriv = PlotSeriesProcessor.process(noisy, showDerivative = true, smooth = false)
    val smoothDeriv = PlotSeriesProcessor.process(noisy, showDerivative = true, smooth = true)

    val rawPeak = rawDeriv.maxOf { abs(it.scaledValue) }
    val smoothPeak = smoothDeriv.maxOf { abs(it.scaledValue) }
    assertTrue("Smoothed derivative peak should be smaller than unsmoothed", smoothPeak < rawPeak)
  }

  @Test
  fun `DataViewport enforces YAxisMode clamps, 1-point +-30s pad, and no empty future`() {
    // Single-point feed pads +-30s around timestamp
    val onePoint = listOf(PressurePoint(1, 1_700_000_000_000L, 2.5e-8, 2.5e-8))
    val onePtVp = DataViewport.fitToData(onePoint, YAxisMode.LINEAR_PRESSURE)
    assertEquals(1_700_000_000_000L - 30_000L, onePtVp.xMinMillis)
    assertEquals(1_700_000_000_000L + 30_000L, onePtVp.xMaxMillis)
    assertTrue(onePtVp.yMinDisplay >= 0.0)

    val pts = samplePressureSeries()
    val dataMin = pts.first().timestampMillis
    val dataMax = pts.last().timestampMillis
    val initial = DataViewport.fitToData(pts, YAxisMode.LINEAR_PRESSURE)
    assertTrue(initial.isAtDefault(dataMin, dataMax))
    assertTrue(initial.yMinDisplay >= 0.0)

    // Zoom X 2x at center -> X span halves cleanly
    val zoomedX =
      initial.zoomAt(
        scaleX = 2.0,
        scaleY = 1.0,
        focusXFraction = 0.5,
        focusYFraction = 0.5,
        dataMinMillis = dataMin,
        dataMaxMillis = dataMax,
        points = pts,
      )
    assertFalse(zoomedX.isAtDefault(dataMin, dataMax))
    assertEquals((dataMax - dataMin) / 2L, zoomedX.xSpanMillis)

    // Zoom X 0.5x back out -> X span expands cleanly back to full range
    val zoomedBackOutX =
      zoomedX.zoomAt(
        scaleX = 0.5,
        scaleY = 1.0,
        focusXFraction = 0.5,
        focusYFraction = 0.5,
        dataMinMillis = dataMin,
        dataMaxMillis = dataMax,
        points = pts,
      )
    assertEquals(dataMax - dataMin, zoomedBackOutX.xSpanMillis)
    assertTrue(zoomedBackOutX.isAtDefault(dataMin, dataMax))

    // Aggressive left drag must clamp strictly at dataMax (no empty future)
    val pannedFuture =
      zoomedX.panByPixels(
        deltaXPx = -2000f,
        deltaYPx = 0f,
        widthPx = 400f,
        heightPx = 300f,
        dataMinMillis = dataMin,
        dataMaxMillis = dataMax,
        points = pts,
      )
    assertEquals(dataMax, pannedFuture.xMaxMillis)

    // Manual Y zoom out + downward pan must NEVER go below 0 in LINEAR_PRESSURE
    val zoomedOutY =
      initial.zoomAt(
        scaleX = 1.0,
        scaleY = 0.25,
        focusXFraction = 0.5,
        focusYFraction = 0.5,
        dataMinMillis = dataMin,
        dataMaxMillis = dataMax,
        points = pts,
      )
    assertFalse(zoomedOutY.autoY)
    assertTrue(zoomedOutY.yMinDisplay >= 0.0)

    val pannedDownY =
      zoomedOutY.panByPixels(
        deltaXPx = 0f,
        deltaYPx = -2000f,
        widthPx = 400f,
        heightPx = 300f,
        dataMinMillis = dataMin,
        dataMaxMillis = dataMax,
        points = pts,
      )
    assertEquals(0.0, pannedDownY.yMinDisplay, 1e-18)

    // Log pressure bounds clamp strictly to [-15.0, 6.0]
    val extremeLog =
      DataViewport(
        xMinMillis = dataMin,
        xMaxMillis = dataMax,
        yMinDisplay = -14.5,
        yMaxDisplay = -10.0,
        yMode = YAxisMode.LOG_PRESSURE,
        autoY = false,
      ).panByPixels(
        deltaXPx = 0f,
        deltaYPx = -5000f,
        widthPx = 400f,
        heightPx = 300f,
        dataMinMillis = dataMin,
        dataMaxMillis = dataMax,
        points = pts,
      )
    assertTrue(extremeLog.yMinDisplay >= DataViewport.MIN_LOG_EXPONENT)
    assertTrue(extremeLog.yMaxDisplay <= DataViewport.MAX_LOG_EXPONENT)
  }

  @Test
  fun `DataViewport handles Linear-to-Log yMin=0 conversion, Derivative save-restore, and live-edge vs historical pin`() {
    val pts = samplePressureSeries()
    val dataMin = pts.first().timestampMillis
    val dataMax = pts.last().timestampMillis

    // Manual linear viewport with yMinDisplay = 0.0 -> toLogSpace uses log10(minPositiveVisible) - 0.2
    val manualLinear =
      DataViewport(
        xMinMillis = dataMin + 60_000L,
        xMaxMillis = dataMax,
        yMinDisplay = 0.0,
        yMaxDisplay = 5.0e-8,
        yMode = YAxisMode.LINEAR_PRESSURE,
        autoY = false,
      )
    val inLog = manualLinear.toLogSpace(pts)
    assertEquals(YAxisMode.LOG_PRESSURE, inLog.yMode)
    assertEquals(manualLinear.xMinMillis, inLog.xMinMillis)
    assertEquals(manualLinear.xMaxMillis, inLog.xMaxMillis)
    assertEquals(log10(1.2e-8) - 0.2, inLog.yMinDisplay, 1e-6)
    assertEquals(log10(5.0e-8), inLog.yMaxDisplay, 1e-6)

    // Enter Derivative from manual Log Y -> fits derivative Y inside exact zoomed X -> exit restores manual Log Y!
    val derivPts = PlotSeriesProcessor.derivativePerSecond(pts)
    val (inDeriv, saved) = inLog.enterDerivative(derivPts)
    assertEquals(YAxisMode.LINEAR_DERIVATIVE, inDeriv.yMode)
    assertEquals(inLog.xMinMillis, inDeriv.xMinMillis)
    assertEquals(inLog.xMaxMillis, inDeriv.xMaxMillis)
    assertTrue(saved.wasLog)
    assertFalse(saved.wasAutoY)

    val restored = inDeriv.exitDerivative(pts, saved)
    assertEquals(YAxisMode.LOG_PRESSURE, restored.yMode)
    assertEquals(inLog.yMinDisplay, restored.yMinDisplay, 1e-9)
    assertEquals(inLog.yMaxDisplay, restored.yMaxDisplay, 1e-9)
    assertFalse(restored.autoY)

    // Live-edge 2% follow vs historical pan pin when new sample arrives
    val extendedPts = pts + PressurePoint(6, dataMax + 60_000L, 1.8e-8, 1.8e-8)
    val parkedAtLive =
      DataViewport(
        xMinMillis = dataMin + 60_000L,
        xMaxMillis = dataMax - 1_000L, // span 179s >= minXSpan (120s), within 2% (3.58s) of live edge
        yMinDisplay = 0.0,
        yMaxDisplay = 5.0e-8,
        yMode = YAxisMode.LINEAR_PRESSURE,
        autoY = false,
      )
    val followed = parkedAtLive.reconcileWithData(extendedPts, dataMin, dataMax)
    assertEquals(parkedAtLive.xMaxMillis + 60_000L, followed.xMaxMillis)

    val historicalPan =
      DataViewport(
        xMinMillis = dataMin,
        xMaxMillis = dataMin + 120_000L, // 120s behind live edge
        yMinDisplay = 0.0,
        yMaxDisplay = 5.0e-8,
        yMode = YAxisMode.LINEAR_PRESSURE,
        autoY = false,
      )
    val pinned = historicalPan.reconcileWithData(extendedPts, dataMin, dataMax)
    assertEquals(historicalPan.xMinMillis, pinned.xMinMillis)
    assertEquals(historicalPan.xMaxMillis, pinned.xMaxMillis)
  }

  @Test
  fun `Auto-Y in Log mode frames min-to-max across ~90 percent of plot area for tight and wide ranges`() {
    val stableUhv =
      listOf(
        PressurePoint(1, 0L, 4.1e-8, 4.1e-8),
        PressurePoint(2, 60_000L, 4.4e-8, 4.4e-8),
        PressurePoint(3, 120_000L, 4.7e-8, 4.7e-8),
      )
    val tightVp = DataViewport.fitToData(stableUhv, YAxisMode.LOG_PRESSURE)
    val tightDataSpan = log10(4.7e-8) - log10(4.1e-8)
    val tightFillFraction = tightDataSpan / tightVp.ySpanDisplay
    assertTrue("Expected tight log fill ~90%+, got $tightFillFraction", tightFillFraction in 0.89..0.93)

    val multiDecade =
      listOf(
        PressurePoint(1, 0L, 2.0e-8, 2.0e-8),
        PressurePoint(2, 60_000L, 8.0e-6, 8.0e-6),
      )
    val wideVp = DataViewport.fitToData(multiDecade, YAxisMode.LOG_PRESSURE)
    val wideDataSpan = log10(8.0e-6) - log10(2.0e-8)
    val wideFillFraction = wideDataSpan / wideVp.ySpanDisplay
    assertTrue("Expected wide log fill ~90%+, got $wideFillFraction", wideFillFraction in 0.89..0.93)
  }

  @Test
  fun `classifyPinchAxis and computeTimeTicks work cleanly`() {
    assertEquals(PinchAxisMode.X_ONLY, DataViewport.classifyPinchAxis(dxPx = 200f, dyPx = 20f))
    assertEquals(PinchAxisMode.Y_ONLY, DataViewport.classifyPinchAxis(dxPx = 25f, dyPx = 220f))
    assertEquals(PinchAxisMode.BOTH, DataViewport.classifyPinchAxis(dxPx = 140f, dyPx = 140f))

    val start = 1_700_000_000_000L
    val end = start + 4L * 60L * 60L * 1000L
    val ticks = AxisTickEngine.computeTimeTicks(start, end, targetCount = 4)
    assertTrue(ticks.isNotEmpty())
    assertTrue(ticks.all { it.timestampMillis in start..end })
  }
}
