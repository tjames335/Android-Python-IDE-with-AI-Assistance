package com.example.python

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private fun invalid(message: String): Nothing = throw PyRuntimeError("ValueError", message)
private fun PyDataFrame.column(name: String) = data[name] ?: throw PyRuntimeError("KeyError", name)
private fun List<PyValue>.argument(i: Int, kw: Map<String, PyValue>, key: String) =
    getOrNull(i) ?: kw[key] ?: throw PyRuntimeError("TypeError", "missing argument '$key'")

internal class LabelRange(val start: PyValue?, val stop: PyValue?, val step: Int) : PyValue()

internal class TableSelector(val table: PyValue, val positional: Boolean) : PyValue() {
    override val typeName = if (positional) "iloc" else "loc"
    override fun toPyRepr() = "<$typeName>"

    fun select(key: PyValue, interp: PyInterpreter, line: Int, assignment: PyValue? = null): PyValue {
        val df = table as? PyDataFrame
        val series = table as? PySeries
        val labels = df?.index ?: series!!.index
        val multi = !positional && labels.firstOrNull() is PyTuple
        val parts = if (multi && key is PyTuple && labels.any { it.pyEquals(key) }) listOf(key)
            else (key as? PyTuple)?.items ?: listOf(key)
        if (parts.size !in 1..(if (df == null) 1 else 2)) invalid("Too many indexers")
        fun indices(k: PyValue?, labels: List<PyValue>): List<Int> {
            fun locate(v: PyValue): List<Int> {
                if (positional) return listOf(interp.normalizeIndex(v, labels.size, line))
                return labels.indices.filter { labels[it].pyEquals(v) }.ifEmpty {
                    throw PyRuntimeError("KeyError", v.toPyString(), line)
                }
            }
            return when (k) {
                null -> labels.indices.toList()
                is LabelRange -> {
                    val step = k.step
                    if (step == 0) invalid("slice step cannot be zero")
                    val start = k.start?.let { if (step > 0) locate(it).first() else locate(it).last() }
                        ?: if (step > 0) 0 else labels.lastIndex
                    val end = k.stop?.let { if (step > 0) locate(it).last() else locate(it).first() }
                        ?: if (step > 0) labels.lastIndex else 0
                    val range = if (step > 0) start..end else start downTo end
                    (range step kotlin.math.abs(step.coerceAtLeast(-Int.MAX_VALUE))).toList()
                }
                is PySlice -> {
                    if (positional) return interp.sliceIndicesForLength(k, labels.size, line)
                    val step = k.step ?: 1L
                    if (step == 0L) invalid("slice step cannot be zero")
                    val start = k.start?.let { locate(PyInt(it)).first() } ?: if (step > 0) 0 else labels.lastIndex
                    val end = k.stop?.let { locate(PyInt(it)).last() } ?: if (step > 0) labels.lastIndex else 0
                    val range = if (step > 0) start..end else start downTo end
                    (range step kotlin.math.abs(step.coerceIn(-2147483647L, 2147483647L)).toInt()).toList()
                }
                is PyList, is PySeries, is PyNdArray -> {
                    val items = interp.toIterable(k)
                    if (items.isNotEmpty() && items.all { it is PyBool }) {
                        if (items.size != labels.size) invalid("Boolean index has wrong length")
                        if (k is PySeries && k.index.map(::PyKey) != labels.map(::PyKey)) invalid("Unaligned boolean index")
                        items.indices.filter { items[it].isTruthy() }
                    } else items.flatMap(::locate)
                }
                else -> locate(k)
            }
        }
        fun single(k: PyValue?) = k != null && k !is LabelRange && k !is PySlice && k !is PyList && k !is PySeries && k !is PyNdArray
        val rows = indices(parts[0], labels)
        val one = single(parts[0]) && rows.size == 1
        val index = rows.map { labels[it] }
        fun assign(columns: List<MutableList<PyValue>>, v: PyValue): PyValue {
            val items = if (v is PyList || v is PyTuple || v is PyNdArray || v is PySeries)
                interp.toIterable(v) else null
            val matrix = if (items?.firstOrNull().let { it is PyList || it is PyTuple || it is PyNdArray })
                items!!.map { interp.toIterable(it) } else null
            if (matrix != null) {
                if (matrix.size != rows.size || matrix.any { it.size != columns.size }) invalid("Assignment shape mismatch")
            } else if (items != null && items.size != columns.size && !(columns.size == 1 && items.size == rows.size))
                invalid("Assignment length mismatch")
            for ((i, row) in rows.withIndex()) for ((j, values) in columns.withIndex()) {
                values[row] = when {
                    matrix != null -> matrix[i][j]
                    items == null -> v
                    items.size == columns.size -> items[j]
                    else -> items[i]
                }
            }
            return PyNone
        }
        if (series != null && assignment != null) return assign(listOf(series.values), assignment)
        if (series != null) return if (one) series.values[rows.first()]
            else PySeries(series.name, rows.map { series.values[it] }.toMutableList(), index)
        val frame = df!!
        val col = parts.getOrNull(1)
        val names = indices(col, frame.columns.map(::PyStr)).map { frame.columns[it] }
        if (assignment != null) return assign(names.map { frame.column(it) }, assignment)
        if (single(col)) {
            val values = frame.column(names.single())
            return if (one) values[rows.first()] else PySeries(names.single(), rows.map { values[it] }.toMutableList(), index)
        }
        if (one) return PySeries(index.first().toPyString(), names.map { frame.column(it)[rows.first()] }.toMutableList(), names.map(::PyStr))
        if (names.distinct().size != names.size) invalid("Duplicate column selection is unsupported")
        return PyDataFrame(names.toMutableList(), names.associateWithTo(linkedMapOf()) { name ->
            rows.map { frame.column(name)[it] }.toMutableList()
        }, index)
    }
}

internal fun tableFunction(interp: PyInterpreter, method: String, frame: PyDataFrame? = null) =
    PyBuiltinFunction(method) { args, kw, line ->
        val df = frame ?: args.argument(0, kw, if (method == "merge") "left" else "data") as? PyDataFrame
            ?: invalid("Expected a DataFrame")
        val rest = if (frame == null) args.drop(1) else args
        when (method) {
            "apply" -> {
                if (kw.keys.any { it !in setOf("func", "axis") } || rest.size > 2) invalid("Unsupported apply options")
                val fn = rest.argument(0, kw, "func")
                val axis = (rest.getOrNull(1) ?: kw["axis"])?.toPyString() ?: "0"
                val rows = when (axis) {
                    "0", "index" -> false
                    "1", "columns" -> true
                    else -> invalid("Invalid axis")
                }
                val cols = df.columns.map(::PyStr)
                val labels = if (rows) df.index else cols
                val result = labels.indices.map { i ->
                    val s = if (rows) PySeries(labels[i].toPyString(), df.columns.map { df.column(it)[i] }.toMutableList(), cols)
                        else PySeries(df.columns[i], df.column(df.columns[i]).toMutableList(), df.index)
                    interp.callValue(fn, listOf(s), emptyMap(), line)
                }
                PySeries(null, result.toMutableList(), labels)
            }
            "pivot", "pivot_table" -> {
                if (rest.isNotEmpty() || kw.keys.any { it !in setOf("data","index","columns","values","aggfunc","fill_value") })
                    invalid("Use named pivot arguments")
                val r = df.column(kw["index"]?.toPyString() ?: invalid("Specify index"))
                val c = df.column(kw["columns"]?.toPyString() ?: invalid("Specify columns"))
                val v = df.column(kw["values"]?.toPyString() ?: invalid("Specify values"))
                val groups = linkedMapOf<PyKey, MutableMap<String, MutableList<PyValue>>>()
                val cols = sortedSetOf<String>()
                for (i in r.indices) {
                    val label = c[i].toPyString()
                    cols.add(label)
                    groups.getOrPut(PyKey(r[i])) { mutableMapOf() }.getOrPut(label) { mutableListOf() }.add(v[i])
                }
                checkAllocation(groups.size.toLong() * cols.size, 32)
                val keys = groups.keys.sortedBy { it.value.toPyString() }
                val data = linkedMapOf<String, MutableList<PyValue>>()
                for (name in cols) data[name] = keys.map { key ->
                    val cells = groups.getValue(key)[name]
                    when {
                        cells == null -> kw["fill_value"] ?: PyNone
                        method == "pivot" -> cells.singleOrNull() ?: invalid("Duplicate pivot entries")
                        else -> aggregateNumbers(interp, cells, kw["aggfunc"]?.toPyString() ?: "mean")
                    }
                }.toMutableList()
                PyDataFrame(cols.toMutableList(), data, keys.map { it.value })
            }
            else -> {
                val other = rest.argument(0, kw, if (method == "join") "other" else "right") as? PyDataFrame
                    ?: invalid("Expected a DataFrame")
                if (rest.size > 1 || kw.keys.any { it !in setOf("left","right","other","how","on","lsuffix","rsuffix","suffixes") })
                    invalid("Unsupported join arguments")
                mergeTables(interp, df, other, method == "join", kw)
            }
        }
    }

internal fun aggregateNumbers(interp: PyInterpreter, values: List<PyValue>, op: String): PyValue {
    val present = values.filterNot { it is PyNone || it is PyFloat && it.value.isNaN() }
    if (op == "count") return PyInt(present.size.toLong())
    val nums = present.map { interp.asDouble(it, op) }
    return PyFloat(when (op) {
        "sum" -> nums.sum()
        "min" -> nums.minOrNull() ?: Double.NaN
        "max" -> nums.maxOrNull() ?: Double.NaN
        "mean" -> nums.average()
        else -> invalid("Unsupported aggregation '$op'")
    })
}

private suspend fun mergeTables(interp: PyInterpreter, left: PyDataFrame, right: PyDataFrame,
                                join: Boolean, kw: Map<String, PyValue>): PyDataFrame {
    val how = kw["how"]?.toPyString() ?: if (join) "left" else "inner"
    if (how !in setOf("inner","left","right","outer")) invalid("Unsupported join type")
    val common = left.columns.intersect(right.columns.toSet())
    val keys = when (val on = kw["on"]) {
        null -> if (join) emptyList() else common.toList()
        is PyStr -> listOf(on.value)
        else -> interp.toIterable(on).map { it.toPyString() }
    }
    if (!join && keys.isEmpty()) invalid("No common columns")
    if (join && keys.size > 1) invalid("join supports a single index")
    val shared = if (join) emptySet() else keys.toSet()
    val suffix = kw["suffixes"]?.let { interp.toIterable(it).map { v -> v.toPyString() } }
        ?: if (join) listOf(kw["lsuffix"]?.toPyString().orEmpty(), kw["rsuffix"]?.toPyString().orEmpty()) else listOf("_x","_y")
    if (suffix.size != 2) invalid("Expected two suffixes")
    fun name(c: String, side: Int) = if (c in common && c !in shared) c + suffix[side] else c
    val extra = right.columns.filterNot { it in shared }
    val columns = left.columns.map { name(it, 0) } + extra.map { name(it, 1) }
    if (columns.distinct().size != columns.size) invalid("Overlapping columns require unique suffixes")
    val data = columns.associateWithTo(linkedMapOf()) { mutableListOf<PyValue>() }
    val index = mutableListOf<PyValue>()
    fun key(df: PyDataFrame, i: Int) = if (join && keys.isEmpty())
        listOf(PyKey(df.index[i])) else keys.map { PyKey(df.column(it)[i]) }
    val reverse = how == "right"
    val a = if (reverse) right else left
    val b = if (reverse) left else right
    fun lookup(df: PyDataFrame, i: Int, rightSide: Boolean) =
        if (join && rightSide) listOf(PyKey(df.index[i])) else key(df, i)
    val groups = b.index.indices.groupBy { lookup(b, it, !reverse) }
    val matched = BooleanArray(b.rowCount)
    fun emit(l: Int?, r: Int?) {
        if (index.size % 1024 == 0) checkAllocation(1024L * (columns.size + 1), 24)
        index.add(if (!join) PyInt(index.size.toLong()) else l?.let { left.index[it] } ?: right.index[r!!])
        for (c in left.columns) data.getValue(name(c, 0)).add(when {
            l != null -> left.column(c)[l]
            c in shared -> right.column(c)[r!!]
            else -> PyNone
        })
        for (c in extra) data.getValue(name(c, 1)).add(r?.let { right.column(c)[it] } ?: PyNone)
    }
    for (i in a.index.indices) {
        currentCoroutineContext().ensureActive()
        val hits = groups[lookup(a, i, reverse)]
        if (hits == null && how != "inner") {
            if (reverse) emit(null, i) else emit(i, null)
        }
        for (j in hits.orEmpty()) {
            matched[j] = true
            if (reverse) emit(j, i) else emit(i, j)
        }
    }
    if (how == "outer") for (j in matched.indices) if (!matched[j]) emit(null, j)
    return PyDataFrame(columns.toMutableList(), data, index)
}

internal fun readJsonFrame(interp: PyInterpreter, mod: PyModule) = PyBuiltinFunction("read_json") { args, kw, line ->
    if (kw.keys.any { it !in setOf("path_or_buf", "lines", "orient") } || args.size > 1)
        invalid("Unsupported read_json options")
    val path = args.argument(0, kw, "path_or_buf").toPyString()
    val text = PyStdLib.resolveWorkspaceFile(interp.workspaceDir, path).readText()
    val loads = PyStdLib.getBuiltinModule("json", interp)!!.attrs.getValue("loads")
    suspend fun parse(s: String) = interp.callValue(loads, listOf(PyStr(s)), emptyMap(), line)
    val raw = if (kw["lines"]?.isTruthy() == true)
        PyList(text.lines().filter { it.isNotBlank() }.map { parse(it) }.toMutableList()) else parse(text)
    val orient = kw["orient"]?.toPyString()
    val data = when {
        raw is PyList && raw.items.all { it is PyDict } && (orient == null || orient == "records") -> raw
        raw is PyDict && (orient == null || orient == "columns") -> {
            if (raw.entries.values.all { it is PyList }) raw
            else {
                val columns = raw.entries.values.map { it as? PyDict ?: invalid("Expected JSON columns") }
                val keys = columns.flatMap { it.entries.keys }.distinct()
                val rows = PyList()
                for (key in keys) {
                    val row = PyDict()
                    raw.entries.keys.forEachIndexed { i, col -> row.entries[col] = columns[i].entries[key] ?: PyNone }
                    rows.items.add(row)
                }
                val frame = interp.callValue(mod.attrs.getValue("DataFrame"), listOf(rows), emptyMap(), line) as PyDataFrame
                return@PyBuiltinFunction PyDataFrame(frame.columns, frame.data, keys.map { it.value })
            }
        }
        else -> invalid("Expected JSON records or columns")
    }
    interp.callValue(mod.attrs.getValue("DataFrame"), listOf(data), emptyMap(), line)
}

internal fun windowFunction(interp: PyInterpreter, table: PyValue, method: String) =
    PyBuiltinFunction(method) { args, kw, _ ->
        val rolling = method == "rolling"
        if (kw.keys.any { it != "min_periods" && !(rolling && it == "window") } || args.size > if (rolling) 2 else 1)
            invalid("Unsupported window option")
        val windowArg = if (rolling) args.argument(0, kw, "window") else null
        val duration = (windowArg as? PyStr)?.let { durationMillis(it.value) }
        val times = if (duration == null) null else {
            val labels = if (table is PySeries) table.index else (table as PyDataFrame).index
            labels.map(::timeMillis).also { t ->
                if ((1 until t.size).any { t[it] < t[it-1] }) invalid("Dates must be increasing")
            }
        }
        val width = if (rolling && duration == null) interp.asLong(windowArg!!, method) else Int.MAX_VALUE.toLong()
        val minimum = (args.getOrNull(if (rolling) 1 else 0) ?: kw["min_periods"])?.let { interp.asLong(it, method) }
            ?: if (rolling && duration == null) width else 1L
        if (width !in 1L..Int.MAX_VALUE.toLong() || minimum !in 0L..width) invalid("Invalid window or min_periods")
        val window = PyModule(method)
        for (op in listOf("sum", "mean", "count", "min", "max")) {
            window.attrs[op] = PyBuiltinFunction(op) { a, options, _ ->
                if (a.isNotEmpty() || options.isNotEmpty()) invalid("Unsupported window reduction option")
                suspend fun reduce(values: List<PyValue>): MutableList<PyValue> {
                    val result = mutableListOf<PyValue>()
                    val extremes = ArrayDeque<Pair<Int, Double>>()
                    var count = 0
                    var start = 0
                    var sum = 0.0
                    fun number(i: Int) = values[i].takeUnless { it is PyNone }?.let {
                        interp.asDouble(it, op).takeUnless { x -> x.isNaN() }
                    }
                    for (i in values.indices) {
                        currentCoroutineContext().ensureActive()
                        while (start < i && (if (duration == null) i-start >= width else times!![start] <= times[i]-duration)) {
                            number(start)?.let { sum -= it; count-- }
                            if (extremes.firstOrNull()?.first == start) extremes.removeFirst()
                            start++
                        }
                        number(i)?.let { x ->
                            sum += x
                            count++
                            if (op == "max" || op == "min") {
                                while (extremes.isNotEmpty() &&
                                    (if (op == "max") extremes.last().second <= x else extremes.last().second >= x))
                                    extremes.removeLast()
                                extremes.addLast(i to x)
                            }
                        }
                        result.add(PyFloat(when {
                            (if (op == "count") i-start+1 else count) < minimum -> Double.NaN
                            op == "sum" -> sum
                            op == "count" -> count.toDouble()
                            op == "mean" -> sum / count
                            else -> extremes.firstOrNull()?.second ?: Double.NaN
                        }))
                    }
                    return result
                }
                if (table is PySeries) PySeries(table.name, reduce(table.values), table.index)
                else {
                    val df = table as PyDataFrame
                    PyDataFrame(df.columns.toMutableList(), df.columns.associateWithTo(linkedMapOf()) {
                        reduce(df.column(it))
                    }, df.index)
                }
            }
        }
        window
    }
