package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AxisTickEngine
import com.example.data.DataViewport
import com.example.data.PinchAxisMode
import com.example.data.PlotSeriesProcessor
import com.example.data.PressurePoint
import com.example.data.ScientificFormatter
import com.example.data.ThingSpeakConfig
import com.example.data.ThingSpeakParser
import com.example.data.YAxisMode
import com.example.ui.theme.LocalPlotColors
import com.example.ui.theme.MonoNumericStyle
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10

@Composable
fun PressureTimePlot(
  segments: List<List<PressurePoint>>,
  unitLabel: String = ThingSpeakConfig.DEFAULT_UNIT_LABEL,
  alertThreshold: Double? = null,
  viewport: DataViewport,
  onViewportChange: (DataViewport) -> Unit,
  onResetView: () -> Unit,
  channelId: Long = ThingSpeakConfig.DEFAULT_CHANNEL_ID,
  fieldNumber: Int = ThingSpeakConfig.DEFAULT_FIELD_NUMBER,
  modifier: Modifier = Modifier,
) {
  val isDerivative = viewport.yMode == YAxisMode.LINEAR_DERIVATIVE
  val effectiveLogScale = viewport.yMode == YAxisMode.LOG_PRESSURE
  val allowNegativeY = viewport.allowNegativeY

  var selectedEntryId by remember(channelId, fieldNumber, isDerivative) { mutableStateOf<Long?>(null) }
  var lastTapTimeMillis by remember { mutableLongStateOf(0L) }

  val points = remember(segments) { segments.flatten() }

  if (points.isEmpty()) {
    EmptyPlotState(
      isDerivative = isDerivative,
      channelId = channelId,
      fieldNumber = fieldNumber,
      modifier = modifier,
    )
    return
  }

  val dataMinTime = points.first().timestampMillis
  val dataMaxTime = points.last().timestampMillis
  val medianIntervalMs = remember(points) { PlotSeriesProcessor.computeMedianIntervalMs(points) }

  val yTicks =
    remember(viewport.yMinDisplay, viewport.yMaxDisplay, viewport.yMode, unitLabel) {
      if (effectiveLogScale) {
        AxisTickEngine.computeLogYTicks(
          logMin = viewport.yMinDisplay,
          logMax = viewport.yMaxDisplay,
          unitLabel = unitLabel,
        )
      } else {
        AxisTickEngine.computeLinearYTicks(
          yMin = viewport.yMinDisplay,
          yMax = viewport.yMaxDisplay,
          unitLabel = unitLabel,
          allowNegativeY = allowNegativeY,
          targetTickCount = 5,
        )
      }
    }

  val timeTicks =
    remember(viewport.xMinMillis, viewport.xMaxMillis) {
      AxisTickEngine.computeTimeTicks(
        xMinMillis = viewport.xMinMillis,
        xMaxMillis = viewport.xMaxMillis,
        targetCount = 4,
      )
    }

  val visibleStats =
    remember(points, viewport.xMinMillis, viewport.xMaxMillis) {
      PlotSeriesProcessor.computeVisibleStats(points, viewport.xMinMillis, viewport.xMaxMillis)
    }

  val selectedPoint =
    remember(points, selectedEntryId, viewport.xMinMillis, viewport.xMaxMillis) {
      val id = selectedEntryId ?: return@remember null
      points.firstOrNull { it.entryId == id && it.timestampMillis in viewport.xMinMillis..viewport.xMaxMillis }
    }

  val currentViewport by rememberUpdatedState(viewport)
  val currentOnViewportChange by rememberUpdatedState(onViewportChange)
  val currentOnResetView by rememberUpdatedState(onResetView)
  val currentPoints by rememberUpdatedState(points)
  val currentDataMinTime by rememberUpdatedState(dataMinTime)
  val currentDataMaxTime by rememberUpdatedState(dataMaxTime)
  val currentMedianIntervalMs by rememberUpdatedState(medianIntervalMs)

  val density = LocalDensity.current
  val minLeftGutterPx = with(density) { 54.dp.toPx() }
  val tickLabelGapPx = with(density) { 6.dp.toPx() }
  val rightPadPx = with(density) { 8.dp.toPx() }
  val topPadPx = with(density) { 10.dp.toPx() }
  val bottomGutterPx = with(density) { 22.dp.toPx() }
  val minPinchSepPx = with(density) { 18.dp.toPx() }

  val textMeasurer = rememberTextMeasurer()
  val tickTextStyle =
    MonoNumericStyle.copy(
      fontSize = 10.5.sp,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

  // Memoize TextMeasurer layouts per tick set and compute dynamic left gutter width so deep-zoom
  // Log Y labels (e.g. 2.25×10^-8) never clip on compact screens.
  val measuredYTicks =
    remember(yTicks.majorTicks, tickTextStyle) {
      yTicks.majorTicks
        .sortedByDescending { it.coordinate }
        .map { tick ->
          tick to textMeasurer.measure(text = tick.annotatedLabel, style = tickTextStyle)
        }
    }
  val measuredTimeTicks =
    remember(timeTicks, tickTextStyle) {
      timeTicks.map { tTick ->
        tTick to textMeasurer.measure(text = tTick.label, style = tickTextStyle)
      }
    }
  val leftGutterPx =
    remember(measuredYTicks, minLeftGutterPx, tickLabelGapPx) {
      val widestTickPx = measuredYTicks.maxOfOrNull { it.second.size.width.toFloat() } ?: 0f
      maxOf(minLeftGutterPx, widestTickPx + tickLabelGapPx + 4f)
    }
  val leftGutterDp = with(density) { leftGutterPx.toDp() }
  val currentLeftGutterPx by rememberUpdatedState(leftGutterPx)

  val plotColors = LocalPlotColors.current
  val traceColor = plotColors.traceColor
  val majorGridColor = plotColors.majorGridColor
  val minorGridColor = plotColors.minorGridColor
  val plotCanvasBg = MaterialTheme.colorScheme.surfaceVariant
  val plotBorderColor = plotColors.cardBorder
  val zeroLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
  val alertLineColor = MaterialTheme.colorScheme.tertiary
  val crosshairColor = MaterialTheme.colorScheme.onSurface
  val dotInnerSurface = MaterialTheme.colorScheme.surfaceVariant

  Column(modifier = modifier) {
    // Top strip: Y-axis power-of-10 scale badge (hidden in Log Y) + visible Min/Avg/Max or crosshair
    Row(
      modifier = Modifier.fillMaxWidth().height(34.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      if (!effectiveLogScale && yTicks.annotatedTopScaleHeader.isNotEmpty()) {
        Surface(
          shape = RoundedCornerShape(8.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.testTag("plot_y_scale_header"),
        ) {
          Text(
            text = yTicks.annotatedTopScaleHeader,
            style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
      } else {
        Spacer(modifier = Modifier.size(4.dp))
      }

      if (selectedPoint != null) {
        val selectedLabel =
          remember(selectedPoint.scaledValue, selectedPoint.timestampMillis, unitLabel) {
            buildAnnotatedString {
              append(ScientificFormatter.annotatedCompact(selectedPoint.scaledValue, unitLabel))
              append(" · ")
              append(ThingSpeakParser.formatExactTimestamp(selectedPoint.timestampMillis))
            }
          }
        Surface(
          onClick = { selectedEntryId = null },
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier =
            Modifier.padding(start = 8.dp)
              .minimumInteractiveComponentSize()
              .testTag("plot_selected_point_badge"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = selectedLabel,
              style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
              imageVector = Icons.Outlined.Close,
              contentDescription = stringResource(R.string.cd_clear_selection),
              modifier = Modifier.size(14.dp),
            )
          }
        }
      } else if (visibleStats != null) {
        val statsAnnotated =
          remember(visibleStats) {
            buildAnnotatedString {
              append("Min ")
              append(ScientificFormatter.annotatedCompact(visibleStats.min, decimals = 1))
              append(" · Avg ")
              append(ScientificFormatter.annotatedCompact(visibleStats.avg, decimals = 1))
              append(" · Max ")
              append(ScientificFormatter.annotatedCompact(visibleStats.max, decimals = 1))
            }
          }
        Text(
          text = statsAnnotated,
          style = MonoNumericStyle.copy(fontSize = 10.5.sp),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          textAlign = TextAlign.End,
          modifier = Modifier.weight(1f).padding(start = 8.dp).testTag("plot_visible_stats"),
        )
      }
    }

    Spacer(modifier = Modifier.height(4.dp))

    // Main interactive plot area with Desmos angle-locked pinch & parent-scroll-safe 1-finger drag
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .weight(1f)
          .testTag("pressure_plot_canvas")
          .pointerInput(Unit) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
              val firstDown = awaitFirstDown(requireUnconsumed = false)
              val downPos = firstDown.position
              val activeLeftGutterPx = currentLeftGutterPx
              val totalW = size.width.toFloat().coerceAtLeast(1f)
              val totalH = size.height.toFloat().coerceAtLeast(1f)
              val plotW = (totalW - activeLeftGutterPx - rightPadPx).coerceAtLeast(1f)
              val plotH = (totalH - topPadPx - bottomGutterPx).coerceAtLeast(1f)
              val plotBottom = topPadPx + plotH

              val startedOnYAxis = downPos.x < activeLeftGutterPx && downPos.y <= plotBottom
              val startedOnXAxis = downPos.x >= activeLeftGutterPx && downPos.y > plotBottom

              var gestureViewport = currentViewport
              var wasDragged = false
              var wasMultiTouch = false
              var yieldedToParentScroll = false
              var dragOwnership = 0 // 0 = undecided, 1 = plot-owned, -1 = parent-scroll
              var prevPointerCount = 1
              var singleAnchorPos = downPos
              var lastSinglePos: Offset? = downPos
              var lockedPinchMode = PinchAxisMode.UNDECIDED
              var pinchStartSpanX: Float? = null
              var pinchStartSpanY: Float? = null
              var pinchPairIds: Pair<PointerId, PointerId>? = null
              var lastPinchPositions: Pair<Offset, Offset>? = null

              while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break

                val pointerCountChanged = pressed.size != prevPointerCount
                if (pointerCountChanged) {
                  val droppedFromMultiToSingle = prevPointerCount >= 2 && pressed.size == 1
                  lockedPinchMode = PinchAxisMode.UNDECIDED
                  pinchStartSpanX = null
                  pinchStartSpanY = null
                  pinchPairIds = null
                  lastPinchPositions = null
                  prevPointerCount = pressed.size
                  if (droppedFromMultiToSingle) {
                    // Reset pan anchor cleanly on 2-to-1 finger transition to prevent viewport jumps
                    val remainingPos = pressed[0].position
                    singleAnchorPos = remainingPos
                    lastSinglePos = remainingPos
                    dragOwnership = 1
                    wasDragged = true
                    pressed[0].consume()
                    continue
                  }
                }

                if (pressed.size >= 2) {
                  wasMultiTouch = true
                  wasDragged = true
                  selectedEntryId = null
                  lastSinglePos = null

                  val pairIds = pinchPairIds
                  val p0 =
                    if (pairIds != null) {
                      pressed.firstOrNull { it.id == pairIds.first } ?: pressed[0]
                    } else {
                      pressed[0]
                    }
                  val p1 =
                    if (pairIds != null) {
                      pressed.firstOrNull { it.id == pairIds.second && it.id != p0.id }
                        ?: pressed.first { it.id != p0.id }
                    } else {
                      pressed[1]
                    }
                  val currIds = p0.id to p1.id

                  if (pinchPairIds != currIds || lastPinchPositions == null || pinchStartSpanX == null || pinchStartSpanY == null) {
                    pinchPairIds = currIds
                    lastPinchPositions = p0.position to p1.position
                    pinchStartSpanX = abs(p1.position.x - p0.position.x)
                    pinchStartSpanY = abs(p1.position.y - p0.position.y)
                    lockedPinchMode = PinchAxisMode.UNDECIDED
                    pressed.forEach { if (it.positionChanged()) it.consume() }
                    continue
                  }

                  val (prev0, prev1) = lastPinchPositions!!
                  val curr0 = p0.position
                  val curr1 = p1.position
                  lastPinchPositions = curr0 to curr1

                  val prevDx = abs(prev1.x - prev0.x)
                  val currDx = abs(curr1.x - curr0.x)
                  val prevDy = abs(prev1.y - prev0.y)
                  val currDy = abs(curr1.y - curr0.y)

                  // Classify pinch orientation from CHANGE in separation (|Δdx|, |Δdy|) so staggered
                  // thumbs zooming OUT on X lock cleanly to X_ONLY instead of flipping to Y_ONLY.
                  if (lockedPinchMode == PinchAxisMode.UNDECIDED) {
                    val deltaSpanX = abs(currDx - pinchStartSpanX!!)
                    val deltaSpanY = abs(currDy - pinchStartSpanY!!)
                    if (hypot(deltaSpanX, deltaSpanY) >= touchSlop) {
                      lockedPinchMode = DataViewport.classifyPinchAxis(deltaSpanX, deltaSpanY)
                    }
                  }

                  val activeLock = lockedPinchMode
                  val scaleX =
                    if (activeLock == PinchAxisMode.X_ONLY || activeLock == PinchAxisMode.BOTH) {
                      if (prevDx >= minPinchSepPx && currDx >= minPinchSepPx) {
                        (currDx / prevDx).toDouble()
                      } else {
                        exp(((currDx - prevDx) / (plotW * 0.35f)).toDouble())
                      }
                    } else {
                      1.0
                    }

                  val scaleY =
                    if (activeLock == PinchAxisMode.Y_ONLY || activeLock == PinchAxisMode.BOTH) {
                      if (prevDy >= minPinchSepPx && currDy >= minPinchSepPx) {
                        (currDy / prevDy).toDouble()
                      } else {
                        exp(((currDy - prevDy) / (plotH * 0.35f)).toDouble())
                      }
                    } else {
                      1.0
                    }

                  val currCentroid = (curr0 + curr1) * 0.5f
                  val prevCentroid = (prev0 + prev1) * 0.5f
                  val panDelta = currCentroid - prevCentroid

                  val focusX = ((currCentroid.x - activeLeftGutterPx) / plotW).toDouble().coerceIn(0.0, 1.0)
                  val focusY = ((currCentroid.y - topPadPx) / plotH).toDouble().coerceIn(0.0, 1.0)

                  val panX = if (activeLock == PinchAxisMode.Y_ONLY) 0f else panDelta.x
                  val panY = if (activeLock == PinchAxisMode.X_ONLY) 0f else panDelta.y

                  val afterPan =
                    gestureViewport.panByPixels(
                      deltaXPx = panX,
                      deltaYPx = panY,
                      widthPx = plotW,
                      heightPx = plotH,
                      dataMinMillis = currentDataMinTime,
                      dataMaxMillis = currentDataMaxTime,
                      points = currentPoints,
                      medianIntervalMs = currentMedianIntervalMs,
                    )

                  val afterZoom =
                    afterPan.zoomAt(
                      scaleX = scaleX,
                      scaleY = scaleY,
                      focusXFraction = focusX,
                      focusYFraction = focusY,
                      dataMinMillis = currentDataMinTime,
                      dataMaxMillis = currentDataMaxTime,
                      points = currentPoints,
                      medianIntervalMs = currentMedianIntervalMs,
                    )

                  gestureViewport = afterZoom
                  currentOnViewportChange(afterZoom)
                  pressed.forEach { if (it.positionChanged()) it.consume() }
                } else {
                  val p = pressed[0]
                  val prevPos = lastSinglePos ?: p.previousPosition
                  val delta = p.position - prevPos
                  lastSinglePos = p.position

                  val totalDx = abs(p.position.x - singleAnchorPos.x)
                  val totalDy = abs(p.position.y - singleAnchorPos.y)
                  val moved = hypot(totalDx, totalDy)

                  // Evaluate |dx| vs |dy| at touch slop BEFORE consuming so parent vertical scroll
                  // passes through cleanly when Auto-Y is enabled.
                  if (dragOwnership == 0 && moved > touchSlop) {
                    if (startedOnYAxis || startedOnXAxis) {
                      dragOwnership = 1
                      wasDragged = true
                      selectedEntryId = null
                    } else if (gestureViewport.autoY && totalDy > totalDx * 1.15f) {
                      dragOwnership = -1
                      yieldedToParentScroll = true
                    } else {
                      dragOwnership = 1
                      wasDragged = true
                      selectedEntryId = null
                    }
                  }

                  if (dragOwnership == 1 && (delta.x != 0f || delta.y != 0f)) {
                    val next =
                      when {
                        startedOnYAxis && !wasMultiTouch -> {
                          val scaleY = exp(-delta.y.toDouble() / 160.0)
                          gestureViewport.zoomAt(
                            scaleX = 1.0,
                            scaleY = scaleY,
                            focusXFraction = 0.5,
                            focusYFraction = 0.5,
                            dataMinMillis = currentDataMinTime,
                            dataMaxMillis = currentDataMaxTime,
                            points = currentPoints,
                            medianIntervalMs = currentMedianIntervalMs,
                          )
                        }
                        startedOnXAxis && !wasMultiTouch -> {
                          val scaleX = exp(delta.x.toDouble() / 160.0)
                          gestureViewport.zoomAt(
                            scaleX = scaleX,
                            scaleY = 1.0,
                            focusXFraction = 0.5,
                            focusYFraction = 0.5,
                            dataMinMillis = currentDataMinTime,
                            dataMaxMillis = currentDataMaxTime,
                            points = currentPoints,
                            medianIntervalMs = currentMedianIntervalMs,
                          )
                        }
                        else -> {
                          gestureViewport.panByPixels(
                            deltaXPx = delta.x,
                            deltaYPx = if (gestureViewport.autoY) 0f else delta.y,
                            widthPx = plotW,
                            heightPx = plotH,
                            dataMinMillis = currentDataMinTime,
                            dataMaxMillis = currentDataMaxTime,
                            points = currentPoints,
                            medianIntervalMs = currentMedianIntervalMs,
                          )
                        }
                      }
                    gestureViewport = next
                    currentOnViewportChange(next)
                    p.consume()
                  }
                }
              }

              // Tap-to-inspect (re-tapping selected point dismisses) or double-tap reset
              if (!wasDragged && !wasMultiTouch && !yieldedToParentScroll && !startedOnYAxis && !startedOnXAxis) {
                val now = System.currentTimeMillis()
                if (now - lastTapTimeMillis <= 300L) {
                  lastTapTimeMillis = 0L
                  selectedEntryId = null
                  currentOnResetView()
                } else {
                  lastTapTimeMillis = now
                  val pts = currentPoints
                  val vp = currentViewport
                  if (pts.isNotEmpty()) {
                    val fracX = ((downPos.x - activeLeftGutterPx) / plotW).toDouble().coerceIn(0.0, 1.0)
                    val targetTime = vp.xMinMillis + (fracX * vp.xSpanMillis).toLong()
                    val visible = pts.filter { it.timestampMillis in vp.xMinMillis..vp.xMaxMillis }
                    val candidatePool = if (visible.isNotEmpty()) visible else pts
                    val nearest =
                      candidatePool.minByOrNull { abs(it.timestampMillis - targetTime) }
                    val nearestId = nearest?.entryId
                    selectedEntryId = if (nearestId != null && nearestId == selectedEntryId) null else nearestId
                  }
                }
              }
            }
          },
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val totalW = size.width
        val totalH = size.height
        if (totalW <= leftGutterPx + rightPadPx + 4f || totalH <= topPadPx + bottomGutterPx + 4f) {
          return@Canvas
        }

        val plotLeft = leftGutterPx
        val plotTop = topPadPx
        val plotW = totalW - leftGutterPx - rightPadPx
        val plotH = totalH - topPadPx - bottomGutterPx
        val plotRight = plotLeft + plotW
        val plotBottom = plotTop + plotH

        val xSpan = viewport.xSpanMillis.toDouble().coerceAtLeast(1.0)
        val ySpan = viewport.ySpanDisplay.coerceAtLeast(1e-30)

        fun mapX(timestampMillis: Long): Float =
          (plotLeft + ((timestampMillis - viewport.xMinMillis).toDouble() / xSpan) * plotW).toFloat()

        fun mapYCoord(coord: Double): Float {
          val norm = ((coord - viewport.yMinDisplay) / ySpan).toFloat()
          return plotBottom - norm * plotH
        }

        // Neutral crisp plot background
        val cornerRad = CornerRadius(12.dp.toPx(), 12.dp.toPx())
        drawRoundRect(
          color = plotCanvasBg,
          topLeft = Offset(plotLeft, plotTop),
          size = Size(plotW, plotH),
          cornerRadius = cornerRad,
        )

        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
        val fineDashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)

        clipRect(left = plotLeft, top = plotTop, right = plotRight, bottom = plotBottom) {
          // 1. Minor horizontal gridlines (2..9 log subdivisions or linear half-steps)
          for (minorCoord in yTicks.minorGridCoordinates) {
            val yPx = mapYCoord(minorCoord)
            if (yPx in plotTop..plotBottom) {
              drawLine(
                color = minorGridColor,
                start = Offset(plotLeft, yPx),
                end = Offset(plotRight, yPx),
                strokeWidth = 0.8.dp.toPx(),
              )
            }
          }

          // 2. Major horizontal gridlines
          for (tick in yTicks.majorTicks) {
            val yPx = mapYCoord(tick.coordinate)
            if (yPx in plotTop..plotBottom) {
              drawLine(
                color = majorGridColor,
                start = Offset(plotLeft, yPx),
                end = Offset(plotRight, yPx),
                strokeWidth = 1.dp.toPx(),
              )
            }
          }

          // 3. Major vertical clock gridlines
          for (tTick in timeTicks) {
            val xPx = mapX(tTick.timestampMillis)
            if (xPx in plotLeft..plotRight) {
              drawLine(
                color = majorGridColor,
                start = Offset(xPx, plotTop),
                end = Offset(xPx, plotBottom),
                strokeWidth = 1.dp.toPx(),
              )
            }
          }

          // 4. Zero reference baseline in Derivative mode
          val zeroY = mapYCoord(0.0)
          if (isDerivative && zeroY in plotTop..plotBottom) {
            drawLine(
              color = zeroLineColor,
              start = Offset(plotLeft, zeroY),
              end = Offset(plotRight, zeroY),
              strokeWidth = 1.3.dp.toPx(),
            )
          }

          // 5. Amber dashed low-pressure alert threshold line (Linear and Log Y)
          if (!isDerivative && alertThreshold != null && alertThreshold.isFinite()) {
            val thresholdCoord =
              if (effectiveLogScale) {
                if (alertThreshold > 0.0) log10(alertThreshold) else null
              } else {
                alertThreshold
              }
            if (thresholdCoord != null) {
              val threshY = mapYCoord(thresholdCoord)
              if (threshY in plotTop..plotBottom) {
                drawLine(
                  color = alertLineColor.copy(alpha = 0.9f),
                  start = Offset(plotLeft, threshY),
                  end = Offset(plotRight, threshY),
                  strokeWidth = 1.75.dp.toPx(),
                  pathEffect = dashEffect,
                )
              }
            }
          }

          // 6. Contiguous segmented traces (never bridge across offline gaps or Log <= 0 readings)
          val baselineY =
            if (isDerivative) zeroY.coerceIn(plotTop, plotBottom) else plotBottom

          val areaBrush =
            Brush.verticalGradient(
              colors =
                listOf(
                  traceColor.copy(alpha = 0.16f),
                  traceColor.copy(alpha = 0.02f),
                  Color.Transparent,
                ),
              startY = plotTop,
              endY = plotBottom,
            )

          for (segment in segments) {
            val screenSeg = ArrayList<Offset>(segment.size)
            for (pt in segment) {
              val yCoord =
                if (effectiveLogScale) {
                  if (pt.scaledValue > 0.0 && pt.scaledValue.isFinite()) log10(pt.scaledValue) else null
                } else {
                  pt.scaledValue.takeIf { it.isFinite() }
                }
              if (yCoord != null) {
                screenSeg.add(Offset(mapX(pt.timestampMillis), mapYCoord(yCoord)))
              }
            }

            if (screenSeg.size >= 2) {
              val linePath = Path()
              val fillPath = Path()
              linePath.moveTo(screenSeg.first().x, screenSeg.first().y)
              fillPath.moveTo(screenSeg.first().x, baselineY)
              fillPath.lineTo(screenSeg.first().x, screenSeg.first().y)
              for (i in 1 until screenSeg.size) {
                linePath.lineTo(screenSeg[i].x, screenSeg[i].y)
                fillPath.lineTo(screenSeg[i].x, screenSeg[i].y)
              }
              fillPath.lineTo(screenSeg.last().x, baselineY)
              fillPath.close()

              drawPath(path = fillPath, brush = areaBrush)
              drawPath(
                path = linePath,
                color = traceColor,
                style =
                  Stroke(
                    width = 2.25.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                  ),
              )
            } else if (screenSeg.size == 1) {
              drawCircle(color = traceColor, radius = 3.5.dp.toPx(), center = screenSeg.first())
            }
          }

          // Crosshair for tapped point
          if (selectedPoint != null) {
            val selYCoord =
              if (effectiveLogScale) {
                if (selectedPoint.scaledValue > 0.0) log10(selectedPoint.scaledValue) else null
              } else {
                selectedPoint.scaledValue
              }
            if (selYCoord != null) {
              val sx = mapX(selectedPoint.timestampMillis)
              val sy = mapYCoord(selYCoord)
              drawLine(
                color = crosshairColor.copy(alpha = 0.55f),
                start = Offset(sx, plotTop),
                end = Offset(sx, plotBottom),
                strokeWidth = 1.25.dp.toPx(),
                pathEffect = fineDashEffect,
              )
              drawLine(
                color = crosshairColor.copy(alpha = 0.35f),
                start = Offset(plotLeft, sy),
                end = Offset(plotRight, sy),
                strokeWidth = 1.dp.toPx(),
                pathEffect = fineDashEffect,
              )
              drawCircle(
                color = traceColor.copy(alpha = 0.26f),
                radius = 9.dp.toPx(),
                center = Offset(sx, sy),
              )
              drawCircle(
                color = dotInnerSurface,
                radius = 5.5.dp.toPx(),
                center = Offset(sx, sy),
              )
              drawCircle(
                color = traceColor,
                radius = 3.5.dp.toPx(),
                center = Offset(sx, sy),
              )
            }
          }
        }

        // Crisp hairline border around plot canvas
        drawRoundRect(
          color = plotBorderColor,
          topLeft = Offset(plotLeft, plotTop),
          size = Size(plotW, plotH),
          cornerRadius = cornerRad,
          style = Stroke(width = 1.dp.toPx()),
        )

        // Latest reading dot drawn above the border so it is never sliced in half at plotRight
        if (selectedPoint == null) {
          val latestPt = points.lastOrNull()
          val latestYCoord =
            latestPt?.let { pt ->
              if (effectiveLogScale) {
                if (pt.scaledValue > 0.0 && pt.scaledValue.isFinite()) log10(pt.scaledValue) else null
              } else {
                pt.scaledValue.takeIf { it.isFinite() }
              }
            }
          if (latestPt != null && latestYCoord != null) {
            val lx = mapX(latestPt.timestampMillis)
            val ly = mapYCoord(latestYCoord)
            if (lx in (plotLeft - 1f)..(plotRight + 1f) && ly in (plotTop - 1f)..(plotBottom + 1f)) {
              drawCircle(
                color = traceColor.copy(alpha = 0.22f),
                radius = 8.dp.toPx(),
                center = Offset(lx, ly),
              )
              drawCircle(
                color = dotInnerSurface,
                radius = 5.dp.toPx(),
                center = Offset(lx, ly),
              )
              drawCircle(
                color = traceColor,
                radius = 3.2.dp.toPx(),
                center = Offset(lx, ly),
              )
            }
          }
        }

        // Draw memoized Y-axis tick labels centered vertically on major horizontal gridlines
        var lastDrawnYLabelBottom = Float.NEGATIVE_INFINITY
        val yLabelMinGap = 4.dp.toPx()
        for ((tick, layout) in measuredYTicks) {
          val yPx = mapYCoord(tick.coordinate)
          if (yPx < plotTop - 2f || yPx > plotBottom + 2f) continue
          val textTop = (yPx - layout.size.height / 2f).coerceIn(plotTop - 2f, plotBottom - layout.size.height + 2f)
          if (textTop < lastDrawnYLabelBottom + yLabelMinGap) continue
          val textLeft = (plotLeft - tickLabelGapPx - layout.size.width).coerceAtLeast(0f)
          drawText(textLayoutResult = layout, topLeft = Offset(textLeft, textTop))
          lastDrawnYLabelBottom = textTop + layout.size.height
        }

        // Draw memoized clock-aligned X-axis tick labels centered beneath vertical gridlines
        var lastDrawnXLabelRight = Float.NEGATIVE_INFINITY
        val xLabelMinGap = 10.dp.toPx()
        val xLabelTop = plotBottom + 4.dp.toPx()
        for ((tTick, layout) in measuredTimeTicks) {
          val xPx = mapX(tTick.timestampMillis)
          if (xPx < plotLeft + 6f || xPx > plotRight - 6f) continue
          val textLeft = (xPx - layout.size.width / 2f).coerceIn(plotLeft, plotRight - layout.size.width)
          if (textLeft < lastDrawnXLabelRight + xLabelMinGap) continue
          drawText(textLayoutResult = layout, topLeft = Offset(textLeft, xLabelTop))
          lastDrawnXLabelRight = textLeft + layout.size.width
        }
      }
    }

    // Crisp start & end date-time edge bounds aligned with dynamic left gutter
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = leftGutterDp, end = 8.dp, top = 2.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      val span = viewport.xSpanMillis
      Text(
        text = ThingSpeakParser.formatRangeEdgeTimestamp(viewport.xMinMillis, span),
        style = MonoNumericStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("plot_range_start_time"),
      )
      Text(
        text = ThingSpeakParser.formatRangeEdgeTimestamp(viewport.xMaxMillis, span),
        style = MonoNumericStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("plot_range_end_time"),
      )
    }
  }
}

@Composable
private fun EmptyPlotState(
  isDerivative: Boolean,
  channelId: Long,
  fieldNumber: Int,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxSize().padding(24.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Surface(
      shape = RoundedCornerShape(16.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      modifier = Modifier.size(52.dp),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          imageVector = Icons.Outlined.ShowChart,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(26.dp),
        )
      }
    }
    Spacer(modifier = Modifier.height(12.dp))
    Text(
      text =
        if (isDerivative) {
          stringResource(R.string.derivative_insufficient_title)
        } else {
          stringResource(R.string.empty_feed_title, fieldNumber)
        },
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
      text =
        if (isDerivative) {
          stringResource(R.string.derivative_insufficient_subtitle)
        } else {
          stringResource(R.string.empty_feed_subtitle, channelId)
        },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}
