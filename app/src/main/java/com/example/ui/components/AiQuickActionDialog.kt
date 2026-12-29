package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ai.AiQuickAction
import com.example.ai.AiQuickActionDraft

@Composable
fun AiQuickActionDialog(
    draft: AiQuickActionDraft,
    sendingEnabled: Boolean,
    onPromptChange: (String) -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(draft.action.label) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = draft.destinationLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("ai_shortcut_target")
                )
                if (draft.action == AiQuickAction.NEW_SCRIPT && draft.targetFilePath.isNotBlank()) {
                    Text("Reference file: ${draft.targetFilePath}", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = draft.prompt,
                    onValueChange = onPromptChange,
                    label = { Text("Prompt") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().testTag("ai_shortcut_prompt")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onSend,
                enabled = sendingEnabled && draft.prompt.isNotBlank(),
                modifier = Modifier.testTag("ai_shortcut_send")
            ) { Text("Send") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
