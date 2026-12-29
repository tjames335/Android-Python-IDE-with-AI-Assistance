package com.example.data

import java.io.File
import java.io.IOException

/** Validates the entire request before writing; existing workspace files are never replaced. */
object WorkspaceFileCreator {
    fun create(
        workspaceDir: File,
        requests: List<NewWorkspaceFile>,
        writeContent: (File, String) -> Unit = { file, content -> file.writeText(content, Charsets.UTF_8) }
    ): List<String> {
        require(requests.isNotEmpty() && requests.size <= 20) { "Create between 1 and 20 files at a time" }
        val root = workspaceDir.canonicalFile
        val plan = requests.map { request ->
            val path = WorkspacePaths.newFilePath(request.relativePath)
            Triple(path, WorkspacePaths.resolve(root, path), request.content)
        }
        require(plan.map { it.second }.toSet().size == plan.size) { "A file path was requested more than once" }
        val targets = plan.map { it.second }.toSet()
        for ((path, file) in plan) {
            require(!file.exists()) { "'$path' already exists. Choose a new path." }
            var parent = file.parentFile
            while (parent != null && parent != root) {
                require(parent !in targets && (!parent.exists() || parent.isDirectory)) { "Parent of '$path' is a file" }
                parent = parent.parentFile
            }
        }
        val created = mutableListOf<String>()
        for ((path, file, content) in plan) {
            try {
                val parent = file.parentFile!!
                check(parent.isDirectory || parent.mkdirs()) { "Could not create parent folder" }
                // Claim the path atomically, including when another operation creates it after validation.
                check(file.createNewFile()) { "'$path' already exists" }
                try {
                    writeContent(file, content)
                } catch (error: Exception) {
                    if (file.length() == 0L) file.delete()
                    throw error
                }
                created.add(path)
            } catch (error: Exception) {
                if (error is java.util.concurrent.CancellationException) throw error
                val partial = if (created.isEmpty()) "" else " Created: ${created.joinToString()}."
                throw IOException("Could not create '$path': ${error.message}.$partial", error)
            }
        }
        return created
    }
}
