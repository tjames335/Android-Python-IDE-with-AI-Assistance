package com.example.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

object PythonIndentationHelper {

    private val BLOCK_EXIT_REGEX = Regex("""^(return|break|continue|pass|raise)(\b.*)?$""")

    fun indentLines(value: TextFieldValue, tabWidth: Int): TextFieldValue {
        val text = value.text
        val indentStr = " ".repeat(tabWidth.coerceIn(2, 8))
        val selMin = value.selection.min.coerceIn(0, text.length)
        val selMax = value.selection.max.coerceIn(0, text.length)

        val firstLineStart = lineStartAt(text, selMin)
        val effectiveEnd = if (selMax > selMin && selMax > 0 && text[selMax - 1] == '\n') selMax - 1 else selMax
        val lastLineStart = lineStartAt(text, effectiveEnd)

        val lineStarts = collectLineStartsInRange(text, firstLineStart, lastLineStart)
        val sb = StringBuilder(text.length + lineStarts.size * indentStr.length)
        var prevIdx = 0
        var shiftBeforeMin = 0
        var totalAdded = 0

        for (ls in lineStarts) {
            sb.append(text, prevIdx, ls)
            sb.append(indentStr)
            if (ls <= selMin) shiftBeforeMin += indentStr.length
            totalAdded += indentStr.length
            prevIdx = ls
        }
        sb.append(text, prevIdx, text.length)

        val newText = sb.toString()
        val newSelection = if (selMin == selMax) {
            TextRange((selMin + shiftBeforeMin).coerceIn(0, newText.length))
        } else {
            val newStart = (selMin + shiftBeforeMin).coerceIn(0, newText.length)
            val newEnd = (selMax + totalAdded).coerceIn(newStart, newText.length)
            TextRange(newStart, newEnd)
        }
        return TextFieldValue(newText, newSelection)
    }

    fun dedentLines(value: TextFieldValue, tabWidth: Int): TextFieldValue {
        val text = value.text
        val step = tabWidth.coerceIn(2, 8)
        val selMin = value.selection.min.coerceIn(0, text.length)
        val selMax = value.selection.max.coerceIn(0, text.length)

        val firstLineStart = lineStartAt(text, selMin)
        val effectiveEnd = if (selMax > selMin && selMax > 0 && text[selMax - 1] == '\n') selMax - 1 else selMax
        val lastLineStart = lineStartAt(text, effectiveEnd)

        val lineStarts = collectLineStartsInRange(text, firstLineStart, lastLineStart)
        val sb = StringBuilder(text.length)
        var prevIdx = 0
        var removedBeforeOrAtMin = 0
        var totalRemoved = 0

        for (ls in lineStarts) {
            sb.append(text, prevIdx, ls)
            var removeCount = 0
            if (ls < text.length && text[ls] == '\t') {
                removeCount = 1
            } else {
                while (removeCount < step && ls + removeCount < text.length && text[ls + removeCount] == ' ') {
                    removeCount++
                }
            }
            if (ls < selMin) {
                val maxRemovableBeforeMin = (selMin - ls).coerceAtMost(removeCount)
                removedBeforeOrAtMin += maxRemovableBeforeMin
            }
            totalRemoved += removeCount
            prevIdx = ls + removeCount
        }
        sb.append(text, prevIdx, text.length)

        val newText = sb.toString()
        val newSelection = if (selMin == selMax) {
            TextRange((selMin - removedBeforeOrAtMin).coerceIn(0, newText.length))
        } else {
            val newStart = (selMin - removedBeforeOrAtMin).coerceIn(0, newText.length)
            val newEnd = (selMax - totalRemoved).coerceIn(newStart, newText.length)
            TextRange(newStart, newEnd)
        }
        return TextFieldValue(newText, newSelection)
    }

    fun smartEnter(newText: String, cursorAfterNewline: Int, tabWidth: Int): TextFieldValue {
        val step = tabWidth.coerceIn(2, 8)
        val prevLineStart = newText.lastIndexOf('\n', cursorAfterNewline - 2) + 1
        val prevLine = newText.substring(prevLineStart, cursorAfterNewline - 1)

        val rawIndent = prevLine.takeWhile { it == ' ' || it == '\t' }
        val baseSpaces = rawIndent.sumOf { if (it == '\t') step else 1 }

        val codeWithoutComment = stripLineComment(prevLine).trim()
        val nextSpaces = when {
            codeWithoutComment.endsWith(":") -> baseSpaces + step
            BLOCK_EXIT_REGEX.matches(codeWithoutComment) -> (baseSpaces - step).coerceAtLeast(0)
            else -> baseSpaces
        }

        if (nextSpaces == 0) {
            return TextFieldValue(newText, TextRange(cursorAfterNewline))
        }
        val indentStr = " ".repeat(nextSpaces)
        val updated = newText.substring(0, cursorAfterNewline) + indentStr + newText.substring(cursorAfterNewline)
        return TextFieldValue(updated, TextRange(cursorAfterNewline + indentStr.length))
    }

    fun smartBackspaceDedent(oldVal: TextFieldValue, newVal: TextFieldValue, tabWidth: Int): TextFieldValue? {
        if (!oldVal.selection.collapsed || !newVal.selection.collapsed) return null
        val oldCursor = oldVal.selection.start
        val newCursor = newVal.selection.start
        if (oldCursor <= 0 || newCursor != oldCursor - 1) return null
        if (oldVal.text.length - newVal.text.length != 1) return null
        if (oldVal.text[oldCursor - 1] != ' ') return null

        val lineStart = lineStartAt(oldVal.text, oldCursor)
        val beforeOldCursor = oldVal.text.substring(lineStart, oldCursor)
        if (beforeOldCursor.isEmpty() || beforeOldCursor.any { it != ' ' }) return null

        val step = tabWidth.coerceIn(2, 8)
        val oldSpaces = beforeOldCursor.length
        val targetSpaces = ((oldSpaces - 1) / step) * step
        val remainingSpaces = newCursor - lineStart
        if (remainingSpaces <= targetSpaces) return null

        val cleaned = newVal.text.removeRange(lineStart + targetSpaces, newCursor)
        val finalCursor = (lineStart + targetSpaces).coerceIn(0, cleaned.length)
        return TextFieldValue(cleaned, TextRange(finalCursor))
    }

    fun formatIndentation(value: TextFieldValue, tabWidth: Int): TextFieldValue {
        val step = tabWidth.coerceIn(2, 8)
        val lines = value.text.split('\n')
        val levels = mutableListOf(0 to 0) // Original columns to formatted columns, not rounded widths.
        val scanner = IndentationScanner()
        var mayIndent = false
        var seenStatement = false
        var statementShift = 0
        val formattedLines = lines.mapIndexed { index, line ->
            val ending = if (line.endsWith('\r')) "\r" else ""
            val content = line.removeSuffix("\r")
            val leading = content.takeWhile { it == ' ' || it == '\t' }
            val columns = indentationColumns(leading)
            val inString = scanner.inString
            val continuation = scanner.isContinuation
            val body = content.substring(leading.length)

            if (!inString && !continuation && (body.isBlank() || body.startsWith('#'))) {
                if (body.isBlank()) "" + ending else {
                    // Comments never push or pop Python's indentation stack.
                    val target = levels.lastOrNull { it.first == columns }?.second
                        ?: if (mayIndent && columns > levels.last().first) levels.last().second + step else columns
                    " ".repeat(target) + body.trimEnd() + ending
                }
            } else {
                var target = columns
                if (!inString && !continuation) {
                    if (columns > levels.last().first) {
                        require(mayIndent || !seenStatement) { "Unexpected indentation on line ${index + 1}. Fix it before formatting." }
                        levels.add(columns to (levels.last().second + step))
                    } else {
                        while (levels.last().first > columns) levels.removeAt(levels.lastIndex)
                        require(levels.last().first == columns) {
                            "Inconsistent indentation on line ${index + 1}. Fix it before formatting."
                        }
                    }
                    target = levels.last().second
                    statementShift = target - columns
                    seenStatement = true
                } else if (!inString) {
                    // Keep continuation alignment relative to its logical statement.
                    target = (columns + statementShift).coerceAtLeast(0)
                }
                scanner.scan(content)
                if (!scanner.isContinuation) mayIndent = scanner.opensBlock
                if (inString) line else {
                    val code = if (scanner.inString) body else body.trimEnd()
                    val prefix = if (continuation && target == columns) leading else " ".repeat(target)
                    prefix + code + ending
                }
            }
        }
        val resultText = formattedLines.joinToString("\n")
        fun mapOffset(offset: Int): Int {
            val originalOffset = offset.coerceIn(0, value.text.length)
            var originalStart = 0
            var formattedStart = 0
            for (i in lines.indices) {
                val original = lines[i]
                val formatted = formattedLines[i]
                if (originalOffset <= originalStart + original.length) {
                    val column = originalOffset - originalStart
                    val oldPrefix = original.takeWhile { it == ' ' || it == '\t' }.length
                    val newPrefix = formatted.takeWhile { it == ' ' || it == '\t' }.length
                    val mapped = if (column >= oldPrefix) newPrefix + column - oldPrefix else column.coerceAtMost(newPrefix)
                    return formattedStart + mapped.coerceIn(0, formatted.length)
                }
                originalStart += original.length + 1
                formattedStart += formatted.length + 1
            }
            return resultText.length
        }
        return TextFieldValue(resultText, TextRange(mapOffset(value.selection.start), mapOffset(value.selection.end)))
    }

    private fun indentationColumns(prefix: String): Int {
        var columns = 0
        // Match tab stops in the app's Python lexer; output width is the user's chosen setting.
        prefix.forEach { columns += if (it == '\t') 4 - columns % 4 else 1 }
        return columns
    }

    /** Track only lexical boundaries needed for indentation; never interpret string contents as code. */
    private class IndentationScanner {
        private var quote: Char? = null
        private var triple = false
        private var brackets = 0
        private var backslash = false
        val inString: Boolean get() = quote != null
        val isContinuation: Boolean get() = inString || brackets > 0 || backslash
        var opensBlock = false
            private set

        fun scan(line: String) {
            var i = 0
            var lastCode: Char? = null
            backslash = false
            while (i < line.length) {
                val c = line[i]
                val delimiter = quote
                if (delimiter != null) {
                    if (c == '\\') {
                        i += 2
                    } else if (c == delimiter && (!triple || line.startsWith("$delimiter$delimiter$delimiter", i))) {
                        i += if (triple) 3 else 1
                        quote = null
                    } else i++
                } else {
                    when (c) {
                        '#' -> break
                        '\'', '"' -> {
                            quote = c
                            triple = line.startsWith("$c$c$c", i)
                            lastCode = c
                            i += if (triple) 3 else 1
                            continue
                        }
                        '(', '[', '{' -> brackets++
                        ')', ']', '}' -> brackets = (brackets - 1).coerceAtLeast(0)
                    }
                    if (!c.isWhitespace()) lastCode = c
                    i++
                }
            }
            backslash = quote == null && lastCode == '\\'
            opensBlock = !isContinuation && lastCode == ':'
        }
    }

    private fun lineStartAt(text: String, offset: Int): Int {
        if (offset <= 0) return 0
        val idx = text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0))
        return if (idx == -1) 0 else idx + 1
    }

    private fun collectLineStartsInRange(text: String, firstLineStart: Int, lastLineStart: Int): List<Int> {
        val starts = mutableListOf<Int>()
        var cur = firstLineStart
        while (cur <= lastLineStart) {
            starts.add(cur)
            val nl = text.indexOf('\n', cur)
            if (nl == -1 || nl + 1 > lastLineStart) break
            cur = nl + 1
        }
        return starts
    }

    private fun stripLineComment(line: String): String {
        var inSingle = false
        var inDouble = false
        var escaped = false
        for (i in line.indices) {
            val c = line[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\') {
                escaped = true
                continue
            }
            if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == '"' && !inSingle) inDouble = !inDouble
            else if (c == '#' && !inSingle && !inDouble) return line.substring(0, i)
        }
        return line
    }
}
