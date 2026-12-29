package com.example.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import kotlinx.coroutines.*

// Owned by the editor on the main thread. Only the blocking Binder call runs on IO.
class CPythonSession(private val context: Context) {
    private class Connection : ServiceConnection {
        val ready = CompletableDeferred<IPythonWorker>()
        var worker: IPythonWorker? = null
        var lost = false

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val remote = IPythonWorker.Stub.asInterface(binder)
            worker = remote
            ready.complete(remote)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            lost = true
            ready.completeExceptionally(IllegalStateException("CPython session ended"))
        }

        override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
        override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
    }

    private var connection: Connection? = null

    fun close() {
        val current = connection ?: return
        connection = null
        try {
            current.worker?.stop()
        } catch (_: RemoteException) {
            // Already exited.
        } finally {
            context.unbindService(current)
        }
    }

    suspend fun execute(
        path: String, source: String,
        emit: (Int, String, Int) -> Unit,
        input: suspend (String) -> String
    ): Int {
        val job = currentCoroutineContext().job
        if (connection?.lost == true) {
            close()
            if (path.isEmpty()) error("CPython session ended. Run again to start a new session.")
        }
        val current = connection ?: Connection().also {
            check(context.bindService(Intent(context, PythonService::class.java), it, Context.BIND_AUTO_CREATE)) {
                "Cannot start CPython"
            }
            connection = it
        }
        try {
            val remote = withTimeoutOrNull(15000) { current.ready.await() } ?: error("CPython startup timed out")
            val console = object : IPythonConsole.Stub() {
                override fun sourceChunk(offset: Int) = source.substring(offset, minOf(source.length, offset + 16384))
                override fun emit(kind: Int, text: String, line: Int) {
                    if (job.isActive) emit.invoke(kind, text, line)
                }
                override fun readLine(prompt: String): String = runBlocking(job) { input(prompt) }
            }
            return withContext(Dispatchers.IO) { remote.execute(path, console) }
        } catch (e: Exception) {
            if (connection === current) close()
            job.ensureActive()
            throw e
        }
    }
}
