package com.example.ai

/** Keep the reviewed prompt and its file context together, even when the selected tab changes. */
data class AiQuickActionDraft(
    val action: AiQuickAction,
    val prompt: String,
    val targetFilePath: String,
    val editorContext: AiEditorContext
) {
    val destinationLabel: String get() = if (action == AiQuickAction.NEW_SCRIPT) {
        "Creates: a new file in the workspace"
    } else "Applies to: ${targetFilePath.ifBlank { "No file selected" }}"

    companion object {
        fun create(action: AiQuickAction, context: AiEditorContext, topic: String, target: String): AiQuickActionDraft {
            val path = target.ifBlank { context.activeFileName }
            val label = path.ifBlank { "my_script.py" }
            val prompt = when (action) {
                AiQuickAction.EDIT_FILE -> if (topic.isNotBlank()) {
                    "Edit $label: $topic. Return the complete updated Python file."
                } else {
                    "Clean up and improve $label while preserving its behavior. Return the complete updated Python file."
                }
                AiQuickAction.FIX_ERROR -> "Explain the error in $label and provide the complete fixed Python file."
                AiQuickAction.REVIEW_REFACTOR -> if (context.selectedText.isNotBlank()) {
                    "Review the selected code in $label and return the complete updated Python file with cleaner, more Pythonic refactoring."
                } else {
                    "Review $label for bugs, edge cases, and cleaner refactoring. Return the complete updated Python file."
                }
                AiQuickAction.GENERATE_CODE -> if (topic.isNotBlank()) {
                    "Update $label by adding: $topic. Return the complete updated Python file."
                } else {
                    "Generate helpful Python code to add around line ${context.cursorLine} of $label and return the complete updated Python file."
                }
                AiQuickAction.NEW_SCRIPT -> topic.ifBlank {
                    "Create a new runnable Python script (including `# filename: ...` on the first line) for plotting sample data with numpy and matplotlib.pyplot."
                }
            }
            return AiQuickActionDraft(action, prompt, path, context)
        }
    }
}
