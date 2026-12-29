package com.example.python

/** Scan one lexical scope once, before any branch of a function is executed. */
internal class FunctionBindings(params: List<PyParam>, body: List<Stmt>) {
    val locals = params.mapTo(hashSetOf()) { it.name }
    val globals = hashSetOf<String>()
    val nonlocals = hashSetOf<String>()

    init {
        scan(body)
        locals.removeAll(globals)
        locals.removeAll(nonlocals)
    }

    private fun bind(target: Expr) {
        when (target) {
            is NameExpr -> locals.add(target.name)
            is TupleExpr -> target.elements.forEach(::bind)
            is ListExpr -> target.elements.forEach(::bind)
            is StarredExpr -> bind(target.expr)
            else -> expression(target)
        }
    }

    private fun scan(statements: List<Stmt>) {
        for (s in statements) when (s) {
            is AssignStmt -> { s.targets.forEach(::bind); expression(s.value) }
            is AnnAssignStmt -> { bind(s.target); expression(s.value) }
            is AugAssignStmt -> { bind(s.target); expression(s.value) }
            is DelStmt -> s.targets.forEach(::bind)
            is DefStmt -> {
                locals.add(s.name)
                s.decorators.forEach(::expression)
                s.params.forEach { expression(it.defaultExpr) }
            }
            is ClassStmt -> {
                locals.add(s.name)
                s.decorators.forEach(::expression)
                s.bases.forEach(::expression)
            }
            is ImportStmt -> s.items.forEach { locals.add(it.alias ?: it.modulePath.substringBefore('.')) }
            is FromImportStmt -> s.names.forEach { locals.add(it.alias ?: it.name) }
            is GlobalStmt -> globals.addAll(s.names)
            is NonlocalStmt -> nonlocals.addAll(s.names)
            is ForStmt -> { bind(s.target); expression(s.iterable); scan(s.body); scan(s.elseBody) }
            is WhileStmt -> { expression(s.condition); scan(s.body); scan(s.elseBody) }
            is IfStmt -> {
                s.branches.forEach { expression(it.condition); scan(it.body) }
                scan(s.elseBody)
            }
            is WithStmt -> {
                s.items.forEach { expression(it.contextExpr); it.varTarget?.let(::bind) }
                scan(s.body)
            }
            is TryStmt -> {
                scan(s.tryBody)
                for (handler in s.handlers) {
                    handler.varName?.let(locals::add)
                    expression(handler.excType)
                    scan(handler.body)
                }
                scan(s.elseBody)
                scan(s.finallyBody)
            }
            is ExprStmt -> expression(s.expr)
            is ReturnStmt -> expression(s.value)
            is YieldStmt -> expression(s.value)
            is AssertStmt -> { expression(s.test); expression(s.msg) }
            is RaiseStmt -> expression(s.excExpr)
            is BreakStmt, is ContinueStmt, is PassStmt -> Unit
        }
    }

    // Assignment expressions bind in the containing function, unlike loop targets in comprehensions.
    private fun clauses(items: List<CompClause>) {
        items.forEach { expression(it.iter); it.ifs.forEach(::expression) }
    }

    private fun expression(e: Expr?) {
        when (e) {
            is WalrusExpr -> { locals.add(e.name); expression(e.value) }
            is LambdaExpr -> e.params.forEach { expression(it.defaultExpr) }
            is ListExpr -> e.elements.forEach(::expression)
            is TupleExpr -> e.elements.forEach(::expression)
            is SetExpr -> e.elements.forEach(::expression)
            is DictExpr -> e.entries.forEach { expression(it.key); expression(it.value) }
            is ListCompExpr -> { expression(e.elt); clauses(e.clauses) }
            is SetCompExpr -> { expression(e.elt); clauses(e.clauses) }
            is DictCompExpr -> { expression(e.key); expression(e.value); clauses(e.clauses) }
            is UnaryExpr -> expression(e.operand)
            is BinaryExpr -> { expression(e.left); expression(e.right) }
            is CompareExpr -> { expression(e.first); e.comparators.forEach(::expression) }
            is BoolOpExpr -> e.values.forEach(::expression)
            is IfExpr -> { expression(e.test); expression(e.body); expression(e.orElse) }
            is CallExpr -> {
                expression(e.callee)
                for (arg in e.args) expression(when (arg) {
                    is PosArg -> arg.expr
                    is KwArg -> arg.expr
                    is StarArg -> arg.expr
                    is DoubleStarArg -> arg.expr
                })
            }
            is AttrExpr -> expression(e.obj)
            is SubscriptExpr -> { expression(e.obj); expression(e.index) }
            is SliceExpr -> { expression(e.start); expression(e.stop); expression(e.step) }
            is StarredExpr -> expression(e.expr)
            is FStringExpr -> e.parts.filterIsInstance<FStringInterp>().forEach { expression(it.expr) }
            is LiteralExpr, is NameExpr, null -> Unit
        }
    }
}
