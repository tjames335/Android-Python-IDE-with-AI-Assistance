package com.example.ai

import androidx.lifecycle.ViewModelStore
import com.example.data.NewWorkspaceFile
import com.example.data.WorkspaceChangeSet
import com.example.data.WorkspaceMove
import com.example.data.WorkspaceTextEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiConversationTest {
    private val messages = listOf(
        AiChatMessage(1, true, "Hello မြန်မာ 🌍"),
        AiChatMessage(2, false, "```python\nprint('hello')\n```", segments = listOf(ChatSegment.CodeBlock("python", "print('hello')", "hello.py"))),
        AiChatMessage(3, true, "Another question")
    )
    private fun archive() = AiConversationArchive(messages, listOf(
        AiHistoryEntry(1, GeminiMessage("user", "Hello with full file context")),
        AiHistoryEntry(2, GeminiMessage("model", "print('hello')"), 1)
    ), 4)

    private class MemoryStore(var archive: AiConversationArchive) : AiConversationStore {
        var saveFailure = false
        var loadFailure = false
        override fun load(): AiConversationArchive {
            check(!loadFailure) { "unreadable" }
            return archive
        }
        override fun save(archive: AiConversationArchive) {
            check(!saveFailure) { "disk full" }
            this.archive = archive
        }
    }

    private fun editorTest(block: suspend TestScope.(AiChatViewModel, MemoryStore, ViewModelStore) -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = MemoryStore(archive())
        val holder = ViewModelStore()
        try {
            val model = AiChatViewModel(store, dispatcher) { testScheduler.currentTime }
            holder.put("chat", model)
            assertTrue(model.uiState.value.isLoadingConversation)
            runCurrent()
            block(model, store, holder)
        } finally { holder.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun restoresMessagesCodeAndContextWithoutGenerating() = editorTest { model, _, _ ->
        assertEquals(messages, model.uiState.value.messages)
        assertFalse(model.uiState.value.isGenerating)
        assertFalse(model.uiState.value.isLoadingConversation)
    }

    @Test fun individualDeletionPersistsImmediatelyAndUndoRestoresItsOriginalPosition() = editorTest { model, store, _ ->
        model.deleteMessage(1)
        runCurrent()
        assertEquals(listOf(2L, 3L), store.archive.messages.map { it.id })
        assertEquals(listOf(1L), model.uiState.value.deletedMessageIds)
        assertFalse(store.archive.history.any { it.messageId == 1L })
        advanceTimeBy(4_999)
        model.undoMessageDeletion(1)
        runCurrent()
        assertEquals(archive(), store.archive)
        assertTrue(model.uiState.value.deletedMessageIds.isEmpty())
    }

    @Test fun undoCannotRestoreAMessageAtOrAfterFiveSeconds() = editorTest { model, store, _ ->
        model.deleteMessage(2)
        runCurrent()
        advanceTimeBy(5_000)
        model.undoMessageDeletion(2)
        runCurrent()
        assertEquals(listOf(1L, 3L), store.archive.messages.map { it.id })
        assertTrue(model.uiState.value.deletedMessageIds.isEmpty())
    }

    @Test fun eachDeletionHasItsOwnFiveSecondUndoWindow() = editorTest { model, store, _ ->
        model.deleteMessage(1)
        advanceTimeBy(1_000)
        model.deleteMessage(2)
        advanceTimeBy(3_999)
        model.undoMessageDeletion(1)
        runCurrent()
        assertEquals(listOf(1L, 3L), store.archive.messages.map { it.id })
        assertEquals(listOf(2L), model.uiState.value.deletedMessageIds)
        advanceTimeBy(1_001)
        model.undoMessageDeletion(2)
        runCurrent()
        assertEquals(listOf(1L, 3L), store.archive.messages.map { it.id })
    }

    @Test fun deleteAllErasesHistoryAndCancelsEveryUndo() = editorTest { model, store, _ ->
        model.deleteMessage(1)
        model.clearConversation()
        runCurrent()
        assertTrue(store.archive.messages.isEmpty())
        assertTrue(store.archive.history.isEmpty())
        assertTrue(model.uiState.value.deletedMessageIds.isEmpty())
        model.undoMessageDeletion(1)
        advanceTimeBy(6_000)
        runCurrent()
        assertTrue(store.archive.messages.isEmpty())
    }

    @Test fun savedDeletionSurvivesCreatingANewViewModel() = editorTest { model, store, holder ->
        model.deleteMessage(2)
        runCurrent()
        val restored = AiChatViewModel(store, StandardTestDispatcher(testScheduler)) { testScheduler.currentTime }
        holder.put("restored", restored)
        runCurrent()
        assertEquals(listOf(1L, 3L), restored.uiState.value.messages.map { it.id })
        assertTrue(restored.uiState.value.deletedMessageIds.isEmpty())
        assertEquals(4L, store.archive.nextMessageId)
    }

    @Test fun storageWriteFailureIsReported() = editorTest { model, store, _ ->
        store.saveFailure = true
        model.deleteMessage(1)
        runCurrent()
        assertTrue(model.uiState.value.errorMessage!!.contains("Could not save"))
    }

    @Test fun finishingTheActivityFlushesTheLatestQueuedDeletion() = editorTest { model, store, holder ->
        model.deleteMessage(1)
        model.undoMessageDeletion(1)
        model.deleteMessage(2)
        holder.clear()
        runCurrent()
        assertEquals(listOf(1L, 3L), store.archive.messages.map { it.id })
    }

    @Test fun unreadableArchiveIsPreservedUntilAnExplicitDeleteAll() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = MemoryStore(archive()).apply { loadFailure = true }
        val holder = ViewModelStore()
        try {
            val model = AiChatViewModel(store, dispatcher)
            holder.put("chat", model)
            runCurrent()
            assertTrue(model.uiState.value.conversationLoadFailed)
            model.deleteMessage(1)
            assertEquals(archive(), store.archive)
            model.clearConversation()
            runCurrent()
            assertFalse(model.uiState.value.conversationLoadFailed)
            assertTrue(store.archive.messages.isEmpty())
        } finally { holder.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun codecPreservesEverySegmentAndCompletedActionWithoutReparsing() {
        val segments = listOf(
            ChatSegment.MarkdownText("Creation stopped. ```pypocket-files"),
            ChatSegment.CodeBlock("python", "print('🌍')\n", "nested/demo.py"),
            ChatSegment.FileCreation(listOf(NewWorkspaceFile("empty.txt", ""))),
            ChatSegment.FileDeletion(listOf("old/")), ChatSegment.WorkspaceRead(listOf(".")),
            ChatSegment.WorkspaceEdit(WorkspaceChangeSet(
                listOf(WorkspaceTextEdit("main.py", "", "a".repeat(64))), listOf(WorkspaceMove("old", "new")), listOf("tests")
            ))
        )
        val message = AiChatMessage(7, false, "raw text", "Stopped", segments, "main.py",
            listOf("empty.txt"), listOf("old"), listOf("Moved old → new"))
        val archive = AiConversationArchive(listOf(message), emptyList(), 9)
        assertEquals(archive, AiConversationCodec.decode(AiConversationCodec.encode(archive)))
    }

    @Test fun malformedAndUnsupportedArchivesFailInsteadOfSilentlyErasingHistory() {
        assertThrows(Exception::class.java) { AiConversationCodec.decode("broken") }
        assertThrows(IllegalArgumentException::class.java) { AiConversationCodec.decode("""{"version":99}""") }
    }
}
