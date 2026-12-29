package com.example.data

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.concurrent.CancellationException

data class WorkspaceTextFile(val path: String, val content: String, val sha256: String)
data class WorkspaceReadResult(val files: List<WorkspaceTextFile>, val entries: List<String>)
data class WorkspaceTextEdit(val path: String, val content: String, val expectedSha256: String)
data class WorkspaceMove(val from: String, val to: String)
data class WorkspaceChangeSet(
    val edits: List<WorkspaceTextEdit> = emptyList(),
    val moves: List<WorkspaceMove> = emptyList(),
    val folders: List<String> = emptyList()
)
data class WorkspaceChangeResult(
    val edited: List<String>, val moved: List<WorkspaceMove>, val folders: List<String>
) {
    val summary: List<String> get() = edited.map { "Edited $it" } +
        moved.map { "Moved ${it.from} → ${it.to}" } + folders.map { "Created folder $it" }
}
class WorkspaceChangeException(val completed: WorkspaceChangeResult, cause: Exception) :
    IOException("${cause.message}. ${completed.summary.joinToString("; ")}", cause)

object WorkspaceChanges {
    fun path(raw: String): String = WorkspaceFileDeleter.entryPath(raw)
    fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun resolve(root: File, path: String): File {
        val file = File(root, path).absoluteFile
        val canonical = WorkspacePaths.resolve(root, path)
        require(file == canonical && canonical != root) { "Workspace operations cannot follow symbolic links or address the root" }
        return file
    }
    private fun text(file: File): String {
        require(file.isFile && file.length() <= 65_536) { "Specify a text file of at most 64 KiB: ${file.name}" }
        val bytes = file.inputStream().use { input ->
            val buffer = ByteArray(65_537)
            var size = 0
            while (size < buffer.size) {
                val count = input.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
            require(size <= 65_536) { "Specify a text file of at most 64 KiB" }
            buffer.copyOf(size)
        }
        val decoded = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        require('\u0000' !in decoded) { "Binary files cannot be edited as text" }
        return decoded
    }

    fun read(rootDirectory: File, paths: List<String>, buffers: Map<String, String> = emptyMap()): WorkspaceReadResult {
        require(paths.size in 1..20) { "Read between 1 and 20 paths at a time" }
        val root = rootDirectory.canonicalFile
        val files = mutableListOf<WorkspaceTextFile>()
        val entries = linkedSetOf<String>()
        for (raw in paths) {
            val relative = if (raw == ".") "." else path(raw)
            val file = if (relative == ".") root else resolve(root, relative)
            require(file.exists()) { "Workspace path '$relative' does not exist" }
            if (file.isDirectory) {
                val children = file.listFiles() ?: throw IOException("Could not list '$relative'")
                require(children.size <= 500) { "Specify individual paths in this large folder" }
                children.sortedBy { it.name }.forEach { child ->
                    val childPath = child.relativeTo(root).path.replace(File.separatorChar, '/')
                    if (childPath != ".pypocket_init" && runCatching { resolve(root, path(childPath)) }.isSuccess) {
                        entries.add(childPath + if (child.isDirectory) "/" else "")
                    }
                }
            } else {
                val diskContent = text(file)
                val content = buffers[relative] ?: diskContent
                require(content.length <= 65_536 && content.toByteArray(Charsets.UTF_8).size <= 65_536 && '\u0000' !in content) {
                    "Specify a text file of at most 64 KiB: $relative"
                }
                files.add(WorkspaceTextFile(relative, content, sha256(content)))
            }
        }
        val uniqueFiles = files.distinctBy { it.path }
        require(uniqueFiles.sumOf { it.content.toByteArray(Charsets.UTF_8).size } <= 131_072) { "Read fewer files at a time" }
        return WorkspaceReadResult(uniqueFiles, entries.toList())
    }

    fun apply(
        rootDirectory: File, changes: WorkspaceChangeSet,
        checkCancelled: () -> Unit = {},
        write: (File, String) -> Unit = { file, content -> file.writeText(content, Charsets.UTF_8) }
    ): WorkspaceChangeResult {
        val root = rootDirectory.canonicalFile
        require(changes.edits.size + changes.moves.size + changes.folders.size in 1..20) { "Apply between 1 and 20 changes at a time" }
        val edits = changes.edits.map { it.copy(path = path(it.path)) }
        val moves = changes.moves.map { WorkspaceMove(path(it.from), path(it.to)) }
        val folders = changes.folders.map { path(it) }.sortedBy { it.count { char -> char == '/' } }
        require(edits.map { it.path }.distinct().size == edits.size && moves.map { it.from }.distinct().size == moves.size) { "Duplicate source paths" }
        require(edits.map { resolve(root, it.path) }.toSet().size == edits.size &&
            moves.map { resolve(root, it.from) }.toSet().size == moves.size) { "Duplicate source paths" }
        val destinations = moves.map { it.to } + folders
        require(destinations.distinct().size == destinations.size) { "Duplicate destination paths" }
        require(destinations.map { resolve(root, it) }.toSet().size == destinations.size) { "Duplicate destination paths" }
        fun within(child: String, parent: String) = child == parent || child.startsWith("$parent/")
        fun parents(file: File) {
            var parent = file.parentFile
            while (parent != null && parent != root) {
                val relative = parent.relativeTo(root).path.replace(File.separatorChar, '/')
                require(!parent.exists() || (resolve(root, path(relative)).isDirectory)) { "A parent path is not a folder" }
                parent = parent.parentFile
            }
        }
        for (edit in edits) {
            checkCancelled()
            require(edit.content.length <= 65_536 && edit.content.toByteArray(Charsets.UTF_8).size <= 65_536 && '\u0000' !in edit.content) {
                "Specify a text file of at most 64 KiB: ${edit.path}"
            }
            require(edit.expectedSha256.matches(Regex("[a-fA-F0-9]{64}"))) { "Read '${edit.path}' before editing it" }
            require(sha256(text(resolve(root, edit.path))).equals(edit.expectedSha256, ignoreCase = true)) {
                "'${edit.path}' changed since it was read. Read it again before editing."
            }
        }
        for (move in moves) {
            checkCancelled()
            val source = resolve(root, move.from)
            val destination = resolve(root, move.to)
            require(source.exists()) { "'${move.from}' does not exist" }
            require(!destination.exists() && !within(move.to, move.from)) { "Move destination already exists or is inside its source" }
            require(moves.none { other -> other != move &&
                (within(other.from, move.from) || within(move.from, other.from) || within(move.to, other.from) || within(other.to, move.from) || within(move.to, other.to) || within(other.to, move.to)) }) {
                "Move overlapping paths in separate requests"
            }
            parents(destination)
        }
        for (folder in folders) {
            checkCancelled()
            val target = resolve(root, folder)
            require(!target.exists()) { "'$folder' already exists" }
            parents(target)
            // Validate the destination tree as it will exist after moves, before writing any edits.
            val move = moves.firstOrNull { within(folder, it.to) }
            if (move != null) {
                val mapped = resolve(root, move.from + folder.removePrefix(move.to))
                require(!mapped.exists()) { "'$folder' already exists inside the moved folder" }
                parents(mapped)
            }
        }
        require(destinations.none { target -> edits.any { within(target, it.path) } }) { "A file cannot also be a destination folder" }
        require(folders.none { target -> moves.any { within(target, it.from) ||
            (within(target, it.to) && !resolve(root, it.from).isDirectory) } }) { "Use final folder paths outside moved files" }
        val doneEdits = mutableListOf<String>()
        val doneMoves = mutableListOf<WorkspaceMove>()
        val doneFolders = mutableListOf<String>()
        fun result() = WorkspaceChangeResult(doneEdits.toList(), doneMoves.toList(), doneFolders.toList())
        try {
            for (edit in edits) {
                checkCancelled()
                val file = resolve(root, edit.path)
                require(sha256(text(file)).equals(edit.expectedSha256, ignoreCase = true)) { "'${edit.path}' changed; read it again" }
                write(file, edit.content)
                doneEdits.add(edit.path)
            }
            for (move in moves) {
                checkCancelled()
                val source = resolve(root, move.from)
                val destination = resolve(root, move.to)
                check(!destination.exists()) { "'${move.to}' already exists" }
                check(destination.parentFile!!.isDirectory || destination.parentFile!!.mkdirs()) { "Could not create destination folder" }
                check(source.renameTo(destination)) { "Could not move '${move.from}'" }
                doneMoves.add(move)
            }
            for (folder in folders) {
                checkCancelled()
                val target = resolve(root, folder)
                check(target.isDirectory || target.mkdirs()) { "Could not create '$folder'" }
                doneFolders.add(folder)
            }
        } catch (error: Exception) {
            if (error is CancellationException && result().summary.isEmpty()) throw error
            throw WorkspaceChangeException(result(), error)
        }
        return result()
    }
}
