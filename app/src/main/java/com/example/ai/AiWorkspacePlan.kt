package com.example.ai

import com.example.data.WorkspaceChangeSet
import com.example.data.WorkspaceChanges
import com.example.data.WorkspaceMove
import com.example.data.WorkspaceTextEdit
import org.json.JSONObject
import org.json.JSONTokener
import org.json.JSONArray

object AiWorkspacePlan {
    private fun objectFrom(json: String): JSONObject {
        val tokens = JSONTokener(json)
        val value = tokens.nextValue()
        require(value is JSONObject && tokens.nextClean() == '\u0000') { "Invalid workspace proposal" }
        return value
    }
    private fun string(objectValue: JSONObject, key: String): String {
        val value = objectValue.get(key)
        require(value is String) { "$key must be text" }
        return value
    }
    fun reads(json: String): List<String> {
        val root = objectFrom(json)
        require(root.keys().asSequence().toSet() == setOf("paths")) { "Invalid workspace read request" }
        val paths = root.getJSONArray("paths")
        require(paths.length() in 1..20) { "Read between 1 and 20 paths" }
        return (0 until paths.length()).map { index ->
            val path = paths.get(index)
            require(path is String) { "Paths must be text" }
            if (path == ".") path else WorkspaceChanges.path(path)
        }.also { require(it.distinct().size == it.size) { "Duplicate paths" } }
    }
    fun changes(json: String): WorkspaceChangeSet {
        val root = objectFrom(json)
        require(root.keys().asSequence().all { it in setOf("edits", "moves", "folders") }) { "Invalid workspace change proposal" }
        require(root.keys().asSequence().all { root.get(it) is JSONArray }) { "Workspace change fields must be arrays" }
        val edits = root.optJSONArray("edits")?.let { array -> (0 until array.length()).map { index ->
            val edit = array.getJSONObject(index)
            require(edit.keys().asSequence().toSet() == setOf("path", "content", "expectedSha256")) { "Invalid edit" }
            val digest = string(edit, "expectedSha256")
            require(digest.matches(Regex("[a-fA-F0-9]{64}"))) { "Read the file before editing it" }
            WorkspaceTextEdit(WorkspaceChanges.path(string(edit, "path")), string(edit, "content"), digest)
        } }.orEmpty()
        val moves = root.optJSONArray("moves")?.let { array -> (0 until array.length()).map { index ->
            val move = array.getJSONObject(index)
            require(move.keys().asSequence().toSet() == setOf("from", "to")) { "Invalid move" }
            WorkspaceMove(WorkspaceChanges.path(string(move, "from")), WorkspaceChanges.path(string(move, "to")))
        } }.orEmpty()
        val folders = root.optJSONArray("folders")?.let { array -> (0 until array.length()).map { index ->
            val path = array.get(index)
            require(path is String) { "Folder paths must be text" }
            WorkspaceChanges.path(path)
        } }.orEmpty()
        require(edits.size + moves.size + folders.size in 1..20) { "Apply between 1 and 20 changes" }
        return WorkspaceChangeSet(edits, moves, folders)
    }
}
