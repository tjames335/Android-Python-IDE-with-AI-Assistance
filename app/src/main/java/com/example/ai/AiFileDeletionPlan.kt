package com.example.ai

import com.example.data.WorkspaceFileDeleter
import org.json.JSONObject
import org.json.JSONTokener

object AiFileDeletionPlan {
    fun parse(json: String): List<String> {
        val tokens = JSONTokener(json)
        val root = tokens.nextValue()
        require(root is JSONObject && tokens.nextClean() == '\u0000' && root.keys().asSequence().toSet() == setOf("paths")) {
            "Invalid file deletion response"
        }
        val paths = root.getJSONArray("paths")
        require(paths.length() in 1..20) { "Delete between 1 and 20 entries at a time" }
        val result = (0 until paths.length()).map { index ->
            val path = paths.get(index)
            require(path is String) { "Deletion paths must be text" }
            WorkspaceFileDeleter.entryPath(path)
        }
        require(result.distinct().size == result.size) { "Duplicate deletion paths" }
        return result
    }
}
