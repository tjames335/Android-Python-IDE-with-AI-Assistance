package com.example.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.os.Build
import android.system.Os
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import java.io.File

class WorkspaceRepository(context: Context) {
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    val workspaceDir: File = File(context.filesDir, "workspace").apply { mkdirs() }
    private val initMarker = File(workspaceDir, ".pypocket_init")

    init {
        seedStarterFilesIfNeeded()
    }

    private fun seedStarterFilesIfNeeded() {
        if (initMarker.exists()) return
        val existing = workspaceDir.listFiles()?.filter { it != initMarker }.orEmpty()
        if (existing.isEmpty()) {
            File(workspaceDir, "main.py").writeText(DEFAULT_MAIN_PY)
            File(workspaceDir, "algorithms.py").writeText(DEFAULT_ALGORITHMS_PY)
            File(workspaceDir, "file_io_demo.py").writeText(DEFAULT_FILE_IO_PY)
            File(workspaceDir, "charts_demo.py").writeText(DEFAULT_CHARTS_PY)
        }
        initMarker.writeText("1")
    }

    private fun safeResolve(relativePath: String): File {
        return WorkspacePaths.resolve(workspaceDir, relativePath)
    }

    private fun resolveEntry(relativePath: String): File {
        val file = safeResolve(relativePath)
        require(file != workspaceDir.canonicalFile) { "Select a workspace entry" }
        return file
    }

    private fun writeAtomically(file: File, write: (java.io.OutputStream) -> Unit) {
        file.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "Could not create folder" } }
        // Fixed .new and .bak sidecars can collide with real project files.
        val temp = File.createTempFile(".pypocket-", ".tmp", file.parentFile)
        try {
            temp.outputStream().use { stream ->
                write(stream)
                stream.fd.sync()
            }
            if (Build.VERSION.SDK_INT >= 26) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Os.rename(temp.path, file.path)
            }
        } finally {
            temp.delete()
        }
    }

    fun resolveWorkspaceFile(relativePath: String): File = safeResolve(relativePath)

    suspend fun listAllEntries(): List<WorkspaceEntry> = withContext(ioDispatcher) {
        val root = workspaceDir.canonicalFile
        val results = mutableListOf<WorkspaceEntry>()
        val visited = mutableSetOf<String>()
        fun walk(dir: File) {
            if (!visited.add(dir.canonicalPath)) return
            val children = dir.listFiles()
                ?.filterNot { dir == root && it.name == initMarker.name }
                ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                .orEmpty()
            for (f in children) {
                val rel = f.relativeTo(root).path.replace(File.separatorChar, '/')
                if (runCatching { safeResolve(rel) }.getOrNull() != f) continue
                results.add(
                    WorkspaceEntry(
                        relativePath = rel,
                        name = f.name,
                        isDirectory = f.isDirectory,
                        sizeBytes = if (f.isFile) f.length() else 0L,
                        lastModifiedMs = f.lastModified()
                    )
                )
                if (f.isDirectory) walk(f)
            }
        }
        walk(root)
        results
    }

    suspend fun readFile(relativePath: String): String = withContext(ioDispatcher) {
        val f = resolveEntry(relativePath)
        require(f.isFile) { "File '$relativePath' no longer exists or is not a file" }
        WorkspaceTextReader.read(f)
    }

    suspend fun writeFile(relativePath: String, content: String, expected: String? = null) = withContext(ioDispatcher) {
        val f = resolveEntry(relativePath)
        if (expected != null) check(f.isFile && WorkspaceTextReader.read(f) == expected) {
            "File changed on disk. Copy your edits before reopening it."
        }
        val bytes = WorkspaceTextReader.encode(f, content)
        writeAtomically(f) { it.write(bytes) }
    }

    suspend fun createFiles(requests: List<NewWorkspaceFile>, cancelled: () -> Boolean = { false }): List<String> = withContext(ioDispatcher) {
        val context = currentCoroutineContext()
        WorkspaceFileCreator.create(workspaceDir, requests) { file, content ->
            context.ensureActive()
            if (cancelled()) throw CancellationException("File creation stopped")
            writeAtomically(file) { it.write(content.toByteArray(Charsets.UTF_8)) }
        }
    }

    suspend fun readWorkspace(paths: List<String>, buffers: Map<String, String>): WorkspaceReadResult = withContext(ioDispatcher) {
        WorkspaceChanges.read(workspaceDir, paths, buffers)
    }

    suspend fun applyWorkspaceChanges(changes: WorkspaceChangeSet, cancelled: () -> Boolean): WorkspaceChangeResult = withContext(ioDispatcher) {
        val context = currentCoroutineContext()
        WorkspaceChanges.apply(workspaceDir, changes, checkCancelled = {
            context.ensureActive()
            if (cancelled()) throw CancellationException("Workspace changes stopped")
        }) { file, content -> writeAtomically(file) { it.write(content.toByteArray(Charsets.UTF_8)) } }
    }

    suspend fun createFile(relativePath: String, initialContent: String = ""): WorkspaceEntry =
        withContext(ioDispatcher) {
            val path = WorkspacePaths.newFilePath(relativePath)
            val normalized = if ('.' !in path.substringAfterLast('/')) "$path.py" else path
            val f = resolveEntry(normalized)
            if (f.exists()) error("File '$normalized' already exists")
            writeAtomically(f) { it.write(initialContent.toByteArray(Charsets.UTF_8)) }
            WorkspaceEntry(
                relativePath = normalized.trim('/'),
                name = f.name,
                isDirectory = false,
                sizeBytes = f.length(),
                lastModifiedMs = f.lastModified()
            )
        }

    suspend fun createFolder(relativePath: String): WorkspaceEntry = withContext(ioDispatcher) {
        val f = resolveEntry(WorkspacePaths.newFilePath(relativePath))
        if (f.exists()) error("Folder '$relativePath' already exists")
        check(f.mkdirs()) { "Could not create folder" }
        WorkspaceEntry(
            relativePath = relativePath.trim('/'),
            name = f.name,
            isDirectory = true,
            sizeBytes = 0L,
            lastModifiedMs = f.lastModified()
        )
    }

    suspend fun renameEntry(oldRelativePath: String, newName: String): String = withContext(ioDispatcher) {
        val cleanName = newName.trim().replace("/", "_").replace("\\", "_")
        require(cleanName.isNotEmpty()) { "Name cannot be empty" }
        require(cleanName != "." && cleanName != "..") { "Invalid name" }
        val oldFile = resolveEntry(oldRelativePath)
        if (!oldFile.exists()) error("File not found")
        val parentRel = oldRelativePath.replace('\\', '/').trim('/').substringBeforeLast('/', "")
        val newRel = if (parentRel.isEmpty()) cleanName else "$parentRel/$cleanName"
        val newFile = safeResolve(WorkspaceFileDeleter.entryPath(newRel))
        if (newFile.exists()) error("'$cleanName' already exists")
        if (!oldFile.renameTo(newFile)) error("Could not rename '${oldFile.name}'")
        newRel
    }

    suspend fun duplicateFile(relativePath: String): WorkspaceEntry = withContext(ioDispatcher) {
        val src = safeResolve(relativePath)
        if (!src.exists() || !src.isFile) error("File not found")
        val base = src.nameWithoutExtension
        val ext = if (src.extension.isNotEmpty()) ".${src.extension}" else ""
        val parentRel = relativePath.replace('\\', '/').trim('/').substringBeforeLast('/', "")
        var idx = 1
        while (true) {
            val candidateName = "${base}_copy${if (idx > 1) idx else ""}$ext"
            val candidateRel = if (parentRel.isEmpty()) candidateName else "$parentRel/$candidateName"
            val dst = safeResolve(candidateRel)
            if (!dst.exists()) {
                writeAtomically(dst) { out -> src.inputStream().use { it.copyTo(out) } }
                return@withContext WorkspaceEntry(
                    relativePath = candidateRel,
                    name = dst.name,
                    isDirectory = false,
                    sizeBytes = dst.length(),
                    lastModifiedMs = dst.lastModified()
                )
            }
            idx++
        }
        error("Unable to duplicate")
    }

    suspend fun deleteEntry(relativePath: String) = withContext(ioDispatcher) {
        val f = resolveEntry(relativePath)
        if (f.exists()) {
            check(f.deleteRecursively()) { "Could not delete '$relativePath'" }
        }
    }

    suspend fun deleteEntries(paths: List<String>, cancelled: () -> Boolean = { false }): List<String> = withContext(ioDispatcher) {
        val context = currentCoroutineContext()
        WorkspaceFileDeleter.delete(workspaceDir, paths) {
            context.ensureActive()
            if (cancelled()) throw CancellationException("Deletion stopped")
        }
    }

    suspend fun importFromUri(contentResolver: ContentResolver, uri: Uri): WorkspaceEntry =
        withContext(ioDispatcher) {
            val displayName = resolveDisplayName(contentResolver, uri) ?: "imported_script.py"
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "imported_script.py"
            val base = safeName.substringBeforeLast('.', safeName)
            val ext = if (safeName.contains('.')) ".${safeName.substringAfterLast('.')}" else ""
            var finalName = safeName
            var count = 1
            while (safeResolve(finalName).exists()) {
                finalName = "${base}_${count++}$ext"
            }
            val dst = safeResolve(finalName)
            contentResolver.openInputStream(uri)?.use { input ->
                writeAtomically(dst) { input.copyTo(it) }
            } ?: error("Unable to read selected file")
            WorkspaceEntry(
                relativePath = finalName,
                name = dst.name,
                isDirectory = false,
                sizeBytes = dst.length(),
                lastModifiedMs = dst.lastModified()
            )
        }

    suspend fun exportToUri(contentResolver: ContentResolver, uri: Uri, content: String) =
        withContext(ioDispatcher) {
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
                ?: error("Unable to write to destination")
        }

    suspend fun exportFileBytesToUri(contentResolver: ContentResolver, uri: Uri, relativePath: String) =
        withContext(ioDispatcher) {
            val src = safeResolve(relativePath)
            if (!src.exists() || !src.isFile) error("File not found")
            contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { input -> input.copyTo(out) }
            } ?: error("Unable to write to destination")
        }

    private fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    companion object {
        private val DEFAULT_MAIN_PY = """
            # Welcome to PyPocket!
            # Edit, autocomplete, and run Python 3 offline.
            import math
            from datetime import datetime

            def greet(developer: str) -> str:
                now = datetime.now().strftime("%H:%M:%S")
                return f"Hello, {developer}! Local time: {now}"

            class Circle:
                def __init__(self, radius: float):
                    self.radius = radius

                def area(self) -> float:
                    return math.pi * (self.radius ** 2)

                def __str__(self) -> str:
                    return f"Circle(r={self.radius}, area={self.area():.2f})"

            print(greet("Developer"))

            radii = [1, 2.5, 5, 10]
            circles = [Circle(r) for r in radii]
            for c in circles:
                print(" ->", c)
        """.trimIndent() + "\n"

        private val DEFAULT_ALGORITHMS_PY = """
            # Algorithms & Data Structures Playground
            def quicksort(arr):
                if len(arr) <= 1:
                    return arr
                pivot = arr[len(arr) // 2]
                left = [x for x in arr if x < pivot]
                middle = [x for x in arr if x == pivot]
                right = [x for x in arr if x > pivot]
                return quicksort(left) + middle + quicksort(right)

            def fibonacci(n):
                a, b = 0, 1
                seq = []
                for _ in range(n):
                    seq.append(a)
                    a, b = b, a + b
                return seq

            numbers = [38, 27, 43, 3, 9, 82, 10]
            print("Original :", numbers)
            print("Sorted   :", quicksort(numbers))
            print("Fibonacci:", fibonacci(12))
        """.trimIndent() + "\n"

        private val DEFAULT_FILE_IO_PY = """
            # Offline Workspace File I/O & JSON Demo
            import json
            import os

            data = {
                "project": "PyPocket",
                "offline": True,
                "modules": ["math", "json", "re", "os", "collections"]
            }

            with open("config_sample.json", "w") as f:
                f.write(json.dumps(data, indent=2))

            with open("config_sample.json", "r") as f:
                loaded = json.loads(f.read())

            print("Workspace files:", os.listdir("."))
            print("Loaded project :", loaded["project"])
            print("Modules count  :", len(loaded["modules"]))
        """.trimIndent() + "\n"

        private val DEFAULT_CHARTS_PY = """
            # Offline NumPy + Pandas + Matplotlib Demo
            import numpy as np
            import pandas as pd
            import matplotlib.pyplot as plt

            x = np.linspace(0, 2 * np.pi, 40)
            y_sin = np.sin(x)
            y_cos = np.cos(x)

            df = pd.DataFrame({
                "x": x[:5],
                "sin(x)": np.round(y_sin[:5], 3),
                "cos(x)": np.round(y_cos[:5], 3),
            })
            print("Sample Wave Table:")
            print(df)

            plt.plot(x, y_sin, label="sin(x)", linewidth=2.5)
            plt.plot(x, y_cos, "--", label="cos(x)", linewidth=2.0)
            plt.title("Trigonometric Waves (Offline)")
            plt.xlabel("Angle (rad)")
            plt.ylabel("Amplitude")
            plt.grid(True)
            plt.legend(True)
            plt.show()
        """.trimIndent() + "\n"
    }
}
