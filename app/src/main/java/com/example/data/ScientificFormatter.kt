package com.example.data

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round

data class ScientificParts(
  val mantissa: Double,
  val exponent: Int,
  val mantissaText: String,
  val scalePrefix: String,
)

/**
 * Formats physical quantities with normalized 1-digit scientific scaling (1 <= |m| < 10)
 * and adaptive power-of-10 axis headers so multi-decade vacuum pressures stay crisp
 * from 1e-15 torr up through atmospheric pressures.
 *
 * Compose UI consumers use the `annotated*` helpers (`BaselineShift.Superscript`) for crisp,
 * font-consistent exponents, while Android notifications and accessibility strings use the
 * Unicode superscript string helpers.
 */
object ScientificFormatter {
  const val INVALID_PLACEHOLDER = "—"
  private val superscriptDigits = charArrayOf('⁰', '¹', '²', '³', '⁴', '⁵', '⁶', '⁷', '⁸', '⁹')

  fun toSuperscript(number: Int): String {
    val raw = number.toString()
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
      when {
        ch == '-' -> sb.append('⁻')
        ch in '0'..'9' -> sb.append(superscriptDigits[ch - '0'])
      }
    }
    return sb.toString()
  }

  fun powerOfTen(exponent: Int): String = "10${toSuperscript(exponent)}"

  fun scaleMultiplier(exponent: Int): String =
    if (exponent == 0) "" else "×10${toSuperscript(exponent)}"

  fun scaleAndUnit(exponent: Int, unitLabel: String): String {
    val unit = unitLabel.trim()
    val scale = scaleMultiplier(exponent)
    return when {
      scale.isNotEmpty() && unit.isNotEmpty() -> "$scale $unit"
      scale.isNotEmpty() -> scale
      else -> unit
    }
  }

  fun annotatedPowerOfTen(
    exponent: Int,
    superscriptScale: Float = 0.72f,
  ): AnnotatedString = buildAnnotatedString {
    append("10")
    withStyle(
      SpanStyle(
        baselineShift = BaselineShift.Superscript,
        fontSize = superscriptScale.em,
      ),
    ) {
      append(exponent.toString())
    }
  }

  fun annotatedScaleAndUnit(
    exponent: Int,
    unitLabel: String,
    superscriptScale: Float = 0.72f,
  ): AnnotatedString {
    val unit = unitLabel.trim()
    return buildAnnotatedString {
      if (exponent != 0) {
        append("×10")
        withStyle(
          SpanStyle(
            baselineShift = BaselineShift.Superscript,
            fontSize = superscriptScale.em,
          ),
        ) {
          append(exponent.toString())
        }
        if (unit.isNotEmpty()) {
          append(' ')
          append(unit)
        }
      } else {
        append(unit)
      }
    }
  }

  /**
   * Decomposes [value] into normalized scientific notation with strictly 1 digit before
   * the decimal point (1.00 <= |mantissa| < 10.00), handling rounding rollovers like
   * 9.999e-8 -> 1.00 x 10^-7 cleanly. Non-finite inputs return [INVALID_PLACEHOLDER].
   */
  fun decompose(value: Double, decimals: Int = 2): ScientificParts {
    val safeDecimals = decimals.coerceIn(0, 6)
    if (!value.isFinite()) {
      return ScientificParts(
        mantissa = Double.NaN,
        exponent = 0,
        mantissaText = INVALID_PLACEHOLDER,
        scalePrefix = "",
      )
    }
    if (value == 0.0) {
      val zeroText = String.format(Locale.US, "%.${safeDecimals}f", 0.0)
      return ScientificParts(
        mantissa = 0.0,
        exponent = 0,
        mantissaText = zeroText,
        scalePrefix = "",
      )
    }

    val sign = if (value < 0.0) -1.0 else 1.0
    val absVal = abs(value)
    var exp = floor(log10(absVal)).toInt()
    var scaledAbs = absVal / 10.0.pow(exp)

    val factor = 10.0.pow(safeDecimals)
    var roundedAbs = round(scaledAbs * factor) / factor
    if (roundedAbs >= 10.0) {
      roundedAbs /= 10.0
      exp += 1
      scaledAbs /= 10.0
    }

    val signedRounded = if (roundedAbs == 0.0) 0.0 else sign * roundedAbs
    val mantissaText = String.format(Locale.US, "%.${safeDecimals}f", signedRounded)
    return ScientificParts(
      mantissa = sign * scaledAbs,
      exponent = exp,
      mantissaText = mantissaText,
      scalePrefix = scaleMultiplier(exp),
    )
  }

  /**
   * Compact single-line normalized scientific reading using Unicode superscripts
   * (ideal for notifications and TalkBack content descriptions).
   */
  fun formatCompact(
    value: Double,
    unitLabel: String = "",
    decimals: Int = 2,
  ): String {
    if (!value.isFinite()) return INVALID_PLACEHOLDER
    val parts = decompose(value, decimals)
    val unit = unitLabel.trim()
    val scale = parts.scalePrefix
    return buildString {
      append(parts.mantissaText)
      if (scale.isNotEmpty()) append(scale)
      if (unit.isNotEmpty()) {
        append(' ')
        append(unit)
      }
    }
  }

  /**
   * Compact single-line normalized scientific reading using Compose [AnnotatedString]
   * superscripts for crisp in-app UI rendering.
   */
  fun annotatedCompact(
    value: Double,
    unitLabel: String = "",
    decimals: Int = 2,
    superscriptScale: Float = 0.72f,
  ): AnnotatedString {
    if (!value.isFinite()) return AnnotatedString(INVALID_PLACEHOLDER)
    val parts = decompose(value, decimals)
    val unit = unitLabel.trim()
    return buildAnnotatedString {
      append(parts.mantissaText)
      if (parts.exponent != 0) {
        append("×10")
        withStyle(
          SpanStyle(
            baselineShift = BaselineShift.Superscript,
            fontSize = superscriptScale.em,
          ),
        ) {
          append(parts.exponent.toString())
        }
      }
      if (unit.isNotEmpty()) {
        append(' ')
        append(unit)
      }
    }
  }

  /**
   * Computes the shared power-of-10 exponent for a visible linear Y-axis range [yMin, yMax]
   * so major ticks remain single-digit numbers with a clean ×10ⁿ header at the top of the axis.
   */
  fun sharedExponentForRange(yMin: Double, yMax: Double): Int {
    val maxAbs = max(abs(yMin), abs(yMax))
    if (!maxAbs.isFinite() || maxAbs <= 0.0) return 0
    return floor(log10(maxAbs)).toInt()
  }

  /**
   * Formats a linear Y-axis tick divided by 10^[sharedExponent], computing decimal places
   * dynamically from [stepInMantissa] up to 4 decimals so tight pressure plateaus never produce
   * duplicate tick labels.
   */
  fun formatNormalizedTick(
    value: Double,
    sharedExponent: Int,
    stepInMantissa: Double,
  ): String {
    if (!value.isFinite()) return INVALID_PLACEHOLDER
    val divisor = 10.0.pow(sharedExponent)
    val rawMantissa = if (divisor > 0.0 && divisor.isFinite()) value / divisor else value
    val mantissa = if (abs(rawMantissa) < 1e-11) 0.0 else rawMantissa
    if (mantissa == 0.0) return "0"

    var decimals =
      if (stepInMantissa > 0.0 && stepInMantissa.isFinite()) {
        max(0, ceil(-log10(stepInMantissa) - 1e-9).toInt())
      } else {
        2
      }
    // Preserve exact precision for 2.5 * 10^k nice steps (e.g. 0.25 -> 2 decimals, 0.025 -> 3 decimals)
    if (decimals < 4 && stepInMantissa > 0.0 && stepInMantissa.isFinite()) {
      val scaledStep = stepInMantissa * 10.0.pow(decimals)
      if (abs(scaledStep - round(scaledStep)) > 1e-3) {
        decimals += 1
      }
    }
    decimals = decimals.coerceAtMost(4)

    val formatted = String.format(Locale.US, "%.${decimals}f", mantissa)
    return if (decimals > 0) {
      formatted.trimEnd('0').trimEnd('.')
    } else {
      formatted
    }
  }

  /**
   * Formats a logarithmic Y-axis tick from its log10 coordinate (plain Unicode variant).
   */
  fun formatLogTick(log10Value: Double): String {
    if (!log10Value.isFinite()) return INVALID_PLACEHOLDER
    val nearestInt = round(log10Value).toInt()
    if (abs(log10Value - nearestInt) < 1e-5) {
      return powerOfTen(nearestInt)
    }
    val value = 10.0.pow(log10Value)
    val parts = decompose(value, decimals = 1)
    val trimmedMantissa = parts.mantissaText.trimEnd('0').trimEnd('.')
    return if (parts.exponent == 0) {
      trimmedMantissa
    } else {
      "$trimmedMantissa×${powerOfTen(parts.exponent)}"
    }
  }

  /**
   * Formats a logarithmic Y-axis tick using Compose [AnnotatedString] superscripts.
   */
  fun annotatedLogTick(
    log10Value: Double,
    superscriptScale: Float = 0.72f,
  ): AnnotatedString {
    if (!log10Value.isFinite()) return AnnotatedString(INVALID_PLACEHOLDER)
    val nearestInt = round(log10Value).toInt()
    if (abs(log10Value - nearestInt) < 1e-5) {
      return annotatedPowerOfTen(nearestInt, superscriptScale)
    }
    val value = 10.0.pow(log10Value)
    val parts = decompose(value, decimals = 1)
    val trimmedMantissa = parts.mantissaText.trimEnd('0').trimEnd('.')
    return buildAnnotatedString {
      append(trimmedMantissa)
      if (parts.exponent != 0) {
        append("×10")
        withStyle(
          SpanStyle(
            baselineShift = BaselineShift.Superscript,
            fontSize = superscriptScale.em,
          ),
        ) {
          append(parts.exponent.toString())
        }
      }
    }
  }
}
