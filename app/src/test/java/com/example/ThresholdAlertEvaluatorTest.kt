package com.example

import com.example.data.MonitorConfig
import com.example.notifications.ThresholdAlertEvaluator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThresholdAlertEvaluatorTest {

  private fun monitorWithAlert(
    enabled: Boolean = true,
    threshold: Double? = 2.0,
  ): MonitorConfig =
    MonitorConfig.defaultMonitor().copy(
      id = 1L,
      name = "Main Chamber",
      alertEnabled = enabled,
      alertThreshold = threshold,
    )

  @Test
  fun `fires once on drop below threshold, suppresses duplicates, and re-arms after recovery`() {
    val monitor = monitorWithAlert(enabled = true, threshold = 2.0)

    // Above threshold: no alert
    val r1 = ThresholdAlertEvaluator.evaluate(monitor, latestValue = 2.5, wasBelowThreshold = false)
    assertFalse(r1.shouldNotify)
    assertFalse(r1.nextBelowThreshold)

    // Equal to threshold: not strictly below
    val r2 = ThresholdAlertEvaluator.evaluate(monitor, latestValue = 2.0, wasBelowThreshold = r1.nextBelowThreshold)
    assertFalse(r2.shouldNotify)
    assertFalse(r2.nextBelowThreshold)

    // Drops below threshold: fires once
    val r3 = ThresholdAlertEvaluator.evaluate(monitor, latestValue = 1.85, wasBelowThreshold = r2.nextBelowThreshold)
    assertTrue(r3.shouldNotify)
    assertTrue(r3.nextBelowThreshold)

    // Stays below threshold on next poll: does NOT spam another notification
    val r4 = ThresholdAlertEvaluator.evaluate(monitor, latestValue = 1.40, wasBelowThreshold = r3.nextBelowThreshold)
    assertFalse(r4.shouldNotify)
    assertTrue(r4.nextBelowThreshold)

    // Rises back above threshold: re-arms without notifying
    val r5 = ThresholdAlertEvaluator.evaluate(monitor, latestValue = 2.15, wasBelowThreshold = r4.nextBelowThreshold)
    assertFalse(r5.shouldNotify)
    assertFalse(r5.nextBelowThreshold)

    // Drops below again after recovery: fires again
    val r6 = ThresholdAlertEvaluator.evaluate(monitor, latestValue = 1.90, wasBelowThreshold = r5.nextBelowThreshold)
    assertTrue(r6.shouldNotify)
    assertTrue(r6.nextBelowThreshold)
  }

  @Test
  fun `disabled or missing threshold never triggers notification`() {
    val disabled = monitorWithAlert(enabled = false, threshold = 5.0)
    val evalDisabled = ThresholdAlertEvaluator.evaluate(disabled, latestValue = 0.5, wasBelowThreshold = false)
    assertFalse(evalDisabled.shouldNotify)
    assertFalse(evalDisabled.nextBelowThreshold)

    val nullThreshold = monitorWithAlert(enabled = true, threshold = null)
    val evalNull = ThresholdAlertEvaluator.evaluate(nullThreshold, latestValue = 0.5, wasBelowThreshold = false)
    assertFalse(evalNull.shouldNotify)
    assertFalse(evalNull.nextBelowThreshold)
  }
}
