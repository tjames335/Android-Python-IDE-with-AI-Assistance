package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.HorizontalSplit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerticalSplit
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.python.PyPlotFigure
import com.example.ui.ConsoleLine
import com.example.ui.ConsoleLogType
import com.example.ui.ConsoleMode
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette

@Composable
fun IntegratedConsolePane(
    lines: List<ConsoleLine>,
    mode: ConsoleMode,
    isRunning: Boolean,
    waitingInputPrompt: String?,
    statusText: String,
    fontSizeSp: Int,
    plots: List<PyPlotFigure> = emptyList(),
    nativeCharts: List<String> = emptyList(),
    onSavePlotPng: (PyPlotFigure) -> Unit = {},
    onClearPlots: () -> Unit = {},
    onAskAiFixError: (() -> Unit)? = null,
    isSideBySide: Boolean = false,
    showSplitToggle: Boolean = false,
    onToggleSplitOrientation: () -> Unit = {},
    onInputFocusChanged: (Boolean) -> Unit = {},
    onModeChange: (ConsoleMode) -> Unit,
    onClear: () -> Unit,
    onSubmitInput: (String) -> Unit,
    onJumpToLine: (ConsoleLine) -> Unit,
    onCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSyntaxPalette.current
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var inputText by remember { mutableStateOf("") }
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Console, 1 = Plots

    val chartCount = nativeCharts.size + plots.size
    LaunchedEffect(chartCount, nativeCharts.lastOrNull()) {
        if (chartCount > 0) {
            activeTab = 1
        } else if (activeTab == 1) {
            activeTab = 0
        }
    }

    LaunchedEffect(lines.lastOrNull()?.id, isRunning) {
        if (lines.isNotEmpty()) {
            if (isRunning) {
                listState.scrollToItem(lines.lastIndex)
            } else {
                listState.animateScrollToItem(lines.lastIndex)
            }
        }
    }

    Column(
        modifier = modifier
            .background(palette.consoleBg)
    ) {
        if (!isSideBySide) {
            HorizontalDivider(thickness = 1.dp, color = palette.border)
        }

        // Console Toolbar Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            if (chartCount > 0) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (activeTab == 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { activeTab = 0 }
                            .testTag("console_tab_output")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Icon(Icons.Default.Terminal, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Console", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (activeTab == 1) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { activeTab = 1 }
                            .testTag("console_tab_plots")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Icon(Icons.Default.ShowChart, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Plots ($chartCount)", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            } else {
                Icon(
                    imageVector = Icons.Default.Terminal,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Console",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.width(8.dp))

            val hasErrorStatus = statusText.contains("Error", ignoreCase = true)
            val isInterruptedStatus = statusText.contains("Interrupted")
            val statusColor = when {
                waitingInputPrompt != null -> MaterialTheme.colorScheme.secondary
                isRunning -> MaterialTheme.colorScheme.primary
                hasErrorStatus -> MaterialTheme.colorScheme.error
                isInterruptedStatus -> MaterialTheme.colorScheme.secondary
                else -> palette.systemInfo
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .background(statusColor.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(statusColor, CircleShape)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (waitingInputPrompt != null) "Waiting input" else statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (hasErrorStatus && onAskAiFixError != null) {
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onAskAiFixError() }
                        .testTag("console_fix_ai_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Ask AI to fix error",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Fix AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (mode != ConsoleMode.COLLAPSED) {
                if (showSplitToggle && mode == ConsoleMode.SPLIT) {
                    IconButton(
                        onClick = onToggleSplitOrientation,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("console_split_orientation_button")
                    ) {
                        Icon(
                            imageVector = if (isSideBySide) Icons.Default.HorizontalSplit else Icons.Default.VerticalSplit,
                            contentDescription = if (isSideBySide) "Switch to stacked split" else "Switch to side-by-side split",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(
                    onClick = {
                        val allText = lines.joinToString("\n") { it.text }
                        clipboard.setText(AnnotatedString(allText))
                        onCopied()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("console_copy_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy console output",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onClear,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("console_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Clear console",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = {
                        onModeChange(
                            if (mode == ConsoleMode.EXPANDED) ConsoleMode.SPLIT else ConsoleMode.EXPANDED
                        )
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("console_expand_button")
                ) {
                    Icon(
                        imageVector = if (mode == ConsoleMode.EXPANDED) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                        contentDescription = if (mode == ConsoleMode.EXPANDED) "Split console" else "Expand console",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            IconButton(
                onClick = {
                    onModeChange(
                        if (mode == ConsoleMode.COLLAPSED) ConsoleMode.SPLIT else ConsoleMode.COLLAPSED
                    )
                },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("console_collapse_button")
            ) {
                Icon(
                    imageVector = if (mode == ConsoleMode.COLLAPSED) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (mode == ConsoleMode.COLLAPSED) "Show console" else "Minimize console",
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (mode != ConsoleMode.COLLAPSED) {
            HorizontalDivider(color = palette.border)

            if (activeTab == 1 && nativeCharts.isNotEmpty()) {
                NativeChartPane(nativeCharts, onClearPlots, Modifier.weight(1f).fillMaxWidth())
            } else if (activeTab == 1 && plots.isNotEmpty()) {
                PlotViewerPane(
                    plots = plots,
                    onSavePng = onSavePlotPng,
                    onClearPlots = onClearPlots,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                // Streaming Output Area
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("console_output_list")
                ) {
                    if (lines.isEmpty()) {
                        item {
                            Text(
                                text = "Tap ▶ Run to execute your script, or type Python expressions below.",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = palette.comment
                            )
                        }
                    } else {
                        items(lines, key = { it.id }) { line ->
                            val textColor = when (line.type) {
                                ConsoleLogType.STDOUT -> palette.stdout
                                ConsoleLogType.STDERR -> palette.stderr
                                ConsoleLogType.STDIN -> MaterialTheme.colorScheme.secondary
                                ConsoleLogType.SYSTEM -> palette.systemInfo
                                ConsoleLogType.REPL_IN -> MaterialTheme.colorScheme.primary
                                ConsoleLogType.REPL_OUT -> palette.number
                            }
                            val isClickableJump = line.type == ConsoleLogType.STDERR && line.jumpToLine != null
                            Text(
                                text = line.text,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = (fontSizeSp - 1).coerceAtLeast(11).sp,
                                lineHeight = (fontSizeSp * 1.38f).sp,
                                color = textColor,
                                textDecoration = if (isClickableJump && line.text.contains("line ")) TextDecoration.Underline else TextDecoration.None,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isClickableJump) {
                                            Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .clickable { onJumpToLine(line) }
                                        } else Modifier
                                    )
                            )
                        }
                    }
                }

                // Interactive Stdin / REPL Prompt Bar
                val isPrompting = waitingInputPrompt != null
                val promptBorder = if (isPrompting) MaterialTheme.colorScheme.secondary else palette.border
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .border(1.dp, promptBorder, RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    Text(
                        text = if (isPrompting) "stdin>" else ">>>",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isPrompting) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = if (isPrompting) "Enter input for '$waitingInputPrompt'..." else "Evaluate Python expression (REPL)...",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = palette.comment,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (isRunning && !isPrompting) return@KeyboardActions
                                    val submitted = inputText
                                    inputText = ""
                                    onSubmitInput(submitted)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { onInputFocusChanged(it.isFocused) }
                                .testTag("console_input_field")
                        )
                    }
                    IconButton(
                        enabled = !isRunning || isPrompting,
                        onClick = {
                            val submitted = inputText
                            inputText = ""
                            onSubmitInput(submitted)
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("console_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send to console",
                            tint = if (isPrompting) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
