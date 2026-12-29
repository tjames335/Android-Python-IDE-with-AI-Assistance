package com.example.python

import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

sealed interface PlotSeries {
    val label: String?
    val colorHex: Long?

    data class Line(
        val x: List<Double>,
        val y: List<Double>,
        override val label: String? = null,
        override val colorHex: Long? = null,
        val lineWidth: Float = 2.5f,
        val showMarkers: Boolean = false,
        val dashed: Boolean = false,
        val filled: Boolean = false
    ) : PlotSeries

    data class Image(
        val rows: Int, val cols: Int, val pixels: LongArray,
        val upper: Boolean, override val label: String? = null,
        override val colorHex: Long? = null
    ) : PlotSeries

    data class Scatter(
        val x: List<Double>,
        val y: List<Double>,
        override val label: String? = null,
        override val colorHex: Long? = null,
        val radius: Float = 5.5f
    ) : PlotSeries

    data class Bar(
        val categories: List<String>,
        val values: List<Double>,
        override val label: String? = null,
        override val colorHex: Long? = null,
        val horizontal: Boolean = false
    ) : PlotSeries

    data class Hist(
        val binEdges: List<Double>,
        val counts: List<Double>,
        override val label: String? = null,
        override val colorHex: Long? = null
    ) : PlotSeries

    data class Pie(
        val labels: List<String>,
        val values: List<Double>,
        override val label: String? = null,
        override val colorHex: Long? = null,
        val showPercent: Boolean = true
    ) : PlotSeries
}

data class PlotRefLine(
    val value: Double,
    val isHorizontal: Boolean,
    val colorHex: Long? = null,
    val dashed: Boolean = true
)

data class PyPlotFigure(
    val id: Int,
    val title: String = "",
    val xLabel: String = "",
    val yLabel: String = "",
    val xLim: Pair<Double, Double>? = null,
    val yLim: Pair<Double, Double>? = null,
    val showGrid: Boolean = true,
    val showLegend: Boolean = false,
    val series: List<PlotSeries> = emptyList(),
    val refLines: List<PlotRefLine> = emptyList(),
    val panels: List<PyPlotFigure> = emptyList(),
    val columns: Int = 1,
    val frames: List<PyPlotFigure> = emptyList(),
    val intervalMs: Long = 200L,
    val repeat: Boolean = true
)

class PyPlotContext(
    private val workspaceDir: File,
    private val onEmitFigure: (PyPlotFigure) -> Unit,
    private val onSavePng: (PyPlotFigure, File) -> Unit
) {
    private var nextFigId = 1
    private var currentTitle = ""
    private var currentXLabel = ""
    private var currentYLabel = ""
    private var currentXLim: Pair<Double, Double>? = null
    private var currentYLim: Pair<Double, Double>? = null
    private var currentGrid = true
    private var currentLegend: Boolean? = null
    private val currentSeries = mutableListOf<PlotSeries>()
    private val currentRefLines = mutableListOf<PlotRefLine>()
    private var lastEmittedFigure: PyPlotFigure? = null

    private var active = 0
    private var columns = 1
    private var panels = emptyArray<PyPlotFigure>()
    private var animation: PyPlotFigure? = null
    private var heading = ""

    fun resetFigure() {
        panels = emptyArray()
        active = 0
        columns = 1
        heading = ""
        animation = null
        clearPanel()
    }

    internal fun setAnimation(frames: List<PyPlotFigure>, interval: Long, repeat: Boolean) {
        animation = frames.first().copy(frames = frames, intervalMs = interval, repeat = repeat)
    }

    internal fun setHeading(text: String) { heading = text }

    internal fun selectPanel(rows: Int, cols: Int, position: Int) {
        if (rows < 1 || cols < 1 || rows.toLong()*cols > 100 || position !in 0 until rows*cols)
            throw PyRuntimeError("ValueError", "Invalid subplot grid (maximum 100 panels)")
        if (rows*cols == 1 && panels.isEmpty()) return
        if (panels.isEmpty()) {
            panels = Array(rows*cols) { PyPlotFigure(0) }
            columns = cols
        }
        if (columns != cols || panels.size != rows*cols)
            throw PyRuntimeError("ValueError", "Start a new figure before changing the grid")
        if (active == position) return
        panels[active] = panelSnapshot(0)
        active = position
        val panel = panels[active]
        clearPanel()
        currentTitle = panel.title
        currentXLabel = panel.xLabel
        currentYLabel = panel.yLabel
        currentXLim = panel.xLim
        currentYLim = panel.yLim
        currentGrid = panel.showGrid
        currentLegend = panel.showLegend.takeIf { panel.series.isNotEmpty() || it }
        currentSeries.addAll(panel.series)
        currentRefLines.addAll(panel.refLines)
    }

    internal fun clearPanel() {
        currentTitle = ""
        currentXLabel = ""
        currentYLabel = ""
        currentXLim = null
        currentYLim = null
        currentGrid = true
        currentLegend = null
        currentSeries.clear()
        currentRefLines.clear()
    }

    fun hasPendingContent(): Boolean = animation != null || currentSeries.isNotEmpty() || currentRefLines.isNotEmpty() ||
        panels.indices.any { it != active && (panels[it].series.isNotEmpty() || panels[it].refLines.isNotEmpty()) }

    fun buildSnapshot(): PyPlotFigure {
        animation?.let { return it }
        if (panels.isEmpty()) return panelSnapshot(nextFigId++).let {
            if (heading.isEmpty()) it else it.copy(title = heading)
        }
        panels[active] = panelSnapshot(0)
        return PyPlotFigure(nextFigId++, title = heading, panels = panels.toList(), columns = columns)
    }

    private fun panelSnapshot(id: Int): PyPlotFigure {
        val autoLegend = currentLegend ?: currentSeries.any { !it.label.isNullOrBlank() }
        return PyPlotFigure(
            id = id,
            title = currentTitle,
            xLabel = currentXLabel,
            yLabel = currentYLabel,
            xLim = currentXLim,
            yLim = currentYLim,
            showGrid = currentGrid,
            showLegend = autoLegend,
            series = currentSeries.toList(),
            refLines = currentRefLines.toList()
        )
    }

    fun show() {
        if (hasPendingContent()) {
            val fig = buildSnapshot()
            lastEmittedFigure = fig
            onEmitFigure(fig)
            resetFigure()
        }
    }

    fun savefig(rawPath: String) {
        val fig = if (hasPendingContent()) {
            buildSnapshot().also { lastEmittedFigure = it }
        } else {
            lastEmittedFigure ?: buildSnapshot()
        }
        val resolved = PyStdLib.resolveWorkspaceFile(workspaceDir, rawPath)
        resolved.parentFile?.mkdirs()
        when (resolved.extension.lowercase()) {
            "pdf" -> PlotBitmapExporter.saveFigurePdf(fig, resolved)
            "svg" -> saveSvg(fig, resolved)
            else -> onSavePng(fig, resolved)
        }
    }

    fun setTitle(t: String) { currentTitle = t }
    fun setXLabel(l: String) { currentXLabel = l }
    fun setYLabel(l: String) { currentYLabel = l }
    fun setXLim(lo: Double, hi: Double) { currentXLim = lo to hi }
    fun setYLim(lo: Double, hi: Double) { currentYLim = lo to hi }
    fun setGrid(enabled: Boolean) { currentGrid = enabled }
    fun setLegend(enabled: Boolean) { currentLegend = enabled }

    internal fun addSeries(series: PlotSeries) { currentSeries.add(series) }

    // A new immutable series on each edit keeps previously captured frames intact.
    internal fun editLine(old: PlotSeries.Line, updated: PlotSeries.Line) {
        val index = currentSeries.indexOfFirst { it === old }
        if (index >= 0) {
            currentSeries[index] = updated
            return
        }
        for (i in panels.indices) if (i != active) {
            val pos = panels[i].series.indexOfFirst { it === old }
            if (pos >= 0) {
                panels[i] = panels[i].copy(series = panels[i].series.toMutableList().also { it[pos] = updated })
                return
            }
        }
        throw PyRuntimeError("ValueError","This line is no longer on the current figure")
    }

    fun addLine(
        x: List<Double>,
        y: List<Double>,
        label: String?,
        colorHex: Long?,
        lineWidth: Float,
        showMarkers: Boolean,
        dashed: Boolean
    ) {
        currentSeries.add(
            PlotSeries.Line(x, y, label, colorHex, lineWidth, showMarkers, dashed)
        )
    }

    fun addScatter(
        x: List<Double>,
        y: List<Double>,
        label: String?,
        colorHex: Long?,
        radius: Float
    ) {
        currentSeries.add(
            PlotSeries.Scatter(x, y, label, colorHex, radius)
        )
    }

    fun addBar(
        categories: List<String>,
        values: List<Double>,
        label: String?,
        colorHex: Long?,
        horizontal: Boolean
    ) {
        currentSeries.add(
            PlotSeries.Bar(categories, values, label, colorHex, horizontal)
        )
    }

    fun addHist(
        rawValues: List<Double>,
        bins: Int,
        label: String?,
        colorHex: Long?
    ) {
        if (bins <= 0) throw PyRuntimeError("ValueError", "bins must be positive")
        val finite = rawValues.filter { it.isFinite() }
        if (finite.isEmpty()) return
        checkAllocation(bins.toLong() + 1, 72)
        val minV = finite.min()
        val maxV = finite.max()
        val low = if (minV == maxV) minV - 0.5 else minV
        val high = if (minV == maxV) maxV + 0.5 else maxV
        val edges = List(bins + 1) { i ->
            val t = i.toDouble() / bins
            when {
                i == bins -> high
                (high - low).isFinite() -> low + t * (high - low)
                else -> (1 - t) * low + t * high
            }
        }
        val counts = DoubleArray(bins)
        for (v in finite) {
            // Intervals are left-closed, with the final right edge included.
            var left = 0
            var right = bins
            while (right - left > 1) {
                val mid = left + (right - left) / 2
                if (v < edges[mid]) right = mid else left = mid
            }
            counts[left] += 1.0
        }
        currentSeries.add(PlotSeries.Hist(edges, counts.toList(), label, colorHex))
    }

    fun addPie(
        labels: List<String>,
        values: List<Double>,
        showPercent: Boolean
    ) {
        currentSeries.add(PlotSeries.Pie(labels, values, label = null, colorHex = null, showPercent = showPercent))
    }

    fun addRefLine(value: Double, isHorizontal: Boolean, colorHex: Long?, dashed: Boolean) {
        currentRefLines.add(PlotRefLine(value, isHorizontal, colorHex, dashed))
    }
}

object PyPlotModuleFactory {
    val DEFAULT_PALETTE = listOf(
        0xFF38BDF8L, // sky blue
        0xFFF472B6L, // pink
        0xFF4ADE80L, // emerald
        0xFFFBBF24L, // amber
        0xFFA78BFAL, // violet
        0xFFFB7185L, // rose
        0xFF2DD4BFL  // teal
    )

    fun parseColorHex(v: PyValue?): Long? {
        val raw = (v as? PyStr)?.value?.trim()?.lowercase() ?: return null
        return when (raw) {
            "b", "blue" -> 0xFF3B82F6L
            "g", "green" -> 0xFF22C55EL
            "r", "red" -> 0xFFEF4444L
            "c", "cyan" -> 0xFF06B6D4L
            "m", "magenta" -> 0xFFD946EFL
            "y", "yellow" -> 0xFFEAB308L
            "k", "black" -> 0xFF1E293BL
            "w", "white" -> 0xFFF8FAFC
            "orange" -> 0xFFF97316L
            "purple" -> 0xFFA855F7L
            "pink" -> 0xFFEC4899L
            "gray", "grey" -> 0xFF64748BL
            else -> if (raw.startsWith("#")) {
                val hex = raw.removePrefix("#")
                when (hex.length) {
                    6 -> hex.toLongOrNull(16)?.or(0xFF000000L)
                    8 -> hex.toLongOrNull(16)
                    else -> null
                }
            } else null
        }
    }

    fun parseFormatString(fmt: String): Triple<Long?, Boolean, Boolean> {
        var color: Long? = null
        var dashed = fmt.contains("--") || fmt.contains(":") || fmt.contains("-.")
        var markers = fmt.contains('o') || fmt.contains('*') || fmt.contains('^') || fmt.contains('s') || fmt.contains('x')
        for (c in fmt) {
            when (c) {
                'b', 'g', 'r', 'c', 'm', 'y', 'k', 'w' -> color = parseColorHex(PyStr(c.toString()))
            }
        }
        return Triple(color, dashed, markers)
    }

    fun createMatplotlibRoot(interp: PyInterpreter, pyplotMod: PyModule): PyModule {
        val root = PyModule("matplotlib")
        root.attrs["pyplot"] = pyplotMod
        root.attrs["animation"] = animationModule(interp)
        root.attrs["__version__"] = PyStr("3.8.0-pypocket")
        root.attrs["use"] = PyBuiltinFunction("use") { _, _, _ -> PyNone }
        return root
    }

    fun createPyplotModule(interp: PyInterpreter): PyModule {
        val ctx = interp.plotContext
        val mod = PyModule("matplotlib.pyplot")

        fun extractDoubles(v: PyValue, name: String): List<Double> {
            return when (v) {
                is PyNdArray -> v.data.toList()
                is PySeries -> v.values.map { interp.asDouble(it, name) }
                else -> interp.toIterable(v).map { interp.asDouble(it, name) }
            }
        }

        fun extractLabels(v: PyValue): List<String> {
            return when (v) {
                is PySeries -> v.values.map { it.toPyString() }
                is PyNdArray -> v.data.map { formatCleanNumber(it) }
                else -> interp.toIterable(v).map { it.toPyString() }
            }
        }

        val figureClass = PyClass("Figure", emptyList())
        val axesClass = PyClass("Axes", emptyList())

        fun attachPlottingFuncs(target: MutableMap<String, PyValue>) {
            attachScientificPlots(interp, target)
            target["plot"] = PyBuiltinFunction("plot") { a, kw, _ ->
                if (a.isEmpty()) throw PyRuntimeError("TypeError", "plot() requires at least 1 data argument")
                var fmtIdx = -1
                val numericArgs = mutableListOf<PyValue>()
                var fmtStr = ""
                for (arg in a) {
                    if (arg is PyStr) {
                        fmtStr = arg.value
                        fmtIdx = numericArgs.size
                    } else {
                        numericArgs.add(arg)
                    }
                }
                val (fmtColor, fmtDashed, fmtMarkers) = parseFormatString(fmtStr)
                if (numericArgs.isEmpty()) throw PyRuntimeError("TypeError", "plot() requires at least 1 data argument")
                val xList: List<Double>
                val yList: List<Double>
                if (numericArgs.size == 1) {
                    yList = extractDoubles(numericArgs[0], "plot")
                    xList = List(yList.size) { it.toDouble() }
                } else {
                    xList = extractDoubles(numericArgs[0], "plot")
                    yList = extractDoubles(numericArgs[1], "plot")
                }
                val n = min(xList.size, yList.size)
                val label = (kw["label"] as? PyStr)?.value
                val color = parseColorHex(kw["color"] ?: kw["c"]) ?: fmtColor
                val lw = kw["linewidth"]?.let { interp.asDouble(it, "linewidth").toFloat() }
                    ?: kw["lw"]?.let { interp.asDouble(it, "lw").toFloat() }
                    ?: 2.5f
                val ls = (kw["linestyle"] as? PyStr)?.value ?: (kw["ls"] as? PyStr)?.value ?: ""
                val dashed = fmtDashed || ls == "--" || ls == ":" || ls == "-."
                val markerStr = (kw["marker"] as? PyStr)?.value ?: ""
                val showMarkers = fmtMarkers || (markerStr.isNotEmpty() && markerStr != "None")
                var series = PlotSeries.Line(xList.take(n), yList.take(n), label, color, lw, showMarkers, dashed)
                ctx.addSeries(series)
                val artist = PyInstance(PyClass("Line2D", emptyList()))
                for (method in listOf("set_data","set_xdata","set_ydata")) {
                    artist.attrs[method] = PyBuiltinFunction(method) { values, _, _ ->
                        if (values.size != (if (method == "set_data") 2 else 1))
                            throw PyRuntimeError("TypeError", "Invalid arguments to $method")
                        val x = if (method == "set_ydata") series.x else extractDoubles(values.first(),method)
                        val y = if (method == "set_xdata") series.y else extractDoubles(values.last(),method)
                        if (x.size != y.size) throw PyRuntimeError("ValueError","x and y must have equal lengths")
                        val updated = series.copy(x=x,y=y)
                        ctx.editLine(series, updated)
                        series = updated
                        PyNone
                    }
                }
                PyList(mutableListOf(artist))
            }

            target["scatter"] = PyBuiltinFunction("scatter") { a, kw, _ ->
                if (a.size < 2) throw PyRuntimeError("TypeError", "scatter() requires x and y arguments")
                val x = extractDoubles(a[0], "scatter")
                val y = extractDoubles(a[1], "scatter")
                val n = min(x.size, y.size)
                val label = (kw["label"] as? PyStr)?.value
                val color = parseColorHex(kw["color"] ?: kw["c"])
                val size = kw["s"]?.let { kotlin.math.sqrt(interp.asDouble(it, "s").coerceAtLeast(4.0)).toFloat() } ?: 5.5f
                ctx.addScatter(x.take(n), y.take(n), label, color, size.coerceIn(3f, 18f))
                PyNone
            }

            target["bar"] = PyBuiltinFunction("bar") { a, kw, _ ->
                if (a.size < 2) throw PyRuntimeError("TypeError", "bar() requires categories/x and heights")
                val cats = extractLabels(a[0])
                val vals = extractDoubles(a[1], "bar")
                val n = min(cats.size, vals.size)
                val label = (kw["label"] as? PyStr)?.value
                val color = parseColorHex(kw["color"])
                ctx.addBar(cats.take(n), vals.take(n), label, color, horizontal = false)
                PyNone
            }

            target["barh"] = PyBuiltinFunction("barh") { a, kw, _ ->
                if (a.size < 2) throw PyRuntimeError("TypeError", "barh() requires categories/y and widths")
                val cats = extractLabels(a[0])
                val vals = extractDoubles(a[1], "barh")
                val n = min(cats.size, vals.size)
                val label = (kw["label"] as? PyStr)?.value
                val color = parseColorHex(kw["color"])
                ctx.addBar(cats.take(n), vals.take(n), label, color, horizontal = true)
                PyNone
            }

            target["hist"] = PyBuiltinFunction("hist") { a, kw, _ ->
                if (a.isEmpty()) throw PyRuntimeError("TypeError", "hist() requires data argument")
                val data = extractDoubles(a[0], "hist")
                val bins = (kw["bins"] ?: a.getOrNull(1))?.let { interp.boundedInt(it, "bins") } ?: 10
                val label = (kw["label"] as? PyStr)?.value
                val color = parseColorHex(kw["color"])
                ctx.addHist(data, bins, label, color)
                PyNone
            }

            target["pie"] = PyBuiltinFunction("pie") { a, kw, _ ->
                if (a.isEmpty()) throw PyRuntimeError("TypeError", "pie() requires x sizes")
                val vals = extractDoubles(a[0], "pie").map { it.coerceAtLeast(0.0) }
                val labels = kw["labels"]?.let { extractLabels(it) }
                    ?: List(vals.size) { "Item ${it + 1}" }
                val showPct = when (val ap = kw["autopct"]) {
                    null -> true
                    is PyNone -> false
                    is PyStr -> ap.value.isNotEmpty()
                    else -> ap.isTruthy()
                }
                ctx.addPie(labels, vals, showPct)
                PyNone
            }

            target["axhline"] = PyBuiltinFunction("axhline") { a, kw, _ ->
                val y = if (a.isNotEmpty()) interp.asDouble(a[0], "axhline") else 0.0
                val color = parseColorHex(kw["color"] ?: kw["c"])
                val ls = (kw["linestyle"] as? PyStr)?.value ?: "--"
                ctx.addRefLine(y, isHorizontal = true, colorHex = color, dashed = ls != "-")
                PyNone
            }

            target["axvline"] = PyBuiltinFunction("axvline") { a, kw, _ ->
                val x = if (a.isNotEmpty()) interp.asDouble(a[0], "axvline") else 0.0
                val color = parseColorHex(kw["color"] ?: kw["c"])
                val ls = (kw["linestyle"] as? PyStr)?.value ?: "--"
                ctx.addRefLine(x, isHorizontal = false, colorHex = color, dashed = ls != "-")
                PyNone
            }
        }

        attachPlottingFuncs(mod.attrs)

        mod.attrs["title"] = PyBuiltinFunction("title") { a, _, _ ->
            if (a.isNotEmpty()) ctx.setTitle(interp.pyStr(a[0]))
            PyNone
        }
        mod.attrs["xlabel"] = PyBuiltinFunction("xlabel") { a, _, _ ->
            if (a.isNotEmpty()) ctx.setXLabel(interp.pyStr(a[0]))
            PyNone
        }
        mod.attrs["ylabel"] = PyBuiltinFunction("ylabel") { a, _, _ ->
            if (a.isNotEmpty()) ctx.setYLabel(interp.pyStr(a[0]))
            PyNone
        }
        mod.attrs["xlim"] = PyBuiltinFunction("xlim") { a, _, _ ->
            when {
                a.size >= 2 -> ctx.setXLim(interp.asDouble(a[0], "xlim"), interp.asDouble(a[1], "xlim"))
                a.size == 1 -> {
                    val pair = interp.toIterable(a[0])
                    if (pair.size >= 2) ctx.setXLim(interp.asDouble(pair[0], "xlim"), interp.asDouble(pair[1], "xlim"))
                }
            }
            PyNone
        }
        mod.attrs["ylim"] = PyBuiltinFunction("ylim") { a, _, _ ->
            when {
                a.size >= 2 -> ctx.setYLim(interp.asDouble(a[0], "ylim"), interp.asDouble(a[1], "ylim"))
                a.size == 1 -> {
                    val pair = interp.toIterable(a[0])
                    if (pair.size >= 2) ctx.setYLim(interp.asDouble(pair[0], "ylim"), interp.asDouble(pair[1], "ylim"))
                }
            }
            PyNone
        }
        mod.attrs["grid"] = PyBuiltinFunction("grid") { a, _, _ ->
            val enabled = if (a.isEmpty()) true else a[0].isTruthy()
            ctx.setGrid(enabled)
            PyNone
        }
        mod.attrs["legend"] = PyBuiltinFunction("legend") { a, _, _ ->
            ctx.setLegend(if (a.isEmpty()) true else a[0].isTruthy())
            PyNone
        }
        mod.attrs["tight_layout"] = PyBuiltinFunction("tight_layout") { _, _, _ -> PyNone }
        mod.attrs["clf"] = PyBuiltinFunction("clf") { _, _, _ -> ctx.resetFigure(); PyNone }
        mod.attrs["close"] = PyBuiltinFunction("close") { _, _, _ -> ctx.resetFigure(); PyNone }
        installPanels(mod, interp, figureClass, axesClass, ::attachPlottingFuncs)
        mod.attrs["show"] = PyBuiltinFunction("show") { _, _, _ ->
            ctx.show()
            PyNone
        }
        mod.attrs["savefig"] = PyBuiltinFunction("savefig") { a, _, _ ->
            if (a.isEmpty()) throw PyRuntimeError("TypeError", "savefig() missing filename argument")
            ctx.savefig(interp.pyStr(a[0]))
            PyNone
        }
        return mod
    }

    fun formatCleanNumber(v: Double): String {
        if (!v.isFinite()) return v.toString()
        val rounded = v.toLong()
        return if (v == rounded.toDouble()) rounded.toString() else String.format(java.util.Locale.US, "%.2g", v)
    }
}
