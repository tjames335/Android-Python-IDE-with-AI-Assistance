package com.example.python

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object PlotBitmapExporter {

    fun saveFigurePng(figure: PyPlotFigure, outFile: File, widthPx: Int = 1200, heightPx: Int = 820) {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            drawFigure(canvas, figure, widthPx.toFloat(), heightPx.toFloat())
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
        } finally {
            bitmap.recycle()
        }
    }

    fun saveFigurePdf(figure: PyPlotFigure, file: File) {
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(1200, 820, 1).create())
            try { drawFigure(page.canvas, figure, 1200f, 820f) }
            finally { pdf.finishPage(page) }
            file.outputStream().use { pdf.writeTo(it) }
        } finally { pdf.close() }
    }

    internal fun drawFigure(canvas: Canvas, figure: PyPlotFigure, w: Float, h: Float) {
        canvas.drawColor(Color.parseColor("#0F172A"))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            textSize = 36f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textSize = 26f
            textAlign = Paint.Align.CENTER
        }
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 22f
        }
        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            strokeWidth = 2.5f
            style = Paint.Style.STROKE
        }
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            strokeWidth = 1.8f
            style = Paint.Style.STROKE
        }

        val padLeft = 110f
        val padRight = 56f
        val padTop = if (figure.title.isNotEmpty()) 96f else 54f
        val padBottom = if (figure.xLabel.isNotEmpty()) 110f else 80f

        if (figure.title.isNotEmpty()) {
            canvas.drawText(figure.title, w / 2f, 54f, titlePaint)
        }

        if (figure.panels.isNotEmpty()) {
            val top = if (figure.title.isEmpty()) 0f else 66f
            val cellW = w / figure.columns
            val cellH = (h-top) / (figure.panels.size / figure.columns)
            figure.panels.forEachIndexed { i, panel ->
                canvas.save()
                try {
                    canvas.translate(i % figure.columns * cellW, top + i / figure.columns * cellH)
                    canvas.clipRect(0f, 0f, cellW, cellH)
                    val scale = min(cellW / 720f, cellH / 480f)
                    canvas.scale(scale,scale)
                    drawFigure(canvas, panel, cellW/scale, cellH/scale)
                } finally { canvas.restore() }
            }
            return
        }
        val pieOnly = figure.series.size == 1 && figure.series[0] is PlotSeries.Pie
        if (pieOnly) {
            drawPie(canvas, figure.series[0] as PlotSeries.Pie, w, h, padTop)
            return
        }

        val plotLeft = padLeft
        val plotTop = padTop
        val plotRight = w - padRight
        val plotBottom = h - padBottom
        val plotW = (plotRight - plotLeft).coerceAtLeast(10f)
        val plotH = (plotBottom - plotTop).coerceAtLeast(10f)

        val barSeries = figure.series.filterIsInstance<PlotSeries.Bar>()
        val isHorizontalBar = barSeries.isNotEmpty() && barSeries.all { it.horizontal }
        val isVerticalBar = barSeries.isNotEmpty() && !isHorizontalBar

        val (xMin, xMax, yMin, yMax) = computeBounds(figure, isVerticalBar, isHorizontalBar)

        fun mapX(x: Double): Float {
            val t = if (xMax == xMin) 0.5 else (x - xMin) / (xMax - xMin)
            return plotLeft + (t * plotW).toFloat()
        }

        fun mapY(y: Double): Float {
            val t = if (yMax == yMin) 0.5 else (y - yMin) / (yMax - yMin)
            return plotBottom - (t * plotH).toFloat()
        }

        // Grid + ticks
        val gridSteps = 5
        for (i in 0..gridSteps) {
            val frac = i / gridSteps.toFloat()
            val py = plotBottom - frac * plotH
            val yVal = yMin + frac * (yMax - yMin)
            if (figure.showGrid) {
                canvas.drawLine(plotLeft, py, plotRight, py, gridPaint)
            }
            if (!isHorizontalBar) {
                tickPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(formatAxisVal(yVal), plotLeft - 12f, py + 7f, tickPaint)
            }
            val px = plotLeft + frac * plotW
            val xVal = xMin + frac * (xMax - xMin)
            if (figure.showGrid) {
                canvas.drawLine(px, plotTop, px, plotBottom, gridPaint)
            }
            if (!isVerticalBar) {
                tickPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(formatAxisVal(xVal), px, plotBottom + 30f, tickPaint)
            }
        }

        canvas.drawRect(plotLeft, plotTop, plotRight, plotBottom, axisPaint)

        // Reference lines
        for (ref in figure.refLines) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = (ref.colorHex ?: 0xFFF87171L).toInt()
                strokeWidth = 2.5f
                style = Paint.Style.STROKE
                if (ref.dashed) pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
            }
            if (ref.isHorizontal) {
                val py = mapY(ref.value)
                canvas.drawLine(plotLeft, py, plotRight, py, p)
            } else {
                val px = mapX(ref.value)
                canvas.drawLine(px, plotTop, px, plotBottom, p)
            }
        }

        // Render series
        figure.series.forEachIndexed { idx, s ->
            val fallbackColor = PyPlotModuleFactory.DEFAULT_PALETTE[idx % PyPlotModuleFactory.DEFAULT_PALETTE.size]
            val col = (s.colorHex ?: fallbackColor).toInt()
            when (s) {
                is PlotSeries.Image -> {
                    val imagePaint = Paint()
                    for (row in 0 until s.rows) for (column in 0 until s.cols) {
                        val pixel = s.pixels[row * s.cols + column]
                        val x = mapX(column - 0.5)
                        val y = mapY(row + 0.5)
                        val dx = mapX(column + 0.5) - x
                        val dy = mapY(row - 0.5) - y
                        imagePaint.color = pixel.toInt()
                        canvas.drawRect(x, y, x + dx, y + dy, imagePaint)
                    }
                }
                is PlotSeries.Line -> {
                    val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = col
                        strokeWidth = s.lineWidth * 1.6f
                        style = Paint.Style.STROKE
                        if (s.filled) style = Paint.Style.FILL
                        if (s.dashed) pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
                    }
                    val path = Path()
                    for (i in s.x.indices) {
                        val px = mapX(s.x[i])
                        val py = mapY(s.y[i])
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    canvas.drawPath(path, lp)
                    if (s.showMarkers) {
                        val mp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.FILL }
                        for (i in s.x.indices) {
                            canvas.drawCircle(mapX(s.x[i]), mapY(s.y[i]), 6f, mp)
                        }
                    }
                }
                is PlotSeries.Scatter -> {
                    val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = col
                        alpha = 215
                        style = Paint.Style.FILL
                    }
                    for (i in s.x.indices) {
                        canvas.drawCircle(mapX(s.x[i]), mapY(s.y[i]), s.radius * 1.4f, sp)
                    }
                }
                is PlotSeries.Bar -> {
                    val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.FILL }
                    val n = s.categories.size.coerceAtLeast(1)
                    if (!s.horizontal) {
                        val slotW = plotW / n
                        val barW = slotW * 0.62f
                        val zeroY = mapY(0.0).coerceIn(plotTop, plotBottom)
                        for (i in s.categories.indices) {
                            val cx = plotLeft + (i + 0.5f) * slotW
                            val vy = mapY(s.values[i])
                            val top = min(zeroY, vy)
                            val bot = max(zeroY, vy)
                            canvas.drawRoundRect(cx - barW / 2f, top, cx + barW / 2f, bot, 6f, 6f, bp)
                            tickPaint.textAlign = Paint.Align.CENTER
                            canvas.drawText(s.categories[i].take(10), cx, plotBottom + 30f, tickPaint)
                        }
                    } else {
                        val slotH = plotH / n
                        val barH = slotH * 0.62f
                        val zeroX = mapX(0.0).coerceIn(plotLeft, plotRight)
                        for (i in s.categories.indices) {
                            val cy = plotTop + (i + 0.5f) * slotH
                            val vx = mapX(s.values[i])
                            canvas.drawRoundRect(min(zeroX, vx), cy - barH / 2f, max(zeroX, vx), cy + barH / 2f, 6f, 6f, bp)
                            tickPaint.textAlign = Paint.Align.RIGHT
                            canvas.drawText(s.categories[i].take(10), plotLeft - 10f, cy + 7f, tickPaint)
                        }
                    }
                }
                is PlotSeries.Hist -> {
                    val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; alpha = 200; style = Paint.Style.FILL }
                    val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A"); strokeWidth = 2f; style = Paint.Style.STROKE }
                    val zeroY = mapY(0.0).coerceIn(plotTop, plotBottom)
                    for (i in s.counts.indices) {
                        val left = mapX(s.binEdges[i])
                        val right = mapX(s.binEdges[i + 1])
                        val top = mapY(s.counts[i])
                        canvas.drawRect(left, top, right, zeroY, fillP)
                        canvas.drawRect(left, top, right, zeroY, strokeP)
                    }
                }
                is PlotSeries.Pie -> Unit
            }
        }

        if (figure.xLabel.isNotEmpty()) {
            canvas.drawText(figure.xLabel, (plotLeft + plotRight) / 2f, h - 22f, labelPaint)
        }
        if (figure.yLabel.isNotEmpty()) {
            canvas.save()
            canvas.rotate(-90f, 34f, (plotTop + plotBottom) / 2f)
            canvas.drawText(figure.yLabel, 34f, (plotTop + plotBottom) / 2f, labelPaint)
            canvas.restore()
        }

        // Legend box
        val labeled = figure.series.mapIndexedNotNull { i, s ->
            s.label?.takeIf { it.isNotEmpty() }?.let { i to (s.colorHex ?: PyPlotModuleFactory.DEFAULT_PALETTE[i % PyPlotModuleFactory.DEFAULT_PALETTE.size]) to it }
        }
        if (figure.showLegend && labeled.isNotEmpty()) {
            val boxW = 240f
            val boxH = 18f + labeled.size * 34f
            val bx = plotRight - boxW - 14f
            val by = plotTop + 14f
            val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B"); alpha = 225 }
            canvas.drawRoundRect(bx, by, bx + boxW, by + boxH, 10f, 10f, bgP)
            val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC"); textSize = 21f }
            labeled.forEachIndexed { row, (pair, text) ->
                val swP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pair.second.toInt() }
                val cy = by + 28f + row * 34f
                canvas.drawCircle(bx + 20f, cy - 6f, 7f, swP)
                canvas.drawText(text.take(18), bx + 36f, cy, txtP)
            }
        }
    }

    private fun drawPie(canvas: Canvas, pie: PlotSeries.Pie, w: Float, h: Float, padTop: Float) {
        val total = pie.values.sum().takeIf { it > 0.0 } ?: return
        val radius = min(w * 0.34f, (h - padTop) * 0.38f)
        val cx = w * 0.42f
        val cy = padTop + (h - padTop) * 0.48f
        val oval = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        var startAngle = -90f
        val lblP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC"); textSize = 22f }
        pie.values.forEachIndexed { i, v ->
            val sweep = ((v / total) * 360.0).toFloat()
            val col = PyPlotModuleFactory.DEFAULT_PALETTE[i % PyPlotModuleFactory.DEFAULT_PALETTE.size].toInt()
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.FILL }
            canvas.drawArc(oval, startAngle, sweep, true, p)

            val lx = cx + radius + 38f
            val ly = padTop + 48f + i * 38f
            canvas.drawCircle(lx, ly - 7f, 8f, p)
            val pct = String.format(Locale.US, "%.1f%%", (v / total) * 100.0)
            val lbl = pie.labels.getOrNull(i) ?: "Item ${i + 1}"
            canvas.drawText(if (pie.showPercent) "$lbl ($pct)" else lbl, lx + 18f, ly, lblP)

            val midRad = ((startAngle + sweep / 2f) * PI / 180.0)
            if (sweep > 22f) {
                val px = (cx + cos(midRad) * radius * 0.62f).toFloat()
                val py = (cy + sin(midRad) * radius * 0.62f).toFloat()
                val innerP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#0F172A")
                    textSize = 20f
                    textAlign = Paint.Align.CENTER
                    isFakeBoldText = true
                }
                canvas.drawText(pct, px, py + 7f, innerP)
            }
            startAngle += sweep
        }
    }

    internal fun computeBounds(
        figure: PyPlotFigure,
        isVerticalBar: Boolean,
        isHorizontalBar: Boolean
    ): DoubleArray {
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
        return doubleArrayOf(xMin, xMax, yMin, yMax)
    }

    private fun formatAxisVal(v: Double): String {
        val absV = kotlin.math.abs(v)
        return when {
            absV >= 1000 || (absV > 0 && absV < 0.01) -> String.format(Locale.US, "%.1e", v)
            v == v.toLong().toDouble() -> v.toLong().toString()
            else -> String.format(Locale.US, "%.2f", v)
        }
    }
}
