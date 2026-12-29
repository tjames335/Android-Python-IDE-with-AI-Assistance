package com.example.python

class PyLexer(private val source: String) {
    private var pos = 0
    private var line = 1
    private var col = 1
    private val indentStack = ArrayDeque<Int>().apply { addLast(0) }
    private var parenDepth = 0
    private var atLineStart = true

    fun tokenize(): List<PyToken> {
        val tokens = mutableListOf<PyToken>()
        val len = source.length

        while (pos < len) {
            if (atLineStart && parenDepth == 0) {
                var indent = 0
                val startCol = col
                while (pos < len) {
                    when (source[pos]) {
                        ' ' -> { indent++; advance() }
                        '\t' -> { indent += 4 - (indent % 4); advance() }
                        else -> break
                    }
                }
                if (pos >= len) break
                val ch = source[pos]
                if (ch == '\n' || ch == '\r' || ch == '#') {
                    // Blank or comment-only line: ignore indentation
                    if (ch == '#') skipComment()
                    if (pos < len && (source[pos] == '\n' || source[pos] == '\r')) {
                        consumeNewline()
                    }
                    continue
                }
                atLineStart = false
                val top = indentStack.last()
                if (indent > top) {
                    indentStack.addLast(indent)
                    tokens.add(PyToken(TokenType.INDENT, "", line, startCol))
                } else if (indent < top) {
                    while (indentStack.last() > indent) {
                        indentStack.removeLast()
                        tokens.add(PyToken(TokenType.DEDENT, "", line, startCol))
                    }
                    if (indentStack.last() != indent) {
                        throw PyRuntimeError(
                            "IndentationError",
                            "unindent does not match any outer indentation level",
                            line,
                            startCol
                        )
                    }
                }
            }

            if (pos >= len) break
            val ch = source[pos]

            // Whitespace inside line
            if (ch == ' ' || ch == '\t') {
                advance()
                continue
            }

            // Explicit line continuation
            if (ch == '\\') {
                advance()
                if (pos < len && source[pos] == '\r') advance()
                if (pos < len && source[pos] == '\n') {
                    line++; col = 1; pos++
                    continue
                }
                throw PyRuntimeError("SyntaxError", "unexpected character after line continuation character", line, col)
            }

            // Comment
            if (ch == '#') {
                skipComment()
                continue
            }

            // Newlines
            if (ch == '\n' || ch == '\r') {
                val nlLine = line
                val nlCol = col
                consumeNewline()
                if (parenDepth == 0) {
                    if (tokens.isNotEmpty() && tokens.last().type != TokenType.NEWLINE && tokens.last().type != TokenType.INDENT) {
                        tokens.add(PyToken(TokenType.NEWLINE, "\n", nlLine, nlCol))
                    }
                    atLineStart = true
                }
                continue
            }

            val tokLine = line
            val tokCol = col

            // String prefixes (f, r, b, u, fr, rf)
            if ((ch == 'f' || ch == 'F' || ch == 'r' || ch == 'R' || ch == 'u' || ch == 'U' || ch == 'b' || ch == 'B') &&
                pos + 1 < len
            ) {
                val next = source[pos + 1]
                val next2 = if (pos + 2 < len) source[pos + 2] else '\u0000'
                if (next == '\'' || next == '"') {
                    val isF = ch == 'f' || ch == 'F'
                    val isRaw = ch == 'r' || ch == 'R'
                    advance()
                    val strVal = readStringLiteral(isRaw)
                    tokens.add(
                        PyToken(
                            if (isF) TokenType.FSTRING else TokenType.STRING,
                            strVal,
                            tokLine,
                            tokCol,
                            isRaw = isRaw
                        )
                    )
                    continue
                } else if (((ch.lowercaseChar() == 'f' && next.lowercaseChar() == 'r') ||
                            (ch.lowercaseChar() == 'r' && next.lowercaseChar() == 'f')) &&
                    (next2 == '\'' || next2 == '"')
                ) {
                    advance(); advance()
                    val strVal = readStringLiteral(isRaw = true)
                    tokens.add(PyToken(TokenType.FSTRING, strVal, tokLine, tokCol, isRaw = true))
                    continue
                }
            }

            // String literals
            if (ch == '\'' || ch == '"') {
                val strVal = readStringLiteral(isRaw = false)
                tokens.add(PyToken(TokenType.STRING, strVal, tokLine, tokCol))
                continue
            }

            // Numbers (or .5 float, or ...)
            if (ch.isDigit() || (ch == '.' && pos + 1 < len && source[pos + 1].isDigit())) {
                tokens.add(readNumber(tokLine, tokCol))
                continue
            }

            // Identifiers & Keywords
            if (ch.isLetter() || ch == '_') {
                val start = pos
                while (pos < len && (source[pos].isLetterOrDigit() || source[pos] == '_')) {
                    advance()
                }
                val word = source.substring(start, pos)
                val kw = PyKeywords.map[word]
                tokens.add(PyToken(kw ?: TokenType.IDENT, word, tokLine, tokCol))
                continue
            }

            // Three-char operators
            if (pos + 2 < len) {
                val tri = source.substring(pos, pos + 3)
                val triType = when (tri) {
                    "**=" -> TokenType.DOUBLE_STAR_EQ
                    "//=" -> TokenType.DOUBLE_SLASH_EQ
                    "<<=" -> TokenType.LSHIFT_EQ
                    ">>=" -> TokenType.RSHIFT_EQ
                    "..." -> TokenType.ELLIPSIS
                    else -> null
                }
                if (triType != null) {
                    advance(); advance(); advance()
                    tokens.add(PyToken(triType, tri, tokLine, tokCol))
                    continue
                }
            }

            // Two-char operators
            if (pos + 1 < len) {
                val bi = source.substring(pos, pos + 2)
                val biType = when (bi) {
                    "**" -> TokenType.DOUBLE_STAR
                    "//" -> TokenType.DOUBLE_SLASH
                    "==" -> TokenType.EQ_EQ
                    "!=" -> TokenType.NOT_EQ
                    "<=" -> TokenType.LT_EQ
                    ">=" -> TokenType.GT_EQ
                    "<<" -> TokenType.LSHIFT
                    ">>" -> TokenType.RSHIFT
                    "+=" -> TokenType.PLUS_EQ
                    "-=" -> TokenType.MINUS_EQ
                    "*=" -> TokenType.STAR_EQ
                    "/=" -> TokenType.SLASH_EQ
                    "%=" -> TokenType.PERCENT_EQ
                    "&=" -> TokenType.AMP_EQ
                    "|=" -> TokenType.PIPE_EQ
                    "^=" -> TokenType.CARET_EQ
                    ":=" -> TokenType.WALRUS
                    "->" -> TokenType.ARROW
                    else -> null
                }
                if (biType != null) {
                    advance(); advance()
                    tokens.add(PyToken(biType, bi, tokLine, tokCol))
                    continue
                }
            }

            // Single-char operators & delimiters
            val singleType = when (ch) {
                '+' -> TokenType.PLUS
                '-' -> TokenType.MINUS
                '*' -> TokenType.STAR
                '/' -> TokenType.SLASH
                '%' -> TokenType.PERCENT
                '<' -> TokenType.LT
                '>' -> TokenType.GT
                '&' -> TokenType.AMP
                '|' -> TokenType.PIPE
                '^' -> TokenType.CARET
                '~' -> TokenType.TILDE
                '=' -> TokenType.EQ
                '(' -> { parenDepth++; TokenType.LPAREN }
                ')' -> { if (parenDepth > 0) parenDepth--; TokenType.RPAREN }
                '[' -> { parenDepth++; TokenType.LBRACKET }
                ']' -> { if (parenDepth > 0) parenDepth--; TokenType.RBRACKET }
                '{' -> { parenDepth++; TokenType.LBRACE }
                '}' -> { if (parenDepth > 0) parenDepth--; TokenType.RBRACE }
                ',' -> TokenType.COMMA
                ':' -> TokenType.COLON
                '.' -> TokenType.DOT
                ';' -> TokenType.SEMI
                '@' -> TokenType.AT
                else -> throw PyRuntimeError("SyntaxError", "invalid character '$ch'", tokLine, tokCol)
            }
            advance()
            tokens.add(PyToken(singleType, ch.toString(), tokLine, tokCol))
        }

        if (tokens.isNotEmpty() && tokens.last().type != TokenType.NEWLINE && tokens.last().type != TokenType.DEDENT) {
            tokens.add(PyToken(TokenType.NEWLINE, "\n", line, col))
        }
        while (indentStack.size > 1) {
            indentStack.removeLast()
            tokens.add(PyToken(TokenType.DEDENT, "", line, col))
        }
        tokens.add(PyToken(TokenType.EOF, "", line, col))
        return tokens
    }

    private fun advance() {
        pos++
        col++
    }

    private fun skipComment() {
        while (pos < source.length && source[pos] != '\n' && source[pos] != '\r') {
            advance()
        }
    }

    private fun consumeNewline() {
        if (pos < source.length && source[pos] == '\r') pos++
        if (pos < source.length && source[pos] == '\n') pos++
        line++
        col = 1
    }

    private fun readStringLiteral(isRaw: Boolean): String {
        val quote = source[pos]
        val startLine = line
        val startCol = col
        val isTriple = pos + 2 < source.length && source[pos + 1] == quote && source[pos + 2] == quote
        if (isTriple) {
            advance(); advance(); advance()
        } else {
            advance()
        }

        val sb = StringBuilder()
        while (pos < source.length) {
            val ch = source[pos]
            if (isTriple) {
                if (ch == quote && pos + 2 < source.length && source[pos + 1] == quote && source[pos + 2] == quote) {
                    advance(); advance(); advance()
                    return sb.toString()
                }
                if (ch == '\n' || ch == '\r') {
                    consumeNewline()
                    sb.append('\n')
                    continue
                }
            } else {
                if (ch == quote) {
                    advance()
                    return sb.toString()
                }
                if (ch == '\n' || ch == '\r') {
                    throw PyRuntimeError("SyntaxError", "unterminated string literal", startLine, startCol)
                }
            }

            if (ch == '\\') {
                advance()
                if (pos >= source.length) {
                    throw PyRuntimeError("SyntaxError", "unterminated string literal", startLine, startCol)
                }
                val esc = source[pos]
                if (isRaw) {
                    if (esc == '\n' || esc == '\r') {
                        consumeNewline()
                        sb.append("\\\n")
                    } else {
                        sb.append('\\').append(esc)
                        advance()
                    }
                } else {
                    when (esc) {
                        'n' -> { sb.append('\n'); advance() }
                        't' -> { sb.append('\t'); advance() }
                        'r' -> { sb.append('\r'); advance() }
                        '\\' -> { sb.append('\\'); advance() }
                        '\'' -> { sb.append('\''); advance() }
                        '"' -> { sb.append('"'); advance() }
                        '0' -> { sb.append('\u0000'); advance() }
                        'b' -> { sb.append('\b'); advance() }
                        'f' -> { sb.append('\u000C'); advance() }
                        'a' -> { sb.append('\u0007'); advance() }
                        'v' -> { sb.append('\u000B'); advance() }
                        '\n', '\r' -> consumeNewline()
                        'x' -> {
                            advance()
                            val hex = readHex(2, startLine, startCol)
                            sb.append(hex.toInt(16).toChar())
                        }
                        'u' -> {
                            advance()
                            val hex = readHex(4, startLine, startCol)
                            sb.append(hex.toInt(16).toChar())
                        }
                        else -> {
                            sb.append('\\').append(esc)
                            advance()
                        }
                    }
                }
            } else {
                sb.append(ch)
                advance()
            }
        }
        throw PyRuntimeError("SyntaxError", "unterminated string literal", startLine, startCol)
    }

    private fun readHex(count: Int, errLine: Int, errCol: Int): String {
        if (pos + count > source.length) {
            throw PyRuntimeError("SyntaxError", "truncated \\x/\\u escape", errLine, errCol)
        }
        val sub = source.substring(pos, pos + count)
        if (!sub.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            throw PyRuntimeError("SyntaxError", "invalid \\x/\\u escape", errLine, errCol)
        }
        repeat(count) { advance() }
        return sub
    }

    private fun readNumber(tokLine: Int, tokCol: Int): PyToken {
        val start = pos
        val len = source.length
        if (source[pos] == '0' && pos + 1 < len) {
            val next = source[pos + 1].lowercaseChar()
            if (next == 'x' || next == 'b' || next == 'o') {
                advance(); advance()
                while (pos < len && (source[pos].isLetterOrDigit() || source[pos] == '_')) {
                    advance()
                }
                return PyToken(TokenType.INT, source.substring(start, pos), tokLine, tokCol)
            }
        }

        var isFloat = false
        while (pos < len && (source[pos].isDigit() || source[pos] == '_')) {
            advance()
        }
        if (pos < len && source[pos] == '.' && (pos + 1 >= len || source[pos + 1] != '.')) {
            isFloat = true
            advance()
            while (pos < len && (source[pos].isDigit() || source[pos] == '_')) {
                advance()
            }
        }
        if (pos < len && (source[pos] == 'e' || source[pos] == 'E')) {
            isFloat = true
            advance()
            if (pos < len && (source[pos] == '+' || source[pos] == '-')) advance()
            if (pos >= len || !source[pos].isDigit()) {
                throw PyRuntimeError("SyntaxError", "invalid decimal literal", tokLine, tokCol)
            }
            while (pos < len && (source[pos].isDigit() || source[pos] == '_')) {
                advance()
            }
        }
        val lexeme = source.substring(start, pos)
        if (pos < len && source[pos].lowercaseChar() == 'j') {
            advance()
            return PyToken(TokenType.IMAGINARY, lexeme, tokLine, tokCol)
        }
        return PyToken(if (isFloat) TokenType.FLOAT else TokenType.INT, lexeme, tokLine, tokCol)
    }
}
