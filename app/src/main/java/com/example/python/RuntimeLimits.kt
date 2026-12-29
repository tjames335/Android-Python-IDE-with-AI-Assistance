package com.example.python

/** Fail before allocating an array that would exhaust the app heap. Never shorten results. */
internal fun checkAllocation(count: Long, bytesPerItem: Int) {
    val runtime = Runtime.getRuntime()
    val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
    if (count < 0 || count > Int.MAX_VALUE || count > available / 2 / bytesPerItem)
        throw PyRuntimeError("MemoryError", "result too large for available memory")
}
