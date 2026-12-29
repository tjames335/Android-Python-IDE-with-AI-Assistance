package com.example.python

import java.io.File
import kotlin.coroutines.*
import java.math.BigInteger
import java.util.Locale
import kotlin.math.abs

sealed class PyValue {
    open val typeName: String get() = "object"
    open fun isTruthy(): Boolean = true
    open fun toPyString(): String = toPyRepr()
    open fun toPyRepr(): String = "<$typeName object>"
    open fun pyEquals(other: PyValue): Boolean = this === other
    open fun pyHash(): Int = System.identityHashCode(this)
}

object PyNone : PyValue() {
    override val typeName = "NoneType"
    override fun isTruthy() = false
    override fun toPyString() = "None"
    override fun toPyRepr() = "None"
    override fun pyEquals(other: PyValue) = other is PyNone
    override fun pyHash() = 0
}

class PyBool private constructor(val value: Boolean) : PyValue() {
    override val typeName = "bool"
    override fun isTruthy() = value
    override fun toPyString() = if (value) "True" else "False"
    override fun toPyRepr() = toPyString()
    override fun pyEquals(other: PyValue): Boolean = when (other) {
        is PyBool -> value == other.value
        is PyInt -> (if (value) BigInteger.ONE else BigInteger.ZERO) == other.value
        is PyFloat -> (if (value) 1.0 else 0.0) == other.value
        else -> false
    }
    override fun pyHash() = if (value) 1 else 0

    companion object {
        val TRUE = PyBool(true)
        val FALSE = PyBool(false)
        fun of(b: Boolean): PyBool = if (b) TRUE else FALSE
    }
}

class PyInt(val value: BigInteger) : PyValue() {
    constructor(v: Long) : this(BigInteger.valueOf(v))
    constructor(v: Int) : this(BigInteger.valueOf(v.toLong()))

    override val typeName = "int"
    override fun isTruthy() = value != BigInteger.ZERO
    override fun toPyString() = value.toString()
    override fun toPyRepr() = value.toString()
    override fun pyEquals(other: PyValue): Boolean = when (other) {
        is PyInt -> value == other.value
        is PyBool -> value == (if (other.value) BigInteger.ONE else BigInteger.ZERO)
        is PyFloat -> other.pyEquals(this)
        else -> false
    }
    override fun pyHash(): Int = value.hashCode()
    fun toLong(): Long = value.toLong()
    fun toInt(): Int = value.toInt()
    fun toDouble(): Double = value.toDouble()
}

class PyFloat(val value: Double) : PyValue() {
    override val typeName = "float"
    override fun isTruthy() = value != 0.0
    override fun toPyString(): String {
        if (value.isNaN()) return "nan"
        if (value.isInfinite()) return if (value > 0) "inf" else "-inf"
        val text = value.toString()
        return if (text.contains('.') || text.contains('e', ignoreCase = true)) {
            text.replace("E", "e")
        } else {
            "$text.0"
        }
    }
    override fun toPyRepr() = toPyString()
    override fun pyEquals(other: PyValue): Boolean = when (other) {
        is PyFloat -> value == other.value
        is PyInt -> integralValue() == other.value
        is PyBool -> value == (if (other.value) 1.0 else 0.0)
        else -> false
    }
    private fun integralValue(): BigInteger? =
        if (value.isFinite() && value % 1.0 == 0.0) java.math.BigDecimal(value).toBigInteger() else null

    override fun pyHash(): Int = integralValue()?.hashCode() ?: value.hashCode()
}

class PyStr(val value: String) : PyValue() {
    override val typeName = "str"
    val length get() = value.codePointCount(0, value.length)
    fun characters(): List<String> = buildList {
        var offset = 0
        while (offset < value.length) {
            val end = value.offsetByCodePoints(offset, 1)
            add(value.substring(offset, end))
            offset = end
        }
    }
    override fun isTruthy() = value.isNotEmpty()
    override fun toPyString() = value
    override fun toPyRepr(): String {
        val sb = StringBuilder()
        val quote = if (value.contains('\'') && !value.contains('"')) '"' else '\''
        sb.append(quote)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                quote -> sb.append('\\').append(quote)
                else -> sb.append(ch)
            }
        }
        sb.append(quote)
        return sb.toString()
    }
    override fun pyEquals(other: PyValue) = other is PyStr && value == other.value
    override fun pyHash() = value.hashCode()
}

open class PyList(val items: MutableList<PyValue> = mutableListOf()) : PyValue() {
    override val typeName: String = "list"
    override fun isTruthy() = items.isNotEmpty()
    override fun toPyString() = toPyRepr()
    override fun toPyRepr(): String = items.joinToString(", ", "[", "]") { it.toPyRepr() }
    override fun pyEquals(other: PyValue): Boolean {
        if (other !is PyList || items.size != other.items.size) return false
        for (i in items.indices) {
            if (!items[i].pyEquals(other.items[i])) return false
        }
        return true
    }
}

class PyTuple(val items: List<PyValue>) : PyValue() {
    override val typeName = "tuple"
    override fun isTruthy() = items.isNotEmpty()
    override fun toPyString() = toPyRepr()
    override fun toPyRepr(): String = when (items.size) {
        0 -> "()"
        1 -> "(${items[0].toPyRepr()},)"
        else -> items.joinToString(", ", "(", ")") { it.toPyRepr() }
    }
    override fun pyEquals(other: PyValue): Boolean {
        if (other !is PyTuple || items.size != other.items.size) return false
        for (i in items.indices) {
            if (!items[i].pyEquals(other.items[i])) return false
        }
        return true
    }
    override fun pyHash(): Int = items.fold(1) { acc, v -> 31 * acc + v.pyHash() }
}

class PyKey(val value: PyValue) {
    override fun equals(other: Any?): Boolean = other is PyKey && value.pyEquals(other.value)
    override fun hashCode(): Int = value.pyHash()
}

class PyDict(
    val entries: LinkedHashMap<PyKey, PyValue> = LinkedHashMap(),
    val defaultFactory: PyValue? = null
) : PyValue() {
    override val typeName = "dict"
    override fun isTruthy() = entries.isNotEmpty()
    override fun toPyString() = toPyRepr()
    override fun toPyRepr(): String =
        entries.entries.joinToString(", ", "{", "}") { (k, v) ->
            "${k.value.toPyRepr()}: ${v.toPyRepr()}"
        }
    override fun pyEquals(other: PyValue): Boolean {
        if (other !is PyDict || entries.size != other.entries.size) return false
        return entries.all { (k, v) ->
            val ov = other.entries[k] ?: return@all false
            v.pyEquals(ov)
        }
    }
}

class PySet(val items: LinkedHashSet<PyKey> = LinkedHashSet()) : PyValue() {
    override val typeName = "set"
    override fun isTruthy() = items.isNotEmpty()
    override fun toPyString() = toPyRepr()
    override fun toPyRepr(): String =
        if (items.isEmpty()) "set()"
        else items.joinToString(", ", "{", "}") { it.value.toPyRepr() }
    override fun pyEquals(other: PyValue): Boolean {
        if (other !is PySet || items.size != other.items.size) return false
        return items.all { other.items.contains(it) }
    }
}

class PyRange(val start: BigInteger, val stop: BigInteger, val step: BigInteger) : PyValue() {
    constructor(start: Long, stop: Long, step: Long) : this(start.toBigInteger(), stop.toBigInteger(), step.toBigInteger())
    override val typeName = "range"
    init { if (step.signum() == 0) throw PyRuntimeError("ValueError", "range step cannot be zero") }
    val count: BigInteger = if (stop.compareTo(start) != step.signum()) BigInteger.ZERO
        else (stop - start).abs().subtract(BigInteger.ONE).divide(step.abs()).add(BigInteger.ONE)

    fun at(index: BigInteger): PyInt {
        val i = if (index.signum() < 0) count + index else index
        if (i.signum() < 0 || i >= count) throw PyRuntimeError("IndexError", "range index out of range")
        return PyInt(start + step * i)
    }

    override fun isTruthy() = count.signum() > 0
    override fun toPyString() = toPyRepr()
    override fun toPyRepr() = if (step == BigInteger.ONE) "range($start, $stop)" else "range($start, $stop, $step)"
    fun toSequence(): Sequence<BigInteger> = generateSequence(start) { it + step }
        .takeWhile { stop.compareTo(it) == step.signum() }
}

class PySlice(val start: Long?, val stop: Long?, val step: Long?) : PyValue() {
    override val typeName = "slice"
    override fun toPyRepr() = "slice(${start ?: "None"}, ${stop ?: "None"}, ${step ?: "None"})"
}

/** A suspended Python frame. Pulling a value resumes execution only up to the next yield. */
class PyGenerator(private val body: suspend PyGenerator.() -> Unit) : PyValue() {
    override val typeName = "generator"
    override fun toPyRepr() = "<generator object>"
    private var started = false
    private var consumer: Continuation<PyValue?>? = null
    private var producer: Continuation<Unit>? = null

    // Only cancellation follows the current pull. A suspended frame must never
    // cache a previous command's event loop or mutable thread context elements.
    private val pullContext = object : CoroutineContext {
        private val current: CoroutineContext
            get() = consumer?.context?.get(kotlinx.coroutines.Job) ?: EmptyCoroutineContext
        override fun <E : CoroutineContext.Element> get(key: CoroutineContext.Key<E>): E? = current[key]
        override fun <R> fold(initial: R, operation: (R, CoroutineContext.Element) -> R) =
            current.fold(initial, operation)
        override fun minusKey(key: CoroutineContext.Key<*>) = current.minusKey(key)
        override fun plus(context: CoroutineContext) = current + context
    }

    suspend fun emit(value: PyValue) = suspendCoroutine<Unit> { frame ->
        producer = frame
        complete(Result.success(value))
    }

    private fun complete(result: Result<PyValue?>) {
        val caller = checkNotNull(consumer)
        consumer = null
        caller.resumeWith(result)
    }

    suspend fun next(): PyValue? {
        if (consumer != null) throw PyRuntimeError("ValueError", "generator already executing")
        val frame = producer
        if (started && frame == null) return null
        return suspendCoroutine { caller ->
            consumer = caller
            producer = null
            if (frame != null) frame.resume(Unit)
            else {
                started = true
                body.startCoroutine(this, object : Continuation<Unit> {
                    override val context = pullContext
                    override fun resumeWith(result: Result<Unit>) = complete(result.map { null })
                })
            }
        }
    }
}

private fun List<Stmt>.containsYield(): Boolean = any { stmt ->
    when (stmt) {
        is YieldStmt -> true
        is IfStmt -> stmt.branches.any { it.body.containsYield() } || stmt.elseBody.containsYield()
        is ForStmt -> stmt.body.containsYield() || stmt.elseBody.containsYield()
        is WhileStmt -> stmt.body.containsYield() || stmt.elseBody.containsYield()
        is WithStmt -> stmt.body.containsYield()
        is TryStmt -> stmt.tryBody.containsYield() || stmt.handlers.any { it.body.containsYield() } ||
            stmt.elseBody.containsYield() || stmt.finallyBody.containsYield()
        else -> false // Nested declarations own their yields.
    }
}

class PyFunction(
    val name: String,
    val params: List<PyParam>,
    val body: List<Stmt>,
    val closure: PyEnv,
    val isLambda: Boolean = false
) : PyValue() {
    internal val bindings = FunctionBindings(params, body)
    val isGenerator = body.containsYield()
    override val typeName = "function"
    override fun toPyRepr() = "<function $name>"
}

data class PyParam(
    val name: String,
    val defaultValue: PyValue? = null,
    val isVarArg: Boolean = false,
    val isKwArg: Boolean = false
)

class PyBuiltinFunction(
    val name: String,
    val fn: suspend (args: List<PyValue>, kwargs: Map<String, PyValue>, callLine: Int) -> PyValue
) : PyValue() {
    override val typeName = "builtin_function_or_method"
    override fun toPyRepr() = "<built-in function $name>"
}

class PyBoundMethod(val receiver: PyValue, val method: PyValue, val ownerClass: PyClass? = null) : PyValue() {
    override val typeName = "method"
    override fun toPyRepr() = "<bound method of ${receiver.typeName}>"
}

class PyClass(
    val name: String,
    val bases: List<PyClass>,
    val attrs: MutableMap<String, PyValue> = LinkedHashMap()
) : PyValue() {
    override val typeName = "type"
    override fun toPyRepr() = "<class '$name'>"

    fun lookupAttr(attrName: String): PyValue? = lookupAttrWithOwner(attrName)?.second

    fun lookupAttrWithOwner(attrName: String): Pair<PyClass, PyValue>? {
        attrs[attrName]?.let { return this to it }
        for (base in bases) {
            base.lookupAttrWithOwner(attrName)?.let { return it }
        }
        return null
    }

    fun isSubclassOf(target: PyClass): Boolean {
        if (this === target) return true
        return bases.any { it.isSubclassOf(target) }
    }
}

class PyInstance(
    val pyClass: PyClass,
    val attrs: MutableMap<String, PyValue> = LinkedHashMap()
) : PyValue() {
    override val typeName get() = pyClass.name
    override fun toPyRepr() = "<${pyClass.name} object>"
    override fun toPyString() = toPyRepr()
}

class PySuper(val pyClass: PyClass, val instance: PyInstance) : PyValue() {
    override val typeName = "super"
    override fun toPyRepr() = "<super: <class '${pyClass.name}'>>"
}

class PyModule(
    val name: String,
    val attrs: MutableMap<String, PyValue> = LinkedHashMap()
) : PyValue() {
    override val typeName = "module"
    override fun toPyRepr() = "<module '$name'>"
}

class PyFileHandle(
    val file: File,
    val mode: String
) : PyValue() {
    override val typeName = "TextIOWrapper"
    var closed = false
    private var position = 0L // UTF-8 byte offset, independent of reader buffering
    private val readable = 'r' in mode || '+' in mode
    private val writable = 'r' !in mode || '+' in mode

    init {
        if (mode.count { it in "rwax" } != 1 || mode.any { it !in "rwax+bt" } ||
            mode.toSet().size != mode.length || ('b' in mode && 't' in mode))
            throw PyRuntimeError("ValueError", "invalid mode: '$mode'")
        try {
            if (file.isDirectory) throw PyRuntimeError("IsADirectoryError", file.name)
            if ('r' in mode && !file.exists()) throw PyRuntimeError("FileNotFoundError", file.name)
            if ('r' !in mode) file.parentFile?.mkdirs()
            when {
                'w' in mode -> file.writeText("")
                'x' in mode && !file.createNewFile() -> throw PyRuntimeError("FileExistsError", file.name)
                'a' in mode -> { file.createNewFile(); position = file.length() }
            }
        } catch (e: java.io.IOException) {
            throw PyRuntimeError("OSError", e.message.orEmpty())
        }
    }

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (e: java.nio.charset.CharacterCodingException) {
        throw PyRuntimeError("UnicodeError", "invalid UTF-8 in $file")
    } catch (e: java.io.IOException) {
        throw PyRuntimeError("OSError", e.message.orEmpty())
    }

    private fun read(size: Int, oneLine: Boolean): String {
        ensureOpen()
        if (!readable) throw PyRuntimeError("OSError", "not readable")
        if (size == 0) return ""
        return io {
            file.inputStream().use { input ->
                input.channel.position(position)
                val reader = java.io.InputStreamReader(input, Charsets.UTF_8.newDecoder()).buffered()
                val text = StringBuilder()
                var count = 0
                while (size < 0 || count < size) {
                    val c = reader.read()
                    if (c < 0) break
                    text.append(c.toChar())
                    if (c.toChar().isHighSurrogate()) text.append(reader.read().toChar())
                    count++
                    if (oneLine && c == '\n'.code) break
                }
                text.toString().also { position += it.toByteArray(Charsets.UTF_8).size }
            }
        }
    }

    fun readAll(size: Int = -1) = read(size, false)
    fun readLine(size: Int = -1) = read(size, true)

    fun readLines(): List<String> {
        val text = readAll()
        return buildList {
            var start = 0
            while (start < text.length) {
                val end = text.indexOf('\n', start).let { if (it < 0) text.length else it + 1 }
                add(text.substring(start, end))
                start = end
            }
        }
    }

    fun writeText(text: String) {
        ensureOpen()
        if (!writable) throw PyRuntimeError("OSError", "not writable")
        if (text.isEmpty()) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        io {
            java.io.RandomAccessFile(file, "rw").use { output ->
                val start = if ('a' in mode) output.length() else position
                // Reject partial overwrites of a multibyte character before changing the file.
                for (offset in listOf(start, start + bytes.size)) {
                    if (offset < output.length()) {
                        output.seek(offset)
                        if (output.read() and 0xC0 == 0x80)
                            throw PyRuntimeError("UnicodeError", "write would split a UTF-8 character")
                    }
                }
                output.seek(start)
                output.write(bytes)
                position = output.filePointer
            }
        }
    }

    fun close() { closed = true }

    private fun ensureOpen() {
        if (closed) throw PyRuntimeError("ValueError", "I/O operation on closed file")
    }

    override fun toPyRepr() = "<_io.TextIOWrapper name='${file.name}' mode='$mode'>"
}

class PyEnv(val parent: PyEnv? = null, private val localNames: Set<String> = emptySet()) {
    var definingClass: PyClass? = null
    var assignmentScope: PyEnv = this
        private set

    fun comprehensionScope() = PyEnv(this).also { it.assignmentScope = assignmentScope }
    var generator: PyGenerator? = null
    val vars: MutableMap<String, PyValue> = LinkedHashMap()
    val globalNames: MutableSet<String> = HashSet()
    val nonlocalNames: MutableSet<String> = HashSet()

    fun root(): PyEnv {
        var cur = this
        while (cur.parent != null) cur = cur.parent!!
        return cur
    }

    fun get(name: String, line: Int = 0, fromChild: Boolean = false): PyValue? {
        if (name in globalNames) return root().vars[name]
        vars[name]?.let { return it }
        if (name in localNames) {
            if (fromChild) throw PyRuntimeError("NameError", "cannot access free variable '$name' before assignment", line)
            throw PyRuntimeError("UnboundLocalError", "cannot access local variable '$name' before assignment", line)
        }
        return parent?.get(name, line, true)
    }

    fun set(name: String, value: PyValue) {
        when {
            name in globalNames -> root().vars[name] = value
            name in nonlocalNames -> assignNonlocal(name, value)
            else -> vars[name] = value
        }
    }

    private fun assignNonlocal(name: String, value: PyValue) {
        var cur = parent
        while (cur != null && cur.parent != null) {
            if (name in cur.vars || name in cur.localNames) {
                cur.vars[name] = value
                return
            }
            cur = cur.parent
        }
        vars[name] = value
    }

    fun delete(name: String): Boolean {
        if (name in globalNames) return root().vars.remove(name) != null
        if (name in vars) {
            vars.remove(name)
            return true
        }
        return false
    }
}

// Control flow signals & exceptions
class PyReturnSignal(val value: PyValue) : Throwable(null, null, false, false)
object PyBreakSignal : Throwable(null, null, false, false)
object PyContinueSignal : Throwable(null, null, false, false)

data class TraceFrame(val file: String, val line: Int, val funcName: String)

class PyRuntimeError(
    val errorType: String,
    override val message: String,
    val line: Int = 0,
    val col: Int = 0,
    val frames: MutableList<TraceFrame> = mutableListOf(),
    val pyInstance: PyInstance? = null
) : RuntimeException(message) {
    fun formatTraceback(fileName: String = "<script>"): String {
        val sb = StringBuilder()
        if (frames.isNotEmpty() || line > 0) {
            sb.append("Traceback (most recent call last):\n")
            if (frames.isNotEmpty()) {
                for (f in frames) {
                    sb.append("  File \"${f.file}\", line ${f.line}, in ${f.funcName}\n")
                }
            } else if (line > 0) {
                sb.append("  File \"$fileName\", line $line, in <module>\n")
            }
        }
        sb.append(if (message.isNotEmpty()) "$errorType: $message" else errorType)
        return sb.toString()
    }
}

fun formatPyValue(value: PyValue, spec: String): String {
    if (spec.isEmpty()) return value.toPyString()
    // Parse Python mini-language: [[fill]align][sign][z][#][0][width][grouping][.precision][type]
    val regex = Regex("""^([^<>=^]?[<>=^])?([+\- ])?(#)?(0)?(\d+)?([,_])?(?:\.(\d+))?([bcdeEfFgGnosxX%])?$""")
    val match = regex.matchEntire(spec) ?: return value.toPyString()
    val alignPart = match.groupValues[1]
    val sign = match.groupValues[2]
    val zeroPad = match.groupValues[4] == "0"
    val width = match.groupValues[5].toIntOrNull() ?: 0
    val grouping = match.groupValues[6]
    val precision = match.groupValues[7].toIntOrNull()
    val type = match.groupValues[8]

    var raw = when (type) {
        "d", "b", "o", "x", "X" -> {
            val n = when (value) {
                is PyInt -> value.value
                is PyBool -> if (value.value) BigInteger.ONE else BigInteger.ZERO
                is PyFloat -> BigInteger.valueOf(value.value.toLong())
                else -> throw PyRuntimeError("ValueError", "Unknown format code '$type' for ${value.typeName}")
            }
            val signStr = if (n < BigInteger.ZERO) "-" else if (sign == "+") "+" else if (sign == " ") " " else ""
            val absN = n.abs()
            val body = when (type) {
                "b" -> absN.toString(2)
                "o" -> absN.toString(8)
                "x" -> absN.toString(16)
                "X" -> absN.toString(16).uppercase(Locale.US)
                else -> {
                    val s = absN.toString()
                    if (grouping.isNotEmpty()) addGrouping(s, grouping[0]) else s
                }
            }
            signStr + body
        }
        "f", "F", "e", "E", "g", "G", "%" -> {
            val d = when (value) {
                is PyFloat -> value.value
                is PyInt -> value.toDouble()
                is PyBool -> if (value.value) 1.0 else 0.0
                else -> throw PyRuntimeError("ValueError", "Unknown format code '$type' for ${value.typeName}")
            }
            val p = precision ?: 6
            val num = if (type == "%") d * 100.0 else d
            val formatted = when (type) {
                "e" -> String.format(Locale.US, "%.${p}e", num)
                "E" -> String.format(Locale.US, "%.${p}E", num)
                "g" -> String.format(Locale.US, "%.${p}g", num)
                "G" -> String.format(Locale.US, "%.${p}G", num)
                "%" -> String.format(Locale.US, "%.${p}f%%", num)
                else -> String.format(Locale.US, "%.${p}f", num)
            }
            if (sign == "+" && num >= 0 && !formatted.startsWith("+")) "+$formatted"
            else if (sign == " " && num >= 0) " $formatted"
            else formatted
        }
        else -> {
            var s = value.toPyString()
            if (grouping.isNotEmpty() && (value is PyInt || value is PyFloat)) {
                val parts = s.split('.')
                s = if (parts.size == 2) "${addGrouping(parts[0], grouping[0])}.${parts[1]}"
                else addGrouping(s, grouping[0])
            }
            if (precision != null && value is PyStr && s.length > precision) {
                s = s.substring(0, precision)
            }
            s
        }
    }

    if (width > raw.length) {
        val padLen = width - raw.length
        val fillChar = when {
            alignPart.length == 2 -> alignPart[0]
            zeroPad -> '0'
            else -> ' '
        }
        val align = when {
            alignPart.isNotEmpty() -> alignPart.last()
            zeroPad -> '='
            value is PyInt || value is PyFloat -> '>'
            else -> '<'
        }
        raw = when (align) {
            '<' -> raw + fillChar.toString().repeat(padLen)
            '>' -> fillChar.toString().repeat(padLen) + raw
            '=' -> {
                if (raw.startsWith("-") || raw.startsWith("+") || raw.startsWith(" ")) {
                    raw[0] + fillChar.toString().repeat(padLen) + raw.substring(1)
                } else {
                    fillChar.toString().repeat(padLen) + raw
                }
            }
            '^' -> {
                val left = padLen / 2
                val right = padLen - left
                fillChar.toString().repeat(left) + raw + fillChar.toString().repeat(right)
            }
            else -> raw
        }
    }
    return raw
}

private fun addGrouping(digits: String, sep: Char): String {
    if (digits.length <= 3) return digits
    val sb = StringBuilder()
    var count = 0
    for (i in digits.length - 1 downTo 0) {
        if (digits[i] == '-') {
            sb.append('-')
            continue
        }
        if (count > 0 && count % 3 == 0) sb.append(sep)
        sb.append(digits[i])
        count++
    }
    return sb.reverse().toString()
}
