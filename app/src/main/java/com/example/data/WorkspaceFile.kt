package com.example.data

data class NewWorkspaceFile(val relativePath: String, val content: String = "")

data class WorkspaceEntry(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long
) {
    val isPythonFile: Boolean
        get() = !isDirectory && name.endsWith(".py", ignoreCase = true)

    val parentPath: String
        get() = relativePath.substringBeforeLast('/', "")
}
