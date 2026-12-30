package com.example.data

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

enum class PinchAxisMode {
  UNDECIDED,
  X_ONLY,
  Y_ONLY,
  BOTH,
}

enum class YAxisMode {
  LINEAR_PRESSURE,
  LOG_PRESSURE,
  LINEAR_DERIVATIVE,
}

data class SavedPressureYState(
  val yMinDisplay: Double,
  val yMaxDisplay: Double,
  val wasLog: Boolean,
  val wasAutoY: Boolean,
)

data class VisibleRangeStats(
  val min: Double,
  val avg: Double,
  val max: Double,
  val count: Int,
)

/**
 * True physical data-space viewport driven by explicit [YAxisMode]:
 * - X bounds are epoch timestamps in milliseconds, strictly clamped to the dataset's valid range
 *   so the user can never pan into an empty future or empty past. Single-point feeds pad ±30s.
 * - [yMinDisplay]/[yMaxDisplay] are in display space: linear physical units for LINEAR_PRESSURE
 *   and LINEAR_DERIVATIVE, or log10(pressure) for LOG_PRESSURE.
 * - LINEAR_PRESSURE strictly enforces yMinDisplay >= 0.0 (never negative pressure).
 * - LOG_PRESSURE allows negative exponents within [-15.0, 6.0] (1e-15 to 1e6 torr).
 * - LINEAR_DERIVATIVE allows signed rates (pump-down and rise slopes).
 */
data class DataViewport(
  val xMinMillis: Long,
  val xMaxMillis: Long,
  val yMinDisplay: Double,
  val yMaxDisplay: Double,
  val yMode: YAxisMode = YAxisMode.LINEAR_PRESSURE,
  val autoY: Boolean = true,
  val isInitialized: Boolean = true,
) {
  val isLogScale: Boolean
    get() = yMode == YAxisMode.LOG_PRESSURE

  val allowNegativeY: Boolean
    get() = yMode != YAxisMode.LINEAR_PRESSURE

  val xSpanMillis: Long
    get() = (xMaxMillis - xMinMillis).coerceAtLeast(1L)

  val ySpanDisplay: Double
    get() = (yMaxDisplay - yMinDisplay).coerceAtLeast(MIN_LINEAR_SPAN_FLOOR)

  fun isAtDefault(dataMinMillis: Long, dataMaxMillis: Long): Boolean {
    if (!autoY) return false
    val (effMin, effMax) = effectiveXBounds(dataMinMillis, dataMaxMillis)
    val tolerance = max(1_000L, ((effMax - effMin) * 0.005).toLong())
    return xMinMillis <= effMin + tolerance && xMaxMillis >= effMax - tolerance
  }

  fun panByPixels(
    deltaXPx: Float,
    deltaYPx: Float,
    widthPx: Float,
    heightPx: Float,
    dataMinMillis: Long,
    dataMaxMillis: Long,
    points: List<PressurePoint>,
    medianIntervalMs: Long = PlotSeriesProcessor.computeMedianIntervalMs(points),
  ): DataViewport {
    val safeW = widthPx.coerceAtLeast(1f).toDouble()
    val safeH = heightPx.coerceAtLeast(1f).toDouble()
    val (effMin, effMax) = effectiveXBounds(dataMinMillis, dataMaxMillis)

    val shiftXMillis = (-(deltaXPx.toDouble() / safeW) * xSpanMillis.toDouble()).roundToLong()
    val (clampedXMin, clampedXMax) =
      clampXRange(
        desiredMin = xMinMillis + shiftXMillis,
        desiredMax = xMaxMillis + shiftXMillis,
        dataMinMillis = effMin,
        dataMaxMillis = effMax,
        medianIntervalMs = medianIntervalMs,
      )

    if (autoY) {
      val (fittedYMin, fittedYMax) =
        computeAutoYBounds(
          points = points,
          xMinMillis = clampedXMin,
          xMaxMillis = clampedXMax,
          yMode = yMode,
        )
      return copy(
        xMinMillis = clampedXMin,
        xMaxMillis = clampedXMax,
        yMinDisplay = fittedYMin,
        yMaxDisplay = fittedYMax,
        autoY = true,
      )
    }

    val spanY = ySpanDisplay
    val shiftY = (deltaYPx.toDouble() / safeH) * spanY
    var nextYMin = yMinDisplay + shiftY
    var nextYMax = yMaxDisplay + shiftY

    when (yMode) {
      YAxisMode.LINEAR_PRESSURE -> {
        if (nextYMin < 0.0) {
          nextYMin = 0.0
          nextYMax = spanY
        }
      }
      YAxisMode.LOG_PRESSURE -> {
        if (nextYMin < MIN_LOG_EXPONENT) {
          nextYMin = MIN_LOG_EXPONENT
          nextYMax = min(MAX_LOG_EXPONENT, MIN_LOG_EXPONENT + spanY)
        } else if (nextYMax > MAX_LOG_EXPONENT) {
          nextYMax = MAX_LOG_EXPONENT
          nextYMin = max(MIN_LOG_EXPONENT, MAX_LOG_EXPONENT - spanY)
        }
      }
      YAxisMode.LINEAR_DERIVATIVE -> Unit
    }

    return copy(
      xMinMillis = clampedXMin,
      xMaxMillis = clampedXMax,
      yMinDisplay = nextYMin,
      yMaxDisplay = nextYMax,
      autoY = false,
    )
  }

  fun zoomAt(
    scaleX: Double,
    scaleY: Double,
    focusXFraction: Double,
    focusYFraction: Double,
    dataMinMillis: Long,
    dataMaxMillis: Long,
    points: List<PressurePoint>,
    medianIntervalMs: Long = PlotSeriesProcessor.computeMedianIntervalMs(points),
  ): DataViewport {
    val clampedFocusX = focusXFraction.coerceIn(0.0, 1.0)
    // Screen Y=0 is top, Y=1 is bottom -> data Y fraction from bottom is (1 - focusY)
    val focusDataYFromBottom = 1.0 - focusYFraction.coerceIn(0.0, 1.0)

    val safeScaleX = scaleX.coerceIn(0.2, 5.0)
    val safeScaleY = scaleY.coerceIn(0.2, 5.0)
    val isZoomingX = abs(safeScaleX - 1.0) > 1e-4
    val isZoomingY = abs(safeScaleY - 1.0) > 1e-4

    val (effMin, effMax) = effectiveXBounds(dataMinMillis, dataMaxMillis)
    val fullXSpan = (effMax - effMin).coerceAtLeast(1L)
    val minXSpan = min(minXSpanMillis(medianIntervalMs), fullXSpan)

    val (nextXMin, nextXMax) =
      if (isZoomingX) {
        val anchorX = xMinMillis + clampedFocusX * xSpanMillis
        val desiredSpan =
          (xSpanMillis.toDouble() / safeScaleX).roundToLong().coerceIn(minXSpan, fullXSpan)
        val rawMin = (anchorX - clampedFocusX * desiredSpan).roundToLong()
        clampXRange(
          desiredMin = rawMin,
          desiredMax = rawMin + desiredSpan,
          dataMinMillis = effMin,
          dataMaxMillis = effMax,
          medianIntervalMs = medianIntervalMs,
        )
      } else {
        xMinMillis to xMaxMillis
      }

    // Manual Y zoom immediately takes control from Auto-Y
    val nextAutoY = if (isZoomingY) false else autoY

    if (nextAutoY) {
      val (fittedYMin, fittedYMax) =
        computeAutoYBounds(
          points = points,
          xMinMillis = nextXMin,
          xMaxMillis = nextXMax,
          yMode = yMode,
        )
      return copy(
        xMinMillis = nextXMin,
        xMaxMillis = nextXMax,
        yMinDisplay = fittedYMin,
        yMaxDisplay = fittedYMax,
        autoY = true,
      )
    }

    if (!isZoomingY) {
      return copy(
        xMinMillis = nextXMin,
        xMaxMillis = nextXMax,
        autoY = false,
      )
    }

    val minYSpan =
      if (yMode == YAxisMode.LOG_PRESSURE) {
        MIN_LOG_SPAN
      } else {
        minLinearYSpan(yMinDisplay, yMaxDisplay)
      }
    val maxYSpan = if (yMode == YAxisMode.LOG_PRESSURE) MAX_LOG_SPAN else MAX_LINEAR_SPAN
    val anchorY = yMinDisplay + focusDataYFromBottom * ySpanDisplay
    val nextYSpan = (ySpanDisplay / safeScaleY).coerceIn(minYSpan, maxYSpan)
    var nextYMin = anchorY - focusDataYFromBottom * nextYSpan
    var nextYMax = nextYMin + nextYSpan

    when (yMode) {
      YAxisMode.LINEAR_PRESSURE -> {
        if (nextYMin < 0.0) {
          nextYMin = 0.0
          nextYMax = max(nextYMax, minLinearYSpan(0.0, max(nextYMax, yMaxDisplay)))
        }
      }
      YAxisMode.LOG_PRESSURE -> {
        if (nextYMin < MIN_LOG_EXPONENT) {
          nextYMin = MIN_LOG_EXPONENT
          nextYMax = (nextYMin + nextYSpan).coerceAtMost(MAX_LOG_EXPONENT)
        }
        if (nextYMax > MAX_LOG_EXPONENT) {
          nextYMax = MAX_LOG_EXPONENT
          nextYMin = (nextYMax - nextYSpan).coerceAtLeast(MIN_LOG_EXPONENT)
        }
        nextYMin = nextYMin.coerceIn(MIN_LOG_EXPONENT, MAX_LOG_EXPONENT - MIN_LOG_SPAN)
        nextYMax = nextYMax.coerceIn(nextYMin + MIN_LOG_SPAN, MAX_LOG_EXPONENT)
      }
      YAxisMode.LINEAR_DERIVATIVE -> Unit
    }

    return copy(
      xMinMillis = nextXMin,
      xMaxMillis = nextXMax,
      yMinDisplay = nextYMin,
      yMaxDisplay = nextYMax,
      autoY = false,
    )
  }

  fun withAutoY(
    enabled: Boolean,
    points: List<PressurePoint>,
  ): DataViewport {
    if (!enabled) return copy(autoY = false)
    val (fittedMin, fittedMax) =
      computeAutoYBounds(
        points = points,
        xMinMillis = xMinMillis,
        xMaxMillis = xMaxMillis,
        yMode = yMode,
      )
    return copy(
      yMinDisplay = fittedMin,
      yMaxDisplay = fittedMax,
      autoY = true,
    )
  }

  /**
   * Preserves the exact X time range while seamlessly transforming Y bounds from linear
   * pressure space into log10 space. If [yMinDisplay] <= 0 in manual mode, derives the lower
   * bound from log10(minPositiveVisible) - 0.2 (or defaults to [-10.0, -6.0] if no positive
   * visible samples exist).
   */
  fun toLogSpace(points: List<PressurePoint>): DataViewport {
    if (yMode == YAxisMode.LOG_PRESSURE) return this
    if (autoY) {
      val (logMin, logMax) =
        computeAutoYBounds(
          points = points,
          xMinMillis = xMinMillis,
          xMaxMillis = xMaxMillis,
          yMode = YAxisMode.LOG_PRESSURE,
        )
      return copy(
        yMinDisplay = logMin,
        yMaxDisplay = logMax,
        yMode = YAxisMode.LOG_PRESSURE,
        autoY = true,
      )
    }

    val visiblePositives =
      visiblePointsWithNeighbors(points, xMinMillis, xMaxMillis)
        .mapNotNull { pt -> pt.scaledValue.takeIf { it > 0.0 && it.isFinite() } }

    if (visiblePositives.isEmpty()) {
      val hasPositiveManualBounds = yMinDisplay > 0.0 && yMaxDisplay > yMinDisplay && yMaxDisplay.isFinite()
      if (!hasPositiveManualBounds) {
        return copy(
          yMinDisplay = DEFAULT_EMPTY_LOG_MIN,
          yMaxDisplay = DEFAULT_EMPTY_LOG_MAX,
          yMode = YAxisMode.LOG_PRESSURE,
          autoY = false,
        )
      }
    }

    val minPositiveVisible = visiblePositives.minOrNull()
    val maxPositiveVisible = visiblePositives.maxOrNull()

    val logMax =
      if (yMaxDisplay > 0.0 && yMaxDisplay.isFinite()) {
        log10(yMaxDisplay).coerceIn(MIN_LOG_EXPONENT + MIN_LOG_SPAN, MAX_LOG_EXPONENT)
      } else if (maxPositiveVisible != null) {
        (log10(maxPositiveVisible) + 0.25).coerceIn(MIN_LOG_EXPONENT + MIN_LOG_SPAN, MAX_LOG_EXPONENT)
      } else {
        DEFAULT_EMPTY_LOG_MAX
      }

    val logMin =
      if (yMinDisplay > 0.0 && yMinDisplay.isFinite()) {
        log10(yMinDisplay).coerceIn(MIN_LOG_EXPONENT, logMax - MIN_LOG_SPAN)
      } else if (minPositiveVisible != null) {
        (log10(minPositiveVisible) - 0.2).coerceIn(MIN_LOG_EXPONENT, logMax - MIN_LOG_SPAN)
      } else {
        min(DEFAULT_EMPTY_LOG_MIN, logMax - MIN_LOG_SPAN).coerceAtLeast(MIN_LOG_EXPONENT)
      }

    return copy(
      yMinDisplay = logMin,
      yMaxDisplay = max(logMax, logMin + MIN_LOG_SPAN),
      yMode = YAxisMode.LOG_PRESSURE,
      autoY = false,
    )
  }

  /**
   * Preserves the exact X time range while seamlessly transforming Y bounds from log10 space
   * back to linear pressure space (clamping yMinDisplay >= 0.0).
   */
  fun toLinearSpace(points: List<PressurePoint>): DataViewport {
    if (yMode == YAxisMode.LINEAR_PRESSURE) return this
    if (autoY) {
      val (linMin, linMax) =
        computeAutoYBounds(
          points = points,
          xMinMillis = xMinMillis,
          xMaxMillis = xMaxMillis,
          yMode = YAxisMode.LINEAR_PRESSURE,
        )
      return copy(
        yMinDisplay = linMin,
        yMaxDisplay = linMax,
        yMode = YAxisMode.LINEAR_PRESSURE,
        autoY = true,
      )
    }

    val safeLogMin = yMinDisplay.coerceIn(MIN_LOG_EXPONENT, MAX_LOG_EXPONENT - MIN_LOG_SPAN)
    val safeLogMax = yMaxDisplay.coerceIn(safeLogMin + MIN_LOG_SPAN, MAX_LOG_EXPONENT)
    val linMin = 10.0.pow(safeLogMin).coerceAtLeast(0.0)
    val rawMax = 10.0.pow(safeLogMax)
    val linMax = max(rawMax, linMin + minLinearYSpan(linMin, rawMax))
    return copy(
      yMinDisplay = linMin,
      yMaxDisplay = linMax,
      yMode = YAxisMode.LINEAR_PRESSURE,
      autoY = false,
    )
  }

  /**
   * Enters derivative mode while keeping the exact X zoom window and caching the full pressure Y
   * framing (including whether Log Y and Auto-Y were active) for exact restoration on exit.
   */
  fun enterDerivative(
    derivativePoints: List<PressurePoint>,
  ): Pair<DataViewport, SavedPressureYState> {
    val saved =
      SavedPressureYState(
        yMinDisplay = yMinDisplay,
        yMaxDisplay = yMaxDisplay,
        wasLog = yMode == YAxisMode.LOG_PRESSURE,
        wasAutoY = autoY,
      )
    val (dMin, dMax) =
      computeAutoYBounds(
        points = derivativePoints,
        xMinMillis = xMinMillis,
        xMaxMillis = xMaxMillis,
        yMode = YAxisMode.LINEAR_DERIVATIVE,
      )
    val nextViewport =
      copy(
        yMinDisplay = dMin,
        yMaxDisplay = dMax,
        yMode = YAxisMode.LINEAR_DERIVATIVE,
        autoY = true,
      )
    return nextViewport to saved
  }

  /**
   * Exits derivative mode, preserving the exact X zoom window and restoring the cached pressure
   * Y mode (Linear or Log) and manual/Auto-Y framing.
   */
  fun exitDerivative(
    pressurePoints: List<PressurePoint>,
    saved: SavedPressureYState?,
  ): DataViewport {
    val targetMode =
      if (saved?.wasLog == true) YAxisMode.LOG_PRESSURE else YAxisMode.LINEAR_PRESSURE
    if (saved != null && !saved.wasAutoY) {
      return copy(
        yMinDisplay = saved.yMinDisplay,
        yMaxDisplay = saved.yMaxDisplay,
        yMode = targetMode,
        autoY = false,
      )
    }
    val (pMin, pMax) =
      computeAutoYBounds(
        points = pressurePoints,
        xMinMillis = xMinMillis,
        xMaxMillis = xMaxMillis,
        yMode = targetMode,
      )
    return copy(
      yMinDisplay = pMin,
      yMaxDisplay = pMax,
      yMode = targetMode,
      autoY = true,
    )
  }

  /**
   * Reconciles the viewport when live polling appends newer data points:
   * - If the user was parked at the live right edge (within 2% of X span or 1s), advances smoothly.
   * - If the user panned back into historical data, keeps their exact historical window pinned.
   */
  fun reconcileWithData(
    points: List<PressurePoint>,
    previousDataMinMillis: Long,
    previousDataMaxMillis: Long,
    medianIntervalMs: Long = PlotSeriesProcessor.computeMedianIntervalMs(points),
  ): DataViewport {
    if (points.isEmpty()) return this
    val rawNewMin = points.first().timestampMillis
    val rawNewMax = points.last().timestampMillis
    val (newMin, newMax) = effectiveXBounds(rawNewMin, rawNewMax)
    if (rawNewMax <= rawNewMin) {
      return fitToData(points, yMode)
    }

    val (prevMin, prevMax) = effectiveXBounds(previousDataMinMillis, previousDataMaxMillis)
    val edgeTolerance = max(1_000L, (0.02 * xSpanMillis).toLong())
    val wasFullX =
      abs(xMinMillis - prevMin) <= edgeTolerance && abs(xMaxMillis - prevMax) <= edgeTolerance
    val wasAtLiveEdge = abs(xMaxMillis - prevMax) <= edgeTolerance

    val (nextXMin, nextXMax) =
      when {
        wasFullX -> newMin to newMax
        wasAtLiveEdge -> {
          val delta = (newMax - prevMax).coerceAtLeast(0L)
          clampXRange(
            desiredMin = xMinMillis + delta,
            desiredMax = xMaxMillis + delta,
            dataMinMillis = newMin,
            dataMaxMillis = newMax,
            medianIntervalMs = medianIntervalMs,
          )
        }
        else ->
          clampXRange(
            desiredMin = xMinMillis,
            desiredMax = xMaxMillis,
            dataMinMillis = newMin,
            dataMaxMillis = newMax,
            medianIntervalMs = medianIntervalMs,
          )
      }

    return if (autoY) {
      val (fittedMin, fittedMax) =
        computeAutoYBounds(
          points = points,
          xMinMillis = nextXMin,
          xMaxMillis = nextXMax,
          yMode = yMode,
        )
      copy(
        xMinMillis = nextXMin,
        xMaxMillis = nextXMax,
        yMinDisplay = fittedMin,
        yMaxDisplay = fittedMax,
        autoY = true,
      )
    } else {
      copy(xMinMillis = nextXMin, xMaxMillis = nextXMax)
    }
  }

  companion object {
    const val BASE_MIN_X_SPAN_MILLIS = 5_000L
    const val SINGLE_POINT_X_PAD_MILLIS = 30_000L
    const val MIN_LINEAR_SPAN_FLOOR = 1e-15
    const val MAX_LINEAR_SPAN = 1e18
    const val MIN_LOG_SPAN = 1e-4
    const val MIN_LOG_EXPONENT = -15.0
    const val MAX_LOG_EXPONENT = 6.0
    const val MAX_LOG_SPAN = MAX_LOG_EXPONENT - MIN_LOG_EXPONENT
    const val DEFAULT_EMPTY_LOG_MIN = -10.0
    const val DEFAULT_EMPTY_LOG_MAX = -6.0
    const val FLAT_ZERO_LINEAR_PAD = 1e-10

    fun minXSpanMillis(medianIntervalMs: Long): Long =
      max(BASE_MIN_X_SPAN_MILLIS, 2L * medianIntervalMs.coerceAtLeast(0L))

    fun minLinearYSpan(yMin: Double, yMax: Double): Double {
      val maxAbs = max(abs(yMin), abs(yMax))
      if (!maxAbs.isFinite()) return MIN_LINEAR_SPAN_FLOOR
      return max(MIN_LINEAR_SPAN_FLOOR, maxAbs * 1e-4)
    }

    fun effectiveXBounds(dataMinMillis: Long, dataMaxMillis: Long): Pair<Long, Long> =
      if (dataMaxMillis <= dataMinMillis) {
        (dataMinMillis - SINGLE_POINT_X_PAD_MILLIS) to (dataMinMillis + SINGLE_POINT_X_PAD_MILLIS)
      } else {
        dataMinMillis to dataMaxMillis
      }

    fun clampXRange(
      desiredMin: Long,
      desiredMax: Long,
      dataMinMillis: Long,
      dataMaxMillis: Long,
      medianIntervalMs: Long = PlotSeriesProcessor.DEFAULT_INTERVAL_MILLIS,
    ): Pair<Long, Long> {
      val (effMin, effMax) = effectiveXBounds(dataMinMillis, dataMaxMillis)
      val fullSpan = effMax - effMin
      val minSpan = min(minXSpanMillis(medianIntervalMs), fullSpan)
      val span = (desiredMax - desiredMin).coerceIn(minSpan, fullSpan)
      val clampedMin = desiredMin.coerceIn(effMin, effMax - span)
      return clampedMin to (clampedMin + span)
    }

    fun fitToData(
      points: List<PressurePoint>,
      yMode: YAxisMode = YAxisMode.LINEAR_PRESSURE,
    ): DataViewport {
      if (points.isEmpty()) {
        val (yMin, yMax) =
          if (yMode == YAxisMode.LOG_PRESSURE) {
            DEFAULT_EMPTY_LOG_MIN to DEFAULT_EMPTY_LOG_MAX
          } else {
            0.0 to 1.0
          }
        return DataViewport(
          xMinMillis = 0L,
          xMaxMillis = 60_000L,
          yMinDisplay = yMin,
          yMaxDisplay = yMax,
          yMode = yMode,
          autoY = true,
          isInitialized = false,
        )
      }
      val (xMin, xMax) = effectiveXBounds(points.first().timestampMillis, points.last().timestampMillis)
      val (yMin, yMax) =
        computeAutoYBounds(
          points = points,
          xMinMillis = xMin,
          xMaxMillis = xMax,
          yMode = yMode,
        )
      return DataViewport(
        xMinMillis = xMin,
        xMaxMillis = xMax,
        yMinDisplay = yMin,
        yMaxDisplay = yMax,
        yMode = yMode,
        autoY = true,
        isInitialized = true,
      )
    }

    private fun visiblePointsWithNeighbors(
      points: List<PressurePoint>,
      xMinMillis: Long,
      xMaxMillis: Long,
    ): List<PressurePoint> {
      val visible = ArrayList<PressurePoint>()
      var firstIn = -1
      var lastIn = -1
      for (i in points.indices) {
        val t = points[i].timestampMillis
        if (t in xMinMillis..xMaxMillis) {
          if (firstIn == -1) firstIn = i
          lastIn = i
          visible.add(points[i])
        }
      }
      if (firstIn > 0) visible.add(points[firstIn - 1])
      if (lastIn in 0 until points.lastIndex) visible.add(points[lastIn + 1])
      return visible
    }

    fun computeAutoYBounds(
      points: List<PressurePoint>,
      xMinMillis: Long,
      xMaxMillis: Long,
      yMode: YAxisMode,
    ): Pair<Double, Double> {
      if (points.isEmpty()) {
        return if (yMode == YAxisMode.LOG_PRESSURE) {
          DEFAULT_EMPTY_LOG_MIN to DEFAULT_EMPTY_LOG_MAX
        } else {
          0.0 to 1.0
        }
      }

      val visible = visiblePointsWithNeighbors(points, xMinMillis, xMaxMillis)
      val source = if (visible.isNotEmpty()) visible else points

      if (yMode == YAxisMode.LOG_PRESSURE) {
        val logValues = source.mapNotNull { pt ->
          if (pt.scaledValue > 0.0 && pt.scaledValue.isFinite()) log10(pt.scaledValue) else null
        }
        if (logValues.isEmpty()) return DEFAULT_EMPTY_LOG_MIN to DEFAULT_EMPTY_LOG_MAX
        val lo = logValues.min()
        val hi = logValues.max()
        val rawLogRange = hi - lo
        // Keep visible min-to-max spanning ~90.9% of the plot height (5% margin top & bottom)
        val pad =
          if (rawLogRange < 1e-6) {
            0.02
          } else {
            max(rawLogRange * 0.05, MIN_LOG_SPAN * 0.5)
          }
        var outMin = (lo - pad).coerceIn(MIN_LOG_EXPONENT, MAX_LOG_EXPONENT - MIN_LOG_SPAN)
        var outMax = (hi + pad).coerceIn(outMin + MIN_LOG_SPAN, MAX_LOG_EXPONENT)
        if (outMax - outMin < MIN_LOG_SPAN) {
          outMin = (outMax - MIN_LOG_SPAN).coerceAtLeast(MIN_LOG_EXPONENT)
        }
        return outMin to outMax
      }

      val values = source.mapNotNull { pt -> pt.scaledValue.takeIf { it.isFinite() } }
      if (values.isEmpty()) return 0.0 to 1.0
      val lo = values.min()
      val hi = values.max()
      val rawRange = hi - lo
      val pad =
        if (rawRange < 1e-18) {
          if (abs(hi) < 1e-18) FLAT_ZERO_LINEAR_PAD else abs(hi) * 0.05
        } else {
          rawRange * 0.05
        }

      var outMin = lo - pad
      var outMax = hi + pad
      if (yMode == YAxisMode.LINEAR_PRESSURE) {
        outMin = outMin.coerceAtLeast(0.0)
        if (outMax <= outMin) {
          outMax = outMin + max(abs(hi) * 0.05, FLAT_ZERO_LINEAR_PAD)
        }
      }
      return outMin to outMax
    }

    /**
     * Desmos-style angle-aware axis classifier for a 2-finger pinch vector (dx, dy).
     * - <= 28 degrees from horizontal: X-only zoom
     * - >= 62 degrees from horizontal: Y-only zoom
     * - 28..62 degrees (diagonal): independent X & Y zoom
     */
    fun classifyPinchAxis(dxPx: Float, dyPx: Float): PinchAxisMode {
      val adx = abs(dxPx).toDouble()
      val ady = abs(dyPx).toDouble()
      val angleDeg = Math.toDegrees(atan2(ady, adx))
      return when {
        angleDeg <= 28.0 -> PinchAxisMode.X_ONLY
        angleDeg >= 62.0 -> PinchAxisMode.Y_ONLY
        else -> PinchAxisMode.BOTH
      }
    }
  }
}

object PlotSeriesProcessor {
  const val DEFAULT_SMOOTH_WINDOW = 5
  const val DEFAULT_INTERVAL_MILLIS = 15_000L
  const val MIN_MEDIAN_INTERVAL_MILLIS = 1_000L
  const val MIN_GAP_THRESHOLD_MILLIS = 10L * 60L * 1000L
  const val MIN_DERIVATIVE_DT_MILLIS = 1_000L

  fun computeMedianIntervalMs(points: List<PressurePoint>): Long {
    if (points.size < 2) return DEFAULT_INTERVAL_MILLIS
    val diffs = ArrayList<Long>(points.size - 1)
    for (i in 1 until points.size) {
      val dt = points[i].timestampMillis - points[i - 1].timestampMillis
      if (dt > 0L) diffs.add(dt)
    }
    if (diffs.isEmpty()) return DEFAULT_INTERVAL_MILLIS
    diffs.sort()
    val mid = diffs.size / 2
    val rawMedian =
      if (diffs.size % 2 == 1) {
        diffs[mid]
      } else {
        (diffs[mid - 1] + diffs[mid]) / 2L
      }
    return rawMedian.coerceAtLeast(MIN_MEDIAN_INTERVAL_MILLIS)
  }

  /**
   * Drops non-finite readings, ensures chronological order, and splits the series into
   * contiguous segments whenever a gap exceeds max(5 * medianIntervalMs, 10 minutes) so offline
   * outages are never bridged by straight lines.
   */
  fun splitContiguousSegments(points: List<PressurePoint>): List<List<PressurePoint>> {
    if (points.isEmpty()) return emptyList()
    val clean = ArrayList<PressurePoint>(points.size)
    var isSorted = true
    var lastTime = Long.MIN_VALUE
    for (pt in points) {
      if (!pt.scaledValue.isFinite() || !pt.rawValue.isFinite()) continue
      if (pt.timestampMillis < lastTime) isSorted = false
      lastTime = pt.timestampMillis
      clean.add(pt)
    }
    if (clean.isEmpty()) return emptyList()
    if (!isSorted) {
      clean.sortBy { it.timestampMillis }
    }

    val medianDt = computeMedianIntervalMs(clean)
    val gapThreshold = max(5L * medianDt, MIN_GAP_THRESHOLD_MILLIS)

    val segments = ArrayList<List<PressurePoint>>()
    var current = ArrayList<PressurePoint>()
    current.add(clean[0])
    for (i in 1 until clean.size) {
      val dt = clean[i].timestampMillis - clean[i - 1].timestampMillis
      if (dt > gapThreshold) {
        segments.add(current)
        current = ArrayList()
      }
      current.add(clean[i])
    }
    if (current.isNotEmpty()) {
      segments.add(current)
    }
    return segments
  }

  /**
   * Splits segments cleanly across any non-positive readings when Log Y scale is active.
   */
  fun splitPositiveLogSegments(segments: List<List<PressurePoint>>): List<List<PressurePoint>> {
    val result = ArrayList<List<PressurePoint>>()
    for (seg in segments) {
      var current = ArrayList<PressurePoint>()
      for (pt in seg) {
        if (pt.scaledValue > 0.0 && pt.scaledValue.isFinite()) {
          current.add(pt)
        } else if (current.isNotEmpty()) {
          result.add(current)
          current = ArrayList()
        }
      }
      if (current.isNotEmpty()) {
        result.add(current)
      }
    }
    return result
  }

  /**
   * End-to-end segmented pipeline:
   * 1) Split offline gaps (> max(5 * medianIntervalMs, 10 min), with medianIntervalMs >= 1_000 ms)
   * 2) When effectiveLog = isLogScale && !showDerivative, filter/break <= 0 samples BEFORE smoothing
   *    so invalid gauge sentinels never contaminate smoothed Log Y points while keeping <= 0 intact for dP/dt
   * 3) Apply centered MA-5 with symmetric [1, 3, 5] boundary windows inside each segment (if smooth)
   * 4) Compute non-uniform dP/dt inside each segment, skipping 1-pt segments and Δt < 1_000 ms (if derivative)
   */
  fun processSegments(
    points: List<PressurePoint>,
    showDerivative: Boolean,
    smooth: Boolean,
    isLogScale: Boolean = false,
    windowSize: Int = DEFAULT_SMOOTH_WINDOW,
  ): List<List<PressurePoint>> {
    if (points.isEmpty()) return emptyList()
    val effectiveLog = isLogScale && !showDerivative
    val contiguous = splitContiguousSegments(points)
    val logFiltered = if (effectiveLog) splitPositiveLogSegments(contiguous) else contiguous
    val smoothed = if (smooth) logFiltered.map { movingAverageSegment(it, windowSize) } else logFiltered
    return if (showDerivative) {
      smoothed.flatMap { derivativePerSecondSegment(it) }
    } else {
      smoothed
    }
  }

  fun process(
    points: List<PressurePoint>,
    showDerivative: Boolean,
    smooth: Boolean,
    windowSize: Int = DEFAULT_SMOOTH_WINDOW,
  ): List<PressurePoint> =
    processSegments(
      points = points,
      showDerivative = showDerivative,
      smooth = smooth,
      isLogScale = false,
      windowSize = windowSize,
    ).flatten()

  fun computeVisibleStats(
    points: List<PressurePoint>,
    xMinMillis: Long,
    xMaxMillis: Long,
  ): VisibleRangeStats? {
    if (points.isEmpty()) return null
    var minVal = Double.POSITIVE_INFINITY
    var maxVal = Double.NEGATIVE_INFINITY
    var sum = 0.0
    var count = 0
    for (pt in points) {
      if (pt.timestampMillis in xMinMillis..xMaxMillis && pt.scaledValue.isFinite()) {
        val v = pt.scaledValue
        if (v < minVal) minVal = v
        if (v > maxVal) maxVal = v
        sum += v
        count++
      }
    }
    if (count == 0) {
      for (pt in points) {
        if (pt.scaledValue.isFinite()) {
          val v = pt.scaledValue
          if (v < minVal) minVal = v
          if (v > maxVal) maxVal = v
          sum += v
          count++
        }
      }
    }
    if (count == 0) return null
    return VisibleRangeStats(
      min = minVal,
      avg = sum / count.toDouble(),
      max = maxVal,
      count = count,
    )
  }

  /**
   * Gap-aware centered moving average using symmetric shrinking windows [1, 3, 5] at segment
   * boundaries to eliminate edge phase lag.
   */
  fun movingAverage(
    points: List<PressurePoint>,
    windowSize: Int = DEFAULT_SMOOTH_WINDOW,
  ): List<PressurePoint> =
    splitContiguousSegments(points).flatMap { movingAverageSegment(it, windowSize) }

  internal fun movingAverageSegment(
    segment: List<PressurePoint>,
    windowSize: Int = DEFAULT_SMOOTH_WINDOW,
  ): List<PressurePoint> {
    if (segment.size <= 1 || windowSize <= 1) return segment
    val maxRadius = windowSize / 2
    return segment.mapIndexed { index, point ->
      val radius = minOf(maxRadius, index, segment.lastIndex - index)
      val start = index - radius
      val end = index + radius
      var sumScaled = 0.0
      var sumRaw = 0.0
      val count = end - start + 1
      for (i in start..end) {
        sumScaled += segment[i].scaledValue
        sumRaw += segment[i].rawValue
      }
      point.copy(
        rawValue = sumRaw / count,
        scaledValue = sumScaled / count,
      )
    }
  }

  /**
   * Gap-aware time derivative d(value)/dt in units per second using non-uniform centered
   * differences for interior points and 2-point forward/backward differences at segment ends.
   * Skips/breaks whenever Δt < 1_000 ms to prevent division-by-zero spikes.
   */
  fun derivativePerSecond(points: List<PressurePoint>): List<PressurePoint> =
    splitContiguousSegments(points).flatMap { derivativePerSecondSegment(it) }.flatten()

  internal fun derivativePerSecondSegment(
    segment: List<PressurePoint>,
  ): List<List<PressurePoint>> {
    if (segment.size < 2) return emptyList()
    val outputSegments = ArrayList<List<PressurePoint>>()
    var current = ArrayList<PressurePoint>()

    for (i in segment.indices) {
      val leftIdx = if (i == 0) 0 else i - 1
      val rightIdx = if (i == segment.lastIndex) segment.lastIndex else i + 1
      val dtMillis = segment[rightIdx].timestampMillis - segment[leftIdx].timestampMillis

      if (dtMillis < MIN_DERIVATIVE_DT_MILLIS) {
        if (current.isNotEmpty()) {
          outputSegments.add(current)
          current = ArrayList()
        }
        continue
      }

      val dtSeconds = dtMillis / 1000.0
      val dScaled = (segment[rightIdx].scaledValue - segment[leftIdx].scaledValue) / dtSeconds
      val dRaw = (segment[rightIdx].rawValue - segment[leftIdx].rawValue) / dtSeconds
      if (!dScaled.isFinite() || !dRaw.isFinite()) {
        if (current.isNotEmpty()) {
          outputSegments.add(current)
          current = ArrayList()
        }
        continue
      }

      current.add(
        segment[i].copy(
          rawValue = if (dRaw == 0.0) 0.0 else dRaw,
          scaledValue = if (dScaled == 0.0) 0.0 else dScaled,
        ),
      )
    }

    if (current.isNotEmpty()) {
      outputSegments.add(current)
    }
    return outputSegments
  }

  fun effectiveUnitLabel(baseUnit: String, showDerivative: Boolean): String {
    val trimmed = baseUnit.trim()
    return if (showDerivative) {
      if (trimmed.isNotEmpty()) "$trimmed/s" else "/s"
    } else {
      trimmed
    }
  }
}
