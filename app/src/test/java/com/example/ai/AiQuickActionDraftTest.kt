package com.example.ai

import org.junit.Assert.*
import org.junit.Test

class AiQuickActionDraftTest {
    private val context = AiEditorContext(
        activeFileName = "utils/helpers.py", fileContent = "answer = 42\n", selectedText = "",
        cursorLine = 3, errorLine = null, consoleTail = "", hasConsoleError = false
    )

    @Test fun wholeFileActionsIncludeTheTailAndChatLabelsShortenedPreviews() {
        val model = AiChatViewModel(null)
        for (size in listOf(5499, 5500, 5501, 12000)) {
            val source = "#".repeat(size - 4) + "tail"
            val ctx = context.copy(fileContent = source)
            for (action in AiQuickAction.entries.filter { it != AiQuickAction.NEW_SCRIPT }) {
                assertTrue(model.buildContextualPrompt("edit", ctx, action, true).contains(source))
            }
            val preview = model.buildContextualPrompt("chat", ctx, null, true)
            assertEquals(size > 5500, preview.contains("Preview truncated"))
            assertEquals("chat", model.buildContextualPrompt("chat", ctx, null, false))
        }
    }

    @Test fun everyShortcutPreparesAnEditableDraftWithoutSending() {
        for (action in AiQuickAction.entries) {
            val model = AiChatViewModel(null)
            model.prepareQuickAction(action, context)
            val state = model.uiState.value
            assertEquals(action, state.quickActionDraft!!.action)
            assertTrue(state.quickActionDraft.prompt.isNotBlank())
            assertEquals(context, state.quickActionDraft.editorContext)
            assertTrue(state.messages.isEmpty())
            assertFalse(state.isGenerating)
        }
    }

    @Test fun editingThePromptKeepsTheReviewedActionFileAndContext() {
        val model = AiChatViewModel(null)
        model.prepareQuickAction(AiQuickAction.FIX_ERROR, context)
        val prompt = "Fix only the division error.\nKeep the existing function names."
        model.updateQuickActionPrompt(prompt)
        val draft = model.uiState.value.quickActionDraft!!
        assertEquals(prompt, draft.prompt)
        assertEquals(AiQuickAction.FIX_ERROR, draft.action)
        assertEquals("utils/helpers.py", draft.targetFilePath)
        assertEquals(context, draft.editorContext)
        assertTrue(model.uiState.value.messages.isEmpty())
        assertFalse(model.uiState.value.isGenerating)
    }

    @Test fun cancellingAndSendingABlankDraftNeverStartsARequest() {
        val model = AiChatViewModel(null)
        model.prepareQuickAction(AiQuickAction.REVIEW_REFACTOR, context)
        model.updateQuickActionPrompt(" \n ")
        model.sendQuickActionDraft(autoApply = true)
        assertNotNull(model.uiState.value.quickActionDraft)
        assertTrue(model.uiState.value.messages.isEmpty())
        assertFalse(model.uiState.value.isGenerating)
        model.dismissQuickActionDraft()
        assertNull(model.uiState.value.quickActionDraft)
        assertTrue(model.uiState.value.messages.isEmpty())
    }

    @Test fun fullNestedPathIsShownAndNewScriptHasANewFileDestination() {
        val edit = AiQuickActionDraft.create(AiQuickAction.EDIT_FILE, context, "add a test", context.activeFileName)
        assertEquals("Applies to: utils/helpers.py", edit.destinationLabel)
        assertTrue(edit.prompt.contains("utils/helpers.py"))
        assertTrue(edit.prompt.contains("add a test"))
        val newScript = AiQuickActionDraft.create(AiQuickAction.NEW_SCRIPT, context, "Create a calculator", context.activeFileName)
        assertEquals("Creates: a new file in the workspace", newScript.destinationLabel)
        assertEquals("Create a calculator", newScript.prompt)
    }

    @Test fun defaultReviewKeepsSelectionInstructionsAndGenerationKeepsCursorContext() {
        val selection = context.copy(selectedText = "answer = 42")
        val review = AiQuickActionDraft.create(AiQuickAction.REVIEW_REFACTOR, selection, "", selection.activeFileName)
        assertTrue(review.prompt.contains("selected code in utils/helpers.py"))
        val generate = AiQuickActionDraft.create(AiQuickAction.GENERATE_CODE, context, "", context.activeFileName)
        assertTrue(generate.prompt.contains("line 3 of utils/helpers.py"))
    }

    @Test fun autoApplyRequiresOneCompleteUnambiguousBlock() {
        fun candidate(reply: String) = AiChatViewModel.autoApplyCandidate(AiChatViewModel.parseChatSegments(reply))
        val source = "marker = '```'\nprint(marker)"
        val block = "```python\n$source\n```"
        assertEquals(source, candidate("Here is the file\n$block")?.code)
        assertNull(candidate("$block\nExample\n```python\nprint(42)\n```"))
        assertNull(candidate("$block\n```python\nunfinished"))
        assertNull(candidate("```python\n\n```"))
    }
}
