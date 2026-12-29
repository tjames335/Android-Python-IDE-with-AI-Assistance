package com.example.python

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.math.BigInteger
import kotlin.math.floor
import kotlin.math.pow

class PyInterpreter(
    val workspaceDir: File,
    val scriptName: String = "main.py",
    private val onStdout: (String) -> Unit,
    private val onInput: suspend (String) -> String,
    private val onPlot: ((PyPlotFigure) -> Unit)? = null,
    private val onSavePlotPng: (PyPlotFigure, File) -> Unit = { fig, file -> PlotBitmapExporter.saveFigurePng(fig, file) }
) {
    val builtins: MutableMap<String, PyValue> = PyStdLib.createBuiltins(this)
    val globalEnv: PyEnv = PyEnv()
    val plotContext: PyPlotContext = PyPlotContext(
        workspaceDir = workspaceDir,
        onEmitFigure = { fig -> onPlot?.invoke(fig) },
        onSavePng = onSavePlotPng
    )
    private val moduleCache = HashMap<String, PyModule>()
    private var recursionDepth = 0
    private val maxRecursionDepth = 200
    var currentMethodClass: PyClass? = null
    var currentMethodSelf: PyInstance? = null

    init {
        globalEnv.vars["__name__"] = PyStr("__main__")
        globalEnv.vars["__file__"] = PyStr(scriptName)
    }

    fun emitStdout(text: String) = onStdout(text)

    suspend fun requestInput(prompt: String): String = onInput(prompt)

    suspend fun executeScript(source: String) {
        val tokens = PyLexer(source).tokenize()
        val stmts = PyParser(tokens).parseModule()
        execBlock(stmts, globalEnv)
    }

    suspend fun evalRepl(lineSource: String): PyValue? {
        val tokens = PyLexer(lineSource).tokenize()
        val stmts = PyParser(tokens).parseModule()
        var lastExprVal: PyValue? = null
        for (i in stmts.indices) {
            val s = stmts[i]
            if (i == stmts.lastIndex && s is ExprStmt) {
                val res = evalExpr(s.expr, globalEnv)
                if (res !is PyNone) {
                    lastExprVal = res
                    globalEnv.vars["_"] = res
                }
            } else {
                execStmt(s, globalEnv)
            }
        }
        return lastExprVal
    }

    private suspend fun execBlock(stmts: List<Stmt>, env: PyEnv) {
        for (stmt in stmts) {
            currentCoroutineContext().ensureActive()
            execStmt(stmt, env)
        }
    }

    private suspend fun execStmt(stmt: Stmt, env: PyEnv) {
        currentCoroutineContext().ensureActive()
        when (stmt) {
            is ExprStmt -> evalExpr(stmt.expr, env)
            is PassStmt -> {}
            is BreakStmt -> throw PyBreakSignal
            is ContinueStmt -> throw PyContinueSignal
            is ReturnStmt -> throw PyReturnSignal(stmt.value?.let { evalExpr(it, env) } ?: PyNone)
            is YieldStmt -> {
                val generator = env.generator ?: throw PyRuntimeError("SyntaxError", "yield outside function", stmt.line)
                generator.emit(stmt.value?.let { evalExpr(it, env) } ?: PyNone)
            }
            is GlobalStmt -> env.globalNames.addAll(stmt.names)
            is NonlocalStmt -> env.nonlocalNames.addAll(stmt.names)
            is AssignStmt -> {
                val rhs = evalExpr(stmt.value, env)
                for (target in stmt.targets) {
                    assignTarget(target, rhs, env, stmt.line)
                }
            }
            is AnnAssignStmt -> {
                if (stmt.value != null) {
                    val rhs = evalExpr(stmt.value, env)
                    assignTarget(stmt.target, rhs, env, stmt.line)
                }
            }
            is AugAssignStmt -> {
                suspend fun update(old: PyValue) = applyAugOp(stmt.op, old, evalExpr(stmt.value, env), stmt.line)
                when (val target = stmt.target) {
                    is NameExpr -> env.set(target.name, update(evalExpr(target, env)))
                    is AttrExpr -> {
                        val receiver = evalExpr(target.obj, env)
                        setAttr(receiver, target.attr, update(getAttr(receiver, target.attr, stmt.line)), stmt.line)
                    }
                    is SubscriptExpr -> {
                        val receiver = evalExpr(target.obj, env)
                        val index = evalKey(receiver, target.index, env)
                        setItem(receiver, index, update(getItem(receiver, index, stmt.line)), stmt.line)
                    }
                    else -> throw PyRuntimeError("SyntaxError", "invalid augmented assignment", stmt.line)
                }
            }
            is DelStmt -> {
                for (target in stmt.targets) {
                    deleteTarget(target, env, stmt.line)
                }
            }
            is IfStmt -> {
                var executed = false
                for (branch in stmt.branches) {
                    if (evalExpr(branch.condition, env).isTruthy()) {
                        execBlock(branch.body, env)
                        executed = true
                        break
                    }
                }
                if (!executed && stmt.elseBody.isNotEmpty()) {
                    execBlock(stmt.elseBody, env)
                }
            }
            is WhileStmt -> {
                var broke = false
                while (evalExpr(stmt.condition, env).isTruthy()) {
                    currentCoroutineContext().ensureActive()
                    try {
                        execBlock(stmt.body, env)
                    } catch (_: PyContinueSignal) {
                        continue
                    } catch (_: PyBreakSignal) {
                        broke = true
                        break
                    }
                }
                if (!broke && stmt.elseBody.isNotEmpty()) {
                    execBlock(stmt.elseBody, env)
                }
            }
            is ForStmt -> {
                val next = iteratorFor(evalExpr(stmt.iterable, env))
                var broke = false
                while (true) {
                    val item = next() ?: break
                    currentCoroutineContext().ensureActive()
                    assignTarget(stmt.target, item, env, stmt.line)
                    try {
                        execBlock(stmt.body, env)
                    } catch (_: PyContinueSignal) {
                        continue
                    } catch (_: PyBreakSignal) {
                        broke = true
                        break
                    }
                }
                if (!broke && stmt.elseBody.isNotEmpty()) {
                    execBlock(stmt.elseBody, env)
                }
            }
            is DefStmt -> {
                val params = stmt.params.map {
                    PyParam(
                        name = it.name,
                        defaultValue = it.defaultExpr?.let { d -> evalExpr(d, env) },
                        isVarArg = it.isVarArg,
                        isKwArg = it.isKwArg
                    )
                }
                var fn: PyValue = PyFunction(stmt.name, params, stmt.body, env)
                for (dec in stmt.decorators.asReversed()) {
                    val decFn = evalExpr(dec, env)
                    fn = callValue(decFn, listOf(fn), emptyMap(), stmt.line)
                }
                env.set(stmt.name, fn)
            }
            is ClassStmt -> {
                val bases = stmt.bases.map { baseExpr ->
                    val v = evalExpr(baseExpr, env)
                    v as? PyClass ?: throw PyRuntimeError("TypeError", "bases must be classes", stmt.line)
                }
                val classEnv = PyEnv(env)
                execBlock(stmt.body, classEnv)
                var cls: PyValue = PyClass(stmt.name, bases, classEnv.vars).also { classEnv.definingClass = it }
                for (dec in stmt.decorators.asReversed()) {
                    val decFn = evalExpr(dec, env)
                    cls = callValue(decFn, listOf(cls), emptyMap(), stmt.line)
                }
                env.set(stmt.name, cls)
            }
            is ImportStmt -> {
                for (item in stmt.items) {
                    val mod = loadModule(item.modulePath, stmt.line)
                    val bindName = item.alias ?: item.modulePath.substringBefore('.')
                    if (item.alias == null && item.modulePath.contains('.')) {
                        val rootMod = loadModule(item.modulePath.substringBefore('.'), stmt.line)
                        env.set(bindName, rootMod)
                    } else {
                        env.set(bindName, mod)
                    }
                }
            }
            is FromImportStmt -> {
                val mod = loadModule(stmt.modulePath, stmt.line)
                if (stmt.isWildcard) {
                    for ((k, v) in mod.attrs) {
                        if (!k.startsWith("_")) env.set(k, v)
                    }
                } else {
                    for (item in stmt.names) {
                        val v = mod.attrs[item.name] ?: throw PyRuntimeError(
                            "ImportError",
                            "cannot import name '${item.name}' from '${stmt.modulePath}'",
                            stmt.line
                        )
                        env.set(item.alias ?: item.name, v)
                    }
                }
            }
            is TryStmt -> execTry(stmt, env)
            is RaiseStmt -> {
                if (stmt.excExpr == null) throw PyRuntimeError("RuntimeError", "No active exception to reraise", stmt.line)
                val v = evalExpr(stmt.excExpr, env)
                when (v) {
                    is PyInstance -> {
                        val msg = (v.attrs["args"] as? PyTuple)?.items?.firstOrNull()?.toPyString() ?: ""
                        throw PyRuntimeError(v.pyClass.name, msg, stmt.line, stmt.col, pyInstance = v)
                    }
                    is PyClass -> throw PyRuntimeError(v.name, "", stmt.line, stmt.col)
                    else -> throw PyRuntimeError("TypeError", "exceptions must derive from BaseException", stmt.line)
                }
            }
            is AssertStmt -> {
                if (!evalExpr(stmt.test, env).isTruthy()) {
                    val msg = stmt.msg?.let { pyStr(evalExpr(it, env)) } ?: ""
                    throw PyRuntimeError("AssertionError", msg, stmt.line, stmt.col)
                }
            }
            is WithStmt -> execWith(stmt, env)
        }
    }

    private suspend fun execTry(stmt: TryStmt, env: PyEnv) {
        try {
            execTryExcept(stmt, env)
        } finally {
            execBlock(stmt.finallyBody, env)
        }
    }

    private suspend fun execTryExcept(stmt: TryStmt, env: PyEnv) {
        var caught = false
        try {
            execBlock(stmt.tryBody, env)
        } catch (err: PyRuntimeError) {
            for (h in stmt.handlers) {
                val matches = if (h.excType == null) {
                    true
                } else {
                    val excVal = evalExpr(h.excType, env)
                    matchesException(err, excVal)
                }
                if (matches) {
                    caught = true
                    if (h.varName != null) {
                        val excCls = (resolveName(err.errorType, env) as? PyClass)
                            ?: PyClass(err.errorType, emptyList())
                        val inst = err.pyInstance ?: PyInstance(excCls).apply {
                            attrs["args"] = PyTuple(listOf(PyStr(err.message)))
                        }
                        env.set(h.varName, inst)
                    }
                    execBlock(h.body, env)
                    break
                }
            }
            if (!caught) throw err
        }
        if (!caught && stmt.elseBody.isNotEmpty()) {
            execBlock(stmt.elseBody, env)
        }
    }

    private fun matchesException(err: PyRuntimeError, excVal: PyValue): Boolean {
        if (excVal is PyTuple) return excVal.items.any { matchesException(err, it) }
        if (excVal is PyClass) {
            if (err.pyInstance != null && err.pyInstance.pyClass.isSubclassOf(excVal)) return true
            val raisedCls = builtins[err.errorType] as? PyClass
            if (raisedCls != null) return raisedCls.isSubclassOf(excVal)
            return err.errorType == excVal.name || excVal.name == "Exception" || excVal.name == "BaseException"
        }
        return false
    }

    private suspend fun execWith(stmt: WithStmt, env: PyEnv, index: Int = 0) {
        if (index == stmt.items.size) {
            execBlock(stmt.body, env)
            return
        }
        val item = stmt.items[index]
        val resource = evalExpr(item.contextExpr, env)
        val exit = if (resource is PyInstance) getAttr(resource, "__exit__", stmt.line) else null
        val bound = if (resource is PyInstance) {
            callValue(getAttr(resource, "__enter__", stmt.line), emptyList(), emptyMap(), stmt.line)
        } else resource

        // Register cleanup only after entry succeeds. Each outer manager sees
        // the exception (if any) that survived the inner manager's exit.
        var exceptionalExit = false
        try {
            item.varTarget?.let { assignTarget(it, bound, env, stmt.line) }
            execWith(stmt, env, index + 1)
        } catch (err: PyRuntimeError) {
            if (exit == null) throw err
            exceptionalExit = true
            val cls = err.pyInstance?.pyClass ?: builtins[err.errorType] as? PyClass
                ?: PyClass(err.errorType, emptyList())
            val value = err.pyInstance ?: PyInstance(cls).apply {
                attrs["args"] = PyTuple(listOf(PyStr(err.message)))
            }
            val traceback = PyInstance(PyClass("traceback", emptyList())).apply {
                attrs["tb_lineno"] = PyInt(err.line)
                attrs["tb_next"] = PyNone
            }
            if (!callValue(exit, listOf(cls, value, traceback), emptyMap(), stmt.line).isTruthy()) throw err
        } finally {
            if (resource is PyFileHandle) resource.close()
            if (exit != null && !exceptionalExit) {
                callValue(exit, listOf(PyNone, PyNone, PyNone), emptyMap(), stmt.line)
            }
        }
    }

    private suspend fun loadModule(modulePath: String, line: Int): PyModule {
        moduleCache[modulePath]?.let { return it }
        PyStdLib.getBuiltinModule(modulePath, this)?.let {
            moduleCache[modulePath] = it
            return it
        }
        val relFile = modulePath.replace('.', '/') + ".py"
        val file = PyStdLib.resolveWorkspaceFile(workspaceDir, relFile)
        if (!file.exists() || !file.isFile) {
            throw PyRuntimeError("ModuleNotFoundError", "No module named '$modulePath'", line)
        }
        val modEnv = PyEnv()
        modEnv.vars["__name__"] = PyStr(modulePath)
        modEnv.vars["__file__"] = PyStr(file.name)
        val mod = PyModule(modulePath, modEnv.vars)
        moduleCache[modulePath] = mod
        try {
            val tokens = PyLexer(file.readText()).tokenize()
            val stmts = PyParser(tokens).parseModule()
            execBlock(stmts, modEnv)
        } catch (e: Throwable) {
            moduleCache.remove(modulePath)
            throw e
        }
        return mod
    }

    private suspend fun evalExpr(expr: Expr, env: PyEnv): PyValue {
        return when (expr) {
            is LiteralExpr -> expr.value
            is NameExpr -> env.get(expr.name, expr.line) ?: builtins[expr.name]
                ?: throw PyRuntimeError("NameError", "name '${expr.name}' is not defined", expr.line, expr.col)
            is FStringExpr -> evalFString(expr, env)
            is ListExpr -> {
                val out = mutableListOf<PyValue>()
                for (el in expr.elements) {
                    if (el is StarredExpr) out.addAll(collectItems(evalExpr(el.expr, env)))
                    else out.add(evalExpr(el, env))
                }
                PyList(out)
            }
            is TupleExpr -> {
                val out = mutableListOf<PyValue>()
                for (el in expr.elements) {
                    if (el is StarredExpr) out.addAll(collectItems(evalExpr(el.expr, env)))
                    else out.add(evalExpr(el, env))
                }
                PyTuple(out)
            }
            is SetExpr -> {
                val s = PySet()
                for (el in expr.elements) {
                    if (el is StarredExpr) collectItems(evalExpr(el.expr, env)).forEach { s.items.add(PyKey(it)) }
                    else s.items.add(PyKey(evalExpr(el, env)))
                }
                s
            }
            is DictExpr -> {
                val d = PyDict()
                for (entry in expr.entries) {
                    if (entry.key == null) {
                        val sub = evalExpr(entry.value, env) as? PyDict
                            ?: throw PyRuntimeError("TypeError", "dict unpacking requires a mapping", expr.line)
                        d.entries.putAll(sub.entries)
                    } else {
                        d.entries[PyKey(evalExpr(entry.key, env))] = evalExpr(entry.value, env)
                    }
                }
                d
            }
            is ListCompExpr -> {
                val out = mutableListOf<PyValue>()
                evalCompClauses(expr.clauses, 0, env.comprehensionScope()) { cEnv ->
                    out.add(evalExpr(expr.elt, cEnv))
                }
                PyList(out)
            }
            is SetCompExpr -> {
                val out = PySet()
                evalCompClauses(expr.clauses, 0, env.comprehensionScope()) { cEnv ->
                    out.items.add(PyKey(evalExpr(expr.elt, cEnv)))
                }
                out
            }
            is DictCompExpr -> {
                val out = PyDict()
                evalCompClauses(expr.clauses, 0, env.comprehensionScope()) { cEnv ->
                    val k = evalExpr(expr.key, cEnv)
                    val v = evalExpr(expr.value, cEnv)
                    out.entries[PyKey(k)] = v
                }
                out
            }
            is UnaryExpr -> {
                val v = evalExpr(expr.operand, env)
                when (expr.op) {
                    TokenType.NOT -> PyBool.of(!v.isTruthy())
                    TokenType.MINUS -> when (v) {
                        is ComplexElement -> ComplexElement(-v.real, -v.imag)
                        is Spectrum -> complexOp(TokenType.STAR, v, PyInt(-1))
                        is PyInt -> PyInt(v.value.negate())
                        is PyFloat -> PyFloat(-v.value)
                        is PyBool -> PyInt(if (v.value) -1 else 0)
                        is PyNdArray -> PyNdArray(v.shape.copyOf(), DoubleArray(v.size) { i -> -v.data[i] })
                        is PySeries -> PySeries(v.name, v.values.map { PyFloat(-asDouble(it, "unary -")) }.toMutableList(), v.index)
                        else -> throw PyRuntimeError("TypeError", "bad operand type for unary -: '${v.typeName}'", expr.line)
                    }
                    TokenType.PLUS -> when (v) {
                        is PyInt -> v
                        is PyFloat -> v
                        is PyBool -> PyInt(if (v.value) 1 else 0)
                        is PyNdArray, is Spectrum, is ComplexElement -> v
                        is PySeries -> v
                        else -> throw PyRuntimeError("TypeError", "bad operand type for unary +: '${v.typeName}'", expr.line)
                    }
                    TokenType.TILDE -> when (v) {
                        is PyNdArray -> PyNdArray(v.shape.copyOf(), DoubleArray(v.size) { i -> if (v.data[i] == 0.0) 1.0 else 0.0 }, isBoolMask = true)
                        is PySeries -> PySeries(v.name, v.values.map { PyBool.of(!it.isTruthy()) }.toMutableList(), v.index)
                        else -> PyInt(asBigInt(v, "~").not())
                    }
                    else -> v
                }
            }
            is BinaryExpr -> evalBinary(expr, env)
            is BoolOpExpr -> {
                var result: PyValue = PyNone
                for (vExpr in expr.values) {
                    result = evalExpr(vExpr, env)
                    if (expr.isAnd && !result.isTruthy()) return result
                    if (!expr.isAnd && result.isTruthy()) return result
                }
                result
            }
            is CompareExpr -> {
                var left = evalExpr(expr.first, env)
                if (expr.ops.size == 1) {
                    val right = evalExpr(expr.comparators[0], env)
                    val op = expr.ops[0]
                    val isVectorOp = op in listOf(
                        CompareOp.EQ, CompareOp.NE, CompareOp.LT, CompareOp.LE, CompareOp.GT, CompareOp.GE
                    )
                    if (isVectorOp && (left is PySeries || right is PySeries)) {
                        return PyPandasModule.compareSeries(this, left, right) { a, b ->
                            evalScalarCompare(op, a, b, expr.line)
                        }
                    }
                    if (isVectorOp && (left is PyNdArray || right is PyNdArray)) {
                        return PyNumpyModule.compareElementWise(this, left, right) { a, b ->
                            when (op) {
                                CompareOp.EQ -> a == b
                                CompareOp.NE -> a != b
                                CompareOp.LT -> a < b
                                CompareOp.LE -> a <= b
                                CompareOp.GT -> a > b
                                CompareOp.GE -> a >= b
                                else -> false
                            }
                        }
                    }
                    return PyBool.of(evalSingleCompare(op, left, right, expr.line))
                }
                var ok = true
                for (i in expr.ops.indices) {
                    val right = evalExpr(expr.comparators[i], env)
                    if (!evalSingleCompare(expr.ops[i], left, right, expr.line)) {
                        ok = false
                        break
                    }
                    left = right
                }
                PyBool.of(ok)
            }
            is IfExpr -> {
                if (evalExpr(expr.test, env).isTruthy()) evalExpr(expr.body, env)
                else evalExpr(expr.orElse, env)
            }
            is WalrusExpr -> {
                val v = evalExpr(expr.value, env)
                env.assignmentScope.set(expr.name, v)
                v
            }
            is LambdaExpr -> {
                val params = expr.params.map {
                    PyParam(
                        name = it.name,
                        defaultValue = it.defaultExpr?.let { d -> evalExpr(d, env) },
                        isVarArg = it.isVarArg,
                        isKwArg = it.isKwArg
                    )
                }
                PyFunction("<lambda>", params, listOf(ReturnStmt(expr.body, expr.line, expr.col)), env, isLambda = true)
            }
            is CallExpr -> evalCall(expr, env)
            is AttrExpr -> getAttr(evalExpr(expr.obj, env), expr.attr, expr.line)
            is SubscriptExpr -> evalSubscript(expr, env)
            is SliceExpr -> PySlice(
                expr.start?.let { boundedInt(evalExpr(it, env), "slice").toLong() },
                expr.stop?.let { boundedInt(evalExpr(it, env), "slice").toLong() },
                expr.step?.let { boundedInt(evalExpr(it, env), "slice").toLong() }
            )
            is StarredExpr -> evalExpr(expr.expr, env)
        }
    }

    private suspend fun evalFString(expr: FStringExpr, env: PyEnv): PyStr {
        val sb = StringBuilder()
        for (part in expr.parts) {
            when (part) {
                is FStringText -> sb.append(part.text)
                is FStringInterp -> {
                    val v = evalExpr(part.expr, env)
                    if (part.includeExprPrefix) {
                        sb.append(part.rawExprText).append("=")
                    }
                    val formatted = when (part.conversion) {
                        'r' -> formatPyValue(PyStr(pyRepr(v)), part.formatSpec)
                        's' -> formatPyValue(PyStr(pyStr(v)), part.formatSpec)
                        else -> formatPyValue(v, part.formatSpec)
                    }
                    sb.append(formatted)
                }
            }
        }
        return PyStr(sb.toString())
    }

    private suspend fun evalCompClauses(
        clauses: List<CompClause>,
        idx: Int,
        env: PyEnv,
        onEmit: suspend (PyEnv) -> Unit
    ) {
        if (idx >= clauses.size) {
            onEmit(env)
            return
        }
        val c = clauses[idx]
        val next = iteratorFor(evalExpr(c.iter, env))
        while (true) {
            val item = next() ?: break
            currentCoroutineContext().ensureActive()
            assignTarget(c.target, item, env, c.target.line)
            if (c.ifs.all { evalExpr(it, env).isTruthy() }) {
                evalCompClauses(clauses, idx + 1, env, onEmit)
            }
        }
    }

    private suspend fun evalCall(expr: CallExpr, env: PyEnv): PyValue {
        val callee = evalExpr(expr.callee, env)
        val posArgs = mutableListOf<PyValue>()
        val kwArgs = LinkedHashMap<String, PyValue>()
        for (arg in expr.args) {
            when (arg) {
                is PosArg -> posArgs.add(evalExpr(arg.expr, env))
                is StarArg -> posArgs.addAll(collectItems(evalExpr(arg.expr, env)))
                is KwArg -> {
                    val value = evalExpr(arg.expr, env)
                    if (arg.name in kwArgs) throw PyRuntimeError("TypeError", "multiple values for keyword argument '${arg.name}'", expr.line)
                    kwArgs[arg.name] = value
                }
                is DoubleStarArg -> {
                    val d = evalExpr(arg.expr, env) as? PyDict
                        ?: throw PyRuntimeError("TypeError", "argument after ** must be a mapping", expr.line)
                    for ((k, v) in d.entries) {
                        val name = (k.value as? PyStr)?.value
                            ?: throw PyRuntimeError("TypeError", "keywords must be strings", expr.line)
                        if (name in kwArgs) throw PyRuntimeError("TypeError", "multiple values for keyword argument '$name'", expr.line)
                        kwArgs[name] = v
                    }
                }
            }
        }
        return callValue(callee, posArgs, kwArgs, expr.line)
    }

    suspend fun callValue(
        callee: PyValue,
        args: List<PyValue>,
        kwargs: Map<String, PyValue>,
        line: Int
    ): PyValue {
        currentCoroutineContext().ensureActive()
        return when (callee) {
            is PyBuiltinFunction -> {
                try {
                    callee.fn(args, kwargs, line)
                } catch (e: PyRuntimeError) {
                    if (e.line == 0) {
                        e.frames.add(TraceFrame(scriptName, line, callee.name))
                        throw PyRuntimeError(e.errorType, e.message, line, 0, e.frames, e.pyInstance)
                    }
                    throw e
                }
            }
            is PyBoundMethod -> {
                val receiver = callee.receiver
                val method = callee.method
                when (method) {
                    is PyFunction -> callMethod(
                        receiver as? PyInstance,
                        method,
                        args,
                        kwargs,
                        line,
                        ownerClass = callee.ownerClass ?: (receiver as? PyInstance)?.pyClass
                    )
                    is PyBuiltinFunction -> method.fn(args, kwargs, line)
                    else -> throw PyRuntimeError("TypeError", "'${callee.typeName}' is not callable", line)
                }
            }
            is PyFunction -> invokeFunction(callee, args, kwargs, line, boundSelf = null, ownerClass = null)
            is PyClass -> {
                val inst = PyInstance(callee)
                val init = callee.lookupAttr("__init__")
                if (init != null) {
                    callMethod(inst, init, args, kwargs, line, ownerClass = callee)
                } else if (args.isNotEmpty() && (callee.name == "Exception" || callee.bases.any { it.name == "Exception" || it.name == "BaseException" })) {
                    inst.attrs["args"] = PyTuple(args)
                }
                inst
            }
            is PyInstance -> {
                val callDunder = callee.pyClass.lookupAttr("__call__")
                    ?: throw PyRuntimeError("TypeError", "'${callee.typeName}' object is not callable", line)
                callMethod(callee, callDunder, args, kwargs, line, ownerClass = callee.pyClass)
            }
            else -> throw PyRuntimeError("TypeError", "'${callee.typeName}' object is not callable", line)
        }
    }

    private suspend fun callMethod(
        self: PyInstance?,
        method: PyValue,
        args: List<PyValue>,
        kwargs: Map<String, PyValue>,
        line: Int,
        ownerClass: PyClass? = self?.pyClass
    ): PyValue {
        return when (method) {
            is PyFunction -> invokeFunction(method, args, kwargs, line, boundSelf = self, ownerClass = ownerClass)
            is PyBuiltinFunction -> method.fn(args, kwargs, line)
            else -> throw PyRuntimeError("TypeError", "method is not callable", line)
        }
    }

    private suspend fun invokeFunction(
        fn: PyFunction,
        posArgs: List<PyValue>,
        kwArgs: Map<String, PyValue>,
        callLine: Int,
        boundSelf: PyInstance?,
        ownerClass: PyClass?
    ): PyValue {
        if (recursionDepth >= maxRecursionDepth) {
            throw PyRuntimeError("RecursionError", "maximum recursion depth exceeded", callLine)
        }
        val allPos = if (boundSelf != null) listOf(boundSelf) + posArgs else posArgs
        val fnEnv = PyEnv(fn.closure, fn.bindings.locals).apply {
            globalNames.addAll(fn.bindings.globals)
            nonlocalNames.addAll(fn.bindings.nonlocals)
        }
        val extraKw = LinkedHashMap(kwArgs)
        var posIdx = 0

        for (p in fn.params) {
            when {
                p.isVarArg -> {
                    val rest = if (posIdx < allPos.size) allPos.subList(posIdx, allPos.size).toList() else emptyList()
                    posIdx = allPos.size
                    fnEnv.vars[p.name] = PyTuple(rest)
                }
                p.isKwArg -> {
                    val dict = PyDict()
                    for ((k, v) in extraKw) dict.entries[PyKey(PyStr(k))] = v
                    extraKw.clear()
                    fnEnv.vars[p.name] = dict
                }
                else -> {
                    val valFromPos = if (posIdx < allPos.size) allPos[posIdx++] else null
                    val valFromKw = extraKw.remove(p.name)
                    if (valFromPos != null && valFromKw != null) {
                        throw PyRuntimeError("TypeError", "${fn.name}() got multiple values for argument '${p.name}'", callLine)
                    }
                    val chosen = valFromPos ?: valFromKw ?: p.defaultValue
                        ?: throw PyRuntimeError("TypeError", "${fn.name}() missing required positional argument: '${p.name}'", callLine)
                    fnEnv.vars[p.name] = chosen
                }
            }
        }
        if (posIdx < allPos.size) {
            throw PyRuntimeError("TypeError", "${fn.name}() takes ${fn.params.size} positional arguments but ${allPos.size} were given", callLine)
        }
        if (extraKw.isNotEmpty()) {
            throw PyRuntimeError("TypeError", "${fn.name}() got unexpected keyword argument '${extraKw.keys.first()}'", callLine)
        }

        if (fn.isGenerator) return PyGenerator {
            fnEnv.generator = this
            try {
                execBlock(fn.body, fnEnv)
            } catch (_: PyReturnSignal) {
                // Explicit return exhausts the generator.
            } catch (err: PyRuntimeError) {
                err.frames.add(TraceFrame(scriptName, callLine, fn.name))
                throw err
            }
        }

        val prevClass = currentMethodClass
        val prevSelf = currentMethodSelf
        if (boundSelf != null && ownerClass != null) {
            currentMethodClass = fn.closure.definingClass ?: ownerClass
            currentMethodSelf = boundSelf
        }

        recursionDepth++
        return try {
            execBlock(fn.body, fnEnv)
            PyNone
        } catch (ret: PyReturnSignal) {
            ret.value
        } catch (err: PyRuntimeError) {
            err.frames.add(TraceFrame(scriptName, callLine, fn.name))
            throw err
        } finally {
            recursionDepth--
            currentMethodClass = prevClass
            currentMethodSelf = prevSelf
        }
    }

    private fun resolveName(name: String, env: PyEnv): PyValue? {
        return env.get(name) ?: builtins[name]
    }

    private suspend fun assignTarget(target: Expr, value: PyValue, env: PyEnv, line: Int) {
        when (target) {
            is NameExpr -> env.set(target.name, value)
            is TupleExpr, is ListExpr -> {
                val targets = if (target is TupleExpr) target.elements else (target as ListExpr).elements
                val items = collectItems(value)
                val starIdx = targets.indexOfFirst { it is StarredExpr }
                if (starIdx == -1) {
                    if (targets.size != items.size) {
                        throw PyRuntimeError("ValueError", "cannot unpack ${items.size} values into ${targets.size} targets", line)
                    }
                    for (i in targets.indices) assignTarget(targets[i], items[i], env, line)
                } else {
                    val minNeeded = targets.size - 1
                    if (items.size < minNeeded) {
                        throw PyRuntimeError("ValueError", "not enough values to unpack (expected at least $minNeeded, got ${items.size})", line)
                    }
                    val afterCount = targets.size - 1 - starIdx
                    for (i in 0 until starIdx) assignTarget(targets[i], items[i], env, line)
                    val starSlice = items.subList(starIdx, items.size - afterCount).toMutableList()
                    assignTarget((targets[starIdx] as StarredExpr).expr, PyList(starSlice), env, line)
                    for (i in 0 until afterCount) {
                        assignTarget(targets[starIdx + 1 + i], items[items.size - afterCount + i], env, line)
                    }
                }
            }
            is AttrExpr -> setAttr(evalExpr(target.obj, env), target.attr, value, line)
            is SubscriptExpr -> {
                val obj = evalExpr(target.obj, env)
                val idxVal = evalKey(obj, target.index, env)
                setItem(obj, idxVal, value, line)
            }
            else -> throw PyRuntimeError("SyntaxError", "cannot assign to expression", line)
        }
    }

    private suspend fun setItem(obj: PyValue, idxVal: PyValue, value: PyValue, line: Int) {
        when (obj) {
            is PyList -> {
                val i = normalizeIndex(idxVal, obj.items.size, line)
                obj.items[i] = value
            }
            is PyDict -> obj.entries[PyKey(idxVal)] = value
            is TableSelector -> obj.select(idxVal, this, line, value)
            is PyNdArray -> assignNdArraySubscript(obj, idxVal, value, line)
            is PySeries -> {
                val positions = seriesPositions(obj, idxVal, line)
                positions.forEach { obj.values[it] = value }
            }
            is PyDataFrame -> assignDataFrameCol(obj, idxVal, value, line)
            is PyInstance -> {
                val setter = obj.pyClass.lookupAttr("__setitem__")
                    ?: throw PyRuntimeError("TypeError", "'${obj.typeName}' object does not support item assignment", line)
                callMethod(obj, setter, listOf(idxVal, value), emptyMap(), line)
            }
            else -> throw PyRuntimeError("TypeError", "'${obj.typeName}' object does not support item assignment", line)
        }
    }

    private suspend fun deleteTarget(target: Expr, env: PyEnv, line: Int) {
        when (target) {
            is NameExpr -> if (!env.delete(target.name)) throw PyRuntimeError("NameError", "name '${target.name}' is not defined", line)
            is SubscriptExpr -> {
                val obj = evalExpr(target.obj, env)
                val idxVal = evalKey(obj, target.index, env)
                when (obj) {
                    is PyList -> {
                        val i = normalizeIndex(idxVal, obj.items.size, line)
                        obj.items.removeAt(i)
                    }
                    is PyDict -> {
                        if (obj.entries.remove(PyKey(idxVal)) == null) {
                            throw PyRuntimeError("KeyError", idxVal.toPyRepr(), line)
                        }
                    }
                    else -> throw PyRuntimeError("TypeError", "'${obj.typeName}' object doesn't support item deletion", line)
                }
            }
            is AttrExpr -> {
                val obj = evalExpr(target.obj, env)
                if (obj is PyInstance) obj.attrs.remove(target.attr)
            }
            else -> throw PyRuntimeError("SyntaxError", "cannot delete target", line)
        }
    }

    private suspend fun evalKey(obj: PyValue, expr: Expr, env: PyEnv): PyValue {
        if (obj !is TableSelector || obj.positional) return evalExpr(expr, env)
        return when (expr) {
            is SliceExpr -> LabelRange(expr.start?.let { evalExpr(it, env) }, expr.stop?.let { evalExpr(it, env) },
                expr.step?.let { boundedInt(evalExpr(it, env), "slice") } ?: 1)
            is TupleExpr -> PyTuple(expr.elements.map { evalKey(obj, it, env) })
            else -> evalExpr(expr, env)
        }
    }

    private suspend fun evalSubscript(expr: SubscriptExpr, env: PyEnv): PyValue {
        val obj = evalExpr(expr.obj, env)
        val idxVal = evalKey(obj, expr.index, env)
        return getItem(obj, idxVal, expr.line)
    }

    private suspend fun getItem(obj: PyValue, idxVal: PyValue, line: Int): PyValue {
        if (obj is TableObjectArray && idxVal is PyTuple) {
            var current: PyValue = obj
            for (key in idxVal.items) current = getItem(current, key, line)
            return current
        }
        if (obj is AxesGrid && idxVal is PyTuple) {
            if (idxVal.items.size != 2) throw PyRuntimeError("IndexError", "Expected a row and column")
            return getItem(getItem(obj, idxVal.items[0], line), idxVal.items[1], line)
        }
        if (obj is TableSelector) return obj.select(idxVal, this, line)
        if (idxVal is PySlice) return applySlice(obj, idxVal, line)
        return when (obj) {
            is PyList -> obj.items[normalizeIndex(idxVal, obj.items.size, line)]
            is PyTuple -> obj.items[normalizeIndex(idxVal, obj.items.size, line)]
            is PyStr -> PyStr(obj.characters()[normalizeIndex(idxVal, obj.length, line)])
            is PyDict -> {
                val k = PyKey(idxVal)
                obj.entries[k] ?: obj.defaultFactory?.let { factory ->
                    val created = callValue(factory, emptyList(), emptyMap(), line)
                    obj.entries[k] = created
                    created
                } ?: throw PyRuntimeError("KeyError", idxVal.toPyRepr(), line)
            }
            is PyRange -> obj.at(asBigInt(idxVal, "range index"))
            is Spectrum -> obj.scalar(normalizeIndex(idxVal, obj.real.size, line))
            is TableObjectArray -> obj.items[normalizeIndex(idxVal, obj.items.size, line)]
            is PyNdArray -> evalNdArraySubscript(obj, idxVal, line)
            is PySeries -> evalSeriesSubscript(obj, idxVal, line)
            is PyDataFrame -> evalDataFrameSubscript(obj, idxVal, line)
            is PyInstance -> {
                val getter = obj.pyClass.lookupAttr("__getitem__")
                    ?: throw PyRuntimeError("TypeError", "'${obj.typeName}' object is not subscriptable", line)
                callMethod(obj, getter, listOf(idxVal), emptyMap(), line)
            }
            else -> throw PyRuntimeError("TypeError", "'${obj.typeName}' object is not subscriptable", line)
        }
    }

    private fun applySlice(obj: PyValue, slice: PySlice, line: Int): PyValue {
        fun slicedIndices(length: Int) = sliceIndicesForLength(slice, length, line)
        return when (obj) {
            is PyStr -> obj.characters().let { chars -> PyStr(slicedIndices(chars.size).joinToString("") { chars[it] }) }
            is PyList -> PyList(slicedIndices(obj.items.size).map { obj.items[it] }.toMutableList())
            is TableObjectArray -> obj.slice(slicedIndices(obj.items.size))
            is PyTuple -> PyTuple(slicedIndices(obj.items.size).map { obj.items[it] })
            is Spectrum -> {
                val indices = slicedIndices(obj.real.size)
                Spectrum(DoubleArray(indices.size) { obj.real[indices[it]] }, DoubleArray(indices.size) { obj.imag[indices[it]] })
            }
            is PyNdArray -> {
                val outerLen = obj.shape.firstOrNull() ?: 0
                val idxs = slicedIndices(outerLen)
                if (obj.ndim <= 1) {
                    PyNdArray(intArrayOf(idxs.size), idxs.map { obj.data[it] }.toDoubleArray(), obj.isBoolMask, obj.dtype)
                } else {
                    val cols = if (outerLen == 0) 0 else obj.size / outerLen
                    val out = DoubleArray(idxs.size * cols)
                    idxs.forEachIndexed { outRow, r ->
                        System.arraycopy(obj.data, r * cols, out, outRow * cols, cols)
                    }
                    PyNdArray(obj.shape.copyOf().also { it[0] = idxs.size }, out, obj.isBoolMask, obj.dtype)
                }
            }
            is PySeries -> {
                val idxs = slicedIndices(obj.values.size)
                PySeries(obj.name, idxs.map { obj.values[it] }.toMutableList(), idxs.map { obj.index[it] })
            }
            is PyDataFrame -> PyPandasModule.reorderDataFrame(obj, slicedIndices(obj.rowCount))
            else -> throw PyRuntimeError("TypeError", "'${obj.typeName}' object is not subscriptable", line)
        }
    }

    internal fun normalizeIndex(value: PyValue, size: Int, line: Int): Int {
        val index = asBigInt(value, "index")
        if (index.bitLength() > 31) throw PyRuntimeError("IndexError", "index out of range", line)
        val raw = index.toInt()
        val idx = if (raw < 0) size + raw else raw
        if (idx < 0 || idx >= size) throw PyRuntimeError("IndexError", "index out of range", line)
        return idx
    }

    fun getAttr(obj: PyValue, attr: String, line: Int = 0): PyValue {
        return when (obj) {
            is PyModule -> obj.attrs[attr]
                ?: throw PyRuntimeError("AttributeError", "module '${obj.name}' has no attribute '$attr'", line)
            is PyClass -> obj.lookupAttr(attr)
                ?: throw PyRuntimeError("AttributeError", "type object '${obj.name}' has no attribute '$attr'", line)
            is PySuper -> {
                val bases = obj.pyClass.bases
                for (b in bases) {
                    b.lookupAttrWithOwner(attr)?.let { (owner, found) ->
                        return if (found is PyFunction) PyBoundMethod(obj.instance, found, owner) else found
                    }
                }
                throw PyRuntimeError("AttributeError", "'super' object has no attribute '$attr'", line)
            }
            is PyInstance -> {
                obj.attrs[attr]?.let { return it }
                val found = obj.pyClass.lookupAttrWithOwner(attr)
                when (val clsAttr = found?.second) {
                    is PyFunction -> PyBoundMethod(obj, clsAttr, found.first)
                    null -> throw PyRuntimeError("AttributeError", "'${obj.typeName}' object has no attribute '$attr'", line)
                    else -> clsAttr
                }
            }
            is PyStr -> getStrMethod(obj, attr, line)
            is TableIndex -> obj.attr(this, attr) ?: getListMethod(obj, attr, line)
            is PyList -> getListMethod(obj, attr, line)
            is PyDict -> getDictMethod(obj, attr, line)
            is PySet -> getSetMethod(obj, attr, line)
            is PyTuple -> getTupleMethod(obj, attr, line)
            is PyFileHandle -> getFileMethod(obj, attr, line)
            is Spectrum -> when (attr) {
                "real" -> obj.component(obj.real)
                "imag" -> obj.component(obj.imag)
                "shape" -> PyTuple(listOf(PyInt(obj.real.size)))
                "size" -> PyInt(obj.real.size)
                "ndim" -> PyInt(1)
                "dtype" -> PyStr("complex128")
                "tolist" -> PyBuiltinFunction(attr) { _, _, _ -> PyList(obj.real.indices.map(obj::scalar).toMutableList()) }
                else -> throw PyRuntimeError("AttributeError", "Unknown spectrum attribute '$attr'", line)
            }
            is ComplexElement -> when (attr) {
                "real" -> PyFloat(obj.real)
                "imag" -> PyFloat(obj.imag)
                else -> throw PyRuntimeError("AttributeError", "Unknown complex attribute '$attr'", line)
            }
            is TableObjectArray -> obj.attribute(attr, line)
            is PyNdArray -> PyNumpyModule.getArrayAttr(this, obj, attr, line)
            is PySeries -> PyPandasModule.getSeriesAttr(this, obj, attr, line)
            is PyDataFrame -> PyPandasModule.getDataFrameAttr(this, obj, attr, line)
            is PyGroupBy -> PyPandasModule.getGroupByAttr(obj, attr, line)
            else -> throw PyRuntimeError("AttributeError", "'${obj.typeName}' object has no attribute '$attr'", line)
        }
    }

    fun setAttr(obj: PyValue, attr: String, value: PyValue, line: Int = 0) {
        when (obj) {
            is PyInstance -> obj.attrs[attr] = value
            is PyClass -> obj.attrs[attr] = value
            is PyModule -> obj.attrs[attr] = value
            else -> throw PyRuntimeError("AttributeError", "'${obj.typeName}' object has no attribute '$attr'", line)
        }
    }

    private fun getStrMethod(s: PyStr, attr: String, line: Int): PyValue = when (attr) {
        "upper" -> PyBuiltinFunction("upper") { _, _, _ -> PyStr(s.value.uppercase()) }
        "lower" -> PyBuiltinFunction("lower") { _, _, _ -> PyStr(s.value.lowercase()) }
        "title" -> PyBuiltinFunction("title") { _, _, _ ->
            PyStr(s.value.split(TITLE_SPLIT_REGEX).joinToString("") { w ->
                w.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            })
        }
        "capitalize" -> PyBuiltinFunction("capitalize") { _, _, _ ->
            PyStr(s.value.lowercase().replaceFirstChar { it.titlecase() })
        }
        "strip" -> PyBuiltinFunction("strip") { a, _, _ ->
            if (a.isEmpty()) PyStr(s.value.trim())
            else {
                val chars = (a[0] as? PyStr)?.value?.toSet() ?: emptySet()
                PyStr(s.value.trim { it in chars })
            }
        }
        "lstrip" -> PyBuiltinFunction("lstrip") { a, _, _ ->
            if (a.isEmpty()) PyStr(s.value.trimStart())
            else {
                val chars = (a[0] as? PyStr)?.value?.toSet() ?: emptySet()
                PyStr(s.value.trimStart { it in chars })
            }
        }
        "rstrip" -> PyBuiltinFunction("rstrip") { a, _, _ ->
            if (a.isEmpty()) PyStr(s.value.trimEnd())
            else {
                val chars = (a[0] as? PyStr)?.value?.toSet() ?: emptySet()
                PyStr(s.value.trimEnd { it in chars })
            }
        }
        "split" -> PyBuiltinFunction("split") { a, kw, _ -> splitString(s.value, a, kw) }
        "splitlines" -> PyBuiltinFunction("splitlines") { _, _, _ ->
            if (s.value.isEmpty()) PyList() else PyList(s.value.lines().map { PyStr(it) }.toMutableList())
        }
        "join" -> PyBuiltinFunction("join") { a, _, _ ->
            val items = collectItems(a[0]).map {
                (it as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "sequence item: expected str instance, ${it.typeName} found")
            }
            PyStr(items.joinToString(s.value))
        }
        "replace" -> PyBuiltinFunction("replace") { a, _, _ -> replaceString(s.value, a) }
        "find", "rfind", "index", "rindex", "count" -> PyBuiltinFunction(attr) { a, _, _ ->
            val needle = (a.firstOrNull() as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "expected str")
            val length = s.length
            fun bound(i: Int, fallback: Int): Int {
                val raw = a.getOrNull(i)?.let { boundedInt(it, attr) } ?: return fallback
                return if (raw < 0) maxOf(0, length + raw) else raw
            }
            val start = bound(1, 0)
            val end = minOf(length, bound(2, length))
            val part = if (start > end) null else s.value.substring(
                s.value.offsetByCodePoints(0, start), s.value.offsetByCodePoints(0, end))
            if (attr == "count") {
                if (part == null) return@PyBuiltinFunction PyInt(0)
                if (needle.isEmpty()) return@PyBuiltinFunction PyInt(end - start + 1)
                var count = 0
                var pos = part.indexOf(needle)
                while (pos >= 0) {
                    count++
                    pos = part.indexOf(needle, pos + needle.length)
                }
                PyInt(count)
            } else {
                val pos = if (part == null) -1 else if (attr.startsWith("r")) part.lastIndexOf(needle) else part.indexOf(needle)
                if (pos < 0 && attr.endsWith("index")) throw PyRuntimeError("ValueError", "substring not found")
                PyInt(if (pos < 0) -1 else start + part!!.codePointCount(0, pos))
            }
        }
        "startswith", "endswith" -> PyBuiltinFunction(attr) { a, _, _ -> matchString(s, attr, a) }
        "isdigit" -> PyBuiltinFunction("isdigit") { _, _, _ -> PyBool.of(s.value.isNotEmpty() && s.value.all { it.isDigit() }) }
        "isalpha" -> PyBuiltinFunction("isalpha") { _, _, _ -> PyBool.of(s.value.isNotEmpty() && s.value.all { it.isLetter() }) }
        "isalnum" -> PyBuiltinFunction("isalnum") { _, _, _ -> PyBool.of(s.value.isNotEmpty() && s.value.all { it.isLetterOrDigit() }) }
        "isspace" -> PyBuiltinFunction("isspace") { _, _, _ -> PyBool.of(s.value.isNotEmpty() && s.value.all { it.isWhitespace() }) }
        "islower" -> PyBuiltinFunction("islower") { _, _, _ -> PyBool.of(s.value.any { it.isLetter() } && s.value.filter { it.isLetter() }.all { it.isLowerCase() }) }
        "isupper" -> PyBuiltinFunction("isupper") { _, _, _ -> PyBool.of(s.value.any { it.isLetter() } && s.value.filter { it.isLetter() }.all { it.isUpperCase() }) }
        "zfill" -> PyBuiltinFunction("zfill") { a, _, _ ->
            if (a.size != 1) throw PyRuntimeError("TypeError", "zfill expected 1 argument")
            val padding = boundedInt(a[0], "zfill").coerceAtLeast(0) - s.length
            if (padding <= 0) return@PyBuiltinFunction s
            checkAllocation(s.value.length.toLong() + padding, 2)
            val sign = if (s.value.startsWith('+') || s.value.startsWith('-')) 1 else 0
            PyStr(s.value.take(sign) + "0".repeat(padding) + s.value.drop(sign))
        }
        "ljust" -> PyBuiltinFunction("ljust") { a, _, _ ->
            val w = asLong(a[0], "ljust").coerceAtLeast(0L)
            val fill = if (a.size >= 2) {
                val f = (a[1] as? PyStr)?.value
                    ?: throw PyRuntimeError("TypeError", "The fill character must be a unicode character, not ${a[1].typeName}", line)
                if (f.length != 1) throw PyRuntimeError("TypeError", "The fill character must be exactly one character long", line)
                f[0]
            } else ' '
            checkAllocation(maxOf(w, s.value.length.toLong()), 2)
            PyStr(s.value.padEnd(w.toInt(), fill))
        }
        "rjust" -> PyBuiltinFunction("rjust") { a, _, _ ->
            val w = asLong(a[0], "rjust").coerceAtLeast(0L)
            val fill = if (a.size >= 2) {
                val f = (a[1] as? PyStr)?.value
                    ?: throw PyRuntimeError("TypeError", "The fill character must be a unicode character, not ${a[1].typeName}", line)
                if (f.length != 1) throw PyRuntimeError("TypeError", "The fill character must be exactly one character long", line)
                f[0]
            } else ' '
            checkAllocation(maxOf(w, s.value.length.toLong()), 2)
            PyStr(s.value.padStart(w.toInt(), fill))
        }
        "center" -> PyBuiltinFunction("center") { a, _, _ ->
            val w = asLong(a[0], "center").coerceAtLeast(0L)
            val fill = if (a.size >= 2) {
                val f = (a[1] as? PyStr)?.value
                    ?: throw PyRuntimeError("TypeError", "The fill character must be a unicode character, not ${a[1].typeName}", line)
                if (f.length != 1) throw PyRuntimeError("TypeError", "The fill character must be exactly one character long", line)
                f[0]
            } else ' '
            if (s.value.length >= w) s else {
                checkAllocation(w, 2)
                val pad = w.toInt() - s.value.length
                val left = pad / 2
                PyStr(fill.toString().repeat(left) + s.value + fill.toString().repeat(pad - left))
            }
        }
        "format" -> PyBuiltinFunction("format") { a, kw, _ ->
            val src = s.value
            val sb = StringBuilder()
            var posIdx = 0
            var i = 0
            while (i < src.length) {
                val c = src[i]
                if (c == '{') {
                    if (i + 1 < src.length && src[i + 1] == '{') {
                        sb.append('{')
                        i += 2
                        continue
                    }
                    val closeIdx = src.indexOf('}', i + 1)
                    if (closeIdx != -1) {
                        val key = src.substring(i + 1, closeIdx)
                        val replacement = when {
                            key.isEmpty() && posIdx < a.size -> pyStr(a[posIdx++])
                            key.all { it.isDigit() } && key.isNotEmpty() -> {
                                val idx = key.toIntOrNull()
                                if (idx != null && idx in a.indices) pyStr(a[idx]) else src.substring(i, closeIdx + 1)
                            }
                            key in kw -> pyStr(kw[key]!!)
                            else -> src.substring(i, closeIdx + 1)
                        }
                        sb.append(replacement)
                        i = closeIdx + 1
                        continue
                    }
                } else if (c == '}' && i + 1 < src.length && src[i + 1] == '}') {
                    sb.append('}')
                    i += 2
                    continue
                }
                sb.append(c)
                i++
            }
            PyStr(sb.toString())
        }
        else -> throw PyRuntimeError("AttributeError", "'str' object has no attribute '$attr'", line)
    }

    private fun getListMethod(l: PyList, attr: String, line: Int): PyValue = when (attr) {
        "append" -> PyBuiltinFunction("append") { a, _, _ -> l.items.add(a[0]); PyNone }
        "extend" -> PyBuiltinFunction("extend") { a, _, _ -> l.items.addAll(collectItems(a[0])); PyNone }
        "insert" -> PyBuiltinFunction("insert") { a, _, _ ->
            val raw = boundedInt(a[0], "insert")
            val i = (if (raw < 0) l.items.size + raw else raw).coerceIn(0, l.items.size)
            l.items.add(i, a[1])
            PyNone
        }
        "pop" -> PyBuiltinFunction("pop") { a, _, _ ->
            if (l.items.isEmpty()) throw PyRuntimeError("IndexError", "pop from empty list")
            val i = if (a.isEmpty()) l.items.lastIndex else normalizeIndex(a[0], l.items.size, line)
            l.items.removeAt(i)
        }
        "remove" -> PyBuiltinFunction("remove") { a, _, _ ->
            val i = l.items.indexOfFirst { it.pyEquals(a[0]) }
            if (i == -1) throw PyRuntimeError("ValueError", "list.remove(x): x not in list")
            l.items.removeAt(i)
            PyNone
        }
        "clear" -> PyBuiltinFunction("clear") { _, _, _ -> l.items.clear(); PyNone }
        "copy" -> PyBuiltinFunction("copy") { _, _, _ -> PyList(l.items.toMutableList()) }
        "reverse" -> PyBuiltinFunction("reverse") { _, _, _ -> l.items.reverse(); PyNone }
        "index" -> PyBuiltinFunction("index") { a, _, _ ->
            val i = l.items.indexOfFirst { it.pyEquals(a[0]) }
            if (i == -1) throw PyRuntimeError("ValueError", "${a[0].toPyRepr()} is not in list")
            PyInt(i.toLong())
        }
        "count" -> PyBuiltinFunction("count") { a, _, _ -> PyInt(l.items.count { it.pyEquals(a[0]) }.toLong()) }
        "sort" -> PyBuiltinFunction("sort") { _, kw, ln ->
            val keyFn = kw["key"]?.takeIf { it !is PyNone }
            val rev = kw["reverse"]?.isTruthy() ?: false
            PyStdLib.sortPyList(this, l.items, keyFn, rev, ln)
            PyNone
        }
        else -> throw PyRuntimeError("AttributeError", "'list' object has no attribute '$attr'", line)
    }

    private fun getDictMethod(d: PyDict, attr: String, line: Int): PyValue = when (attr) {
        "keys" -> PyBuiltinFunction("keys") { _, _, _ -> PyList(d.entries.keys.map { it.value }.toMutableList()) }
        "values" -> PyBuiltinFunction("values") { _, _, _ -> PyList(d.entries.values.toMutableList()) }
        "items" -> PyBuiltinFunction("items") { _, _, _ ->
            PyList(d.entries.entries.map { (k, v) -> PyTuple(listOf(k.value, v)) }.toMutableList())
        }
        "get" -> PyBuiltinFunction("get") { a, _, _ ->
            val defVal = if (a.size >= 2) a[1] else PyNone
            d.entries[PyKey(a[0])] ?: defVal
        }
        "setdefault" -> PyBuiltinFunction("setdefault") { a, _, _ ->
            val k = PyKey(a[0])
            d.entries[k] ?: (if (a.size >= 2) a[1] else PyNone).also { d.entries[k] = it }
        }
        "pop" -> PyBuiltinFunction("pop") { a, _, _ ->
            val removed = d.entries.remove(PyKey(a[0]))
            removed ?: if (a.size >= 2) a[1] else throw PyRuntimeError("KeyError", a[0].toPyRepr())
        }
        "update" -> PyBuiltinFunction("update") { a, kw, at ->
            if (a.size > 1) throw PyRuntimeError("TypeError", "update expected at most 1 argument", at)
            a.firstOrNull()?.let { mergeDict(d, it, at) }
            for ((name, value) in kw) d.entries[PyKey(PyStr(name))] = value
            PyNone
        }
        "clear" -> PyBuiltinFunction("clear") { _, _, _ -> d.entries.clear(); PyNone }
        "copy" -> PyBuiltinFunction("copy") { _, _, _ -> PyDict(LinkedHashMap(d.entries), d.defaultFactory) }
        "most_common" -> PyBuiltinFunction("most_common") { a, _, _ ->
            val sorted = d.entries.entries.sortedByDescending { (it.value as? PyInt)?.toLong() ?: 0L }
                .map { PyTuple(listOf(it.key.value, it.value)) }
            val n = if (a.isNotEmpty()) asLong(a[0], "most_common").toInt() else sorted.size
            PyList(sorted.take(n).toMutableList())
        }
        else -> throw PyRuntimeError("AttributeError", "'dict' object has no attribute '$attr'", line)
    }

    private fun getSetMethod(s: PySet, attr: String, line: Int): PyValue = when (attr) {
        "add" -> PyBuiltinFunction("add") { a, _, _ -> s.items.add(PyKey(a[0])); PyNone }
        "remove" -> PyBuiltinFunction("remove") { a, _, _ ->
            if (!s.items.remove(PyKey(a[0]))) throw PyRuntimeError("KeyError", a[0].toPyRepr())
            PyNone
        }
        "discard" -> PyBuiltinFunction("discard") { a, _, _ -> s.items.remove(PyKey(a[0])); PyNone }
        "clear" -> PyBuiltinFunction("clear") { _, _, _ -> s.items.clear(); PyNone }
        "copy" -> PyBuiltinFunction("copy") { _, _, _ -> PySet(LinkedHashSet(s.items)) }
        "union" -> PyBuiltinFunction("union") { a, _, _ ->
            val out = PySet(LinkedHashSet(s.items))
            a.forEach { collectItems(it).forEach { el -> out.items.add(PyKey(el)) } }
            out
        }
        "intersection" -> PyBuiltinFunction("intersection") { a, _, _ ->
            val other = collectItems(a[0]).map { PyKey(it) }.toSet()
            PySet(s.items.filterTo(LinkedHashSet()) { it in other })
        }
        "difference" -> PyBuiltinFunction("difference") { a, _, _ ->
            val other = collectItems(a[0]).map { PyKey(it) }.toSet()
            PySet(s.items.filterTo(LinkedHashSet()) { it !in other })
        }
        "issubset" -> PyBuiltinFunction("issubset") { a, _, _ ->
            val other = collectItems(a[0]).map { PyKey(it) }.toSet()
            PyBool.of(s.items.all { it in other })
        }
        "issuperset" -> PyBuiltinFunction("issuperset") { a, _, _ ->
            val other = collectItems(a[0]).map { PyKey(it) }
            PyBool.of(other.all { it in s.items })
        }
        else -> throw PyRuntimeError("AttributeError", "'set' object has no attribute '$attr'", line)
    }

    private fun getTupleMethod(t: PyTuple, attr: String, line: Int): PyValue = when (attr) {
        "count" -> PyBuiltinFunction("count") { a, _, _ -> PyInt(t.items.count { it.pyEquals(a[0]) }.toLong()) }
        "index" -> PyBuiltinFunction("index") { a, _, _ ->
            val i = t.items.indexOfFirst { it.pyEquals(a[0]) }
            if (i == -1) throw PyRuntimeError("ValueError", "tuple.index(x): x not in tuple")
            PyInt(i.toLong())
        }
        else -> throw PyRuntimeError("AttributeError", "'tuple' object has no attribute '$attr'", line)
    }

    private fun getFileMethod(f: PyFileHandle, attr: String, line: Int): PyValue = when (attr) {
        "read" -> PyBuiltinFunction("read") { a, _, _ -> PyStr(f.readAll(a.firstOrNull()?.let { boundedInt(it, "read") } ?: -1)) }
        "readline" -> PyBuiltinFunction("readline") { a, _, _ -> PyStr(f.readLine(a.firstOrNull()?.let { boundedInt(it, "readline") } ?: -1)) }
        "readlines" -> PyBuiltinFunction("readlines") { _, _, _ -> PyList(f.readLines().map { PyStr(it) }.toMutableList()) }
        "write" -> PyBuiltinFunction("write") { a, _, _ ->
            val text = (a[0] as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "write() argument must be str")
            f.writeText(text)
            PyInt(text.codePointCount(0, text.length))
        }
        "writelines" -> PyBuiltinFunction("writelines") { a, _, _ ->
            for (item in collectItems(a[0])) {
                f.writeText((item as? PyStr)?.value ?: item.toPyString())
            }
            PyNone
        }
        "close" -> PyBuiltinFunction("close") { _, _, _ -> f.close(); PyNone }
        else -> throw PyRuntimeError("AttributeError", "'TextIOWrapper' object has no attribute '$attr'", line)
    }

    private suspend fun evalBinary(expr: BinaryExpr, env: PyEnv): PyValue {
        val l = evalExpr(expr.left, env)
        val r = evalExpr(expr.right, env)
        return applyBinaryOp(expr.op, l, r, expr.line)
    }

    private suspend fun mergeDict(target: PyDict, source: PyValue, line: Int) {
        if (source is PyDict) {
            target.entries.putAll(source.entries)
            return
        }
        val next = iteratorFor(source)
        var index = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val pair = collectItems(next() ?: break)
            if (pair.size != 2) throw PyRuntimeError("ValueError",
                "dictionary update sequence element #$index has length ${pair.size}, expected 2", line)
            target.entries[PyKey(pair[0])] = pair[1]
            index++
        }
    }

    private suspend fun applyAugOp(op: TokenType, l: PyValue, r: PyValue, line: Int): PyValue {
        if (op == TokenType.PIPE_EQ && l is PyDict) {
            mergeDict(l, r, line)
            return l
        }
        if (op == TokenType.PLUS_EQ && l is PyList) {
            l.items.addAll(collectItems(r))
            return l
        }
        if (op == TokenType.STAR_EQ && l is PyList && (r is PyInt || r is PyBool)) {
            val repeated = binaryMul(l, r) as PyList
            l.items.clear()
            l.items.addAll(repeated.items)
            return l
        }
        val mapped = when (op) {
            TokenType.PLUS_EQ -> TokenType.PLUS
            TokenType.MINUS_EQ -> TokenType.MINUS
            TokenType.STAR_EQ -> TokenType.STAR
            TokenType.SLASH_EQ -> TokenType.SLASH
            TokenType.DOUBLE_SLASH_EQ -> TokenType.DOUBLE_SLASH
            TokenType.PERCENT_EQ -> TokenType.PERCENT
            TokenType.DOUBLE_STAR_EQ -> TokenType.DOUBLE_STAR
            TokenType.AMP_EQ -> TokenType.AMP
            TokenType.PIPE_EQ -> TokenType.PIPE
            TokenType.CARET_EQ -> TokenType.CARET
            TokenType.LSHIFT_EQ -> TokenType.LSHIFT
            TokenType.RSHIFT_EQ -> TokenType.RSHIFT
            else -> op
        }
        val result = applyBinaryOp(mapped, l, r, line)
        if (l is PySet && result is PySet) {
            l.items.clear()
            l.items.addAll(result.items)
            return l
        }
        return result
    }

    private suspend fun applyBinaryOp(op: TokenType, l: PyValue, r: PyValue, line: Int): PyValue {
        if (l is PyInstance) {
            val dunder = when (op) {
                TokenType.PLUS -> "__add__"
                TokenType.MINUS -> "__sub__"
                TokenType.STAR -> "__mul__"
                TokenType.SLASH -> "__truediv__"
                TokenType.DOUBLE_SLASH -> "__floordiv__"
                TokenType.PERCENT -> "__mod__"
                else -> null
            }
            if (dunder != null) {
                l.pyClass.lookupAttr(dunder)?.let { fn ->
                    return callMethod(l, fn, listOf(r), emptyMap(), line)
                }
            }
        }
        if (l is ComplexElement || r is ComplexElement || l is Spectrum || r is Spectrum)
            return complexOp(op, l, r)
        if (l is PyNdArray || r is PyNdArray) {
            val result = when (op) {
                TokenType.PLUS -> PyNumpyModule.applyElementWise(this, l, r) { a, b -> a + b }
                TokenType.MINUS -> PyNumpyModule.applyElementWise(this, l, r) { a, b -> a - b }
                TokenType.STAR -> PyNumpyModule.applyElementWise(this, l, r) { a, b -> a * b }
                TokenType.SLASH -> PyNumpyModule.applyElementWise(this, l, r) { a, b -> a / b }
                TokenType.DOUBLE_SLASH -> PyNumpyModule.applyElementWise(this, l, r) { a, b -> floatFloorDiv(a, b) }
                TokenType.PERCENT -> PyNumpyModule.applyElementWise(this, l, r) { a, b -> ((a % b) + b) % b }
                TokenType.DOUBLE_STAR -> PyNumpyModule.applyElementWise(this, l, r) { a, b -> a.pow(b) }
                TokenType.AMP -> PyNumpyModule.compareElementWise(this, l, r) { a, b -> (a != 0.0) && (b != 0.0) }
                TokenType.PIPE -> PyNumpyModule.compareElementWise(this, l, r) { a, b -> (a != 0.0) || (b != 0.0) }
                else -> throw PyRuntimeError("TypeError", "unsupported operand type(s) for ndarray", line)
            }
            val type = when {
                l is PyNdArray && r is PyNdArray && l.dtype == r.dtype -> l.dtype
                l is PyNdArray && r is PyInt -> l.dtype
                r is PyNdArray && l is PyInt -> r.dtype
                else -> null
            }
            return if (type == null || type == "bool" || type == "float64" || result.isBoolMask ||
                op == TokenType.SLASH && type != "float32") result else result.castTo(type)
        }
        if (l is PySeries || r is PySeries) {
            return when (op) {
                TokenType.PLUS -> PyPandasModule.applySeriesBinary(this, l, r) { a, b -> a + b }
                TokenType.MINUS -> PyPandasModule.applySeriesBinary(this, l, r) { a, b -> a - b }
                TokenType.STAR -> PyPandasModule.applySeriesBinary(this, l, r) { a, b -> a * b }
                TokenType.SLASH -> PyPandasModule.applySeriesBinary(this, l, r) { a, b -> a / b }
                TokenType.DOUBLE_SLASH -> PyPandasModule.applySeriesBinary(this, l, r) { a, b -> floatFloorDiv(a, b) }
                TokenType.DOUBLE_STAR -> PyPandasModule.applySeriesBinary(this, l, r) { a, b -> a.pow(b) }
                TokenType.AMP -> PyPandasModule.compareSeries(this, l, r) { a, b -> a.isTruthy() && b.isTruthy() }
                TokenType.PIPE -> PyPandasModule.compareSeries(this, l, r) { a, b -> a.isTruthy() || b.isTruthy() }
                else -> throw PyRuntimeError("TypeError", "unsupported operand type(s) for Series", line)
            }
        }
        return when (op) {
            TokenType.PLUS -> binaryAdd(l, r)
            TokenType.MINUS -> binarySub(l, r)
            TokenType.STAR -> binaryMul(l, r)
            TokenType.SLASH -> binaryTrueDiv(l, r, line)
            TokenType.DOUBLE_SLASH -> binaryFloorDiv(l, r, line)
            TokenType.PERCENT -> binaryMod(l, r, line)
            TokenType.DOUBLE_STAR -> binaryPow(l, r)
            TokenType.AMP -> if (l is PySet && r is PySet) {
                PySet(l.items.filterTo(LinkedHashSet()) { it in r.items })
            } else PyInt(asBigInt(l, "&").and(asBigInt(r, "&")))
            TokenType.PIPE -> if (l is PySet && r is PySet) {
                PySet(LinkedHashSet(l.items).apply { addAll(r.items) })
            } else if (l is PyDict && r is PyDict) {
                PyDict(LinkedHashMap(l.entries).apply { putAll(r.entries) })
            } else PyInt(asBigInt(l, "|").or(asBigInt(r, "|")))
            TokenType.CARET -> if (l is PySet && r is PySet) {
                val out = LinkedHashSet<PyKey>()
                l.items.filterTo(out) { it !in r.items }
                r.items.filterTo(out) { it !in l.items }
                PySet(out)
            } else PyInt(asBigInt(l, "^").xor(asBigInt(r, "^")))
            TokenType.LSHIFT -> PyInt(asBigInt(l, "<<").shiftLeft(asLong(r, "<<").toInt()))
            TokenType.RSHIFT -> PyInt(asBigInt(l, ">>").shiftRight(asLong(r, ">>").toInt()))
            else -> throw PyRuntimeError("TypeError", "unsupported operator", line)
        }
    }

    fun binaryAdd(l: PyValue, r: PyValue): PyValue = when {
        l is PyStr && r is PyStr -> PyStr(l.value + r.value)
        l is PyList && r is PyList -> PyList((l.items + r.items).toMutableList())
        l is PyTuple && r is PyTuple -> PyTuple(l.items + r.items)
        l is PyFloat || r is PyFloat -> PyFloat(asDouble(l, "+") + asDouble(r, "+"))
        (l is PyInt || l is PyBool) && (r is PyInt || r is PyBool) -> PyInt(asBigInt(l, "+").add(asBigInt(r, "+")))
        else -> throw PyRuntimeError("TypeError", "unsupported operand type(s) for +: '${l.typeName}' and '${r.typeName}'")
    }

    private fun binarySub(l: PyValue, r: PyValue): PyValue = when {
        l is PySet && r is PySet -> PySet(l.items.filterTo(LinkedHashSet()) { it !in r.items })
        l is PyFloat || r is PyFloat -> PyFloat(asDouble(l, "-") - asDouble(r, "-"))
        (l is PyInt || l is PyBool) && (r is PyInt || r is PyBool) -> PyInt(asBigInt(l, "-").subtract(asBigInt(r, "-")))
        else -> throw PyRuntimeError("TypeError", "unsupported operand type(s) for -: '${l.typeName}' and '${r.typeName}'")
    }

    internal fun boundedInt(value: PyValue, operation: String): Int =
        asBigInt(value, operation).coerceIn(Int.MIN_VALUE.toBigInteger(), Int.MAX_VALUE.toBigInteger()).toInt()

    private fun repetitions(value: PyValue, length: Int): Int {
        val count = asBigInt(value, "*")
        if (count.signum() <= 0 || length == 0) return 0
        val total = count * length.toBigInteger()
        if (total.bitLength() > 31) throw PyRuntimeError("OverflowError", "repeated sequence too large")
        checkAllocation(total.toLong(), 16)
        return count.toInt()
    }

    private fun binaryMul(l: PyValue, r: PyValue): PyValue = when {
        l is PyStr && (r is PyInt || r is PyBool) -> PyStr(l.value.repeat(repetitions(r, l.value.length)))
        (l is PyInt || l is PyBool) && r is PyStr -> PyStr(r.value.repeat(repetitions(l, r.value.length)))
        l is PyList && (r is PyInt || r is PyBool) -> {
            val n = repetitions(r, l.items.size)
            val out = mutableListOf<PyValue>()
            repeat(n) { out.addAll(l.items) }
            PyList(out)
        }
        l is PyTuple && (r is PyInt || r is PyBool) -> {
            val n = repetitions(r, l.items.size)
            val out = mutableListOf<PyValue>()
            repeat(n) { out.addAll(l.items) }
            PyTuple(out)
        }
        l is PyFloat || r is PyFloat -> PyFloat(asDouble(l, "*") * asDouble(r, "*"))
        (l is PyInt || l is PyBool) && (r is PyInt || r is PyBool) -> PyInt(asBigInt(l, "*").multiply(asBigInt(r, "*")))
        else -> throw PyRuntimeError("TypeError", "unsupported operand type(s) for *: '${l.typeName}' and '${r.typeName}'")
    }

    private fun binaryTrueDiv(l: PyValue, r: PyValue, line: Int): PyValue {
        val b = asDouble(r, "/")
        if (b == 0.0) throw PyRuntimeError("ZeroDivisionError", "division by zero", line)
        return PyFloat(asDouble(l, "/") / b)
    }

    private fun floatFloorDiv(a: Double, b: Double): Double {
        val remainder = a % b
        var quotient = (a - remainder) / b
        if (remainder != 0.0 && (remainder < 0) != (b < 0)) quotient -= 1.0
        val whole = floor(quotient)
        return when {
            quotient == 0.0 -> Math.copySign(0.0, a / b)
            quotient - whole > 0.5 -> whole + 1
            else -> whole
        }
    }

    fun binaryFloorDiv(l: PyValue, r: PyValue, line: Int = 0): PyValue {
        if (l is PyFloat || r is PyFloat) {
            val b = asDouble(r, "//")
            if (b == 0.0) throw PyRuntimeError("ZeroDivisionError", "float floor division by zero", line)
            return PyFloat(floatFloorDiv(asDouble(l, "//"), b))
        }
        val bi = asBigInt(l, "//")
        val ri = asBigInt(r, "//")
        if (ri == BigInteger.ZERO) throw PyRuntimeError("ZeroDivisionError", "integer division or modulo by zero", line)
        var q = bi.divide(ri)
        val rem = bi.remainder(ri)
        if (rem != BigInteger.ZERO && (rem.signum() != ri.signum())) q = q.subtract(BigInteger.ONE)
        return PyInt(q)
    }

    suspend fun binaryMod(l: PyValue, r: PyValue, line: Int = 0): PyValue {
        if (l is PyStr) {
            val args = if (r is PyTuple) r.items else listOf(r)
            var idx = 0
            val sb = StringBuilder()
            var i = 0
            while (i < l.value.length) {
                if (l.value[i] == '%' && i + 1 < l.value.length) {
                    val next = l.value[i + 1]
                    if (next == '%') { sb.append('%'); i += 2; continue }
                    if (next in charArrayOf('s', 'd', 'f', 'r')) {
                        val v = args.getOrNull(idx++) ?: PyNone
                        sb.append(if (next == 'r') pyRepr(v) else pyStr(v))
                        i += 2; continue
                    }
                }
                sb.append(l.value[i++])
            }
            return PyStr(sb.toString())
        }
        if (l is PyFloat || r is PyFloat) {
            val a = asDouble(l, "%")
            val b = asDouble(r, "%")
            if (b == 0.0) throw PyRuntimeError("ZeroDivisionError", "float modulo", line)
            val m = ((a % b) + b) % b
            return PyFloat(m)
        }
        val a = asBigInt(l, "%")
        val b = asBigInt(r, "%")
        if (b == BigInteger.ZERO) throw PyRuntimeError("ZeroDivisionError", "integer modulo by zero", line)
        var m = a.remainder(b)
        if (m != BigInteger.ZERO && m.signum() != b.signum()) m = m.add(b)
        return PyInt(m)
    }

    fun binaryPow(l: PyValue, r: PyValue): PyValue {
        if ((l is PyInt || l is PyBool) && (r is PyInt || r is PyBool)) {
            val exp = asBigInt(r, "**")
            if (exp.signum() >= 0) {
                val base = asBigInt(l, "**")
                if (exp.signum() == 0) return PyInt(1)
                if (base.abs() <= BigInteger.ONE) return PyInt(if (exp.testBit(0)) base else base.abs())
                val bits = exp * base.abs().bitLength().toBigInteger()
                if (bits.bitLength() > 31) throw PyRuntimeError("OverflowError", "integer result too large")
                checkAllocation((bits.toLong() + 7) / 8, 1)
                return PyInt(base.pow(exp.toInt()))
            }
        }
        return PyFloat(asDouble(l, "**").pow(asDouble(r, "**")))
    }

    private suspend fun evalSingleCompare(op: CompareOp, l: PyValue, r: PyValue, line: Int): Boolean {
        return when (op) {
            CompareOp.EQ -> {
                if (l is PyInstance) {
                    l.pyClass.lookupAttr("__eq__")?.let { return callMethod(l, it, listOf(r), emptyMap(), line).isTruthy() }
                }
                l.pyEquals(r)
            }
            CompareOp.NE -> !evalSingleCompare(CompareOp.EQ, l, r, line)
            CompareOp.LT, CompareOp.LE, CompareOp.GT, CompareOp.GE -> ordered(op, l, r)
            CompareOp.IS -> l === r || (l is PyNone && r is PyNone) || (l is PyBool && r is PyBool && l.value == r.value)
            CompareOp.IS_NOT -> !evalSingleCompare(CompareOp.IS, l, r, line)
            CompareOp.IN -> containsValue(r, l, line)
            CompareOp.NOT_IN -> !containsValue(r, l, line)
        }
    }

    private suspend fun containsValue(container: PyValue, item: PyValue, line: Int): Boolean = when (container) {
        is PyStr -> {
            val sub = (item as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "'in <string>' requires string as left operand", line)
            container.value.contains(sub)
        }
        is PyGenerator, is PyFileHandle -> anyItem(container) { evalSingleCompare(CompareOp.EQ, it, item, line) }
        is PyList -> container.items.any { it.pyEquals(item) }
        is PyTuple -> container.items.any { it.pyEquals(item) }
        is PyDict -> container.entries.containsKey(PyKey(item))
        is PySet -> container.items.contains(PyKey(item))
        is PyRange -> {
            val v = (item as? PyInt)?.value ?: return false
            val delta = v - container.start
            delta.remainder(container.step) == BigInteger.ZERO && delta / container.step >= BigInteger.ZERO &&
                delta / container.step < container.count
        }
        else -> throw PyRuntimeError("TypeError", "argument of type '${container.typeName}' is not iterable", line)
    }

    private fun ordered(op: CompareOp, a: PyValue, b: PyValue): Boolean {
        if ((a is PyFloat && a.value.isNaN()) || (b is PyFloat && b.value.isNaN())) return false
        val cmp = compareValues(a, b)
        return when (op) {
            CompareOp.LT -> cmp < 0
            CompareOp.LE -> cmp <= 0
            CompareOp.GT -> cmp > 0
            CompareOp.GE -> cmp >= 0
            else -> error("Expected ordering operator")
        }
    }

    private fun compareIntegerToFloat(integer: PyValue, number: Double): Int = when {
        number.isNaN() -> 0
        number.isInfinite() -> if (number > 0) -1 else 1
        // BigDecimal(Double) preserves the exact binary value, even above 2^53.
        else -> asBigInt(integer, "<").toBigDecimal().compareTo(java.math.BigDecimal(number))
    }

    fun compareValues(a: PyValue, b: PyValue): Int = when {
        (a is PyInt || a is PyBool) && (b is PyInt || b is PyBool) -> asBigInt(a, "<").compareTo(asBigInt(b, "<"))
        a is PyFloat && b is PyFloat -> when {
            a.value < b.value -> -1
            a.value > b.value -> 1
            else -> 0
        }
        a is PyFloat && (b is PyInt || b is PyBool) -> -compareIntegerToFloat(b, a.value)
        b is PyFloat && (a is PyInt || a is PyBool) -> compareIntegerToFloat(a, b.value)
        a is PyStr && b is PyStr -> a.value.compareTo(b.value)
        a is PyTuple && b is PyTuple -> {
            val min = minOf(a.items.size, b.items.size)
            var res = 0
            for (i in 0 until min) {
                val c = compareValues(a.items[i], b.items[i])
                if (c != 0) { res = c; break }
            }
            if (res != 0) res else a.items.size.compareTo(b.items.size)
        }
        a is PyList && b is PyList -> {
            val min = minOf(a.items.size, b.items.size)
            var res = 0
            for (i in 0 until min) {
                val c = compareValues(a.items[i], b.items[i])
                if (c != 0) { res = c; break }
            }
            if (res != 0) res else a.items.size.compareTo(b.items.size)
        }
        else -> throw PyRuntimeError("TypeError", "'<' not supported between instances of '${a.typeName}' and '${b.typeName}'")
    }

    suspend fun pyStr(v: PyValue): String {
        if (v is PyInstance) {
            v.pyClass.lookupAttr("__str__")?.let { fn ->
                return callMethod(v, fn, emptyList(), emptyMap(), 0).toPyString()
            }
            v.pyClass.lookupAttr("__repr__")?.let { fn ->
                return callMethod(v, fn, emptyList(), emptyMap(), 0).toPyString()
            }
        }
        return v.toPyString()
    }

    suspend fun pyRepr(v: PyValue): String {
        if (v is PyInstance) {
            v.pyClass.lookupAttr("__repr__")?.let { fn ->
                return callMethod(v, fn, emptyList(), emptyMap(), 0).toPyString()
            }
        }
        return v.toPyRepr()
    }

    private suspend fun evalScalarCompare(op: CompareOp, l: PyValue, r: PyValue, line: Int): Boolean {
        return when (op) {
            CompareOp.EQ -> l.pyEquals(r)
            CompareOp.NE -> !l.pyEquals(r)
            CompareOp.LT, CompareOp.LE, CompareOp.GT, CompareOp.GE -> ordered(op, l, r)
            else -> evalSingleCompare(op, l, r, line)
        }
    }

    private fun evalNdArraySubscript(arr: PyNdArray, idxVal: PyValue, line: Int): PyValue {
        if (arr.ndim == 1 && idxVal is PyInt) return arr.toPyElement(arr.data[normalizeIndex(idxVal, arr.size, line)])
        return selection(arr, idxVal, line).read(arr)
    }

    internal fun sliceIndicesForLength(slice: PySlice, length: Int, line: Int): List<Int> {
        val step = slice.step ?: 1L
        if (step == 0L) throw PyRuntimeError("ValueError", "slice step cannot be zero", line)
        val low = if (step > 0) 0L else -1L
        val high = length + low
        fun bound(raw: Long) = (if (raw < 0) length + raw else raw).coerceIn(low, high)
        var i = slice.start?.let(::bound) ?: if (step > 0) low else high
        val stop = slice.stop?.let(::bound) ?: if (step > 0) high else low
        val stride = step.coerceIn(-length.toLong(), length.toLong())
        return buildList {
            while (if (step > 0) i < stop else i > stop) {
                add(i.toInt())
                i += stride
            }
        }
    }

    private fun assignNdArraySubscript(arr: PyNdArray, idxVal: PyValue, value: PyValue, line: Int) {
        selection(arr, idxVal, line).write(this, arr, value)
    }

    private fun maskPositions(labels: List<PyValue>, mask: PySeries, line: Int): List<Int> {
        if (labels.size == mask.index.size && labels.indices.all { labels[it].pyEquals(mask.index[it]) })
            return labels.indices.filter { mask.values[it].isTruthy() }
        val byLabel = mask.index.indices.associate { PyKey(mask.index[it]) to mask.values[it] }
        if (byLabel.size != mask.index.size) throw PyRuntimeError("ValueError", "ambiguous mask labels", line)
        return labels.indices.filter { byLabel[PyKey(labels[it])]?.isTruthy()
            ?: throw PyRuntimeError("ValueError", "unaligned boolean mask", line) }
    }

    private fun seriesPositions(series: PySeries, key: PyValue, line: Int): List<Int> {
        if (key is PySeries) return maskPositions(series.index, key, line)
        return series.index.indices.filter { series.index[it].pyEquals(key) }
            .ifEmpty { throw PyRuntimeError("KeyError", key.toPyRepr(), line) }
    }

    private fun evalSeriesSubscript(s: PySeries, idxVal: PyValue, line: Int): PyValue {
        val positions = seriesPositions(s, idxVal, line)
        if (idxVal !is PySeries && positions.size == 1) return s.values[positions.first()]
        return PySeries(s.name, positions.map { s.values[it] }.toMutableList(), positions.map { s.index[it] })
    }

    private fun evalDataFrameSubscript(df: PyDataFrame, idxVal: PyValue, line: Int): PyValue {
        return when (idxVal) {
            is PyStr -> {
                val col = df.data[idxVal.value] ?: throw PyRuntimeError("KeyError", idxVal.value, line)
                PySeries(idxVal.value, col.toMutableList(), df.index)
            }
            is PyList, is PyTuple -> {
                val cols = toIterable(idxVal).map { (it as? PyStr)?.value ?: it.toPyString() }
                val outData = LinkedHashMap<String, MutableList<PyValue>>()
                for (c in cols) {
                    outData[c] = (df.data[c] ?: throw PyRuntimeError("KeyError", c, line)).toMutableList()
                }
                PyDataFrame(cols.toMutableList(), outData, df.index.toList())
            }
            is PySeries -> {
                val keep = maskPositions(df.index, idxVal, line)
                PyPandasModule.reorderDataFrame(df, keep)
            }
            is PyNdArray -> {
                val keep = (0 until minOf(df.rowCount, idxVal.size)).filter { idxVal.data[it] != 0.0 }
                PyPandasModule.reorderDataFrame(df, keep)
            }
            else -> throw PyRuntimeError("KeyError", idxVal.toPyRepr(), line)
        }
    }

    private fun assignDataFrameCol(df: PyDataFrame, idxVal: PyValue, value: PyValue, line: Int) {
        val colName = (idxVal as? PyStr)?.value ?: throw PyRuntimeError("TypeError", "DataFrame column key must be str", line)
        val rows = df.rowCount
        val newCol: MutableList<PyValue> = when (value) {
            is PySeries -> value.values.toMutableList()
            is PyNdArray -> value.data.map { PyFloat(it) }.toMutableList()
            is PyList, is PyTuple, is PyRange -> toIterable(value).toMutableList()
            else -> MutableList(rows.coerceAtLeast(1)) { value }
        }
        if (rows > 0 && newCol.size != rows) {
            throw PyRuntimeError("ValueError", "Length of values (${newCol.size}) does not match length of index ($rows)", line)
        }
        if (colName !in df.columns) df.columns.add(colName)
        df.data[colName] = newCol
    }

    suspend fun pyLen(v: PyValue): Int = when (v) {
        is PyStr -> v.length
        is PyList -> v.items.size
        is PyTuple -> v.items.size
        is PyDict -> v.entries.size
        is PySet -> v.items.size
        is Spectrum -> v.real.size
        is TableObjectArray -> v.items.size
        is PyNdArray -> v.shape.firstOrNull() ?: 0
        is PySeries -> v.values.size
        is PyDataFrame -> v.rowCount
        is PyInstance -> {
            val lenFn = v.pyClass.lookupAttr("__len__")
                ?: throw PyRuntimeError("TypeError", "object of type '${v.typeName}' has no len()")
            asLong(callMethod(v, lenFn, emptyList(), emptyMap(), 0), "len").toInt()
        }
        else -> throw PyRuntimeError("TypeError", "object of type '${v.typeName}' has no len()")
    }

    internal suspend fun anyItem(value: PyValue, predicate: suspend (PyValue) -> Boolean): Boolean {
        val next = iteratorFor(value)
        while (true) {
            currentCoroutineContext().ensureActive()
            if (predicate(next() ?: return false)) return true
        }
    }

    internal fun iteratorFor(value: PyValue): suspend () -> PyValue? {
        if (value is PyGenerator) return value::next
        if (value is PyFileHandle) return { value.readLine().takeIf { it.isNotEmpty() }?.let(::PyStr) }
        val iterator = if (value is PyRange) value.toSequence().map { PyInt(it) }.iterator()
            else toIterable(value).iterator()
        return { if (iterator.hasNext()) iterator.next() else null }
    }

    suspend fun collectItems(value: PyValue): List<PyValue> {
        if (value !is PyGenerator && value !is PyRange) return toIterable(value)
        if (value is PyRange) {
            if (value.count.bitLength() > 31) throw PyRuntimeError("MemoryError", "range too large to materialize")
            checkAllocation(value.count.toLong(), 96)
        }
        val next = iteratorFor(value)
        return buildList {
            while (true) {
                currentCoroutineContext().ensureActive()
                val item = next() ?: break
                if (size % 4096 == 0) checkAllocation(4096, 96)
                add(item)
            }
        }
    }

    fun toIterable(v: PyValue): List<PyValue> = when (v) {
        is PyList -> v.items.toList()
        is PyTuple -> v.items
        is PyStr -> v.characters().map(::PyStr)
        is PyDict -> v.entries.keys.map { it.value }
        is PySet -> v.items.map { it.value }
        is PyRange -> {
            if (v.count.bitLength() > 31) throw PyRuntimeError("MemoryError", "range too large to materialize")
            checkAllocation(v.count.toLong(), 96)
            v.toSequence().map { PyInt(it) }.toList()
        }
        is PyFileHandle -> v.readLines().map { PyStr(it) }
        is Spectrum -> v.real.indices.map(v::scalar)
        is TableObjectArray -> v.items
        is PyNdArray -> if (v.ndim <= 1) {
            v.data.map { v.toPyElement(it) }
        } else {
            val rows = v.shape[0]
            val width = if (rows == 0) 0 else v.size / rows
            (0 until rows).map { r -> PyNdArray(v.shape.copyOfRange(1, v.ndim),
                v.data.copyOfRange(r * width, (r + 1) * width), v.isBoolMask, v.dtype) }
        }
        is PySeries -> v.values.toList()
        is PyDataFrame -> v.columns.map { PyStr(it) }
        else -> throw PyRuntimeError("TypeError", "'${v.typeName}' object is not iterable")
    }

    fun asLong(v: PyValue, ctx: String): Long = when (v) {
        is PyInt -> v.toLong()
        is PyBool -> if (v.value) 1L else 0L
        else -> throw PyRuntimeError("TypeError", "$ctx: expected int, got '${v.typeName}'")
    }

    fun asBigInt(v: PyValue, ctx: String): BigInteger = when (v) {
        is PyInt -> v.value
        is PyBool -> if (v.value) BigInteger.ONE else BigInteger.ZERO
        else -> throw PyRuntimeError("TypeError", "$ctx: expected int, got '${v.typeName}'")
    }

    fun asDouble(v: PyValue, ctx: String): Double = when (v) {
        is PyFloat -> v.value
        is PyInt -> v.toDouble()
        is PyBool -> if (v.value) 1.0 else 0.0
        else -> throw PyRuntimeError("TypeError", "$ctx: expected number, got '${v.typeName}'")
    }

    companion object {

        private val TITLE_SPLIT_REGEX = Regex("(?<=\\s)|(?=\\s)")
    }
}
