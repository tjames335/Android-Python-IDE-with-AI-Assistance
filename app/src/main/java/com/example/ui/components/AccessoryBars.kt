package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.editor.CompletionKind
import com.example.editor.CompletionSuggestion
import com.example.editor.PythonAutocompleteEngine
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette

@Composable
fun AutocompleteStrip(
    result: PythonAutocompleteEngine.AutocompleteResult?,
    onSelect: (CompletionSuggestion) -> Unit
) {
    val palette = LocalSyntaxPalette.current
    AnimatedVisibility(visible = result != null && result.suggestions.isNotEmpty()) {
        val suggestions = result?.suggestions.orEmpty()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            HorizontalDivider(color = palette.border)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("autocomplete_strip")
            ) {
                items(suggestions, key = { "${it.kind}_${it.label}_${it.detail}" }) { item ->
                    val badgeColor = when (item.kind) {
                        CompletionKind.KEYWORD -> palette.keyword
                        CompletionKind.BUILTIN, CompletionKind.FUNCTION -> palette.builtin
                        CompletionKind.CLASS -> palette.definition
                        CompletionKind.SNIPPET -> MaterialTheme.colorScheme.secondary
                        CompletionKind.MODULE -> palette.interpolation
                        CompletionKind.METHOD -> palette.decorator
                        CompletionKind.VARIABLE -> MaterialTheme.colorScheme.primary
                    }
                    val interactionSource = remember { MutableInteractionSource() }
                    val isHovered by interactionSource.collectIsHoveredAsState()
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isHovered) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .hoverable(interactionSource)
                            .clickable(interactionSource = interactionSource, indication = null) { onSelect(item) }
                            .testTag("autocomplete_item_${item.label}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .background(badgeColor.copy(alpha = 0.18f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = item.kind.badge,
                                    color = badgeColor,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = item.label,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (item.detail.isNotEmpty()) {
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = item.detail,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class SymbolKey(val label: String, val insert: String, val cursorBack: Int = 0)

private val QUICK_SYMBOLS = listOf(
    SymbolKey("TAB", "\t"),
    SymbolKey(":", ":"),
    SymbolKey("(", "()", 1),
    SymbolKey(")", ")"),
    SymbolKey("[", "[]", 1),
    SymbolKey("]", "]"),
    SymbolKey("{", "{}", 1),
    SymbolKey("}", "}"),
    SymbolKey("=", " = "),
    SymbolKey("\"", "\"\"", 1),
    SymbolKey("'", "''", 1),
    SymbolKey("#", "# "),
    SymbolKey("_", "_"),
    SymbolKey(".", "."),
    SymbolKey(",", ", "),
    SymbolKey("+", " + "),
    SymbolKey("-", " - "),
    SymbolKey("*", "*"),
    SymbolKey("/", "/"),
    SymbolKey("<", "<"),
    SymbolKey(">", ">")
)

@Composable
fun QuickCodingSymbolBar(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onIndent: () -> Unit,
    onDedent: () -> Unit,
    onFormatIndent: () -> Unit,
    onToggleComment: () -> Unit,
    onInsertSymbol: (String, Int) -> Unit
) {
    val palette = LocalSyntaxPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        HorizontalDivider(color = palette.border)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 2.dp)
        ) {
            IconButton(
                onClick = onUndo,
                enabled = canUndo,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("undo_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onRedo,
                enabled = canRedo,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("redo_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onDedent,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("dedent_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.FormatIndentDecrease,
                    contentDescription = "Dedent lines",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onIndent,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("indent_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.FormatIndentIncrease,
                    contentDescription = "Indent lines",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onFormatIndent,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("format_indent_button")
            ) {
                Icon(
                    imageVector = Icons.Default.AutoFixHigh,
                    contentDescription = "Format indentation",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onToggleComment,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("comment_toggle_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Tag,
                    contentDescription = "Toggle comment",
                    modifier = Modifier.size(18.dp)
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(24.dp)
                    .background(palette.border)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp)
            ) {
                QUICK_SYMBOLS.forEach { key ->
                    val interactionSource = remember { MutableInteractionSource() }
                    val isHovered by interactionSource.collectIsHoveredAsState()
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isHovered) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .hoverable(interactionSource)
                            .clickable { onInsertSymbol(key.insert, key.cursorBack) }
                            .padding(horizontal = if (key.label == "TAB") 12.dp else 13.dp)
                            .testTag("symbol_key_${key.label}")
                    ) {
                        Text(
                            text = key.label,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = if (key.label == "TAB") 11.sp else 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (key.label == "TAB") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
