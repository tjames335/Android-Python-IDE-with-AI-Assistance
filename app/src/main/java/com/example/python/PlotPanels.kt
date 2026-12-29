package com.example.python

import kotlin.math.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class AxesGrid(rows: MutableList<PyValue>) : PyList(rows)

private fun plotFailure(message: String): Nothing = throw PyRuntimeError("ValueError", message)

internal fun installPanels(mod: PyModule, interp: PyInterpreter, figureClass: PyClass, axesClass: PyClass,
                           attach: (MutableMap<String, PyValue>) -> Unit) {
    val ctx = interp.plotContext
    fun axis(rows: Int, cols: Int, index: Int, projection: String?): PyInstance {
        if (projection != null && projection !in listOf("rectilinear","3d")) plotFailure("Unknown projection")
        ctx.selectPanel(rows,cols,index)
        val instance = PyInstance(axesClass)
        val attrs = instance.attrs
        attach(attrs)
        for (key in listOf("title","xlabel","ylabel","xlim","ylim","grid","legend")) {
            attrs[if (key in listOf("grid","legend")) key else "set_$key"] = mod.attrs.getValue(key)
        }
        attrs["clear"] = PyBuiltinFunction("clear") { _, _, _ -> ctx.clearPanel(); PyNone }
        attrs["cla"] = attrs.getValue("clear")
        if (projection == "3d") attach3D(attrs,interp)
        for ((name, function) in attrs.toMap()) if (function is PyBuiltinFunction) {
            attrs[name] = PyBuiltinFunction(name) { a, kw, line ->
                ctx.selectPanel(rows,cols,index)
                function.fn(a,kw,line)
            }
        }
        return instance
    }
    val subplot = PyBuiltinFunction("subplot") { a, kw, _ ->
        val (rows,cols,number) = when (a.size) {
            0 -> listOf(1,1,1)
            1 -> {
                val code = interp.boundedInt(a[0],"subplot")
                listOf(code/100,code/10%10,code%10)
            }
            3 -> a.map { interp.boundedInt(it,"subplot") }
            else -> plotFailure("Expected subplot(rows, columns, position)")
        }
        axis(rows,cols,number-1,kw["projection"]?.toPyString())
    }
    mod.attrs["subplot"] = subplot
    mod.attrs["suptitle"] = PyBuiltinFunction("suptitle") { a, _, _ ->
        ctx.setHeading(a.firstOrNull()?.toPyString().orEmpty())
        PyNone
    }
    mod.attrs["cla"] = PyBuiltinFunction("cla") { _, _, _ -> ctx.clearPanel(); PyNone }
    fun figure(): PyInstance {
        if (ctx.hasPendingContent()) ctx.show() else ctx.resetFigure()
        return PyInstance(figureClass).also {
            it.attrs["add_subplot"] = subplot
            for (name in listOf("savefig","suptitle","tight_layout","show")) it.attrs[name] = mod.attrs.getValue(name)
        }
    }
    mod.attrs["figure"] = PyBuiltinFunction("figure") { _, _, _ -> figure() }
    mod.attrs["subplots"] = PyBuiltinFunction("subplots") { args, kw, _ ->
        fun dim(i: Int,key: String) = (args.getOrNull(i) ?: kw[key])?.let { interp.boundedInt(it,key) } ?: 1
        val rows = dim(0,"nrows")
        val cols = dim(1,"ncols")
        if (rows <= 0 || cols <= 0 || rows.toLong()*cols > 100) plotFailure("Invalid subplot dimensions")
        val projection = (kw["subplot_kw"] as? PyDict)?.entries?.get(PyKey(PyStr("projection")))?.toPyString()
        val fig = figure()
        val axes = List(rows*cols) { axis(rows,cols,it,projection) }
        val squeeze = kw["squeeze"]?.isTruthy() ?: true
        val result = when {
            squeeze && rows*cols == 1 -> axes.first()
            squeeze && (rows == 1 || cols == 1) -> AxesGrid(axes.toMutableList())
            else -> AxesGrid(axes.chunked(cols).map { PyList(it.toMutableList()) }.toMutableList())
        }
        PyTuple(listOf(fig,result))
    }
}

private fun attach3D(attrs: MutableMap<String,PyValue>, interp: PyInterpreter) {
    var elev = 30.0
    var azim = -60.0
    attrs["view_init"] = PyBuiltinFunction("view_init") { a, kw, _ ->
        (kw["elev"] ?: a.getOrNull(0))?.let { elev = interp.asDouble(it,"elev") }
        (kw["azim"] ?: a.getOrNull(1))?.let { azim = interp.asDouble(it,"azim") }
        PyNone
    }
    for (name in listOf("plot","scatter","plot3D","scatter3D","plot_surface","plot_wireframe")) {
        attrs[name] = PyBuiltinFunction(name) { a, kw, _ ->
            if (a.size < 3) plotFailure("Expected three coordinate arrays")
            val (x,y,z) = a.take(3).map { PyNumpyModule.toNdArray(interp,it) }
            val grid = name == "plot_surface" || name == "plot_wireframe"
            if (!x.shape.contentEquals(y.shape) || !x.shape.contentEquals(z.shape) || x.size == 0 ||
                (if (grid) x.ndim != 2 else x.ndim != 1)) plotFailure("Mismatched 3D coordinates")
            val theta = azim*PI/180
            val phi = elev*PI/180
            val depth = DoubleArray(x.size) { x.data[it]*cos(theta)+y.data[it]*sin(theta) }
            val u = DoubleArray(x.size) { -x.data[it]*sin(theta)+y.data[it]*cos(theta) }
            val v = DoubleArray(x.size) { z.data[it]*cos(phi)-depth[it]*sin(phi) }
            val color = PyPlotModuleFactory.parseColorHex(kw["color"] ?: kw["c"])
            val label = kw["label"]?.toPyString()
            val ctx = interp.plotContext
            if (!grid) {
                if ("scatter" in name) ctx.addScatter(u.toList(),v.toList(),label,color,5f)
                else ctx.addLine(u.toList(),v.toList(),label,color,2.5f,false,false)
            } else {
                val cols = x.shape[1]
                if (cols < 2 || x.shape[0] < 2) plotFailure("Expected a 2D surface")
                checkAllocation(x.size.toLong(), 512)
                val cells = (0 until x.size-cols).filter { it%cols != cols-1 }.sortedBy {
                    depth[it]*cos(phi)+z.data[it]*sin(phi)
                }
                val lo = z.data.min()
                val span = (z.data.max()-lo).coerceAtLeast(1e-15)
                for (i in cells) {
                    currentCoroutineContext().ensureActive()
                    val corners = listOf(i,i+1,i+1+cols,i+cols,i)
                    val shade = color ?: colorAt((z.data[i]-lo)/span,kw["cmap"]?.toPyString() ?: "viridis")
                    ctx.addSeries(PlotSeries.Line(corners.map { u[it] },corners.map { v[it] },
                        colorHex = shade, lineWidth = 1f, filled = name == "plot_surface"))
                }
            }
            PyNone
        }
    }
}

internal fun animationModule(interp: PyInterpreter): PyModule {
    val module = PyModule("matplotlib.animation")
    module.attrs["FuncAnimation"] = PyBuiltinFunction("FuncAnimation") { args, kw, line ->
        val fn = args.getOrNull(1) ?: kw["func"] ?: plotFailure("Missing frame function")
        val raw = args.getOrNull(2) ?: kw["frames"] ?: plotFailure("Specify a finite frame count")
        val limit = 300
        val frames = if (raw is PyInt) {
            val count = interp.boundedInt(raw,"frames")
            if (count !in 1..limit) plotFailure("Expected 1 to $limit frames")
            List(count) { PyInt(it) }
        } else {
            if (raw is PyRange && raw.count > limit.toBigInteger()) plotFailure("Too many frames")
            interp.toIterable(raw).also { if (it.size !in 1..limit) plotFailure("Expected 1 to $limit frames") }
        }
        val extra = kw["fargs"]?.let { interp.toIterable(it) }.orEmpty()
        val interval = kw["interval"]?.let { interp.asLong(it,"interval") } ?: 200L
        if (interval < 1) plotFailure("Expected a positive interval")
        val ctx = interp.plotContext
        kw["init_func"]?.takeUnless { it is PyNone }?.let { interp.callValue(it,emptyList(),emptyMap(),line) }
        val snapshots = frames.map { frame ->
            currentCoroutineContext().ensureActive()
            interp.callValue(fn, listOf(frame)+extra, emptyMap(),line)
            ctx.buildSnapshot()
        }
        ctx.setAnimation(snapshots,interval,kw["repeat"]?.isTruthy() ?: true)
        PyInstance(PyClass("FuncAnimation",emptyList()))
    }
    return module
}
