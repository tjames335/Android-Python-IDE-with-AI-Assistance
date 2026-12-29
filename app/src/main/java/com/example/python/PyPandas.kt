package com.example.python

import java.util.Locale
import kotlin.math.sqrt

class PySeries(
    val name: String? = null,
    val values: MutableList<PyValue>,
    val index: List<PyValue> = List(values.size) { PyInt(it.toLong()) }
) : PyValue() {
    init {
        if (index.size != values.size) throw PyRuntimeError("ValueError", "Series index length must match values")
    }

    fun sameIndex(other: PySeries) = index.size == other.index.size &&
        index.indices.all { index[it].pyEquals(other.index[it]) }

    override val typeName = "Series"
    override fun isTruthy() = values.isNotEmpty()
    override fun toPyString(): String = buildString {
        values.forEachIndexed { i, v ->
            val idxStr = index.getOrNull(i)?.toPyString() ?: i.toString()
            append(idxStr.padEnd(6)).append("  ").append(v.toPyString()).append('\n')
        }
        if (name != null) append("Name: $name, ")
        append("dtype: object")
    }
    override fun toPyRepr() = toPyString()
}

class PyDataFrame(
    val columns: MutableList<String>,
    val data: LinkedHashMap<String, MutableList<PyValue>>,
    val index: List<PyValue>
) : PyValue() {
    override val typeName = "DataFrame"
    val rowCount: Int get() = if (columns.isEmpty()) index.size else data[columns.first()]?.size ?: 0
    override fun isTruthy() = rowCount > 0

    override fun toPyString(): String {
        if (columns.isEmpty()) return "Empty DataFrame\nColumns: []\nIndex: []"
        val limit = minOf(rowCount, 30)
        val idxStrs = (0 until limit).map { r -> index.getOrNull(r)?.toPyString() ?: r.toString() }
        val idxWidth = (idxStrs.maxOfOrNull { it.length } ?: 1).coerceAtLeast(1)
        val colWidths = columns.associateWith { c ->
            val vals = data[c].orEmpty().take(limit).map { it.toPyString().length }
            maxOf(c.length, vals.maxOrNull() ?: 0)
        }
        val sb = StringBuilder()
        sb.append(" ".repeat(idxWidth)).append("  ")
        sb.append(columns.joinToString("  ") { it.padStart(colWidths[it] ?: it.length) })
        sb.append('\n')
        for (r in 0 until limit) {
            sb.append(idxStrs[r].padStart(idxWidth)).append("  ")
            sb.append(columns.joinToString("  ") { c ->
                val v = data[c]?.getOrNull(r)?.toPyString() ?: "NaN"
                v.padStart(colWidths[c] ?: v.length)
            })
            if (r < limit - 1) sb.append('\n')
        }
        if (rowCount > limit) sb.append("\n... ($rowCount rows total)")
        return sb.toString()
    }
    override fun toPyRepr() = toPyString()
}

class PyGroupBy(
    val source: PyDataFrame,
    val byCol: String
) : PyValue() {
    override val typeName = "DataFrameGroupBy"
}

object PyPandasModule {

    private fun present(value: PyValue) = value !is PyNone && !(value is PyFloat && value.value.isNaN())

    private fun extractDoubles(values: List<PyValue>): List<Double> = values.mapNotNull {
        when (it) {
            is PyInt -> it.toDouble()
            is PyFloat -> it.value.takeUnless { number -> number.isNaN() }
            is PyBool -> if (it.value) 1.0 else 0.0
            else -> null
        }
    }

    fun applySeriesBinary(interp: PyInterpreter, l: PyValue, r: PyValue, op: (Double, Double) -> Double): PySeries {
        return when {
            l is PySeries && r is PySeries -> {
                fun compute(a: PyValue?, b: PyValue?): PyFloat =
                    if (a == null || b == null || a is PyNone || b is PyNone) PyFloat(Double.NaN)
                    else PyFloat(op(interp.asDouble(a, "Series"), interp.asDouble(b, "Series")))
                val name = if (l.name == r.name) l.name else null
                if (l.sameIndex(r)) return PySeries(name, MutableList(l.values.size) { compute(l.values[it], r.values[it]) }, l.index)
                fun groups(series: PySeries) = series.index.indices.groupBy({ PyKey(series.index[it]) }, { series.values[it] })
                val left = groups(l)
                val right = groups(r)
                val keys = left.keys + right.keys
                val ordered = try { keys.sortedWith { a, b -> interp.compareValues(a.value, b.value) } }
                    catch (_: PyRuntimeError) { keys.toList() }
                val labels = mutableListOf<PyValue>()
                val values = mutableListOf<PyValue>()
                for (key in ordered) {
                    for (a in left[key] ?: listOf(null)) for (b in right[key] ?: listOf(null)) {
                        labels.add(key.value)
                        values.add(compute(a, b))
                    }
                }
                PySeries(name, values, labels)
            }
            l is PySeries -> {
                val scalar = interp.asDouble(r, "Series")
                PySeries(l.name, l.values.map { PyFloat(op(interp.asDouble(it, "Series"), scalar)) }.toMutableList(), l.index)
            }
            r is PySeries -> {
                val scalar = interp.asDouble(l, "Series")
                PySeries(r.name, r.values.map { PyFloat(op(scalar, interp.asDouble(it, "Series"))) }.toMutableList(), r.index)
            }
            else -> throw PyRuntimeError("TypeError", "invalid Series operation")
        }
    }

    suspend fun compareSeries(interp: PyInterpreter, l: PyValue, r: PyValue, cmp: suspend (PyValue, PyValue) -> Boolean): PySeries {
        return when {
            l is PySeries && r is PySeries -> {
                if (!l.sameIndex(r)) throw PyRuntimeError("ValueError", "Series must have identical labels for comparison")
                val n = l.values.size
                PySeries(l.name, MutableList(n) { i -> PyBool.of(cmp(l.values[i], r.values[i])) }, l.index.take(n))
            }
            l is PySeries -> {
                PySeries(l.name, l.values.map { PyBool.of(cmp(it, r)) }.toMutableList(), l.index)
            }
            r is PySeries -> {
                PySeries(r.name, r.values.map { PyBool.of(cmp(l, it)) }.toMutableList(), r.index)
            }
            else -> throw PyRuntimeError("TypeError", "invalid Series comparison")
        }
    }

    private fun endRows(interp: PyInterpreter, size: Int, method: String, args: List<PyValue>, kw: Map<String, PyValue>): IntRange {
        if (args.size > 1 || kw.keys.any { it != "n" } || (args.isNotEmpty() && "n" in kw))
            throw PyRuntimeError("TypeError", "$method expects a single row count")
        val limit = size.toBigInteger()
        val n = (args.firstOrNull() ?: kw["n"])?.let { interp.asBigInt(it, method) } ?: 5.toBigInteger()
        val count = (if (n.signum() < 0) limit + n else n).coerceIn(0.toBigInteger(), limit).toInt()
        return if (method == "head") 0 until count else size - count until size
    }

    fun getSeriesAttr(interp: PyInterpreter, s: PySeries, attr: String, line: Int): PyValue = when (attr) {
        "loc", "iloc" -> TableSelector(s, attr == "iloc")
        "rolling", "expanding" -> windowFunction(interp, s, attr)
        "name" -> s.name?.let { PyStr(it) } ?: PyNone
        "index" -> tableIndex(s.index)
        "resample" -> resample(interp, s)
        "values" -> tableArray(intArrayOf(s.values.size), s.values)
        "to_numpy" -> PyBuiltinFunction("to_numpy") { _, _, _ -> tableArray(intArrayOf(s.values.size), s.values) }
        "shape" -> PyTuple(listOf(PyInt(s.values.size.toLong())))
        "size" -> PyInt(s.values.size.toLong())
        "tolist" -> PyBuiltinFunction("tolist") { _, _, _ -> PyList(s.values.toMutableList()) }
        "head", "tail" -> PyBuiltinFunction(attr) { a, kw, _ ->
            val rows = endRows(interp, s.values.size, attr, a, kw)
            PySeries(s.name, s.values.slice(rows).toMutableList(), s.index.slice(rows))
        }
        "sum" -> PyBuiltinFunction("sum") { _, _, _ -> PyFloat(extractDoubles(s.values).sum()) }
        "mean" -> PyBuiltinFunction("mean") { _, _, _ ->
            val d = extractDoubles(s.values)
            PyFloat(if (d.isEmpty()) Double.NaN else d.average())
        }
        "median" -> PyBuiltinFunction("median") { _, _, _ ->
            val d = extractDoubles(s.values).sorted()
            if (d.isEmpty()) PyFloat(Double.NaN)
            else PyFloat(if (d.size % 2 == 1) d[d.size / 2] else (d[d.size / 2 - 1] + d[d.size / 2]) / 2.0)
        }
        "min" -> PyBuiltinFunction("min") { _, _, _ -> PyFloat(extractDoubles(s.values).minOrNull() ?: Double.NaN) }
        "max" -> PyBuiltinFunction("max") { _, _, _ -> PyFloat(extractDoubles(s.values).maxOrNull() ?: Double.NaN) }
        "std" -> PyBuiltinFunction("std") { _, _, _ ->
            val d = extractDoubles(s.values)
            if (d.size < 2) PyFloat(Double.NaN) else {
                val m = d.average()
                PyFloat(sqrt(d.sumOf { (it - m) * (it - m) } / (d.size - 1)))
            }
        }
        "count" -> PyBuiltinFunction("count") { _, _, _ -> PyInt(s.values.count(::present).toLong()) }
        "unique" -> PyBuiltinFunction("unique") { _, _, _ ->
            val seen = mutableListOf<PyValue>()
            for (v in s.values) if (seen.none { it.pyEquals(v) }) seen.add(v)
            PyList(seen)
        }
        "value_counts" -> PyBuiltinFunction("value_counts") { _, _, _ ->
            val counts = LinkedHashMap<PyKey, Int>()
            for (v in s.values) counts[PyKey(v)] = (counts[PyKey(v)] ?: 0) + 1
            val sorted = counts.entries.sortedByDescending { it.value }
            PySeries("count", sorted.map { PyInt(it.value.toLong()) }.toMutableList(), sorted.map { it.key.value })
        }
        "dropna" -> PyBuiltinFunction("dropna") { _, _, _ ->
            val pairs = s.values.zip(s.index).filter { (v, _) -> v !is PyNone && !(v is PyFloat && v.value.isNaN()) }
            PySeries(s.name, pairs.map { it.first }.toMutableList(), pairs.map { it.second })
        }
        "fillna" -> PyBuiltinFunction("fillna") { a, _, _ ->
            val fill = a[0]
            PySeries(s.name, s.values.map { if (it is PyNone || (it is PyFloat && it.value.isNaN())) fill else it }.toMutableList(), s.index)
        }
        "sort_values" -> PyBuiltinFunction("sort_values") { _, kw, _ ->
            val asc = kw["ascending"]?.isTruthy() ?: true
            val paired = s.values.zip(s.index).sortedWith { a, b ->
                val cmp = interp.compareValues(a.first, b.first)
                if (asc) cmp else -cmp
            }
            PySeries(s.name, paired.map { it.first }.toMutableList(), paired.map { it.second })
        }
        "apply" -> PyBuiltinFunction("apply") { a, _, ln ->
            val fn = a[0]
            val out = mutableListOf<PyValue>()
            for (v in s.values) out.add(interp.callValue(fn, listOf(v), emptyMap(), ln))
            PySeries(s.name, out, s.index)
        }
        "describe" -> PyBuiltinFunction("describe") { _, _, _ ->
            val d = extractDoubles(s.values).sorted()
            val cnt = d.size.toDouble()
            val mean = if (d.isEmpty()) Double.NaN else d.average()
            val std = if (d.size < 2) Double.NaN else sqrt(d.sumOf { (it - mean) * (it - mean) } / (d.size - 1))
            val minV = d.firstOrNull() ?: Double.NaN
            val p25 = quantile(d, 0.25)
            val p50 = quantile(d, 0.50)
            val p75 = quantile(d, 0.75)
            val maxV = d.lastOrNull() ?: Double.NaN
            PySeries(
                s.name,
                mutableListOf(PyFloat(cnt), PyFloat(mean), PyFloat(std), PyFloat(minV), PyFloat(p25), PyFloat(p50), PyFloat(p75), PyFloat(maxV)),
                listOf("count", "mean", "std", "min", "25%", "50%", "75%", "max").map { PyStr(it) }
            )
        }
        "plot" -> PyBuiltinFunction("plot") { a, kw, _ ->
            val kind = (kw["kind"] as? PyStr)?.value?.lowercase() ?: "line"
            val title = (kw["title"] as? PyStr)?.value ?: s.name ?: ""
            val labels = s.index.map { it.toPyString() }
            val nums = s.values.map { interp.asDouble(it, "plot") }
            when (kind) {
                "bar" -> interp.plotContext.addBar(labels, nums, s.name, null, horizontal = false)
                "barh" -> interp.plotContext.addBar(labels, nums, s.name, null, horizontal = true)
                "hist" -> interp.plotContext.addHist(nums, 10, s.name, null)
                "pie" -> interp.plotContext.addPie(labels, nums.map { it.coerceAtLeast(0.0) }, true)
                else -> interp.plotContext.addLine(List(nums.size) { it.toDouble() }, nums, s.name, null, 2.5f, false, false)
            }
            if (title.isNotEmpty()) interp.plotContext.setTitle(title)
            PyNone
        }
        else -> throw PyRuntimeError("AttributeError", "'Series' object has no attribute '$attr'", line)
    }

    fun getDataFrameAttr(interp: PyInterpreter, df: PyDataFrame, attr: String, line: Int): PyValue = when (attr) {
        "loc", "iloc" -> TableSelector(df, attr == "iloc")
        "rolling", "expanding" -> windowFunction(interp, df, attr)
        "apply", "merge", "join", "pivot", "pivot_table" -> tableFunction(interp, attr, df)
        "columns" -> PyList(df.columns.map { PyStr(it) }.toMutableList())
        "shape" -> PyTuple(listOf(PyInt(df.rowCount.toLong()), PyInt(df.columns.size.toLong())))
        "index" -> tableIndex(df.index)
        "to_excel" -> workbookFunction(interp, df)
        "set_index", "reset_index" -> modifyIndex(interp, df, attr)
        "resample" -> resample(interp, df)
        "values" -> dfToNdArray(df)
        "to_numpy" -> PyBuiltinFunction("to_numpy") { _, _, _ -> dfToNdArray(df) }
        "head", "tail" -> PyBuiltinFunction(attr) { a, kw, _ ->
            sliceDataFrame(df, endRows(interp, df.rowCount, attr, a, kw))
        }
        "mean" -> numericColReduce(df, "mean") { if (it.isEmpty()) Double.NaN else it.average() }
        "sum" -> numericColReduce(df, "sum") { it.sum() }
        "min" -> numericColReduce(df, "min") { it.minOrNull() ?: Double.NaN }
        "max" -> numericColReduce(df, "max") { it.maxOrNull() ?: Double.NaN }
        "std" -> numericColReduce(df, "std") { d ->
            if (d.size < 2) Double.NaN else { val m = d.average(); sqrt(d.sumOf { (it - m) * (it - m) } / (d.size - 1)) }
        }
        "describe" -> PyBuiltinFunction("describe") { _, _, _ ->
            val numCols = df.columns.filter { c -> extractDoubles(df.data[c].orEmpty()).isNotEmpty() }
            val statsRows = listOf("count", "mean", "std", "min", "25%", "50%", "75%", "max")
            val outData = LinkedHashMap<String, MutableList<PyValue>>()
            for (c in numCols) {
                val d = extractDoubles(df.data[c].orEmpty()).sorted()
                val m = if (d.isEmpty()) Double.NaN else d.average()
                val sd = if (d.size < 2) Double.NaN else sqrt(d.sumOf { (it - m) * (it - m) } / (d.size - 1))
                outData[c] = mutableListOf(
                    PyFloat(d.size.toDouble()), PyFloat(m), PyFloat(sd), PyFloat(d.firstOrNull() ?: Double.NaN),
                    PyFloat(quantile(d, 0.25)), PyFloat(quantile(d, 0.50)), PyFloat(quantile(d, 0.75)), PyFloat(d.lastOrNull() ?: Double.NaN)
                )
            }
            PyDataFrame(numCols.toMutableList(), outData, statsRows.map { PyStr(it) })
        }
        "sort_values" -> PyBuiltinFunction("sort_values") { a, kw, _ ->
            val by = (kw["by"] as? PyStr)?.value ?: (a.firstOrNull() as? PyStr)?.value
                ?: throw PyRuntimeError("TypeError", "sort_values() missing 'by' column")
            val colVals = df.data[by] ?: throw PyRuntimeError("KeyError", by)
            val asc = kw["ascending"]?.isTruthy() ?: true
            val order = (0 until df.rowCount).sortedWith { i, j ->
                val c = interp.compareValues(colVals[i], colVals[j])
                if (asc) c else -c
            }
            reorderDataFrame(df, order)
        }
        "groupby" -> PyBuiltinFunction("groupby") { a, _, _ ->
            val by = (a.firstOrNull() as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "groupby() expects column name")
            if (by !in df.data) throw PyRuntimeError("KeyError", by)
            PyGroupBy(df, by)
        }
        "drop" -> PyBuiltinFunction("drop") { _, kw, _ ->
            val colsArg = kw["columns"] ?: throw PyRuntimeError("TypeError", "drop(columns=...) requires columns argument")
            val toDrop = when (colsArg) {
                is PyStr -> setOf(colsArg.value)
                else -> interp.toIterable(colsArg).map { (it as PyStr).value }.toSet()
            }
            val keep = df.columns.filter { it !in toDrop }.toMutableList()
            val outData = LinkedHashMap<String, MutableList<PyValue>>()
            keep.forEach { c -> outData[c] = df.data[c]!!.toMutableList() }
            PyDataFrame(keep, outData, df.index.toList())
        }
        "dropna" -> PyBuiltinFunction("dropna") { _, _, _ ->
            val keepIdx = (0 until df.rowCount).filter { r ->
                df.columns.all { c ->
                    val v = df.data[c]?.get(r)
                    v != null && v !is PyNone && !(v is PyFloat && v.value.isNaN())
                }
            }
            reorderDataFrame(df, keepIdx)
        }
        "fillna" -> PyBuiltinFunction("fillna") { a, _, _ ->
            val fill = a[0]
            val outData = LinkedHashMap<String, MutableList<PyValue>>()
            for (c in df.columns) {
                outData[c] = df.data[c]!!.map { if (it is PyNone || (it is PyFloat && it.value.isNaN())) fill else it }.toMutableList()
            }
            PyDataFrame(df.columns.toMutableList(), outData, df.index.toList())
        }
        "to_csv" -> PyBuiltinFunction("to_csv") { a, kw, _ ->
            val sep = (kw["sep"] as? PyStr)?.value ?: ","
            if (sep.length != 1) throw PyRuntimeError("ValueError", "expected one separator character")
            fun escape(value: String): String =
                if (value.any { it == sep[0] || it == '"' || it == '\r' || it == '\n' } || value.isEmpty())
                    "\"" + value.replace("\"", "\"\"") + "\"" else value
            val header = buildString {
                append(df.columns.joinToString(sep, transform = ::escape))
                for (r in 0 until df.rowCount) {
                    append('\n')
                    append(df.columns.joinToString(sep) { c -> escape(df.data[c]?.get(r)?.toPyString() ?: "") })
                }
            }
            val path = (a.firstOrNull() as? PyStr)?.value
            if (path != null) {
                val f = PyStdLib.resolveWorkspaceFile(interp.workspaceDir, path)
                f.parentFile?.mkdirs()
                f.writeText(header + "\n")
                PyNone
            } else {
                PyStr(header + "\n")
            }
        }
        "to_dict" -> PyBuiltinFunction("to_dict") { _, _, _ ->
            val d = PyDict()
            for (c in df.columns) {
                val inner = PyDict()
                for (r in 0 until df.rowCount) {
                    inner.entries[PyKey(df.index[r])] = df.data[c]!![r]
                }
                d.entries[PyKey(PyStr(c))] = inner
            }
            d
        }
        "iterrows" -> PyBuiltinFunction("iterrows") { _, _, _ ->
            val out = mutableListOf<PyValue>()
            for (r in 0 until df.rowCount) {
                val vals = df.columns.map { df.data[it]!![r] }.toMutableList()
                val idx = df.columns.map { PyStr(it) }
                out.add(PyTuple(listOf(df.index[r], PySeries(null, vals, idx))))
            }
            PyList(out)
        }
        "info" -> PyBuiltinFunction("info") { _, _, _ ->
            val sb = StringBuilder("<class 'pandas.core.frame.DataFrame'>\nRangeIndex: ${df.rowCount} entries\nColumns (${df.columns.size}): ${df.columns.joinToString(", ")}\n")
            interp.emitStdout(sb.toString())
            PyNone
        }
        "plot" -> PyBuiltinFunction("plot") { _, kw, _ ->
            val kind = (kw["kind"] as? PyStr)?.value?.lowercase() ?: "line"
            val xCol = (kw["x"] as? PyStr)?.value
            val yCol = (kw["y"] as? PyStr)?.value
            val title = (kw["title"] as? PyStr)?.value ?: ""
            if (xCol != null && yCol != null) {
                val xs = df.data[xCol].orEmpty()
                val ys = df.data[yCol].orEmpty().map { interp.asDouble(it, "plot") }
                when (kind) {
                    "bar" -> interp.plotContext.addBar(xs.map { it.toPyString() }, ys, yCol, null, horizontal = false)
                    "scatter" -> interp.plotContext.addScatter(xs.map { interp.asDouble(it, "plot") }, ys, yCol, null, 5.5f)
                    else -> interp.plotContext.addLine(xs.map { interp.asDouble(it, "plot") }, ys, yCol, null, 2.5f, false, false)
                }
            } else {
                df.columns.forEach { c ->
                    val d = extractDoubles(df.data[c].orEmpty())
                    if (d.size == df.rowCount) {
                        interp.plotContext.addLine(List(d.size) { it.toDouble() }, d, c, null, 2.5f, false, false)
                    }
                }
            }
            if (title.isNotEmpty()) interp.plotContext.setTitle(title)
            PyNone
        }
        else -> {
            if (attr in df.data) {
                PySeries(attr, df.data[attr]!!.toMutableList(), df.index)
            } else {
                throw PyRuntimeError("AttributeError", "'DataFrame' object has no attribute '$attr'", line)
            }
        }
    }

    fun getGroupByAttr(gb: PyGroupBy, attr: String, line: Int): PyValue {
        fun aggregate(op: (List<Double>) -> Double): PyBuiltinFunction = PyBuiltinFunction(attr) { _, _, _ ->
            val df = gb.source
            val byVals = df.data[gb.byCol].orEmpty()
            val groups = LinkedHashMap<PyKey, MutableList<Int>>()
            byVals.forEachIndexed { rowIdx, keyVal ->
                groups.getOrPut(PyKey(keyVal)) { mutableListOf() }.add(rowIdx)
            }
            val numCols = df.columns.filter { c -> c != gb.byCol && extractDoubles(df.data[c].orEmpty()).isNotEmpty() }
            val outData = LinkedHashMap<String, MutableList<PyValue>>()
            numCols.forEach { outData[it] = mutableListOf() }
            val newIndex = mutableListOf<PyValue>()
            for ((k, rows) in groups) {
                newIndex.add(k.value)
                for (c in numCols) {
                    val vals = extractDoubles(rows.map { df.data[c]!![it] })
                    outData[c]!!.add(PyFloat(if (vals.isEmpty()) Double.NaN else op(vals)))
                }
            }
            PyDataFrame(numCols.toMutableList(), outData, newIndex)
        }
        return when (attr) {
            "mean" -> aggregate { it.average() }
            "sum" -> aggregate { it.sum() }
            "min" -> aggregate { it.min() }
            "max" -> aggregate { it.max() }
            "count" -> PyBuiltinFunction("count") { _, _, _ ->
                val df = gb.source
                val byVals = df.data[gb.byCol].orEmpty()
                val groups = LinkedHashMap<PyKey, MutableList<Int>>()
                byVals.forEachIndexed { idx, v -> groups.getOrPut(PyKey(v)) { mutableListOf() }.add(idx) }
                val cols = df.columns.filter { it != gb.byCol }
                val outData = LinkedHashMap<String, MutableList<PyValue>>()
                cols.forEach { outData[it] = mutableListOf() }
                val newIndex = mutableListOf<PyValue>()
                for ((k, rows) in groups) {
                    newIndex.add(k.value)
                    for (c in cols) outData[c]!!.add(PyInt(rows.count { present(df.data[c]!![it]) }.toLong()))
                }
                PyDataFrame(cols.toMutableList(), outData, newIndex)
            }
            else -> throw PyRuntimeError("AttributeError", "'DataFrameGroupBy' object has no attribute '$attr'", line)
        }
    }

    private fun numericColReduce(df: PyDataFrame, name: String, fn: (List<Double>) -> Double): PyBuiltinFunction =
        PyBuiltinFunction(name) { _, _, _ ->
            val cols = mutableListOf<PyValue>()
            val vals = mutableListOf<PyValue>()
            for (c in df.columns) {
                val nums = extractDoubles(df.data[c].orEmpty())
                if (nums.isNotEmpty()) {
                    cols.add(PyStr(c))
                    vals.add(PyFloat(fn(nums)))
                }
            }
            PySeries(null, vals, cols)
        }

    fun sliceDataFrame(df: PyDataFrame, indices: IntRange): PyDataFrame {
        val outData = LinkedHashMap<String, MutableList<PyValue>>()
        for (c in df.columns) {
            outData[c] = indices.map { df.data[c]!![it] }.toMutableList()
        }
        return PyDataFrame(df.columns.toMutableList(), outData, indices.map { df.index[it] })
    }

    fun reorderDataFrame(df: PyDataFrame, order: List<Int>): PyDataFrame {
        val outData = LinkedHashMap<String, MutableList<PyValue>>()
        for (c in df.columns) {
            outData[c] = order.map { df.data[c]!![it] }.toMutableList()
        }
        return PyDataFrame(df.columns.toMutableList(), outData, order.map { df.index[it] })
    }

    private fun dfToNdArray(df: PyDataFrame): PyValue {
        val rows = df.rowCount
        val cols = df.columns.size
        checkAllocation(rows.toLong() * cols, 16)
        val values = List(rows * cols) { i -> df.data.getValue(df.columns[i % cols])[i / cols] }
        return tableArray(intArrayOf(rows, cols), values)
    }

    private fun quantile(sorted: List<Double>, q: Double): Double {
        if (sorted.isEmpty()) return Double.NaN
        if (sorted.size == 1) return sorted[0]
        val pos = q * (sorted.size - 1)
        val lo = pos.toInt()
        val hi = minOf(lo + 1, sorted.lastIndex)
        val frac = pos - lo
        return sorted[lo] * (1.0 - frac) + sorted[hi] * frac
    }

    fun createPandasModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("pandas")
        installIndexFunctions(interp, mod)
        for (name in listOf("merge", "pivot", "pivot_table")) mod.attrs[name] = tableFunction(interp, name)
        mod.attrs["read_json"] = readJsonFrame(interp, mod)
        mod.attrs["__version__"] = PyStr("2.2.0-pypocket")

        mod.attrs["Series"] = PyBuiltinFunction("Series") { a, kw, _ ->
            val raw = a.firstOrNull() ?: kw["data"] ?: PyList()
            val vals = interp.collectItems(raw).toMutableList()
            val name = (kw["name"] as? PyStr)?.value
            val idx = kw["index"]?.let { interp.indexRows(it) } ?: List(vals.size) { PyInt(it.toLong()) }
            PySeries(name, vals, idx)
        }

        mod.attrs["DataFrame"] = PyBuiltinFunction("DataFrame") { a, kw, _ ->
            val raw = a.firstOrNull() ?: kw["data"]
            val src = if (raw is PyGenerator) PyList(interp.collectItems(raw).toMutableList()) else raw
            val explicitCols = (kw["columns"] ?: a.getOrNull(2))?.takeUnless { it is PyNone }
                ?.let { interp.toIterable(it).map { c -> c.toPyString() } }
            fun matrixColumns(width: Int, defaultName: (Int) -> String): MutableList<String> {
                if (explicitCols != null && explicitCols.size != width) {
                    throw PyRuntimeError("ValueError", "${explicitCols.size} columns passed, passed data had $width columns")
                }
                return explicitCols?.toMutableList() ?: MutableList(width, defaultName)
            }
            val explicitIdx = kw["index"]?.let { interp.indexRows(it) }
            when (src) {
                null, is PyNone -> PyDataFrame(explicitCols?.toMutableList() ?: mutableListOf(), LinkedHashMap(), explicitIdx ?: emptyList())
                is PyDict -> {
                    val cols = mutableListOf<String>()
                    val data = LinkedHashMap<String, MutableList<PyValue>>()
                    var rowLen = 0
                    for ((k, v) in src.entries) {
                        val colName = k.value.toPyString()
                        cols.add(colName)
                        val list: MutableList<PyValue> = when (v) {
                            is PySeries -> v.values.toMutableList()
                            is PyNdArray -> v.data.map { PyFloat(it) }.toMutableList()
                            is PyList, is PyTuple, is PyRange, is PyGenerator -> interp.collectItems(v).toMutableList()
                            else -> mutableListOf(v)
                        }
                        rowLen = maxOf(rowLen, list.size)
                        data[colName] = list
                    }
                    for (c in cols) {
                        val list = data[c]!!
                        if (list.size == 1 && rowLen > 1) {
                            val single = list[0]
                            data[c] = MutableList(rowLen) { single }
                        }
                    }
                    if (data.values.any { it.size != rowLen } || explicitIdx != null && explicitIdx.size != rowLen)
                        throw PyRuntimeError("ValueError", "Inconsistent column or index lengths")
                    PyDataFrame(cols, data, explicitIdx ?: List(rowLen) { PyInt(it.toLong()) })
                }
                is PyList -> {
                    val rows = src.items
                    if (rows.isEmpty()) {
                        PyDataFrame(explicitCols?.toMutableList() ?: mutableListOf(), LinkedHashMap(), emptyList())
                    } else if (rows[0] is PyDict) {
                        val colOrder = explicitCols?.toMutableList() ?: mutableListOf<String>().also { list ->
                            rows.forEach { r ->
                                (r as PyDict).entries.keys.forEach { k ->
                                    val cname = k.value.toPyString()
                                    if (cname !in list) list.add(cname)
                                }
                            }
                        }
                        val data = LinkedHashMap<String, MutableList<PyValue>>()
                        colOrder.forEach { data[it] = mutableListOf() }
                        rows.forEach { r ->
                            val d = r as PyDict
                            colOrder.forEach { c ->
                                val v = d.entries.entries.firstOrNull { it.key.value.toPyString() == c }?.value ?: PyNone
                                data[c]!!.add(v)
                            }
                        }
                        PyDataFrame(colOrder, data, explicitIdx ?: List(rows.size) { PyInt(it.toLong()) })
                    } else {
                        val mat = rows.map { interp.toIterable(it) }
                        val cols = matrixColumns(mat.maxOf { it.size }) { "col_$it" }
                        val data = LinkedHashMap<String, MutableList<PyValue>>()
                        cols.forEachIndexed { cIdx, cName ->
                            data[cName] = mat.map { it.getOrElse(cIdx) { PyNone } }.toMutableList()
                        }
                        PyDataFrame(cols, data, explicitIdx ?: List(mat.size) { PyInt(it.toLong()) })
                    }
                }
                is PyNdArray -> {
                    val rows = if (src.ndim == 2) src.shape[0] else src.size
                    val colsCount = if (src.ndim == 2) src.shape[1] else 1
                    val cols = matrixColumns(colsCount) { it.toString() }
                    val data = LinkedHashMap<String, MutableList<PyValue>>()
                    cols.forEachIndexed { cIdx, cName ->
                        data[cName] = MutableList(rows) { r -> PyFloat(src.data[r * colsCount + cIdx]) }
                    }
                    PyDataFrame(cols, data, explicitIdx ?: List(rows) { PyInt(it.toLong()) })
                }
                else -> throw PyRuntimeError("ValueError", "DataFrame constructor not properly called")
            }
        }

        mod.attrs["read_csv"] = PyBuiltinFunction("read_csv") { a, kw, _ ->
            val path = (a.firstOrNull() as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "read_csv() expects file path")
            val sep = ((kw["sep"] as? PyStr)?.value ?: ",").first()
            val f = PyStdLib.resolveWorkspaceFile(interp.workspaceDir, path)
            if (!f.exists()) throw PyRuntimeError("FileNotFoundError", "[Errno 2] No such file: '$path'")
            val lines = csvRows(f.readText(), sep)
            if (lines.isEmpty()) return@PyBuiltinFunction PyDataFrame(mutableListOf(), LinkedHashMap(), emptyList())
            val headers = lines[0].toMutableList()
            val data = LinkedHashMap<String, MutableList<PyValue>>()
            headers.forEach { data[it] = mutableListOf() }
            for (r in 1 until lines.size) {
                val cells = lines[r]
                headers.forEachIndexed { cIdx, h ->
                    data[h]!!.add(parseCsvCell(cells.getOrElse(cIdx) { "" }))
                }
            }
            val nRows = (lines.size - 1).coerceAtLeast(0)
            PyDataFrame(headers, data, List(nRows) { PyInt(it.toLong()) })
        }

        mod.attrs["concat"] = PyBuiltinFunction("concat") { a, _, _ ->
            val dfs = interp.toIterable(a[0]).filterIsInstance<PyDataFrame>()
            if (dfs.isEmpty()) return@PyBuiltinFunction PyDataFrame(mutableListOf(), LinkedHashMap(), emptyList())
            val cols = dfs.flatMap { it.columns }.distinct().toMutableList()
            val outData = LinkedHashMap<String, MutableList<PyValue>>()
            cols.forEach { outData[it] = mutableListOf() }
            val outIdx = mutableListOf<PyValue>()
            dfs.forEach { df ->
                for (c in cols) outData[c]!!.addAll(df.data[c] ?: MutableList(df.rowCount) { PyNone })
                outIdx.addAll(df.index)
            }
            PyDataFrame(cols, outData, outIdx)
        }

        return mod
    }

    private fun csvRows(text: String, sep: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val fields = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var started = false
        fun finishField() {
            fields.add(field.toString())
            field.clear()
        }
        fun finishRow() {
            if (!started) return
            finishField()
            rows.add(fields.toList())
            fields.clear()
            started = false
        }
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (!quoted && (c == '\n' || c == '\r')) {
                finishRow()
                continue
            }
            started = true
            when {
                quoted && c == '"' && text.getOrNull(i) == '"' -> { field.append(c); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == sep -> finishField()
                else -> field.append(c)
            }
        }
        if (quoted) throw PyRuntimeError("ValueError", "unterminated CSV field")
        finishRow()
        return rows
    }

    private fun parseCsvCell(raw: String): PyValue {
        if (raw.isEmpty() || raw.equals("nan", true) || raw.equals("null", true) || raw.equals("none", true)) return PyNone
        raw.toLongOrNull()?.let { return PyInt(it) }
        raw.toDoubleOrNull()?.let { return PyFloat(it) }
        if (raw.equals("true", true)) return PyBool.TRUE
        if (raw.equals("false", true)) return PyBool.FALSE
        return PyStr(raw)
    }
}
