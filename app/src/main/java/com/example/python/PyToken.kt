package com.example.python

enum class TokenType {
    // Literals & identifiers
    INT, FLOAT, IMAGINARY, STRING, FSTRING, IDENT,

    // Keywords
    FALSE, NONE, TRUE,
    AND, AS, ASSERT, BREAK, CLASS, CONTINUE, DEF, DEL,
    ELIF, ELSE, EXCEPT, FINALLY, FOR, FROM, GLOBAL, IF,
    IMPORT, IN, IS, LAMBDA, NONLOCAL, NOT, OR, PASS,
    RAISE, RETURN, TRY, WHILE, WITH, YIELD,

    // Operators & delimiters
    PLUS, MINUS, STAR, SLASH, DOUBLE_SLASH, PERCENT, DOUBLE_STAR,
    EQ_EQ, NOT_EQ, LT, LT_EQ, GT, GT_EQ,
    AMP, PIPE, CARET, TILDE, LSHIFT, RSHIFT,
    EQ, PLUS_EQ, MINUS_EQ, STAR_EQ, SLASH_EQ, DOUBLE_SLASH_EQ,
    PERCENT_EQ, DOUBLE_STAR_EQ, AMP_EQ, PIPE_EQ, CARET_EQ,
    LSHIFT_EQ, RSHIFT_EQ, WALRUS,
    LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
    COMMA, COLON, DOT, SEMI, AT, ARROW, ELLIPSIS,

    // Structure
    NEWLINE, INDENT, DEDENT, EOF
}

data class PyToken(
    val type: TokenType,
    val lexeme: String,
    val line: Int,
    val col: Int,
    val isRaw: Boolean = false
)

object PyKeywords {
    val map: Map<String, TokenType> = mapOf(
        "False" to TokenType.FALSE,
        "None" to TokenType.NONE,
        "True" to TokenType.TRUE,
        "and" to TokenType.AND,
        "as" to TokenType.AS,
        "assert" to TokenType.ASSERT,
        "break" to TokenType.BREAK,
        "class" to TokenType.CLASS,
        "continue" to TokenType.CONTINUE,
        "def" to TokenType.DEF,
        "del" to TokenType.DEL,
        "elif" to TokenType.ELIF,
        "else" to TokenType.ELSE,
        "except" to TokenType.EXCEPT,
        "finally" to TokenType.FINALLY,
        "for" to TokenType.FOR,
        "from" to TokenType.FROM,
        "global" to TokenType.GLOBAL,
        "if" to TokenType.IF,
        "import" to TokenType.IMPORT,
        "in" to TokenType.IN,
        "is" to TokenType.IS,
        "lambda" to TokenType.LAMBDA,
        "nonlocal" to TokenType.NONLOCAL,
        "not" to TokenType.NOT,
        "or" to TokenType.OR,
        "pass" to TokenType.PASS,
        "raise" to TokenType.RAISE,
        "return" to TokenType.RETURN,
        "try" to TokenType.TRY,
        "while" to TokenType.WHILE,
        "with" to TokenType.WITH,
        "yield" to TokenType.YIELD
    )
}
