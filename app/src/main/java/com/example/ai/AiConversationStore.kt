package com.example.ai

import android.util.AtomicFile
import com.example.data.NewWorkspaceFile
import com.example.data.WorkspaceChangeSet
import com.example.data.WorkspaceMove
import com.example.data.WorkspaceTextEdit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class AiHistoryEntry(val messageId: Long, val message: GeminiMessage, val turnId: Long = messageId)
data class AiConversationArchive(
    val messages: List<AiChatMessage> = emptyList(),
    val history: List<AiHistoryEntry> = emptyList(),
    val nextMessageId: Long = 1
)

interface AiConversationStore {
    fun load(): AiConversationArchive
    fun save(archive: AiConversationArchive)
}

class FileAiConversationStore(file: File) : AiConversationStore {
    private val atomic = AtomicFile(file)
    private val lock = locks.computeIfAbsent(file.canonicalPath) { Any() }
    override fun load(): AiConversationArchive = synchronized(lock) {
        if (!atomic.baseFile.exists() && !File(atomic.baseFile.path + ".bak").exists()) return@synchronized AiConversationArchive()
        atomic.openRead().bufferedReader(Charsets.UTF_8).use { AiConversationCodec.decode(it.readText()) }
    }
    override fun save(archive: AiConversationArchive) = synchronized(lock) {
        val bytes = AiConversationCodec.encode(archive).toByteArray(Charsets.UTF_8)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
    }
    companion object { private val locks = ConcurrentHashMap<String, Any>() }
}

object AiConversationCodec {
    private fun strings(values: List<String>) = JSONArray(values)
    private fun readStrings(array: JSONArray) = (0 until array.length()).map { array.getString(it) }
    private fun objects(array: JSONArray) = (0 until array.length()).map { array.getJSONObject(it) }
    private fun JSONObject.nullable(key: String) = if (isNull(key)) null else getString(key)

    fun encode(archive: AiConversationArchive): String = JSONObject()
        .put("version", 1).put("nextMessageId", archive.nextMessageId)
        .put("messages", JSONArray(archive.messages.map { message ->
            JSONObject().put("id", message.id).put("isUser", message.isUser).put("text", message.displayText)
                .put("badge", message.actionBadge ?: JSONObject.NULL).put("applied", message.appliedToFile ?: JSONObject.NULL)
                .put("created", strings(message.createdFiles)).put("deleted", strings(message.deletedEntries))
                .put("changes", strings(message.workspaceChanges))
                .put("segments", JSONArray(message.segments.map(::encodeSegment)))
        })).put("history", JSONArray(archive.history.map {
            JSONObject().put("id", it.messageId).put("turn", it.turnId).put("role", it.message.role).put("text", it.message.text)
        })).toString()

    fun decode(json: String): AiConversationArchive {
        val root = JSONObject(json)
        require(root.getInt("version") == 1) { "Unsupported saved conversation version" }
        val messages = objects(root.getJSONArray("messages")).map {
            AiChatMessage(it.getLong("id"), it.getBoolean("isUser"), it.getString("text"),
                actionBadge = it.nullable("badge"), appliedToFile = it.nullable("applied"),
                createdFiles = readStrings(it.getJSONArray("created")), deletedEntries = readStrings(it.getJSONArray("deleted")),
                workspaceChanges = readStrings(it.getJSONArray("changes")),
                segments = objects(it.getJSONArray("segments")).map(::decodeSegment))
        }
        require(messages.all { it.id > 0 } && messages.map { it.id }.distinct().size == messages.size) { "Invalid saved message IDs" }
        val ids = messages.map { it.id }.toSet()
        val history = objects(root.getJSONArray("history")).map {
            val role = it.getString("role")
            require(role == "user" || role == "model") { "Invalid saved history role" }
            AiHistoryEntry(it.getLong("id"), GeminiMessage(role, it.getString("text")), it.getLong("turn"))
        }.filter { it.messageId in ids }
        return AiConversationArchive(messages, history, maxOf(root.getLong("nextMessageId"), (ids.maxOrNull() ?: 0) + 1))
    }

    private fun encodeSegment(segment: ChatSegment): JSONObject = when (segment) {
        is ChatSegment.MarkdownText -> JSONObject().put("type", "text").put("text", segment.text)
        is ChatSegment.CodeBlock -> JSONObject().put("type", "code").put("language", segment.language)
            .put("code", segment.code).put("name", segment.suggestedFileName)
        is ChatSegment.FileCreation -> JSONObject().put("type", "create").put("files", JSONArray(segment.files.map {
            JSONObject().put("path", it.relativePath).put("content", it.content)
        }))
        is ChatSegment.FileDeletion -> JSONObject().put("type", "delete").put("paths", strings(segment.paths))
        is ChatSegment.WorkspaceRead -> JSONObject().put("type", "read").put("paths", strings(segment.paths))
        is ChatSegment.WorkspaceEdit -> JSONObject().put("type", "edit")
            .put("edits", JSONArray(segment.changes.edits.map {
                JSONObject().put("path", it.path).put("content", it.content).put("hash", it.expectedSha256)
            })).put("moves", JSONArray(segment.changes.moves.map { JSONObject().put("from", it.from).put("to", it.to) }))
            .put("folders", strings(segment.changes.folders))
    }

    private fun decodeSegment(value: JSONObject): ChatSegment = when (value.getString("type")) {
        "text" -> ChatSegment.MarkdownText(value.getString("text"))
        "code" -> ChatSegment.CodeBlock(value.getString("language"), value.getString("code"), value.getString("name"))
        "create" -> ChatSegment.FileCreation(objects(value.getJSONArray("files")).map { NewWorkspaceFile(it.getString("path"), it.getString("content")) })
        "delete" -> ChatSegment.FileDeletion(readStrings(value.getJSONArray("paths")))
        "read" -> ChatSegment.WorkspaceRead(readStrings(value.getJSONArray("paths")))
        "edit" -> ChatSegment.WorkspaceEdit(WorkspaceChangeSet(
            edits = objects(value.getJSONArray("edits")).map { WorkspaceTextEdit(it.getString("path"), it.getString("content"), it.getString("hash")) },
            moves = objects(value.getJSONArray("moves")).map { WorkspaceMove(it.getString("from"), it.getString("to")) },
            folders = readStrings(value.getJSONArray("folders"))
        ))
        else -> error("Unsupported saved message segment")
    }
}
