package com.example.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.AiChatViewModel
import com.example.ai.AiQuickAction
import com.example.data.WorkspaceEntry
import com.example.ui.components.AdaptiveAiPane
import com.example.ui.components.AiQuickActionDialog
import com.example.ui.components.AutocompleteStrip
import com.example.ui.components.CodeEditorPane
import com.example.ui.components.ConfirmDeleteDialog
import com.example.ui.components.EditorSettingsDialog
import com.example.ui.components.FileExplorerPanel
import com.example.ui.components.FindReplaceBar
import com.example.ui.components.ImageViewerPane
import com.example.ui.components.IntegratedConsolePane
import com.example.ui.components.NameInputDialog
import com.example.ui.components.QuickCodingSymbolBar
import com.example.ui.components.SnippetsDialog
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette
import com.example.ui.theme.PyPocketTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PyPocketApp(
    viewModel: IdeViewModel,
    aiViewModel: AiChatViewModel = viewModel(factory = AiChatViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val aiState by aiViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    var showNewFileDialogForFolder by remember { mutableStateOf<String?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var exportTargetPath by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showSnippetsDialog by remember { mutableStateOf(false) }

    // Adaptive layout states (survive rotation / foldable posture changes)
    var activeDestination by rememberSaveable { mutableStateOf(AdaptiveDestination.EDITOR) }
    var showSideExplorerPane by rememberSaveable { mutableStateOf(true) }
    var showSideAiPane by rememberSaveable { mutableStateOf(false) }
    var splitPreference by rememberSaveable { mutableStateOf(SplitOrientationPreference.AUTO) }
    var splitRatio by rememberSaveable { mutableFloatStateOf(0.58f) }
    var isEditorFocused by remember { mutableStateOf(false) }
    var isConsoleInputFocused by remember { mutableStateOf(false) }
    var selectedAiTargetFile by rememberSaveable { mutableStateOf("") }
    var autoApplyAiEdits by rememberSaveable { mutableStateOf(true) }

    val pythonFiles = remember(state.entries) {
        state.entries
            .filter { !it.isDirectory && it.name.endsWith(".py", ignoreCase = true) }
            .map { it.relativePath }
    }

    LaunchedEffect(state.activeFilePath) {
        if (state.activeFilePath in pythonFiles) {
            selectedAiTargetFile = state.activeFilePath
        }
    }
    LaunchedEffect(pythonFiles) {
        if (pythonFiles.isNotEmpty() && selectedAiTargetFile !in pythonFiles) {
            selectedAiTargetFile = state.activeFilePath.takeIf { it in pythonFiles } ?: pythonFiles.first()
        } else if (pythonFiles.isEmpty() && state.entries.isNotEmpty()) selectedAiTargetFile = ""
    }

    LaunchedEffect(aiViewModel, viewModel) {
        aiViewModel.autoEditEvents.collect { event ->
            if (event.readPaths.isNotEmpty()) {
                if (event.readResult?.isCancelled != true) {
                    viewModel.readWorkspaceForAi(event.readPaths, cancelled = { event.readResult?.isCancelled == true }) {
                        result -> event.readResult?.complete(result)
                    }
                }
            } else if (event.workspaceChangeSet != null) {
                if (event.workspaceResult?.isCancelled != true) {
                    viewModel.applyWorkspaceChangesFromAi(event.workspaceChangeSet, cancelled = { event.workspaceResult?.isCancelled == true }) {
                        result -> event.workspaceResult?.complete(result)
                    }
                }
            } else if (event.pathsToDelete.isNotEmpty()) {
                if (event.deletionResult?.isCancelled != true) {
                    viewModel.deleteEntriesFromAi(event.pathsToDelete, cancelled = { event.deletionResult?.isCancelled == true }) {
                        result -> event.deletionResult?.complete(result)
                    }
                }
            } else if (event.filesToCreate.isNotEmpty()) {
                if (event.creationResult?.isCancelled != true) {
                    viewModel.createFilesFromAi(event.filesToCreate, cancelled = { event.creationResult?.isCancelled == true }) {
                        result -> event.creationResult?.complete(result)
                    }
                }
            } else {
                val completion = event.editResult ?: return@collect
                if (completion.isCancelled) return@collect
                if (event.isNewScript) {
                    viewModel.createNewScriptFromAi(event.suggestedFileName, event.code, { completion.isCancelled }) {
                        completion.complete(it)
                    }
                } else {
                    viewModel.applyAiEditToFile(event.targetFilePath, event.code, event.original, { completion.isCancelled }) {
                        completion.complete(it)
                    }
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importFile(context.contentResolver, uri)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-python")
    ) { uri ->
        if (uri != null && exportTargetPath != null) {
            viewModel.exportFileToUri(context.contentResolver, uri, exportTargetPath!!)
            exportTargetPath = null
        }
    }

    val exportImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        if (uri != null && exportTargetPath != null) {
            viewModel.exportFileToUri(context.contentResolver, uri, exportTargetPath!!)
            exportTargetPath = null
        }
    }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    BackHandler(
        enabled = drawerState.isOpen ||
            state.showFindBar ||
            activeDestination != AdaptiveDestination.EDITOR ||
            showSideAiPane ||
            state.consoleMode == ConsoleMode.EXPANDED
    ) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            state.showFindBar -> viewModel.toggleFindBar()
            activeDestination != AdaptiveDestination.EDITOR -> activeDestination = AdaptiveDestination.EDITOR
            showSideAiPane -> showSideAiPane = false
            state.consoleMode == ConsoleMode.EXPANDED -> viewModel.setConsoleMode(ConsoleMode.SPLIT)
        }
    }

    PyPocketTheme(darkTheme = state.settings.darkTheme) {
        val palette = LocalSyntaxPalette.current
        val isImeOpen = WindowInsets.isImeVisible

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        keyEvent.isCtrlPressed && keyEvent.key == Key.S -> {
                            viewModel.saveActiveFile(silent = false)
                            true
                        }
                        (keyEvent.isCtrlPressed && keyEvent.key == Key.Enter) || keyEvent.key == Key.F5 -> {
                            if (state.isRunning) viewModel.stopExecution() else viewModel.runActiveScript()
                            true
                        }
                        keyEvent.isCtrlPressed && keyEvent.key == Key.F -> {
                            viewModel.toggleFindBar()
                            true
                        }
                        keyEvent.isCtrlPressed && keyEvent.isShiftPressed && keyEvent.key == Key.Z -> {
                            if (isEditorFocused && !isConsoleInputFocused) {
                                viewModel.redo()
                                true
                            } else false
                        }
                        keyEvent.isCtrlPressed && keyEvent.key == Key.Z -> {
                            if (isEditorFocused && !isConsoleInputFocused) {
                                viewModel.undo()
                                true
                            } else false
                        }
                        keyEvent.isCtrlPressed && keyEvent.key == Key.Slash -> {
                            if (isEditorFocused && !isConsoleInputFocused) {
                                viewModel.toggleCommentCurrentLine()
                                true
                            } else false
                        }
                        keyEvent.key == Key.Tab && !keyEvent.isCtrlPressed -> {
                            if (isEditorFocused && !isConsoleInputFocused) {
                                viewModel.insertSymbol("\t")
                                true
                            } else false
                        }
                        else -> false
                    }
                }
        ) {
            val windowInfo = AdaptiveWindowInfo.fromDimensions(maxWidth, maxHeight)
            val useNavigationRail = !windowInfo.isCompactWidth
            val hasPersistentExplorerSpace = windowInfo.isExpandedWidth ||
                (windowInfo.isMediumWidth && maxWidth >= 720.dp && showSideExplorerPane)
            val showInlineExplorer = hasPersistentExplorerSpace && showSideExplorerPane
            val canDockSideAi = maxWidth >= 720.dp
            val showDockedAi = canDockSideAi && showSideAiPane
            val useSideBySideSplit = windowInfo.shouldUseSideBySideSplit(splitPreference)

            val explorerContent: @Composable () -> Unit = {
                FileExplorerPanel(
                    entries = state.entries,
                    activeFilePath = state.activeFilePath,
                    dirtyPaths = state.dirtyPaths,
                    searchQuery = state.searchQuery,
                    onSearchChange = viewModel::updateSearchQuery,
                    onOpenFile = { entry ->
                        viewModel.openFile(entry.relativePath)
                        if (windowInfo.isCompactWidth) {
                            activeDestination = AdaptiveDestination.EDITOR
                            scope.launch { drawerState.close() }
                        } else if (activeDestination == AdaptiveDestination.FILES) {
                            activeDestination = AdaptiveDestination.EDITOR
                        }
                    },
                    onNewFileClick = { folder -> showNewFileDialogForFolder = folder },
                    onNewFolderClick = { showNewFolderDialog = true },
                    onImportClick = { importLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                    onRenameRequest = { renameTarget = it },
                    onDuplicateClick = { viewModel.duplicateFile(it.relativePath) },
                    onExportClick = { entry ->
                        exportTargetPath = entry.relativePath
                        if (viewModel.isImageFile(entry.relativePath)) {
                            exportImageLauncher.launch(entry.name)
                        } else {
                            exportLauncher.launch(entry.name)
                        }
                    },
                    onShareClick = { entry ->
                        scope.launch {
                            val code = viewModel.codeForSharing(entry.relativePath) ?: return@launch
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, entry.name)
                                putExtra(Intent.EXTRA_TEXT, code)
                            }
                            try {
                                context.startActivity(Intent.createChooser(shareIntent, "Share ${entry.name}"))
                            } catch (error: Exception) {
                                snackbarHostState.showSnackbar("Could not share ${entry.name}. Try exporting it instead.")
                            }
                        }
                    },
                    onDeleteRequest = { deleteTarget = it }
                )
            }

            val openAiFixError: () -> Unit = {
                val target = selectedAiTargetFile.ifBlank {
                    state.activeFilePath.takeIf { it.endsWith(".py", ignoreCase = true) }.orEmpty()
                }
                if (canDockSideAi) {
                    showSideAiPane = true
                } else {
                    activeDestination = AdaptiveDestination.AI
                }
                scope.launch {
                    val ctx = viewModel.tryAiEditorContext(target) ?: return@launch
                    aiViewModel.prepareQuickAction(
                        action = AiQuickAction.FIX_ERROR,
                        editorContext = ctx,
                        targetFilePath = target
                    )
                }
            }

            val aiPaneContent: @Composable (Boolean) -> Unit = { showClose ->
                val editorCtx = viewModel.buildAiEditorContext()
                val effectiveTarget = selectedAiTargetFile.takeIf { it in pythonFiles }
                    ?: pythonFiles.firstOrNull().orEmpty()
                AdaptiveAiPane(
                    aiState = aiState,
                    editorContext = editorCtx,
                    pythonFiles = pythonFiles,
                    selectedTargetFile = effectiveTarget,
                    autoApplyEdits = autoApplyAiEdits,
                    showCloseButton = showClose,
                    onClose = {
                        showSideAiPane = false
                        if (activeDestination == AdaptiveDestination.AI) {
                            activeDestination = AdaptiveDestination.EDITOR
                        }
                    },
                    onSelectTargetFile = { filePath ->
                        selectedAiTargetFile = filePath
                    },
                    onToggleAutoApply = { enabled ->
                        autoApplyAiEdits = enabled
                    },
                    onSendPrompt = { prompt ->
                        scope.launch {
                            val ctx = viewModel.tryAiEditorContext(effectiveTarget) ?: return@launch
                            aiViewModel.sendPrompt(
                                userPrompt = prompt,
                                editorContext = ctx,
                                targetFilePath = effectiveTarget,
                                autoApply = autoApplyAiEdits
                            )
                        }
                    },
                    onQuickAction = { action, topic ->
                        scope.launch {
                            val ctx = viewModel.tryAiEditorContext(effectiveTarget) ?: return@launch
                            aiViewModel.prepareQuickAction(
                                action = action,
                                editorContext = ctx,
                                customTopic = topic,
                                targetFilePath = effectiveTarget
                            )
                        }
                    },
                    onStopGenerating = aiViewModel::stopGenerating,
                    onClearChat = aiViewModel::clearConversation,
                    onDeleteMessage = aiViewModel::deleteMessage,
                    onUndoMessageDeletion = aiViewModel::undoMessageDeletion,
                    onDismissError = aiViewModel::dismissError,
                    onInsertCode = { code ->
                        viewModel.insertCodeFromAi(code)
                        if (!showDockedAi) {
                            activeDestination = AdaptiveDestination.EDITOR
                        }
                    },
                    onReplaceCode = { code ->
                        viewModel.replaceCodeFromAi(code)
                        if (!showDockedAi) {
                            activeDestination = AdaptiveDestination.EDITOR
                        }
                    },
                    onApplyToFile = { filePath, code ->
                        viewModel.applyAiEditToFile(filePath, code)
                        if (!showDockedAi) {
                            activeDestination = AdaptiveDestination.EDITOR
                        }
                    },
                    onCreateNewScript = { suggestedName, code ->
                        viewModel.createNewScriptFromAi(suggestedName, code)
                        if (!showDockedAi) {
                            activeDestination = AdaptiveDestination.EDITOR
                        }
                    },
                    onCreateFiles = { messageId, files ->
                        viewModel.createFilesFromAi(files) { result -> aiViewModel.recordFileCreation(messageId, result) }
                    },
                    onDeleteEntries = { messageId, paths ->
                        viewModel.deleteEntriesFromAi(paths) { result -> aiViewModel.recordFileDeletion(messageId, result) }
                    },
                    onApplyWorkspace = { messageId, changes ->
                        viewModel.applyWorkspaceChangesFromAi(changes) { result -> aiViewModel.recordWorkspaceChanges(messageId, result) }
                    },
                    onCodeCopied = {
                        scope.launch { snackbarHostState.showSnackbar("Code copied") }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            val workspaceContent: @Composable () -> Unit = {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    contentWindowInsets = WindowInsets.safeDrawing.exclude(WindowInsets.ime),
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        // On Compact phones, show adaptive M3 NavigationBar when keyboard is hidden
                        if (windowInfo.isCompactWidth && !isImeOpen) {
                            CompactBottomNavBar(
                                selected = activeDestination,
                                isRunning = state.isRunning,
                                onSelect = { dest ->
                                    activeDestination = dest
                                    if (dest == AdaptiveDestination.CONSOLE && state.consoleMode == ConsoleMode.COLLAPSED) {
                                        viewModel.setConsoleMode(ConsoleMode.EXPANDED)
                                    }
                                }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding()
                    ) {
                        // Medium & Expanded: Canonical NavigationRail on the left
                        if (useNavigationRail) {
                            AdaptiveNavigationRail(
                                selected = if (showInlineExplorer && activeDestination == AdaptiveDestination.FILES) {
                                    AdaptiveDestination.FILES
                                } else if (showDockedAi && activeDestination == AdaptiveDestination.EDITOR) {
                                    AdaptiveDestination.EDITOR
                                } else {
                                    activeDestination
                                },
                                isRunning = state.isRunning,
                                isExplorerPinned = showInlineExplorer,
                                isAiOpen = showDockedAi || activeDestination == AdaptiveDestination.AI,
                                onSelectDestination = { dest ->
                                    when (dest) {
                                        AdaptiveDestination.FILES -> {
                                            if (hasPersistentExplorerSpace || windowInfo.isExpandedWidth || windowInfo.availableWidth >= 720.dp) {
                                                showSideExplorerPane = !showSideExplorerPane
                                            } else {
                                                scope.launch { drawerState.open() }
                                            }
                                        }
                                        AdaptiveDestination.EDITOR -> {
                                            activeDestination = AdaptiveDestination.EDITOR
                                        }
                                        AdaptiveDestination.CONSOLE -> {
                                            activeDestination = if (activeDestination == AdaptiveDestination.CONSOLE) {
                                                AdaptiveDestination.EDITOR
                                            } else {
                                                if (state.consoleMode == ConsoleMode.COLLAPSED) {
                                                    viewModel.setConsoleMode(ConsoleMode.SPLIT)
                                                }
                                                AdaptiveDestination.CONSOLE
                                            }
                                        }
                                        AdaptiveDestination.AI -> {
                                            if (canDockSideAi) {
                                                showSideAiPane = !showSideAiPane
                                                if (activeDestination == AdaptiveDestination.AI) {
                                                    activeDestination = AdaptiveDestination.EDITOR
                                                }
                                            } else {
                                                activeDestination = if (activeDestination == AdaptiveDestination.AI) {
                                                    AdaptiveDestination.EDITOR
                                                } else {
                                                    AdaptiveDestination.AI
                                                }
                                            }
                                        }
                                    }
                                },
                                onOpenSnippets = { showSnippetsDialog = true },
                                onOpenSettings = { showSettingsDialog = true }
                            )
                            VerticalDivider(color = palette.border)
                        }

                        // Persistent Explorer Pane on Expanded / wide Medium screens
                        AnimatedVisibility(visible = useNavigationRail && showInlineExplorer) {
                            Row(modifier = Modifier.fillMaxHeight()) {
                                Box(
                                    modifier = Modifier
                                        .width(if (windowInfo.isExpandedWidth) 264.dp else 230.dp)
                                        .fillMaxHeight()
                                ) {
                                    explorerContent()
                                }
                                VerticalDivider(color = palette.border)
                            }
                        }

                        // Primary Workspace Content Area
                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            TopIdeBar(
                                activeFile = state.activeFilePath,
                                isActiveFileImage = viewModel.isImageFile(state.activeFilePath),
                                isDirty = state.isDirty,
                                isRunning = state.isRunning,
                                isAiOpen = showDockedAi || activeDestination == AdaptiveDestination.AI,
                                isCompactBar = windowInfo.isCompactWidth,
                                showDrawerButton = windowInfo.isCompactWidth,
                                onOpenDrawer = { scope.launch { drawerState.open() } },
                                onRun = viewModel::runActiveScript,
                                onStop = viewModel::stopExecution,
                                onSave = { viewModel.saveActiveFile(silent = false) },
                                onToggleAi = {
                                    if (canDockSideAi) {
                                        showSideAiPane = !showSideAiPane
                                    } else {
                                        activeDestination = if (activeDestination == AdaptiveDestination.AI) {
                                            AdaptiveDestination.EDITOR
                                        } else {
                                            AdaptiveDestination.AI
                                        }
                                    }
                                },
                                onFormatIndentation = viewModel::formatIndentation,
                                onToggleFind = viewModel::toggleFindBar,
                                onOpenSnippets = { showSnippetsDialog = true },
                                onOpenSettings = { showSettingsDialog = true }
                            )

                            when {
                                // Compact phone dedicated Files view
                                windowInfo.isCompactWidth && activeDestination == AdaptiveDestination.FILES -> {
                                    Box(
                                        contentAlignment = Alignment.TopCenter,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .widthIn(max = 600.dp)
                                        ) {
                                            explorerContent()
                                        }
                                    }
                                }

                                // Compact / narrow screen dedicated AI assistant view
                                activeDestination == AdaptiveDestination.AI && !canDockSideAi -> {
                                    Box(
                                        contentAlignment = Alignment.TopCenter,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .widthIn(max = 620.dp)
                                        ) {
                                            aiPaneContent(true)
                                        }
                                    }
                                }

                                // Dedicated Full Console view (from bottom bar or rail)
                                activeDestination == AdaptiveDestination.CONSOLE -> {
                                    IntegratedConsolePane(
                                        lines = state.consoleLines,
                                        mode = ConsoleMode.EXPANDED,
                                        isRunning = state.isRunning,
                                        waitingInputPrompt = state.waitingInputPrompt,
                                        statusText = state.consoleStatus,
                                        fontSizeSp = state.settings.fontSizeSp,
                                        plots = state.plots,
                                        nativeCharts = state.nativeCharts,
                                        onSavePlotPng = viewModel::savePlotPng,
                                        onClearPlots = viewModel::clearPlots,
                                        onAskAiFixError = openAiFixError,
                                        isSideBySide = false,
                                        showSplitToggle = false,
                                        onModeChange = { next ->
                                            viewModel.setConsoleMode(next)
                                            if (next != ConsoleMode.EXPANDED) {
                                                activeDestination = AdaptiveDestination.EDITOR
                                            }
                                        },
                                        onClear = viewModel::clearConsole,
                                        onSubmitInput = viewModel::submitConsoleInput,
                                        onJumpToLine = { ln ->
                                            viewModel.jumpToLine(ln)
                                            activeDestination = AdaptiveDestination.EDITOR
                                            viewModel.setConsoleMode(ConsoleMode.SPLIT)
                                        },
                                        onCopied = {
                                            scope.launch { snackbarHostState.showSnackbar("Console output copied") }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    )
                                }

                                // Primary Adaptive Code + Console Workspace
                                else -> {
                                    AnimatedVisibility(visible = !(isImeOpen && windowInfo.isShortHeight)) {
                                        OpenTabsRow(
                                            openTabs = state.openTabs,
                                            activePath = state.activeFilePath,
                                            dirtyPaths = state.dirtyPaths,
                                            onSelectTab = viewModel::openFile,
                                            onCloseTab = viewModel::closeTab,
                                            onNewTab = { showNewFileDialogForFolder = "" }
                                        )
                                    }

                                    AnimatedVisibility(visible = state.showFindBar) {
                                        FindReplaceBar(
                                            findQuery = state.findQuery,
                                            replaceQuery = state.replaceQuery,
                                            onFindChange = viewModel::updateFindQuery,
                                            onReplaceChange = viewModel::updateReplaceQuery,
                                            onFindNext = viewModel::findNext,
                                            onReplaceAll = viewModel::replaceAll,
                                            onClose = viewModel::toggleFindBar
                                        )
                                    }

                                    if (state.activeFilePath.isEmpty() && state.consoleMode != ConsoleMode.EXPANDED) {
                                        EmptyEditorPlaceholder(
                                            onNewFile = { showNewFileDialogForFolder = "" },
                                            onOpenDrawer = {
                                                if (windowInfo.isCompactWidth) {
                                                    activeDestination = AdaptiveDestination.FILES
                                                } else {
                                                    showSideExplorerPane = true
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    } else {
                                        val shouldAutoCollapseForIme = !useSideBySideSplit &&
                                            isImeOpen &&
                                            isEditorFocused &&
                                            !isConsoleInputFocused &&
                                            state.waitingInputPrompt == null &&
                                            !state.isRunning &&
                                            state.consoleMode == ConsoleMode.SPLIT

                                        val effectiveConsoleMode = if (shouldAutoCollapseForIme) {
                                            ConsoleMode.COLLAPSED
                                        } else {
                                            state.consoleMode
                                        }

                                        AdaptiveEditorConsoleContainer(
                                            state = state,
                                            effectiveConsoleMode = effectiveConsoleMode,
                                            useSideBySideSplit = useSideBySideSplit,
                                            splitRatio = splitRatio,
                                            onSplitRatioChange = { splitRatio = it.coerceIn(0.28f, 0.78f) },
                                            onToggleSplitOrientation = {
                                                splitPreference = if (useSideBySideSplit) {
                                                    SplitOrientationPreference.VERTICAL_STACKED
                                                } else {
                                                    SplitOrientationPreference.HORIZONTAL_SIDE_BY_SIDE
                                                }
                                            },
                                            onEditorFocusChanged = { isEditorFocused = it },
                                            onConsoleInputFocusChanged = { isConsoleInputFocused = it },
                                            viewModel = viewModel,
                                            onAskAiFixError = openAiFixError,
                                            onCopiedConsole = {
                                                scope.launch { snackbarHostState.showSnackbar("Console output copied") }
                                            },
                                            onExportImage = { path ->
                                                exportTargetPath = path
                                                exportImageLauncher.launch(path.substringAfterLast('/'))
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }

                        // Docked Side-by-Side AI Coding Assistant Pane on wide screens / tablets
                        AnimatedVisibility(visible = showDockedAi) {
                            Row(modifier = Modifier.fillMaxHeight()) {
                                VerticalDivider(color = palette.border)
                                Box(
                                    modifier = Modifier
                                        .width(if (windowInfo.isExpandedWidth) 360.dp else 320.dp)
                                        .fillMaxHeight()
                                ) {
                                    aiPaneContent(true)
                                }
                            }
                        }
                    }
                }
            }

            val useDrawer = !(windowInfo.isExpandedWidth || hasPersistentExplorerSpace)
            LaunchedEffect(useDrawer) {
                if (!useDrawer && drawerState.isOpen) drawerState.close()
            }
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = useDrawer,
                drawerContent = {
                    if (useDrawer) {
                        ModalDrawerSheet(
                            drawerContainerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .width(300.dp)
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                        ) {
                            explorerContent()
                        }
                    }
                }
            ) {
                workspaceContent()
            }
        }

        // Responsive Dialogs
        showNewFileDialogForFolder?.let { folder ->
            NameInputDialog(
                title = if (folder.isEmpty()) "New Python Script" else "New Script in $folder",
                label = "Filename (e.g. script.py)",
                initialValue = "untitled.py",
                confirmText = "Create",
                onDismiss = { showNewFileDialogForFolder = null },
                onConfirm = { name ->
                    viewModel.createNewFile(name, folder)
                    activeDestination = AdaptiveDestination.EDITOR
                    showNewFileDialogForFolder = null
                }
            )
        }

        if (showNewFolderDialog) {
            NameInputDialog(
                title = "New Workspace Folder",
                label = "Folder name",
                initialValue = "utils",
                confirmText = "Create",
                onDismiss = { showNewFolderDialog = false },
                onConfirm = { name ->
                    viewModel.createNewFolder(name)
                    showNewFolderDialog = false
                }
            )
        }

        renameTarget?.let { target ->
            NameInputDialog(
                title = "Rename '${target.name}'",
                label = "New name",
                initialValue = target.name,
                confirmText = "Rename",
                onDismiss = { renameTarget = null },
                onConfirm = { newName ->
                    viewModel.renameEntry(target.relativePath, newName)
                    renameTarget = null
                }
            )
        }

        deleteTarget?.let { target ->
            ConfirmDeleteDialog(
                entryName = target.name,
                onDismiss = { deleteTarget = null },
                onConfirm = {
                    viewModel.deleteEntry(target.relativePath)
                    deleteTarget = null
                }
            )
        }

        aiState.quickActionDraft?.let { draft ->
            AiQuickActionDialog(
                draft = draft,
                sendingEnabled = !aiState.isBusy,
                onPromptChange = aiViewModel::updateQuickActionPrompt,
                onSend = { aiViewModel.sendQuickActionDraft(autoApplyAiEdits) },
                onDismiss = aiViewModel::dismissQuickActionDraft
            )
        }

        if (showSettingsDialog) {
            EditorSettingsDialog(
                useCPython = state.useCPython,
                running = state.isRunning,
                onEngineChange = viewModel::selectCPython,
                settings = state.settings,
                hasDeviceKey = aiViewModel.hasDeviceKey,
                onSaveKey = aiViewModel::saveDeviceKey,
                onDarkThemeChange = viewModel::setDarkTheme,
                onFontSizeChange = viewModel::setFontSize,
                onTabWidthChange = viewModel::setTabWidth,
                onWordWrapChange = viewModel::setWordWrap,
                onShowLineNumbersChange = viewModel::setShowLineNumbers,
                onAutoClosePairsChange = viewModel::setAutoClosePairs,
                onDismiss = { showSettingsDialog = false }
            )
        }

        if (showSnippetsDialog) {
            SnippetsDialog(
                onInsertSnippet = viewModel::insertSnippet,
                onDismiss = { showSnippetsDialog = false }
            )
        }
    }
}

@Composable
private fun AdaptiveEditorConsoleContainer(
    state: IdeUiState,
    effectiveConsoleMode: ConsoleMode,
    useSideBySideSplit: Boolean,
    splitRatio: Float,
    onSplitRatioChange: (Float) -> Unit,
    onToggleSplitOrientation: () -> Unit,
    onEditorFocusChanged: (Boolean) -> Unit,
    onConsoleInputFocusChanged: (Boolean) -> Unit,
    viewModel: IdeViewModel,
    onAskAiFixError: () -> Unit,
    onCopiedConsole: () -> Unit,
    onExportImage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSyntaxPalette.current
    val density = LocalDensity.current
    val latestOnToggleSplit by rememberUpdatedState(onToggleSplitOrientation)
    val latestOnEditorFocus by rememberUpdatedState(onEditorFocusChanged)
    val latestOnConsoleFocus by rememberUpdatedState(onConsoleInputFocusChanged)
    val latestOnAskAiFix by rememberUpdatedState(onAskAiFixError)
    val latestOnCopied by rememberUpdatedState(onCopiedConsole)
    val latestOnExportImage by rememberUpdatedState(onExportImage)

    val movableEditorPane = remember(viewModel) {
        movableContentOf<Modifier, IdeUiState> { mod, curState ->
            if (curState.activeFilePath.isNotEmpty() && viewModel.isImageFile(curState.activeFilePath)) {
                ImageViewerPane(
                    imageFile = viewModel.resolveWorkspaceFile(curState.activeFilePath),
                    relativePath = curState.activeFilePath,
                    reloadNonce = curState.imageReloadNonce,
                    onExportImage = { latestOnExportImage(curState.activeFilePath) },
                    modifier = mod
                )
            } else {
                Column(modifier = mod) {
                    CodeEditorPane(
                        value = curState.editorValue,
                        onValueChange = viewModel::onEditorValueChange,
                        fontSizeSp = curState.settings.fontSizeSp,
                        tabWidth = curState.settings.tabWidth,
                        wordWrap = curState.settings.wordWrap,
                        showLineNumbers = curState.settings.showLineNumbers,
                        errorLine = curState.errorLine,
                        onFocusChanged = { latestOnEditorFocus(it) },
                        modifier = Modifier.weight(1f)
                    )
                    AutocompleteStrip(
                        result = curState.autocomplete,
                        onSelect = viewModel::applyCompletion
                    )
                    QuickCodingSymbolBar(
                        canUndo = curState.canUndo,
                        canRedo = curState.canRedo,
                        onUndo = viewModel::undo,
                        onRedo = viewModel::redo,
                        onIndent = viewModel::indentSelection,
                        onDedent = viewModel::dedentSelection,
                        onFormatIndent = viewModel::formatIndentation,
                        onToggleComment = viewModel::toggleCommentCurrentLine,
                        onInsertSymbol = viewModel::insertSymbol
                    )
                }
            }
        }
    }

    val movableConsolePane = remember(viewModel) {
        movableContentOf<Modifier, Boolean, IdeUiState, ConsoleMode> { mod, sideBySide, curState, curMode ->
            IntegratedConsolePane(
                lines = curState.consoleLines,
                mode = curMode,
                isRunning = curState.isRunning,
                waitingInputPrompt = curState.waitingInputPrompt,
                statusText = curState.consoleStatus,
                fontSizeSp = curState.settings.fontSizeSp,
                plots = curState.plots,
                nativeCharts = curState.nativeCharts,
                onSavePlotPng = viewModel::savePlotPng,
                onClearPlots = viewModel::clearPlots,
                onAskAiFixError = { latestOnAskAiFix() },
                isSideBySide = sideBySide,
                showSplitToggle = true,
                onToggleSplitOrientation = { latestOnToggleSplit() },
                onInputFocusChanged = { latestOnConsoleFocus(it) },
                onModeChange = viewModel::setConsoleMode,
                onClear = viewModel::clearConsole,
                onSubmitInput = viewModel::submitConsoleInput,
                onJumpToLine = { ln ->
                    viewModel.jumpToLine(ln)
                    if (curMode == ConsoleMode.EXPANDED) {
                        viewModel.setConsoleMode(ConsoleMode.SPLIT)
                    }
                },
                onCopied = { latestOnCopied() },
                modifier = mod
            )
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val totalWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val totalHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        when {
            effectiveConsoleMode == ConsoleMode.EXPANDED -> {
                movableConsolePane(Modifier.fillMaxSize(), false, state, effectiveConsoleMode)
            }
            useSideBySideSplit && effectiveConsoleMode == ConsoleMode.SPLIT -> {
                // Canonical Dual-Pane Side-by-Side Split for Medium/Expanded/Landscape
                Row(modifier = Modifier.fillMaxSize()) {
                    movableEditorPane(
                        Modifier
                            .weight(splitRatio)
                            .fillMaxHeight(),
                        state
                    )
                    // Draggable vertical splitter bar
                    val currentSplitRatio by rememberUpdatedState(splitRatio)
                    val currentOnSplitRatioChange by rememberUpdatedState(onSplitRatioChange)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(12.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surface)
                            .pointerInput(totalWidthPx) {
                                detectHorizontalDragGestures { change, dragAmount ->
                                    change.consume()
                                    currentOnSplitRatioChange(currentSplitRatio + dragAmount / totalWidthPx)
                                }
                            }
                            .testTag("horizontal_split_handle")
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(36.dp)
                                .background(palette.border, RoundedCornerShape(2.dp))
                        )
                    }
                    movableConsolePane(
                        Modifier
                            .weight(1f - splitRatio)
                            .fillMaxHeight(),
                        true,
                        state,
                        effectiveConsoleMode
                    )
                }
            }
            else -> {
                // Unified Vertical Column for both COLLAPSED and stacked SPLIT:
                // keeps CodeEditorPane mounted in the exact same slot so IME focus never drops.
                val isCollapsed = effectiveConsoleMode == ConsoleMode.COLLAPSED
                Column(modifier = Modifier.fillMaxSize()) {
                    movableEditorPane(
                        Modifier
                            .weight(if (isCollapsed) 1f else splitRatio)
                            .fillMaxWidth(),
                        state
                    )
                    if (!isCollapsed) {
                        val currentSplitRatio by rememberUpdatedState(splitRatio)
                        val currentOnSplitRatioChange by rememberUpdatedState(onSplitRatioChange)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(14.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .pointerInput(totalHeightPx) {
                                    detectVerticalDragGestures { change, dragAmount ->
                                        change.consume()
                                        currentOnSplitRatioChange(currentSplitRatio + dragAmount / totalHeightPx)
                                    }
                                }
                                .testTag("vertical_split_handle")
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(36.dp)
                                    .height(3.dp)
                                    .background(palette.border, RoundedCornerShape(2.dp))
                            )
                        }
                    }
                    movableConsolePane(
                        if (isCollapsed) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier
                                .weight(1f - splitRatio)
                                .fillMaxWidth()
                        },
                        false,
                        state,
                        effectiveConsoleMode
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactBottomNavBar(
    selected: AdaptiveDestination,
    isRunning: Boolean,
    onSelect: (AdaptiveDestination) -> Unit
) {
    val palette = LocalSyntaxPalette.current
    Column {
        HorizontalDivider(color = palette.border)
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            windowInsets = WindowInsets.navigationBars,
            modifier = Modifier.testTag("compact_bottom_nav")
        ) {
            NavigationBarItem(
                selected = selected == AdaptiveDestination.FILES,
                onClick = { onSelect(AdaptiveDestination.FILES) },
                icon = {
                    Icon(
                        imageVector = if (selected == AdaptiveDestination.FILES) Icons.Filled.Folder else Icons.Outlined.Folder,
                        contentDescription = "Files"
                    )
                },
                label = { Text("Files") }
            )
            NavigationBarItem(
                selected = selected == AdaptiveDestination.EDITOR,
                onClick = { onSelect(AdaptiveDestination.EDITOR) },
                icon = {
                    Icon(
                        imageVector = if (selected == AdaptiveDestination.EDITOR) Icons.Filled.Code else Icons.Outlined.Code,
                        contentDescription = "Editor"
                    )
                },
                label = { Text("Code") }
            )
            NavigationBarItem(
                selected = selected == AdaptiveDestination.CONSOLE,
                onClick = { onSelect(AdaptiveDestination.CONSOLE) },
                icon = {
                    Icon(
                        imageVector = if (selected == AdaptiveDestination.CONSOLE) Icons.Filled.Terminal else Icons.Outlined.Terminal,
                        contentDescription = "Console",
                        tint = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                label = { Text(if (isRunning) "Running" else "Console") }
            )
            NavigationBarItem(
                selected = selected == AdaptiveDestination.AI,
                onClick = { onSelect(AdaptiveDestination.AI) },
                icon = {
                    Icon(
                        imageVector = if (selected == AdaptiveDestination.AI) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome,
                        contentDescription = "AI Assistant"
                    )
                },
                label = { Text("AI") }
            )
        }
    }
}

@Composable
private fun AdaptiveNavigationRail(
    selected: AdaptiveDestination,
    isRunning: Boolean,
    isExplorerPinned: Boolean,
    isAiOpen: Boolean,
    onSelectDestination: (AdaptiveDestination) -> Unit,
    onOpenSnippets: () -> Unit,
    onOpenSettings: () -> Unit
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxHeight()
            .testTag("adaptive_nav_rail")
    ) {
        Spacer(Modifier.height(8.dp))
        NavigationRailItem(
            selected = isExplorerPinned,
            onClick = { onSelectDestination(AdaptiveDestination.FILES) },
            icon = {
                Icon(
                    imageVector = if (isExplorerPinned) Icons.Filled.Folder else Icons.Outlined.Folder,
                    contentDescription = "Toggle workspace files"
                )
            },
            label = { Text("Files") }
        )
        NavigationRailItem(
            selected = selected == AdaptiveDestination.EDITOR,
            onClick = { onSelectDestination(AdaptiveDestination.EDITOR) },
            icon = {
                Icon(
                    imageVector = if (selected == AdaptiveDestination.EDITOR) Icons.Filled.Code else Icons.Outlined.Code,
                    contentDescription = "Code editor"
                )
            },
            label = { Text("Code") }
        )
        NavigationRailItem(
            selected = selected == AdaptiveDestination.CONSOLE,
            onClick = { onSelectDestination(AdaptiveDestination.CONSOLE) },
            icon = {
                Icon(
                    imageVector = if (selected == AdaptiveDestination.CONSOLE) Icons.Filled.Terminal else Icons.Outlined.Terminal,
                    contentDescription = "Console",
                    tint = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            label = { Text("Console") }
        )
        NavigationRailItem(
            selected = isAiOpen,
            onClick = { onSelectDestination(AdaptiveDestination.AI) },
            icon = {
                Icon(
                    imageVector = if (isAiOpen) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome,
                    contentDescription = "Toggle AI Assistant"
                )
            },
            label = { Text("AI") }
        )
        Spacer(Modifier.weight(1f))
        IconButton(
            onClick = onOpenSnippets,
            modifier = Modifier.minimumInteractiveComponentSize()
        ) {
            Icon(Icons.Default.LibraryAdd, contentDescription = "Insert snippet")
        }
        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier.minimumInteractiveComponentSize()
        ) {
            Icon(Icons.Default.Tune, contentDescription = "Editor settings")
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun TopIdeBar(
    activeFile: String,
    isActiveFileImage: Boolean,
    isDirty: Boolean,
    isRunning: Boolean,
    isAiOpen: Boolean,
    isCompactBar: Boolean,
    showDrawerButton: Boolean,
    onOpenDrawer: () -> Unit,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onSave: () -> Unit,
    onToggleAi: () -> Unit,
    onFormatIndentation: () -> Unit,
    onToggleFind: () -> Unit,
    onOpenSnippets: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        if (showDrawerButton) {
            IconButton(
                onClick = onOpenDrawer,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("open_explorer_button")
            ) {
                Icon(Icons.Default.Menu, contentDescription = "Open file explorer")
            }
        } else {
            Spacer(Modifier.width(10.dp))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Text(
                text = "PyPocket",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (!isCompactBar && activeFile.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (isDirty) "$activeFile • unsaved" else activeFile,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = if (isDirty) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (isRunning) {
            Button(
                onClick = onStop,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .height(40.dp)
                    .testTag("stop_script_button")
            ) {
                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Stop", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            Button(
                onClick = onRun,
                enabled = activeFile.isNotEmpty() && !isActiveFileImage,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .height(40.dp)
                    .testTag("run_script_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Run", style = MaterialTheme.typography.labelLarge)
            }
        }

        IconButton(
            onClick = onSave,
            enabled = activeFile.isNotEmpty() && !isActiveFileImage,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("save_file_button")
        ) {
            Icon(
                imageVector = Icons.Default.Save,
                contentDescription = "Save file",
                tint = if (isDirty) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        IconButton(
            onClick = onToggleAi,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("toggle_ai_button")
        ) {
            Icon(
                imageVector = if (isAiOpen) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome,
                contentDescription = "Toggle AI assistant",
                tint = if (isAiOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (!isCompactBar) {
            IconButton(
                onClick = onToggleFind,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Default.Search, contentDescription = "Find and replace")
            }
        }

        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("more_actions_button")
            ) {
                Icon(Icons.Default.MoreVert, contentDescription = "More tools")
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text("Format Indentation") },
                    leadingIcon = { Icon(Icons.Default.AutoFixHigh, null) },
                    onClick = { menuExpanded = false; onFormatIndentation() }
                )
                DropdownMenuItem(
                    text = { Text("Find & Replace") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    onClick = { menuExpanded = false; onToggleFind() }
                )
                DropdownMenuItem(
                    text = { Text("Insert Snippet") },
                    leadingIcon = { Icon(Icons.Default.LibraryAdd, null) },
                    onClick = { menuExpanded = false; onOpenSnippets() }
                )
                DropdownMenuItem(
                    text = { Text("Editor Settings") },
                    leadingIcon = { Icon(Icons.Default.Tune, null) },
                    onClick = { menuExpanded = false; onOpenSettings() }
                )
            }
        }
    }
    HorizontalDivider(color = palette.border)
}

@Composable
private fun OpenTabsRow(
    openTabs: List<String>,
    activePath: String,
    dirtyPaths: Set<String>,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        openTabs.forEach { path ->
            val isActive = path == activePath
            val isDirty = path in dirtyPaths
            val label = path.substringAfterLast('/')
            val interactionSource = remember { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = when {
                    isActive -> palette.editorBg
                    isHovered -> MaterialTheme.colorScheme.surface
                    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                },
                modifier = Modifier
                    .padding(end = 4.dp)
                    .border(
                        width = 1.dp,
                        color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else palette.border,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clip(RoundedCornerShape(8.dp))
                    .hoverable(interactionSource)
                    .clickable(interactionSource = interactionSource, indication = null) { onSelectTab(path) }
                    .testTag("tab_$path")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Text(
                        text = if (isDirty) "● $label" else label,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(4.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { onCloseTab(path) }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close $label",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
        IconButton(
            onClick = onNewTab,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("new_tab_button")
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "New script",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
    HorizontalDivider(color = palette.border)
}

@Composable
private fun EmptyEditorPlaceholder(
    onNewFile: () -> Unit,
    onOpenDrawer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.widthIn(max = 480.dp)
        ) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = "No script open",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Create a new Python script or open one from your offline workspace.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onNewFile) {
                    Text("New Script")
                }
                Button(
                    onClick = onOpenDrawer,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Text("Browse Files")
                }
            }
        }
    }
}
