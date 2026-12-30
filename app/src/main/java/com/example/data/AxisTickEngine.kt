package com.example.data

import androidx.compose.ui.text.AnnotatedString
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

data class AxisTick(
  val coordinate: Double,
  val label: String,
  val annotatedLabel: AnnotatedString = AnnotatedString(label),
)

data class YAxisTicksResult(
  val topScaleHeader: String,
  val annotatedTopScaleHeader: AnnotatedString = AnnotatedString(topScaleHeader),
  val majorTicks: List<AxisTick>,
  val minorGridCoordinates: List<Double>,
)

data class TimeTick(
  val timestampMillis: Long,
  val label: String,
)

/**
 * Generates adaptive "nice-number" linear ticks, logarithmic power-of-10 ticks with authentic
 * 2..9 minor log gridlines and < 1.5 / < 0.6 decade sub-decade label promotion, and clock-aligned
 * X-axis time ticks.
 */
object AxisTickEngine {

  private val timeStepsMillis =
    longArrayOf(
      5_000L, // 5s
      10_000L, // 10s
      15_000L, // 15s
      30_000L, // 30s
      60_000L, // 1m
      2 * 60_000L, // 2m
      5 * 60_000L, // 5m
      10 * 60_000L, // 10m
      15 * 60_000L, // 15m
      30 * 60_000L, // 30m
      60 * 60_000L, // 1h
      2 * 60 * 60_000L, // 2h
      3 * 60 * 60_000L, // 3h
      4 * 60 * 60_000L, // 4h
      6 * 60 * 60_000L, // 6h
      12 * 60 * 60_000L, // 12h
      24 * 60 * 60_000L, // 1d
      2 * 24 * 60 * 60_000L, // 2d
      7 * 24 * 60 * 60_000L, // 7d
    )

  /**
   * Computes nice linear Y-axis ticks (1, 2, 2.5, 5 * 10^k) normalized by the shared top-of-axis
   * power of 10 so every tick stays crisp and tight plateaus never emit duplicate labels.
   */
  fun computeLinearYTicks(
    yMin: Double,
    yMax: Double,
    unitLabel: String,
    allowNegativeY: Boolean,
    targetTickCount: Int = 5,
  ): YAxisTicksResult {
    val safeMin = if (!allowNegativeY) yMin.coerceAtLeast(0.0) else yMin
    val safeMax = if (yMax > safeMin) yMax else safeMin + 1e-12
    val range = safeMax - safeMin

    val sharedExp = ScientificFormatter.sharedExponentForRange(safeMin, safeMax)
    val scaleFactor = 10.0.pow(sharedExp)
    val header = ScientificFormatter.scaleAndUnit(sharedExp, unitLabel)
    val annotatedHeader = ScientificFormatter.annotatedScaleAndUnit(sharedExp, unitLabel)

    val step = niceStep(range / targetTickCount.coerceAtLeast(2).toDouble())
    val stepInMantissa = if (scaleFactor > 0.0 && scaleFactor.isFinite()) step / scaleFactor else step

    val startIdx = ceil((safeMin - step * 1e-9) / step).toLong()
    val endIdx = floor((safeMax + step * 1e-9) / step).toLong()

    val majors = ArrayList<AxisTick>()
    val minors = ArrayList<Double>()

    if (endIdx >= startIdx && (endIdx - startIdx) <= 24L) {
      for (i in startIdx..endIdx) {
        val rawCoord = i * step
        val coord = if (abs(rawCoord) < step * 1e-9) 0.0 else rawCoord
        if (!allowNegativeY && coord < -step * 1e-9) continue
        if (coord in (safeMin - step * 1e-7)..(safeMax + step * 1e-7)) {
          val label =
            ScientificFormatter.formatNormalizedTick(
              value = coord,
              sharedExponent = sharedExp,
              stepInMantissa = stepInMantissa,
            )
          majors.add(AxisTick(coordinate = coord, label = label))
        }
        val halfCoord = coord + step * 0.5
        if (halfCoord > safeMin && halfCoord < safeMax && (allowNegativeY || halfCoord >= 0.0)) {
          minors.add(halfCoord)
        }
      }
      val leadingHalf = startIdx * step - step * 0.5
      if (leadingHalf > safeMin && leadingHalf < safeMax && (allowNegativeY || leadingHalf >= 0.0)) {
        minors.add(leadingHalf)
      }
    }

    if (majors.isEmpty()) {
      majors.add(
        AxisTick(
          coordinate = safeMin,
          label = ScientificFormatter.formatNormalizedTick(safeMin, sharedExp, stepInMantissa),
        ),
      )
      majors.add(
        AxisTick(
          coordinate = safeMax,
          label = ScientificFormatter.formatNormalizedTick(safeMax, sharedExp, stepInMantissa),
        ),
      )
    }

    return YAxisTicksResult(
      topScaleHeader = header,
      annotatedTopScaleHeader = annotatedHeader,
      majorTicks = majors,
      minorGridCoordinates = minors.sorted(),
    )
  }

  /**
   * Computes logarithmic Y-axis ticks over log10 coordinates [logMin, logMax] using progressive
   * density-driven tiers so every zoom level stays cleanly labeled across the full axis height:
   * 1. Multi-decade (>= 3 powers of 10, or >= 2 when span >= 1.8): powers of 10 (10^k) + 2..9 minor lines.
   * 2. 1–2 decades: {1, 2, 5} × 10^k when >= 3 well-distributed ticks fall in range + remaining 2..9 minors.
   * 3. Sub-decade: {1, 2, 3, 5, 7} × 10^k (if >= 4 well-covered ticks), else {1..9} × 10^k (if >= 3 ticks)
   *    with .5 mid-step minor lines.
   * 4. Deep sub-integer zoom: nice linear physical sub-steps positioned at log10(v) + half-step minors.
   */
  fun computeLogYTicks(
    logMin: Double,
    logMax: Double,
    @Suppress("UNUSED_PARAMETER") unitLabel: String = "",
  ): YAxisTicksResult {
    val safeMin =
      logMin.coerceIn(DataViewport.MIN_LOG_EXPONENT, DataViewport.MAX_LOG_EXPONENT - DataViewport.MIN_LOG_SPAN)
    val safeMax =
      logMax.coerceIn(safeMin + DataViewport.MIN_LOG_SPAN, DataViewport.MAX_LOG_EXPONENT)
    val spanDecades = safeMax - safeMin

    val majors = ArrayList<AxisTick>()
    val minors = ArrayList<Double>()

    val firstDecade = ceil(safeMin - 1e-9).toInt()
    val lastDecade = floor(safeMax + 1e-9).toInt()
    val visibleDecadeCount = (lastDecade - firstDecade + 1).coerceAtLeast(0)
    val startK = floor(safeMin).toInt()
    val endK = floor(safeMax).toInt()

    fun collectMultiplierTicks(multipliers: DoubleArray): List<AxisTick> {
      val list = ArrayList<AxisTick>()
      for (k in startK..endK) {
        for (m in multipliers) {
          val coord = k + log10(m)
          if (coord in (safeMin - 1e-9)..(safeMax + 1e-9)) {
            list.add(
              AxisTick(
                coordinate = coord,
                label = ScientificFormatter.formatLogTick(coord),
                annotatedLabel = ScientificFormatter.annotatedLogTick(coord),
              ),
            )
          }
        }
      }
      return list
    }

    fun hasGoodCoverage(ticks: List<AxisTick>, maxEdgeGapFraction: Double): Boolean {
      if (ticks.isEmpty()) return false
      val bottomGap = (ticks.first().coordinate - safeMin).coerceAtLeast(0.0)
      val topGap = (safeMax - ticks.last().coordinate).coerceAtLeast(0.0)
      return bottomGap <= spanDecades * maxEdgeGapFraction &&
        topGap <= spanDecades * maxEdgeGapFraction
    }

    fun addRemainingIntegerMinors(promotedTicks: List<AxisTick>) {
      for (k in startK..endK) {
        for (m in 2..9) {
          val coord = k + log10(m.toDouble())
          if (coord > safeMin && coord < safeMax) {
            val isPromoted = promotedTicks.any { abs(it.coordinate - coord) < 1e-4 }
            if (!isPromoted) minors.add(coord)
          }
        }
      }
    }

    if (visibleDecadeCount >= 3 || (visibleDecadeCount >= 2 && spanDecades >= 1.8)) {
      // Tier 1: Pure powers of 10 with authentic 2..9 log minor gridlines
      val decadeStride =
        when {
          visibleDecadeCount > 12 -> 3
          visibleDecadeCount > 6 -> 2
          else -> 1
        }
      for (k in firstDecade..lastDecade) {
        if (decadeStride == 1 || Math.floorMod(k, decadeStride) == 0) {
          val coord = k.toDouble()
          majors.add(
            AxisTick(
              coordinate = coord,
              label = ScientificFormatter.powerOfTen(k),
              annotatedLabel = ScientificFormatter.annotatedPowerOfTen(k),
            ),
          )
        } else {
          minors.add(k.toDouble())
        }
      }
      if (decadeStride == 1 && spanDecades <= 6.5) {
        addRemainingIntegerMinors(majors)
      }
    } else {
      val tier125 = collectMultiplierTicks(doubleArrayOf(1.0, 2.0, 5.0))
      val tier12357 = collectMultiplierTicks(doubleArrayOf(1.0, 2.0, 3.0, 5.0, 7.0))
      val tierAllInts = collectMultiplierTicks(doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0))

      when {
        tier125.size >= 3 && hasGoodCoverage(tier125, maxEdgeGapFraction = 0.40) -> {
          // Tier 2: Clean 1, 2, 5 × 10^k (e.g. 10^-8, 2×10^-8, 5×10^-8, 10^-7)
          majors.addAll(tier125)
          addRemainingIntegerMinors(majors)
        }
        tier12357.size >= 3 && hasGoodCoverage(tier12357, maxEdgeGapFraction = 0.30) -> {
          // Tier 3a: Clean 1, 2, 3, 5, 7 × 10^k with authentic remaining integer log minors
          majors.addAll(tier12357)
          addRemainingIntegerMinors(majors)
        }
        tierAllInts.size >= 3 -> {
          // Tier 3b: All integer log multipliers 1..9 × 10^k across the visible sub-decade
          if (tierAllInts.size > 7) {
            val stride = ceil(tierAllInts.size / 5.0).toInt()
            majors.addAll(tierAllInts.filterIndexed { index, _ -> index % stride == 0 })
            addRemainingIntegerMinors(majors)
          } else {
            majors.addAll(tierAllInts)
            // Add half-integer log minor lines (1.5, 2.5, ..., 9.5) only when zoomed tight enough
            if (spanDecades < 0.35) {
              for (k in startK..endK) {
                for (m in 1..9) {
                  val coord = k + log10(m + 0.5)
                  if (coord > safeMin && coord < safeMax) {
                    minors.add(coord)
                  }
                }
              }
            }
          }
        }
        else -> {
          // Tier 4: Deep zoom / tight band — nice physical sub-steps positioned at log10(v)
          val vMin = 10.0.pow(safeMin)
          val vMax = 10.0.pow(safeMax)
          val vRange = (vMax - vMin).coerceAtLeast(1e-20)
          var physStep = niceStep(vRange / 5.0)
          var startIdx = ceil((vMin - physStep * 1e-9) / physStep).toLong()
          var endIdx = floor((vMax + physStep * 1e-9) / physStep).toLong()
          if (endIdx - startIdx + 1L < 3L) {
            physStep = niceStep(vRange / 8.0)
            startIdx = ceil((vMin - physStep * 1e-9) / physStep).toLong()
            endIdx = floor((vMax + physStep * 1e-9) / physStep).toLong()
          }
          if (endIdx >= startIdx && (endIdx - startIdx) <= 14L) {
            for (idx in startIdx..endIdx) {
              val physVal = idx * physStep
              if (physVal <= 0.0 || !physVal.isFinite()) continue
              val coord = log10(physVal)
              if (coord in (safeMin - 1e-9)..(safeMax + 1e-9)) {
                val nearestInt = kotlin.math.round(coord).toInt()
                val (plainLabel, annotatedLabel) =
                  if (abs(coord - nearestInt) < 1e-6) {
                    ScientificFormatter.powerOfTen(nearestInt) to
                      ScientificFormatter.annotatedPowerOfTen(nearestInt)
                  } else {
                    val tickExp = floor(coord + 1e-12).toInt()
                    val tickScale = 10.0.pow(tickExp)
                    val stepInTickMantissa =
                      if (tickScale > 0.0 && tickScale.isFinite()) physStep / tickScale else physStep
                    val mantissaStr =
                      ScientificFormatter.formatNormalizedTick(
                        value = physVal,
                        sharedExponent = tickExp,
                        stepInMantissa = stepInTickMantissa,
                      )
                    val plain =
                      if (tickExp == 0) {
                        mantissaStr
                      } else {
                        "$mantissaStr×${ScientificFormatter.powerOfTen(tickExp)}"
                      }
                    val annotated =
                      androidx.compose.ui.text.buildAnnotatedString {
                        append(mantissaStr)
                        if (tickExp != 0) {
                          append("×")
                          append(ScientificFormatter.annotatedPowerOfTen(tickExp))
                        }
                      }
                    plain to annotated
                  }
                majors.add(
                  AxisTick(
                    coordinate = coord,
                    label = plainLabel,
                    annotatedLabel = annotatedLabel,
                  ),
                )
              }
              val halfVal = physVal + physStep * 0.5
              if (halfVal > vMin && halfVal < vMax) {
                minors.add(log10(halfVal))
              }
            }
            val leadingHalf = startIdx * physStep - physStep * 0.5
            if (leadingHalf > vMin && leadingHalf < vMax && leadingHalf > 0.0) {
              minors.add(log10(leadingHalf))
            }
          }
          if (majors.size > 6) {
            val stride = ceil(majors.size / 5.0).toInt()
            val thinned = majors.filterIndexed { index, _ -> index % stride == 0 }
            majors.clear()
            majors.addAll(thinned)
          }
        }
      }
    }

    return YAxisTicksResult(
      topScaleHeader = "",
      annotatedTopScaleHeader = AnnotatedString(""),
      majorTicks = majors.sortedBy { it.coordinate },
      minorGridCoordinates = minors.sorted(),
    )
  }

  /**
   * Generates clean clock-aligned X-axis ticks (e.g., 8:00, 16:00, 0:00 or 21:00, 22:00, 23:00)
   * strictly inside [xMinMillis, xMaxMillis].
   */
  fun computeTimeTicks(
    xMinMillis: Long,
    xMaxMillis: Long,
    targetCount: Int = 4,
    timeZone: TimeZone = TimeZone.getDefault(),
  ): List<TimeTick> {
    val span = xMaxMillis - xMinMillis
    if (span <= 0L) return emptyList()

    val desiredStep = span.toDouble() / targetCount.coerceAtLeast(2).toDouble()
    val stepMillis = timeStepsMillis.firstOrNull { it.toDouble() >= desiredStep } ?: timeStepsMillis.last()

    val pattern =
      when {
        stepMillis >= 24L * 60L * 60L * 1000L -> "MMM d"
        stepMillis < 60_000L -> "H:mm:ss"
        else -> "H:mm"
      }
    val formatter = SimpleDateFormat(pattern, Locale.getDefault()).apply { this.timeZone = timeZone }

    val firstTick = nextAlignedTime(xMinMillis, stepMillis, timeZone)
    val ticks = ArrayList<TimeTick>()
    var cursor = firstTick
    var guard = 0
    while (cursor <= xMaxMillis && guard < 16) {
      ticks.add(TimeTick(timestampMillis = cursor, label = formatter.format(Date(cursor))))
      cursor += stepMillis
      guard++
    }
    return ticks
  }

  private fun nextAlignedTime(
    minMillis: Long,
    stepMillis: Long,
    timeZone: TimeZone,
  ): Long {
    if (stepMillis < 3_600_000L) {
      val rem = Math.floorMod(minMillis, stepMillis)
      return if (rem == 0L) minMillis else minMillis + (stepMillis - rem)
    }
    val cal =
      Calendar.getInstance(timeZone).apply {
        timeInMillis = minMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
      }
    var candidate = cal.timeInMillis
    while (candidate < minMillis) {
      candidate += stepMillis
    }
    return candidate
  }

  internal fun niceStep(rawStep: Double): Double {
    if (!rawStep.isFinite() || rawStep <= 0.0) return 1.0
    val exponent = floor(log10(rawStep))
    val power = 10.0.pow(exponent)
    val fraction = rawStep / power
    val niceFraction =
      when {
        fraction <= 1.0 -> 1.0
        fraction <= 2.0 -> 2.0
        fraction <= 2.5 -> 2.5
        fraction <= 5.0 -> 5.0
        else -> 10.0
      }
    return niceFraction * power
  }
}
