package com.example.python

import kotlin.math.*

private fun typeError(message: String): Nothing = throw PyRuntimeError("TypeError", message)

internal fun dtypeName(value: PyValue?): String? {
    val name = when (value) {
        null, PyNone -> return null
        is PyStr -> value.value
        is PyBuiltinFunction -> value.name
        is PyClass -> value.name
        else -> typeError("Expected a numeric dtype")
    }
    return when (name) {
        "float", "double", "float64", "f8" -> "float64"
        "float32", "single", "f4" -> "float32"
        "int", "int64", "i8" -> "int64"
        "int32", "i4" -> "int32"
        "int16", "i2" -> "int16"
        "int8", "i1" -> "int8"
        "uint8", "u1" -> "uint8"
        "uint16", "u2" -> "uint16"
        "uint32", "u4" -> "uint32"
        "bool", "bool_", "?" -> "bool"
        "complex", "complex128", "c16" -> "complex128"
        else -> typeError("Unsupported dtype '$name'")
    }
}

internal fun converted(x: Double, type: String): Double {
    if (type == "bool") return if (x != 0.0) 1.0 else 0.0
    if (type == "float64") return x
    if (type == "float32") return x.toFloat().toDouble()
    if (!x.isFinite() || abs(x) > 9007199254740991.0)
        throw PyRuntimeError("OverflowError", "Integer outside exact numeric storage range")
    val n = x.toLong()
    return when (type) {
        "int8" -> n.toByte().toDouble()
        "int16" -> n.toShort().toDouble()
        "int32" -> n.toInt().toDouble()
        "uint8" -> (n and 255L).toDouble()
        "uint16" -> (n and 65535L).toDouble()
        "uint32" -> (n and 4294967295L).toDouble()
        else -> n.toDouble()
    }
}

internal fun PyNdArray.castTo(type: String?): PyValue {
    if (type == null) return this
    if (type == "complex128") {
        if (ndim != 1) typeError("Only complex vectors are supported")
        return Spectrum(data.copyOf(), DoubleArray(size))
    }
    return PyNdArray(shape.copyOf(), DoubleArray(size) { converted(data[it], type) }, type == "bool", type)
}

private fun PyInterpreter.complexScalar(value: PyValue): ComplexElement =
    value as? ComplexElement ?: ComplexElement(asDouble(value, "complex"), 0.0)

internal fun PyInterpreter.complexVector(value: PyValue): Spectrum {
    if (value is Spectrum) return value
    if (value is PyNdArray && value.ndim != 1) typeError("Expected a vector")
    val values = toIterable(value).map { complexScalar(it) }
    return Spectrum(DoubleArray(values.size) { values[it].real }, DoubleArray(values.size) { values[it].imag })
}

internal fun PyInterpreter.complexOp(op: TokenType, left: PyValue, right: PyValue): PyValue {
    fun parts(v: PyValue) = when (v) {
        is Spectrum, is PyNdArray, is PyList, is PyTuple -> complexVector(v)
        else -> null
    }
    val x = parts(left)
    val y = parts(right)
    val a = x?.real?.size ?: 1
    val b = y?.real?.size ?: 1
    if (a != b && a != 1 && b != 1) throw PyRuntimeError("ValueError", "Incompatible vector lengths")
    val n = if (a == 1) b else a
    val real = DoubleArray(n)
    val imag = DoubleArray(n)
    for (i in 0 until n) {
        val u = x?.scalar(i % a) ?: complexScalar(left)
        val v = y?.scalar(i % b) ?: complexScalar(right)
        val r = u.real
        val s = u.imag
        val t = v.real
        val w = v.imag
        when (op) {
            TokenType.PLUS -> { real[i] = r+t; imag[i] = s+w }
            TokenType.MINUS -> { real[i] = r-t; imag[i] = s-w }
            TokenType.STAR -> { real[i] = r*t-s*w; imag[i] = r*w+s*t }
            TokenType.SLASH -> {
                val scale = max(abs(t), abs(w))
                if (scale == 0.0) throw PyRuntimeError("ZeroDivisionError", "complex division by zero")
                val p = t/scale
                val q = w/scale
                real[i] = ((r/scale)*p + (s/scale)*q)/(p*p+q*q)
                imag[i] = ((s/scale)*p - (r/scale)*q)/(p*p+q*q)
            }
            TokenType.DOUBLE_STAR -> {
                if (t == 0.0 && w == 0.0) real[i] = 1.0
                else if (r == 0.0 && s == 0.0) {
                    if (t < 0 || w != 0.0) throw PyRuntimeError("ZeroDivisionError", "zero to negative or complex power")
                } else {
                    val theta = atan2(s, r)
                    val log = ln(hypot(r,s))
                    val magnitude = exp(t*log - w*theta)
                    real[i] = magnitude*cos(t*theta+w*log)
                    imag[i] = magnitude*sin(t*theta+w*log)
                }
            }
            else -> typeError("Invalid complex operator")
        }
    }
    return if (x == null && y == null) ComplexElement(real[0],imag[0]) else Spectrum(real,imag)
}

internal fun PyInterpreter.createComplex(args: List<PyValue>, kw: Map<String, PyValue>): ComplexElement {
    if (args.size > 2 || kw.keys.any { it != "real" && it != "imag" }) typeError("Invalid complex arguments")
    val x = complexScalar(args.firstOrNull() ?: kw["real"] ?: PyInt(0))
    val y = complexScalar(args.getOrNull(1) ?: kw["imag"] ?: PyInt(0))
    return ComplexElement(x.real-y.imag, x.imag+y.real)
}

internal fun addArrayTypes(mod: PyModule, interp: PyInterpreter) {
    for (name in listOf("int8","int16","int32","int64","uint8","uint16","uint32","float32","float64","complex128","bool_")) {
        mod.attrs[name] = PyBuiltinFunction(name) { a, kw, _ ->
            if (name == "complex128") return@PyBuiltinFunction interp.createComplex(a,kw)
            val raw = a.firstOrNull() ?: PyInt(0)
            val type = dtypeName(PyStr(name))!!
            val array = PyNumpyModule.toNdArray(interp, raw).castTo(type) as PyNdArray
            if (raw is PyInt || raw is PyFloat || raw is PyBool) array.toPyElement(array.data[0]) else array
        }
    }
    for (name in listOf("real","imag","conj","conjugate","angle")) {
        mod.attrs[name] = PyBuiltinFunction(name) { args, kw, _ ->
            val value = args.firstOrNull() ?: typeError("Missing argument")
            val vector = value is Spectrum || value is PyList || value is PyTuple || value is PyNdArray
            val x = if (vector) interp.complexVector(value) else interp.complexVector(PyList(mutableListOf(value)))
            if (name.startsWith("conj")) {
                val out = Spectrum(x.real.copyOf(), DoubleArray(x.imag.size) { -x.imag[it] })
                if (vector) out else out.scalar(0)
            } else {
                val values = when (name) {
                    "real" -> x.real
                    "imag" -> x.imag
                    else -> DoubleArray(x.real.size) {
                        atan2(x.imag[it],x.real[it]) * (if (kw["deg"]?.isTruthy() == true) 180/PI else 1.0)
                    }
                }
                if (vector) x.component(values) else PyFloat(values[0])
            }
        }
    }
    mod.attrs["dtype"] = PyBuiltinFunction("dtype") { a, _, _ -> PyStr(dtypeName(a.firstOrNull()) ?: "float64") }
}
