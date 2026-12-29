package com.example.python

sealed class Stmt(open val line: Int, open val col: Int)

data class ExprStmt(val expr: Expr, override val line: Int, override val col: Int) : Stmt(line, col)

data class AssignStmt(
    val targets: List<Expr>,
    val value: Expr,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class AugAssignStmt(
    val target: Expr,
    val op: TokenType,
    val value: Expr,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class AnnAssignStmt(
    val target: Expr,
    val value: Expr?,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class IfBranch(val condition: Expr, val body: List<Stmt>)

data class IfStmt(
    val branches: List<IfBranch>,
    val elseBody: List<Stmt>,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class WhileStmt(
    val condition: Expr,
    val body: List<Stmt>,
    val elseBody: List<Stmt>,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class ForStmt(
    val target: Expr,
    val iterable: Expr,
    val body: List<Stmt>,
    val elseBody: List<Stmt>,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class ParamAst(
    val name: String,
    val defaultExpr: Expr? = null,
    val isVarArg: Boolean = false,
    val isKwArg: Boolean = false
)

data class DefStmt(
    val name: String,
    val params: List<ParamAst>,
    val body: List<Stmt>,
    val decorators: List<Expr>,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class ClassStmt(
    val name: String,
    val bases: List<Expr>,
    val body: List<Stmt>,
    val decorators: List<Expr>,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class ReturnStmt(val value: Expr?, override val line: Int, override val col: Int) : Stmt(line, col)
data class YieldStmt(val value: Expr?, override val line: Int, override val col: Int) : Stmt(line, col)
data class BreakStmt(override val line: Int, override val col: Int) : Stmt(line, col)
data class ContinueStmt(override val line: Int, override val col: Int) : Stmt(line, col)
data class PassStmt(override val line: Int, override val col: Int) : Stmt(line, col)
data class DelStmt(val targets: List<Expr>, override val line: Int, override val col: Int) : Stmt(line, col)
data class GlobalStmt(val names: List<String>, override val line: Int, override val col: Int) : Stmt(line, col)
data class NonlocalStmt(val names: List<String>, override val line: Int, override val col: Int) : Stmt(line, col)

data class ImportItem(val modulePath: String, val alias: String?)
data class ImportStmt(val items: List<ImportItem>, override val line: Int, override val col: Int) : Stmt(line, col)

data class FromImportName(val name: String, val alias: String?)
data class FromImportStmt(
    val modulePath: String,
    val names: List<FromImportName>,
    val isWildcard: Boolean,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class ExceptHandler(
    val excType: Expr?,
    val varName: String?,
    val body: List<Stmt>
)

data class TryStmt(
    val tryBody: List<Stmt>,
    val handlers: List<ExceptHandler>,
    val elseBody: List<Stmt>,
    val finallyBody: List<Stmt>,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

data class RaiseStmt(val excExpr: Expr?, override val line: Int, override val col: Int) : Stmt(line, col)
data class AssertStmt(val test: Expr, val msg: Expr?, override val line: Int, override val col: Int) : Stmt(line, col)

data class WithItem(val contextExpr: Expr, val varTarget: Expr?)
data class WithStmt(
    val items: List<WithItem>,
    val body: List<Stmt>,
    override val line: Int,
    override val col: Int
) : Stmt(line, col)

// Expressions
sealed class Expr(open val line: Int, open val col: Int)

data class LiteralExpr(val value: PyValue, override val line: Int, override val col: Int) : Expr(line, col)

sealed class FStringPart
data class FStringText(val text: String) : FStringPart()
data class FStringInterp(
    val rawExprText: String,
    val expr: Expr,
    val conversion: Char?,
    val formatSpec: String,
    val includeExprPrefix: Boolean
) : FStringPart()

data class FStringExpr(
    val parts: List<FStringPart>,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class NameExpr(val name: String, override val line: Int, override val col: Int) : Expr(line, col)
data class ListExpr(val elements: List<Expr>, override val line: Int, override val col: Int) : Expr(line, col)
data class TupleExpr(val elements: List<Expr>, override val line: Int, override val col: Int) : Expr(line, col)
data class SetExpr(val elements: List<Expr>, override val line: Int, override val col: Int) : Expr(line, col)
data class DictEntryAst(val key: Expr?, val value: Expr) // key == null means **unpacking
data class DictExpr(val entries: List<DictEntryAst>, override val line: Int, override val col: Int) : Expr(line, col)

data class CompClause(val target: Expr, val iter: Expr, val ifs: List<Expr>)
data class ListCompExpr(
    val elt: Expr,
    val clauses: List<CompClause>,
    val isGenerator: Boolean = false,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class SetCompExpr(
    val elt: Expr,
    val clauses: List<CompClause>,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class DictCompExpr(
    val key: Expr,
    val value: Expr,
    val clauses: List<CompClause>,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class UnaryExpr(val op: TokenType, val operand: Expr, override val line: Int, override val col: Int) : Expr(line, col)
data class BinaryExpr(val left: Expr, val op: TokenType, val right: Expr, override val line: Int, override val col: Int) : Expr(line, col)

enum class CompareOp { EQ, NE, LT, LE, GT, GE, IN, NOT_IN, IS, IS_NOT }
data class CompareExpr(
    val first: Expr,
    val ops: List<CompareOp>,
    val comparators: List<Expr>,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class BoolOpExpr(
    val isAnd: Boolean,
    val values: List<Expr>,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class IfExpr(
    val test: Expr,
    val body: Expr,
    val orElse: Expr,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class WalrusExpr(val name: String, val value: Expr, override val line: Int, override val col: Int) : Expr(line, col)

data class LambdaExpr(
    val params: List<ParamAst>,
    val body: Expr,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

sealed class CallArg
data class PosArg(val expr: Expr) : CallArg()
data class StarArg(val expr: Expr) : CallArg()
data class KwArg(val name: String, val expr: Expr) : CallArg()
data class DoubleStarArg(val expr: Expr) : CallArg()

data class CallExpr(
    val callee: Expr,
    val args: List<CallArg>,
    override val line: Int,
    override val col: Int
) : Expr(line, col)

data class AttrExpr(val obj: Expr, val attr: String, override val line: Int, override val col: Int) : Expr(line, col)
data class SubscriptExpr(val obj: Expr, val index: Expr, override val line: Int, override val col: Int) : Expr(line, col)
data class SliceExpr(val start: Expr?, val stop: Expr?, val step: Expr?, override val line: Int, override val col: Int) : Expr(line, col)
data class StarredExpr(val expr: Expr, override val line: Int, override val col: Int) : Expr(line, col)
