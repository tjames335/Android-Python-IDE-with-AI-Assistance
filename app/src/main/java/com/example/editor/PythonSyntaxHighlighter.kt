package com.example.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.example.ui.theme.SyntaxPalette

object PythonSyntaxHighlighter {

    private val KEYWORDS = setOf(
        "and", "as", "assert", "async", "await", "break", "class", "continue",
        "def", "del", "elif", "else", "except", "finally", "for", "from",
        "global", "if", "import", "in", "is", "lambda", "nonlocal", "not",
        "or", "pass", "raise", "return", "try", "while", "with", "yield"
    )

    private val CONSTANTS = setOf("True", "False", "None", "self", "cls")

    private val BUILTINS = setOf(
        "abs", "all", "any", "bin", "bool", "callable", "chr", "dict", "dir",
        "divmod", "enumerate", "filter", "float", "format", "getattr", "hasattr",
        "hash", "hex", "id", "input", "int", "isinstance", "issubclass", "len",
        "list", "map", "max", "min", "oct", "open", "ord", "pow", "print",
        "range", "repr", "reversed", "round", "set", "setattr", "slice",
        "sorted", "str", "sum", "super", "tuple", "type", "zip",
        "Exception", "ValueError", "TypeError", "KeyError", "IndexError",
        "ZeroDivisionError", "RuntimeError", "AssertionError", "FileNotFoundError"
    )

    fun buildHighlightedString(
        text: String,
        palette: SyntaxPalette,
        cursorOffset: Int = -1
    ): AnnotatedString {
        val builder = AnnotatedString.Builder(text)
        val n = text.length
        var i = 0
        var expectDefName = false

        val kwStyle = SpanStyle(color = palette.keyword, fontWeight = FontWeight.SemiBold)
        val constStyle = SpanStyle(color = palette.constant, fontWeight = FontWeight.Medium)
        val builtinStyle = SpanStyle(color = palette.builtin)
        val defStyle = SpanStyle(color = palette.definition, fontWeight = FontWeight.SemiBold)
        val strStyle = SpanStyle(color = palette.string)
        val numStyle = SpanStyle(color = palette.number)
        val commentStyle = SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic)
        val decoratorStyle = SpanStyle(color = palette.decorator)
        val opStyle = SpanStyle(color = palette.operator)
        val interpStyle = SpanStyle(color = palette.interpolation, fontWeight = FontWeight.SemiBold)

        while (i < n) {
            val ch = text[i]

            // Comment
            if (ch == '#') {
                val start = i
                while (i < n && text[i] != '\n') i++
                builder.addStyle(commentStyle, start, i)
                expectDefName = false
                continue
            }

            // Decorator
            if (ch == '@' && isStartOfLineWhitespace(text, i)) {
                val start = i
                i++
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '.')) i++
                builder.addStyle(decoratorStyle, start, i)
                expectDefName = false
                continue
            }

            // Prefixed string (f"...", r"...", fr"...")
            if ((ch in "fFrRuUbB") && i + 1 < n && (text[i + 1] == '\'' || text[i + 1] == '"' ||
                        ((ch.lowercaseChar() == 'f' && text[i + 1].lowercaseChar() == 'r' ||
                                ch.lowercaseChar() == 'r' && text[i + 1].lowercaseChar() == 'f') &&
                                i + 2 < n && (text[i + 2] == '\'' || text[i + 2] == '"')))
            ) {
                val prefixStart = i
                val isFString = ch == 'f' || ch == 'F' || (i + 1 < n && (text[i + 1] == 'f' || text[i + 1] == 'F'))
                if (text[i + 1] != '\'' && text[i + 1] != '"') i += 2 else i += 1
                val strEnd = scanStringEnd(text, i)
                builder.addStyle(strStyle, prefixStart, strEnd)
                if (isFString) {
                    highlightFStringBraces(text, i, strEnd, builder, interpStyle)
                }
                i = strEnd
                expectDefName = false
                continue
            }

            // Plain string
            if (ch == '\'' || ch == '"') {
                val start = i
                val end = scanStringEnd(text, start)
                builder.addStyle(strStyle, start, end)
                i = end
                expectDefName = false
                continue
            }

            // Numbers
            if (ch.isDigit() || (ch == '.' && i + 1 < n && text[i + 1].isDigit())) {
                val start = i
                val basePrefix = if (ch == '0' && i + 1 < n) text[i + 1].lowercaseChar() else '\u0000'
                if (basePrefix == 'x' || basePrefix == 'b' || basePrefix == 'o') {
                    i += 2
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                } else {
                    while (i < n && (text[i].isDigit() || text[i] == '_')) i++
                    if (i < n && text[i] == '.') {
                        i++
                        while (i < n && (text[i].isDigit() || text[i] == '_')) i++
                    }
                    if (i < n && (text[i] == 'e' || text[i] == 'E')) {
                        i++
                        if (i < n && (text[i] == '+' || text[i] == '-')) i++
                        while (i < n && (text[i].isDigit() || text[i] == '_')) i++
                    }
                }
                builder.addStyle(numStyle, start, i)
                expectDefName = false
                continue
            }

            // Identifiers & Keywords
            if (ch.isLetter() || ch == '_') {
                val start = i
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                val word = text.substring(start, i)
                when {
                    expectDefName -> {
                        builder.addStyle(defStyle, start, i)
                        expectDefName = false
                    }
                    word in KEYWORDS -> {
                        builder.addStyle(kwStyle, start, i)
                        expectDefName = (word == "def" || word == "class")
                    }
                    word in CONSTANTS -> builder.addStyle(constStyle, start, i)
                    word in BUILTINS -> builder.addStyle(builtinStyle, start, i)
                    else -> {
                        // Highlight function call name if followed by '('
                        var j = i
                        while (j < n && text[j] == ' ') j++
                        if (j < n && text[j] == '(') {
                            builder.addStyle(defStyle, start, i)
                        }
                    }
                }
                continue
            }

            // Operators
            if (ch in "+-*/%=<>!&|^~:") {
                builder.addStyle(opStyle, i, i + 1)
                i++
                expectDefName = false
                continue
            }

            if (!ch.isWhitespace()) {
                expectDefName = false
            }
            i++
        }

        // Highlight matching bracket pair at cursor
        if (cursorOffset in 0..n) {
            findMatchingBracketPair(text, cursorOffset)?.let { (a, b) ->
                val matchStyle = SpanStyle(
                    background = palette.bracketMatchBg,
                    fontWeight = FontWeight.Bold
                )
                builder.addStyle(matchStyle, a, a + 1)
                builder.addStyle(matchStyle, b, b + 1)
            }
        }

        return builder.toAnnotatedString()
    }

    fun withBracketHighlight(
        base: AnnotatedString,
        bracketPair: Pair<Int, Int>?,
        palette: SyntaxPalette
    ): AnnotatedString {
        if (bracketPair == null) return base
        val (a, b) = bracketPair
        if (a !in 0 until base.length || b !in 0 until base.length) return base
        val matchStyle = SpanStyle(
            background = palette.bracketMatchBg,
            fontWeight = FontWeight.Bold
        )
        return AnnotatedString.Builder(base).apply {
            addStyle(matchStyle, a, a + 1)
            addStyle(matchStyle, b, b + 1)
        }.toAnnotatedString()
    }

    private fun isStartOfLineWhitespace(text: String, idx: Int): Boolean {
        var k = idx - 1
        while (k >= 0) {
            val c = text[k]
            if (c == '\n') return true
            if (c != ' ' && c != '\t' && c != '\r') return false
            k--
        }
        return true
    }

    private fun scanStringEnd(text: String, quoteStart: Int): Int {
        val n = text.length
        val quote = text[quoteStart]
        val isTriple = quoteStart + 2 < n && text[quoteStart + 1] == quote && text[quoteStart + 2] == quote
        var i = quoteStart + if (isTriple) 3 else 1
        while (i < n) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (isTriple) {
                if (c == quote && i + 2 < n && text[i + 1] == quote && text[i + 2] == quote) {
                    return i + 3
                }
            } else {
                if (c == quote || c == '\n') {
                    return if (c == quote) i + 1 else i
                }
            }
            i++
        }
        return n
    }

    private fun highlightFStringBraces(
        text: String,
        start: Int,
        end: Int,
        builder: AnnotatedString.Builder,
        interpStyle: SpanStyle
    ) {
        var i = start
        while (i < end) {
            if (text[i] == '{') {
                if (i + 1 < end && text[i + 1] == '{') {
                    i += 2
                    continue
                }
                val openIdx = i
                var depth = 1
                i++
                while (i < end && depth > 0) {
                    if (text[i] == '{') depth++
                    else if (text[i] == '}') depth--
                    i++
                }
                if (depth == 0) {
                    builder.addStyle(interpStyle, openIdx, i)
                }
            } else {
                i++
            }
        }
    }

    fun findMatchingBracketPair(text: String, cursor: Int): Pair<Int, Int>? {
        val len = text.length
        if (len == 0) return null
        for (step in 0..1) {
            val idx = cursor - 1 + step
            if (idx !in 0 until len) continue
            val ch = text[idx]
            val matchingClose = when (ch) {
                '(' -> ')'
                '[' -> ']'
                '{' -> '}'
                else -> '\u0000'
            }
            if (matchingClose != '\u0000') {
                var depth = 0
                for (j in idx until len) {
                    val c = text[j]
                    if (c == ch) depth++
                    else if (c == matchingClose) {
                        depth--
                        if (depth == 0) return idx to j
                    }
                }
            }
            val matchingOpen = when (ch) {
                ')' -> '('
                ']' -> '['
                '}' -> '{'
                else -> '\u0000'
            }
            if (matchingOpen != '\u0000') {
                var depth = 0
                for (j in idx downTo 0) {
                    val c = text[j]
                    if (c == ch) depth++
                    else if (c == matchingOpen) {
                        depth--
                        if (depth == 0) return j to idx
                    }
                }
            }
        }
        return null
    }
}

class PythonVisualTransformation(
    private val cachedBase: AnnotatedString,
    private val bracketPair: Pair<Int, Int>?,
    private val palette: SyntaxPalette
) : VisualTransformation {
    private val transformedText by lazy(LazyThreadSafetyMode.NONE) {
        TransformedText(
            text = PythonSyntaxHighlighter.withBracketHighlight(cachedBase, bracketPair, palette),
            offsetMapping = OffsetMapping.Identity
        )
    }

    override fun filter(text: AnnotatedString): TransformedText {
        return if (text.text.length == cachedBase.text.length && text.text == cachedBase.text) {
            transformedText
        } else {
            TransformedText(
                text = PythonSyntaxHighlighter.buildHighlightedString(text.text, palette),
                offsetMapping = OffsetMapping.Identity
            )
        }
    }
}
