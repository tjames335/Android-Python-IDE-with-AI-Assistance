package com.example.ui

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiEditorContext
import com.example.data.EditorSettings
import com.example.data.SettingsRepository
import com.example.data.WorkspaceEntry
import com.example.data.WorkspaceRepository
import com.example.data.NewWorkspaceFile
import com.example.data.WorkspacePaths
import com.example.data.WorkspaceFileDeleter
import com.example.data.WorkspaceChanges
import com.example.data.WorkspaceChangeSet
import com.example.data.WorkspaceChangeResult
import com.example.data.WorkspaceChangeException
import com.example.data.WorkspaceReadResult
import com.example.data.UnsupportedEditorFileException
import com.example.editor.CompletionSuggestion
import com.example.editor.PythonAutocompleteEngine
import com.example.editor.PythonIndentationHelper
import com.example.python.PlotBitmapExporter
import com.example.python.PyInterpreter
import com.example.python.PyPlotFigure
import com.example.python.PyRuntimeError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ConsoleLogType { STDOUT, STDERR, STDIN, SYSTEM, REPL_IN, REPL_OUT }

data class ConsoleLine(
    val id: Long,
    val text: String,
    val type: ConsoleLogType,
    val jumpToLine: Int? = null,
    val sourcePath: String? = null
)

enum class ConsoleMode { COLLAPSED, SPLIT, EXPANDED }

data class TabBuffer(
    val relativePath: String,
    val value: TextFieldValue,
    val savedText: String,
    val undoStack: List<TextFieldValue> = emptyList(),
    val redoStack: List<TextFieldValue> = emptyList()
) {
    val isDirty: Boolean get() = value.text != savedText
}

val IdeUiState.consoleStatus: String
    get() = if (useCPython) "CPython · $lastStatusText" else lastStatusText

data class IdeUiState(
    val useCPython: Boolean = false,
    val entries: List<WorkspaceEntry> = emptyList(),
    val openTabs: List<String> = emptyList(),
    val activeFilePath: String = "main.py",
    val editorValue: TextFieldValue = TextFieldValue(""),
    val isDirty: Boolean = false,
    val dirtyPaths: Set<String> = emptySet(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val autocomplete: PythonAutocompleteEngine.AutocompleteResult? = null,
    val errorLine: Int? = null,
    val consoleLines: List<ConsoleLine> = emptyList(),
    val consoleMode: ConsoleMode = ConsoleMode.SPLIT,
    val isRunning: Boolean = false,
    val waitingInputPrompt: String? = null,
    val lastStatusText: String = "Ready",
    val settings: EditorSettings = EditorSettings(),
    val searchQuery: String = "",
    val showFindBar: Boolean = false,
    val findQuery: String = "",
    val replaceQuery: String = "",
    val toastMessage: String? = null,
    val plots: List<PyPlotFigure> = emptyList(),
    val nativeCharts: List<String> = emptyList(),
    val imageReloadNonce: Int = 0
)

class IdeViewModel(application: Application) : AndroidViewModel(application) {
    // Invalidate pending quick actions even if a new file at the same path has identical text.
    private val generations = mutableMapOf<String, Long>()
    private fun generation(path: String) = generations.getOrPut(path) { 0L }
    private fun invalidatePath(path: String) {
        generations.keys.filter { it == path || it.startsWith("$path/") }.forEach {
            generations[it] = generation(it) + 1
        }
    }

    private val workspaceRepo = WorkspaceRepository(application)
    private val settingsRepo = SettingsRepository(application)

    private val _uiState = MutableStateFlow(IdeUiState())
    val uiState: StateFlow<IdeUiState> = _uiState.asStateFlow()

    private val tabBuffers = LinkedHashMap<String, TabBuffer>()
    private val autoSaveJobs = mutableMapOf<String, Job>()
    private val saveMutex = Mutex()
    private var openRequestId = 0L
    private var runJob: Job? = null
    private var pendingInputDeferred: CompletableDeferred<String>? = null
    private var lineIdCounter = 1L
    private val consoleQueueLock = Any()
    private val pendingConsoleQueue = ArrayDeque<ConsoleLine>()
    private var replInterpreter: PyInterpreter? = null
    private val cpython = com.example.runtime.CPythonSession(application)

    init {
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
        viewModelScope.launch {
            val entries = refreshWorkspaceSync()
            val initialSettings = settingsRepo.settingsFlow.first()
            val allFiles = entries.filter { !it.isDirectory }
            val candidates = (listOfNotNull(
                allFiles.find { it.relativePath == initialSettings.lastOpenedFile },
                allFiles.find { it.relativePath == "main.py" }
            ) + allFiles).distinctBy { it.relativePath }
            var opened = false
            for (entry in candidates) {
                try {
                    openFileSync(entry.relativePath)
                    opened = true
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A previously selected asset or missing file must not prevent app startup.
                }
            }
            if (!opened) {
                _uiState.update { it.copy(activeFilePath = "", editorValue = TextFieldValue("")) }
            }
            appendConsole("PyPocket Kotlin runtime ready · Python subset", ConsoleLogType.SYSTEM)
        }
    }

    fun refreshWorkspace() {
        viewModelScope.launch {
            refreshWorkspaceSync()
        }
    }

    private suspend fun refreshWorkspaceSync(): List<WorkspaceEntry> {
        val entries = workspaceRepo.listAllEntries()
        _uiState.update { it.copy(entries = entries) }
        return entries
    }

    fun openFile(relativePath: String) {
        val requestId = ++openRequestId
        val existing = tabBuffers[relativePath]
        if (existing != null) {
            syncBufferToState(existing)
            viewModelScope.launch { settingsRepo.updateLastOpenedFile(relativePath) }
            return
        }
        viewModelScope.launch {
            try {
                openFileSync(relativePath, requestId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showToast(error.message ?: "Could not open file")
            }
        }
    }

    fun isImageFile(relativePath: String): Boolean {
        val ext = relativePath.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    fun resolveWorkspaceFile(relativePath: String): java.io.File =
        workspaceRepo.resolveWorkspaceFile(relativePath)

    private suspend fun openFileSync(relativePath: String, requestId: Long = ++openRequestId) {
        // Opening and filesystem mutations share a lock so a delayed read cannot reopen a deleted path.
        saveMutex.withLock {
            if (requestId != openRequestId) return
            val buffer = tabBuffers[relativePath] ?: run {
                val content = if (isImageFile(relativePath)) {
                    require(workspaceRepo.resolveWorkspaceFile(relativePath).isFile) { "File no longer exists" }
                    ""
                } else workspaceRepo.readFile(relativePath)
                if (requestId != openRequestId) return
                TabBuffer(relativePath, TextFieldValue(content, TextRange(0)), content)
                    .also { tabBuffers[relativePath] = it }
            }
            syncBufferToState(buffer)
        }
        settingsRepo.updateLastOpenedFile(relativePath)
    }

    fun closeTab(relativePath: String) {
        ++openRequestId
        viewModelScope.launch {
            autoSaveJobs.remove(relativePath)?.cancel()
            while (tabBuffers[relativePath]?.isDirty == true && !isImageFile(relativePath)) {
                if (!saveFile(relativePath, silent = true)) return@launch
            }
            tabBuffers.remove(relativePath)
            val remaining = tabBuffers.keys.toList()
            if (remaining.isEmpty()) {
                _uiState.update {
                    it.copy(
                        openTabs = emptyList(),
                        activeFilePath = "",
                        editorValue = TextFieldValue(""),
                        isDirty = false,
                        dirtyPaths = emptySet(),
                        canUndo = false,
                        canRedo = false,
                        autocomplete = null,
                        errorLine = null
                    )
                }
            } else {
                val next = if (_uiState.value.activeFilePath == relativePath) remaining.last() else _uiState.value.activeFilePath
                tabBuffers[next]?.let { syncBufferToState(it) }
                if (next in tabBuffers) settingsRepo.updateLastOpenedFile(next)
            }
        }
    }

    fun onEditorValueChange(incoming: TextFieldValue) {
        val active = _uiState.value.activeFilePath
        if (active.isEmpty() || isImageFile(active)) return
        val curBuf = tabBuffers[active] ?: return
        val oldVal = curBuf.value
        val settings = _uiState.value.settings

        val processed = PythonAutocompleteEngine.processEdit(
            oldVal = oldVal,
            newVal = incoming,
            tabWidth = settings.tabWidth,
            autoClosePairs = settings.autoClosePairs
        )

        val textChanged = processed.text != oldVal.text
        val newUndo = if (textChanged) (curBuf.undoStack + oldVal).takeLast(60) else curBuf.undoStack
        val newRedo = if (textChanged) emptyList() else curBuf.redoStack

        val updatedBuf = curBuf.copy(
            value = processed,
            undoStack = newUndo,
            redoStack = newRedo
        )
        tabBuffers[active] = updatedBuf

        val suggestions = if (processed.selection.collapsed) {
            PythonAutocompleteEngine.suggest(processed.text, processed.selection.start)
        } else null

        _uiState.update {
            val nextDirty = if (updatedBuf.isDirty) it.dirtyPaths + active else it.dirtyPaths - active
            it.copy(
                editorValue = processed,
                isDirty = updatedBuf.isDirty,
                dirtyPaths = nextDirty,
                canUndo = updatedBuf.undoStack.isNotEmpty(),
                canRedo = updatedBuf.redoStack.isNotEmpty(),
                autocomplete = suggestions,
                errorLine = if (textChanged) null else it.errorLine
            )
        }

        if (textChanged) {
            scheduleAutoSave(active)
        }
    }

    private fun scheduleAutoSave(path: String) {
        autoSaveJobs[path]?.cancel()
        autoSaveJobs[path] = viewModelScope.launch {
            delay(900)
            // Once writing starts, a subsequent keystroke must not cancel the saved-text update.
            autoSaveJobs.remove(path)
            saveFile(path, silent = true)
        }
    }

    fun saveActiveFile(silent: Boolean = false) {
        val active = _uiState.value.activeFilePath
        if (active.isNotEmpty()) {
            viewModelScope.launch { saveFile(active, silent) }
        }
    }

    fun saveAllFiles() {
        viewModelScope.launch {
            tabBuffers.keys.toList().forEach { path ->
                autoSaveJobs.remove(path)?.cancel()
                if (tabBuffers[path]?.isDirty == true) saveFile(path, silent = true)
            }
        }
    }

    // Caller holds saveMutex. A script can change any tab, including its own source file.
    private suspend fun reloadCleanBuffer(path: String): Boolean {
        val before = tabBuffers[path] ?: return false
        if (before.isDirty || isImageFile(path)) return true
        val disk = workspaceRepo.readFile(path)
        val current = tabBuffers[path] ?: return false
        if (current.isDirty || current.savedText == disk) return true
        val updated = TabBuffer(path, TextFieldValue(disk, TextRange(current.value.selection.end.coerceAtMost(disk.length))), disk)
        tabBuffers[path] = updated
        if (_uiState.value.activeFilePath == path) syncBufferToState(updated)
        return true
    }

    private suspend fun refreshAfterExecution() = withContext(kotlinx.coroutines.NonCancellable) {
        saveMutex.withLock {
            for (path in tabBuffers.keys.toList()) {
                try { reloadCleanBuffer(path) }
                catch (e: java.io.IOException) { showToast("Cannot reload $path: ${e.message}") }
                catch (e: IllegalArgumentException) { showToast("Cannot reload $path: ${e.message}") }
            }
            refreshWorkspaceSync()
            _uiState.update { it.copy(imageReloadNonce = it.imageReloadNonce + 1) }
        }
    }

    private suspend fun saveFile(path: String, silent: Boolean): Boolean {
        if (isImageFile(path)) return true
        return saveMutex.withLock {
            val buf = tabBuffers[path] ?: return true
            try {
                if (!buf.isDirty) {
                    if (!reloadCleanBuffer(path)) return false
                } else workspaceRepo.writeFile(path, buf.value.text, buf.savedText)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showToast("Could not save $path: ${error.message}")
                return false
            }
            // Disk IO may suspend while newer edits arrive. Preserve their text and undo history.
            val current = tabBuffers[path] ?: return true
            val savedBuf = if (buf.isDirty) current.copy(savedText = buf.value.text) else current
            tabBuffers[path] = savedBuf
            _uiState.update { state ->
                state.copy(
                    isDirty = if (state.activeFilePath == path) savedBuf.isDirty else state.isDirty,
                    dirtyPaths = if (savedBuf.isDirty) state.dirtyPaths + path else state.dirtyPaths - path,
                    toastMessage = if (silent) state.toastMessage else "Saved $path"
                )
            }
            val alreadyListed = _uiState.value.entries.any { it.relativePath == path }
            if (!silent || !alreadyListed) refreshWorkspaceSync()
            true
        }
    }

    fun applyCompletion(suggestion: CompletionSuggestion) {
        val result = _uiState.value.autocomplete ?: return
        val cur = _uiState.value.editorValue
        val next = PythonAutocompleteEngine.applySuggestion(cur, result, suggestion)
        applyProgrammaticEdit(next)
    }

    fun insertSymbol(symbol: String, cursorBack: Int = 0) {
        val cur = _uiState.value.editorValue
        val text = cur.text
        val start = cur.selection.min
        val end = cur.selection.max
        val actualInsert = if (symbol == "\t") " ".repeat(_uiState.value.settings.tabWidth) else symbol
        val nextText = text.substring(0, start) + actualInsert + text.substring(end)
        val nextCursor = (start + actualInsert.length - cursorBack).coerceIn(0, nextText.length)
        applyProgrammaticEdit(TextFieldValue(nextText, TextRange(nextCursor)))
    }

    fun insertSnippet(code: String) {
        val cur = _uiState.value.editorValue
        val text = cur.text
        val start = cur.selection.min
        val end = cur.selection.max
        val prefix = if (start > 0 && text[start - 1] != '\n') "\n" else ""
        val nextText = text.substring(0, start) + prefix + code + "\n" + text.substring(end)
        val nextCursor = start + prefix.length + code.length + 1
        applyProgrammaticEdit(TextFieldValue(nextText, TextRange(nextCursor)))
    }

    fun toggleCommentCurrentLine() {
        val cur = _uiState.value.editorValue
        val text = cur.text
        val cursor = cur.selection.start.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let { if (cursor == 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', cursor).let { if (it == -1) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        val trimmed = line.trimStart()
        val indent = line.takeWhile { it == ' ' || it == '\t' }
        val newLine = if (trimmed.startsWith("# ")) {
            indent + trimmed.removePrefix("# ")
        } else if (trimmed.startsWith("#")) {
            indent + trimmed.removePrefix("#")
        } else {
            "$indent# $trimmed"
        }
        val nextText = text.substring(0, lineStart) + newLine + text.substring(lineEnd)
        val delta = newLine.length - line.length
        applyProgrammaticEdit(TextFieldValue(nextText, TextRange((cursor + delta).coerceIn(lineStart, nextText.length))))
    }

    fun indentSelection() {
        val cur = _uiState.value.editorValue
        val next = PythonIndentationHelper.indentLines(cur, _uiState.value.settings.tabWidth)
        if (next.text != cur.text) applyProgrammaticEdit(next)
    }

    fun dedentSelection() {
        val cur = _uiState.value.editorValue
        val next = PythonIndentationHelper.dedentLines(cur, _uiState.value.settings.tabWidth)
        if (next.text != cur.text) applyProgrammaticEdit(next)
    }

    fun formatIndentation() {
        val cur = _uiState.value.editorValue
        val formatted = try {
            PythonIndentationHelper.formatIndentation(cur, _uiState.value.settings.tabWidth)
        } catch (error: IllegalArgumentException) {
            showToast(error.message ?: "Fix inconsistent indentation before formatting")
            return
        }
        if (formatted.text != cur.text) {
            applyProgrammaticEdit(formatted)
            showToast("Indentation formatted")
        } else {
            showToast("Indentation is already clean")
        }
    }

    fun insertCodeFromAi(code: String) {
        if (_uiState.value.activeFilePath.isEmpty()) return
        insertSnippet(code)
        showToast("Inserted AI code")
    }

    fun replaceCodeFromAi(code: String) {
        if (_uiState.value.activeFilePath.isEmpty()) return
        val cur = _uiState.value.editorValue
        if (!cur.selection.collapsed) {
            val start = cur.selection.min
            val end = cur.selection.max
            val nextText = cur.text.substring(0, start) + code + cur.text.substring(end)
            applyProgrammaticEdit(TextFieldValue(nextText, TextRange(start + code.length)))
            showToast("Replaced selected code")
        } else {
            applyProgrammaticEdit(TextFieldValue(code.trimEnd() + "\n", TextRange(0)))
            showToast("Applied AI code to ${_uiState.value.activeFilePath}")
        }
    }

    fun createNewScriptFromAi(
        suggestedName: String, code: String, cancelled: () -> Boolean = { false },
        onComplete: (Result<String>) -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                val path = WorkspacePaths.newFilePath(suggestedName.ifBlank { "ai_script.py" })
                val parent = path.substringBeforeLast('/', "")
                val name = path.substringAfterLast('/')
                val base = name.substringBeforeLast('.', name).ifBlank { "ai_script" }
                val existingNames = _uiState.value.entries.map { it.relativePath }.toSet()
                val prefix = if (parent.isEmpty()) "" else "$parent/"
                var candidate = prefix + if (name.endsWith(".py")) name else "$base.py"
                var suffix = 2
                while (candidate in existingNames) {
                    candidate = "$prefix${base}_${suffix++}.py"
                }
                if (cancelled()) throw CancellationException("Creation stopped")
                val entry = workspaceRepo.createFile(candidate, if (code.isEmpty()) "" else code.trimEnd() + "\n")
                refreshWorkspaceSync()
                openFileSync(entry.relativePath)
                showToast("Created ${entry.name}")
                onComplete(Result.success(entry.relativePath))
            } catch (e: Exception) {
                onComplete(Result.failure(e))
                if (e is CancellationException) throw e
                showToast(e.message ?: "Failed to create script")
            }
        }
    }

    fun createFilesFromAi(
        files: List<NewWorkspaceFile>,
        cancelled: () -> Boolean = { false },
        onComplete: (Result<List<String>>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = try {
                if (cancelled()) throw CancellationException("File creation stopped")
                require(files.none { it.relativePath in tabBuffers }) { "A requested file is already open. Choose a new path." }
                val paths = workspaceRepo.createFiles(files, cancelled)
                refreshWorkspaceSync()
                try {
                    openFileSync(paths.first())
                } catch (_: UnsupportedEditorFileException) {
                    // Creation already succeeded even when the file has no text preview.
                }
                showToast("Created ${paths.joinToString()}")
                Result.success(paths)
            } catch (cancelled: CancellationException) {
                onComplete(Result.failure(cancelled))
                throw cancelled
            } catch (error: Exception) {
                showToast(error.message ?: "Could not create files")
                // A storage failure may leave successfully created files from an earlier batch item.
                runCatching { refreshWorkspaceSync() }
                Result.failure(error)
            }
            onComplete(result)
        }
    }

    fun readWorkspaceForAi(paths: List<String>, cancelled: () -> Boolean, onComplete: (Result<WorkspaceReadResult>) -> Unit) {
        viewModelScope.launch {
            val result = try {
                if (cancelled()) throw CancellationException("Workspace read stopped")
                val buffers = tabBuffers.mapValues { it.value.value.text }
                Result.success(workspaceRepo.readWorkspace(paths, buffers))
            } catch (stopped: CancellationException) {
                onComplete(Result.failure(stopped))
                throw stopped
            } catch (error: Exception) { Result.failure(error) }
            onComplete(result)
        }
    }

    fun applyWorkspaceChangesFromAi(
        changes: WorkspaceChangeSet, cancelled: () -> Boolean = { false },
        onComplete: (Result<WorkspaceChangeResult>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = try {
                val value = performWorkspaceChanges(changes, cancelled)
                showToast(value.summary.joinToString("; "))
                Result.success(value)
            } catch (stopped: CancellationException) {
                onComplete(Result.failure(stopped))
                throw stopped
            } catch (error: Exception) {
                showToast(error.message ?: "Could not apply workspace changes")
                Result.failure(error)
            }
            onComplete(result)
        }
    }

    private suspend fun performWorkspaceChanges(changes: WorkspaceChangeSet, cancelled: () -> Boolean): WorkspaceChangeResult {
        fun validateBuffers() {
            changes.edits.forEach { edit -> tabBuffers[edit.path]?.let { buffer ->
                require(WorkspaceChanges.sha256(buffer.value.text).equals(edit.expectedSha256, ignoreCase = true)) {
                    "'${edit.path}' has newer editor changes. Ask the assistant to read it again."
                }
            } }
        }
        validateBuffers()
        val affected = tabBuffers.keys.filter { path -> changes.edits.any { it.path == path } ||
            changes.moves.any { path == it.from || path.startsWith("${it.from}/") } }
        try {
            for (path in affected) {
                autoSaveJobs.remove(path)?.cancel()
                if (tabBuffers[path]?.isDirty == true) check(saveFile(path, silent = true)) { "Could not save '$path' before moving/editing it" }
            }
            return saveMutex.withLock {
                validateBuffers()
                val baseline = tabBuffers.toMap()
                try {
                    workspaceRepo.applyWorkspaceChanges(changes, cancelled).also { synchronizeWorkspaceChanges(it, changes, baseline) }
                } catch (partial: WorkspaceChangeException) {
                    synchronizeWorkspaceChanges(partial.completed, changes, baseline)
                    if (partial.cause is CancellationException) throw partial.cause as CancellationException
                    throw partial
                }
            }
        } finally {
            withContext(NonCancellable) {
                tabBuffers.filter { it.value.isDirty }.keys.toList().forEach { scheduleAutoSave(it) }
                refreshWorkspaceSync()
                tabBuffers[_uiState.value.activeFilePath]?.let { buffer ->
                    syncBufferToState(buffer)
                    settingsRepo.updateLastOpenedFile(buffer.relativePath)
                }
            }
        }
    }

    private fun synchronizeWorkspaceChanges(result: WorkspaceChangeResult, changes: WorkspaceChangeSet, baseline: Map<String, TabBuffer>) {
        for (path in result.edited) {
            val current = tabBuffers[path] ?: continue
            val content = changes.edits.first { it.path == path }.content
            autoSaveJobs.remove(path)?.cancel()
            tabBuffers[path] = if (current.value.text == baseline[path]?.value?.text) {
                current.copy(value = TextFieldValue(content, TextRange(0)), savedText = content,
                    undoStack = (current.undoStack + current.value).takeLast(60), redoStack = emptyList())
            } else current.copy(savedText = content)
        }
        var active = _uiState.value.activeFilePath
        for (move in result.moved) active = remapTabs(move.from, move.to, active)
        synchronizeTabs(active)
    }

    private fun remapTabs(from: String, to: String, active: String): String {
        invalidatePath(from)
        invalidatePath(to)
        val affected = tabBuffers.keys.filter { it == from || it.startsWith("$from/") }
        for (path in affected) {
            autoSaveJobs.remove(path)?.cancel()
            val buffer = tabBuffers.remove(path) ?: continue
            val destination = to + path.removePrefix(from)
            // An image tab has no text. A later open must validate and load the actual bytes.
            if (isImageFile(path) != isImageFile(destination) && !buffer.isDirty) continue
            tabBuffers[destination] = buffer.copy(relativePath = destination)
            if (buffer.isDirty) scheduleAutoSave(destination)
        }
        return if (active in affected) to + active.removePrefix(from) else active
    }

    private fun synchronizeTabs(preferred: String) {
        val active = tabBuffers[preferred] ?: tabBuffers.values.lastOrNull()
        if (active != null) syncBufferToState(active)
        else _uiState.update { it.copy(
            openTabs = emptyList(), activeFilePath = "", editorValue = TextFieldValue(""),
            isDirty = false, dirtyPaths = emptySet(), canUndo = false, canRedo = false,
            autocomplete = null, errorLine = null
        ) }
    }

    fun applyAiEditToFile(
        targetPath: String, code: String, original: AiEditorContext? = null,
        cancelled: () -> Boolean = { false }, onComplete: (Result<String>) -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                require(targetPath.isNotBlank() && !isImageFile(targetPath)) { "Choose a text file" }
                val selectionRequest = openRequestId
                val normalized = code.trimEnd() + "\n"
                saveMutex.withLock {
                    val diskText = workspaceRepo.readFile(targetPath)
                    val baseline = tabBuffers[targetPath] ?: TabBuffer(targetPath, TextFieldValue(diskText), diskText)
                    if (cancelled()) throw CancellationException("Edit stopped")
                    if (original != null) check(
                        original.activeFileName == targetPath && original.fileGeneration == generation(targetPath) &&
                        original.fileContent == baseline.value.text && baseline.savedText == diskText
                    ) { "File changed while generating. Review the latest version and retry." }
                    workspaceRepo.writeFile(targetPath, normalized, diskText)
                    autoSaveJobs.remove(targetPath)?.cancel()
                    val current = tabBuffers[targetPath] ?: baseline
                    val updated = if (current.value.text == baseline.value.text) current.copy(
                        value = TextFieldValue(normalized, TextRange(0)), savedText = normalized,
                        undoStack = (current.undoStack + current.value).takeLast(60), redoStack = emptyList()
                    ) else current.copy(savedText = normalized)
                    tabBuffers[targetPath] = updated
                    if (updated.isDirty) scheduleAutoSave(targetPath)
                    if (selectionRequest == openRequestId) syncBufferToState(updated)
                    else tabBuffers[_uiState.value.activeFilePath]?.let { syncBufferToState(it) }
                }
                settingsRepo.updateLastOpenedFile(_uiState.value.activeFilePath)
                refreshWorkspaceSync()
                onComplete(Result.success(targetPath))
                showToast("AI updated ${targetPath.substringAfterLast('/')}")
            } catch (cancelled: CancellationException) {
                onComplete(Result.failure(cancelled))
                throw cancelled
            } catch (e: Exception) {
                onComplete(Result.failure(e))
                showToast(e.message ?: "Failed to apply AI edit")
            }
        }
    }

    suspend fun codeForSharing(path: String): String? = try {
        require(!isImageFile(path)) { "Use Export for images" }
        val text = tabBuffers[path]?.value?.text ?: workspaceRepo.readFile(path)
        // Android's share intent carries UTF-16 text in a size-limited Binder transaction.
        require(text.length <= 200_000) { "File too large to share as text. Use Export instead." }
        text
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        showToast(error.message ?: "Could not share $path")
        null
    }

    suspend fun tryAiEditorContext(path: String): AiEditorContext? = try {
        prepareAiEditorContext(path)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        showToast(error.message ?: "Could not read $path for AI")
        null
    }

    suspend fun prepareAiEditorContext(targetFilePath: String?): AiEditorContext {
        val st = _uiState.value
        val chosen = targetFilePath?.takeIf { it.isNotBlank() && !isImageFile(it) }
        val activePy = st.activeFilePath.takeIf { it.isNotBlank() && !isImageFile(it) }.orEmpty()
        val effectiveFile = chosen ?: activePy
        val revision = generation(effectiveFile)
        val text = when {
            effectiveFile.isEmpty() -> ""
            effectiveFile == st.activeFilePath -> st.editorValue.text
            tabBuffers.containsKey(effectiveFile) -> tabBuffers[effectiveFile]?.value?.text.orEmpty()
            else -> workspaceRepo.readFile(effectiveFile)
        }
        val selStart = if (effectiveFile == st.activeFilePath) st.editorValue.selection.min.coerceIn(0, text.length) else 0
        val selEnd = if (effectiveFile == st.activeFilePath) st.editorValue.selection.max.coerceIn(0, text.length) else 0
        val selected = if (selEnd > selStart) text.substring(selStart, selEnd) else ""
        val cursorLine = if (effectiveFile == st.activeFilePath) text.substring(0, selStart).count { it == '\n' } + 1 else 1
        val tailLines = st.consoleLines.takeLast(25)
        val hasError = hasLatestRunError(st.consoleLines, st.errorLine)
        return AiEditorContext(
            activeFileName = effectiveFile,
            fileGeneration = revision,
            fileContent = text,
            selectedText = selected,
            cursorLine = cursorLine,
            errorLine = if (effectiveFile == st.activeFilePath) st.errorLine else null,
            consoleTail = tailLines.joinToString("\n") { it.text },
            hasConsoleError = hasError,
            workspacePaths = st.entries.map { it.relativePath + if (it.isDirectory) "/" else "" }
        )
    }

    fun buildAiEditorContext(): AiEditorContext {
        val st = _uiState.value
        val text = st.editorValue.text
        val selStart = st.editorValue.selection.min.coerceIn(0, text.length)
        val selEnd = st.editorValue.selection.max.coerceIn(0, text.length)
        val selected = if (selEnd > selStart) text.substring(selStart, selEnd) else ""
        val cursorLine = text.substring(0, selStart).count { it == '\n' } + 1
        val tailLines = st.consoleLines.takeLast(25)
        val hasError = hasLatestRunError(st.consoleLines, st.errorLine)
        return AiEditorContext(
            activeFileName = st.activeFilePath,
            fileGeneration = generation(st.activeFilePath),
            fileContent = text,
            selectedText = selected,
            cursorLine = cursorLine,
            errorLine = st.errorLine,
            consoleTail = tailLines.joinToString("\n") { it.text },
            hasConsoleError = hasError,
            workspacePaths = st.entries.map { it.relativePath + if (it.isDirectory) "/" else "" }
        )
    }

    private fun hasLatestRunError(consoleLines: List<ConsoleLine>, errorLine: Int?): Boolean {
        if (errorLine != null) return true
        val lastRunStart = consoleLines.indexOfLast {
            it.type == ConsoleLogType.SYSTEM && it.text.startsWith("▶ Running ")
        }
        val latestRunLines = if (lastRunStart >= 0) {
            consoleLines.subList(lastRunStart + 1, consoleLines.size)
        } else {
            consoleLines
        }
        return latestRunLines.takeLast(25).any { it.type == ConsoleLogType.STDERR }
    }

    fun undo() {
        val active = _uiState.value.activeFilePath
        val curBuf = tabBuffers[active] ?: return
        if (curBuf.undoStack.isEmpty()) return
        val prev = curBuf.undoStack.last()
        val updated = curBuf.copy(
            value = prev,
            undoStack = curBuf.undoStack.dropLast(1),
            redoStack = curBuf.redoStack + curBuf.value
        )
        tabBuffers[active] = updated
        syncBufferToState(updated)
        scheduleAutoSave(active)
    }

    fun redo() {
        val active = _uiState.value.activeFilePath
        val curBuf = tabBuffers[active] ?: return
        if (curBuf.redoStack.isEmpty()) return
        val next = curBuf.redoStack.last()
        val updated = curBuf.copy(
            value = next,
            undoStack = curBuf.undoStack + curBuf.value,
            redoStack = curBuf.redoStack.dropLast(1)
        )
        tabBuffers[active] = updated
        syncBufferToState(updated)
        scheduleAutoSave(active)
    }

    private fun applyProgrammaticEdit(next: TextFieldValue) {
        val active = _uiState.value.activeFilePath
        if (active.isEmpty() || isImageFile(active)) return
        val curBuf = tabBuffers[active] ?: return
        val updated = curBuf.copy(
            value = next,
            undoStack = (curBuf.undoStack + curBuf.value).takeLast(60),
            redoStack = emptyList()
        )
        tabBuffers[active] = updated
        syncBufferToState(updated)
        scheduleAutoSave(active)
    }

    private fun syncBufferToState(buffer: TabBuffer) {
        val suggestions = if (buffer.value.selection.collapsed) {
            PythonAutocompleteEngine.suggest(buffer.value.text, buffer.value.selection.start)
        } else null
        _uiState.update {
            it.copy(
                openTabs = tabBuffers.keys.toList(),
                activeFilePath = buffer.relativePath,
                editorValue = buffer.value,
                isDirty = buffer.isDirty,
                dirtyPaths = tabBuffers.values.filter { b -> b.isDirty }.map { b -> b.relativePath }.toSet(),
                canUndo = buffer.undoStack.isNotEmpty(),
                canRedo = buffer.redoStack.isNotEmpty(),
                autocomplete = suggestions,
                errorLine = if (it.activeFilePath != buffer.relativePath || it.editorValue.text != buffer.value.text) null else it.errorLine
            )
        }
    }

    fun selectCPython(enabled: Boolean) {
        if (runJob?.isActive == true || _uiState.value.isRunning || enabled == _uiState.value.useCPython) return
        cpython.close()
        replInterpreter = null
        val engine = if (enabled) "CPython ${com.example.BuildConfig.PYTHON_VERSION}" else "Kotlin · Python subset"
        _uiState.update { it.copy(useCPython = enabled, errorLine = null, lastStatusText = "Ready") }
        appendConsole("Selected $engine · console variables reset", ConsoleLogType.SYSTEM)
    }

    override fun onCleared() {
        cpython.close()
        super.onCleared()
    }

    private suspend fun executeCPython(path: String, source: String): Int =
        cpython.execute(path, source, output@{ kind, text, line ->
            if (kind == 3 && text.matches(Regex("tmp[a-z0-9_]+[.](png|html)"))) {
                _uiState.update { it.copy(nativeCharts = (it.nativeCharts + text).takeLast(8), plots = emptyList()) }
                return@output
            }
            val type = when (kind) {
                1 -> ConsoleLogType.STDERR
                2 -> ConsoleLogType.REPL_OUT
                else -> ConsoleLogType.STDOUT
            }
            enqueueConsole(text, type, line.takeIf { it > 0 }, path.ifEmpty { null })
        }, { prompt ->
            flushPendingConsole()
            requestConsoleInput(prompt)
        })

    fun runActiveScript() {
        if (runJob?.isActive == true || _uiState.value.isRunning) return
        val active = _uiState.value.activeFilePath
        if (active.isEmpty() || isImageFile(active)) return

        runJob = viewModelScope.launch {
            if (!saveFile(active, silent = true)) return@launch
            val source = tabBuffers[active]?.savedText ?: return@launch
            _uiState.update {
                it.copy(
                    isRunning = true,
                    errorLine = null,
                    waitingInputPrompt = null,
                    plots = emptyList(),
                    nativeCharts = emptyList(),
                    consoleMode = if (it.consoleMode == ConsoleMode.COLLAPSED) ConsoleMode.SPLIT else it.consoleMode,
                    lastStatusText = "Running $active..."
                )
            }
            val native = _uiState.value.useCPython
            appendConsole(if (native) "▶ CPython ${com.example.BuildConfig.PYTHON_VERSION} · $active" else "▶ Running $active", ConsoleLogType.SYSTEM)

            val stdoutBuffer = StringBuilder()
            val startTime = System.currentTimeMillis()
            val flushJob = launch {
                while (isActive) {
                    delay(40)
                    flushPendingConsole()
                }
            }
            var scriptFinished = false
            val interpreter = if (native) null else PyInterpreter(
                workspaceDir = workspaceRepo.workspaceDir,
                scriptName = active,
                onStdout = output@{ chunk ->
                    if (scriptFinished) {
                        writeReplOutput(chunk)
                        return@output
                    }
                    stdoutBuffer.append(chunk)
                    var searchFrom = 0
                    while (true) {
                        val nl = stdoutBuffer.indexOf("\n", searchFrom)
                        if (nl < 0) break
                        enqueueConsole(stdoutBuffer.substring(searchFrom, nl), ConsoleLogType.STDOUT)
                        searchFrom = nl + 1
                    }
                    if (searchFrom > 0) {
                        stdoutBuffer.delete(0, searchFrom)
                    }
                    if (stdoutBuffer.length >= 8192) {
                        enqueueConsole(stdoutBuffer.toString(), ConsoleLogType.STDOUT)
                        stdoutBuffer.clear()
                    }
                },
                onInput = { prompt ->
                    if (stdoutBuffer.isNotEmpty()) {
                        enqueueConsole(stdoutBuffer.toString(), ConsoleLogType.STDOUT)
                        stdoutBuffer.clear()
                    }
                    flushPendingConsole()
                    requestConsoleInput(prompt)
                },
                onPlot = { fig ->
                    _uiState.update { it.copy(plots = it.plots + fig, nativeCharts = emptyList()) }
                }
            )
            replInterpreter = interpreter

            var finalStatus = "Error"
            var failureLine: Int? = null
            try {
                if (interpreter == null) {
                    val result = executeCPython(active, source)
                    if (result != 0) {
                        failureLine = result.takeIf { it > 0 }
                        finalStatus = failureLine?.let { "Error (line $it)" } ?: "Error"
                        return@launch
                    }
                } else {
                    withContext(Dispatchers.Default) { interpreter.executeScript(source) }
                    if (interpreter.plotContext.hasPendingContent()) {
                        interpreter.plotContext.show()
                    }
                }
                if (stdoutBuffer.isNotEmpty()) {
                    enqueueConsole(stdoutBuffer.toString(), ConsoleLogType.STDOUT)
                    stdoutBuffer.clear()
                }
                flushJob.cancel()
                flushPendingConsole()
                val elapsed = System.currentTimeMillis() - startTime
                appendConsole("✓ Finished in ${elapsed}ms (exit 0)", ConsoleLogType.SYSTEM)
                finalStatus = "Exit 0 · ${elapsed}ms"
            } catch (_: CancellationException) {
                flushJob.cancel()
                if (stdoutBuffer.isNotEmpty()) enqueueConsole(stdoutBuffer.toString(), ConsoleLogType.STDOUT)
                flushPendingConsole()
                appendConsole("■ Interrupted by user (KeyboardInterrupt)", ConsoleLogType.SYSTEM)
                finalStatus = "Interrupted"
            } catch (err: PyRuntimeError) {
                flushJob.cancel()
                if (stdoutBuffer.isNotEmpty()) enqueueConsole(stdoutBuffer.toString(), ConsoleLogType.STDOUT)
                flushPendingConsole()
                val tb = err.formatTraceback(active)
                val jumpLine = err.line.takeIf { it > 0 }
                    ?: err.frames.firstOrNull { it.file == active && it.line > 0 }?.line
                tb.lines().forEach { ln ->
                    enqueueConsole(ln, ConsoleLogType.STDERR, jumpToLine = jumpLine, sourcePath = active)
                }
                flushPendingConsole()
                failureLine = jumpLine
                finalStatus = "${err.errorType} (line ${jumpLine ?: "?"})"
            } catch (e: Exception) {
                flushJob.cancel()
                flushPendingConsole()
                appendConsole("RuntimeError: ${e.message ?: e::class.simpleName}", ConsoleLogType.STDERR)
                finalStatus = "Error"
            } finally {
                scriptFinished = true
                stdoutBuffer.clear()
                flushJob.cancel()
                pendingInputDeferred?.cancel()
                pendingInputDeferred = null
                _uiState.update { it.copy(waitingInputPrompt = null) }
                flushPendingConsole()
                try {
                    refreshAfterExecution()
                } finally {
                    // Observers can submit the next command as soon as the final status appears.
                    _uiState.update { state ->
                        state.copy(
                            isRunning = false,
                            lastStatusText = finalStatus,
                            errorLine = failureLine?.takeIf { state.activeFilePath == active && state.editorValue.text == source }
                        )
                    }
                }
            }
        }
    }

    fun stopExecution() {
        pendingInputDeferred?.cancel()
        pendingInputDeferred = null
        runJob?.cancel()
        if (_uiState.value.useCPython && _uiState.value.isRunning) cpython.close()
        // Let the job finish cancellation before allowing another interpreter to start.
    }

    private suspend fun requestConsoleInput(prompt: String): String = withContext(Dispatchers.Main.immediate) {
        val deferred = CompletableDeferred<String>()
        pendingInputDeferred = deferred
        _uiState.update { it.copy(waitingInputPrompt = prompt.ifEmpty { "stdin" }) }
        val reply = deferred.await()
        _uiState.update { it.copy(waitingInputPrompt = null) }
        appendConsole(reply, ConsoleLogType.STDIN)
        reply
    }

    private fun writeReplOutput(chunk: String) {
        chunk.removeSuffix("\n").lines().forEach { appendConsole(it, ConsoleLogType.STDOUT) }
    }

    fun submitConsoleInput(text: String) {
        val waiting = pendingInputDeferred
        if (waiting != null) {
            pendingInputDeferred = null
            waiting.complete(text)
            return
        }
        // REPL evaluation when idle
        if (text.isBlank() || runJob?.isActive == true || _uiState.value.isRunning) return
        // Publish the busy state before observers can see the submitted command.
        _uiState.update { it.copy(isRunning = true) }
        appendConsole(">>> $text", ConsoleLogType.REPL_IN)
        runJob = viewModelScope.launch {
            val interp = if (_uiState.value.useCPython) null else replInterpreter ?: PyInterpreter(
                workspaceDir = workspaceRepo.workspaceDir,
                scriptName = "<repl>",
                onStdout = ::writeReplOutput,
                onInput = ::requestConsoleInput,
                onPlot = { fig -> _uiState.update { it.copy(plots = it.plots + fig, nativeCharts = emptyList()) } }
            ).also { replInterpreter = it }

            try {
                if (interp == null) {
                    val flushJob = launch {
                        while (isActive) {
                            delay(40)
                            flushPendingConsole()
                        }
                    }
                    try { executeCPython("", text) } finally { flushJob.cancel() }
                    return@launch
                }
                val res = withContext(Dispatchers.Default) { interp.evalRepl(text) }
                if (res != null) {
                    appendConsole(interp.pyRepr(res), ConsoleLogType.REPL_OUT)
                }
            } catch (cancelled: CancellationException) {
                appendConsole("■ Interrupted by user (KeyboardInterrupt)", ConsoleLogType.SYSTEM)
                throw cancelled
            } catch (err: PyRuntimeError) {
                appendConsole(err.formatTraceback("<repl>"), ConsoleLogType.STDERR)
            } catch (e: Exception) {
                appendConsole("Error: ${e.message}", ConsoleLogType.STDERR)
            } finally {
                pendingInputDeferred?.cancel()
                pendingInputDeferred = null
                flushPendingConsole()
                try { refreshAfterExecution() } finally {
                    _uiState.update { it.copy(isRunning = false, waitingInputPrompt = null) }
                }
            }
        }
    }

    fun jumpToLine(line: ConsoleLine) {
        val number = line.jumpToLine ?: return
        val path = line.sourcePath ?: return jumpToLine(number)
        if (path == _uiState.value.activeFilePath) return jumpToLine(number)
        val request = ++openRequestId
        viewModelScope.launch {
            try {
                openFileSync(path, request)
                if (request == openRequestId && _uiState.value.activeFilePath == path) jumpToLine(number)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { showToast(e.message ?: "Cannot open traceback source") }
        }
    }

    fun jumpToLine(lineNumber: Int) {
        val text = _uiState.value.editorValue.text
        var currentLine = 1
        var offset = 0
        while (offset < text.length && currentLine < lineNumber) {
            if (text[offset] == '\n') currentLine++
            offset++
        }
        val active = _uiState.value.activeFilePath
        val nextVal = _uiState.value.editorValue.copy(selection = TextRange(offset))
        tabBuffers[active]?.let {
            tabBuffers[active] = it.copy(value = nextVal)
        }
        _uiState.update { it.copy(editorValue = nextVal) }
    }

    fun clearConsole() {
        synchronized(consoleQueueLock) { pendingConsoleQueue.clear() }
        _uiState.update { it.copy(consoleLines = emptyList(), errorLine = null) }
    }

    fun clearPlots() {
        _uiState.update { it.copy(plots = emptyList(), nativeCharts = emptyList()) }
    }

    fun savePlotPng(figure: PyPlotFigure) {
        viewModelScope.launch {
            try {
                val baseName = "plot_${figure.id}.png"
                val outFile = java.io.File(workspaceRepo.workspaceDir, baseName)
                withContext(Dispatchers.IO) { PlotBitmapExporter.saveFigurePng(figure, outFile) }
                refreshWorkspaceSync()
                _uiState.update { it.copy(imageReloadNonce = it.imageReloadNonce + 1) }
                openFileSync(baseName)
                showToast("Saved $baseName to workspace")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast("Failed to save PNG: ${e.message}")
            }
        }
    }

    fun setConsoleMode(mode: ConsoleMode) {
        _uiState.update { it.copy(consoleMode = mode) }
    }

    fun createNewFile(name: String, parentFolder: String = "") {
        viewModelScope.launch {
            try {
                val rel = if (parentFolder.isEmpty()) name.trim() else "$parentFolder/${name.trim()}"
                val entry = workspaceRepo.createFile(rel, "# ${rel.substringAfterLast('/')}\n\n")
                refreshWorkspaceSync()
                openFileSync(entry.relativePath)
                showToast("Created ${entry.name}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast(e.message ?: "Failed to create file")
            }
        }
    }

    fun createNewFolder(name: String) {
        viewModelScope.launch {
            try {
                workspaceRepo.createFolder(name.trim())
                refreshWorkspaceSync()
                showToast("Folder created")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast(e.message ?: "Failed to create folder")
            }
        }
    }

    fun renameEntry(oldPath: String, newName: String) {
        viewModelScope.launch {
            try {
                val affected = tabBuffers.keys.filter { it == oldPath || it.startsWith("$oldPath/") }
                for (path in affected) {
                    autoSaveJobs.remove(path)?.cancel()
                    if (!saveFile(path, silent = true)) return@launch
                }
                saveMutex.withLock {
                    val newRel = workspaceRepo.renameEntry(oldPath, newName)
                    val active = remapTabs(oldPath, newRel, _uiState.value.activeFilePath)
                    synchronizeTabs(active)
                    settingsRepo.updateLastOpenedFile(_uiState.value.activeFilePath)
                }
                refreshWorkspaceSync()
                showToast("Renamed to $newName")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast(e.message ?: "Rename failed")
            }
        }
    }

    fun duplicateFile(path: String) {
        viewModelScope.launch {
            try {
                if (tabBuffers[path]?.isDirty == true && !saveFile(path, silent = true)) return@launch
                val copy = workspaceRepo.duplicateFile(path)
                refreshWorkspaceSync()
                try {
                    openFileSync(copy.relativePath)
                } catch (_: UnsupportedEditorFileException) {
                    // Binary assets can be duplicated without opening them in the code editor.
                }
                showToast("Duplicated as ${copy.name}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast(e.message ?: "Duplicate failed")
            }
        }
    }

    fun deleteEntry(path: String) {
        viewModelScope.launch {
            try {
                deleteAiWorkspacePaths(listOf(path)) { false }
                showToast("Deleted $path")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showToast(error.message ?: "Delete failed")
            }
        }
    }

    fun deleteEntriesFromAi(
        paths: List<String>,
        cancelled: () -> Boolean = { false },
        onComplete: (Result<List<String>>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = try {
                val deleted = deleteAiWorkspacePaths(paths, cancelled)
                showToast("Deleted ${deleted.joinToString()}")
                Result.success(deleted)
            } catch (stopped: CancellationException) {
                onComplete(Result.failure(stopped))
                throw stopped
            } catch (error: Exception) {
                showToast(error.message ?: "Could not delete entries")
                Result.failure(error)
            }
            onComplete(result)
        }
    }

    private suspend fun deleteAiWorkspacePaths(paths: List<String>, cancelled: () -> Boolean): List<String> {
        val targets = paths.map { WorkspaceFileDeleter.entryPath(it) }
        fun affectedTabs() = tabBuffers.keys.filter { path -> targets.any { path == it || path.startsWith("$it/") } }
        try {
            return saveMutex.withLock {
                affectedTabs().forEach { autoSaveJobs.remove(it)?.cancel() }
                try {
                    workspaceRepo.deleteEntries(targets, cancelled)
                } finally {
                    withContext(NonCancellable) {
                        // Also cancel saves scheduled while the IO operation was suspended.
                        val affected = affectedTabs()
                        affected.forEach { autoSaveJobs.remove(it)?.cancel() }
                        val missing = withContext(Dispatchers.IO) {
                            affected.filter { !workspaceRepo.resolveWorkspaceFile(it).exists() }
                        }
                        targets.forEach(::invalidatePath)
                        missing.forEach { tabBuffers.remove(it) }
                        affected.filter { tabBuffers[it]?.isDirty == true }.forEach { scheduleAutoSave(it) }
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                refreshWorkspaceSync()
                val active = tabBuffers[_uiState.value.activeFilePath]
                if (active != null) {
                    syncBufferToState(active)
                } else if (tabBuffers.isNotEmpty()) {
                    openFileSync(tabBuffers.keys.last())
                } else {
                    _uiState.update { it.copy(
                        openTabs = emptyList(), activeFilePath = "", editorValue = TextFieldValue(""),
                        isDirty = false, dirtyPaths = emptySet(), canUndo = false, canRedo = false,
                        autocomplete = null, errorLine = null
                    ) }
                }
            }
        }
    }

    fun importFile(contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            try {
                val imported = workspaceRepo.importFromUri(contentResolver, uri)
                refreshWorkspaceSync()
                try {
                    openFileSync(imported.relativePath)
                    showToast("Imported ${imported.name}")
                } catch (unsupported: UnsupportedEditorFileException) {
                    showToast("Imported ${imported.name} into workspace. ${unsupported.message}.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast(e.message ?: "Import failed")
            }
        }
    }

    fun exportFileToUri(contentResolver: ContentResolver, uri: Uri, relativePath: String) {
        viewModelScope.launch {
            try {
                val buffer = tabBuffers[relativePath]
                if (buffer != null && !isImageFile(relativePath)) {
                    workspaceRepo.exportToUri(contentResolver, uri, buffer.value.text)
                } else workspaceRepo.exportFileBytesToUri(contentResolver, uri, relativePath)
                showToast("Exported $relativePath")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                showToast(e.message ?: "Export failed")
            }
        }
    }

    fun exportActiveFile(contentResolver: ContentResolver, uri: Uri) {
        exportFileToUri(contentResolver, uri, _uiState.value.activeFilePath)
    }

    companion object {
        private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun toggleFindBar() {
        _uiState.update { it.copy(showFindBar = !it.showFindBar) }
    }

    fun updateFindQuery(q: String) {
        _uiState.update { it.copy(findQuery = q) }
    }

    fun updateReplaceQuery(q: String) {
        _uiState.update { it.copy(replaceQuery = q) }
    }

    fun findNext() {
        val q = _uiState.value.findQuery
        if (q.isEmpty()) return
        val text = _uiState.value.editorValue.text
        val from = _uiState.value.editorValue.selection.max
        val idx = text.indexOf(q, startIndex = from, ignoreCase = true)
            .takeIf { it >= 0 } ?: text.indexOf(q, startIndex = 0, ignoreCase = true)
        if (idx >= 0) {
            val next = _uiState.value.editorValue.copy(selection = TextRange(idx, idx + q.length))
            val path = _uiState.value.activeFilePath
            tabBuffers[path]?.let { tabBuffers[path] = it.copy(value = next) }
            _uiState.update { it.copy(editorValue = next, autocomplete = null) }
        } else {
            showToast("No matches found")
        }
    }

    fun replaceAll() {
        val find = _uiState.value.findQuery
        if (find.isEmpty()) return
        val repl = _uiState.value.replaceQuery
        val cur = _uiState.value.editorValue
        val count = Regex(Regex.escape(find), RegexOption.IGNORE_CASE).findAll(cur.text).count()
        if (count == 0) {
            showToast("No matches found")
            return
        }
        val replaced = cur.text.replace(find, repl, ignoreCase = true)
        applyProgrammaticEdit(TextFieldValue(replaced, TextRange(0)))
        showToast("Replaced $count occurrence(s)")
    }

    // Settings updates
    fun setDarkTheme(enabled: Boolean) = viewModelScope.launch { settingsRepo.updateDarkTheme(enabled) }
    fun setFontSize(size: Int) = viewModelScope.launch { settingsRepo.updateFontSize(size) }
    fun setTabWidth(width: Int) = viewModelScope.launch { settingsRepo.updateTabWidth(width) }
    fun setWordWrap(wrap: Boolean) = viewModelScope.launch { settingsRepo.updateWordWrap(wrap) }
    fun setShowLineNumbers(show: Boolean) = viewModelScope.launch { settingsRepo.updateShowLineNumbers(show) }
    fun setAutoClosePairs(enabled: Boolean) = viewModelScope.launch { settingsRepo.updateAutoClosePairs(enabled) }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    private fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
    }

    private fun enqueueConsole(text: String, type: ConsoleLogType, jumpToLine: Int? = null, sourcePath: String? = null) {
        synchronized(consoleQueueLock) {
            pendingConsoleQueue.addLast(ConsoleLine(lineIdCounter++, text, type, jumpToLine, sourcePath))
            if (pendingConsoleQueue.size > 600) {
                pendingConsoleQueue.removeFirst()
            }
        }
    }

    private fun flushPendingConsole() {
        val batch: List<ConsoleLine> = synchronized(consoleQueueLock) {
            if (pendingConsoleQueue.isEmpty()) return
            val copy = pendingConsoleQueue.toList()
            pendingConsoleQueue.clear()
            copy
        }
        _uiState.update { state ->
            val combined = if (batch.size >= 600) {
                batch.takeLast(600)
            } else {
                val keep = (600 - batch.size).coerceAtLeast(0)
                state.consoleLines.takeLast(keep) + batch
            }
            state.copy(consoleLines = combined)
        }
    }

    private fun appendConsole(text: String, type: ConsoleLogType, jumpToLine: Int? = null) {
        enqueueConsole(text, type, jumpToLine)
        flushPendingConsole()
    }
}
