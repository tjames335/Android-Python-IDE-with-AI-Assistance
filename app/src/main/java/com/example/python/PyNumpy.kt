package com.example.python

import java.util.Locale
import kotlin.math.*
import kotlin.random.Random

class PyNdArray(
    val shape: IntArray,
    val data: DoubleArray,
    val isBoolMask: Boolean = false,
    val dtype: String = if (isBoolMask) "bool" else "float64"
) : PyValue() {
    override val typeName: String = "ndarray"
    val ndim: Int get() = shape.size
    val size: Int get() = data.size

    override fun isTruthy(): Boolean {
        return when (size) {
            0 -> false
            1 -> if (isBoolMask) data[0] != 0.0 else data[0] != 0.0
            else -> throw PyRuntimeError("ValueError", "The truth value of an array with more than one element is ambiguous. Use a.any() or a.all()")
        }
    }

    override fun toPyString(): String = formatArray(reprMode = false)
    override fun toPyRepr(): String = "array(${formatArray(reprMode = true)})"

    private fun formatScalar(v: Double): String {
        if (isBoolMask) return if (v != 0.0) "True" else "False"
        if ("int" in dtype) return v.toLong().toString()
        if (v.isNaN()) return "nan"
        if (v.isInfinite()) return if (v > 0) "inf" else "-inf"
        val r = v.toLong()
        return if (v == r.toDouble()) "$r." else String.format(Locale.US, "%.6g", v)
    }

    private fun formatArray(reprMode: Boolean): String {
        val sep = if (reprMode) ", " else " "
        return when (shape.size) {
            0 -> formatScalar(data.firstOrNull() ?: 0.0)
            1 -> data.joinToString(sep, "[", "]") { formatScalar(it) }
            2 -> {
                val rows = shape[0]
                val cols = shape[1]
                val rowStrs = (0 until rows).map { r ->
                    val start = r * cols
                    (0 until cols).map { c -> formatScalar(data[start + c]) }.joinToString(sep, "[", "]")
                }
                val rowJoin = if (reprMode) ",\n       " else "\n "
                "[${rowStrs.joinToString(rowJoin)}]"
            }
            else -> data.joinToString(sep, "[", "]") { formatScalar(it) }
        }
    }

    fun toPyList(): PyList {
        return when (shape.size) {
            0 -> PyList(mutableListOf(toPyElement(data.firstOrNull() ?: 0.0)))
            1 -> PyList(data.map { toPyElement(it) }.toMutableList())
            2 -> {
                val rows = shape[0]
                val cols = shape[1]
                PyList((0 until rows).map { r ->
                    val start = r * cols
                    PyList((0 until cols).map { c -> toPyElement(data[start + c]) }.toMutableList())
                }.toMutableList())
            }
            else -> {
                var offset = 0
                fun nested(axis: Int): PyList = PyList(MutableList<PyValue>(shape[axis]) {
                    if (axis == shape.lastIndex) toPyElement(data[offset++]) else nested(axis + 1)
                })
                nested(0)
            }
        }
    }

    fun toPyElement(v: Double): PyValue = if (isBoolMask) PyBool.of(v != 0.0) else if ("int" in dtype) PyInt(v.toLong()) else PyFloat(v)

    fun transpose(axes: IntArray = IntArray(ndim) { ndim - 1 - it }): PyNdArray {
        if (axes.size != ndim || axes.toSet().size != ndim || axes.any { it !in shape.indices })
            throw PyRuntimeError("ValueError", "axes must be a permutation of array dimensions")
        val dims = IntArray(ndim) { shape[axes[it]] }
        val strides = IntArray(ndim)
        var stride = 1
        for (axis in axes.reversed()) {
            strides[axis] = stride
            stride *= shape[axis]
        }
        val out = DoubleArray(size)
        for (i in data.indices) {
            var rest = i
            var dst = 0
            for (axis in shape.indices.reversed()) {
                dst += (rest % shape[axis]) * strides[axis]
                rest /= shape[axis]
            }
            out[dst] = data[i]
        }
        return PyNdArray(dims, out, isBoolMask, dtype)
    }

    fun reshape(newDims: IntArray): PyNdArray {
        var negIdx = -1
        var knownProd = 1L
        for (i in newDims.indices) {
            if (newDims[i] == -1) {
                if (negIdx != -1) throw PyRuntimeError("ValueError", "can only specify one unknown dimension")
                negIdx = i
            } else if (newDims[i] < 0) {
                throw PyRuntimeError("ValueError", "negative dimensions are not allowed")
            } else {
                knownProd = try {
                    Math.multiplyExact(knownProd, newDims[i].toLong())
                } catch (_: ArithmeticException) {
                    throw PyRuntimeError("ValueError", "reshape dimensions are too large")
                }
            }
        }
        val resolved = newDims.copyOf()
        if (negIdx != -1) {
            if (knownProd == 0L || size.toLong() % knownProd != 0L) throw PyRuntimeError("ValueError", "cannot reshape array of size $size")
            resolved[negIdx] = (size.toLong() / knownProd).toInt()
        } else if (knownProd != size.toLong()) {
            throw PyRuntimeError("ValueError", "cannot reshape array of size $size into shape (${newDims.joinToString(", ")})")
        }
        return PyNdArray(resolved, data.copyOf(), isBoolMask, dtype)
    }

    override fun pyEquals(other: PyValue): Boolean {
        if (other !is PyNdArray) return false
        return shape.contentEquals(other.shape) && data.contentEquals(other.data)
    }
}

object PyNumpyModule {
    fun toNdArray(interp: PyInterpreter, value: PyValue): PyNdArray {
        return when (value) {
            is PyNdArray -> value
            is PySeries -> PyNdArray(intArrayOf(value.values.size), value.values.map { interp.asDouble(it, "array") }.toDoubleArray())
            is PyList, is PyTuple -> {
                val outer = interp.toIterable(value)
                if (outer.isEmpty()) return PyNdArray(intArrayOf(0), DoubleArray(0))
                val first = outer[0]
                if (first is PyList || first is PyTuple || first is PyNdArray) {
                    val nested = if (first is PyNdArray) first.ndim > 1 else
                        interp.toIterable(first).firstOrNull().let { it is PyList || it is PyTuple || it is PyNdArray }
                    if (nested) {
                        val blocks = outer.map { toNdArray(interp, it) }
                        val block = blocks.first()
                        if (blocks.any { !it.shape.contentEquals(block.shape) })
                            throw PyRuntimeError("ValueError", "inhomogeneous array shape")
                        checkAllocation(block.size.toLong() * blocks.size, 8)
                        val flat = DoubleArray(block.size * blocks.size)
                        blocks.forEachIndexed { i, item -> item.data.copyInto(flat, i * block.size) }
                        return PyNdArray(intArrayOf(blocks.size, *block.shape), flat, blocks.all { it.isBoolMask })
                    }
                    var booleanRows = true
                    val rowLists = outer.map { row ->
                        when (row) {
                            is PyNdArray -> {
                                if (!row.isBoolMask) booleanRows = false
                                row.data.toList()
                            }
                            else -> interp.toIterable(row).map {
                                if (it !is PyBool) booleanRows = false
                                interp.asDouble(it, "array")
                            }
                        }
                    }
                    val cols = rowLists.firstOrNull()?.size ?: 0
                    if (rowLists.any { it.size != cols }) {
                        throw PyRuntimeError("ValueError", "inhomogeneous array shape")
                    }
                    val flat = DoubleArray(rowLists.size * cols)
                    var idx = 0
                    for (r in rowLists) for (v in r) flat[idx++] = v
                    PyNdArray(intArrayOf(rowLists.size, cols), flat, booleanRows && cols > 0)
                } else {
                    val isBools = outer.all { it is PyBool }
                    val flat = DoubleArray(outer.size) { i ->
                        val el = outer[i]
                        if (el is PyBool) if (el.value) 1.0 else 0.0 else interp.asDouble(el, "array")
                    }
                    PyNdArray(intArrayOf(outer.size), flat, isBoolMask = isBools)
                }
            }
            is PyRange -> {
                if (value.count.bitLength() > 31) throw PyRuntimeError("MemoryError", "array too large")
                val n = value.count.toInt()
                checkAllocation(n.toLong(), 8)
                PyNdArray(intArrayOf(n), DoubleArray(n) { value.at(it.toBigInteger()).toDouble() })
            }
            is PyInt, is PyFloat, is PyBool -> PyNdArray(intArrayOf(1), doubleArrayOf(interp.asDouble(value, "array")))
            else -> throw PyRuntimeError("TypeError", "cannot convert '${value.typeName}' to ndarray")
        }
    }

    fun applyElementWise(interp: PyInterpreter, l: PyValue, r: PyValue, op: (Double, Double) -> Double): PyNdArray {
        val a = toNdArrayOrScalar(interp, l)
        val b = toNdArrayOrScalar(interp, r)
        return when {
            a != null && b != null -> {
                when {
                    a.size == b.size && a.shape.contentEquals(b.shape) -> {
                        val out = DoubleArray(a.size) { i -> op(a.data[i], b.data[i]) }
                        PyNdArray(a.shape.copyOf(), out)
                    }
                    else -> broadcast(a, b, op)
                }
            }
            a != null -> {
                val scalar = interp.asDouble(r, "ndarray op")
                PyNdArray(a.shape.copyOf(), DoubleArray(a.size) { i -> op(a.data[i], scalar) })
            }
            b != null -> {
                val scalar = interp.asDouble(l, "ndarray op")
                PyNdArray(b.shape.copyOf(), DoubleArray(b.size) { i -> op(scalar, b.data[i]) })
            }
            else -> throw PyRuntimeError("TypeError", "invalid ndarray operation")
        }
    }

    fun compareElementWise(interp: PyInterpreter, l: PyValue, r: PyValue, cmp: (Double, Double) -> Boolean): PyNdArray {
        val res = applyElementWise(interp, l, r) { a, b -> if (cmp(a, b)) 1.0 else 0.0 }
        return PyNdArray(res.shape, res.data, isBoolMask = true)
    }

    private fun toNdArrayOrScalar(interp: PyInterpreter, v: PyValue): PyNdArray? = when (v) {
        is PyNdArray -> v
        is PyList, is PyTuple -> toNdArray(interp, v)
        else -> null
    }

    private suspend fun product(interp: PyInterpreter, x: PyValue, y: PyValue, batched: Boolean): PyValue {
        fun scalar(v: PyValue) = v is PyInt || v is PyFloat || v is PyBool
        if (!batched && (scalar(x) || scalar(y))) {
            val factor = interp.asDouble(if (scalar(x)) x else y, "dot")
            val other = if (scalar(x)) y else x
            if (scalar(other)) return PyFloat(factor * interp.asDouble(other, "dot"))
            val arr = toNdArray(interp, other)
            return PyNdArray(arr.shape.copyOf(), DoubleArray(arr.size) { factor * arr.data[it] })
        }
        return contract(toNdArray(interp, x), toNdArray(interp, y), batched)
    }

    private fun transpose(interp: PyInterpreter, arr: PyNdArray, args: List<PyValue>): PyNdArray {
        if (args.isEmpty() || args.singleOrNull() is PyNone) return arr.transpose()
        val axes = if (args.singleOrNull() is PyTuple || args.singleOrNull() is PyList)
            interp.toIterable(args[0]) else args
        return arr.transpose(axes.map { normalizeAxis(interp.boundedInt(it, "transpose"), arr.ndim) }.toIntArray())
    }

    private fun clip(interp: PyInterpreter, arr: PyNdArray, args: List<PyValue>, kw: Map<String, PyValue>): PyNdArray {
        fun bound(value: PyValue?, default: Double) = value?.takeUnless { it is PyNone }?.let {
            toNdArray(interp, it)
        } ?: PyNdArray(intArrayOf(), doubleArrayOf(default))
        val low = bound(args.firstOrNull() ?: kw["a_min"] ?: kw["min"], Double.NEGATIVE_INFINITY)
        val high = bound(args.getOrNull(1) ?: kw["a_max"] ?: kw["max"], Double.POSITIVE_INFINITY)
        val plan = BroadcastPlan(arr.shape, low.shape, high.shape)
        return PyNdArray(plan.shape, DoubleArray(plan.size) { i ->
            val value = arr.data[plan.offset(arr.shape, i)]
            min(high.data[plan.offset(high.shape, i)], max(low.data[plan.offset(low.shape, i)], value))
        })
    }

    fun getArrayAttr(interp: PyInterpreter, arr: PyNdArray, attr: String, line: Int): PyValue = when (attr) {
        "shape" -> PyTuple(arr.shape.map { PyInt(it.toLong()) })
        "ndim" -> PyInt(arr.ndim.toLong())
        "size" -> PyInt(arr.size.toLong())
        "dtype" -> PyStr(arr.dtype)
        "T" -> arr.transpose()
        "transpose" -> PyBuiltinFunction(attr) { a, kw, _ ->
            transpose(interp, arr, if (a.isEmpty()) listOfNotNull(kw["axes"]) else a)
        }
        "tolist" -> PyBuiltinFunction("tolist") { _, _, _ -> arr.toPyList() }
        "copy" -> PyBuiltinFunction("copy") { _, _, _ -> PyNdArray(arr.shape.copyOf(), arr.data.copyOf(), arr.isBoolMask, arr.dtype) }
        "flatten", "ravel" -> PyBuiltinFunction(attr) { _, _, _ -> PyNdArray(intArrayOf(arr.size), arr.data.copyOf(), arr.isBoolMask, arr.dtype) }
        "reshape" -> PyBuiltinFunction("reshape") { a, _, _ ->
            val dims = if (a.size == 1 && (a[0] is PyTuple || a[0] is PyList)) {
                interp.toIterable(a[0]).map { interp.boundedInt(it, "reshape") }.toIntArray()
            } else {
                a.map { interp.boundedInt(it, "reshape") }.toIntArray()
            }
            arr.reshape(dims)
        }
        "sum", "mean", "min", "max", "std", "var", "argmin", "argmax", "any", "all" ->
            PyBuiltinFunction(attr) { a, kw, _ ->
                if (a.isNotEmpty() && "axis" in kw) throw PyRuntimeError("TypeError", "multiple values for axis")
                reduce(interp, arr, a.firstOrNull() ?: kw["axis"], attr)
            }
        "dot" -> PyBuiltinFunction("dot") { a, _, _ ->
            product(interp, arr, a.singleOrNull() ?: throw PyRuntimeError("TypeError", "expected one operand"), false)
        }
        "clip" -> PyBuiltinFunction(attr) { a, kw, _ -> clip(interp, arr, a, kw) }
        "round" -> PyBuiltinFunction("round") { a, kw, _ ->
            val decimals = (a.firstOrNull() ?: kw["decimals"])?.let { interp.boundedInt(it, "round") } ?: 0
            val factor = 10.0.pow(decimals)
            PyNdArray(arr.shape.copyOf(), DoubleArray(arr.size) { i ->
                val value = arr.data[i]
                when {
                    !value.isFinite() || !factor.isFinite() || !(value * factor).isFinite() -> value
                    factor == 0.0 -> Math.copySign(0.0, value)
                    else -> round(value * factor) / factor
                }
            })
        }
        "astype" -> PyBuiltinFunction("astype") { a, kw, _ ->
            arr.castTo(dtypeName(a.firstOrNull() ?: kw["dtype"]) ?: "float64")
        }
        else -> throw PyRuntimeError("AttributeError", "'numpy.ndarray' object has no attribute '$attr'", line)
    }

    private fun reduce(interp: PyInterpreter, arr: PyNdArray, axisVal: PyValue?, op: String): PyValue {
        val axis = axisVal?.takeUnless { it is PyNone }?.let { normalizeAxis(interp.boundedInt(it, op), arr.ndim) }
        val width = axis?.let { arr.shape[it] } ?: arr.size
        val shape = if (axis == null) intArrayOf() else arr.shape.filterIndexed { i, _ -> i != axis }.toIntArray()
        val stride = if (axis == null) 1 else arr.shape.drop(axis + 1).fold(1, Int::times)
        val logical = op == "any" || op == "all"
        val indices = op == "argmin" || op == "argmax"
        if (width == 0 && (indices || op == "min" || op == "max"))
            throw PyRuntimeError("ValueError", "zero-size array to reduction operation $op")
        val result = DoubleArray(shape.elementCount()) { index ->
            val start = index / stride * stride * width + index % stride
            fun value(i: Int) = arr.data[start + i * stride]
            when (op) {
                "any" -> if ((0 until width).any { value(it) != 0.0 }) 1.0 else 0.0
                "all" -> if ((0 until width).all { value(it) != 0.0 }) 1.0 else 0.0
                "argmin", "argmax" -> {
                    var best = 0
                    for (i in 1 until width) {
                        if (value(best).isNaN()) break
                        if (value(i).isNaN() || (if (op == "argmin") value(i) < value(best) else value(i) > value(best))) best = i
                    }
                    best.toDouble()
                }
                "min" -> (0 until width).minOf { value(it) }
                "max" -> (0 until width).maxOf { value(it) }
                "median" -> {
                    val sorted = DoubleArray(width) { value(it) }.apply { sort() }
                    when {
                        width == 0 || sorted.last().isNaN() -> Double.NaN
                        width % 2 == 1 -> sorted[width / 2]
                        else -> (sorted[width / 2 - 1] + sorted[width / 2]) / 2
                    }
                }
                else -> {
                    val sum = (0 until width).sumOf { value(it) }
                    val mean = sum / width
                    when (op) {
                        "sum" -> sum
                        "mean" -> mean
                        else -> {
                            val variance = (0 until width).sumOf { val d = value(it) - mean; d * d } / width
                            if (op == "std") sqrt(variance) else variance
                        }
                    }
                }
            }
        }
        val out = PyNdArray(shape, result, logical, if (logical) "bool" else if (indices) "int64" else "float64")
        return if (shape.isEmpty()) out.toPyElement(result[0]) else out
    }

    private fun sortedAlong(interp: PyInterpreter, arr: PyNdArray, axisVal: PyValue, indices: Boolean): PyNdArray {
        val shape = if (axisVal is PyNone) intArrayOf(arr.size) else arr.shape.copyOf()
        val axis = if (axisVal is PyNone) 0 else normalizeAxis(interp.boundedInt(axisVal, "sort"), arr.ndim)
        val width = shape[axis]
        val stride = shape.drop(axis + 1).fold(1, Int::times)
        val out = DoubleArray(arr.size)
        if (arr.size > 0) for (index in 0 until arr.size / width) {
            val start = index / stride * stride * width + index % stride
            val order = (0 until width).sortedBy { arr.data[start + it * stride] }
            for (i in order.indices) out[start + i * stride] =
                if (indices) order[i].toDouble() else arr.data[start + order[i] * stride]
        }
        return PyNdArray(shape, out, !indices && arr.isBoolMask, if (indices) "int64" else arr.dtype)
    }

    private fun normalizeAxis(raw: Int, rank: Int): Int {
        if (raw !in -rank until rank) throw PyRuntimeError("ValueError", "axis $raw out of bounds for rank $rank")
        return if (raw < 0) raw + rank else raw
    }

    private fun concatenate(arrays: List<PyNdArray>, rawAxis: Int): PyNdArray {
        val first = arrays.firstOrNull() ?: throw PyRuntimeError("ValueError", "need at least one array")
        val shape = first.shape.copyOf()
        val axis = normalizeAxis(rawAxis, shape.size)
        for (arr in arrays) {
            if (arr.ndim != shape.size || shape.indices.any { it != axis && arr.shape[it] != shape[it] })
                throw PyRuntimeError("ValueError", "incompatible array dimensions")
        }
        val total = arrays.sumOf { it.size.toLong() }
        checkAllocation(total, 8)
        shape[axis] = arrays.sumOf { it.shape[axis] }
        val output = DoubleArray(total.toInt())
        val groups = shape.take(axis).fold(1, Int::times)
        var dest = 0
        repeat(groups) { group ->
            for (arr in arrays) {
                val width = arr.size / groups
                arr.data.copyInto(output, dest, group * width, (group + 1) * width)
                dest += width
            }
        }
        return PyNdArray(shape, output, arrays.all { it.isBoolMask })
    }

    fun createNumpyModule(interp: PyInterpreter): Pair<PyModule, PyModule> {
        val randomMod = createRandomSubmodule(interp)
        val mod = PyModule("numpy")
        mod.attrs["random"] = randomMod
        mod.attrs["linalg"] = linearAlgebra(interp)
        mod.attrs["fft"] = fourierModule(interp)
        addPolynomials(mod, interp)
        mod.attrs["pi"] = PyFloat(PI)
        mod.attrs["e"] = PyFloat(E)
        mod.attrs["inf"] = PyFloat(Double.POSITIVE_INFINITY)
        mod.attrs["nan"] = PyFloat(Double.NaN)
        mod.attrs["__version__"] = PyStr("1.26.0-pypocket")

        addArrayTypes(mod, interp)
        mod.attrs["meshgrid"] = PyBuiltinFunction("meshgrid") { a, kw, _ ->
            val vectors = a.map { toNdArray(interp, it) }
            val indexing = kw["indexing"]?.toPyString() ?: "xy"
            if (vectors.any { it.ndim != 1 } || indexing !in setOf("xy", "ij") || kw.keys.any { it !in setOf("indexing", "sparse") })
                throw PyRuntimeError("ValueError", "Expected vectors with xy or ij indexing")
            fun axis(i: Int) = if (indexing == "xy" && vectors.size > 1 && i < 2) 1 - i else i
            val shape = IntArray(vectors.size) { vectors[axis(it)].size }
            val sparse = kw["sparse"]?.isTruthy() == true
            if (!sparse && vectors.isNotEmpty()) checkAllocation(shape.elementCount().toLong(), 8 * vectors.size)
            PyTuple(vectors.mapIndexed { i, v ->
                val dims = IntArray(shape.size) { if (sparse && it != axis(i)) 1 else shape[it] }
                val stride = dims.drop(axis(i) + 1).fold(1, Int::times)
                PyNdArray(dims, DoubleArray(dims.elementCount()) { v.data[it / stride % v.size] }, v.isBoolMask, v.dtype)
            })
        }
        mod.attrs["array"] = PyBuiltinFunction("array") { a, kw, _ ->
            val input = a.firstOrNull() ?: kw["object"] ?: throw PyRuntimeError("TypeError", "missing array input")
            val raw = if (input is PyGenerator) PyList(interp.collectItems(input).toMutableList()) else input
            val type = dtypeName(kw["dtype"] ?: a.getOrNull(1))
            val complex = raw is Spectrum || ((raw is PyList || raw is PyTuple) && interp.toIterable(raw).any { it is ComplexElement })
            if (complex) {
                if (type != null && type != "complex128") throw PyRuntimeError("TypeError", "select .real or .imag before casting")
                interp.complexVector(raw)
            } else toNdArray(interp, raw).castTo(type)
        }
        mod.attrs["asarray"] = mod.attrs.getValue("array")
        for (name in listOf("zeros","ones","full","empty")) {
            mod.attrs[name] = PyBuiltinFunction(name) { a, kw, _ ->
                val shape = a.firstOrNull() ?: kw["shape"] ?: throw PyRuntimeError("TypeError", "missing shape")
                val fill = when (name) {
                    "ones" -> 1.0
                    "full" -> interp.asDouble(a.getOrNull(1) ?: kw["fill_value"] ?: throw PyRuntimeError("TypeError","missing fill value"), name)
                    else -> 0.0
                }
                makeFilled(interp, shape, fill).castTo(dtypeName(kw["dtype"] ?: a.getOrNull(if (name == "full") 2 else 1)))
            }
        }
        mod.attrs["eye"] = PyBuiltinFunction("eye") { a, _, _ ->
            val nLong = interp.asLong(a[0], "eye")
            val mLong = a.getOrNull(1)?.let { interp.asLong(it, "eye") } ?: nLong
            if (nLong < 0 || mLong < 0) throw PyRuntimeError("ValueError", "negative dimensions are not allowed")
            val total = if (nLong == 0L || mLong == 0L) 0L else {
                try { Math.multiplyExact(nLong, mLong) } catch (_: ArithmeticException) {
                    throw PyRuntimeError("MemoryError", "result too large for available memory")
                }
            }
            checkAllocation(total, 8)
            val n = nLong.toInt()
            val m = mLong.toInt()
            val data = DoubleArray(total.toInt())
            for (i in 0 until min(n, m)) data[i * m + i] = 1.0
            PyNdArray(intArrayOf(n, m), data)
        }
        mod.attrs["identity"] = PyBuiltinFunction("identity") { a, _, _ ->
            val nLong = interp.asLong(a[0], "identity")
            if (nLong < 0) throw PyRuntimeError("ValueError", "negative dimensions are not allowed")
            val total = if (nLong == 0L) 0L else {
                try { Math.multiplyExact(nLong, nLong) } catch (_: ArithmeticException) {
                    throw PyRuntimeError("MemoryError", "result too large for available memory")
                }
            }
            checkAllocation(total, 8)
            val n = nLong.toInt()
            val data = DoubleArray(total.toInt())
            for (i in 0 until n) data[i * n + i] = 1.0
            PyNdArray(intArrayOf(n, n), data)
        }
        mod.attrs["diag"] = PyBuiltinFunction("diag") { a, _, _ ->
            val arr = toNdArray(interp, a[0])
            if (arr.ndim == 1) {
                val nLong = arr.size.toLong()
                val total = if (nLong == 0L) 0L else {
                    try { Math.multiplyExact(nLong, nLong) } catch (_: ArithmeticException) {
                        throw PyRuntimeError("MemoryError", "result too large for available memory")
                    }
                }
                checkAllocation(total, 8)
                val n = arr.size
                val out = DoubleArray(total.toInt())
                for (i in 0 until n) out[i * n + i] = arr.data[i]
                PyNdArray(intArrayOf(n, n), out)
            } else {
                val n = min(arr.shape[0], arr.shape[1])
                PyNdArray(intArrayOf(n), DoubleArray(n) { i -> arr.data[i * arr.shape[1] + i] })
            }
        }
        mod.attrs["arange"] = PyBuiltinFunction("arange") { a, kw, _ ->
            val names = listOf("start", "stop", "step")
            if (a.size > names.size || kw.keys.any { it !in names && it != "dtype" })
                throw PyRuntimeError("TypeError", "expected arange([start,] stop[, step])")
            val params = kw.toMutableMap()
            val positional = if (a.size == 1 && "stop" !in kw) listOf("stop") else names
            a.forEachIndexed { index, value ->
                val key = positional[index]
                if (params.put(key, value) != null) throw PyRuntimeError("TypeError", "multiple values for $key")
            }
            fun number(key: String) = params[key]?.let { interp.asDouble(it, "arange") }
            val start = number("start") ?: 0.0
            val stop = number("stop") ?: throw PyRuntimeError("TypeError", "arange requires stop")
            val step = number("step") ?: 1.0
            if (step == 0.0) throw PyRuntimeError("ZeroDivisionError", "step must not be zero")
            val length = ceil((stop - start) / step).coerceAtLeast(0.0)
            if (!length.isFinite()) throw PyRuntimeError("ValueError", "invalid arange bounds")
            checkAllocation(length.toLong(), 8)
            var size = length.toInt()
            // Rounding the quotient can add a sample exactly at the excluded endpoint.
            if (size > 0 && start + (size - 1) * step == stop) size--
            PyNdArray(intArrayOf(size), DoubleArray(size) { start + it * step }).castTo(dtypeName(kw["dtype"]))
        }
        mod.attrs["linspace"] = PyBuiltinFunction("linspace") { a, kw, _ ->
            val start = interp.asDouble(a[0], "linspace")
            val stop = interp.asDouble(a[1], "linspace")
            val numLong = (a.getOrNull(2) ?: kw["num"])?.let { interp.asLong(it, "linspace") } ?: 50L
            if (numLong < 0) throw PyRuntimeError("ValueError", "Number of samples, $numLong, must be non-negative.")
            checkAllocation(numLong, 8)
            val num = numLong.toInt()
            val endpoint = (kw["endpoint"]?.isTruthy()) ?: true
            val out = when {
                num <= 0 -> DoubleArray(0)
                num == 1 -> doubleArrayOf(start)
                else -> {
                    val div = if (endpoint) (num - 1).toDouble() else num.toDouble()
                    DoubleArray(num) { i -> start + (stop - start) * (i / div) }
                }
            }
            val target = dtypeName(kw["dtype"])
            if (target != null && "int" in target) for (i in out.indices) out[i] = floor(out[i])
            PyNdArray(intArrayOf(out.size), out).castTo(target)
        }

        fun unaryUfunc(name: String, fn: (Double) -> Double) = PyBuiltinFunction(name) { a, _, _ ->
            val v = a[0]
            if (v is PyInt || v is PyFloat || v is PyBool) PyFloat(fn(interp.asDouble(v, name)))
            else {
                val arr = toNdArray(interp, v)
                PyNdArray(arr.shape.copyOf(), DoubleArray(arr.size) { i -> fn(arr.data[i]) })
            }
        }
        val absolute = unaryUfunc("abs", ::abs)
        mod.attrs["abs"] = PyBuiltinFunction("abs") { args, kw, line ->
            when (val x = args.firstOrNull()) {
                is Spectrum -> x.magnitude()
                is ComplexElement -> PyFloat(hypot(x.real, x.imag))
                else -> absolute.fn(args, kw, line)
            }
        }
        mod.attrs["absolute"] = mod.attrs.getValue("abs")
        mod.attrs["fabs"] = unaryUfunc("fabs", ::abs)
        mod.attrs["sqrt"] = unaryUfunc("sqrt", ::sqrt)
        mod.attrs["exp"] = unaryUfunc("exp", ::exp)
        mod.attrs["log"] = unaryUfunc("log", ::ln)
        mod.attrs["log10"] = unaryUfunc("log10", ::log10)
        mod.attrs["log2"] = unaryUfunc("log2", ::log2)
        mod.attrs["sin"] = unaryUfunc("sin", ::sin)
        mod.attrs["cos"] = unaryUfunc("cos", ::cos)
        mod.attrs["tan"] = unaryUfunc("tan", ::tan)
        mod.attrs["arcsin"] = unaryUfunc("arcsin", ::asin)
        mod.attrs["arccos"] = unaryUfunc("arccos", ::acos)
        mod.attrs["arctan"] = unaryUfunc("arctan", ::atan)
        mod.attrs["floor"] = unaryUfunc("floor", ::floor)
        mod.attrs["ceil"] = unaryUfunc("ceil", ::ceil)
        mod.attrs["degrees"] = unaryUfunc("degrees") { Math.toDegrees(it) }
        mod.attrs["radians"] = unaryUfunc("radians") { Math.toRadians(it) }
        mod.attrs["isnan"] = PyBuiltinFunction("isnan") { a, _, _ ->
            val v = a[0]
            if (v is PyInt || v is PyFloat) PyBool.of(interp.asDouble(v, "isnan").isNaN())
            else {
                val arr = toNdArray(interp, v)
                PyNdArray(arr.shape.copyOf(), DoubleArray(arr.size) { i -> if (arr.data[i].isNaN()) 1.0 else 0.0 }, isBoolMask = true)
            }
        }

        mod.attrs["power"] = PyBuiltinFunction("power") { a, _, _ -> applyElementWise(interp, a[0], a[1]) { x, y -> x.pow(y) } }
        for (name in listOf("clip", "transpose", "round")) {
            mod.attrs[name] = PyBuiltinFunction(name) { a, kw, line ->
                val input = a.firstOrNull() ?: kw["a"] ?: throw PyRuntimeError("TypeError", "missing array")
                val arr = toNdArray(interp, input)
                val method = getArrayAttr(interp, arr, name, line)
                val result = interp.callValue(method, a.drop(1), kw, line)
                if (name == "round" && result is PyNdArray && (input is PyInt || input is PyFloat))
                    result.toPyElement(result.data[0]) else result
            }
        }
        for (name in listOf("dot", "matmul")) {
            mod.attrs[name] = PyBuiltinFunction(name) { a, _, _ ->
                if (a.size != 2) throw PyRuntimeError("TypeError", "$name expects two operands")
                product(interp, a[0], a[1], name == "matmul")
            }
        }

        mod.attrs["reshape"] = PyBuiltinFunction("reshape") { a, _, _ ->
            val arr = toNdArray(interp, a[0])
            val dims = interp.toIterable(a[1]).map { interp.boundedInt(it, "reshape") }.toIntArray()
            arr.reshape(dims)
        }
        for (name in listOf("concatenate", "hstack", "vstack")) {
            mod.attrs[name] = PyBuiltinFunction(name) { a, kw, _ ->
                val arrays = interp.collectItems(a.first()).map {
                    val arr = toNdArray(interp, it)
                    if (name == "vstack" && arr.ndim == 1) arr.reshape(intArrayOf(1, arr.size)) else arr
                }
                val axis = when (name) {
                    "hstack" -> if (arrays.firstOrNull()?.ndim == 1) 0 else 1
                    "vstack" -> 0
                    else -> (a.getOrNull(1) ?: kw["axis"])?.let { interp.boundedInt(it, name) } ?: 0
                }
                concatenate(arrays, axis)
            }
        }

        for (name in listOf("sum", "mean", "std", "var", "min", "max", "argmin", "argmax", "any", "all", "median", "sort", "argsort")) {
            mod.attrs[name] = PyBuiltinFunction(name) { a, kw, _ ->
                if (a.size > 1 && "axis" in kw) throw PyRuntimeError("TypeError", "multiple values for axis")
                val arr = toNdArray(interp, a.firstOrNull() ?: kw["a"] ?: throw PyRuntimeError("TypeError", "missing array"))
                val axis = a.getOrNull(1) ?: kw["axis"]
                if (name == "sort" || name == "argsort") sortedAlong(interp, arr, axis ?: PyInt(-1), name == "argsort")
                else reduce(interp, arr, axis, name)
            }
        }
        mod.attrs["amin"] = mod.attrs["min"]!!
        mod.attrs["amax"] = mod.attrs["max"]!!
        mod.attrs["unique"] = PyBuiltinFunction("unique") { a, _, _ ->
            val arr = toNdArray(interp, a[0])
            val uniq = arr.data.distinct().sorted().toDoubleArray()
            PyNdArray(intArrayOf(uniq.size), uniq)
        }
        mod.attrs["where"] = PyBuiltinFunction("where") { a, _, _ ->
            if (a.size != 1 && a.size != 3) throw PyRuntimeError("TypeError", "where expects one or three arguments")
            val cond = toNdArray(interp, a[0])
            if (a.size == 1) {
                val count = cond.data.count { it != 0.0 }
                checkAllocation(count.toLong(), 8 * max(1, cond.ndim))
                val coords = cond.shape.map { PyNdArray(intArrayOf(count), DoubleArray(count), dtype = "int64") }
                var pos = 0
                for (i in cond.data.indices) if (cond.data[i] != 0.0) {
                    var index = i
                    for (j in cond.shape.indices.reversed()) {
                        coords[j].data[pos] = (index % cond.shape[j]).toDouble()
                        index /= cond.shape[j]
                    }
                    pos++
                }
                PyTuple(coords)
            } else {
                val x = toNdArray(interp, a[1])
                val y = toNdArray(interp, a[2])
                val plan = BroadcastPlan(cond.shape, x.shape, y.shape)
                PyNdArray(plan.shape, DoubleArray(plan.size) { i ->
                    val source = if (cond.data[plan.offset(cond.shape, i)] != 0.0) x else y
                    source.data[plan.offset(source.shape, i)]
                })
            }
        }
        mod.attrs["corrcoef"] = PyBuiltinFunction("corrcoef") { a, kw, _ ->
            val x = a.firstOrNull() ?: kw["x"] ?: throw PyRuntimeError("TypeError", "missing x")
            val y = a.getOrNull(1) ?: kw["y"]
            val rowVar = (a.getOrNull(2) ?: kw["rowvar"])?.isTruthy() ?: true
            val arrays = listOfNotNull(x, y?.takeUnless { it is PyNone }).map { toNdArray(interp, it) }
            correlation(arrays, rowVar)
        }
        return mod to randomMod
    }

    private fun makeFilled(interp: PyInterpreter, shapeVal: PyValue, fill: Double): PyNdArray {
        val dimsLong = if (shapeVal is PyInt || shapeVal is PyBool) {
            listOf(interp.asLong(shapeVal, "shape"))
        } else {
            interp.toIterable(shapeVal).map { interp.asLong(it, "shape") }
        }
        var total = 1L
        for (d in dimsLong) {
            if (d < 0) throw PyRuntimeError("ValueError", "negative dimensions are not allowed")
            if (d > Int.MAX_VALUE) throw PyRuntimeError("MemoryError", "result too large for available memory")
            total = if (total == 0L || d == 0L) 0L else {
                try { Math.multiplyExact(total, d) } catch (_: ArithmeticException) {
                    throw PyRuntimeError("MemoryError", "result too large for available memory")
                }
            }
        }
        checkAllocation(total, 8)
        return PyNdArray(dimsLong.map { it.toInt() }.toIntArray(), DoubleArray(total.toInt()) { fill })
    }

    private fun createRandomSubmodule(interp: PyInterpreter): PyModule {
        val mod = PyModule("numpy.random")
        var rng: Random = Random.Default

        fun sampleCount(value: PyValue): Int {
            val n = interp.asBigInt(value, "size")
            if (n.signum() < 0) throw PyRuntimeError("ValueError", "negative dimensions are not allowed")
            if (n.bitLength() > 31) throw PyRuntimeError("MemoryError", "sample dimension too large")
            return n.toInt()
        }

        fun dimensions(size: PyValue): IntArray {
            val values = if (size is PyInt) listOf(size) else interp.toIterable(size)
            return values.map(::sampleCount).toIntArray()
        }

        fun sample(size: PyValue?, draw: () -> Double): PyValue {
            if (size == null || size is PyNone) return PyFloat(draw())
            val dims = dimensions(size)
            return PyNdArray(dims, DoubleArray(dims.elementCount()) { draw() })
        }

        fun gaussian(): Double {
            var u1 = rng.nextDouble()
            while (u1 == 0.0) u1 = rng.nextDouble()
            val u2 = rng.nextDouble()
            return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
        }

        mod.attrs["seed"] = PyBuiltinFunction("seed") { a, _, _ ->
            rng = if (a.isEmpty() || a[0] is PyNone) Random.Default else Random(interp.asLong(a[0], "seed"))
            PyNone
        }
        mod.attrs["rand"] = PyBuiltinFunction("rand") { a, _, _ ->
            sample(if (a.isEmpty()) null else PyTuple(a)) { rng.nextDouble() }
        }
        mod.attrs["randn"] = PyBuiltinFunction("randn") { a, _, _ ->
            sample(if (a.isEmpty()) null else PyTuple(a)) { gaussian() }
        }
        mod.attrs["normal"] = PyBuiltinFunction("normal") { a, kw, _ ->
            val loc = (kw["loc"] ?: a.getOrNull(0))?.let { interp.asDouble(it, "normal") } ?: 0.0
            val scale = (kw["scale"] ?: a.getOrNull(1))?.let { interp.asDouble(it, "normal") } ?: 1.0
            if (scale < 0) throw PyRuntimeError("ValueError", "scale must be nonnegative")
            sample(kw["size"] ?: a.getOrNull(2)) { loc + scale * gaussian() }
        }
        mod.attrs["uniform"] = PyBuiltinFunction("uniform") { a, kw, _ ->
            val lo = (kw["low"] ?: a.getOrNull(0))?.let { interp.asDouble(it, "uniform") } ?: 0.0
            val hi = (kw["high"] ?: a.getOrNull(1))?.let { interp.asDouble(it, "uniform") } ?: 1.0
            sample(kw["size"] ?: a.getOrNull(2)) { lo + (hi - lo) * rng.nextDouble() }
        }
        mod.attrs["randint"] = PyBuiltinFunction("randint") { a, kw, _ ->
            val first = a.firstOrNull() ?: kw["low"] ?: throw PyRuntimeError("TypeError", "missing low")
            val second = (a.getOrNull(1) ?: kw["high"])?.takeUnless { it is PyNone }
            val lo = if (second == null) 0L else interp.asLong(first, "randint")
            val hi = interp.asLong(second ?: first, "randint")
            if (lo >= hi) throw PyRuntimeError("ValueError", "low must be less than high")
            val size = kw["size"] ?: a.getOrNull(2)
            if (size == null || size is PyNone) PyInt(rng.nextLong(lo, hi))
            else sample(size) { rng.nextLong(lo, hi).toDouble() }
        }
        mod.attrs["choice"] = PyBuiltinFunction("choice") { a, kw, _ ->
            val input = a.firstOrNull() ?: kw["a"] ?: throw PyRuntimeError("TypeError", "missing population")
            val src = if (input is PyInt) null else interp.toIterable(input)
            val population = src?.size ?: sampleCount(input)
            val size = (kw["size"] ?: a.getOrNull(1))?.takeUnless { it is PyNone }
            val count = size?.let(::sampleCount) ?: 1
            val replace = (kw["replace"] ?: a.getOrNull(2))?.isTruthy() ?: true
            if ((population == 0 && count > 0) || (!replace && count > population))
                throw PyRuntimeError("ValueError", "invalid sample or population size")
            checkAllocation(count.toLong(), if (replace) 80 else 192)
            // Sparse Fisher-Yates keeps memory proportional to the number of draws.
            val swaps = mutableMapOf<Int, Int>()
            fun draw(i: Int): PyValue {
                val remaining = if (replace) population else population - i
                val j = rng.nextInt(remaining)
                val index = swaps[j] ?: j
                if (!replace) swaps[j] = swaps[remaining - 1] ?: (remaining - 1)
                return src?.get(index) ?: PyInt(index.toLong())
            }
            if (size == null) draw(0) else PyList(MutableList(count) { draw(it) })
        }
        return mod
    }
}
