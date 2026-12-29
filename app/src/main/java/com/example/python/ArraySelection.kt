package com.example.python

internal class ArraySelection(val shape: IntArray, val offsets: IntArray) {
    fun read(array: PyNdArray): PyValue {
        if (shape.isEmpty()) return array.toPyElement(array.data[offsets.single()])
        return PyNdArray(shape, DoubleArray(offsets.size) { array.data[offsets[it]] }, array.isBoolMask, array.dtype)
    }

    fun write(interp: PyInterpreter, array: PyNdArray, value: PyValue) {
        val raw = PyNumpyModule.toNdArray(interp, value)
        val values = if (raw.size == 1 || raw.shape.contentEquals(shape)) raw
            else broadcast(PyNdArray(shape, DoubleArray(offsets.size)), raw) { _, b -> b }
        if (values.size != 1 && !values.shape.contentEquals(shape))
            throw PyRuntimeError("ValueError", "Incompatible assignment shape")
        // Convert before mutation so failed casts and overlapping writes are safe.
        val staged = DoubleArray(values.size) { converted(values.data[it], array.dtype) }
        for (i in offsets.indices) array.data[offsets[i]] = staged[if (staged.size == 1) 0 else i]
    }
}

internal fun PyInterpreter.selection(array: PyNdArray, key: PyValue, line: Int): ArraySelection {
    fun fail(message: String): Nothing = throw PyRuntimeError("IndexError", message, line)
    val shape = array.shape
    if (key is PyNdArray && key.isBoolMask) {
        if (key.ndim > array.ndim || key.shape.indices.any { key.shape[it] != shape[it] })
            fail("boolean index does not match array shape")
        val width = if (key.size == 0) 0 else array.size / key.size
        val count = key.data.count { it != 0.0 }
        val offsets = IntArray(count * width)
        var cursor = 0
        for (i in key.data.indices) if (key.data[i] != 0.0)
            for (j in 0 until width) offsets[cursor++] = i*width+j
        return ArraySelection(intArrayOf(count, *shape.copyOfRange(key.ndim, shape.size)), offsets)
    }
    val keys = if (key is PyTuple) key.items else listOf(key)
    if (keys.size > shape.size) fail("Too many indices")
    val indices = arrayOfNulls<IntArray>(shape.size)
    val advanced = mutableListOf<Int>()
    val output = mutableListOf<Int>()
    val axis = IntArray(shape.size) { -1 }
    for (d in shape.indices) {
        val size = shape[d]
        when (val v = keys.getOrNull(d)) {
            null -> { axis[d] = output.size; output.add(size) }
            is PySlice -> {
                indices[d] = sliceIndicesForLength(v, size, line).toIntArray()
                axis[d] = output.size
                output.add(indices[d]!!.size)
            }
            is PyList, is PyNdArray -> {
                if (v is PyNdArray && v.ndim != 1) fail("Expected a one-dimensional index")
                val items = toIterable(v)
                val positions = if (items.isNotEmpty() && items.all { it is PyBool }) {
                    if (items.size != size) fail("Boolean mask length mismatch")
                    items.indices.filter { items[it].isTruthy() }.toIntArray()
                } else IntArray(items.size) { i ->
                    val item = items[i]
                    val index = if (v is PyNdArray && item is PyFloat && item.value % 1.0 == 0.0)
                        PyInt(item.value.toLong()) else item
                    normalizeIndex(index, size, line)
                }
                indices[d] = positions
                if (advanced.isEmpty()) {
                    axis[d] = output.size
                    output.add(positions.size)
                } else {
                    axis[d] = axis[advanced.first()]
                    val old = output[axis[d]]
                    if (old == 1) output[axis[d]] = positions.size
                    else if (positions.size != old && positions.size != 1) fail("Index arrays cannot be broadcast")
                }
                advanced.add(d)
            }
            else -> indices[d] = intArrayOf(normalizeIndex(v, size, line))
        }
    }
    if (advanced.size > 1 && (advanced.first()..advanced.last()).any { keys[it] is PySlice }) {
        val move = axis[advanced.first()]
        output.add(0, output.removeAt(move))
        for (d in axis.indices) axis[d] = when (axis[d]) {
            move -> 0
            in 0 until move -> axis[d]+1
            else -> axis[d]
        }
    }
    val count = output.fold(1L) { n, size -> (n*size).also { checkAllocation(it, 16) } }
    val coord = IntArray(output.size)
    val offsets = IntArray(count.toInt()) { flat ->
        var left = flat
        for (i in output.indices.reversed()) {
            coord[i] = left % output[i]
            left /= output[i]
        }
        var index = 0
        for (d in shape.indices) {
            val picks = indices[d]
            val pos = if (axis[d] == -1 || picks?.size == 1) 0 else coord[axis[d]]
            index = index*shape[d] + (picks?.get(pos) ?: pos)
        }
        index
    }
    return ArraySelection(output.toIntArray(), offsets)
}
