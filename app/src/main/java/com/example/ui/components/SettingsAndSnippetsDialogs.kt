package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.EditorSettings
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette
import kotlin.math.roundToInt

@Composable
fun FindReplaceBar(
    findQuery: String,
    replaceQuery: String,
    onFindChange: (String) -> Unit,
    onReplaceChange: (String) -> Unit,
    onFindNext: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = findQuery,
                onValueChange = onFindChange,
                placeholder = { Text("Find...", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("find_query_input")
            )
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = onFindNext, modifier = Modifier.testTag("find_next_button")) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Find next")
            }
            IconButton(onClick = onClose, modifier = Modifier.testTag("close_find_bar_button")) {
                Icon(Icons.Default.Close, contentDescription = "Close find bar")
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = replaceQuery,
                onValueChange = onReplaceChange,
                placeholder = { Text("Replace with...", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("replace_query_input")
            )
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = onReplaceAll, modifier = Modifier.testTag("replace_all_button")) {
                Icon(Icons.Default.FindReplace, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("All")
            }
        }
        HorizontalDivider(color = palette.border, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun NameInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dialog_name_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                enabled = text.isNotBlank(),
                modifier = Modifier.testTag("dialog_confirm_button")
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ConfirmDeleteDialog(
    entryName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete '$entryName'?", style = MaterialTheme.typography.titleMedium) },
        text = { Text("This will permanently remove '$entryName' from offline storage.") },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.testTag("confirm_delete_button")) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun EditorSettingsDialog(
    useCPython: Boolean,
    running: Boolean,
    onEngineChange: (Boolean) -> Unit,
    settings: EditorSettings,
    hasDeviceKey: Boolean,
    onSaveKey: (String) -> Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onFontSizeChange: (Int) -> Unit,
    onTabWidthChange: (Int) -> Unit,
    onWordWrapChange: (Boolean) -> Unit,
    onShowLineNumbersChange: (Boolean) -> Unit,
    onAutoClosePairsChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var key by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editor Settings", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Python engine · this session", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (useCPython) "CPython ${com.example.BuildConfig.PYTHON_VERSION}" else "Kotlin · Python subset", Modifier.weight(1f))
                    androidx.compose.material3.Switch(
                        checked = useCPython, enabled = !running,
                        onCheckedChange = onEngineChange,
                        modifier = Modifier.testTag("use_cpython")
                    )
                }
                Text(
                    "CPython includes NumPy, pandas, Matplotlib, Seaborn, Plotly, SymPy, openpyxl and Pillow. " +
                        (if (com.example.BuildConfig.PYTHON_VERSION == "3.10") "SciPy and scikit-learn are included. "
                         else "SciPy and scikit-learn require the scientific build. ") +
                        "Only run trusted code. Scripts can access app data and the network. " +
                        "Switching resets console variables.",
                    style = MaterialTheme.typography.bodySmall
                )
                HorizontalDivider()
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it; failed = false },
                    label = { Text(if (hasDeviceKey) "Replace Gemini API key" else "Gemini API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    isError = failed,
                    supportingText = {
                        Text(when {
                            failed -> "Could not save the key on this device."
                            hasDeviceKey -> "Key saved. Leave blank to keep it."
                            else -> "Paste a key from Google AI Studio. It is encrypted on this phone."
                        })
                    },
                    modifier = Modifier.fillMaxWidth().testTag("gemini_key")
                )
                if (hasDeviceKey) TextButton(onClick = {
                    if (onSaveKey("")) onDismiss() else failed = true
                }) { Text("Remove saved key") }
                SettingToggleRow("Dark Obsidian IDE Theme", settings.darkTheme, onDarkThemeChange)
                SettingToggleRow("Word Wrap", settings.wordWrap, onWordWrapChange)
                SettingToggleRow("Show Line Numbers", settings.showLineNumbers, onShowLineNumbersChange)
                SettingToggleRow("Auto-Close Brackets & Quotes", settings.autoClosePairs, onAutoClosePairsChange)

                Column {
                    Text(
                        text = "Font Size: ${settings.fontSizeSp}sp",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Slider(
                        value = settings.fontSizeSp.toFloat(),
                        onValueChange = { onFontSizeChange(it.roundToInt()) },
                        valueRange = 11f..22f,
                        steps = 10
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Tab Indent Width", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.tabWidth == 2,
                            onClick = { onTabWidthChange(2) },
                            label = { Text("2 spaces") }
                        )
                        FilterChip(
                            selected = settings.tabWidth == 4,
                            onClick = { onTabWidthChange(4) },
                            label = { Text("4 spaces") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (key.isBlank() || onSaveKey(key.trim())) onDismiss() else failed = true
            }) { Text("Done") }
        }
    )
}

@Composable
private fun SettingToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

data class CodeSnippetItem(val title: String, val description: String, val code: String)

private val PYTHON_SNIPPETS = listOf(
    CodeSnippetItem(
        "Function Definition",
        "Typed Python function with docstring",
        "def process_items(items: list) -> list:\n    \"\"\"Transform items.\"\"\"\n    return [x * 2 for x in items]"
    ),
    CodeSnippetItem(
        "Class Template",
        "Class with __init__ and __str__",
        "class Item:\n    def __init__(self, name: str, value: int = 0):\n        self.name = name\n        self.value = value\n\n    def __str__(self) -> str:\n        return f\"{self.name}: {self.value}\""
    ),
    CodeSnippetItem(
        "File Read & Write",
        "Offline workspace file I/O using with open()",
        "with open(\"notes.txt\", \"w\") as f:\n    f.write(\"Saved offline!\\n\")\n\nwith open(\"notes.txt\", \"r\") as f:\n    print(f.read())"
    ),
    CodeSnippetItem(
        "JSON Serialize",
        "Dump and parse JSON data",
        "import json\n\npayload = {\"status\": \"ok\", \"items\": [1, 2, 3]}\ntext = json.dumps(payload, indent=2)\nprint(text)"
    ),
    CodeSnippetItem(
        "Try / Except Block",
        "Catch and inspect exceptions cleanly",
        "try:\n    num = int(input(\"Enter a number: \"))\n    print(f\"100 / {num} = {100 / num:.2f}\")\nexcept ValueError:\n    print(\"Please enter a valid integer.\")\nexcept ZeroDivisionError:\n    print(\"Cannot divide by zero.\")"
    ),
    CodeSnippetItem(
        "Regex Search",
        "Find patterns using re.findall",
        "import re\n\ntext = \"Order #402 shipped on 2026-12-05\"\nmatches = re.findall(r\"\\d+\", text)\nprint(\"Found numbers:\", matches)"
    ),
    CodeSnippetItem(
        "Matplotlib Chart",
        "Plot sine and cosine waves offline",
        "import numpy as np\nimport matplotlib.pyplot as plt\n\nx = np.linspace(0, 2 * np.pi, 40)\nplt.plot(x, np.sin(x), label=\"sin(x)\")\nplt.plot(x, np.cos(x), \"--\", label=\"cos(x)\")\nplt.title(\"Wave Comparison\")\nplt.xlabel(\"Radians\")\nplt.ylabel(\"Value\")\nplt.legend(True)\nplt.show()"
    ),
    CodeSnippetItem(
        "Pandas + Bar Chart",
        "Analyze tabular data and render bars",
        "import pandas as pd\nimport matplotlib.pyplot as plt\n\ndf = pd.DataFrame({\"lang\": [\"Python\", \"Kotlin\", \"Rust\"], \"score\": [95, 92, 88]})\nprint(df.describe())\nplt.bar(df[\"lang\"], df[\"score\"])\nplt.title(\"Language Scores\")\nplt.show()"
    )
)

@Composable
fun SnippetsDialog(
    onInsertSnippet: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSyntaxPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert Python Snippet", style = MaterialTheme.typography.titleLarge) },
        text = {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
            ) {
                items(PYTHON_SNIPPETS) { snippet ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .clickable {
                                onInsertSnippet(snippet.code)
                                onDismiss()
                            }
                            .padding(12.dp)
                    ) {
                        Text(
                            text = snippet.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = snippet.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = snippet.code.lines().take(3).joinToString("\n"),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
