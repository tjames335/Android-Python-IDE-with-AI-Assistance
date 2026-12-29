package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.editor.PythonSyntaxHighlighter
import com.example.editor.PythonVisualTransformation
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette
import kotlin.math.roundToInt

@Composable
fun CodeEditorPane(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    fontSizeSp: Int,
    tabWidth: Int = 4,
    wordWrap: Boolean,
    showLineNumbers: Boolean,
    errorLine: Int?,
    onFocusChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalSyntaxPalette.current
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    val focusRequester = remember { FocusRequester() }
    val tapInteractionSource = remember { MutableInteractionSource() }
    val textMeasurer = rememberTextMeasurer()
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val text = value.text
    val cursorOffset = value.selection.start.coerceIn(0, text.length)

    // Compute line start offsets and current active 1-based line
    val lineStarts = remember(text) {
        val starts = mutableListOf(0)
        for (i in text.indices) {
            if (text[i] == '\n') starts.add(i + 1)
        }
        starts
    }
    val lineCount = lineStarts.size
    val activeLine = remember(cursorOffset, lineStarts) {
        var lo = 0
        var hi = lineStarts.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lineStarts[mid] <= cursorOffset) lo = mid + 1 else hi = mid - 1
        }
        (hi + 1).coerceAtLeast(1)
    }

    val lineHeightSp = (fontSizeSp * 1.45f).sp
    val codeTextStyle = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontSize = fontSizeSp.sp,
        lineHeight = lineHeightSp,
        color = palette.defaultText
    )

    val charAdvancePx = remember(fontSizeSp) {
        textMeasurer.measure(" ", style = codeTextStyle).size.width.toFloat().coerceAtLeast(6f)
    }
    val step = tabWidth.coerceIn(2, 8)
    val lineIndentStops = remember(text, step) {
        IntArray(lineStarts.size) { idx ->
            val startOffset = lineStarts[idx]
            val endOffset = if (idx + 1 < lineStarts.size) lineStarts[idx + 1] - 1 else text.length
            var spaces = 0
            var i = startOffset
            while (i < endOffset) {
                when (text[i]) {
                    ' ' -> spaces++
                    '\t' -> spaces += step
                    else -> break
                }
                i++
            }
            spaces / step
        }
    }

    val baseHighlighted = remember(text, palette) {
        PythonSyntaxHighlighter.buildHighlightedString(text, palette, -1)
    }
    val bracketPair = remember(text, cursorOffset) {
        PythonSyntaxHighlighter.findMatchingBracketPair(text, cursorOffset)
    }
    val visualTransformation = remember(baseHighlighted, bracketPair, palette) {
        PythonVisualTransformation(baseHighlighted, bracketPair, palette)
    }
    val gutterTextStyle = remember(fontSizeSp, palette) {
        codeTextStyle.copy(
            fontSize = (fontSizeSp - 2).coerceAtLeast(10).sp
        )
    }

    val gutterWidthDp = remember(lineCount, fontSizeSp) {
        val digits = lineCount.toString().length.coerceAtLeast(2)
        (digits * (fontSizeSp * 0.72f) + 20f).dp
    }

    val density = LocalDensity.current
    val topPaddingPx = with(density) { 12.dp.toPx() }
    val leftPaddingPx = with(density) { 10.dp.toPx() }
    val scrollMarginPx = with(density) { 28.dp.toPx() }

    // Keep the active cursor line and column always visible whenever typing, resizing, or IME opens
    LaunchedEffect(cursorOffset, textLayoutResult, viewportSize, wordWrap) {
        val layout = textLayoutResult ?: return@LaunchedEffect
        if (viewportSize.height <= 0) return@LaunchedEffect
        val safeOffset = cursorOffset.coerceIn(0, layout.layoutInput.text.length)
        val rect = layout.getCursorRect(safeOffset)

        val cursorTop = topPaddingPx + rect.top
        val cursorBottom = topPaddingPx + rect.bottom
        val visibleTop = verticalScroll.value.toFloat()
        val visibleBottom = visibleTop + viewportSize.height

        if (cursorBottom + scrollMarginPx > visibleBottom) {
            val target = (cursorBottom + scrollMarginPx - viewportSize.height)
                .roundToInt()
                .coerceIn(0, verticalScroll.maxValue)
            verticalScroll.scrollTo(target)
        } else if (cursorTop - scrollMarginPx < visibleTop) {
            val target = (cursorTop - scrollMarginPx)
                .roundToInt()
                .coerceIn(0, verticalScroll.maxValue)
            verticalScroll.scrollTo(target)
        }

        if (!wordWrap && viewportSize.width > 0) {
            val gutterPx = if (showLineNumbers) with(density) { gutterWidthDp.toPx() } else 0f
            val editorVisibleWidth = (viewportSize.width - gutterPx - leftPaddingPx).coerceAtLeast(1f)
            val visibleLeft = horizontalScroll.value.toFloat()
            val visibleRight = visibleLeft + editorVisibleWidth

            if (rect.right + scrollMarginPx > visibleRight) {
                val targetX = (rect.right + scrollMarginPx - editorVisibleWidth)
                    .roundToInt()
                    .coerceIn(0, horizontalScroll.maxValue)
                horizontalScroll.scrollTo(targetX)
            } else if (rect.left - scrollMarginPx < visibleLeft) {
                val targetX = (rect.left - scrollMarginPx)
                    .roundToInt()
                    .coerceIn(0, horizontalScroll.maxValue)
                horizontalScroll.scrollTo(targetX)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.editorBg)
            .onSizeChanged { viewportSize = it }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(verticalScroll)
                .height(IntrinsicSize.Min)
        ) {
            if (showLineNumbers) {
                val errorColor = MaterialTheme.colorScheme.error
                val gutterRightPadPx = with(density) { 6.dp.toPx() }
                val errDotRadiusPx = with(density) { 2.5.dp.toPx() }
                val errDotCenterXPx = with(density) { 5.5.dp.toPx() }
                Box(
                    modifier = Modifier
                        .width(gutterWidthDp)
                        .fillMaxHeight()
                        .background(palette.gutterBg)
                        .padding(top = 12.dp, bottom = 72.dp)
                        .drawBehind {
                            val layout = textLayoutResult
                            if (layout == null || layout.lineCount == 0) {
                                val res = textMeasurer.measure("1", gutterTextStyle.copy(color = palette.activeLineNumber))
                                drawText(
                                    textLayoutResult = res,
                                    topLeft = Offset(
                                        (size.width - gutterRightPadPx - res.size.width).coerceAtLeast(0f),
                                        0f
                                    )
                                )
                                return@drawBehind
                            }

                            val visibleTopInLayout = (verticalScroll.value.toFloat() - topPaddingPx).coerceAtLeast(0f)
                            val visibleBottomInLayout = visibleTopInLayout + viewportSize.height.coerceAtLeast(1)
                            val minVisLine = layout.getLineForVerticalPosition(visibleTopInLayout)
                            val maxVisLine = layout.getLineForVerticalPosition(visibleBottomInLayout)
                            val minOffset = layout.getLineStart(minVisLine)
                            val maxOffset = layout.getLineEnd(maxVisLine)

                            var startIdx = findLineIndexForOffset(lineStarts, minOffset)
                            if (startIdx > 0) startIdx--

                            val normalStyle = gutterTextStyle.copy(color = palette.lineNumber)
                            val activeStyle = gutterTextStyle.copy(
                                color = palette.activeLineNumber,
                                fontWeight = FontWeight.Bold
                            )
                            val errorStyle = gutterTextStyle.copy(
                                color = errorColor,
                                fontWeight = FontWeight.Bold
                            )

                            for (i in startIdx until lineStarts.size) {
                                val lineStartOff = lineStarts[i]
                                if (lineStartOff > maxOffset && i > startIdx) break
                                val safeOff = lineStartOff.coerceIn(0, layout.layoutInput.text.length)
                                val visLine = layout.getLineForOffset(safeOff).coerceIn(0, layout.lineCount - 1)
                                val lineTop = layout.getLineTop(visLine)
                                val lineBottom = layout.getLineBottom(visLine)
                                val lineNum = i + 1
                                val isActive = lineNum == activeLine
                                val isError = lineNum == errorLine
                                val style = when {
                                    isError -> errorStyle
                                    isActive -> activeStyle
                                    else -> normalStyle
                                }
                                val measured = textMeasurer.measure(lineNum.toString(), style)
                                val x = (size.width - gutterRightPadPx - measured.size.width).coerceAtLeast(0f)
                                val yPx = lineTop + (lineBottom - lineTop - measured.size.height) / 2f
                                drawText(textLayoutResult = measured, topLeft = Offset(x, yPx))
                                if (isError) {
                                    drawCircle(
                                        color = errorColor,
                                        radius = errDotRadiusPx,
                                        center = Offset(errDotCenterXPx, yPx + measured.size.height / 2f)
                                    )
                                }
                            }
                        }
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(palette.border)
                )
            }

            val editorBoxModifier = if (wordWrap) {
                Modifier.weight(1f)
            } else {
                Modifier
                    .weight(1f)
                    .horizontalScroll(horizontalScroll)
            }

            Box(
                modifier = editorBoxModifier
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = tapInteractionSource,
                        indication = null
                    ) {
                        focusRequester.requestFocus()
                    }
                    .padding(start = 10.dp, end = 16.dp, top = 12.dp, bottom = 72.dp)
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = "# Write Python 3 code here...\nprint('Hello, PyPocket!')",
                        style = codeTextStyle.copy(color = palette.comment)
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = codeTextStyle,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    visualTransformation = visualTransformation,
                    onTextLayout = { textLayoutResult = it },
                    modifier = Modifier
                        .then(if (wordWrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = 1600.dp))
                        .fillMaxHeight()
                        .focusRequester(focusRequester)
                        .onFocusChanged { onFocusChanged(it.isFocused) }
                        .drawBehind {
                            val layout = textLayoutResult ?: return@drawBehind
                            // Highlight error line
                            if (errorLine != null && errorLine in 1..lineStarts.size) {
                                val errStart = lineStarts[errorLine - 1].coerceIn(0, layout.layoutInput.text.length)
                                val visLine = layout.getLineForOffset(errStart)
                                val top = layout.getLineTop(visLine)
                                val bottom = layout.getLineBottom(visLine)
                                drawRect(
                                    color = palette.errorLineBg,
                                    topLeft = Offset(-leftPaddingPx, top),
                                    size = Size(size.width + with(density) { 26.dp.toPx() }, bottom - top)
                                )
                            }
                            // Highlight current active line
                            val curStart = lineStarts[(activeLine - 1).coerceIn(0, lineStarts.lastIndex)]
                                .coerceIn(0, layout.layoutInput.text.length)
                            val visLine = layout.getLineForOffset(curStart)
                            val top = layout.getLineTop(visLine)
                            val bottom = layout.getLineBottom(visLine)
                            drawRect(
                                color = palette.activeLineBg,
                                topLeft = Offset(-leftPaddingPx, top),
                                size = Size(size.width + with(density) { 26.dp.toPx() }, bottom - top)
                            )

                            // Draw vertical indentation guides only for visible lines
                            val activeStops = lineIndentStops.getOrElse(activeLine - 1) { 0 }
                            val guideStroke = with(density) { 1.dp.toPx() }
                            val baseGuideColor = palette.border.copy(alpha = 0.55f)
                            val activeGuideColor = palette.activeLineNumber.copy(alpha = 0.45f)
                            val visTop = (verticalScroll.value.toFloat() - topPaddingPx).coerceAtLeast(0f)
                            val visBot = visTop + viewportSize.height.coerceAtLeast(1)
                            val minVisLine = layout.getLineForVerticalPosition(visTop)
                            val maxVisLine = layout.getLineForVerticalPosition(visBot)
                            val minOff = layout.getLineStart(minVisLine)
                            val maxOff = layout.getLineEnd(maxVisLine)
                            val firstIdx = findLineIndexForOffset(lineStarts, minOff).let { if (it > 0) it - 1 else 0 }

                            for (i in firstIdx until lineStarts.size) {
                                val lStartRaw = lineStarts[i]
                                if (lStartRaw > maxOff && i > firstIdx) break
                                val stops = lineIndentStops[i]
                                if (stops <= 0) continue
                                val lStart = lStartRaw.coerceIn(0, layout.layoutInput.text.length)
                                val lVis = layout.getLineForOffset(lStart).coerceIn(0, layout.lineCount - 1)
                                val lTop = layout.getLineTop(lVis)
                                val lBottom = layout.getLineBottom(lVis)
                                for (k in 1..stops) {
                                    val x = k * step * charAdvancePx
                                    val isCurrentIndentCol = (i == activeLine - 1) || (k == activeStops && activeStops > 0)
                                    drawLine(
                                        color = if (isCurrentIndentCol) activeGuideColor else baseGuideColor,
                                        start = Offset(x, lTop),
                                        end = Offset(x, lBottom),
                                        strokeWidth = guideStroke
                                    )
                                }
                            }
                        }
                        .testTag("code_editor_field")
                )
            }
        }
    }
}

private fun findLineIndexForOffset(lineStarts: List<Int>, offset: Int): Int {
    var lo = 0
    var hi = lineStarts.lastIndex
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lineStarts[mid] <= offset) lo = mid + 1 else hi = mid - 1
    }
    return hi.coerceAtLeast(0)
}
