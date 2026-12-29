package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.ai.AiChatMessage
import com.example.ai.AiChatUiState
import com.example.ai.AiEditorContext
import com.example.ai.ChatSegment
import com.example.ui.components.AdaptiveAiPane
import com.example.ui.components.IntegratedConsolePane
import com.example.ui.theme.PyPocketTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UiRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun messageDeleteButtonAppearsUnderCorrespondingMessage() {
        val messages = listOf(
            AiChatMessage(id = 1L, isUser = true, displayText = "First user message"),
            AiChatMessage(
                id = 2L,
                isUser = false,
                displayText = "Second assistant reply",
                segments = listOf(ChatSegment.MarkdownText("Second assistant reply"))
            )
        )
        composeRule.setContent {
            PyPocketTheme(darkTheme = true) {
                AdaptiveAiPane(
                    aiState = AiChatUiState(messages = messages),
                    editorContext = AiEditorContext(
                        activeFileName = "test.py",
                        fileContent = "print('hi')",
                        selectedText = "",
                        cursorLine = 1,
                        errorLine = null,
                        consoleTail = "",
                        hasConsoleError = false
                    ),
                    pythonFiles = listOf("test.py"),
                    selectedTargetFile = "test.py",
                    autoApplyEdits = true,
                    showCloseButton = false,
                    onClose = {},
                    onSelectTargetFile = {},
                    onToggleAutoApply = {},
                    onSendPrompt = {},
                    onQuickAction = { _, _ -> },
                    onStopGenerating = {},
                    onClearChat = {},
                    onDeleteMessage = {},
                    onUndoMessageDeletion = {},
                    onDismissError = {},
                    onInsertCode = {},
                    onReplaceCode = {},
                    onApplyToFile = { _, _ -> },
                    onCreateNewScript = { _, _ -> },
                    onCreateFiles = { _, _ -> },
                    onDeleteEntries = { _, _ -> },
                    onApplyWorkspace = { _, _ -> },
                    onCodeCopied = {}
                )
            }
        }

        val firstMsgBounds = composeRule.onNodeWithText("First user message").getBoundsInRoot()
        val firstDeleteBounds = composeRule.onNodeWithTag("ai_delete_message_1").getBoundsInRoot()
        val secondMsgBounds = composeRule.onNodeWithText("Second assistant reply").getBoundsInRoot()
        val secondDeleteBounds = composeRule.onNodeWithTag("ai_delete_message_2").getBoundsInRoot()

        assertTrue(firstDeleteBounds.top >= firstMsgBounds.bottom)
        assertTrue(firstDeleteBounds.bottom <= secondMsgBounds.top)
        assertTrue(secondDeleteBounds.top >= secondMsgBounds.bottom)
    }

    @Test
    fun interruptedStatusDoesNotShowFixAiButton() {
        composeRule.setContent {
            PyPocketTheme(darkTheme = true) {
                IntegratedConsolePane(
                    lines = listOf(
                        ConsoleLine(1L, "▶ Running test.py", ConsoleLogType.SYSTEM),
                        ConsoleLine(2L, "■ Interrupted by user (KeyboardInterrupt)", ConsoleLogType.SYSTEM)
                    ),
                    mode = ConsoleMode.EXPANDED,
                    isRunning = false,
                    waitingInputPrompt = null,
                    statusText = "Interrupted",
                    fontSizeSp = 13,
                    onAskAiFixError = {},
                    onModeChange = {},
                    onClear = {},
                    onSubmitInput = {},
                    onJumpToLine = {},
                    onCopied = {}
                )
            }
        }

        composeRule.onNodeWithTag("console_fix_ai_button").assertDoesNotExist()
    }

    @Test
    fun runtimeErrorStatusStillShowsFixAiButton() {
        composeRule.setContent {
            PyPocketTheme(darkTheme = true) {
                IntegratedConsolePane(
                    lines = listOf(
                        ConsoleLine(1L, "▶ Running test.py", ConsoleLogType.SYSTEM),
                        ConsoleLine(2L, "NameError: name 'x' is not defined", ConsoleLogType.STDERR)
                    ),
                    mode = ConsoleMode.EXPANDED,
                    isRunning = false,
                    waitingInputPrompt = null,
                    statusText = "NameError (line 1)",
                    fontSizeSp = 13,
                    onAskAiFixError = {},
                    onModeChange = {},
                    onClear = {},
                    onSubmitInput = {},
                    onJumpToLine = {},
                    onCopied = {}
                )
            }
        }

        composeRule.onNodeWithTag("console_fix_ai_button").assertIsDisplayed()
    }
}
