package com.example.python

import kotlin.math.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private fun plotError(message: String): Nothing = throw PyRuntimeError("ValueError", message)
internal fun colorAt(t: Double, palette: String): Long {
    val stops = when (palette) {
        "gray", "grey" -> intArrayOf(0, 0xffffff)
        "hot" -> intArrayOf(0, 0xff0000, 0xffff00, 0xffffff)
        "coolwarm" -> intArrayOf(0x3b4cc0, 0xdddddd, 0xb40426)
        "viridis" -> intArrayOf(0x440154, 0x3b528b, 0x21918c, 0x5ec962, 0xfde725)
        else -> plotError("Unsupported colormap '$palette'")
    }
    val p = t.coerceIn(0.0, 1.0) * stops.lastIndex
    val i = min(p.toInt(), stops.lastIndex - 1)
    var color = 0xff000000L
    for (shift in 0..16 step 8) {
        val a = stops[i] shr shift and 255
        val b = stops[i+1] shr shift and 255
        color = color or ((a + (b-a)*(p-i)).roundToLong() shl shift)
    }
    return color
}

internal fun attachScientificPlots(interp: PyInterpreter, target: MutableMap<String, PyValue>) {
    val ctx = interp.plotContext
    for (name in listOf("imshow", "fill_between", "boxplot", "violinplot", "contour")) {
        target[name] = PyBuiltinFunction(name) { a, kw, _ ->
            fun arg(i: Int) = a.getOrNull(i) ?: plotError("Missing $name data")
            fun number(key: String, fallback: Double) = kw[key]?.let { interp.asDouble(it, name) } ?: fallback
            fun vector(value: PyValue): List<Double> {
                val x = PyNumpyModule.toNdArray(interp, value)
                if (x.ndim != 1) plotError("Expected a vector")
                return x.data.toList()
            }
            val label = kw["label"]?.toPyString()
            val base = PyPlotModuleFactory.parseColorHex(kw["color"]) ?: PyPlotModuleFactory.DEFAULT_PALETTE.first()
            val alpha = number("alpha", if (name == "violinplot") 0.55 else 1.0)
            if (alpha !in 0.0..1.0) plotError("Invalid alpha")
            val color = (base and 0xffffffL) or ((255 * alpha).roundToLong() shl 24)
            when (name) {
                "fill_between" -> {
                    val x = vector(arg(0))
                    fun curve(v: PyValue): List<Double> {
                        if (v is PyInt || v is PyFloat) return List(x.size) { interp.asDouble(v, name) }
                        return vector(v).also { if (it.size != x.size) plotError("Incompatible curve lengths") }
                    }
                    val y = curve(a.getOrNull(1) ?: kw["y1"] ?: arg(1))
                    val bottom = curve(a.getOrNull(2) ?: kw["y2"] ?: PyInt(0))
                    ctx.addSeries(PlotSeries.Line(x + x.reversed(), y + bottom.reversed(), label, color, filled = true))
                }
                "imshow", "contour" -> {
                    val z = PyNumpyModule.toNdArray(interp, arg(0))
                    if (z.ndim != 2 || z.size == 0) plotError("Expected a nonempty 2D matrix")
                    val finite = z.data.filter { it.isFinite() }
                    if (finite.isEmpty()) plotError("No finite data")
                    val lo = number("vmin", finite.min())
                    val hi = number("vmax", finite.max())
                    if (hi < lo) plotError("vmax must be at least vmin")
                    val palette = kw["cmap"]?.toPyString() ?: "viridis"
                    if (name == "imshow") {
                        val origin = kw["origin"]?.toPyString() ?: "upper"
                        if (origin != "upper" && origin != "lower") plotError("Invalid origin")
                        val pixels = LongArray(z.size) {
                            val v = z.data[it]
                            if (!v.isFinite()) 0L else colorAt(if (hi == lo) 0.0 else (v-lo)/(hi-lo), palette)
                        }
                        ctx.addSeries(PlotSeries.Image(z.shape[0], z.shape[1], pixels, origin == "upper", label))
                    } else {
                        val raw = kw["levels"] ?: a.getOrNull(1) ?: PyInt(7)
                        val levels = if (raw is PyInt) {
                            val n = interp.asLong(raw, name)
                            if (n !in 1L..256L) plotError("Expected 1 to 256 levels")
                            List(n.toInt()) { lo + (hi-lo)*(it+1)/(n+1) }
                        } else vector(raw)
                        drawContours(ctx, z, levels, palette)
                    }
                }
                else -> {
                    val raw = arg(0)
                    val groups = when {
                        raw is PyNdArray && raw.ndim == 2 -> List(raw.shape[1]) { j ->
                            List(raw.shape[0]) { i -> raw.data[i * raw.shape[1] + j] }
                        }
                        raw is PyList && raw.items.firstOrNull().let { it is PyList || it is PyTuple || it is PyNdArray } ->
                            raw.items.map(::vector)
                        else -> listOf(vector(raw))
                    }
                    val positions = kw["positions"]?.let(::vector) ?: groups.indices.map { it + 1.0 }
                    if (positions.size != groups.size) plotError("Invalid positions")
                    for ((i, values) in groups.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        distribution(ctx, values, positions[i], color, name == "violinplot")
                    }
                }
            }
            PyNone
        }
    }
}

private fun distribution(ctx: PyPlotContext, values: List<Double>, x: Double, color: Long, violin: Boolean) {
    val sorted = values.filter { it.isFinite() }.sorted()
    if (sorted.isEmpty()) plotError("Empty distribution")
    fun line(x1: Double, y1: Double, x2: Double, y2: Double) =
        ctx.addLine(listOf(x1,x2), listOf(y1,y2), null, color, 2f, false, false)
    if (violin) {
        val mean = sorted.average()
        val sigma = sqrt(sorted.sumOf { (it-mean)*(it-mean) } / max(1, sorted.lastIndex))
        if (sigma == 0.0) {
            line(x-0.25, mean, x+0.25, mean)
            return
        }
        val bandwidth = sigma * sorted.size.toDouble().pow(-0.2)
        val y = List(100) { sorted.first() + (sorted.last()-sorted.first())*it/99 }
        val density = y.map { pos -> sorted.sumOf { exp(-0.5*((pos-it)/bandwidth).pow(2)) } }
        val peak = density.max()
        val widths = density.map { it * 0.25 / peak }
        ctx.addSeries(PlotSeries.Line(widths.map { x-it } + widths.reversed().map { x+it },
            y + y.reversed(), colorHex = color, filled = true))
        return
    }
    fun quantile(p: Double): Double {
        val k = p * sorted.lastIndex
        val i = k.toInt()
        return sorted[i] + (k-i)*(sorted[ceil(k).toInt()]-sorted[i])
    }
    val q1 = quantile(0.25)
    val q3 = quantile(0.75)
    val fence = 1.5*(q3-q1)
    val low = min(q1, sorted.first { it >= q1-fence })
    val high = max(q3, sorted.last { it <= q3+fence })
    for (y in listOf(q1, quantile(0.5), q3)) line(x-0.25,y,x+0.25,y)
    for (pos in listOf(x-0.25,x+0.25)) line(pos,q1,pos,q3)
    for (y in listOf(low,high)) line(x-0.125,y,x+0.125,y)
    line(x,low,x,q1)
    line(x,q3,x,high)
    val outliers = sorted.filter { it < low || it > high }
    if (outliers.isNotEmpty()) ctx.addScatter(List(outliers.size) { x }, outliers, null, color, 4f)
}

// March over each grid cell and interpolate the level crossings on its edges.
private suspend fun drawContours(ctx: PyPlotContext, z: PyNdArray, levels: List<Double>, palette: String) {
    val cols = z.shape[1]
    if (cols < 2 || z.shape[0] < 2) plotError("Contour requires at least a 2x2 matrix")
    val dx = intArrayOf(0,1,1,0)
    val dy = intArrayOf(0,0,1,1)
    for ((k, level) in levels.withIndex()) {
        val color = colorAt((k+0.5)/levels.size, palette)
        for (r in 0 until z.shape[0]-1) {
            currentCoroutineContext().ensureActive()
            for (c in 0 until cols-1) {
                val v = DoubleArray(4) { z.data[(r+dy[it])*cols+c+dx[it]] }
                if (v.any { !it.isFinite() } || level <= v.min() || level > v.max()) continue
                val points = mutableListOf<Pair<Double,Double>>()
                for (i in 0..3) {
                    val j = (i+1)%4
                    if ((v[i] < level) == (v[j] < level)) continue
                    val t = (level-v[i])/(v[j]-v[i])
                    points.add((c+dx[i]+t*(dx[j]-dx[i])) to (r+dy[i]+t*(dy[j]-dy[i])))
                }
                if (points.size == 4 && (v.average() < level) != (v[0] < level)) points.add(points.removeAt(0))
                for ((a,b) in points.chunked(2))
                    ctx.addLine(listOf(a.first,b.first), listOf(a.second,b.second), null, color, 2f, false, false)
            }
        }
    }
}
