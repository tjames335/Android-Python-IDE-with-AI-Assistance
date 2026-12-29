package com.example.python

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.*

internal class Spectrum(val real: DoubleArray, val imag: DoubleArray) : PyValue() {
    override val typeName = "ndarray"
    override fun toPyRepr() = real.indices.joinToString(" ", "[", "]") { scalar(it).toPyRepr() }
    fun scalar(i: Int) = ComplexElement(real[i], imag[i])
    fun component(values: DoubleArray) = PyNdArray(intArrayOf(values.size), values.copyOf())
    fun magnitude() = PyNdArray(intArrayOf(real.size), DoubleArray(real.size) { hypot(real[it], imag[it]) })
}

internal class ComplexElement(val real: Double, val imag: Double) : PyValue() {
    override val typeName = "complex"
    override fun pyEquals(other: PyValue) = when (other) {
        is ComplexElement -> real == other.real && imag == other.imag
        else -> imag == 0.0 && PyFloat(real).pyEquals(other)
    }
    override fun pyHash() = PyFloat(real).pyHash() + 1000003 * PyFloat(imag).pyHash()
    override fun toPyRepr() = "($real" + (if (imag < 0) "" else "+") + "$imag" + "j)"
    override fun isTruthy() = real != 0.0 || imag != 0.0
}

internal fun fourierModule(interp: PyInterpreter): PyModule {
    val mod = PyModule("numpy.fft")
    for (name in listOf("fft", "ifft", "rfft", "irfft", "fftfreq", "rfftfreq")) {
        mod.attrs[name] = PyBuiltinFunction(name) { args, kw, _ ->
            val freq = name.endsWith("freq")
            val keys = if (freq) listOf("n", "d") else listOf("a", "n")
            if (args.size > 2 || kw.keys.any { it !in keys || keys.indexOf(it) < args.size })
                throw PyRuntimeError("TypeError", "unsupported $name arguments")
            val first = args.firstOrNull() ?: kw[keys.first()] ?: throw PyRuntimeError("TypeError", "missing $name input")
            val second = args.getOrNull(1) ?: kw[keys.last()]
            fun length(n: Long): Int {
                if (n < 1) throw PyRuntimeError("ValueError", "Invalid FFT length")
                checkAllocation(n, 40)
                return n.toInt()
            }
            if (freq) {
                val n = length(interp.asLong(first, name))
                val d = second?.let { interp.asDouble(it, name) } ?: 1.0
                if (d == 0.0) throw PyRuntimeError("ZeroDivisionError", "sample spacing cannot be zero")
                val size = if (name == "fftfreq") n else n/2+1
                return@PyBuiltinFunction PyNdArray(intArrayOf(size), DoubleArray(size) { i ->
                    (if (name == "fftfreq" && i > (n-1)/2) i-n else i) / (n*d)
                })
            }
            val spectrum = when {
                first is Spectrum -> first
                (first is PyList || first is PyTuple) && interp.toIterable(first).any { it is ComplexElement } ->
                    interp.complexVector(first)
                else -> null
            }
            if (name == "rfft" && spectrum != null) throw PyRuntimeError("TypeError", "rfft requires real values")
            val data = spectrum?.real ?: PyNumpyModule.toNdArray(interp, first).also {
                if (it.ndim != 1) throw PyRuntimeError("ValueError", "Expected a 1D array")
            }.data
            val n = length(if (second != null && second !is PyNone) interp.asLong(second, name)
                else if (name == "irfft") 2L*(data.size-1) else data.size.toLong())
            val real = data.copyOf(n)
            val imag = spectrum?.imag?.copyOf(n) ?: DoubleArray(n)
            if (name == "irfft") {
                imag[0] = 0.0
                if (n % 2 == 0) imag[n/2] = 0.0
                for (i in n/2+1 until n) {
                    real[i] = real[n-i]
                    imag[i] = -imag[n-i]
                }
            }
            transform(real, imag, name == "ifft" || name == "irfft")
            when (name) {
                "irfft" -> PyNdArray(intArrayOf(n), real)
                "rfft" -> Spectrum(real.copyOf(n/2+1), imag.copyOf(n/2+1))
                else -> Spectrum(real, imag)
            }
        }
    }
    return mod
}

private suspend fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
    val n = re.size
    val phase = (if (inverse) 2 else -2) * PI
    if (n and (n-1) == 0) {
        // Bit reversal followed by radix-2 butterflies.
        for (i in 0 until n) {
            val j = Integer.reverse(i) ushr Integer.numberOfLeadingZeros(n-1)
            if (i < j) {
                val r = re[i]
                val v = im[i]
                re[i] = re[j]
                im[i] = im[j]
                re[j] = r
                im[j] = v
            }
        }
        var half = 1
        while (half < n) {
            currentCoroutineContext().ensureActive()
            for (k in 0 until half) {
                val theta = phase*k/(2*half)
                val c = cos(theta)
                val s = sin(theta)
                for (i in k until n step 2*half) {
                    val j = i+half
                    val r = re[j]*c - im[j]*s
                    val v = im[j]*c + re[j]*s
                    re[j] = re[i]-r
                    im[j] = im[i]-v
                    re[i] += r
                    im[i] += v
                }
            }
            half *= 2
        }
    } else {
        // Bluestein converts arbitrary lengths to a linear convolution. Keep the
        // direct transform as a low-memory fallback if the scratch buffers do not fit.
        val padded = Integer.highestOneBit(n - 1).toLong() * 4
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
        if (padded <= available / 64) {
            chirpTransform(re, im, phase, padded.toInt())
        } else {
            directTransform(re, im, phase)
        }
    }
    if (inverse) for (i in 0 until n) {
        re[i] = re[i] / n
        im[i] = im[i] / n
    }
}

private suspend fun directTransform(re: DoubleArray, im: DoubleArray, phase: Double) {
    val n = re.size
    val x = re.copyOf()
    val y = im.copyOf()
    for (k in 0 until n) {
        currentCoroutineContext().ensureActive()
        var r = 0.0
        var v = 0.0
        for (i in 0 until n) {
            val theta = phase*k*i/n
            val c = cos(theta)
            val s = sin(theta)
            r += x[i]*c - y[i]*s
            v += x[i]*s + y[i]*c
        }
        re[k] = r
        im[k] = v
    }
}

private suspend fun chirpTransform(re: DoubleArray, im: DoubleArray, phase: Double, size: Int) {
    val n = re.size
    val xr = DoubleArray(size)
    val xi = DoubleArray(size)
    val kr = DoubleArray(size)
    val ki = DoubleArray(size)
    fun angle(i: Int) = phase * 0.5 * (i.toLong() * i % (2L * n)) / n
    for (i in 0 until n) {
        val c = cos(angle(i))
        val s = sin(angle(i))
        xr[i] = re[i] * c - im[i] * s
        xi[i] = re[i] * s + im[i] * c
        kr[i] = c
        ki[i] = -s
        if (i > 0) {
            kr[size - i] = c
            ki[size - i] = -s
        }
    }
    transform(xr, xi, false)
    transform(kr, ki, false)
    for (i in xr.indices) {
        val r = xr[i] * kr[i] - xi[i] * ki[i]
        xi[i] = xr[i] * ki[i] + xi[i] * kr[i]
        xr[i] = r
    }
    transform(xr, xi, true)
    for (i in 0 until n) {
        val c = cos(angle(i))
        val s = sin(angle(i))
        re[i] = xr[i] * c - xi[i] * s
        im[i] = xr[i] * s + xi[i] * c
    }
}
