package com.example.ai

import com.example.data.NewWorkspaceFile
import com.example.data.WorkspacePaths
import org.json.JSONObject
import org.json.JSONTokener

object AiFileCreationPlan {
    fun parse(json: String): List<NewWorkspaceFile> {
        val tokens = JSONTokener(json)
        val root = tokens.nextValue()
        require(root is JSONObject && tokens.nextClean() == '\u0000') { "Invalid file creation response" }
        require(root.keys().asSequence().toSet() == setOf("files")) { "Invalid file creation response" }
        val files = root.getJSONArray("files")
        require(files.length() in 1..20) { "Create between 1 and 20 files at a time" }
        val requests = (0 until files.length()).map { index ->
            val file = files.getJSONObject(index)
            require(file.keys().asSequence().all { it == "path" || it == "content" }) { "Invalid file creation response" }
            val path = file.get("path")
            val content = if (file.has("content")) file.get("content") else ""
            require(path is String && content is String) { "File path and content must be text" }
            NewWorkspaceFile(WorkspacePaths.newFilePath(path), content)
        }
        require(requests.map { it.relativePath }.toSet().size == requests.size) { "Duplicate file paths" }
        return requests
    }
}
