package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.python.PlotSeries
import com.example.python.PyPlotFigure
import com.example.python.PyPlotModuleFactory
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlotViewerPane(
    plots: List<PyPlotFigure>,
    onSavePng: (PyPlotFigure) -> Unit,
    onClearPlots: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSyntaxPalette.current
    var selectedIdx by remember { mutableIntStateOf(0) }

    LaunchedEffect(plots.size) {
        if (plots.isNotEmpty()) {
            selectedIdx = plots.lastIndex
        } else {
            selectedIdx = 0
        }
    }

    if (plots.isEmpty()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxSize()
                .background(palette.consoleBg)
                .padding(20.dp)
                .testTag("plot_viewer_empty")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ShowChart,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    text = "No matplotlib plots yet",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Use import matplotlib.pyplot as plt and plt.show() to render charts offline.",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = palette.comment
                )
            }
        }
        return
    }

    val safeIdx = selectedIdx.coerceIn(0, plots.lastIndex)
    val selected = plots[safeIdx]
    var frameIndex by remember(selected) { mutableIntStateOf(0) }
    LaunchedEffect(selected) {
        if (selected.frames.size > 1) {
            while (true) {
                kotlinx.coroutines.delay(selected.intervalMs)
                if (frameIndex == selected.frames.lastIndex && !selected.repeat) break
                frameIndex = (frameIndex + 1) % selected.frames.size
            }
        }
    }
    val figure = selected.frames.getOrNull(frameIndex) ?: selected

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.consoleBg)
            .padding(8.dp)
            .testTag("plot_viewer_pane")
    ) {
        // Plot selector + Save PNG + Clear controls
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
            ) {
                plots.forEachIndexed { idx, fig ->
                    val active = idx == safeIdx
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .border(
                                1.dp,
                                if (active) MaterialTheme.colorScheme.primary else palette.border,
                                RoundedCornerShape(8.dp)
                            )
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { selectedIdx = idx }
                    ) {
                        Text(
                            text = fig.title.takeIf { it.isNotBlank() }?.take(18) ?: "Figure ${idx + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            IconButton(
                onClick = { onSavePng(figure) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("save_plot_png_button")
            ) {
                Icon(
                    imageVector = Icons.Default.SaveAlt,
                    contentDescription = "Save plot as PNG",
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            IconButton(
                onClick = onClearPlots,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("clear_plots_button")
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Clear plots",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Title
        if (figure.title.isNotEmpty()) {
            Text(
                text = figure.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 2.dp, bottom = 4.dp)
            )
        }

        // Canvas chart card
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.75f))
                .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                .padding(8.dp)
        ) {
            PlotCanvas(
                figure = figure,
                axisColor = palette.border,
                gridColor = palette.border.copy(alpha = 0.35f),
                labelColor = palette.comment,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Legend strip if enabled
        val legendEntries = remember(figure) {
            figure.series.mapIndexedNotNull { idx, s ->
                s.label?.takeIf { it.isNotBlank() }?.let { lbl ->
                    val hex = s.colorHex ?: PyPlotModuleFactory.DEFAULT_PALETTE[idx % PyPlotModuleFactory.DEFAULT_PALETTE.size]
                    Color(hex) to lbl
                }
            }
        }
        if (figure.showLegend && legendEntries.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, start = 4.dp, end = 4.dp)
            ) {
                legendEntries.forEach { (col, lbl) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(col, CircleShape)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = lbl,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlotCanvas(
    figure: PyPlotFigure,
    axisColor: Color,
    gridColor: Color,
    labelColor: Color,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val tickStyle = remember(labelColor) {
        TextStyle(
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = labelColor
        )
    }
    val axisLabelStyle = remember(labelColor) {
        TextStyle(
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = labelColor
        )
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w < 40f || h < 40f) return@Canvas
        if (figure.panels.isNotEmpty()) {
            drawIntoCanvas { canvas ->
                com.example.python.PlotBitmapExporter.drawFigure(canvas.nativeCanvas, figure.copy(title = ""), w, h)
            }
            return@Canvas
        }

        val pieOnly = figure.series.size == 1 && figure.series[0] is PlotSeries.Pie
        if (pieOnly) {
            val pie = figure.series[0] as PlotSeries.Pie
            val total = pie.values.sum().takeIf { it > 0.0 } ?: return@Canvas
            val radius = min(w * 0.30f, h * 0.38f)
            val cx = w * 0.38f
            val cy = h * 0.5f
            val topLeft = Offset(cx - radius, cy - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            var startAngle = -90f
            pie.values.forEachIndexed { i, v ->
                val sweep = ((v / total) * 360.0).toFloat()
                val col = Color(PyPlotModuleFactory.DEFAULT_PALETTE[i % PyPlotModuleFactory.DEFAULT_PALETTE.size])
                drawArc(
                    color = col,
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = true,
                    topLeft = topLeft,
                    size = arcSize
                )
                val lx = cx + radius + 24f
                val ly = 24f + i * 28f
                if (ly < h - 20f && lx < w - 40f) {
                    drawCircle(col, radius = 6f, center = Offset(lx, ly + 8f))
                    val pct = String.format(Locale.US, "%.1f%%", (v / total) * 100.0)
                    val lbl = pie.labels.getOrNull(i) ?: "Item ${i + 1}"
                    val txt = if (pie.showPercent) "$lbl ($pct)" else lbl
                    val res = textMeasurer.measure(txt.take(18), tickStyle)
                    drawText(res, topLeft = Offset(lx + 12f, ly))
                }
                startAngle += sweep
            }
            return@Canvas
        }

        val padLeft = if (figure.yLabel.isNotEmpty()) 58.dp.toPx() else 44.dp.toPx()
        val padRight = 16.dp.toPx()
        val padTop = 12.dp.toPx()
        val padBottom = if (figure.xLabel.isNotEmpty()) 40.dp.toPx() else 26.dp.toPx()

        val plotLeft = padLeft
        val plotTop = padTop
        val plotRight = (w - padRight).coerceAtLeast(plotLeft + 20f)
        val plotBottom = (h - padBottom).coerceAtLeast(plotTop + 20f)
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        val barSeries = figure.series.filterIsInstance<PlotSeries.Bar>()
        val isHorizontalBar = barSeries.isNotEmpty() && barSeries.all { it.horizontal }
        val isVerticalBar = barSeries.isNotEmpty() && !isHorizontalBar

        val xs = mutableListOf<Double>()
        val ys = mutableListOf<Double>()
        for (s in figure.series) {
            when (s) {
                is PlotSeries.Image -> {
                    xs.addAll(listOf(-0.5, s.cols - 0.5))
                    ys.addAll(listOf(-0.5, s.rows - 0.5))
                }
                is PlotSeries.Line -> { xs.addAll(s.x); ys.addAll(s.y) }
                is PlotSeries.Scatter -> { xs.addAll(s.x); ys.addAll(s.y) }
                is PlotSeries.Bar -> {
                    if (s.horizontal) {
                        xs.add(0.0); xs.addAll(s.values)
                        ys.add(0.0); ys.add(s.categories.size.toDouble())
                    } else {
                        xs.add(0.0); xs.add(s.categories.size.toDouble())
                        ys.add(0.0); ys.addAll(s.values)
                    }
                }
                is PlotSeries.Hist -> {
                    xs.addAll(s.binEdges)
                    ys.add(0.0); ys.addAll(s.counts)
                }
                is PlotSeries.Pie -> Unit
            }
        }
        val finiteX = xs.filter { it.isFinite() }
        val finiteY = ys.filter { it.isFinite() }
        var xMin = figure.xLim?.first ?: finiteX.minOrNull() ?: 0.0
        var xMax = figure.xLim?.second ?: finiteX.maxOrNull() ?: 1.0
        var yMin = figure.yLim?.first ?: finiteY.minOrNull() ?: 0.0
        var yMax = figure.yLim?.second ?: finiteY.maxOrNull() ?: 1.0
        if (xMax <= xMin) { xMin -= 1.0; xMax += 1.0 }
        if (figure.yLim == null && figure.series.filterIsInstance<PlotSeries.Image>().firstOrNull()?.upper == true) {
            val swap = yMin
            yMin = yMax
            yMax = swap
        }
        if (yMax == yMin) { yMin -= 1.0; yMax += 1.0 }
        if (!isHorizontalBar && figure.yLim == null && figure.series.none { it is PlotSeries.Image }) {
            val pad = (yMax - yMin) * 0.08
            if (!isVerticalBar || yMin < 0.0) yMin -= pad
            yMax += pad
        }

        fun mapX(x: Double): Float {
            val t = if (xMax == xMin) 0.5 else (x - xMin) / (xMax - xMin)
            return plotLeft + (t * plotW).toFloat()
        }

        fun mapY(y: Double): Float {
            val t = if (yMax == yMin) 0.5 else (y - yMin) / (yMax - yMin)
            return plotBottom - (t * plotH).toFloat()
        }

        // Grid + axis ticks
        val steps = 4
        for (i in 0..steps) {
            val frac = i / steps.toFloat()
            val py = plotBottom - frac * plotH
            val yVal = yMin + frac * (yMax - yMin)
            if (figure.showGrid) {
                drawLine(gridColor, Offset(plotLeft, py), Offset(plotRight, py), strokeWidth = 1f)
            }
            if (!isHorizontalBar) {
                val measured = textMeasurer.measure(formatAxisTick(yVal), tickStyle)
                drawText(
                    measured,
                    topLeft = Offset((plotLeft - measured.size.width - 6f).coerceAtLeast(0f), py - measured.size.height / 2f)
                )
            }

            val px = plotLeft + frac * plotW
            val xVal = xMin + frac * (xMax - xMin)
            if (figure.showGrid) {
                drawLine(gridColor, Offset(px, plotTop), Offset(px, plotBottom), strokeWidth = 1f)
            }
            if (!isVerticalBar) {
                val measured = textMeasurer.measure(formatAxisTick(xVal), tickStyle)
                drawText(
                    measured,
                    topLeft = Offset((px - measured.size.width / 2f).coerceIn(0f, w - measured.size.width), plotBottom + 4f)
                )
            }
        }

        drawRect(
            color = axisColor,
            topLeft = Offset(plotLeft, plotTop),
            size = Size(plotW, plotH),
            style = Stroke(width = 1.5f)
        )

        // Reference lines
        for (ref in figure.refLines) {
            val col = Color(ref.colorHex ?: 0xFFF87171L)
            val effect = if (ref.dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) else null
            if (ref.isHorizontal) {
                val py = mapY(ref.value).coerceIn(plotTop, plotBottom)
                drawLine(col, Offset(plotLeft, py), Offset(plotRight, py), strokeWidth = 1.8f, pathEffect = effect)
            } else {
                val px = mapX(ref.value).coerceIn(plotLeft, plotRight)
                drawLine(col, Offset(px, plotTop), Offset(px, plotBottom), strokeWidth = 1.8f, pathEffect = effect)
            }
        }

        // Data series
        figure.series.forEachIndexed { idx, s ->
            val col = Color(s.colorHex ?: PyPlotModuleFactory.DEFAULT_PALETTE[idx % PyPlotModuleFactory.DEFAULT_PALETTE.size])
            when (s) {
                is PlotSeries.Image -> {
                    
                    for (row in 0 until s.rows) for (column in 0 until s.cols) {
                        val pixel = s.pixels[row * s.cols + column]
                        val x = mapX(column - 0.5)
                        val y = mapY(row + 0.5)
                        val dx = mapX(column + 0.5) - x
                        val dy = mapY(row - 0.5) - y
                        drawRect(Color(pixel), Offset(x, y), androidx.compose.ui.geometry.Size(dx, dy))
                    }
                }
                is PlotSeries.Line -> {
                    if (s.x.isEmpty()) return@forEachIndexed
                    val path = Path()
                    for (i in s.x.indices) {
                        val px = mapX(s.x[i])
                        val py = mapY(s.y[i])
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(
                        path = path,
                        color = col,
                        style = if (s.filled) androidx.compose.ui.graphics.drawscope.Fill else Stroke(
                            width = s.lineWidth.dp.toPx() * 0.7f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) else null
                        )
                    )
                    if (s.showMarkers) {
                        for (i in s.x.indices) {
                            drawCircle(col, radius = 3.5.dp.toPx(), center = Offset(mapX(s.x[i]), mapY(s.y[i])))
                        }
                    }
                }
                is PlotSeries.Scatter -> {
                    for (i in s.x.indices) {
                        drawCircle(
                            color = col.copy(alpha = 0.85f),
                            radius = s.radius.dp.toPx() * 0.8f,
                            center = Offset(mapX(s.x[i]), mapY(s.y[i]))
                        )
                    }
                }
                is PlotSeries.Bar -> {
                    val n = s.categories.size.coerceAtLeast(1)
                    if (!s.horizontal) {
                        val slotW = plotW / n
                        val barW = slotW * 0.62f
                        val zeroY = mapY(0.0).coerceIn(plotTop, plotBottom)
                        for (i in s.categories.indices) {
                            val cx = plotLeft + (i + 0.5f) * slotW
                            val vy = mapY(s.values[i]).coerceIn(plotTop, plotBottom)
                            val top = min(zeroY, vy)
                            val bot = max(zeroY, vy)
                            drawRoundRect(
                                color = col,
                                topLeft = Offset(cx - barW / 2f, top),
                                size = Size(barW, (bot - top).coerceAtLeast(1f)),
                                cornerRadius = CornerRadius(4f, 4f)
                            )
                            val catRes = textMeasurer.measure(s.categories[i].take(8), tickStyle)
                            drawText(
                                catRes,
                                topLeft = Offset((cx - catRes.size.width / 2f).coerceIn(0f, w - catRes.size.width), plotBottom + 4f)
                            )
                        }
                    } else {
                        val slotH = plotH / n
                        val barH = slotH * 0.62f
                        val zeroX = mapX(0.0).coerceIn(plotLeft, plotRight)
                        for (i in s.categories.indices) {
                            val cy = plotTop + (i + 0.5f) * slotH
                            val vx = mapX(s.values[i]).coerceIn(plotLeft, plotRight)
                            val left = min(zeroX, vx)
                            val right = max(zeroX, vx)
                            drawRoundRect(
                                color = col,
                                topLeft = Offset(left, cy - barH / 2f),
                                size = Size((right - left).coerceAtLeast(1f), barH),
                                cornerRadius = CornerRadius(4f, 4f)
                            )
                            val catRes = textMeasurer.measure(s.categories[i].take(6), tickStyle)
                            drawText(
                                catRes,
                                topLeft = Offset((plotLeft - catRes.size.width - 4f).coerceAtLeast(0f), cy - catRes.size.height / 2f)
                            )
                        }
                    }
                }
                is PlotSeries.Hist -> {
                    val zeroY = mapY(0.0).coerceIn(plotTop, plotBottom)
                    for (i in s.counts.indices) {
                        val left = mapX(s.binEdges[i])
                        val right = mapX(s.binEdges[i + 1])
                        val top = mapY(s.counts[i]).coerceIn(plotTop, plotBottom)
                        val barWidth = (right - left).coerceAtLeast(1f)
                        val barHeight = (zeroY - top).coerceAtLeast(1f)
                        drawRect(col.copy(alpha = 0.78f), topLeft = Offset(left, top), size = Size(barWidth, barHeight))
                        drawRect(axisColor, topLeft = Offset(left, top), size = Size(barWidth, barHeight), style = Stroke(1f))
                    }
                }
                is PlotSeries.Pie -> Unit
            }
        }

        // X Axis Label
        if (figure.xLabel.isNotEmpty()) {
            val res = textMeasurer.measure(figure.xLabel, axisLabelStyle)
            drawText(
                res,
                topLeft = Offset(((plotLeft + plotRight) / 2f - res.size.width / 2f).coerceIn(0f, w - res.size.width), h - res.size.height)
            )
        }
        // Y Axis Label (top-left compact badge when rotated text isn't used)
        if (figure.yLabel.isNotEmpty()) {
            val res = textMeasurer.measure(figure.yLabel.take(14), axisLabelStyle)
            drawText(res, topLeft = Offset(2f, plotTop))
        }
    }
}

private fun formatAxisTick(v: Double): String {
    val a = abs(v)
    return when {
        a >= 1000 || (a > 0 && a < 0.01) -> String.format(Locale.US, "%.1e", v)
        v == v.toLong().toDouble() -> v.toLong().toString()
        else -> String.format(Locale.US, "%.1f", v)
    }
}
