package com.example.data

import java.io.File

/** Canonical containment must include the separator: workspace_backup is not workspace. */
object WorkspacePaths {
    fun newFilePath(rawPath: String): String {
        val path = rawPath.replace('\\', '/')
        require(path.isNotBlank() && !path.startsWith('/') && !path.endsWith('/')) { "Use a relative file path" }
        require(path.none { it.isISOControl() || it in ":<>\"|?*" }) { "Invalid file path" }
        require(path.split('/').all { it.isNotBlank() && it != "." && it != ".." }) { "Invalid file path" }
        return path
    }

    fun resolve(rootDirectory: File, relativePath: String): File {
        val root = rootDirectory.canonicalFile
        val clean = relativePath.replace('\\', '/').trim('/')
        val target = File(root, clean).canonicalFile
        require(target == root || target.path.startsWith(root.path + File.separator)) {
            "Invalid path outside workspace"
        }
        return target
    }
}
