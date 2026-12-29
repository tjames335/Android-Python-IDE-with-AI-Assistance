package com.example.python

import java.math.BigInteger

class PyParser(private val tokens: List<PyToken>) {
    private var idx = 0

    private fun peek(offset: Int = 0): PyToken {
        val target = idx + offset
        return if (target < tokens.size) tokens[target] else tokens.last()
    }

    private fun check(type: TokenType) = peek().type == type

    private fun match(vararg types: TokenType): Boolean {
        if (peek().type in types) {
            idx++
            return true
        }
        return false
    }

    private fun expect(type: TokenType, msg: String): PyToken {
        if (peek().type == type) {
            return tokens[idx++]
        }
        val t = peek()
        throw PyRuntimeError("SyntaxError", "$msg (got '${t.lexeme.ifEmpty { t.type.name }}')", t.line, t.col)
    }

    private fun skipNewlines() {
        while (match(TokenType.NEWLINE)) { /* skip */ }
    }

    fun parseModule(): List<Stmt> {
        val stmts = mutableListOf<Stmt>()
        skipNewlines()
        while (!check(TokenType.EOF)) {
            stmts.addAll(parseStmt())
            skipNewlines()
        }
        return stmts
    }

    private fun parseStmt(): List<Stmt> {
        val t = peek()
        return when (t.type) {
            TokenType.AT -> listOf(parseDecorated())
            TokenType.DEF -> listOf(parseDef(emptyList()))
            TokenType.CLASS -> listOf(parseClass(emptyList()))
            TokenType.IF -> listOf(parseIf())
            TokenType.WHILE -> listOf(parseWhile())
            TokenType.FOR -> listOf(parseFor())
            TokenType.TRY -> listOf(parseTry())
            TokenType.WITH -> listOf(parseWith())
            else -> parseSimpleStmts()
        }
    }

    private fun parseSimpleStmts(): List<Stmt> {
        val list = mutableListOf<Stmt>()
        list.add(parseSimpleStmt())
        while (match(TokenType.SEMI)) {
            if (check(TokenType.NEWLINE) || check(TokenType.EOF)) break
            list.add(parseSimpleStmt())
        }
        if (!check(TokenType.EOF) && !check(TokenType.DEDENT)) {
            expect(TokenType.NEWLINE, "expected newline after statement")
        }
        return list
    }

    private fun parseSimpleStmt(): Stmt {
        val t = peek()
        return when (t.type) {
            TokenType.RETURN -> {
                idx++
                val v = if (isStmtEnd()) null else parseTupleOrExpr()
                ReturnStmt(v, t.line, t.col)
            }
            TokenType.YIELD -> {
                idx++
                val v = if (isStmtEnd()) null else parseTupleOrExpr()
                YieldStmt(v, t.line, t.col)
            }
            TokenType.BREAK -> { idx++; BreakStmt(t.line, t.col) }
            TokenType.CONTINUE -> { idx++; ContinueStmt(t.line, t.col) }
            TokenType.PASS -> { idx++; PassStmt(t.line, t.col) }
            TokenType.DEL -> {
                idx++
                val targets = mutableListOf<Expr>()
                targets.add(parseStarExpr())
                while (match(TokenType.COMMA)) {
                    if (isStmtEnd()) break
                    targets.add(parseStarExpr())
                }
                DelStmt(targets, t.line, t.col)
            }
            TokenType.GLOBAL -> {
                idx++
                val names = mutableListOf(expect(TokenType.IDENT, "expected identifier").lexeme)
                while (match(TokenType.COMMA)) {
                    names.add(expect(TokenType.IDENT, "expected identifier").lexeme)
                }
                GlobalStmt(names, t.line, t.col)
            }
            TokenType.NONLOCAL -> {
                idx++
                val names = mutableListOf(expect(TokenType.IDENT, "expected identifier").lexeme)
                while (match(TokenType.COMMA)) {
                    names.add(expect(TokenType.IDENT, "expected identifier").lexeme)
                }
                NonlocalStmt(names, t.line, t.col)
            }
            TokenType.RAISE -> {
                idx++
                val exc = if (isStmtEnd()) null else parseExpr()
                RaiseStmt(exc, t.line, t.col)
            }
            TokenType.ASSERT -> {
                idx++
                val test = parseExpr()
                val msg = if (match(TokenType.COMMA)) parseExpr() else null
                AssertStmt(test, msg, t.line, t.col)
            }
            TokenType.IMPORT -> parseImport()
            TokenType.FROM -> parseFromImport()
            else -> parseExprOrAssign()
        }
    }

    private fun isStmtEnd() =
        check(TokenType.NEWLINE) || check(TokenType.SEMI) || check(TokenType.EOF) || check(TokenType.DEDENT)

    private fun parseImport(): Stmt {
        val t = expect(TokenType.IMPORT, "expected 'import'")
        val items = mutableListOf<ImportItem>()
        do {
            val parts = mutableListOf(expect(TokenType.IDENT, "expected module name").lexeme)
            while (match(TokenType.DOT)) {
                parts.add(expect(TokenType.IDENT, "expected module submodule").lexeme)
            }
            val alias = if (match(TokenType.AS)) expect(TokenType.IDENT, "expected alias").lexeme else null
            items.add(ImportItem(parts.joinToString("."), alias))
        } while (match(TokenType.COMMA))
        return ImportStmt(items, t.line, t.col)
    }

    private fun parseFromImport(): Stmt {
        val t = expect(TokenType.FROM, "expected 'from'")
        while (match(TokenType.DOT)) { /* ignore leading relative dots gracefully */ }
        val parts = mutableListOf(expect(TokenType.IDENT, "expected module name").lexeme)
        while (match(TokenType.DOT)) {
            parts.add(expect(TokenType.IDENT, "expected module submodule").lexeme)
        }
        expect(TokenType.IMPORT, "expected 'import'")
        if (match(TokenType.STAR)) {
            return FromImportStmt(parts.joinToString("."), emptyList(), isWildcard = true, t.line, t.col)
        }
        val hasParen = match(TokenType.LPAREN)
        val names = mutableListOf<FromImportName>()
        while (true) {
            if (hasParen && check(TokenType.RPAREN)) break
            val name = expect(TokenType.IDENT, "expected imported name").lexeme
            val alias = if (match(TokenType.AS)) expect(TokenType.IDENT, "expected alias").lexeme else null
            names.add(FromImportName(name, alias))
            if (!match(TokenType.COMMA)) break
            if (hasParen && check(TokenType.RPAREN)) break
        }
        if (hasParen) expect(TokenType.RPAREN, "expected ')'")
        return FromImportStmt(parts.joinToString("."), names, isWildcard = false, t.line, t.col)
    }

    private fun parseExprOrAssign(): Stmt {
        val first = parseTupleOrExpr(allowStar = true)
        val t = peek()
        if (match(TokenType.EQ)) {
            val targets = mutableListOf(first)
            var rhs = parseTupleOrExpr(allowStar = true)
            while (match(TokenType.EQ)) {
                targets.add(rhs)
                rhs = parseTupleOrExpr(allowStar = true)
            }
            return AssignStmt(targets, rhs, t.line, t.col)
        }

        val augOps = setOf(
            TokenType.PLUS_EQ, TokenType.MINUS_EQ, TokenType.STAR_EQ, TokenType.SLASH_EQ,
            TokenType.DOUBLE_SLASH_EQ, TokenType.PERCENT_EQ, TokenType.DOUBLE_STAR_EQ,
            TokenType.AMP_EQ, TokenType.PIPE_EQ, TokenType.CARET_EQ,
            TokenType.LSHIFT_EQ, TokenType.RSHIFT_EQ
        )
        if (t.type in augOps) {
            idx++
            val rhs = parseTupleOrExpr()
            return AugAssignStmt(first, t.type, rhs, t.line, t.col)
        }

        // Type-annotated assignment: x: int = 5 or x: int
        if (match(TokenType.COLON)) {
            parseExpr() // consume annotation expression without executing as runtime type requirement
            val value = if (match(TokenType.EQ)) parseTupleOrExpr() else null
            return AnnAssignStmt(first, value, t.line, t.col)
        }

        return ExprStmt(first, first.line, first.col)
    }

    private fun parseDecorated(): Stmt {
        val decorators = mutableListOf<Expr>()
        while (match(TokenType.AT)) {
            decorators.add(parseExpr())
            expect(TokenType.NEWLINE, "expected newline after decorator")
            skipNewlines()
        }
        return when (peek().type) {
            TokenType.DEF -> parseDef(decorators)
            TokenType.CLASS -> parseClass(decorators)
            else -> throw PyRuntimeError("SyntaxError", "expected 'def' or 'class' after decorator", peek().line, peek().col)
        }
    }

    private fun parseDef(decorators: List<Expr>): DefStmt {
        val t = expect(TokenType.DEF, "expected 'def'")
        val name = expect(TokenType.IDENT, "expected function name").lexeme
        expect(TokenType.LPAREN, "expected '('")
        val params = parseParamList(TokenType.RPAREN)
        expect(TokenType.RPAREN, "expected ')'")
        if (match(TokenType.ARROW)) {
            parseExpr() // return type annotation
        }
        expect(TokenType.COLON, "expected ':'")
        val body = parseSuite()
        return DefStmt(name, params, body, decorators, t.line, t.col)
    }

    private fun parseParamList(terminator: TokenType): List<ParamAst> {
        val params = mutableListOf<ParamAst>()
        while (!check(terminator)) {
            if (match(TokenType.DOUBLE_STAR)) {
                val pName = expect(TokenType.IDENT, "expected parameter name").lexeme
                if (terminator != TokenType.COLON && match(TokenType.COLON)) parseExpr()
                params.add(ParamAst(pName, isKwArg = true))
            } else if (match(TokenType.STAR)) {
                if (!check(TokenType.COMMA) && !check(terminator)) {
                    val pName = expect(TokenType.IDENT, "expected parameter name").lexeme
                    if (terminator != TokenType.COLON && match(TokenType.COLON)) parseExpr()
                    params.add(ParamAst(pName, isVarArg = true))
                }
            } else {
                val pName = expect(TokenType.IDENT, "expected parameter name").lexeme
                if (terminator != TokenType.COLON && match(TokenType.COLON)) parseExpr()
                val defVal = if (match(TokenType.EQ)) parseExpr() else null
                params.add(ParamAst(pName, defaultExpr = defVal))
            }
            if (!match(TokenType.COMMA)) break
        }
        return params
    }

    private fun parseClass(decorators: List<Expr>): ClassStmt {
        val t = expect(TokenType.CLASS, "expected 'class'")
        val name = expect(TokenType.IDENT, "expected class name").lexeme
        val bases = mutableListOf<Expr>()
        if (match(TokenType.LPAREN)) {
            while (!check(TokenType.RPAREN)) {
                bases.add(parseExpr())
                if (!match(TokenType.COMMA)) break
            }
            expect(TokenType.RPAREN, "expected ')'")
        }
        expect(TokenType.COLON, "expected ':'")
        val body = parseSuite()
        return ClassStmt(name, bases, body, decorators, t.line, t.col)
    }

    private fun parseIf(): IfStmt {
        val t = expect(TokenType.IF, "expected 'if'")
        val branches = mutableListOf<IfBranch>()
        val cond = parseExpr()
        expect(TokenType.COLON, "expected ':'")
        branches.add(IfBranch(cond, parseSuite()))
        while (match(TokenType.ELIF)) {
            val elifCond = parseExpr()
            expect(TokenType.COLON, "expected ':'")
            branches.add(IfBranch(elifCond, parseSuite()))
        }
        val elseBody = if (match(TokenType.ELSE)) {
            expect(TokenType.COLON, "expected ':'")
            parseSuite()
        } else {
            emptyList()
        }
        return IfStmt(branches, elseBody, t.line, t.col)
    }

    private fun parseWhile(): WhileStmt {
        val t = expect(TokenType.WHILE, "expected 'while'")
        val cond = parseExpr()
        expect(TokenType.COLON, "expected ':'")
        val body = parseSuite()
        val elseBody = if (match(TokenType.ELSE)) {
            expect(TokenType.COLON, "expected ':'")
            parseSuite()
        } else emptyList()
        return WhileStmt(cond, body, elseBody, t.line, t.col)
    }

    private fun parseFor(): ForStmt {
        val t = expect(TokenType.FOR, "expected 'for'")
        val target = parseTargetList()
        expect(TokenType.IN, "expected 'in'")
        val iterable = parseTupleOrExpr()
        expect(TokenType.COLON, "expected ':'")
        val body = parseSuite()
        val elseBody = if (match(TokenType.ELSE)) {
            expect(TokenType.COLON, "expected ':'")
            parseSuite()
        } else emptyList()
        return ForStmt(target, iterable, body, elseBody, t.line, t.col)
    }

    private fun parseTargetList(): Expr {
        val first = parseBitwiseOr(allowStar = true)
        if (!match(TokenType.COMMA)) return first
        val list = mutableListOf(first)
        while (!check(TokenType.IN) && !check(TokenType.COLON) && !check(TokenType.EQ)) {
            list.add(parseBitwiseOr(allowStar = true))
            if (!match(TokenType.COMMA)) break
        }
        return TupleExpr(list, first.line, first.col)
    }

    private fun parseTry(): TryStmt {
        val t = expect(TokenType.TRY, "expected 'try'")
        expect(TokenType.COLON, "expected ':'")
        val tryBody = parseSuite()
        val handlers = mutableListOf<ExceptHandler>()
        while (match(TokenType.EXCEPT)) {
            val excType = if (!check(TokenType.COLON) && !check(TokenType.AS)) parseExpr() else null
            val varName = if (match(TokenType.AS)) expect(TokenType.IDENT, "expected variable name").lexeme else null
            expect(TokenType.COLON, "expected ':'")
            handlers.add(ExceptHandler(excType, varName, parseSuite()))
        }
        val elseBody = if (match(TokenType.ELSE)) {
            expect(TokenType.COLON, "expected ':'")
            parseSuite()
        } else emptyList()
        val finallyBody = if (match(TokenType.FINALLY)) {
            expect(TokenType.COLON, "expected ':'")
            parseSuite()
        } else emptyList()
        return TryStmt(tryBody, handlers, elseBody, finallyBody, t.line, t.col)
    }

    private fun parseWith(): WithStmt {
        val t = expect(TokenType.WITH, "expected 'with'")
        val items = mutableListOf<WithItem>()
        do {
            val ctx = parseExpr()
            val target = if (match(TokenType.AS)) parseBitwiseOr() else null
            items.add(WithItem(ctx, target))
        } while (match(TokenType.COMMA))
        expect(TokenType.COLON, "expected ':'")
        return WithStmt(items, parseSuite(), t.line, t.col)
    }

    private fun parseSuite(): List<Stmt> {
        if (!check(TokenType.NEWLINE)) {
            return parseSimpleStmts()
        }
        expect(TokenType.NEWLINE, "expected newline")
        skipNewlines()
        expect(TokenType.INDENT, "expected an indented block")
        val stmts = mutableListOf<Stmt>()
        while (!check(TokenType.DEDENT) && !check(TokenType.EOF)) {
            skipNewlines()
            if (check(TokenType.DEDENT) || check(TokenType.EOF)) break
            stmts.addAll(parseStmt())
            skipNewlines()
        }
        match(TokenType.DEDENT)
        return stmts
    }

    private fun parseTupleOrExpr(allowStar: Boolean = false): Expr {
        val first = if (allowStar) parseStarExpr() else parseExpr()
        if (!match(TokenType.COMMA)) return first
        val elements = mutableListOf(first)
        while (!isStmtEnd() && !check(TokenType.EQ) && !check(TokenType.COLON) && !check(TokenType.RPAREN)) {
            elements.add(if (allowStar) parseStarExpr() else parseExpr())
            if (!match(TokenType.COMMA)) break
        }
        return TupleExpr(elements, first.line, first.col)
    }

    private fun parseStarExpr(): Expr {
        val t = peek()
        if (match(TokenType.STAR)) {
            return StarredExpr(parseBitwiseOr(), t.line, t.col)
        }
        return parseExpr()
    }

    fun parseExpr(): Expr {
        val t = peek()
        if (match(TokenType.LAMBDA)) {
            val params = if (!check(TokenType.COLON)) parseParamList(TokenType.COLON) else emptyList()
            expect(TokenType.COLON, "expected ':' in lambda")
            val body = parseExpr()
            return LambdaExpr(params, body, t.line, t.col)
        }
        val condOrBody = parseBoolOr()
        if (match(TokenType.IF)) {
            val test = parseBoolOr()
            expect(TokenType.ELSE, "expected 'else' in conditional expression")
            val orElse = parseExpr()
            return IfExpr(test, condOrBody, orElse, t.line, t.col)
        }
        if (condOrBody is NameExpr && match(TokenType.WALRUS)) {
            val rhs = parseExpr()
            return WalrusExpr(condOrBody.name, rhs, t.line, t.col)
        }
        return condOrBody
    }

    private fun parseBoolOr(): Expr {
        var left = parseBoolAnd()
        if (check(TokenType.OR)) {
            val values = mutableListOf(left)
            while (match(TokenType.OR)) {
                values.add(parseBoolAnd())
            }
            left = BoolOpExpr(isAnd = false, values, left.line, left.col)
        }
        return left
    }

    private fun parseBoolAnd(): Expr {
        var left = parseBoolNot()
        if (check(TokenType.AND)) {
            val values = mutableListOf(left)
            while (match(TokenType.AND)) {
                values.add(parseBoolNot())
            }
            left = BoolOpExpr(isAnd = true, values, left.line, left.col)
        }
        return left
    }

    private fun parseBoolNot(): Expr {
        val t = peek()
        if (match(TokenType.NOT)) {
            return UnaryExpr(TokenType.NOT, parseBoolNot(), t.line, t.col)
        }
        return parseComparison()
    }

    private fun parseComparison(): Expr {
        val first = parseBitwiseOr()
        val ops = mutableListOf<CompareOp>()
        val comps = mutableListOf<Expr>()
        while (true) {
            val op = when (peek().type) {
                TokenType.EQ_EQ -> { idx++; CompareOp.EQ }
                TokenType.NOT_EQ -> { idx++; CompareOp.NE }
                TokenType.LT -> { idx++; CompareOp.LT }
                TokenType.LT_EQ -> { idx++; CompareOp.LE }
                TokenType.GT -> { idx++; CompareOp.GT }
                TokenType.GT_EQ -> { idx++; CompareOp.GE }
                TokenType.IN -> { idx++; CompareOp.IN }
                TokenType.IS -> {
                    idx++
                    if (match(TokenType.NOT)) CompareOp.IS_NOT else CompareOp.IS
                }
                TokenType.NOT -> {
                    if (peek(1).type == TokenType.IN) {
                        idx += 2
                        CompareOp.NOT_IN
                    } else null
                }
                else -> null
            } ?: break
            ops.add(op)
            comps.add(parseBitwiseOr())
        }
        return if (ops.isEmpty()) first else CompareExpr(first, ops, comps, first.line, first.col)
    }

    private fun parseBitwiseOr(allowStar: Boolean = false): Expr {
        if (allowStar && check(TokenType.STAR)) {
            val t = peek()
            idx++
            return StarredExpr(parseBitwiseOr(false), t.line, t.col)
        }
        var expr = parseBitwiseXor()
        while (match(TokenType.PIPE)) {
            val rhs = parseBitwiseXor()
            expr = BinaryExpr(expr, TokenType.PIPE, rhs, expr.line, expr.col)
        }
        return expr
    }

    private fun parseBitwiseXor(): Expr {
        var expr = parseBitwiseAnd()
        while (match(TokenType.CARET)) {
            val rhs = parseBitwiseAnd()
            expr = BinaryExpr(expr, TokenType.CARET, rhs, expr.line, expr.col)
        }
        return expr
    }

    private fun parseBitwiseAnd(): Expr {
        var expr = parseShift()
        while (match(TokenType.AMP)) {
            val rhs = parseShift()
            expr = BinaryExpr(expr, TokenType.AMP, rhs, expr.line, expr.col)
        }
        return expr
    }

    private fun parseShift(): Expr {
        var expr = parseAddSub()
        while (check(TokenType.LSHIFT) || check(TokenType.RSHIFT)) {
            val op = tokens[idx++].type
            val rhs = parseAddSub()
            expr = BinaryExpr(expr, op, rhs, expr.line, expr.col)
        }
        return expr
    }

    private fun parseAddSub(): Expr {
        var expr = parseMulDiv()
        while (check(TokenType.PLUS) || check(TokenType.MINUS)) {
            val op = tokens[idx++].type
            val rhs = parseMulDiv()
            expr = BinaryExpr(expr, op, rhs, expr.line, expr.col)
        }
        return expr
    }

    private fun parseMulDiv(): Expr {
        var expr = parseUnary()
        while (check(TokenType.STAR) || check(TokenType.SLASH) || check(TokenType.DOUBLE_SLASH) || check(TokenType.PERCENT)) {
            val op = tokens[idx++].type
            val rhs = parseUnary()
            expr = BinaryExpr(expr, op, rhs, expr.line, expr.col)
        }
        return expr
    }

    private fun parseUnary(): Expr {
        val t = peek()
        if (match(TokenType.PLUS, TokenType.MINUS, TokenType.TILDE)) {
            return UnaryExpr(t.type, parseUnary(), t.line, t.col)
        }
        return parsePower()
    }

    private fun parsePower(): Expr {
        val base = parsePostfix()
        if (match(TokenType.DOUBLE_STAR)) {
            val exp = parseUnary()
            return BinaryExpr(base, TokenType.DOUBLE_STAR, exp, base.line, base.col)
        }
        return base
    }

    private fun parsePostfix(): Expr {
        var expr = parsePrimary()
        while (true) {
            val t = peek()
            when {
                match(TokenType.LPAREN) -> {
                    val args = mutableListOf<CallArg>()
                    val keywords = hashSetOf<String>()
                    while (!check(TokenType.RPAREN)) {
                        when {
                            match(TokenType.DOUBLE_STAR) -> args.add(DoubleStarArg(parseExpr()))
                            match(TokenType.STAR) -> args.add(StarArg(parseExpr()))
                            peek().type == TokenType.IDENT && peek(1).type == TokenType.EQ -> {
                                val keyword = tokens[idx++]
                                val kwName = keyword.lexeme
                                if (!keywords.add(kwName)) throw PyRuntimeError("SyntaxError",
                                    "keyword argument repeated: $kwName", keyword.line, keyword.col)
                                idx++ // '='
                                args.add(KwArg(kwName, parseExpr()))
                            }
                            else -> {
                                val item = parseExpr()
                                if (check(TokenType.FOR) && args.isEmpty()) {
                                    val clauses = parseCompClauses()
                                    args.add(PosArg(ListCompExpr(item, clauses, isGenerator = true, item.line, item.col)))
                                } else {
                                    args.add(PosArg(item))
                                }
                            }
                        }
                        if (!match(TokenType.COMMA)) break
                    }
                    expect(TokenType.RPAREN, "expected ')'")
                    expr = CallExpr(expr, args, t.line, t.col)
                }
                match(TokenType.LBRACKET) -> {
                    val indexExpr = parseSubscriptArg()
                    expect(TokenType.RBRACKET, "expected ']'")
                    expr = SubscriptExpr(expr, indexExpr, t.line, t.col)
                }
                match(TokenType.DOT) -> {
                    val attr = expect(TokenType.IDENT, "expected attribute name").lexeme
                    expr = AttrExpr(expr, attr, t.line, t.col)
                }
                else -> break
            }
        }
        return expr
    }

    private fun parseSubscriptArg(): Expr {
        val t = peek()
        val items = mutableListOf<Expr>()
        items.add(parseSingleSubscriptItem())
        while (match(TokenType.COMMA)) {
            if (check(TokenType.RBRACKET)) break
            items.add(parseSingleSubscriptItem())
        }
        return if (items.size == 1) items[0] else TupleExpr(items, t.line, t.col)
    }

    private fun parseSingleSubscriptItem(): Expr {
        val t = peek()
        val first = if (!check(TokenType.COLON)) parseExpr() else null
        if (!match(TokenType.COLON)) {
            return first ?: throw PyRuntimeError("SyntaxError", "invalid subscript syntax", t.line, t.col)
        }
        val second = if (!check(TokenType.COLON) && !check(TokenType.RBRACKET) && !check(TokenType.COMMA)) parseExpr() else null
        val third = if (match(TokenType.COLON)) {
            if (!check(TokenType.RBRACKET) && !check(TokenType.COMMA)) parseExpr() else null
        } else null
        return SliceExpr(first, second, third, t.line, t.col)
    }

    private fun parsePrimary(): Expr {
        val t = peek()
        return when (t.type) {
            TokenType.INT -> {
                idx++
                val clean = t.lexeme.replace("_", "")
                val big = when {
                    clean.startsWith("0x", ignoreCase = true) -> BigInteger(clean.substring(2), 16)
                    clean.startsWith("0b", ignoreCase = true) -> BigInteger(clean.substring(2), 2)
                    clean.startsWith("0o", ignoreCase = true) -> BigInteger(clean.substring(2), 8)
                    else -> BigInteger(clean)
                }
                LiteralExpr(PyInt(big), t.line, t.col)
            }
            TokenType.IMAGINARY -> {
                idx++
                LiteralExpr(ComplexElement(0.0, t.lexeme.replace("_", "").toDouble()), t.line, t.col)
            }
            TokenType.FLOAT -> {
                idx++
                LiteralExpr(PyFloat(t.lexeme.replace("_", "").toDouble()), t.line, t.col)
            }
            TokenType.TRUE -> { idx++; LiteralExpr(PyBool.TRUE, t.line, t.col) }
            TokenType.FALSE -> { idx++; LiteralExpr(PyBool.FALSE, t.line, t.col) }
            TokenType.NONE -> { idx++; LiteralExpr(PyNone, t.line, t.col) }
            TokenType.STRING -> {
                val sb = StringBuilder(t.lexeme)
                idx++
                while (check(TokenType.STRING)) {
                    sb.append(tokens[idx++].lexeme)
                }
                LiteralExpr(PyStr(sb.toString()), t.line, t.col)
            }
            TokenType.FSTRING -> {
                idx++
                parseFString(t.lexeme, t.line, t.col)
            }
            TokenType.IDENT -> {
                idx++
                NameExpr(t.lexeme, t.line, t.col)
            }
            TokenType.LPAREN -> parseParenExpr(t.line, t.col)
            TokenType.LBRACKET -> parseListOrComp(t.line, t.col)
            TokenType.LBRACE -> parseDictOrSet(t.line, t.col)
            TokenType.ELLIPSIS -> { idx++; LiteralExpr(PyNone, t.line, t.col) }
            else -> throw PyRuntimeError("SyntaxError", "invalid syntax near '${t.lexeme.ifEmpty { t.type.name }}'", t.line, t.col)
        }
    }

    private fun parseParenExpr(line: Int, col: Int): Expr {
        expect(TokenType.LPAREN, "expected '('")
        if (match(TokenType.RPAREN)) return TupleExpr(emptyList(), line, col)
        val first = parseStarExpr()
        if (check(TokenType.FOR)) {
            val clauses = parseCompClauses()
            expect(TokenType.RPAREN, "expected ')'")
            return ListCompExpr(first, clauses, isGenerator = true, line, col)
        }
        if (match(TokenType.COMMA)) {
            val items = mutableListOf(first)
            while (!check(TokenType.RPAREN)) {
                items.add(parseStarExpr())
                if (!match(TokenType.COMMA)) break
            }
            expect(TokenType.RPAREN, "expected ')'")
            return TupleExpr(items, line, col)
        }
        expect(TokenType.RPAREN, "expected ')'")
        return first
    }

    private fun parseListOrComp(line: Int, col: Int): Expr {
        expect(TokenType.LBRACKET, "expected '['")
        if (match(TokenType.RBRACKET)) return ListExpr(emptyList(), line, col)
        val first = parseStarExpr()
        if (check(TokenType.FOR)) {
            val clauses = parseCompClauses()
            expect(TokenType.RBRACKET, "expected ']'")
            return ListCompExpr(first, clauses, isGenerator = false, line, col)
        }
        val items = mutableListOf(first)
        while (match(TokenType.COMMA)) {
            if (check(TokenType.RBRACKET)) break
            items.add(parseStarExpr())
        }
        expect(TokenType.RBRACKET, "expected ']'")
        return ListExpr(items, line, col)
    }

    private fun parseDictOrSet(line: Int, col: Int): Expr {
        expect(TokenType.LBRACE, "expected '{'")
        if (match(TokenType.RBRACE)) return DictExpr(emptyList(), line, col)

        if (match(TokenType.DOUBLE_STAR)) {
            val entries = mutableListOf(DictEntryAst(null, parseExpr()))
            while (match(TokenType.COMMA)) {
                if (check(TokenType.RBRACE)) break
                if (match(TokenType.DOUBLE_STAR)) {
                    entries.add(DictEntryAst(null, parseExpr()))
                } else {
                    val k = parseExpr()
                    expect(TokenType.COLON, "expected ':'")
                    val v = parseExpr()
                    entries.add(DictEntryAst(k, v))
                }
            }
            expect(TokenType.RBRACE, "expected '}'")
            return DictExpr(entries, line, col)
        }

        val first = parseExpr()
        if (match(TokenType.COLON)) {
            val firstVal = parseExpr()
            if (check(TokenType.FOR)) {
                val clauses = parseCompClauses()
                expect(TokenType.RBRACE, "expected '}'")
                return DictCompExpr(first, firstVal, clauses, line, col)
            }
            val entries = mutableListOf(DictEntryAst(first, firstVal))
            while (match(TokenType.COMMA)) {
                if (check(TokenType.RBRACE)) break
                if (match(TokenType.DOUBLE_STAR)) {
                    entries.add(DictEntryAst(null, parseExpr()))
                } else {
                    val k = parseExpr()
                    expect(TokenType.COLON, "expected ':'")
                    val v = parseExpr()
                    entries.add(DictEntryAst(k, v))
                }
            }
            expect(TokenType.RBRACE, "expected '}'")
            return DictExpr(entries, line, col)
        }

        if (check(TokenType.FOR)) {
            val clauses = parseCompClauses()
            expect(TokenType.RBRACE, "expected '}'")
            return SetCompExpr(first, clauses, line, col)
        }

        val elements = mutableListOf(first)
        while (match(TokenType.COMMA)) {
            if (check(TokenType.RBRACE)) break
            elements.add(parseExpr())
        }
        expect(TokenType.RBRACE, "expected '}'")
        return SetExpr(elements, line, col)
    }

    private fun parseCompClauses(): List<CompClause> {
        val clauses = mutableListOf<CompClause>()
        while (match(TokenType.FOR)) {
            val target = parseTargetList()
            expect(TokenType.IN, "expected 'in' in comprehension")
            val iter = parseBoolOr()
            val ifs = mutableListOf<Expr>()
            while (match(TokenType.IF)) {
                ifs.add(parseBoolOr())
            }
            clauses.add(CompClause(target, iter, ifs))
        }
        return clauses
    }

    private fun parseFString(raw: String, line: Int, col: Int): FStringExpr {
        val parts = mutableListOf<FStringPart>()
        val textBuf = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '{') {
                if (i + 1 < raw.length && raw[i + 1] == '{') {
                    textBuf.append('{')
                    i += 2
                    continue
                }
                if (textBuf.isNotEmpty()) {
                    parts.add(FStringText(textBuf.toString()))
                    textBuf.clear()
                }
                i++ // skip '{'
                var depth = 1
                var inStr: Char? = null
                val exprStart = i
                while (i < raw.length && depth > 0) {
                    val c = raw[i]
                    if (inStr != null) {
                        if (c == '\\') i++
                        else if (c == inStr) inStr = null
                    } else {
                        when (c) {
                            '\'', '"' -> inStr = c
                            '{' -> depth++
                            '}' -> depth--
                        }
                    }
                    if (depth > 0) i++
                }
                if (depth != 0) {
                    throw PyRuntimeError("SyntaxError", "f-string: expecting '}'", line, col)
                }
                val inside = raw.substring(exprStart, i)
                i++ // skip '}'

                // Split expression vs !conv vs :format_spec at top level
                val (exprPart, conv, spec, hasDebugEq) = splitFStringField(inside)
                val subTokens = PyLexer(exprPart).tokenize()
                val parsedExpr = PyParser(subTokens).parseExpr()
                parts.add(FStringInterp(exprPart, parsedExpr, conv, spec, hasDebugEq))
            } else if (ch == '}' && i + 1 < raw.length && raw[i + 1] == '}') {
                textBuf.append('}')
                i += 2
            } else {
                textBuf.append(ch)
                i++
            }
        }
        if (textBuf.isNotEmpty()) {
            parts.add(FStringText(textBuf.toString()))
        }
        return FStringExpr(parts, line, col)
    }

    private data class FField(val expr: String, val conv: Char?, val spec: String, val debugEq: Boolean)

    private fun splitFStringField(inside: String): FField {
        var depth = 0
        var inStr: Char? = null
        var colonIdx = -1
        var bangIdx = -1
        var eqIdx = -1
        var k = 0
        while (k < inside.length) {
            val c = inside[k]
            if (inStr != null) {
                if (c == '\\') k++
                else if (c == inStr) inStr = null
            } else {
                when (c) {
                    '\'', '"' -> inStr = c
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> depth--
                    '=' -> if (depth == 0 && k + 1 < inside.length && inside[k + 1] != '=' &&
                        (k == 0 || inside[k - 1] !in charArrayOf('!', '<', '>', '=', ':'))
                    ) {
                        val after = inside.substring(k + 1).trimStart()
                        if (after.isEmpty() || after.startsWith(":") || after.startsWith("!")) {
                            eqIdx = k
                        }
                    } else if (depth == 0 && k == inside.length - 1 && (k == 0 || inside[k - 1] !in charArrayOf('!', '<', '>', '='))) {
                        eqIdx = k
                    }
                    '!' -> if (depth == 0 && k + 1 < inside.length && inside[k + 1] != '=' && bangIdx == -1 && colonIdx == -1) {
                        bangIdx = k
                    }
                    ':' -> if (depth == 0 && colonIdx == -1) {
                        colonIdx = k
                    }
                }
            }
            k++
        }
        val spec = if (colonIdx != -1) inside.substring(colonIdx + 1) else ""
        val endBeforeSpec = if (colonIdx != -1) colonIdx else inside.length
        val conv = if (bangIdx != -1 && bangIdx < endBeforeSpec) inside[bangIdx + 1] else null
        val endBeforeBang = if (bangIdx != -1 && bangIdx < endBeforeSpec) bangIdx else endBeforeSpec
        val debugEq = eqIdx != -1 && eqIdx < endBeforeBang
        val exprEnd = if (debugEq) eqIdx else endBeforeBang
        return FField(inside.substring(0, exprEnd).trim(), conv, spec, debugEq)
    }
}
