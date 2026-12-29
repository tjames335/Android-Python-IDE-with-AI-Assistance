package com.example.python

import kotlin.math.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun IntArray.elementCount(): Int {
    if (0 in this) return 0
    return fold(1L) { n, d -> (n * d).also { checkAllocation(it, 8) } }.toInt()
}

internal class BroadcastPlan(vararg inputs: IntArray) {
    private val rank = inputs.maxOf { it.size }
    val shape = IntArray(rank) { axis ->
        var extent = 1
        for (input in inputs) {
            val d = input.getOrNull(axis + input.size - rank) ?: 1
            if (extent != 1 && d != 1 && extent != d)
                throw PyRuntimeError("ValueError", "operands could not be broadcast together")
            if (d != 1) extent = d
        }
        extent
    }
    val size = shape.elementCount()

    fun offset(input: IntArray, index: Int): Int {
        var rest = index
        var stride = 1
        var pos = 0
        for (i in input.indices.reversed()) {
            val extent = shape[i + shape.size - input.size]
            if (input[i] != 1) pos += rest % extent * stride
            rest /= extent
            stride *= input[i]
        }
        return pos
    }
}

internal fun broadcast(a: PyNdArray, b: PyNdArray, op: (Double, Double) -> Double): PyNdArray {
    val plan = BroadcastPlan(a.shape, b.shape)
    return PyNdArray(plan.shape, DoubleArray(plan.size) {
        op(a.data[plan.offset(a.shape, it)], b.data[plan.offset(b.shape, it)])
    })
}

// Dot takes the Cartesian product of leading axes. Matmul broadcasts the batch axes.
internal suspend fun contract(a: PyNdArray, b: PyNdArray, batched: Boolean): PyValue {
    val k = a.shape.lastOrNull() ?: throw PyRuntimeError("ValueError", "expected a vector or matrix")
    val rightAxis = max(0, b.ndim - 2)
    if (b.shape.getOrNull(rightAxis) != k) throw PyRuntimeError("ValueError", "shapes not aligned")
    val left = a.shape.copyOf(max(0, a.ndim - 2))
    val right = b.shape.copyOf(rightAxis)
    val rows = a.shape.getOrNull(a.ndim - 2) ?: 1
    val cols = if (b.ndim == 1) 1 else b.shape.last()
    val plan = if (batched) BroadcastPlan(left, right) else null
    val matrixShape = (if (a.ndim == 1) intArrayOf() else intArrayOf(rows)) +
        (if (b.ndim == 1) intArrayOf() else intArrayOf(cols))
    val shape = if (plan != null) plan.shape + matrixShape else
        a.shape.copyOf(a.ndim - 1) + right + b.shape.copyOfRange(rightAxis + 1, b.ndim)
    val count = shape.elementCount()
    val rightCount = if (plan == null && count > 0) right.elementCount() else 1
    val context = currentCoroutineContext()
    val out = DoubleArray(count) { index ->
        if (index % 1024 == 0) context.ensureActive()
        val column = index % cols
        val row = index / cols
        val batch = row / rows
        val aRow = if (plan == null) row / rightCount else plan.offset(left, batch) * rows + row % rows
        val bBatch = plan?.offset(right, batch) ?: (row % rightCount)
        val start = bBatch * k * cols + column
        var sum = 0.0
        for (j in 0 until k) sum += a.data[aRow * k + j] * b.data[start + j * cols]
        sum
    }
    return if (shape.isEmpty()) PyFloat(out[0]) else PyNdArray(shape, out)
}

internal fun linearAlgebra(interp: PyInterpreter): PyModule {
    val mod = PyModule("numpy.linalg")
    for (name in listOf("inv", "solve", "det", "eig", "eigh", "eigvals", "eigvalsh", "norm")) {
        mod.attrs[name] = PyBuiltinFunction(name) { args, kw, _ ->
            fun array(i: Int, key: String) = PyNumpyModule.toNdArray(interp, args.getOrNull(i) ?: kw[key]
                ?: throw PyRuntimeError("TypeError", "$name requires $key"))
            val a = array(0, if (name == "norm") "x" else "a")
            val allowed = if (name == "solve") setOf("a", "b") else if (name == "norm") setOf("x") else setOf("a")
            if (args.size > allowed.size || kw.keys.any { it !in allowed })
                throw PyRuntimeError("TypeError", "unsupported arguments for $name")
            if (name == "norm") return@PyBuiltinFunction PyFloat(a.data.fold(0.0) { s, x -> hypot(s, x) })
            if (a.ndim != 2 || a.shape[0] != a.shape[1] || a.data.any { !it.isFinite() })
                throw PyRuntimeError("ValueError", "expected a finite square matrix")
            val n = a.shape[0]
            checkAllocation(n.toLong() * n, 16)
            if (name.startsWith("eig")) return@PyBuiltinFunction symmetricEigen(a, name)
            val b = if (name == "solve") array(1, "b") else null
            if (b != null && (b.ndim !in 1..2 || b.shape[0] != n))
                throw PyRuntimeError("ValueError", "incompatible right hand side")
            val m = when (name) {
                "det" -> 0
                "inv" -> n
                else -> b!!.shape.getOrNull(1) ?: 1
            }
            checkAllocation(n.toLong() * m, 8)
            val x = b?.data?.copyOf() ?: DoubleArray(n * m) { if (it % (n + 1) == 0) 1.0 else 0.0 }
            val u = a.data.copyOf()
            fun swap(data: DoubleArray, width: Int, p: Int, q: Int) {
                for (j in 0 until width) {
                    val tmp = data[p * width + j]
                    data[p * width + j] = data[q * width + j]
                    data[q * width + j] = tmp
                }
            }
            // Eliminate below the largest available pivot, applying the same operations to B.
            var det = 1.0
            for (k in 0 until n) {
                currentCoroutineContext().ensureActive()
                val p = (k until n).maxBy { abs(u[it * n + k]) }
                if (p != k) {
                    swap(u, n, p, k)
                    swap(x, m, p, k)
                    det = -det
                }
                val pivot = u[k * n + k]
                if (pivot == 0.0) {
                    if (name == "det") return@PyBuiltinFunction PyFloat(0.0)
                    throw PyRuntimeError("ValueError", "Singular matrix")
                }
                det *= pivot
                for (i in k + 1 until n) {
                    val f = u[i * n + k] / pivot
                    for (j in k + 1 until n) u[i * n + j] -= f * u[k * n + j]
                    for (j in 0 until m) x[i * m + j] -= f * x[k * m + j]
                }
            }
            if (name == "det") return@PyBuiltinFunction PyFloat(det)
            for (i in n - 1 downTo 0) {
                currentCoroutineContext().ensureActive()
                for (j in 0 until m) {
                    for (k in i + 1 until n) x[i * m + j] -= u[i * n + k] * x[k * m + j]
                    x[i * m + j] /= u[i * n + i]
                }
            }
            PyNdArray(b?.shape?.copyOf() ?: a.shape.copyOf(), x)
        }
    }
    return mod
}

// Cyclic Jacobi rotations for real symmetric matrices. Eigenvectors are columns.
private suspend fun symmetricEigen(a: PyNdArray, name: String): PyValue {
    val n = a.shape[0]
    val d = a.data.copyOf()
    val v = DoubleArray(d.size) { if (it % (n + 1) == 0) 1.0 else 0.0 }
    for (i in d.indices) if (d[i] != d[i % n * n + i / n])
        throw PyRuntimeError("NotImplementedError", "only symmetric matrices are supported")
    val tolerance = (d.maxOfOrNull { abs(it) } ?: 0.0) * 1e-14
    repeat(64) {
        var changed = false
        for (p in 0 until n) {
            currentCoroutineContext().ensureActive()
            for (q in p + 1 until n) {
                val off = d[p*n+q]
                if (abs(off) <= tolerance) continue
                changed = true
                val angle = 0.5 * atan2(off, d[q*n+q] / 2 - d[p*n+p] / 2)
                val c = cos(angle)
                val s = sin(angle)
                fun rotate(data: DoubleArray, i: Int, j: Int) {
                    val first = data[i]
                    data[i] = c * first - s * data[j]
                    data[j] = s * first + c * data[j]
                }
                for (i in 0 until n) {
                    rotate(v, i*n+p, i*n+q)
                    rotate(d, i*n+p, i*n+q)
                }
                for (i in 0 until n) rotate(d, p*n+i, q*n+i)
                d[p*n+q] = 0.0
                d[q*n+p] = 0.0
            }
        }
        if (!changed) {
            val order = (0 until n).sortedBy { d[it*n+it] }
            val vals = PyNdArray(intArrayOf(n), DoubleArray(n) { d[order[it]*(n+1)] })
            if ("val" in name) return vals
            val vectors = PyNdArray(a.shape.copyOf(), DoubleArray(v.size) { v[it/n*n + order[it%n]] })
            return PyTuple(listOf(vals, vectors))
        }
    }
    throw PyRuntimeError("ValueError", "eigenvalue iteration did not converge")
}

internal fun addPolynomials(mod: PyModule, interp: PyInterpreter) {
    for (name in listOf("polyval", "polyadd", "polysub", "polymul", "polyder", "polyint")) {
        mod.attrs[name] = PyBuiltinFunction(name) { args, kw, _ ->
            val calculus = name == "polyder" || name == "polyint"
            val keys = when (name) {
                "polyder" -> listOf("p", "m")
                "polyint" -> listOf("p", "m", "k")
                "polyval" -> listOf("p", "x")
                else -> listOf("a", "b")
            }
            if (args.size > keys.size || kw.keys.any { keys.indexOf(it) < args.size })
                throw PyRuntimeError("TypeError", "invalid $name arguments")
            fun arg(i: Int) = args.getOrNull(i) ?: kw[keys[i]]
            fun required(i: Int) = arg(i) ?: throw PyRuntimeError("TypeError", "missing ${keys[i]}")
            fun vector(i: Int) = PyNumpyModule.toNdArray(interp, required(i)).also {
                if (it.ndim != 1 || it.size == 0) throw PyRuntimeError("ValueError", "expected a coefficient vector")
            }.data
            val p = vector(0)
            if (calculus) {
                val m = arg(1)?.let { interp.boundedInt(it, name) } ?: 1
                if (m < 0) throw PyRuntimeError("ValueError", "order must be nonnegative")
                val integrate = name == "polyint"
                val constants = if (integrate) arg(2)?.takeUnless { it is PyNone }?.let {
                    PyNumpyModule.toNdArray(interp, it).also { c ->
                        if (c.ndim != 1 || (c.size != 1 && c.size != m))
                            throw PyRuntimeError("ValueError", "expected one constant or one per integration")
                    }.data
                } else null
                val length = if (integrate) p.size.toLong() + m else max(0, p.size - m).toLong()
                checkAllocation(length, 8)
                val data = p.copyOf(length.toInt())
                if (data.isNotEmpty()) for (step in 0 until m) {
                    currentCoroutineContext().ensureActive()
                    if (integrate) {
                        val size = p.size + step
                        for (i in 0 until size) data[i] = data[i] / (size - i)
                        data[size] = constants?.let { it[step % it.size] } ?: 0.0
                    } else {
                        for (i in data.indices) data[i] = data[i] * (p.lastIndex - step - i)
                    }
                }
                return@PyBuiltinFunction PyNdArray(intArrayOf(data.size), data)
            }
            if (name == "polyval") {
                fun eval(x: Double) = p.fold(0.0) { y, c -> y * x + c }
                val x = PyNumpyModule.toNdArray(interp, required(1))
                return@PyBuiltinFunction if (required(1) is PyInt || required(1) is PyFloat) PyFloat(eval(x.data[0]))
                    else PyNdArray(x.shape.copyOf(), DoubleArray(x.size) { eval(x.data[it]) })
            }
            val q = vector(1)
            val out = if (name == "polymul") {
                checkAllocation(p.size.toLong() + q.size - 1, 8)
                val product = DoubleArray(p.size + q.size - 1)
                for (i in p.indices) {
                    currentCoroutineContext().ensureActive()
                    for (j in q.indices) product[i+j] += p[i] * q[j]
                }
                product
            } else {
                val len = max(p.size, q.size)
                DoubleArray(len) { (p.getOrNull(it+p.size-len) ?: 0.0) +
                    (if (name == "polyadd") 1 else -1) * (q.getOrNull(it+q.size-len) ?: 0.0) }
            }
            PyNdArray(intArrayOf(out.size), out)
        }
    }
}

internal suspend fun correlation(arrays: List<PyNdArray>, rowVar: Boolean): PyValue {
    val rows = mutableListOf<DoubleArray>()
    var samples = -1
    for (a in arrays) {
        if (a.ndim !in 1..2) throw PyRuntimeError("ValueError", "expected a vector or matrix")
        val transpose = !rowVar && a.ndim == 2 && a.shape[0] != 1
        val n = if (transpose) a.shape[0] else a.shape.last()
        if (samples >= 0 && samples != n) throw PyRuntimeError("ValueError", "sample counts differ")
        samples = n
        val count = if (a.ndim == 1) 1 else if (transpose) a.shape[1] else a.shape[0]
        val total = rows.size.toLong() + count
        checkAllocation(total * total, 8)
        checkAllocation(count.toLong() * n, 8)
        for (r in 0 until count) {
            currentCoroutineContext().ensureActive()
            val values = DoubleArray(n) { i -> a.data[if (transpose) i * count + r else r * n + i] }
            val scale = values.maxOfOrNull { abs(it) } ?: 0.0
            for (i in values.indices) values[i] = values[i] / scale
            val mean = values.average()
            for (i in values.indices) values[i] -= mean
            val norm = sqrt(values.sumOf { it * it })
            if (norm == 0.0 || n < 2) values.fill(Double.NaN)
            else for (i in values.indices) values[i] = values[i] / norm
            rows.add(values)
        }
    }
    val size = rows.size
    val out = DoubleArray(size * size)
    for (i in rows.indices) {
        currentCoroutineContext().ensureActive()
        for (j in 0..i) {
            val r = when {
                samples < 2 -> Double.NaN
                i == j && rows[i][0].isFinite() -> 1.0
                else -> (0 until samples).sumOf { rows[i][it] * rows[j][it] }.coerceIn(-1.0, 1.0)
            }
            out[i * size + j] = r
            out[j * size + i] = r
        }
    }
    return if (size == 1) PyFloat(out[0]) else PyNdArray(intArrayOf(size, size), out)
}
