package com.example.python

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.*

private fun badIndex(message: String): Nothing = throw PyRuntimeError("ValueError", message)
internal class IndexRows(val rows: List<PyValue>, val names: List<PyValue>) : List<PyValue> by rows
internal class TableIndex(val labels: IndexRows) : PyList(labels.toMutableList()) {
    override val typeName get() = if (labels.names.size > 1) "MultiIndex" else "Index"
    fun attr(interp: PyInterpreter, name: String): PyValue? = when (name) {
        "names" -> PyList(labels.names.toMutableList())
        "name" -> labels.names.singleOrNull() ?: PyNone
        "nlevels" -> PyInt(labels.names.size)
        "tolist", "to_list" -> PyBuiltinFunction(name) { _, _, _ -> PyList(items.toMutableList()) }
        "get_level_values" -> PyBuiltinFunction(name) { a, _, _ ->
            val key = a.firstOrNull() ?: badIndex("Expected an index level")
            val level = if (key is PyInt) interp.normalizeIndex(key, labels.names.size, 0)
                else labels.names.indexOfFirst { it.pyEquals(key) }
            if (level < 0) throw PyRuntimeError("KeyError", key.toPyString())
            TableIndex(IndexRows(items.map { if (it is PyTuple) it.items[level] else it }, listOf(labels.names[level])))
        }
        else -> null
    }
}

internal fun tableIndex(labels: List<PyValue>): TableIndex {
    val levels = (labels.firstOrNull() as? PyTuple)?.items?.size ?: 1
    return TableIndex(labels as? IndexRows ?: IndexRows(labels, List(levels) { PyNone }))
}

internal fun PyInterpreter.indexRows(raw: PyValue): List<PyValue> =
    if (raw is TableIndex) raw.labels else toIterable(raw)

internal fun modifyIndex(interp: PyInterpreter, df: PyDataFrame, method: String) =
    PyBuiltinFunction(method) { a, kw, _ ->
        val cols = df.columns.toMutableList()
        val data = linkedMapOf<String,MutableList<PyValue>>()
        val labels: List<PyValue>
        if (method == "set_index") {
            val keys = a.firstOrNull() ?: kw["keys"] ?: badIndex("Expected index columns")
            val names = if (keys is PyStr) listOf(keys) else interp.toIterable(keys)
            if (names.isEmpty()) badIndex("No index columns")
            val values = names.map { df.data[it.toPyString()] ?: throw PyRuntimeError("KeyError",it.toPyString()) }
            if (kw["drop"]?.isTruthy() != false) cols.removeAll(names.map { it.toPyString() }.toSet())
            labels = IndexRows(List(df.rowCount) { i ->
                if (values.size == 1) values.first()[i] else PyTuple(values.map { it[i] })
            }, names)
        } else {
            val index = tableIndex(df.index).labels
            if (kw["drop"]?.isTruthy() != true) {
                for ((i,key) in index.names.withIndex()) {
                    val name = if (key !is PyNone) key.toPyString() else if (index.names.size == 1 && "index" !in cols) "index" else "level_$i"
                    if (name in cols) badIndex("Duplicate column $name")
                    cols.add(i,name)
                    data[name] = index.map { if (it is PyTuple) it.items[i] else it }.toMutableList()
                }
            }
            labels = List(df.index.size) { PyInt(it) }
        }
        for (col in cols) if (col !in data) data[col] = df.data.getValue(col).toMutableList()
        PyDataFrame(cols,data,labels)
    }

private fun multiIndex(interp: PyInterpreter): PyModule {
    val mod = PyModule("MultiIndex")
    for (name in listOf("from_product","from_arrays","from_tuples")) {
        mod.attrs[name] = PyBuiltinFunction(name) { args, kw, _ ->
            val raw = args.firstOrNull() ?: badIndex("Missing index values")
            val groups = interp.toIterable(raw).map { interp.toIterable(it) }
            if (groups.isEmpty()) badIndex("Empty index")
            val n = if (name == "from_tuples") groups.first().size else groups.size
            if (n == 0 || n > 64) badIndex("Invalid number of levels")
            val names = kw["names"]?.let { interp.toIterable(it) } ?: List(n) { PyNone }
            if (names.size != n) badIndex("Index names length mismatch")
            val rows = when (name) {
                "from_product" -> {
                    val count = groups.fold(1L) { old, g -> (old * g.size).also { checkAllocation(it, 64 + n*8) } }
                    List(count.toInt()) { i ->
                        var rest = i
                        val row = MutableList<PyValue>(n) { PyNone }
                        for (j in groups.indices.reversed()) {
                            row[j] = groups[j][rest % groups[j].size]
                            rest /= groups[j].size
                        }
                        PyTuple(row)
                    }
                }
                else -> {
                    if (groups.any { it.size != groups.first().size }) badIndex("Unequal index lengths")
                    if (name == "from_arrays") groups.first().indices.map { i -> PyTuple(groups.map { it[i] }) }
                    else groups.map(::PyTuple)
                }
            }
            TableIndex(IndexRows(rows,names))
        }
    }
    return mod
}

internal fun durationMillis(freq: String): Long {
    val match = Regex("([0-9]*)(ms|s|min|h|d|w)", RegexOption.IGNORE_CASE).matchEntire(freq)
        ?: badIndex("Use a fixed interval in ms, s, min, h, D or W")
    val factor = when (match.groupValues[2].lowercase()) {
        "ms" -> 1L
        "s" -> 1000L
        "min" -> 60000L
        "h" -> 3600000L
        "d" -> 86400000L
        else -> 604800000L
    }
    val n = match.groupValues[1].ifEmpty { "1" }.toLongOrNull() ?: badIndex("Invalid duration")
    if (n !in 1L..315576000000000L/factor) badIndex("Duration out of range")
    return n * factor
}

private fun formatter(pattern: String) = SimpleDateFormat(pattern, Locale.ROOT).apply {
    timeZone = TimeZone.getTimeZone("UTC")
    isLenient = false
}

internal fun timeMillis(value: PyValue): Long {
    val s = value.toPyString().replace('T',' ').removeSuffix("Z")
    val pattern = when (s.length) {
        10 -> "yyyy-MM-dd"
        16 -> "yyyy-MM-dd HH:mm"
        19 -> "yyyy-MM-dd HH:mm:ss"
        23 -> "yyyy-MM-dd HH:mm:ss.SSS"
        else -> badIndex("Expected an ISO date or UTC timestamp")
    }
    val pos = ParsePosition(0)
    val date = formatter(pattern).parse(s,pos) ?: badIndex("Invalid date $s")
    if (pos.index != s.length) badIndex("Invalid date $s")
    return date.time
}

private fun timeLabel(time: Long): PyStr {
    val pattern = when {
        time % 86400000L == 0L -> "yyyy-MM-dd"
        time % 1000L == 0L -> "yyyy-MM-dd HH:mm:ss"
        else -> "yyyy-MM-dd HH:mm:ss.SSS"
    }
    return PyStr(formatter(pattern).format(Date(time)))
}

internal fun installIndexFunctions(interp: PyInterpreter, mod: PyModule) {
    mod.attrs["MultiIndex"] = multiIndex(interp)
    mod.attrs["read_excel"] = workbookFunction(interp)
    mod.attrs["to_datetime"] = PyBuiltinFunction("to_datetime") { a, kw, _ ->
        val obj = a.firstOrNull() ?: kw["arg"] ?: badIndex("Missing dates")
        fun convert(v: PyValue): PyValue = try { timeLabel(timeMillis(v)) }
            catch (e: PyRuntimeError) { if (kw["errors"]?.toPyString() == "coerce") PyNone else throw e }
        when (obj) {
            is PySeries -> PySeries(obj.name,obj.values.map(::convert).toMutableList(),obj.index)
            is PyList, is PyTuple -> tableIndex(interp.toIterable(obj).map(::convert))
            else -> convert(obj)
        }
    }
    mod.attrs["date_range"] = PyBuiltinFunction("date_range") { a, kw, _ ->
        fun arg(i: Int, key: String) = (a.getOrNull(i) ?: kw[key])?.takeUnless { it is PyNone }
        val first = arg(0,"start")?.let(::timeMillis)
        val last = arg(1,"end")?.let(::timeMillis)
        val periods = arg(2,"periods")?.let { interp.asLong(it,"periods") }
        val step = durationMillis(arg(3,"freq")?.toPyString() ?: "D")
        if (listOfNotNull(first,last,periods).size != 2) badIndex("Specify two of start, end and periods")
        val count = periods ?: if (last!! < first!!) 0 else (last-first)/step+1
        checkAllocation(count, 160)
        if (count > 0 && count-1 > 315576000000000L/step) badIndex("Date range too large")
        val start = first ?: (last!! - (count-1)*step)
        TableIndex(IndexRows(List(count.toInt()) { timeLabel(start+it*step) }, listOf(kw["name"] ?: PyNone)))
    }
}

internal fun resample(interp: PyInterpreter, obj: PyValue) = PyBuiltinFunction("resample") { a, kw, _ ->
    val step = durationMillis((a.firstOrNull() ?: kw["rule"] ?: badIndex("Missing frequency")).toPyString())
    val df = obj as? PyDataFrame
    val on = kw["on"]?.toPyString()
    val labels = if (on == null) df?.index ?: (obj as PySeries).index
        else df?.data?.get(on) ?: badIndex("Unknown date column")
    if (labels.isEmpty()) badIndex("No dates")
    val dates = labels.map(::timeMillis)
    val day = 86400000L
    val origin = dates.min() - ((dates.min()%day + day)%day)
    val count = (dates.max()-origin)/step+1
    checkAllocation(count, 160 + (df?.columns?.size ?: 1)*32)
    val groups = dates.indices.groupBy { ((dates[it]-origin)/step).toInt() }
    val index = List(count.toInt()) { timeLabel(origin+it*step) }
    val module = PyModule("Resampler")
    for (op in listOf("sum","mean","min","max","count","first","last")) {
        module.attrs[op] = PyBuiltinFunction(op) { _, _, _ ->
            fun reduce(values: List<PyValue>) = MutableList<PyValue>(index.size) { i ->
                val items = groups[i].orEmpty().map { values[it] }.filterNot { it is PyNone }
                when (op) {
                    "first" -> items.firstOrNull() ?: PyNone
                    "last" -> items.lastOrNull() ?: PyNone
                    else -> aggregateNumbers(interp,items,op)
                }
            }
            if (df != null) {
                val columns = df.columns.filter { it != on }.toMutableList()
                PyDataFrame(columns,columns.associateWithTo(linkedMapOf()) { reduce(df.data.getValue(it)) },index)
            } else PySeries((obj as PySeries).name,reduce(obj.values),index)
        }
    }
    module
}
