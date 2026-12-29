package com.example.runtime

import android.app.Service
import android.content.Intent
import android.os.Process
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

// Expose public methods to Chaquopy instead of the private generated Binder proxy.
@androidx.annotation.Keep
class PythonConsole(private val remote: IPythonConsole) {
    fun emit(kind: Int, text: String, line: Int) = remote.emit(kind, text, line)
    fun readLine(prompt: String): String = remote.readLine(prompt)
}

class PythonService : Service() {
    private val worker = object : IPythonWorker.Stub() {
        @Synchronized
        override fun execute(path: String, console: IPythonConsole): Int {
            if (!Python.isStarted()) Python.start(AndroidPlatform(applicationContext))
            val source = buildString {
                while (true) {
                    val chunk = console.sourceChunk(length)
                    if (chunk.isEmpty()) break
                    append(chunk)
                }
            }
            val root = File(filesDir, "workspace").absolutePath
            return Python.getInstance().getModule("pypocket_runtime")
                .callAttr("execute", root, path, source, PythonConsole(console), cacheDir.absolutePath)!!.toInt()
        }

        override fun stop() = Process.killProcess(Process.myPid())
    }

    override fun onBind(intent: Intent) = worker

    override fun onDestroy() {
        super.onDestroy()
        worker.stop()
    }
}
