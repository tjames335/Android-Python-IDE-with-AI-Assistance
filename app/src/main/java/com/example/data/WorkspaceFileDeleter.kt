package com.example.data

import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/** Deletes only explicit workspace entries. Validate every target before changing the filesystem. */
object WorkspaceFileDeleter {
    fun entryPath(raw: String): String {
        val path = WorkspacePaths.newFilePath(raw.replace('\\', '/').trimEnd('/'))
        require(path.substringBefore('/') != ".pypocket_init") { "Cannot delete workspace metadata" }
        return path
    }

    fun delete(workspaceDir: File, paths: List<String>, checkCancelled: () -> Unit = {}): List<String> {
        require(paths.isNotEmpty() && paths.size <= 20) { "Delete between 1 and 20 entries at a time" }
        val root = workspaceDir.canonicalFile
        val plan = paths.map { path ->
            val relative = entryPath(path)
            relative to File(root, relative).absoluteFile
        }
        require(plan.map { it.second }.toSet().size == plan.size) { "Duplicate deletion paths" }

        fun checked(file: File) {
            checkCancelled()
            val relative = file.relativeTo(root).path
            val canonical = WorkspacePaths.resolve(root, relative)
            require(canonical != root && canonical == file.absoluteFile) {
                "Cannot delete the workspace root or follow symbolic links"
            }
        }
        fun children(file: File): Array<File> = file.listFiles() ?: throw IOException("Could not read '${file.name}'")
        fun validate(file: File) {
            checked(file)
            require(file.exists()) { "Workspace entry '${file.relativeTo(root).path}' does not exist" }
            if (file.isDirectory) children(file).forEach { validate(it) }
        }
        // Overlapping requests are represented once by the parent folder.
        val targets = plan.filter { (_, file) -> plan.none { (_, parent) ->
            parent != file && parent.isDirectory && file.path.startsWith(parent.path + File.separator)
        } }
        targets.forEach { (_, file) -> validate(file) }

        fun remove(file: File) {
            checked(file)
            if (file.isDirectory) children(file).forEach { remove(it) }
            checked(file)
            if (!file.delete()) throw IOException("Could not delete '${file.relativeTo(root).path}'")
        }
        val deleted = mutableListOf<String>()
        for ((path, file) in targets) {
            try {
                remove(file)
                deleted.add(path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val partial = if (deleted.isEmpty()) "" else " Deleted: ${deleted.joinToString()}."
                throw IOException("Could not delete '$path': ${error.message}.$partial", error)
            }
        }
        return deleted
    }
}
