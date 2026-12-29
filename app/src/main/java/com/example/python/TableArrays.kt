package com.example.python

/** Preserve non-numeric cells instead of coercing them into the numeric array's DoubleArray. */
internal class TableObjectArray(val items: List<PyValue>, private val shape: IntArray) : PyValue() {
    override val typeName = "ndarray"
    override fun toPyString(): String = items.joinToString(if (shape.size == 1) " " else "\n ", "[", "]") {
        if (it is TableObjectArray) it.toPyString() else it.toPyRepr()
    }
    override fun toPyRepr() = "array(${toPyString()}, dtype=object)"

    private fun asList(): PyList = PyList(items.map {
        if (it is TableObjectArray) it.asList() else it
    }.toMutableList())

    fun slice(indices: List<Int>) = TableObjectArray(indices.map { items[it] }, shape.copyOf().apply { this[0] = indices.size })

    fun attribute(name: String, line: Int): PyValue = when (name) {
        "dtype" -> PyStr("object")
        "shape" -> PyTuple(shape.map { PyInt(it) })
        "ndim" -> PyInt(shape.size)
        "size" -> PyInt(shape.reduce(Int::times))
        "tolist" -> PyBuiltinFunction(name) { _, _, _ -> asList() }
        else -> throw PyRuntimeError("AttributeError", "'ndarray' object has no attribute '$name'", line)
    }
}

internal fun tableArray(shape: IntArray, values: List<PyValue>): PyValue {
    val bools = values.isNotEmpty() && values.all { it is PyBool }
    val numeric = values.all { it is PyFloat || (it is PyInt && it.value.bitLength() <= 53) }
    if (!numeric && !bools) {
        if (shape.size == 1) return TableObjectArray(values.toList(), shape)
        val rows = List(shape[0]) { row ->
            TableObjectArray(values.subList(row * shape[1], (row + 1) * shape[1]), intArrayOf(shape[1]))
        }
        return TableObjectArray(rows, shape)
    }
    val dtype = when {
        bools -> "bool"
        values.isNotEmpty() && values.all { it is PyInt } -> "int64"
        else -> "float64"
    }
    val numbers = DoubleArray(values.size) { i ->
        when (val v = values[i]) {
            is PyBool -> if (v.value) 1.0 else 0.0
            is PyInt -> v.toDouble()
            is PyFloat -> v.value
            else -> error("Expected numeric value")
        }
    }
    return PyNdArray(shape, numbers, bools, dtype)
}
