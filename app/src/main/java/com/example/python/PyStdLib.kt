package com.example.python

import kotlinx.coroutines.delay
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.*
import kotlin.random.Random

object PyStdLib {

    fun createBuiltins(interp: PyInterpreter): MutableMap<String, PyValue> {
        val m = LinkedHashMap<String, PyValue>()

        // Exception classes
        val baseExc = PyClass("BaseException", emptyList())
        val excClass = PyClass("Exception", listOf(baseExc))
        val excNames = listOf(
            "ValueError", "TypeError", "KeyError", "IndexError", "ZeroDivisionError",
            "RuntimeError", "AssertionError", "MemoryError", "UnicodeError", "NameError",
            "AttributeError", "ImportError", "StopIteration", "RecursionError",
            "NotImplementedError", "OSError", "OverflowError", "SyntaxError", "IndentationError"
        )
        m["BaseException"] = baseExc
        m["Exception"] = excClass
        for (eName in excNames) {
            m[eName] = PyClass(eName, listOf(excClass))
        }

        m["UnboundLocalError"] = PyClass("UnboundLocalError", listOf(m.getValue("NameError") as PyClass))
        val ioError = m.getValue("OSError") as PyClass
        for (name in listOf("FileNotFoundError", "FileExistsError", "IsADirectoryError", "NotADirectoryError", "PermissionError")) {
            m[name] = PyClass(name, listOf(ioError))
        }

        m["print"] = PyBuiltinFunction("print") { args, kwargs, _ ->
            val sep = (kwargs["sep"] as? PyStr)?.value ?: " "
            val end = (kwargs["end"] as? PyStr)?.value ?: "\n"
            val parts = args.map { interp.pyStr(it) }
            val text = parts.joinToString(sep) + end
            interp.emitStdout(text)
            PyNone
        }

        m["input"] = PyBuiltinFunction("input") { args, _, _ ->
            val prompt = if (args.isNotEmpty()) interp.pyStr(args[0]) else ""
            if (prompt.isNotEmpty()) interp.emitStdout(prompt)
            val line = interp.requestInput(prompt)
            PyStr(line)
        }

        m["len"] = PyBuiltinFunction("len") { args, _, _ ->
            requireArgCount("len", args, 1)
            val value = args[0]
            if (value is PyRange) PyInt(value.count) else PyInt(interp.pyLen(value))
        }

        m["range"] = PyBuiltinFunction("range") { args, _, _ ->
            if (args.size !in 1..3) throw PyRuntimeError("TypeError", "range expected 1 to 3 arguments")
            val values = args.map { interp.asBigInt(it, "range") }
            PyRange(if (values.size == 1) BigInteger.ZERO else values[0],
                values.getOrElse(1) { values[0] }, values.getOrElse(2) { BigInteger.ONE })
        }

        m["next"] = PyBuiltinFunction("next") { args, _, _ ->
            val iterator = args.firstOrNull()
            if (iterator !is PyGenerator && iterator !is PyFileHandle)
                throw PyRuntimeError("TypeError", "expected iterator")
            interp.iteratorFor(iterator)() ?: args.getOrNull(1) ?: throw PyRuntimeError("StopIteration", "")
        }

        m["enumerate"] = PyBuiltinFunction("enumerate") { args, kwargs, _ ->
            if (args.isEmpty() || args.size > 2) throw PyRuntimeError("TypeError", "enumerate() takes 1 or 2 arguments")
            var start = when {
                args.size == 2 -> interp.asLong(args[1], "enumerate")
                kwargs.containsKey("start") -> interp.asLong(kwargs["start"]!!, "enumerate")
                else -> 0L
            }
            val res = mutableListOf<PyValue>()
            for (item in interp.collectItems(args[0])) {
                res.add(PyTuple(listOf(PyInt(start++), item)))
            }
            PyList(res)
        }

        m["zip"] = PyBuiltinFunction("zip") { args, _, _ ->
            val sources = args.map(interp::iteratorFor)
            PyGenerator {
                while (sources.isNotEmpty()) {
                    val row = mutableListOf<PyValue>()
                    for (next in sources) row.add(next() ?: return@PyGenerator)
                    emit(PyTuple(row))
                }
            }
        }

        m["map"] = PyBuiltinFunction("map") { args, _, line ->
            if (args.size < 2) throw PyRuntimeError("TypeError", "map() must have at least two arguments")
            val fn = args[0]
            val iters = args.drop(1).map { interp.collectItems(it) }
            val minLen = iters.minOf { it.size }
            val out = mutableListOf<PyValue>()
            for (i in 0 until minLen) {
                val callArgs = iters.map { it[i] }
                out.add(interp.callValue(fn, callArgs, emptyMap(), line))
            }
            PyList(out)
        }

        m["filter"] = PyBuiltinFunction("filter") { args, _, line ->
            requireArgCount("filter", args, 2)
            val fn = args[0]
            val items = interp.collectItems(args[1])
            val out = mutableListOf<PyValue>()
            for (item in items) {
                val keep = if (fn is PyNone) item.isTruthy() else interp.callValue(fn, listOf(item), emptyMap(), line).isTruthy()
                if (keep) out.add(item)
            }
            PyList(out)
        }

        m["sorted"] = PyBuiltinFunction("sorted") { args, kwargs, line ->
            if (args.size != 1) throw PyRuntimeError("TypeError", "sorted() takes 1 positional argument")
            val items = interp.collectItems(args[0]).toMutableList()
            val keyFn = kwargs["key"]?.takeIf { it !is PyNone }
            val reverse = kwargs["reverse"]?.isTruthy() ?: false
            sortPyList(interp, items, keyFn, reverse, line)
            PyList(items)
        }

        m["reversed"] = PyBuiltinFunction("reversed") { args, _, _ ->
            requireArgCount("reversed", args, 1)
            PyList(interp.collectItems(args[0]).reversed().toMutableList())
        }

        m["sum"] = PyBuiltinFunction("sum") { args, kwargs, _ ->
            if (args.isEmpty() || args.size > 2) throw PyRuntimeError("TypeError", "sum() takes 1 or 2 arguments")
            var acc: PyValue = when {
                args.size == 2 -> args[1]
                kwargs.containsKey("start") -> kwargs["start"]!!
                else -> PyInt(0)
            }
            for (item in interp.collectItems(args[0])) {
                acc = interp.binaryAdd(acc, item)
            }
            acc
        }

        m["min"] = PyBuiltinFunction("min") { args, kwargs, line ->
            extremeValue(interp, args, kwargs, findMax = false, line = line)
        }

        m["max"] = PyBuiltinFunction("max") { args, kwargs, line ->
            extremeValue(interp, args, kwargs, findMax = true, line = line)
        }

        m["complex"] = PyBuiltinFunction("complex") { a, kw, _ -> interp.createComplex(a, kw) }
        m["abs"] = PyBuiltinFunction("abs") { args, _, _ ->
            requireArgCount("abs", args, 1)
            when (val v = args[0]) {
                is ComplexElement -> PyFloat(kotlin.math.hypot(v.real, v.imag))
                is Spectrum -> v.magnitude()
                is PyInt -> PyInt(v.value.abs())
                is PyFloat -> PyFloat(abs(v.value))
                is PyBool -> PyInt(if (v.value) 1 else 0)
                is PyNdArray -> PyNdArray(v.shape.copyOf(), DoubleArray(v.size) { i -> abs(v.data[i]) })
                is PySeries -> PySeries(v.name, v.values.map { PyFloat(abs(interp.asDouble(it, "abs"))) }.toMutableList(), v.index)
                else -> throw PyRuntimeError("TypeError", "bad operand type for abs(): '${v.typeName}'")
            }
        }

        m["round"] = PyBuiltinFunction("round") { args, kw, _ ->
            if (args.size !in 1..2 || kw.keys.any { it != "ndigits" } || (args.size == 2 && kw.isNotEmpty()))
                throw PyRuntimeError("TypeError", "invalid round() arguments")
            val number = args[0]
            val digits = (args.getOrNull(1) ?: kw["ndigits"])?.takeUnless { it is PyNone }?.let {
                interp.asBigInt(it, "round")
            }
            if (number is PyInt || number is PyBool) {
                val integer = interp.asBigInt(number, "round")
                when {
                    digits == null || digits.signum() >= 0 -> PyInt(integer)
                    -digits > integer.abs().bitLength().toBigInteger() -> PyInt(0)
                    else -> PyInt(BigDecimal(integer).setScale(digits.toInt(), RoundingMode.HALF_EVEN).toBigInteger())
                }
            } else {
                val value = interp.asDouble(number, "round")
                if (!value.isFinite()) {
                    if (digits != null) return@PyBuiltinFunction PyFloat(value)
                    throw PyRuntimeError(if (value.isNaN()) "ValueError" else "OverflowError", "cannot round non-finite value")
                }
                // Construct from the exact binary value so decimal ties round like Python.
                val exact = BigDecimal(value)
                if (digits == null) return@PyBuiltinFunction PyInt(exact.setScale(0, RoundingMode.HALF_EVEN).toBigInteger())
                val rounded = when {
                    digits >= exact.scale().toBigInteger() -> value
                    digits < (exact.scale() - exact.precision()).toBigInteger() -> 0.0
                    else -> exact.setScale(digits.toInt(), RoundingMode.HALF_EVEN).toDouble()
                }
                if (!rounded.isFinite()) throw PyRuntimeError("OverflowError", "rounded value too large")
                PyFloat(Math.copySign(rounded, value))
            }
        }

        m["pow"] = PyBuiltinFunction("pow") { args, kw, _ ->
            if (args.size !in 2..3 || kw.keys.any { it != "mod" } || (args.size == 3 && kw.isNotEmpty()))
                throw PyRuntimeError("TypeError", "invalid pow() arguments")
            val mod = args.getOrNull(2) ?: kw["mod"]
            if (mod == null || mod is PyNone) return@PyBuiltinFunction interp.binaryPow(args[0], args[1])
            val base = interp.asBigInt(args[0], "pow")
            val exponent = interp.asBigInt(args[1], "pow")
            val modulus = interp.asBigInt(mod, "pow")
            if (modulus.signum() == 0) throw PyRuntimeError("ValueError", "pow() 3rd argument cannot be 0")
            val residue = try {
                base.modPow(exponent, modulus.abs())
            } catch (_: ArithmeticException) {
                throw PyRuntimeError("ValueError", "base is not invertible for the given modulus")
            }
            PyInt(if (modulus.signum() < 0 && residue.signum() != 0) residue + modulus else residue)
        }

        m["divmod"] = PyBuiltinFunction("divmod") { args, _, _ ->
            requireArgCount("divmod", args, 2)
            PyTuple(listOf(interp.binaryFloorDiv(args[0], args[1]), interp.binaryMod(args[0], args[1])))
        }

        m["any"] = PyBuiltinFunction("any") { args, _, _ ->
            requireArgCount("any", args, 1)
            PyBool.of(interp.anyItem(args[0]) { it.isTruthy() })
        }

        m["all"] = PyBuiltinFunction("all") { args, _, _ ->
            requireArgCount("all", args, 1)
            PyBool.of(!interp.anyItem(args[0]) { !it.isTruthy() })
        }

        m["int"] = PyBuiltinFunction("int") { args, _, _ ->
            when (args.size) {
                0 -> PyInt(0)
                1 -> when (val v = args[0]) {
                    is PyInt -> v
                    is PyBool -> PyInt(if (v.value) 1 else 0)
                    is PyFloat -> PyInt(v.value.toLong())
                    is PyStr -> try {
                        PyInt(BigInteger(v.value.trim()))
                    } catch (_: Exception) {
                        throw PyRuntimeError("ValueError", "invalid literal for int() with base 10: '${v.value}'")
                    }
                    else -> throw PyRuntimeError("TypeError", "int() argument must be a string or number, not '${v.typeName}'")
                }
                2 -> {
                    val s = (args[0] as? PyStr)?.value?.trim()
                        ?: throw PyRuntimeError("TypeError", "int() can't convert non-string with explicit base")
                    val base = interp.asLong(args[1], "int").toInt()
                    try {
                        val cleaned = if (base == 16 && (s.startsWith("0x") || s.startsWith("0X"))) s.substring(2)
                        else if (base == 2 && (s.startsWith("0b") || s.startsWith("0B"))) s.substring(2)
                        else if (base == 8 && (s.startsWith("0o") || s.startsWith("0O"))) s.substring(2)
                        else s
                        PyInt(BigInteger(cleaned, base))
                    } catch (_: Exception) {
                        throw PyRuntimeError("ValueError", "invalid literal for int() with base $base: '$s'")
                    }
                }
                else -> throw PyRuntimeError("TypeError", "int() takes at most 2 arguments")
            }
        }

        m["float"] = PyBuiltinFunction("float") { args, _, _ ->
            if (args.isEmpty()) return@PyBuiltinFunction PyFloat(0.0)
            requireArgCount("float", args, 1)
            when (val v = args[0]) {
                is PyFloat -> v
                is PyInt -> PyFloat(v.toDouble())
                is PyBool -> PyFloat(if (v.value) 1.0 else 0.0)
                is PyStr -> try {
                    val t = v.value.trim().lowercase(Locale.US)
                    when (t) {
                        "inf", "+inf", "infinity", "+infinity" -> PyFloat(Double.POSITIVE_INFINITY)
                        "-inf", "-infinity" -> PyFloat(Double.NEGATIVE_INFINITY)
                        "nan" -> PyFloat(Double.NaN)
                        else -> PyFloat(t.toDouble())
                    }
                } catch (_: Exception) {
                    throw PyRuntimeError("ValueError", "could not convert string to float: '${v.value}'")
                }
                else -> throw PyRuntimeError("TypeError", "float() argument must be a string or a real number")
            }
        }

        m["str"] = PyBuiltinFunction("str") { args, _, _ ->
            if (args.isEmpty()) PyStr("") else PyStr(interp.pyStr(args[0]))
        }

        m["bool"] = PyBuiltinFunction("bool") { args, _, _ ->
            if (args.isEmpty()) PyBool.FALSE else PyBool.of(args[0].isTruthy())
        }

        m["list"] = PyBuiltinFunction("list") { args, _, _ ->
            if (args.isEmpty()) PyList() else PyList(interp.collectItems(args[0]).toMutableList())
        }

        m["tuple"] = PyBuiltinFunction("tuple") { args, _, _ ->
            if (args.isEmpty()) PyTuple(emptyList()) else PyTuple(interp.collectItems(args[0]))
        }

        m["set"] = PyBuiltinFunction("set") { args, _, _ ->
            val s = PySet()
            if (args.isNotEmpty()) {
                for (item in interp.collectItems(args[0])) s.items.add(PyKey(item))
            }
            s
        }

        m["dict"] = PyBuiltinFunction("dict") { args, kwargs, _ ->
            val d = PyDict()
            if (args.isNotEmpty()) {
                when (val src = args[0]) {
                    is PyDict -> src.entries.forEach { (k, v) -> d.entries[k] = v }
                    else -> {
                        for (item in interp.collectItems(src)) {
                            val pair = interp.collectItems(item)
                            if (pair.size != 2) throw PyRuntimeError("ValueError", "dictionary update sequence element has length ${pair.size}; 2 is required")
                            d.entries[PyKey(pair[0])] = pair[1]
                        }
                    }
                }
            }
            for ((k, v) in kwargs) {
                d.entries[PyKey(PyStr(k))] = v
            }
            d
        }

        m["type"] = PyBuiltinFunction("type") { args, _, _ ->
            requireArgCount("type", args, 1)
            val v = args[0]
            if (v is PyInstance) v.pyClass else PyStr("<class '${v.typeName}'>")
        }

        m["isinstance"] = PyBuiltinFunction("isinstance") { args, _, _ ->
            requireArgCount("isinstance", args, 2)
            PyBool.of(checkIsInstance(args[0], args[1], m))
        }

        m["issubclass"] = PyBuiltinFunction("issubclass") { args, _, _ ->
            requireArgCount("issubclass", args, 2)
            val sub = args[0] as? PyClass ?: throw PyRuntimeError("TypeError", "issubclass() arg 1 must be a class")
            val sup = args[1] as? PyClass ?: throw PyRuntimeError("TypeError", "issubclass() arg 2 must be a class")
            PyBool.of(sub.isSubclassOf(sup))
        }

        m["chr"] = PyBuiltinFunction("chr") { args, _, _ ->
            requireArgCount("chr", args, 1)
            val code = interp.asLong(args[0], "chr").toInt()
            if (code < 0 || code > 0x10FFFF) throw PyRuntimeError("ValueError", "chr() arg not in range(0x110000)")
            PyStr(String(Character.toChars(code)))
        }

        m["ord"] = PyBuiltinFunction("ord") { args, _, _ ->
            requireArgCount("ord", args, 1)
            val s = (args[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "ord() expected string of length 1")
            if (s.length != 1) throw PyRuntimeError("TypeError", "ord() expected a character, but string of length ${s.length} found")
            PyInt(s[0].code)
        }

        m["hex"] = PyBuiltinFunction("hex") { args, _, _ ->
            requireArgCount("hex", args, 1)
            val n = interp.asBigInt(args[0], "hex")
            PyStr(if (n < BigInteger.ZERO) "-0x${n.abs().toString(16)}" else "0x${n.toString(16)}")
        }

        m["bin"] = PyBuiltinFunction("bin") { args, _, _ ->
            requireArgCount("bin", args, 1)
            val n = interp.asBigInt(args[0], "bin")
            PyStr(if (n < BigInteger.ZERO) "-0b${n.abs().toString(2)}" else "0b${n.toString(2)}")
        }

        m["oct"] = PyBuiltinFunction("oct") { args, _, _ ->
            requireArgCount("oct", args, 1)
            val n = interp.asBigInt(args[0], "oct")
            PyStr(if (n < BigInteger.ZERO) "-0o${n.abs().toString(8)}" else "0o${n.toString(8)}")
        }

        m["repr"] = PyBuiltinFunction("repr") { args, _, _ ->
            requireArgCount("repr", args, 1)
            PyStr(interp.pyRepr(args[0]))
        }

        m["format"] = PyBuiltinFunction("format") { args, _, _ ->
            if (args.isEmpty() || args.size > 2) throw PyRuntimeError("TypeError", "format() takes 1 or 2 arguments")
            val spec = if (args.size == 2) (args[1] as? PyStr)?.value ?: "" else ""
            PyStr(formatPyValue(args[0], spec))
        }

        m["callable"] = PyBuiltinFunction("callable") { args, _, _ ->
            requireArgCount("callable", args, 1)
            val v = args[0]
            PyBool.of(v is PyFunction || v is PyBuiltinFunction || v is PyBoundMethod || v is PyClass)
        }

        m["getattr"] = PyBuiltinFunction("getattr") { args, _, _ ->
            if (args.size < 2 || args.size > 3) throw PyRuntimeError("TypeError", "getattr expected 2 or 3 arguments")
            val attr = (args[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "attribute name must be string")
            try {
                interp.getAttr(args[0], attr)
            } catch (e: PyRuntimeError) {
                if (e.errorType == "AttributeError" && args.size == 3) args[2] else throw e
            }
        }

        m["hasattr"] = PyBuiltinFunction("hasattr") { args, _, _ ->
            requireArgCount("hasattr", args, 2)
            val attr = (args[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "attribute name must be string")
            val found = try {
                interp.getAttr(args[0], attr)
                true
            } catch (e: PyRuntimeError) {
                if (e.errorType == "AttributeError") false else throw e
            }
            PyBool.of(found)
        }

        m["setattr"] = PyBuiltinFunction("setattr") { args, _, _ ->
            requireArgCount("setattr", args, 3)
            val attr = (args[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "attribute name must be string")
            interp.setAttr(args[0], attr, args[2])
            PyNone
        }

        m["dir"] = PyBuiltinFunction("dir") { args, _, _ ->
            if (args.isEmpty()) return@PyBuiltinFunction PyList()
            val names = when (val obj = args[0]) {
                is PyInstance -> (obj.attrs.keys + obj.pyClass.attrs.keys).distinct().sorted()
                is PyClass -> obj.attrs.keys.sorted()
                is PyModule -> obj.attrs.keys.sorted()
                is PyStr -> listOf("capitalize", "center", "count", "endswith", "find", "format", "index", "isalnum", "isalpha", "isdigit", "islower", "isspace", "isupper", "join", "ljust", "lower", "lstrip", "replace", "rfind", "rjust", "rsplit", "rstrip", "split", "splitlines", "startswith", "strip", "title", "upper", "zfill")
                is PyList -> listOf("append", "clear", "copy", "count", "extend", "index", "insert", "pop", "remove", "reverse", "sort")
                is PyDict -> listOf("clear", "copy", "get", "items", "keys", "pop", "setdefault", "update", "values")
                is PySet -> listOf("add", "clear", "copy", "difference", "discard", "intersection", "issubset", "issuperset", "pop", "remove", "union")
                else -> emptyList()
            }
            PyList(names.map { PyStr(it) }.toMutableList())
        }

        m["id"] = PyBuiltinFunction("id") { args, _, _ ->
            requireArgCount("id", args, 1)
            PyInt(System.identityHashCode(args[0]).toLong())
        }

        m["hash"] = PyBuiltinFunction("hash") { args, _, _ ->
            requireArgCount("hash", args, 1)
            PyInt(args[0].pyHash().toLong())
        }

        m["open"] = PyBuiltinFunction("open") { args, kwargs, _ ->
            if (args.isEmpty()) throw PyRuntimeError("TypeError", "open() missing required argument: 'file'")
            val path = (args[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "expected str path")
            val mode = when {
                args.size >= 2 -> (args[1] as? PyStr)?.value ?: "r"
                kwargs.containsKey("mode") -> (kwargs["mode"] as? PyStr)?.value ?: "r"
                else -> "r"
            }
            val resolved = resolveWorkspaceFile(interp.workspaceDir, path)
            if (mode.contains('r') && !mode.contains('+') && !resolved.exists()) {
                throw PyRuntimeError("FileNotFoundError", "[Errno 2] No such file or directory: '$path'")
            }
            PyFileHandle(resolved, mode)
        }

        m["super"] = PyBuiltinFunction("super") { _, _, _ ->
            val cls = interp.currentMethodClass
            val self = interp.currentMethodSelf
            if (cls == null || self == null) {
                throw PyRuntimeError("RuntimeError", "super(): no arguments (must be called inside a class method)")
            }
            PySuper(cls, self)
        }

        return m
    }

    fun resolveWorkspaceFile(workspaceDir: File, rawPath: String): File {
        return try {
            com.example.data.WorkspacePaths.resolve(workspaceDir, rawPath)
        } catch (_: IllegalArgumentException) {
            throw PyRuntimeError("PermissionError", "Path is outside the workspace")
        }
    }

    private fun checkIsInstance(obj: PyValue, typeArg: PyValue, builtins: Map<String, PyValue>): Boolean {
        if (typeArg is PyTuple) {
            return typeArg.items.any { checkIsInstance(obj, it, builtins) }
        }
        if (typeArg is PyClass) {
            return obj is PyInstance && obj.pyClass.isSubclassOf(typeArg)
        }
        val targetName = when {
            typeArg === builtins["int"] -> "int"
            typeArg === builtins["float"] -> "float"
            typeArg === builtins["str"] -> "str"
            typeArg === builtins["bool"] -> "bool"
            typeArg === builtins["list"] -> "list"
            typeArg === builtins["tuple"] -> "tuple"
            typeArg === builtins["dict"] -> "dict"
            typeArg === builtins["set"] -> "set"
            else -> null
        } ?: return false

        return when (targetName) {
            "int" -> obj is PyInt || obj is PyBool
            "float" -> obj is PyFloat
            "str" -> obj is PyStr
            "bool" -> obj is PyBool
            "list" -> obj is PyList
            "tuple" -> obj is PyTuple
            "dict" -> obj is PyDict
            "set" -> obj is PySet
            else -> false
        }
    }

    private suspend fun extremeValue(
        interp: PyInterpreter,
        args: List<PyValue>,
        kwargs: Map<String, PyValue>,
        findMax: Boolean,
        line: Int
    ): PyValue {
        val items = when (args.size) {
            0 -> throw PyRuntimeError("TypeError", "expected at least 1 argument, got 0")
            1 -> interp.collectItems(args[0])
            else -> args
        }
        if (items.isEmpty()) {
            kwargs["default"]?.let { return it }
            throw PyRuntimeError("ValueError", "iterable argument is empty")
        }
        val keyFn = kwargs["key"]?.takeIf { it !is PyNone }
        var best = items[0]
        var bestKey = if (keyFn != null) interp.callValue(keyFn, listOf(best), emptyMap(), line) else best
        for (i in 1 until items.size) {
            val cur = items[i]
            val curKey = if (keyFn != null) interp.callValue(keyFn, listOf(cur), emptyMap(), line) else cur
            val cmp = interp.compareValues(curKey, bestKey)
            if ((findMax && cmp > 0) || (!findMax && cmp < 0)) {
                best = cur
                bestKey = curKey
            }
        }
        return best
    }

    suspend fun sortPyList(
        interp: PyInterpreter,
        items: MutableList<PyValue>,
        keyFn: PyValue?,
        reverse: Boolean,
        line: Int
    ) {
        val keyed = items.map { item ->
            val k = if (keyFn != null) interp.callValue(keyFn, listOf(item), emptyMap(), line) else item
            item to k
        }.toMutableList()
        keyed.sortWith { a, b ->
            val cmp = interp.compareValues(a.second, b.second)
            if (reverse) -cmp else cmp
        }
        for (i in items.indices) {
            items[i] = keyed[i].first
        }
    }

    fun getBuiltinModule(name: String, interp: PyInterpreter): PyModule? = when (name) {
        "math" -> createMathModule(interp)
        "random" -> createRandomModule(interp)
        "json" -> createJsonModule(interp)
        "re" -> createReModule(interp)
        "time" -> createTimeModule(interp)
        "datetime" -> createDatetimeModule(interp)
        "os" -> createOsModule(interp)
        "sys" -> createSysModule(interp)
        "collections" -> createCollectionsModule(interp)
        "itertools" -> createItertoolsModule(interp)
        "functools" -> createFunctoolsModule(interp)
        "statistics" -> createStatisticsModule(interp)
        "string" -> createStringModule()
        "csv" -> createCsvModule(interp)
        "numpy" -> PyNumpyModule.createNumpyModule(interp).first
        "numpy.linalg" -> linearAlgebra(interp)
        "numpy.fft" -> fourierModule(interp)
        "numpy.random" -> PyNumpyModule.createNumpyModule(interp).second
        "pandas" -> PyPandasModule.createPandasModule(interp)
        "matplotlib.animation" -> animationModule(interp)
        "matplotlib.pyplot" -> PyPlotModuleFactory.createPyplotModule(interp)
        "matplotlib" -> PyPlotModuleFactory.createMatplotlibRoot(
            interp,
            PyPlotModuleFactory.createPyplotModule(interp)
        )
        else -> null
    }

    private fun createMathModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("math")
        mod.attrs["pi"] = PyFloat(PI)
        mod.attrs["e"] = PyFloat(E)
        mod.attrs["tau"] = PyFloat(2.0 * PI)
        mod.attrs["inf"] = PyFloat(Double.POSITIVE_INFINITY)
        mod.attrs["nan"] = PyFloat(Double.NaN)
        fun fn1(n: String, op: (Double) -> Double) = PyBuiltinFunction(n) { a, _, _ ->
            requireArgCount(n, a, 1); PyFloat(op(interp.asDouble(a[0], n)))
        }
        mod.attrs["sqrt"] = fn1("sqrt", ::sqrt)
        mod.attrs["exp"] = fn1("exp", ::exp)
        mod.attrs["sin"] = fn1("sin", ::sin)
        mod.attrs["cos"] = fn1("cos", ::cos)
        mod.attrs["tan"] = fn1("tan", ::tan)
        mod.attrs["asin"] = fn1("asin", ::asin)
        mod.attrs["acos"] = fn1("acos", ::acos)
        mod.attrs["atan"] = fn1("atan", ::atan)
        mod.attrs["degrees"] = fn1("degrees") { Math.toDegrees(it) }
        mod.attrs["radians"] = fn1("radians") { Math.toRadians(it) }
        mod.attrs["fabs"] = fn1("fabs", ::abs)
        mod.attrs["log10"] = fn1("log10", ::log10)
        mod.attrs["log2"] = fn1("log2", ::log2)
        mod.attrs["log"] = PyBuiltinFunction("log") { a, _, _ ->
            when (a.size) {
                1 -> PyFloat(ln(interp.asDouble(a[0], "log")))
                2 -> PyFloat(ln(interp.asDouble(a[0], "log")) / ln(interp.asDouble(a[1], "log")))
                else -> throw PyRuntimeError("TypeError", "log expected 1 or 2 arguments")
            }
        }
        mod.attrs["pow"] = PyBuiltinFunction("pow") { a, _, _ ->
            requireArgCount("pow", a, 2)
            PyFloat(interp.asDouble(a[0], "pow").pow(interp.asDouble(a[1], "pow")))
        }
        mod.attrs["atan2"] = PyBuiltinFunction("atan2") { a, _, _ ->
            requireArgCount("atan2", a, 2)
            PyFloat(atan2(interp.asDouble(a[0], "atan2"), interp.asDouble(a[1], "atan2")))
        }
        mod.attrs["hypot"] = PyBuiltinFunction("hypot") { a, _, _ ->
            val sumSq = a.sumOf { val d = interp.asDouble(it, "hypot"); d * d }
            PyFloat(sqrt(sumSq))
        }
        mod.attrs["floor"] = PyBuiltinFunction("floor") { a, _, _ ->
            requireArgCount("floor", a, 1); PyInt(floor(interp.asDouble(a[0], "floor")).toLong())
        }
        mod.attrs["ceil"] = PyBuiltinFunction("ceil") { a, _, _ ->
            requireArgCount("ceil", a, 1); PyInt(ceil(interp.asDouble(a[0], "ceil")).toLong())
        }
        mod.attrs["trunc"] = PyBuiltinFunction("trunc") { a, _, _ ->
            requireArgCount("trunc", a, 1); PyInt(truncate(interp.asDouble(a[0], "trunc")).toLong())
        }
        mod.attrs["factorial"] = PyBuiltinFunction("factorial") { a, _, _ ->
            requireArgCount("factorial", a, 1)
            val n = interp.asLong(a[0], "factorial").toInt()
            if (n < 0) throw PyRuntimeError("ValueError", "factorial() not defined for negative values")
            var res = BigInteger.ONE
            for (i in 2..n) res = res.multiply(BigInteger.valueOf(i.toLong()))
            PyInt(res)
        }
        mod.attrs["gcd"] = PyBuiltinFunction("gcd") { a, _, _ ->
            var res = BigInteger.ZERO
            for (v in a) res = res.gcd(interp.asBigInt(v, "gcd"))
            PyInt(res)
        }
        mod.attrs["lcm"] = PyBuiltinFunction("lcm") { a, _, _ ->
            if (a.isEmpty()) return@PyBuiltinFunction PyInt(1)
            var res = interp.asBigInt(a[0], "lcm").abs()
            for (i in 1 until a.size) {
                val b = interp.asBigInt(a[i], "lcm").abs()
                res = if (res == BigInteger.ZERO || b == BigInteger.ZERO) BigInteger.ZERO
                else res.divide(res.gcd(b)).multiply(b)
            }
            PyInt(res)
        }
        mod.attrs["isnan"] = PyBuiltinFunction("isnan") { a, _, _ ->
            requireArgCount("isnan", a, 1); PyBool.of(interp.asDouble(a[0], "isnan").isNaN())
        }
        mod.attrs["isinf"] = PyBuiltinFunction("isinf") { a, _, _ ->
            requireArgCount("isinf", a, 1); PyBool.of(interp.asDouble(a[0], "isinf").isInfinite())
        }
        mod.attrs["isfinite"] = PyBuiltinFunction("isfinite") { a, _, _ ->
            requireArgCount("isfinite", a, 1); PyBool.of(interp.asDouble(a[0], "isfinite").isFinite())
        }
        mod.attrs["isclose"] = PyBuiltinFunction("isclose") { a, kwargs, _ ->
            if (a.size < 2) throw PyRuntimeError("TypeError", "isclose() takes at least 2 arguments")
            val x = interp.asDouble(a[0], "isclose")
            val y = interp.asDouble(a[1], "isclose")
            val relTol = kwargs["rel_tol"]?.let { interp.asDouble(it, "isclose") } ?: 1e-9
            val absTol = kwargs["abs_tol"]?.let { interp.asDouble(it, "isclose") } ?: 0.0
            PyBool.of(abs(x - y) <= max(relTol * max(abs(x), abs(y)), absTol))
        }
        return mod
    }

    private fun createRandomModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("random")
        var rng: Random = Random.Default
        mod.attrs["seed"] = PyBuiltinFunction("seed") { a, _, _ ->
            rng = if (a.isEmpty() || a[0] is PyNone) Random.Default else Random(a[0].pyHash())
            PyNone
        }
        mod.attrs["random"] = PyBuiltinFunction("random") { _, _, _ -> PyFloat(rng.nextDouble()) }
        mod.attrs["randint"] = PyBuiltinFunction("randint") { a, _, _ ->
            requireArgCount("randint", a, 2)
            val lo = interp.asLong(a[0], "randint")
            val hi = interp.asLong(a[1], "randint")
            if (lo > hi) throw PyRuntimeError("ValueError", "empty range for randint()")
            PyInt(rng.nextLong(lo, hi + 1))
        }
        mod.attrs["randrange"] = PyBuiltinFunction("randrange") { a, _, _ ->
            val (start, stop, step) = when (a.size) {
                1 -> Triple(0L, interp.asLong(a[0], "randrange"), 1L)
                2 -> Triple(interp.asLong(a[0], "randrange"), interp.asLong(a[1], "randrange"), 1L)
                3 -> Triple(interp.asLong(a[0], "randrange"), interp.asLong(a[1], "randrange"), interp.asLong(a[2], "randrange"))
                else -> throw PyRuntimeError("TypeError", "randrange expected 1 to 3 arguments")
            }
            val range = PyRange(start, stop, step)
            if (!range.isTruthy()) throw PyRuntimeError("ValueError", "empty range for randrange()")
            var index: BigInteger
            do { index = BigInteger(1, rng.nextBytes((range.count.bitLength() + 7) / 8))
                .and(BigInteger.ONE.shiftLeft(range.count.bitLength()) - BigInteger.ONE)
            } while (index >= range.count)
            range.at(index)
        }
        mod.attrs["uniform"] = PyBuiltinFunction("uniform") { a, _, _ ->
            requireArgCount("uniform", a, 2)
            val lo = interp.asDouble(a[0], "uniform")
            val hi = interp.asDouble(a[1], "uniform")
            PyFloat(lo + (hi - lo) * rng.nextDouble())
        }
        mod.attrs["choice"] = PyBuiltinFunction("choice") { a, _, _ ->
            requireArgCount("choice", a, 1)
            val list = interp.collectItems(a[0])
            if (list.isEmpty()) throw PyRuntimeError("IndexError", "Cannot choose from an empty sequence")
            list[rng.nextInt(list.size)]
        }
        mod.attrs["sample"] = PyBuiltinFunction("sample") { a, _, _ ->
            requireArgCount("sample", a, 2)
            val pop = interp.collectItems(a[0]).toMutableList()
            val k = interp.asLong(a[1], "sample").toInt()
            if (k < 0 || k > pop.size) throw PyRuntimeError("ValueError", "Sample larger than population or is negative")
            pop.shuffle(rng)
            PyList(pop.take(k).toMutableList())
        }
        mod.attrs["choices"] = PyBuiltinFunction("choices") { a, kwargs, _ ->
            if (a.isEmpty()) throw PyRuntimeError("TypeError", "choices() requires population")
            val pop = interp.collectItems(a[0])
            val k = kwargs["k"]?.let { interp.asLong(it, "choices").toInt() } ?: 1
            if (pop.isEmpty()) throw PyRuntimeError("IndexError", "Cannot choose from an empty sequence")
            PyList(MutableList(k) { pop[rng.nextInt(pop.size)] })
        }
        mod.attrs["shuffle"] = PyBuiltinFunction("shuffle") { a, _, _ ->
            requireArgCount("shuffle", a, 1)
            val lst = a[0] as? PyList ?: throw PyRuntimeError("TypeError", "shuffle() requires a list")
            lst.items.shuffle(rng)
            PyNone
        }
        return mod
    }

    private fun createJsonModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("json")
        mod.attrs["dumps"] = PyBuiltinFunction("dumps") { a, kwargs, _ ->
            requireArgCount("dumps", a, 1)
            val indent = (kwargs["indent"] as? PyInt)?.toInt()
            PyStr(toJson(a[0], indent, 0))
        }
        mod.attrs["loads"] = PyBuiltinFunction("loads") { a, _, _ ->
            requireArgCount("loads", a, 1)
            val s = (a[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "the JSON object must be str")
            JsonParser(s).parse()
        }
        return mod
    }

    private fun toJson(v: PyValue, indent: Int?, depth: Int): String = when (v) {
        is PyNone -> "null"
        is PyBool -> if (v.value) "true" else "false"
        is PyInt -> v.value.toString()
        is PyFloat -> if (v.value.isFinite()) v.toPyString() else "null"
        is PyStr -> buildString {
            append('"')
            for (c in v.value) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(c)
                }
            }
            append('"')
        }
        is PyList, is PyTuple -> {
            val items = if (v is PyList) v.items else (v as PyTuple).items
            if (items.isEmpty()) "[]"
            else if (indent == null) items.joinToString(", ", "[", "]") { toJson(it, null, 0) }
            else {
                val pad = " ".repeat((depth + 1) * indent)
                val closePad = " ".repeat(depth * indent)
                items.joinToString(",\n$pad", "[\n$pad", "\n$closePad]") { toJson(it, indent, depth + 1) }
            }
        }
        is PyDict -> {
            if (v.entries.isEmpty()) "{}"
            else if (indent == null) {
                v.entries.entries.joinToString(", ", "{", "}") { (k, val_) ->
                    "${toJson(PyStr(k.value.toPyString()), null, 0)}: ${toJson(val_, null, 0)}"
                }
            } else {
                val pad = " ".repeat((depth + 1) * indent)
                val closePad = " ".repeat(depth * indent)
                v.entries.entries.joinToString(",\n$pad", "{\n$pad", "\n$closePad}") { (k, val_) ->
                    "${toJson(PyStr(k.value.toPyString()), null, 0)}: ${toJson(val_, indent, depth + 1)}"
                }
            }
        }
        else -> throw PyRuntimeError("TypeError", "Object of type ${v.typeName} is not JSON serializable")
    }

    private fun createReModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("re")
        val matchClass = PyClass("Match", emptyList())
        fun makeMatchObj(mr: MatchResult): PyInstance {
            val inst = PyInstance(matchClass)
            inst.attrs["group"] = PyBuiltinFunction("group") { a, _, _ ->
                val idx = if (a.isEmpty()) 0 else interp.asLong(a[0], "group").toInt()
                if (idx < 0 || idx >= mr.groupValues.size) throw PyRuntimeError("IndexError", "no such group")
                PyStr(mr.groupValues[idx])
            }
            inst.attrs["groups"] = PyBuiltinFunction("groups") { _, _, _ ->
                PyTuple(mr.groupValues.drop(1).map { PyStr(it) })
            }
            inst.attrs["start"] = PyBuiltinFunction("start") { _, _, _ -> PyInt(mr.range.first.toLong()) }
            inst.attrs["end"] = PyBuiltinFunction("end") { _, _, _ -> PyInt((mr.range.last + 1).toLong()) }
            inst.attrs["span"] = PyBuiltinFunction("span") { _, _, _ ->
                PyTuple(listOf(PyInt(mr.range.first.toLong()), PyInt((mr.range.last + 1).toLong())))
            }
            return inst
        }

        mod.attrs["search"] = PyBuiltinFunction("search") { a, _, _ ->
            requireArgCount("search", a, 2)
            val pat = (a[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "pattern must be str")
            val text = (a[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "string must be str")
            val mr = Regex(pat).find(text)
            if (mr != null) makeMatchObj(mr) else PyNone
        }
        mod.attrs["match"] = PyBuiltinFunction("match") { a, _, _ ->
            requireArgCount("match", a, 2)
            val pat = (a[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "pattern must be str")
            val text = (a[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "string must be str")
            val mr = Regex(pat).matchAt(text, 0)
            if (mr != null) makeMatchObj(mr) else PyNone
        }
        mod.attrs["findall"] = PyBuiltinFunction("findall") { a, _, _ ->
            requireArgCount("findall", a, 2)
            val pat = (a[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "pattern must be str")
            val text = (a[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "string must be str")
            val matches = Regex(pat).findAll(text).map { mr ->
                if (mr.groupValues.size <= 1) PyStr(mr.value)
                else if (mr.groupValues.size == 2) PyStr(mr.groupValues[1])
                else PyTuple(mr.groupValues.drop(1).map { PyStr(it) })
            }.toMutableList()
            PyList(matches)
        }
        mod.attrs["sub"] = PyBuiltinFunction("sub") { a, _, _ ->
            if (a.size < 3) throw PyRuntimeError("TypeError", "sub() takes at least 3 arguments")
            val pat = (a[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "pattern must be str")
            val repl = (a[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "repl must be str")
            val text = (a[2] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "string must be str")
            PyStr(Regex(pat).replace(text, repl))
        }
        mod.attrs["split"] = PyBuiltinFunction("split") { a, _, _ ->
            requireArgCount("split", a, 2)
            val pat = (a[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "pattern must be str")
            val text = (a[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "string must be str")
            PyList(Regex(pat).split(text).map { PyStr(it) }.toMutableList())
        }
        return mod
    }

    private fun createTimeModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("time")
        mod.attrs["time"] = PyBuiltinFunction("time") { _, _, _ -> PyFloat(System.currentTimeMillis() / 1000.0) }
        mod.attrs["monotonic"] = PyBuiltinFunction("monotonic") { _, _, _ -> PyFloat(System.nanoTime() / 1_000_000_000.0) }
        mod.attrs["perf_counter"] = mod.attrs["monotonic"]!!
        mod.attrs["sleep"] = PyBuiltinFunction("sleep") { a, _, _ ->
            requireArgCount("sleep", a, 1)
            val secs = interp.asDouble(a[0], "sleep")
            if (secs > 0) delay((secs * 1000.0).toLong())
            PyNone
        }
        mod.attrs["strftime"] = PyBuiltinFunction("strftime") { a, _, _ ->
            val fmt = if (a.isNotEmpty()) (a[0] as? PyStr)?.value ?: "%Y-%m-%d %H:%M:%S" else "%Y-%m-%d %H:%M:%S"
            PyStr(formatPythonDate(fmt, Date()))
        }
        return mod
    }

    private fun createDatetimeModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("datetime")
        val dtClass = PyClass("datetime", emptyList())
        fun makeDt(cal: Calendar): PyInstance {
            val inst = PyInstance(dtClass)
            inst.attrs["year"] = PyInt(cal.get(Calendar.YEAR))
            inst.attrs["month"] = PyInt(cal.get(Calendar.MONTH) + 1)
            inst.attrs["day"] = PyInt(cal.get(Calendar.DAY_OF_MONTH))
            inst.attrs["hour"] = PyInt(cal.get(Calendar.HOUR_OF_DAY))
            inst.attrs["minute"] = PyInt(cal.get(Calendar.MINUTE))
            inst.attrs["second"] = PyInt(cal.get(Calendar.SECOND))
            inst.attrs["strftime"] = PyBuiltinFunction("strftime") { a, _, _ ->
                requireArgCount("strftime", a, 1)
                val fmt = (a[0] as? PyStr)?.value ?: "%Y-%m-%d %H:%M:%S"
                PyStr(formatPythonDate(fmt, cal.time))
            }
            inst.attrs["isoformat"] = PyBuiltinFunction("isoformat") { _, _, _ ->
                PyStr(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(cal.time))
            }
            inst.attrs["__str__"] = PyBuiltinFunction("__str__") { _, _, _ ->
                PyStr(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(cal.time))
            }
            return inst
        }
        dtClass.attrs["now"] = PyBuiltinFunction("now") { _, _, _ -> makeDt(Calendar.getInstance()) }
        dtClass.attrs["today"] = dtClass.attrs["now"]!!
        mod.attrs["datetime"] = dtClass
        mod.attrs["date"] = dtClass
        return mod
    }

    private fun formatPythonDate(pyFmt: String, date: Date): String {
        val sb = StringBuilder()
        val literal = StringBuilder()
        fun flushLiteral() {
            if (literal.isNotEmpty()) {
                sb.append('\'').append(literal.toString().replace("'", "''")).append('\'')
                literal.clear()
            }
        }
        var i = 0
        while (i < pyFmt.length) {
            if (pyFmt[i] == '%' && i + 1 < pyFmt.length) {
                val token = when (pyFmt[i + 1]) {
                    'Y' -> "yyyy"
                    'm' -> "MM"
                    'd' -> "dd"
                    'H' -> "HH"
                    'M' -> "mm"
                    'S' -> "ss"
                    'A' -> "EEEE"
                    'a' -> "EEE"
                    'B' -> "MMMM"
                    'b' -> "MMM"
                    '%' -> null
                    else -> {
                        literal.append(pyFmt[i]).append(pyFmt[i + 1])
                        i += 2
                        continue
                    }
                }
                if (token == null) {
                    literal.append('%')
                } else {
                    flushLiteral()
                    sb.append(token)
                }
                i += 2
            } else {
                literal.append(pyFmt[i++])
            }
        }
        flushLiteral()
        return if (sb.isEmpty()) "" else SimpleDateFormat(sb.toString(), Locale.US).format(date)
    }

    private fun createOsModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("os")
        mod.attrs["name"] = PyStr("posix")
        mod.attrs["sep"] = PyStr("/")
        mod.attrs["getcwd"] = PyBuiltinFunction("getcwd") { _, _, _ -> PyStr("/workspace") }
        mod.attrs["listdir"] = PyBuiltinFunction("listdir") { a, _, _ ->
            val dir = if (a.isEmpty()) interp.workspaceDir else resolveWorkspaceFile(interp.workspaceDir, (a[0] as? PyStr)?.value ?: ".")
            val names = dir.listFiles()?.map { PyStr(it.name) }?.sortedBy { it.value } ?: emptyList()
            PyList(names.toMutableList())
        }
        mod.attrs["mkdir"] = PyBuiltinFunction("mkdir") { a, _, _ ->
            requireArgCount("mkdir", a, 1)
            val dir = resolveWorkspaceFile(interp.workspaceDir, (a[0] as? PyStr)?.value ?: "")
            dir.mkdirs()
            PyNone
        }
        mod.attrs["makedirs"] = mod.attrs["mkdir"]!!
        mod.attrs["remove"] = PyBuiltinFunction("remove") { a, _, _ ->
            requireArgCount("remove", a, 1)
            val f = resolveWorkspaceFile(interp.workspaceDir, (a[0] as? PyStr)?.value ?: "")
            if (!f.exists()) throw PyRuntimeError("FileNotFoundError", "No such file: '${f.name}'")
            f.delete()
            PyNone
        }

        val pathMod = PyModule("os.path")
        pathMod.attrs["join"] = PyBuiltinFunction("join") { a, _, _ ->
            PyStr(a.joinToString("/") { (it as? PyStr)?.value ?: it.toPyString() }.replace("//", "/"))
        }
        pathMod.attrs["exists"] = PyBuiltinFunction("exists") { a, _, _ ->
            requireArgCount("exists", a, 1)
            PyBool.of(resolveWorkspaceFile(interp.workspaceDir, (a[0] as? PyStr)?.value ?: "").exists())
        }
        pathMod.attrs["isfile"] = PyBuiltinFunction("isfile") { a, _, _ ->
            requireArgCount("isfile", a, 1)
            PyBool.of(resolveWorkspaceFile(interp.workspaceDir, (a[0] as? PyStr)?.value ?: "").isFile)
        }
        pathMod.attrs["isdir"] = PyBuiltinFunction("isdir") { a, _, _ ->
            requireArgCount("isdir", a, 1)
            PyBool.of(resolveWorkspaceFile(interp.workspaceDir, (a[0] as? PyStr)?.value ?: "").isDirectory)
        }
        pathMod.attrs["basename"] = PyBuiltinFunction("basename") { a, _, _ ->
            requireArgCount("basename", a, 1)
            PyStr(File((a[0] as? PyStr)?.value ?: "").name)
        }
        pathMod.attrs["dirname"] = PyBuiltinFunction("dirname") { a, _, _ ->
            requireArgCount("dirname", a, 1)
            PyStr(File((a[0] as? PyStr)?.value ?: "").parent ?: "")
        }
        mod.attrs["path"] = pathMod
        return mod
    }

    private fun createSysModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("sys")
        mod.attrs["version"] = PyStr("3.12 (PyPocket Kotlin Engine)")
        mod.attrs["platform"] = PyStr("android")
        mod.attrs["maxsize"] = PyInt(Long.MAX_VALUE)
        mod.attrs["argv"] = PyList(mutableListOf(PyStr(interp.scriptName)))
        mod.attrs["exit"] = PyBuiltinFunction("exit") { a, _, _ ->
            val msg = if (a.isNotEmpty()) a[0].toPyString() else "0"
            throw PyRuntimeError("SystemExit", msg)
        }
        return mod
    }

    private fun createCollectionsModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("collections")
        mod.attrs["Counter"] = PyBuiltinFunction("Counter") { a, _, _ ->
            val d = PyDict()
            if (a.isNotEmpty()) {
                for (item in interp.collectItems(a[0])) {
                    val k = PyKey(item)
                    val cur = (d.entries[k] as? PyInt)?.value ?: BigInteger.ZERO
                    d.entries[k] = PyInt(cur.add(BigInteger.ONE))
                }
            }
            d.attrsPutMostCommon(d)
            d
        }
        mod.attrs["defaultdict"] = PyBuiltinFunction("defaultdict") { a, _, _ ->
            val factory = if (a.isNotEmpty()) a[0] else null
            PyDict(defaultFactory = factory)
        }
        return mod
    }

    private fun PyDict.attrsPutMostCommon(dict: PyDict) {
        // Counter helper handled directly in PyInterpreter method dispatch if needed
    }

    private fun createItertoolsModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("itertools")
        mod.attrs["chain"] = PyBuiltinFunction("chain") { a, _, _ ->
            val out = mutableListOf<PyValue>()
            for (it in a) out.addAll(interp.collectItems(it))
            PyList(out)
        }
        mod.attrs["repeat"] = PyBuiltinFunction("repeat") { a, _, _ ->
            if (a.size != 2) throw PyRuntimeError("TypeError", "repeat() requires element and times")
            val count = interp.asBigInt(a[1], "repeat").max(BigInteger.ZERO)
            PyGenerator {
                var remaining = count
                while (remaining.signum() > 0) {
                    emit(a[0])
                    remaining -= BigInteger.ONE
                }
            }
        }
        mod.attrs["accumulate"] = PyBuiltinFunction("accumulate") { a, kwargs, line ->
            if (a.isEmpty()) throw PyRuntimeError("TypeError", "accumulate() requires iterable")
            val items = interp.collectItems(a[0])
            if (items.isEmpty()) return@PyBuiltinFunction PyList()
            val fn = if (a.size >= 2) a[1] else kwargs["func"]
            val out = mutableListOf(items[0])
            var acc = items[0]
            for (i in 1 until items.size) {
                acc = if (fn != null) interp.callValue(fn, listOf(acc, items[i]), emptyMap(), line)
                else interp.binaryAdd(acc, items[i])
                out.add(acc)
            }
            PyList(out)
        }
        mod.attrs["permutations"] = PyBuiltinFunction("permutations") { a, _, _ ->
            if (a.isEmpty()) throw PyRuntimeError("TypeError", "permutations() requires iterable")
            val items = interp.collectItems(a[0])
            val r = if (a.size >= 2) interp.asLong(a[1], "permutations").toInt() else items.size
            val results = mutableListOf<PyValue>()
            fun permute(cur: MutableList<PyValue>, used: BooleanArray) {
                if (cur.size == r) {
                    results.add(PyTuple(cur.toList()))
                    return
                }
                for (i in items.indices) {
                    if (!used[i]) {
                        used[i] = true
                        cur.add(items[i])
                        permute(cur, used)
                        cur.removeAt(cur.lastIndex)
                        used[i] = false
                    }
                }
            }
            if (r in 0..items.size) permute(mutableListOf(), BooleanArray(items.size))
            PyList(results)
        }
        mod.attrs["combinations"] = PyBuiltinFunction("combinations") { a, _, _ ->
            requireArgCount("combinations", a, 2)
            val items = interp.collectItems(a[0])
            val r = interp.asLong(a[1], "combinations").toInt()
            val results = mutableListOf<PyValue>()
            fun combine(start: Int, cur: MutableList<PyValue>) {
                if (cur.size == r) {
                    results.add(PyTuple(cur.toList()))
                    return
                }
                for (i in start until items.size) {
                    cur.add(items[i])
                    combine(i + 1, cur)
                    cur.removeAt(cur.lastIndex)
                }
            }
            if (r in 0..items.size) combine(0, mutableListOf())
            PyList(results)
        }
        mod.attrs["product"] = PyBuiltinFunction("product") { a, _, _ ->
            val lists = a.map { interp.collectItems(it) }
            var acc = listOf(emptyList<PyValue>())
            for (lst in lists) {
                acc = acc.flatMap { prefix -> lst.map { elem -> prefix + elem } }
            }
            PyList(acc.map { PyTuple(it) }.toMutableList())
        }
        return mod
    }

    private fun createFunctoolsModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("functools")
        mod.attrs["reduce"] = PyBuiltinFunction("reduce") { a, _, line ->
            if (a.size < 2 || a.size > 3) throw PyRuntimeError("TypeError", "reduce() takes 2 or 3 arguments")
            val fn = a[0]
            val next = interp.iteratorFor(a[1])
            var acc = a.getOrNull(2) ?: next()
                ?: throw PyRuntimeError("TypeError", "reduce() of empty iterable with no initial value")
            while (true) {
                val item = next() ?: break
                acc = interp.callValue(fn, listOf(acc, item), emptyMap(), line)
            }
            acc
        }
        return mod
    }

    private fun createStatisticsModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("statistics")
        mod.attrs["mean"] = PyBuiltinFunction("mean") { a, _, _ ->
            requireArgCount("mean", a, 1)
            val nums = interp.collectItems(a[0]).map { interp.asDouble(it, "mean") }
            if (nums.isEmpty()) throw PyRuntimeError("ValueError", "mean requires at least one data point")
            PyFloat(nums.average())
        }
        mod.attrs["median"] = PyBuiltinFunction("median") { a, _, _ ->
            requireArgCount("median", a, 1)
            val nums = interp.collectItems(a[0]).map { interp.asDouble(it, "median") }.sorted()
            if (nums.isEmpty()) throw PyRuntimeError("ValueError", "no median for empty data")
            val mid = nums.size / 2
            PyFloat(if (nums.size % 2 == 1) nums[mid] else (nums[mid - 1] + nums[mid]) / 2.0)
        }
        mod.attrs["stdev"] = PyBuiltinFunction("stdev") { a, _, _ ->
            requireArgCount("stdev", a, 1)
            val nums = interp.collectItems(a[0]).map { interp.asDouble(it, "stdev") }
            if (nums.size < 2) throw PyRuntimeError("ValueError", "stdev requires at least two data points")
            val m = nums.average()
            PyFloat(sqrt(nums.sumOf { (it - m) * (it - m) } / (nums.size - 1)))
        }
        mod.attrs["pstdev"] = PyBuiltinFunction("pstdev") { a, _, _ ->
            requireArgCount("pstdev", a, 1)
            val nums = interp.collectItems(a[0]).map { interp.asDouble(it, "pstdev") }
            if (nums.isEmpty()) throw PyRuntimeError("ValueError", "pstdev requires at least one data point")
            val m = nums.average()
            PyFloat(sqrt(nums.sumOf { (it - m) * (it - m) } / nums.size))
        }
        return mod
    }

    private fun createStringModule(): PyModule {
        val mod = PyModule("string")
        mod.attrs["ascii_lowercase"] = PyStr("abcdefghijklmnopqrstuvwxyz")
        mod.attrs["ascii_uppercase"] = PyStr("ABCDEFGHIJKLMNOPQRSTUVWXYZ")
        mod.attrs["ascii_letters"] = PyStr("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ")
        mod.attrs["digits"] = PyStr("0123456789")
        mod.attrs["hexdigits"] = PyStr("0123456789abcdefABCDEF")
        mod.attrs["punctuation"] = PyStr("!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~")
        mod.attrs["whitespace"] = PyStr(" \t\n\r")
        return mod
    }

    private fun createCsvModule(interp: PyInterpreter): PyModule {
        val mod = PyModule("csv")
        mod.attrs["reader"] = PyBuiltinFunction("reader") { a, kwargs, _ ->
            requireArgCount("reader", a, 1)
            val delim = ((kwargs["delimiter"] as? PyStr)?.value ?: ",").firstOrNull() ?: ','
            val lines = when (val src = a[0]) {
                is PyFileHandle -> src.readLines()
                else -> interp.collectItems(src).map { interp.pyStr(it) }
            }
            val rows: MutableList<PyValue> = lines.filter { it.isNotBlank() }.map { line ->
                PyList(parseCsvLine(line.trimEnd('\r', '\n'), delim).map { PyStr(it) }.toMutableList())
            }.toMutableList()
            PyList(rows)
        }
        return mod
    }

    private fun parseCsvLine(line: String, delim: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (inQuotes) {
                if (c == '"' && i + 1 < line.length && line[i + 1] == '"') {
                    cur.append('"'); i++
                } else if (c == '"') {
                    inQuotes = false
                } else {
                    cur.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    delim -> { out.add(cur.toString()); cur.clear() }
                    else -> cur.append(c)
                }
            }
            i++
        }
        out.add(cur.toString())
        return out
    }

    private fun requireArgCount(name: String, args: List<PyValue>, count: Int) {
        if (args.size != count) {
            throw PyRuntimeError("TypeError", "$name() takes exactly $count argument(s) (${args.size} given)")
        }
    }
}

private class JsonParser(private val src: String) {
    private var i = 0

    fun parse(): PyValue {
        skipWs()
        val v = parseVal()
        skipWs()
        if (i < src.length) throw PyRuntimeError("ValueError", "Extra data in JSON at pos $i")
        return v
    }

    private fun skipWs() {
        while (i < src.length && src[i].isWhitespace()) i++
    }

    private fun parseVal(): PyValue {
        skipWs()
        if (i >= src.length) throw PyRuntimeError("ValueError", "Unexpected end of JSON")
        return when (src[i]) {
            '{' -> parseObj()
            '[' -> parseArr()
            '"' -> PyStr(parseStr())
            't' -> { expectLit("true"); PyBool.TRUE }
            'f' -> { expectLit("false"); PyBool.FALSE }
            'n' -> { expectLit("null"); PyNone }
            '-', in '0'..'9' -> parseNum()
            else -> throw PyRuntimeError("ValueError", "Invalid JSON token '${src[i]}'")
        }
    }

    private fun expectLit(lit: String) {
        if (!src.startsWith(lit, i)) throw PyRuntimeError("ValueError", "Invalid JSON literal")
        i += lit.length
    }

    private fun parseStr(): String {
        i++ // '"'
        val sb = StringBuilder()
        while (i < src.length && src[i] != '"') {
            val c = src[i++]
            if (c == '\\' && i < src.length) {
                when (val esc = src[i++]) {
                    '"', '\\', '/' -> sb.append(esc)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> {
                        val hex = src.substring(i, min(i + 4, src.length))
                        sb.append(hex.toInt(16).toChar())
                        i += 4
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(c)
            }
        }
        if (i >= src.length) throw PyRuntimeError("ValueError", "Unterminated JSON string")
        i++
        return sb.toString()
    }

    private fun parseNum(): PyValue {
        val start = i
        var isFloat = false
        if (src[i] == '-') i++
        while (i < src.length && src[i].isDigit()) i++
        if (i < src.length && src[i] == '.') {
            isFloat = true; i++
            while (i < src.length && src[i].isDigit()) i++
        }
        if (i < src.length && (src[i] == 'e' || src[i] == 'E')) {
            isFloat = true; i++
            if (i < src.length && (src[i] == '+' || src[i] == '-')) i++
            while (i < src.length && src[i].isDigit()) i++
        }
        val numStr = src.substring(start, i)
        return if (isFloat) PyFloat(numStr.toDouble()) else PyInt(BigInteger(numStr))
    }

    private fun parseArr(): PyList {
        i++ // '['
        skipWs()
        val list = mutableListOf<PyValue>()
        if (i < src.length && src[i] == ']') { i++; return PyList(list) }
        while (true) {
            list.add(parseVal())
            skipWs()
            if (i < src.length && src[i] == ',') { i++; continue }
            if (i < src.length && src[i] == ']') { i++; break }
            throw PyRuntimeError("ValueError", "Expected ',' or ']' in JSON array")
        }
        return PyList(list)
    }

    private fun parseObj(): PyDict {
        i++ // '{'
        skipWs()
        val dict = PyDict()
        if (i < src.length && src[i] == '}') { i++; return dict }
        while (true) {
            skipWs()
            if (i >= src.length || src[i] != '"') throw PyRuntimeError("ValueError", "Expected string key in JSON object")
            val key = parseStr()
            skipWs()
            if (i >= src.length || src[i] != ':') throw PyRuntimeError("ValueError", "Expected ':' in JSON object")
            i++
            dict.entries[PyKey(PyStr(key))] = parseVal()
            skipWs()
            if (i < src.length && src[i] == ',') { i++; continue }
            if (i < src.length && src[i] == '}') { i++; break }
            throw PyRuntimeError("ValueError", "Expected ',' or '}' in JSON object")
        }
        return dict
    }
}
