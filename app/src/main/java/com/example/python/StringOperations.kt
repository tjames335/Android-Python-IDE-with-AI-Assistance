package com.example.python

internal fun PyInterpreter.splitString(text: String, args: List<PyValue>, kw: Map<String, PyValue>): PyList {
    if (args.size > 2 || kw.keys.any { it != "sep" && it != "maxsplit" } ||
        (args.isNotEmpty() && "sep" in kw) || (args.size > 1 && "maxsplit" in kw))
        throw PyRuntimeError("TypeError", "invalid arguments to split()")
    val sep = args.firstOrNull() ?: kw["sep"] ?: PyNone
    val max = (args.getOrNull(1) ?: kw["maxsplit"])?.let { boundedInt(it, "split") } ?: -1
    val result = PyList()
    if (sep !is PyNone) {
        if (sep !is PyStr) throw PyRuntimeError("TypeError", "separator must be str or None")
        if (sep.value.isEmpty()) throw PyRuntimeError("ValueError", "empty separator")
        val limit = if (max < 0 || max == Int.MAX_VALUE) 0 else max + 1
        text.split(sep.value, limit = limit).mapTo(result.items) { PyStr(it) }
    } else {
        var i = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            if (i == text.length) break
            val start = i
            if (result.items.size == max) i = text.length
            else while (i < text.length && !text[i].isWhitespace()) i++
            result.items.add(PyStr(text.substring(start, i)))
        }
    }
    return result
}

internal fun PyInterpreter.replaceString(text: String, args: List<PyValue>): PyStr {
    if (args.size !in 2..3) throw PyRuntimeError("TypeError", "replace expected 2 or 3 arguments")
    val old = (args[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "old must be str")
    val new = (args[1] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "new must be str")
    var remaining = args.getOrNull(2)?.let { boundedInt(it, "replace") } ?: -1
    val result = StringBuilder()
    var offset = 0
    while (remaining != 0) {
        val index = text.indexOf(old, offset)
        if (index < 0) break
        result.append(text, offset, index).append(new)
        offset = index + old.length
        if (remaining > 0) remaining--
        if (old.isEmpty()) {
            if (offset == text.length) break
            val end = text.offsetByCodePoints(offset, 1)
            result.append(text, offset, end)
            offset = end
        }
    }
    return PyStr(result.append(text, offset, text.length).toString())
}

internal fun PyInterpreter.matchString(s: PyStr, method: String, args: List<PyValue>): PyBool {
    if (args.size !in 1..3) throw PyRuntimeError("TypeError", "$method expected 1 to 3 arguments")
    val length = s.length
    fun bound(i: Int, fallback: Int): Int {
        val value = args.getOrNull(i)?.takeUnless { it is PyNone } ?: return fallback
        val raw = boundedInt(value, method)
        return if (raw < 0) maxOf(0, length + raw) else raw
    }
    val start = bound(1, 0)
    val end = minOf(length, bound(2, length))
    val part = if (start > end) null else s.value.substring(
        s.value.offsetByCodePoints(0, start), s.value.offsetByCodePoints(0, end))
    val options = (args[0] as? PyTuple)?.items ?: listOf(args[0])
    return PyBool.of(options.any {
        if (it !is PyStr) throw PyRuntimeError("TypeError", "$method expects str or a tuple of strings")
        part != null && if (method == "startswith") part.startsWith(it.value) else part.endsWith(it.value)
    })
}
