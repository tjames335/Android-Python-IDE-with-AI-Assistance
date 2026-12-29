package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.PlayForWork
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.AiChatMessage
import com.example.ai.AiChatUiState
import com.example.ai.AiEditorContext
import com.example.ai.AiQuickAction
import com.example.ai.ChatSegment
import com.example.data.NewWorkspaceFile
import com.example.data.WorkspaceChangeSet
import com.example.editor.PythonSyntaxHighlighter
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette

@Composable
fun AdaptiveAiPane(
    aiState: AiChatUiState,
    editorContext: AiEditorContext,
    pythonFiles: List<String>,
    selectedTargetFile: String,
    autoApplyEdits: Boolean,
    showCloseButton: Boolean,
    onClose: () -> Unit,
    onSelectTargetFile: (String) -> Unit,
    onToggleAutoApply: (Boolean) -> Unit,
    onSendPrompt: (String) -> Unit,
    onQuickAction: (AiQuickAction, String) -> Unit,
    onStopGenerating: () -> Unit,
    onClearChat: () -> Unit,
    onDeleteMessage: (Long) -> Unit,
    onUndoMessageDeletion: (Long) -> Unit,
    onDismissError: () -> Unit,
    onInsertCode: (String) -> Unit,
    onReplaceCode: (String) -> Unit,
    onApplyToFile: (String, String) -> Unit,
    onCreateNewScript: (suggestedName: String, code: String) -> Unit,
    onCreateFiles: (Long, List<NewWorkspaceFile>) -> Unit,
    onDeleteEntries: (Long, List<String>) -> Unit,
    onApplyWorkspace: (Long, WorkspaceChangeSet) -> Unit,
    onCodeCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSyntaxPalette.current
    val listState = rememberLazyListState()
    var inputText by remember { mutableStateOf("") }
    var showTargetMenu by remember { mutableStateOf(false) }
    var showDeleteAllConfirmation by rememberSaveable { mutableStateOf(false) }

    if (showDeleteAllConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteAllConfirmation = false },
            title = { Text("Are you sure you want to delete?") },
            text = { Text("This will delete all AI messages. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { showDeleteAllConfirmation = false; onClearChat() },
                    modifier = Modifier.testTag("ai_confirm_delete_all")) { Text("Delete All") }
            },
            dismissButton = { TextButton(onClick = { showDeleteAllConfirmation = false }) { Text("Cancel") } }
        )
    }

    LaunchedEffect(aiState.messages.size, aiState.deletedMessageIds.size) {
        val total = (if (aiState.messages.isEmpty() && !aiState.isGenerating) 1 else
            aiState.messages.size + if (aiState.isGenerating) 1 else 0) + aiState.deletedMessageIds.size
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    LaunchedEffect(aiState.isWaitingFirstToken, aiState.streamingText.length) {
        if (aiState.isGenerating) {
            val total = aiState.messages.size + 1 + aiState.deletedMessageIds.size
            listState.scrollToItem(total - 1)
        }
    }

    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface)
            .testTag("adaptive_ai_pane")
    ) {
        // Header bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI Coding Assistant",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val ctxLabel = buildString {
                    val targetName = selectedTargetFile.ifEmpty { editorContext.activeFileName.ifEmpty { "No .py file selected" } }
                    append("Context: $targetName")
                    if (editorContext.selectedText.isNotBlank()) {
                        append(" • selection attached")
                    } else if (editorContext.hasConsoleError) {
                        append(" • error detected")
                    }
                }
                Text(
                    text = ctxLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (editorContext.hasConsoleError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (aiState.messages.isNotEmpty() || aiState.deletedMessageIds.isNotEmpty() || aiState.conversationLoadFailed) {
                IconButton(
                    onClick = { showDeleteAllConfirmation = true },
                    enabled = !aiState.isLoadingConversation && !aiState.isClearingConversation,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("ai_clear_chat_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Delete all AI messages",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (showCloseButton) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("ai_close_pane_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close AI assistant",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        HorizontalDivider(color = palette.border)

        // Chosen Python file + Auto-Edit bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = pythonFiles.isNotEmpty() && !aiState.isBusy) {
                            showTargetMenu = true
                        }
                        .testTag("ai_target_file_selector")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = selectedTargetFile.ifEmpty { "Choose .py file" },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Select Python file",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                DropdownMenu(
                    expanded = showTargetMenu,
                    onDismissRequest = { showTargetMenu = false }
                ) {
                    pythonFiles.forEach { filePath ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = filePath,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp
                                )
                            },
                            onClick = {
                                showTargetMenu = false
                                onSelectTargetFile(filePath)
                            }
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (autoApplyEdits) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                modifier = Modifier
                    .border(
                        width = 1.dp,
                        color = if (autoApplyEdits) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else palette.border,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !aiState.isBusy) {
                        onToggleAutoApply(!autoApplyEdits)
                    }
                    .testTag("ai_auto_edit_toggle")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoFixHigh,
                        contentDescription = null,
                        tint = if (autoApplyEdits) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (autoApplyEdits) "Auto-Edit ON" else "Auto-Edit OFF",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (autoApplyEdits) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        HorizontalDivider(color = palette.border)

        // Quick Action Chips
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            AiActionChip(
                label = "Edit File",
                icon = Icons.Default.AutoFixHigh,
                highlight = false,
                enabled = !aiState.isBusy && selectedTargetFile.isNotEmpty(),
                onClick = {
                    val topic = inputText.trim()
                    inputText = ""
                    onQuickAction(AiQuickAction.EDIT_FILE, topic)
                }
            )
            AiActionChip(
                label = "Fix Error",
                icon = Icons.Default.Build,
                highlight = editorContext.hasConsoleError,
                enabled = !aiState.isBusy && (editorContext.hasConsoleError || selectedTargetFile.isNotEmpty() || editorContext.fileContent.isNotBlank()),
                onClick = { onQuickAction(AiQuickAction.FIX_ERROR, inputText) }
            )
            AiActionChip(
                label = "Review & Refactor",
                icon = Icons.Default.RateReview,
                highlight = false,
                enabled = !aiState.isBusy && (selectedTargetFile.isNotEmpty() || editorContext.fileContent.isNotBlank()),
                onClick = { onQuickAction(AiQuickAction.REVIEW_REFACTOR, inputText) }
            )
            AiActionChip(
                label = "Generate Code",
                icon = Icons.Default.Code,
                highlight = false,
                enabled = !aiState.isBusy,
                onClick = {
                    val topic = inputText.trim()
                    inputText = ""
                    onQuickAction(AiQuickAction.GENERATE_CODE, topic)
                }
            )
            AiActionChip(
                label = "New Script",
                icon = Icons.AutoMirrored.Filled.NoteAdd,
                highlight = false,
                enabled = !aiState.isBusy,
                onClick = {
                    val topic = inputText.trim()
                    inputText = ""
                    onQuickAction(AiQuickAction.NEW_SCRIPT, topic)
                }
            )
        }
        HorizontalDivider(color = palette.border)

        // Error Banner
        if (aiState.isLoadingConversation) {
            Text("Loading saved conversation…", modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
        }
        if (aiState.errorMessage != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = aiState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onDismissError,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss error",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = palette.border)
        }

        // Chat Transcript
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(palette.consoleBg)
                .testTag("ai_chat_list")
        ) {
            if (aiState.messages.isEmpty() && !aiState.isGenerating) {
                item {
                    AiEmptyStateCard(
                        hasError = editorContext.hasConsoleError,
                        onQuickAction = { act -> onQuickAction(act, "") }
                    )
                }
            } else {
                items(aiState.messages, key = { it.id }) { msg ->
                    AiMessageCard(
                        message = msg,
                        canDeleteMessage = !aiState.isBusy,
                        onDeleteMessage = { onDeleteMessage(msg.id) },
                        canApplyToEditor = editorContext.activeFileName.isNotEmpty(),
                        selectedTargetFile = selectedTargetFile,
                        hasSelection = editorContext.selectedText.isNotBlank(),
                        onInsertCode = onInsertCode,
                        onReplaceCode = onReplaceCode,
                        onApplyToTarget = { code ->
                            if (selectedTargetFile.isNotEmpty()) {
                                onApplyToFile(selectedTargetFile, code)
                            } else {
                                onReplaceCode(code)
                            }
                        },
                        onCreateNewScript = onCreateNewScript,
                        onCreateFiles = { files -> onCreateFiles(msg.id, files) },
                        onDeleteEntries = { paths -> onDeleteEntries(msg.id, paths) },
                        onApplyWorkspace = { changes -> onApplyWorkspace(msg.id, changes) },
                        onCodeCopied = onCodeCopied
                    )
                }
                if (aiState.isGenerating) {
                    item(key = "streaming_indicator") {
                        val fileRequestStart = listOf("```pypocket-files", "```pypocket-delete", "```pypocket-read", "```pypocket-edit")
                            .map { aiState.streamingText.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: -1
                        StreamingReplyCard(
                            isWaiting = aiState.isWaitingFirstToken,
                            streamingText = if (fileRequestStart >= 0) {
                                val header = aiState.streamingText.substring(fileRequestStart).lowercase()
                                val preparing = when {
                                    header.startsWith("```pypocket-delete") -> "Preparing deletion…"
                                    header.startsWith("```pypocket-read") -> "Inspecting workspace…"
                                    header.startsWith("```pypocket-edit") -> "Preparing workspace changes…"
                                    else -> "Preparing files…"
                                }
                                listOf(aiState.streamingText.take(fileRequestStart).trimEnd(), preparing)
                                    .filter { it.isNotBlank() }.joinToString("\n\n")
                            } else aiState.streamingText,
                            modelBadge = aiState.activeModelBadge
                        )
                    }
                }
            }
            items(aiState.deletedMessageIds, key = { "deleted_$it" }) { messageId ->
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp)) {
                        Text("Message deleted", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { onUndoMessageDeletion(messageId) },
                            modifier = Modifier.testTag("ai_undo_delete_$messageId")) { Text("Undo") }
                    }
                }
            }
        }

        HorizontalDivider(color = palette.border)

        // Chat Composer
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    .background(palette.editorBg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (inputText.isEmpty()) {
                    Text(
                        text = "Ask AI to work on any workspace file or folder…",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.comment,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    maxLines = 4,
                    textStyle = TextStyle(
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (inputText.isNotBlank() && !aiState.isBusy) {
                                val text = inputText
                                inputText = ""
                                onSendPrompt(text)
                            }
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_chat_input")
                )
            }
            Spacer(Modifier.width(6.dp))
            if (aiState.isGenerating) {
                IconButton(
                    onClick = onStopGenerating,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("ai_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Stop AI response",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            } else {
                IconButton(
                    onClick = {
                        if (inputText.isNotBlank() && !aiState.isBusy) {
                            val text = inputText
                            inputText = ""
                            onSendPrompt(text)
                        }
                    },
                    enabled = inputText.isNotBlank() && !aiState.isBusy,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("ai_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send prompt to AI",
                        tint = if (inputText.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AiActionChip(
    label: String,
    icon: ImageVector,
    highlight: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    val bgColor = when {
        highlight -> MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fgColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        highlight -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .border(1.dp, if (highlight) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else palette.border, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .testTag("ai_chip_$label")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = fgColor, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else fgColor
            )
        }
    }
}

@Composable
private fun AiEmptyStateCard(
    hasError: Boolean,
    onQuickAction: (AiQuickAction) -> Unit
) {
    val palette = LocalSyntaxPalette.current
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "PyPocket AI Assistant",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = "Ask questions about your active Python file, debug console tracebacks, refactor logic, or generate new numpy & matplotlib scripts with one-tap insertion.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasError) {
                AiActionChip(
                    label = "Explain & Fix Error",
                    icon = Icons.Default.Build,
                    highlight = true,
                    enabled = true,
                    onClick = { onQuickAction(AiQuickAction.FIX_ERROR) }
                )
            }
            AiActionChip(
                label = "Plot Example Script",
                icon = Icons.AutoMirrored.Filled.NoteAdd,
                highlight = false,
                enabled = true,
                onClick = { onQuickAction(AiQuickAction.NEW_SCRIPT) }
            )
        }
    }
}

@Composable
private fun AiMessageCard(
    message: AiChatMessage,
    canDeleteMessage: Boolean,
    onDeleteMessage: () -> Unit,
    canApplyToEditor: Boolean,
    selectedTargetFile: String,
    hasSelection: Boolean,
    onInsertCode: (String) -> Unit,
    onReplaceCode: (String) -> Unit,
    onApplyToTarget: (String) -> Unit,
    onCreateNewScript: (String, String) -> Unit,
    onCreateFiles: (List<NewWorkspaceFile>) -> Unit,
    onDeleteEntries: (List<String>) -> Unit,
    onApplyWorkspace: (WorkspaceChangeSet) -> Unit,
    onCodeCopied: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    val containerColor = if (message.isUser) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(12.dp))
            .background(containerColor, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (message.isUser) "You" else "PyPocket AI",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (message.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
            )
            if (message.actionBadge != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = message.actionBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (message.appliedToFile != null) {
                Spacer(Modifier.width(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Edited ${message.appliedToFile.substringAfterLast('/')}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (message.createdFiles.isNotEmpty()) {
            Text(
                text = "Created: ${message.createdFiles.joinToString()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (message.deletedEntries.isNotEmpty()) {
            Text(
                text = "Deleted: ${message.deletedEntries.joinToString()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (message.workspaceChanges.isNotEmpty()) {
            Text(message.workspaceChanges.joinToString("\n"), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
        }

        if (message.isUser || message.segments.isEmpty()) {
            Text(
                text = message.displayText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        } else {
            message.segments.forEach { seg ->
                when (seg) {
                    is ChatSegment.WorkspaceRead -> Text("Inspecting workspace…", style = MaterialTheme.typography.bodySmall)
                    is ChatSegment.WorkspaceEdit -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()
                            .border(1.dp, palette.border, RoundedCornerShape(8.dp)).padding(10.dp)) {
                            seg.changes.edits.forEach { edit ->
                                Text("Edit ${edit.path}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Text(edit.content.ifEmpty { "Empty file" }, fontFamily = JetBrainsMonoFamily,
                                    style = MaterialTheme.typography.bodySmall, maxLines = 10, overflow = TextOverflow.Ellipsis)
                            }
                            seg.changes.moves.forEach { move -> Text("Move ${move.from} → ${move.to}", style = MaterialTheme.typography.labelMedium) }
                            seg.changes.folders.forEach { folder -> Text("Create folder $folder", style = MaterialTheme.typography.labelMedium) }
                            if (message.workspaceChanges.isEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.minimumInteractiveComponentSize()
                                    .clickable { onApplyWorkspace(seg.changes) }.padding(6.dp)) {
                                    Text("Apply workspace changes", color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                    is ChatSegment.FileDeletion -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                                .border(1.dp, palette.border, RoundedCornerShape(8.dp)).padding(10.dp)
                        ) {
                            seg.paths.forEach { Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold) }
                            val deleted = seg.paths.all { path -> message.deletedEntries.any { path == it || path.startsWith("$it/") } }
                            if (!deleted) {
                                Text("Folders include all their contents.", style = MaterialTheme.typography.bodySmall)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                        .clickable { onDeleteEntries(seg.paths) }.padding(6.dp)
                                ) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                    Text("Delete", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    is ChatSegment.FileCreation -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                                .border(1.dp, palette.border, RoundedCornerShape(8.dp)).padding(10.dp)
                        ) {
                            seg.files.forEach { file ->
                                Text(file.relativePath, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    text = file.content.ifEmpty { "Empty file" },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    maxLines = 10,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!seg.files.all { it.relativePath in message.createdFiles }) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                        .clickable { onCreateFiles(seg.files) }.padding(6.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text(if (seg.files.size == 1) "Create file" else "Create files", color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                    is ChatSegment.MarkdownText -> {
                        Text(
                            text = seg.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    is ChatSegment.CodeBlock -> {
                        AiCodeBlockCard(
                            block = seg,
                            canApplyToEditor = canApplyToEditor,
                            selectedTargetFile = selectedTargetFile,
                            hasSelection = hasSelection,
                            onInsert = { onInsertCode(seg.code) },
                            onReplace = { onReplaceCode(seg.code) },
                            onApplyToTarget = { onApplyToTarget(seg.code) },
                            onNewScript = { onCreateNewScript(seg.suggestedFileName, seg.code) },
                            onCopied = onCodeCopied
                        )
                    }
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(
                onClick = onDeleteMessage,
                enabled = canDeleteMessage,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("ai_delete_message_${message.id}")
            ) {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = "Delete message",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun AiCodeBlockCard(
    block: ChatSegment.CodeBlock,
    canApplyToEditor: Boolean,
    selectedTargetFile: String,
    hasSelection: Boolean,
    onInsert: () -> Unit,
    onReplace: () -> Unit,
    onApplyToTarget: () -> Unit,
    onNewScript: () -> Unit,
    onCopied: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    val clipboard = LocalClipboardManager.current
    val highlighted = remember(block.code, palette) {
        PythonSyntaxHighlighter.buildHighlightedString(block.code, palette)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(8.dp))
            .background(palette.editorBg, RoundedCornerShape(8.dp))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                text = block.language.uppercase(),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(block.code))
                    onCopied()
                },
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy code",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        HorizontalDivider(color = palette.border)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(10.dp)
        ) {
            Text(
                text = highlighted,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = palette.defaultText
            )
        }
        HorizontalDivider(color = palette.border)
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            if (canApplyToEditor) {
                CodeBlockActionButton(
                    label = "Insert",
                    icon = Icons.Default.PlayForWork,
                    onClick = onInsert
                )
            }
            if (selectedTargetFile.isNotEmpty()) {
                CodeBlockActionButton(
                    label = "Apply ${selectedTargetFile.substringAfterLast('/')}",
                    icon = Icons.Default.FindReplace,
                    onClick = onApplyToTarget
                )
            } else if (canApplyToEditor) {
                CodeBlockActionButton(
                    label = if (hasSelection) "Replace Sel" else "Apply File",
                    icon = Icons.Default.FindReplace,
                    onClick = onReplace
                )
            }
            CodeBlockActionButton(
                label = "New Script",
                icon = Icons.AutoMirrored.Filled.NoteAdd,
                onClick = onNewScript
            )
        }
    }
}

@Composable
private fun CodeBlockActionButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .border(1.dp, palette.border, RoundedCornerShape(7.dp))
            .clip(RoundedCornerShape(7.dp))
            .clickable { onClick() }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
private fun StreamingReplyCard(
    isWaiting: Boolean,
    streamingText: String,
    modelBadge: String?
) {
    val palette = LocalSyntaxPalette.current
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isWaiting) "Thinking..." else "Streaming (${modelBadge ?: "Gemini"})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (streamingText.isNotEmpty()) {
            Text(
                text = streamingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
