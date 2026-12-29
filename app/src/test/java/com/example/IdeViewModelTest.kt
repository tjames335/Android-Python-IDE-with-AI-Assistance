package com.example

import android.app.Application
import android.net.Uri
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.MutableCreationExtras
import com.example.ai.AiChatViewModel
import com.example.ai.AiChatMessage
import com.example.ai.AiConversationArchive
import com.example.ai.FileAiConversationStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.WorkspaceRepository
import com.example.data.SettingsRepository
import com.example.ui.ConsoleLogType
import com.example.ui.IdeViewModel
import com.example.ui.IdeUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executors
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AtomicFileShadow::class])
class IdeViewModelTest {
    private fun withEditor(
        beforeCreate: suspend (Application) -> Unit = {},
        block: suspend (IdeViewModel, WorkspaceRepository) -> Unit
    ) {
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runBlocking(dispatcher) {
                val app = ApplicationProvider.getApplicationContext<Application>()
                beforeCreate(app)
                val model = IdeViewModel(app)
                val store = ViewModelStore().apply { put("editor", model) }
                try {
                    model.await { it.openTabs.isNotEmpty() }
                    block(model, WorkspaceRepository(app))
                } finally { store.clear() }
            }
        } finally {
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    private suspend fun IdeViewModel.await(predicate: (IdeUiState) -> Boolean) =
        withTimeout(15_000) { uiState.first(predicate) }

    @Test fun appChatFactoryRestoresSavedMessages() = withEditor { _, _ ->
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = java.io.File(app.filesDir, "ai_conversation.json")
        val messages = listOf(AiChatMessage(1, true, "previous conversation"))
        FileAiConversationStore(file).save(AiConversationArchive(messages, nextMessageId = 2))
        val extras = MutableCreationExtras().apply { this[APPLICATION_KEY] = app }
        val chat = AiChatViewModel.Factory.create(AiChatViewModel::class, extras)
        val holder = ViewModelStore().apply { put("chat", chat) }
        try {
            val restored = withTimeout(10_000) { chat.uiState.first { !it.isLoadingConversation } }
            assertEquals(messages, restored.messages)
        } finally { holder.clear() }
    }

    @Test fun shareUsesRequestedFileAndPreservesUnsavedEditor() = withEditor { model, repo ->
        val active = model.uiState.value.activeFilePath
        model.onEditorValueChange(TextFieldValue("private = 42"))
        repo.writeFile("other.py", "public = 1")
        assertEquals("public = 1", model.codeForSharing("other.py"))
        assertEquals("private = 42", model.codeForSharing(active))
        assertNull(model.codeForSharing("image.png"))
        assertNull(model.tryAiEditorContext("missing.py"))
        assertEquals(active, model.uiState.value.activeFilePath)
        assertEquals("private = 42", model.uiState.value.editorValue.text)
    }

    @Test fun findSelectionSurvivesTabChanges() = withEditor { model, _ ->
        val path = model.uiState.value.activeFilePath
        model.onEditorValueChange(TextFieldValue("answer = 42"))
        model.updateFindQuery("42")
        model.findNext()
        model.openFile("algorithms.py")
        model.await { it.activeFilePath == "algorithms.py" }
        model.openFile(path)
        assertEquals("42", model.buildAiEditorContext().selectedText)
    }

    @Test fun interactiveInputWorksBeforeRunningAnyScript() = withEditor { model, _ ->
        model.submitConsoleInput("print(input('Name?'))")
        model.await { it.waitingInputPrompt == "Name?" }
        model.submitConsoleInput("Ada")
        model.await { state -> state.consoleLines.any { it.type == ConsoleLogType.STDOUT && it.text == "Ada" } }
    }

    @Test fun consolePrintWorksWithVariablesFromFinishedScript() = withEditor { model, _ ->
        model.onEditorValueChange(TextFieldValue("answer = 42\n"))
        model.runActiveScript()
        model.await { it.lastStatusText.startsWith("Exit 0") }
        assertFalse(model.uiState.value.isRunning)
        model.submitConsoleInput("print(answer)")
        model.await { state -> state.consoleLines.any { it.type == ConsoleLogType.STDOUT && it.text == "42" } }
    }

    @Test fun duplicateIncludesUnsavedText() = withEditor { model, repo ->
        model.onEditorValueChange(TextFieldValue("answer = 42\n"))
        model.duplicateFile("main.py")
        model.await { it.activeFilePath == "main_copy.py" }
        assertEquals("answer = 42\n", repo.readFile("main_copy.py"))
    }

    @Test fun importingAudioKeepsTheActiveEditorAndPreservesTheFile() = withEditor { model, repo ->
        val app = ApplicationProvider.getApplicationContext<Application>()
        val uri = Uri.parse("content://test/recording.mp3")
        val bytes = ByteArray(524_288) { (it % 256).toByte() }
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        val active = model.uiState.value.activeFilePath
        val text = model.uiState.value.editorValue.text
        model.importFile(app.contentResolver, uri)
        model.await { it.toastMessage?.startsWith("Imported recording.mp3 into workspace") == true }
        assertEquals(active, model.uiState.value.activeFilePath)
        assertEquals(text, model.uiState.value.editorValue.text)
        assertFalse(model.uiState.value.openTabs.contains("recording.mp3"))
        assertArrayEquals(bytes, repo.resolveWorkspaceFile("recording.mp3").readBytes())
        model.openFile("recording.mp3")
        model.await { it.toastMessage == "recording.mp3 is an asset, not an editable text file" }
        assertEquals(active, model.uiState.value.activeFilePath)
    }

    @Test fun restartingWithAudioAsTheLastSelectedFileOpensASafeFallback() = withEditor(
        beforeCreate = { app ->
            WorkspaceRepository(app).resolveWorkspaceFile("recording.mp3").writeBytes(byteArrayOf(73, 68, 51, 0))
            SettingsRepository(app).updateLastOpenedFile("recording.mp3")
        }
    ) { model, _ ->
        assertEquals("main.py", model.uiState.value.activeFilePath)
        assertFalse(model.uiState.value.openTabs.contains("recording.mp3"))
    }

    @Test fun switchingTabsDoesNotCancelTheOtherTabsAutosave() = withEditor { model, repo ->
        model.openFile("main.py")
        model.await { it.activeFilePath == "main.py" }
        model.onEditorValueChange(TextFieldValue("first = 1\n"))
        model.openFile("algorithms.py")
        model.await { it.activeFilePath == "algorithms.py" }
        model.onEditorValueChange(TextFieldValue("second = 2\n"))
        model.await { it.dirtyPaths.isEmpty() }
        assertEquals("first = 1\n", repo.readFile("main.py"))
        assertEquals("second = 2\n", repo.readFile("algorithms.py"))
    }

    @Test fun folderRenamePreservesOpenChildEditsWithoutRecreatingTheOldPath() = withEditor { model, repo ->
        model.createNewFile("child.py", "original")
        model.await { it.activeFilePath == "original/child.py" }
        model.onEditorValueChange(TextFieldValue("answer = 42\n"))
        model.renameEntry("original", "renamed")
        model.await { it.activeFilePath == "renamed/child.py" }
        delay(1100)
        assertEquals("answer = 42\n", repo.readFile("renamed/child.py"))
        assertFalse(repo.resolveWorkspaceFile("original").exists())
        assertFalse(model.uiState.value.openTabs.any { it.startsWith("original/") })
    }

    @Test fun engineSwitchKeepsEditorAndProtectsRunningScript() = withEditor { model, _ ->
        assertFalse(model.uiState.value.useCPython)
        val source = TextFieldValue("name = input('Name: ')\n")
        model.onEditorValueChange(source)
        model.selectCPython(true)
        assertTrue(model.uiState.value.useCPython)
        model.selectCPython(false)
        assertEquals(source.text, model.uiState.value.editorValue.text)
        model.runActiveScript()
        model.await { it.waitingInputPrompt != null }
        model.selectCPython(true)
        assertFalse(model.uiState.value.useCPython)
        model.submitConsoleInput("Ada")
        model.await { !it.isRunning }
        assertTrue(model.uiState.value.lastStatusText.startsWith("Exit 0"))
    }

    @Test fun stoppingInputWaitAllowsTheNextReplCommand() = withEditor { model, _ ->
        model.onEditorValueChange(TextFieldValue("name = input('Name: ')\n"))
        model.runActiveScript()
        model.await { it.waitingInputPrompt != null }
        model.stopExecution()
        model.await { !it.isRunning }
        delay(50)
        model.submitConsoleInput("1 + 2")
        model.await { state -> state.consoleLines.any { it.text == "3" } }
        assertNull(model.uiState.value.waitingInputPrompt)
    }

    @Test fun formattingPreservesTheLoopAndCanBeUndoneWithoutLosingAutosave() = withEditor { model, repo ->
        val path = model.uiState.value.activeFilePath
        val source = "for i in range(3):\n print(i)\n"
        model.onEditorValueChange(TextFieldValue(source))
        model.formatIndentation()
        assertEquals("for i in range(3):\n    print(i)\n", model.uiState.value.editorValue.text)
        model.undo()
        assertEquals(source, model.uiState.value.editorValue.text)
        model.await { !it.isDirty }
        assertEquals(source, repo.readFile(path))
    }

    @Test fun formattingAmbiguousIndentationReportsTheProblemAndKeepsTheFile() = withEditor { model, _ ->
        val source = "if True:\n    if True:\n      print(1)\n   print(2)"
        model.onEditorValueChange(TextFieldValue(source))
        model.formatIndentation()
        assertEquals(source, model.uiState.value.editorValue.text)
        assertTrue(model.uiState.value.toastMessage!!.contains("Inconsistent indentation on line 4"))
    }

    @Test fun undoAndRedoAreAutosavedAfterThePreviousSaveCompleted() = withEditor { model, repo ->
        val path = model.uiState.value.activeFilePath
        val original = model.uiState.value.editorValue.text
        model.onEditorValueChange(TextFieldValue("answer = 42\n"))
        model.await { !it.isDirty }
        model.undo()
        model.await { !it.isDirty }
        assertEquals(original, repo.readFile(path))
        model.redo()
        model.await { !it.isDirty }
        assertEquals("answer = 42\n", repo.readFile(path))
    }

    @Test fun openingAMissingFileReportsAnErrorWithoutCreatingABlankTab() = withEditor { model, repo ->
        val active = model.uiState.value.activeFilePath
        model.openFile("missing.py")
        model.await { it.toastMessage?.contains("missing.py") == true }
        assertEquals(active, model.uiState.value.activeFilePath)
        assertFalse(model.uiState.value.openTabs.contains("missing.py"))
        assertFalse(repo.resolveWorkspaceFile("missing.py").exists())
    }

    @Test fun deletingADirtyOpenFolderDoesNotRecreateItOnAutosave() = withEditor { model, repo ->
        model.createNewFile("child.py", "discarded")
        model.await { it.activeFilePath == "discarded/child.py" }
        model.onEditorValueChange(TextFieldValue("answer = 42\n"))
        model.deleteEntry("discarded")
        model.await { it.entries.none { entry -> entry.relativePath == "discarded" } }
        delay(1100)
        assertFalse(repo.resolveWorkspaceFile("discarded").exists())
        assertFalse(model.uiState.value.openTabs.any { it.startsWith("discarded/") })
    }

    @Test fun stoppingRunningScriptDoesNotReportConsoleError() = withEditor { model, _ ->
        model.onEditorValueChange(TextFieldValue("choice = input('Choose: ')\n"))
        model.runActiveScript()
        model.await { it.waitingInputPrompt != null }
        model.stopExecution()
        model.await { !it.isRunning }
        assertNull(model.uiState.value.errorLine)
        assertEquals("Interrupted", model.uiState.value.lastStatusText)
        assertTrue(model.uiState.value.consoleLines.none { it.type == ConsoleLogType.STDERR })
        assertFalse(model.buildAiEditorContext().hasConsoleError)
        assertFalse(model.prepareAiEditorContext(model.uiState.value.activeFilePath).hasConsoleError)
    }

    @Test fun stoppingScriptAfterEarlierErrorClearsErrorContext() = withEditor { model, _ ->
        model.onEditorValueChange(TextFieldValue("x = 1 / 0\n"))
        model.runActiveScript()
        model.await { !it.isRunning && it.errorLine != null }
        assertTrue(model.buildAiEditorContext().hasConsoleError)
        delay(100)

        model.onEditorValueChange(TextFieldValue("choice = input('Choose: ')\n"))
        model.runActiveScript()
        model.await { it.waitingInputPrompt != null }
        model.stopExecution()
        model.await { !it.isRunning }

        assertNull(model.uiState.value.errorLine)
        assertEquals("Interrupted", model.uiState.value.lastStatusText)
        assertFalse(model.buildAiEditorContext().hasConsoleError)
        assertFalse(model.prepareAiEditorContext(model.uiState.value.activeFilePath).hasConsoleError)
    }

    @Test fun renamedImageCannotBeSavedAsAnEmptyTextBuffer() = withEditor { model, repo ->
        val bytes = byteArrayOf(0, 1, 2, -1)
        repo.resolveWorkspaceFile("picture.png").writeBytes(bytes)
        model.openFile("picture.png")
        model.await { it.activeFilePath == "picture.png" }
        model.renameEntry("picture.png", "picture.txt")
        model.await { state -> state.entries.any { it.relativePath == "picture.txt" } }
        assertFalse("picture.txt" in model.uiState.value.openTabs)
        assertArrayEquals(bytes, repo.resolveWorkspaceFile("picture.txt").readBytes())
    }

    @Test fun executionRefreshesExistingAndNewFiles() = withEditor { model, repo ->
        val script = model.uiState.value.activeFilePath
        repo.writeFile("output.txt", "old")
        model.openFile("output.txt")
        model.await { it.activeFilePath == "output.txt" }
        model.openFile(script)
        model.onEditorValueChange(TextFieldValue("open('output.txt','w').write('new')\n"))
        model.runActiveScript()
        model.await { !it.isRunning && it.lastStatusText.startsWith("Exit 0") }
        model.openFile("output.txt")
        assertEquals("new", model.uiState.value.editorValue.text)
        model.submitConsoleInput("open('created.txt','w').close()")
        model.await { state -> state.entries.any { it.relativePath == "created.txt" } }
        assertEquals("new", repo.readFile("output.txt"))
    }

    @Test fun replPlotsBeforeFirstRun() = withEditor { model, _ ->
        model.submitConsoleInput("import matplotlib.pyplot as plt")
        model.await { !it.isRunning && it.consoleLines.any { line -> line.type == ConsoleLogType.REPL_IN } }
        model.submitConsoleInput("plt.plot([1,2])")
        model.await { !it.isRunning && it.consoleLines.count { line -> line.type == ConsoleLogType.REPL_IN } == 2 }
        model.submitConsoleInput("plt.show()")
        model.await { it.plots.isNotEmpty() }
    }

    @Test fun oldTracebackOpensOriginalTab() = withEditor { model, _ ->
        val path = model.uiState.value.activeFilePath
        model.onEditorValueChange(TextFieldValue("a = 1\nx = 1 / 0\n"))
        model.runActiveScript()
        model.await { !it.isRunning && it.errorLine != null }
        val error = model.uiState.value.consoleLines.first { it.jumpToLine != null }
        model.openFile("algorithms.py")
        model.await { it.activeFilePath == "algorithms.py" }
        model.jumpToLine(error)
        model.await { it.activeFilePath == path && it.editorValue.selection.start == 6 }
    }

    @Test fun quickActionsCheckOriginalContentAndFileIdentity() = withEditor { model, repo ->
        val path = model.uiState.value.activeFilePath
        val original = model.prepareAiEditorContext(path)
        suspend fun attempt(): Result<String> {
            val result = CompletableDeferred<Result<String>>()
            model.applyAiEditToFile(path, "stale", original) { result.complete(it) }
            return withTimeout(10000) { result.await() }
        }
        model.onEditorValueChange(TextFieldValue("new edit"))
        assertTrue(attempt().isFailure)
        assertEquals("new edit", model.uiState.value.editorValue.text)
        model.deleteEntry(path)
        model.await { path !in it.openTabs }
        repo.writeFile(path, original.fileContent)
        assertTrue(attempt().isFailure)
        assertEquals(original.fileContent, repo.readFile(path))
    }

    @Test fun scriptCreationReportsActualPathAndFailures() = withEditor { model, repo ->
        suspend fun create(name: String): Result<String> {
            val result = CompletableDeferred<Result<String>>()
            model.createNewScriptFromAi(name, "pass") { result.complete(it) }
            return withTimeout(10000) { result.await() }
        }
        val actual = create("main.py").getOrThrow()
        assertEquals("main_2.py", actual)
        assertEquals("pass\n", repo.readFile(actual))
        assertTrue(create("../bad.py").isFailure)
    }

    @Test fun dotFilesRemainVisibleAndRenamesUseDeletionRules() = withEditor { _, repo ->
        repo.createFile(".config/.env", "x=1")
        val entries = repo.listAllEntries().map { it.relativePath }
        assertTrue(".config/.env" in entries)
        assertFalse(".pypocket_init" in entries)
        assertTrue(runCatching { repo.renameEntry(".config/.env", "bad:name") }.isFailure)
        assertEquals("x=1", repo.readFile(".config/.env"))
    }
}
