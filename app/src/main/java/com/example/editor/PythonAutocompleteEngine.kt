package com.example.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

enum class CompletionKind(val badge: String) {
    KEYWORD("kw"),
    BUILTIN("fn"),
    SNIPPET("snip"),
    MODULE("mod"),
    CLASS("cls"),
    FUNCTION("def"),
    VARIABLE("var"),
    METHOD("meth")
}

data class CompletionSuggestion(
    val label: String,
    val insertText: String,
    val cursorBackOffset: Int = 0,
    val kind: CompletionKind,
    val detail: String = ""
)

object PythonAutocompleteEngine {

    private fun functions(vararg names: String) = names.map {
        CompletionSuggestion(it, "$it()", 1, CompletionKind.FUNCTION, "(...)")
    }

    private val scientificMembers = listOf("linalg", "fft").map {
        CompletionSuggestion(it, it, 0, CompletionKind.MODULE, "numpy.$it")
    } + functions("meshgrid", "angle", "real", "imag", "conj", "dtype", "polyval", "polyadd", "polysub", "polymul", "polyder", "polyint")
    private val tableMembers = functions("read_json", "read_excel", "date_range", "to_datetime", "merge", "pivot", "pivot_table") +
        CompletionSuggestion("MultiIndex", "MultiIndex", 0, CompletionKind.CLASS, "hierarchical index")

    private val MODULE_MEMBERS: Map<String, List<CompletionSuggestion>> = mapOf(
        "math" to listOf(
            CompletionSuggestion("sqrt", "sqrt()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("pi", "pi", 0, CompletionKind.VARIABLE, "3.14159..."),
            CompletionSuggestion("e", "e", 0, CompletionKind.VARIABLE, "2.71828..."),
            CompletionSuggestion("tau", "tau", 0, CompletionKind.VARIABLE, "6.28318..."),
            CompletionSuggestion("sin", "sin()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("cos", "cos()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("tan", "tan()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("floor", "floor()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("ceil", "ceil()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("log", "log()", 1, CompletionKind.FUNCTION, "(x, base)"),
            CompletionSuggestion("pow", "pow()", 1, CompletionKind.FUNCTION, "(x, y)"),
            CompletionSuggestion("factorial", "factorial()", 1, CompletionKind.FUNCTION, "(n)"),
            CompletionSuggestion("gcd", "gcd()", 1, CompletionKind.FUNCTION, "(*ints)"),
            CompletionSuggestion("degrees", "degrees()", 1, CompletionKind.FUNCTION, "(rad)"),
            CompletionSuggestion("radians", "radians()", 1, CompletionKind.FUNCTION, "(deg)")
        ),
        "random" to listOf(
            CompletionSuggestion("randint", "randint()", 1, CompletionKind.FUNCTION, "(a, b)"),
            CompletionSuggestion("random", "random()", 0, CompletionKind.FUNCTION, "() -> [0,1)"),
            CompletionSuggestion("choice", "choice()", 1, CompletionKind.FUNCTION, "(seq)"),
            CompletionSuggestion("shuffle", "shuffle()", 1, CompletionKind.FUNCTION, "(list)"),
            CompletionSuggestion("sample", "sample()", 1, CompletionKind.FUNCTION, "(pop, k)"),
            CompletionSuggestion("uniform", "uniform()", 1, CompletionKind.FUNCTION, "(a, b)"),
            CompletionSuggestion("randrange", "randrange()", 1, CompletionKind.FUNCTION, "(start, stop)"),
            CompletionSuggestion("seed", "seed()", 1, CompletionKind.FUNCTION, "(val)")
        ),
        "json" to listOf(
            CompletionSuggestion("dumps", "dumps()", 1, CompletionKind.FUNCTION, "(obj, indent=None)"),
            CompletionSuggestion("loads", "loads()", 1, CompletionKind.FUNCTION, "(s)")
        ),
        "re" to listOf(
            CompletionSuggestion("search", "search()", 1, CompletionKind.FUNCTION, "(pattern, string)"),
            CompletionSuggestion("match", "match()", 1, CompletionKind.FUNCTION, "(pattern, string)"),
            CompletionSuggestion("findall", "findall()", 1, CompletionKind.FUNCTION, "(pattern, string)"),
            CompletionSuggestion("sub", "sub()", 1, CompletionKind.FUNCTION, "(pat, repl, str)"),
            CompletionSuggestion("split", "split()", 1, CompletionKind.FUNCTION, "(pattern, string)")
        ),
        "time" to listOf(
            CompletionSuggestion("time", "time()", 0, CompletionKind.FUNCTION, "() -> float"),
            CompletionSuggestion("sleep", "sleep()", 1, CompletionKind.FUNCTION, "(seconds)"),
            CompletionSuggestion("monotonic", "monotonic()", 0, CompletionKind.FUNCTION, "() -> float"),
            CompletionSuggestion("strftime", "strftime()", 1, CompletionKind.FUNCTION, "(format)")
        ),
        "datetime" to listOf(
            CompletionSuggestion("datetime", "datetime", 0, CompletionKind.CLASS, "datetime.now()"),
            CompletionSuggestion("now", "now()", 0, CompletionKind.FUNCTION, "() -> datetime"),
            CompletionSuggestion("today", "today()", 0, CompletionKind.FUNCTION, "() -> date"),
            CompletionSuggestion("strftime", "strftime()", 1, CompletionKind.METHOD, "(fmt)")
        ),
        "os" to listOf(
            CompletionSuggestion("listdir", "listdir()", 1, CompletionKind.FUNCTION, "(path='.')"),
            CompletionSuggestion("getcwd", "getcwd()", 0, CompletionKind.FUNCTION, "() -> str"),
            CompletionSuggestion("path", "path", 0, CompletionKind.MODULE, "os.path"),
            CompletionSuggestion("mkdir", "mkdir()", 1, CompletionKind.FUNCTION, "(path)"),
            CompletionSuggestion("remove", "remove()", 1, CompletionKind.FUNCTION, "(path)")
        ),
        "path" to listOf(
            CompletionSuggestion("join", "join()", 1, CompletionKind.FUNCTION, "(*paths)"),
            CompletionSuggestion("exists", "exists()", 1, CompletionKind.FUNCTION, "(path)"),
            CompletionSuggestion("isfile", "isfile()", 1, CompletionKind.FUNCTION, "(path)"),
            CompletionSuggestion("isdir", "isdir()", 1, CompletionKind.FUNCTION, "(path)"),
            CompletionSuggestion("basename", "basename()", 1, CompletionKind.FUNCTION, "(path)"),
            CompletionSuggestion("dirname", "dirname()", 1, CompletionKind.FUNCTION, "(path)")
        ),
        "collections" to listOf(
            CompletionSuggestion("Counter", "Counter()", 1, CompletionKind.CLASS, "(iterable)"),
            CompletionSuggestion("defaultdict", "defaultdict()", 1, CompletionKind.CLASS, "(factory)")
        ),
        "itertools" to listOf(
            CompletionSuggestion("chain", "chain()", 1, CompletionKind.FUNCTION, "(*iterables)"),
            CompletionSuggestion("combinations", "combinations()", 1, CompletionKind.FUNCTION, "(it, r)"),
            CompletionSuggestion("permutations", "permutations()", 1, CompletionKind.FUNCTION, "(it, r)"),
            CompletionSuggestion("product", "product()", 1, CompletionKind.FUNCTION, "(*iterables)"),
            CompletionSuggestion("accumulate", "accumulate()", 1, CompletionKind.FUNCTION, "(iterable)")
        ),
        "statistics" to listOf(
            CompletionSuggestion("mean", "mean()", 1, CompletionKind.FUNCTION, "(data)"),
            CompletionSuggestion("median", "median()", 1, CompletionKind.FUNCTION, "(data)"),
            CompletionSuggestion("stdev", "stdev()", 1, CompletionKind.FUNCTION, "(data)"),
            CompletionSuggestion("pstdev", "pstdev()", 1, CompletionKind.FUNCTION, "(data)")
        ),
        "functools" to listOf(
            CompletionSuggestion("reduce", "reduce()", 1, CompletionKind.FUNCTION, "(fn, iterable)")
        ),
        "sys" to listOf(
            CompletionSuggestion("version", "version", 0, CompletionKind.VARIABLE, "str"),
            CompletionSuggestion("platform", "platform", 0, CompletionKind.VARIABLE, "str"),
            CompletionSuggestion("argv", "argv", 0, CompletionKind.VARIABLE, "list"),
            CompletionSuggestion("exit", "exit()", 1, CompletionKind.FUNCTION, "(code=0)")
        ),
        "linalg" to functions("solve", "inv", "det", "eig", "eigh", "eigvals", "eigvalsh", "norm"),
        "fft" to functions("fft", "ifft", "rfft", "irfft", "fftfreq", "rfftfreq"),
        "np" to scientificMembers + listOf(
            CompletionSuggestion("array", "array()", 1, CompletionKind.FUNCTION, "(data)"),
            CompletionSuggestion("arange", "arange()", 1, CompletionKind.FUNCTION, "(start, stop, step)"),
            CompletionSuggestion("linspace", "linspace()", 1, CompletionKind.FUNCTION, "(start, stop, num)"),
            CompletionSuggestion("zeros", "zeros()", 1, CompletionKind.FUNCTION, "(shape)"),
            CompletionSuggestion("ones", "ones()", 1, CompletionKind.FUNCTION, "(shape)"),
            CompletionSuggestion("sin", "sin()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("cos", "cos()", 1, CompletionKind.FUNCTION, "(x)"),
            CompletionSuggestion("mean", "mean()", 1, CompletionKind.FUNCTION, "(a)"),
            CompletionSuggestion("std", "std()", 1, CompletionKind.FUNCTION, "(a)"),
            CompletionSuggestion("sum", "sum()", 1, CompletionKind.FUNCTION, "(a)"),
            CompletionSuggestion("dot", "dot()", 1, CompletionKind.FUNCTION, "(a, b)"),
            CompletionSuggestion("reshape", "reshape()", 1, CompletionKind.FUNCTION, "(a, shape)"),
            CompletionSuggestion("random", "random", 0, CompletionKind.MODULE, "np.random")
        ),
        "numpy" to scientificMembers + listOf(
            CompletionSuggestion("array", "array()", 1, CompletionKind.FUNCTION, "(data)"),
            CompletionSuggestion("arange", "arange()", 1, CompletionKind.FUNCTION, "(start, stop, step)"),
            CompletionSuggestion("linspace", "linspace()", 1, CompletionKind.FUNCTION, "(start, stop, num)"),
            CompletionSuggestion("zeros", "zeros()", 1, CompletionKind.FUNCTION, "(shape)"),
            CompletionSuggestion("ones", "ones()", 1, CompletionKind.FUNCTION, "(shape)"),
            CompletionSuggestion("mean", "mean()", 1, CompletionKind.FUNCTION, "(a)"),
            CompletionSuggestion("std", "std()", 1, CompletionKind.FUNCTION, "(a)")
        ),
        "plt" to functions("subplot", "subplots", "suptitle", "cla", "imshow", "contour", "boxplot", "violinplot", "fill_between") + listOf(
            CompletionSuggestion("plot", "plot()", 1, CompletionKind.FUNCTION, "(x, y, label=...)"),
            CompletionSuggestion("scatter", "scatter()", 1, CompletionKind.FUNCTION, "(x, y, label=...)"),
            CompletionSuggestion("bar", "bar()", 1, CompletionKind.FUNCTION, "(x, height)"),
            CompletionSuggestion("barh", "barh()", 1, CompletionKind.FUNCTION, "(y, width)"),
            CompletionSuggestion("hist", "hist()", 1, CompletionKind.FUNCTION, "(x, bins=10)"),
            CompletionSuggestion("pie", "pie()", 1, CompletionKind.FUNCTION, "(values, labels=...)"),
            CompletionSuggestion("title", "title()", 1, CompletionKind.FUNCTION, "(label)"),
            CompletionSuggestion("xlabel", "xlabel()", 1, CompletionKind.FUNCTION, "(label)"),
            CompletionSuggestion("ylabel", "ylabel()", 1, CompletionKind.FUNCTION, "(label)"),
            CompletionSuggestion("xlim", "xlim()", 1, CompletionKind.FUNCTION, "(left, right)"),
            CompletionSuggestion("ylim", "ylim()", 1, CompletionKind.FUNCTION, "(bottom, top)"),
            CompletionSuggestion("grid", "grid(True)", 0, CompletionKind.FUNCTION, "(visible=True)"),
            CompletionSuggestion("legend", "legend()", 0, CompletionKind.FUNCTION, "()"),
            CompletionSuggestion("figure", "figure()", 0, CompletionKind.FUNCTION, "()"),
            CompletionSuggestion("savefig", "savefig()", 1, CompletionKind.FUNCTION, "(filename)"),
            CompletionSuggestion("show", "show()", 0, CompletionKind.FUNCTION, "()")
        ),
        "matplotlib" to listOf(
            CompletionSuggestion("pyplot", "pyplot", 0, CompletionKind.MODULE, "matplotlib.pyplot")
        ),
        "pd" to tableMembers + listOf(
            CompletionSuggestion("DataFrame", "DataFrame()", 1, CompletionKind.CLASS, "(data)"),
            CompletionSuggestion("Series", "Series()", 1, CompletionKind.CLASS, "(data)"),
            CompletionSuggestion("read_csv", "read_csv()", 1, CompletionKind.FUNCTION, "(filepath)")
        ),
        "pandas" to tableMembers + listOf(
            CompletionSuggestion("DataFrame", "DataFrame()", 1, CompletionKind.CLASS, "(data)"),
            CompletionSuggestion("Series", "Series()", 1, CompletionKind.CLASS, "(data)"),
            CompletionSuggestion("read_csv", "read_csv()", 1, CompletionKind.FUNCTION, "(filepath)")
        )
    )

    private val COMMON_METHODS: List<CompletionSuggestion> = listOf(
        // List
        CompletionSuggestion("append", "append()", 1, CompletionKind.METHOD, "list.append(x)"),
        CompletionSuggestion("extend", "extend()", 1, CompletionKind.METHOD, "list.extend(iter)"),
        CompletionSuggestion("insert", "insert()", 1, CompletionKind.METHOD, "list.insert(i, x)"),
        CompletionSuggestion("pop", "pop()", 1, CompletionKind.METHOD, "([index])"),
        CompletionSuggestion("remove", "remove()", 1, CompletionKind.METHOD, "(x)"),
        CompletionSuggestion("sort", "sort()", 0, CompletionKind.METHOD, "(key=None, reverse=False)"),
        CompletionSuggestion("reverse", "reverse()", 0, CompletionKind.METHOD, "list.reverse()"),
        CompletionSuggestion("copy", "copy()", 0, CompletionKind.METHOD, "shallow copy"),
        CompletionSuggestion("clear", "clear()", 0, CompletionKind.METHOD, "remove all"),
        // String
        CompletionSuggestion("split", "split()", 1, CompletionKind.METHOD, "(sep=None)"),
        CompletionSuggestion("join", "join()", 1, CompletionKind.METHOD, "(iterable)"),
        CompletionSuggestion("strip", "strip()", 0, CompletionKind.METHOD, "([chars])"),
        CompletionSuggestion("replace", "replace()", 1, CompletionKind.METHOD, "(old, new)"),
        CompletionSuggestion("upper", "upper()", 0, CompletionKind.METHOD, "str.upper()"),
        CompletionSuggestion("lower", "lower()", 0, CompletionKind.METHOD, "str.lower()"),
        CompletionSuggestion("title", "title()", 0, CompletionKind.METHOD, "str.title()"),
        CompletionSuggestion("startswith", "startswith()", 1, CompletionKind.METHOD, "(prefix)"),
        CompletionSuggestion("endswith", "endswith()", 1, CompletionKind.METHOD, "(suffix)"),
        CompletionSuggestion("find", "find()", 1, CompletionKind.METHOD, "(sub)"),
        CompletionSuggestion("format", "format()", 1, CompletionKind.METHOD, "(*args)"),
        CompletionSuggestion("isdigit", "isdigit()", 0, CompletionKind.METHOD, "-> bool"),
        CompletionSuggestion("isalpha", "isalpha()", 0, CompletionKind.METHOD, "-> bool"),
        // Dict
        CompletionSuggestion("keys", "keys()", 0, CompletionKind.METHOD, "dict keys"),
        CompletionSuggestion("values", "values()", 0, CompletionKind.METHOD, "dict values"),
        CompletionSuggestion("items", "items()", 0, CompletionKind.METHOD, "(k, v) pairs"),
        CompletionSuggestion("get", "get()", 1, CompletionKind.METHOD, "(key, default=None)"),
        CompletionSuggestion("update", "update()", 1, CompletionKind.METHOD, "(other)"),
        // Set / File
        CompletionSuggestion("add", "add()", 1, CompletionKind.METHOD, "set.add(elem)"),
        CompletionSuggestion("read", "read()", 0, CompletionKind.METHOD, "file.read()"),
        CompletionSuggestion("readlines", "readlines()", 0, CompletionKind.METHOD, "file.readlines()"),
        CompletionSuggestion("write", "write()", 1, CompletionKind.METHOD, "(text)"),
        CompletionSuggestion("close", "close()", 0, CompletionKind.METHOD, "file.close()")
    )

    private val GLOBAL_CATALOG: List<CompletionSuggestion> = listOf(
        // Snippets & keywords
        CompletionSuggestion("def", "def name():\n    ", 4, CompletionKind.SNIPPET, "function"),
        CompletionSuggestion("class", "class Name:\n    def __init__(self):\n        ", 0, CompletionKind.SNIPPET, "class template"),
        CompletionSuggestion("if", "if :", 1, CompletionKind.KEYWORD, "conditional"),
        CompletionSuggestion("elif", "elif :", 1, CompletionKind.KEYWORD, "else-if"),
        CompletionSuggestion("else", "else:\n    ", 0, CompletionKind.KEYWORD, "branch"),
        CompletionSuggestion("for", "for item in :", 1, CompletionKind.KEYWORD, "loop"),
        CompletionSuggestion("while", "while :", 1, CompletionKind.KEYWORD, "loop"),
        CompletionSuggestion("try", "try:\n    \nexcept Exception as e:\n    print(e)", 36, CompletionKind.SNIPPET, "try/except"),
        CompletionSuggestion("with", "with open() as f:\n    ", 12, CompletionKind.SNIPPET, "context mgr"),
        CompletionSuggestion("import", "import ", 0, CompletionKind.KEYWORD, "module"),
        CompletionSuggestion("from", "from  import ", 8, CompletionKind.KEYWORD, "from import"),
        CompletionSuggestion("return", "return ", 0, CompletionKind.KEYWORD, "keyword"),
        CompletionSuggestion("lambda", "lambda x: ", 0, CompletionKind.KEYWORD, "anon func"),
        CompletionSuggestion("True", "True", 0, CompletionKind.KEYWORD, "bool"),
        CompletionSuggestion("False", "False", 0, CompletionKind.KEYWORD, "bool"),
        CompletionSuggestion("None", "None", 0, CompletionKind.KEYWORD, "null"),
        CompletionSuggestion("async", "async ", 0, CompletionKind.KEYWORD, "keyword"),
        CompletionSuggestion("assert", "assert ", 0, CompletionKind.KEYWORD, "check"),
        CompletionSuggestion("raise", "raise ", 0, CompletionKind.KEYWORD, "exception"),
        CompletionSuggestion("break", "break", 0, CompletionKind.KEYWORD, "loop"),
        CompletionSuggestion("continue", "continue", 0, CompletionKind.KEYWORD, "loop"),
        CompletionSuggestion("pass", "pass", 0, CompletionKind.KEYWORD, "noop"),
        // Builtins
        CompletionSuggestion("print", "print()", 1, CompletionKind.BUILTIN, "(*args, sep=' ')"),
        CompletionSuggestion("input", "input()", 1, CompletionKind.BUILTIN, "(prompt='')"),
        CompletionSuggestion("len", "len()", 1, CompletionKind.BUILTIN, "(obj) -> int"),
        CompletionSuggestion("range", "range()", 1, CompletionKind.BUILTIN, "(start, stop, step)"),
        CompletionSuggestion("enumerate", "enumerate()", 1, CompletionKind.BUILTIN, "(iterable, start=0)"),
        CompletionSuggestion("zip", "zip()", 1, CompletionKind.BUILTIN, "(*iterables)"),
        CompletionSuggestion("sorted", "sorted()", 1, CompletionKind.BUILTIN, "(iterable, reverse=False)"),
        CompletionSuggestion("reversed", "reversed()", 1, CompletionKind.BUILTIN, "(seq)"),
        CompletionSuggestion("sum", "sum()", 1, CompletionKind.BUILTIN, "(iterable)"),
        CompletionSuggestion("min", "min()", 1, CompletionKind.BUILTIN, "(*args)"),
        CompletionSuggestion("max", "max()", 1, CompletionKind.BUILTIN, "(*args)"),
        CompletionSuggestion("abs", "abs()", 1, CompletionKind.BUILTIN, "(x)"),
        CompletionSuggestion("round", "round()", 1, CompletionKind.BUILTIN, "(number, ndigits)"),
        CompletionSuggestion("int", "int()", 1, CompletionKind.BUILTIN, "(x)"),
        CompletionSuggestion("float", "float()", 1, CompletionKind.BUILTIN, "(x)"),
        CompletionSuggestion("str", "str()", 1, CompletionKind.BUILTIN, "(obj)"),
        CompletionSuggestion("bool", "bool()", 1, CompletionKind.BUILTIN, "(x)"),
        CompletionSuggestion("list", "list()", 1, CompletionKind.BUILTIN, "(iterable)"),
        CompletionSuggestion("dict", "dict()", 1, CompletionKind.BUILTIN, "()"),
        CompletionSuggestion("set", "set()", 1, CompletionKind.BUILTIN, "(iterable)"),
        CompletionSuggestion("tuple", "tuple()", 1, CompletionKind.BUILTIN, "(iterable)"),
        CompletionSuggestion("map", "map()", 1, CompletionKind.BUILTIN, "(func, iterable)"),
        CompletionSuggestion("filter", "filter()", 1, CompletionKind.BUILTIN, "(func, iterable)"),
        CompletionSuggestion("any", "any()", 1, CompletionKind.BUILTIN, "(iterable)"),
        CompletionSuggestion("all", "all()", 1, CompletionKind.BUILTIN, "(iterable)"),
        CompletionSuggestion("isinstance", "isinstance()", 1, CompletionKind.BUILTIN, "(obj, class)"),
        CompletionSuggestion("type", "type()", 1, CompletionKind.BUILTIN, "(obj)"),
        CompletionSuggestion("open", "open()", 1, CompletionKind.BUILTIN, "(file, mode='r')"),
        CompletionSuggestion("format", "format()", 1, CompletionKind.BUILTIN, "(val, spec)"),
        CompletionSuggestion("chr", "chr()", 1, CompletionKind.BUILTIN, "(code)"),
        CompletionSuggestion("ord", "ord()", 1, CompletionKind.BUILTIN, "(char)"),
        CompletionSuggestion("hex", "hex()", 1, CompletionKind.BUILTIN, "(n)"),
        CompletionSuggestion("bin", "bin()", 1, CompletionKind.BUILTIN, "(n)"),
        CompletionSuggestion("super", "super()", 0, CompletionKind.BUILTIN, "parent class"),
        // Standard library module names
        CompletionSuggestion("math", "math", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("random", "random", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("json", "json", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("datetime", "datetime", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("time", "time", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("os", "os", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("re", "re", 0, CompletionKind.MODULE, "regex"),
        CompletionSuggestion("collections", "collections", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("itertools", "itertools", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("statistics", "statistics", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("functools", "functools", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("csv", "csv", 0, CompletionKind.MODULE, "stdlib"),
        CompletionSuggestion("numpy", "numpy", 0, CompletionKind.MODULE, "scientific"),
        CompletionSuggestion("pandas", "pandas", 0, CompletionKind.MODULE, "dataframe"),
        CompletionSuggestion("matplotlib", "matplotlib", 0, CompletionKind.MODULE, "plotting")
    )

    data class AutocompleteResult(
        val replaceStart: Int,
        val replaceEnd: Int,
        val suggestions: List<CompletionSuggestion>
    )

    private val DOT_ACCESS_REGEX = Regex("""([A-Za-z_][A-Za-z0-9_]*)\.([A-Za-z0-9_]*)$""")
    private val WORD_PREFIX_REGEX = Regex("""([A-Za-z_][A-Za-z0-9_]*)$""")
    private val SELF_MEMBER_REGEX = Regex("""self\.([A-Za-z_][A-Za-z0-9_]*)""")
    private val DEF_SYMBOL_REGEX = Regex("""^\s*def\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(([^)]*)\)""", RegexOption.MULTILINE)
    private val CLASS_SYMBOL_REGEX = Regex("""^\s*class\s+([A-Za-z_][A-Za-z0-9_]*)""", RegexOption.MULTILINE)
    private val VAR_ASSIGN_REGEX = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=]+)?=\s*[^=]""", RegexOption.MULTILINE)

    fun suggest(source: String, cursor: Int): AutocompleteResult? {
        if (cursor <= 0 || cursor > source.length) return null
        val prevChar = source[cursor - 1]
        if (!prevChar.isLetterOrDigit() && prevChar != '_' && prevChar != '.') return null
        val lineStart = source.lastIndexOf('\n', cursor - 1) + 1
        val linePrefix = source.substring(lineStart, cursor)

        // Do not autocomplete inside comments
        if (linePrefix.contains('#')) return null

        // Check for dot member access: e.g., math.sq or self.ra or items.ap
        val dotMatch = DOT_ACCESS_REGEX.find(linePrefix)
        if (dotMatch != null) {
            val receiver = dotMatch.groupValues[1]
            val partial = dotMatch.groupValues[2]
            val replaceStart = cursor - partial.length
            val pool = when {
                MODULE_MEMBERS.containsKey(receiver) -> MODULE_MEMBERS[receiver]!!
                receiver == "self" -> extractSelfMembers(source) + extractScriptDefs(source)
                else -> COMMON_METHODS
            }
            val filtered = pool.filter {
                partial.isEmpty() || it.label.startsWith(partial, ignoreCase = true) ||
                    it.label.contains(partial, ignoreCase = true)
            }.sortedWith(compareBy<CompletionSuggestion> {
                !it.label.startsWith(partial, ignoreCase = true)
            }.thenBy { it.label })
            return if (filtered.isEmpty()) null else AutocompleteResult(replaceStart, cursor, filtered.take(10))
        }

        // Identifier / keyword completion
        val wordMatch = WORD_PREFIX_REGEX.find(linePrefix) ?: return null
        val partial = wordMatch.groupValues[1]
        if (partial.isEmpty()) return null
        val replaceStart = cursor - partial.length

        val scriptSymbols = extractScriptSymbols(source, partial)
        val combined = (scriptSymbols + GLOBAL_CATALOG)
            .distinctBy { it.label }
            .filter {
                it.label != partial && (
                    it.label.startsWith(partial, ignoreCase = true) ||
                        (partial.length >= 2 && it.label.contains(partial, ignoreCase = true))
                    )
            }
            .sortedWith(
                compareBy<CompletionSuggestion> { !it.label.startsWith(partial, ignoreCase = false) }
                    .thenBy { !it.label.startsWith(partial, ignoreCase = true) }
                    .thenBy { it.kind.ordinal }
                    .thenBy { it.label.length }
            )

        return if (combined.isEmpty()) null else AutocompleteResult(replaceStart, cursor, combined.take(10))
    }

    fun applySuggestion(value: TextFieldValue, result: AutocompleteResult, suggestion: CompletionSuggestion): TextFieldValue {
        val text = value.text
        if (result.replaceStart !in 0..text.length || result.replaceEnd !in result.replaceStart..text.length) return value
        val before = text.substring(0, result.replaceStart)
        val after = text.substring(result.replaceEnd)
        val newText = before + suggestion.insertText + after
        val newCursor = (before.length + suggestion.insertText.length - suggestion.cursorBackOffset)
            .coerceIn(0, newText.length)
        return TextFieldValue(text = newText, selection = TextRange(newCursor))
    }

    private fun extractSelfMembers(source: String): List<CompletionSuggestion> {
        val matches = SELF_MEMBER_REGEX.findAll(source)
        return matches.map { it.groupValues[1] }
            .distinct()
            .map { CompletionSuggestion(it, it, 0, CompletionKind.VARIABLE, "self.$it") }
            .toList()
    }

    private fun extractScriptDefs(source: String): List<CompletionSuggestion> {
        val defs = DEF_SYMBOL_REGEX
            .findAll(source)
            .map {
                val name = it.groupValues[1]
                val params = it.groupValues[2].replace("self,", "").replace("self", "").trim()
                CompletionSuggestion(name, "$name()", if (params.isEmpty()) 0 else 1, CompletionKind.METHOD, "($params)")
            }.toList()
        return defs
    }

    private fun extractScriptSymbols(source: String, excluding: String): List<CompletionSuggestion> {
        val out = mutableListOf<CompletionSuggestion>()
        // Functions
        DEF_SYMBOL_REGEX.findAll(source).forEach {
            val name = it.groupValues[1]
            if (name != excluding) {
                val params = it.groupValues[2].trim()
                out.add(CompletionSuggestion(name, "$name()", if (params.isEmpty()) 0 else 1, CompletionKind.FUNCTION, "($params)"))
            }
        }
        // Classes
        CLASS_SYMBOL_REGEX.findAll(source).forEach {
            val name = it.groupValues[1]
            if (name != excluding) {
                out.add(CompletionSuggestion(name, "$name()", 1, CompletionKind.CLASS, "class"))
            }
        }
        // Variable assignments
        VAR_ASSIGN_REGEX.findAll(source).forEach {
            val name = it.groupValues[1]
            if (name != excluding && name != "_") {
                out.add(CompletionSuggestion(name, name, 0, CompletionKind.VARIABLE, "local"))
            }
        }
        return out
    }

    /**
     * Handles auto-indentation on Enter and auto-closing pairs during typing.
     */
    fun processEdit(
        oldVal: TextFieldValue,
        newVal: TextFieldValue,
        tabWidth: Int,
        autoClosePairs: Boolean
    ): TextFieldValue {
        val oldText = oldVal.text
        val newText = newVal.text
        if (oldText == newText) return newVal

        val delta = newText.length - oldText.length
        val cursor = newVal.selection.start

        // Single character inserted
        if (delta == 1 && oldVal.selection.collapsed && newVal.selection.collapsed && cursor > 0 && cursor <= newText.length) {
            val inserted = newText[cursor - 1]

            // Smart auto-indent on newline & block-exit dedent
            if (inserted == '\n') {
                return PythonIndentationHelper.smartEnter(newText, cursor, tabWidth)
            }

            if (autoClosePairs) {
                val closeForOpen = when (inserted) {
                    '(' -> ')'
                    '[' -> ']'
                    '{' -> '}'
                    '"' -> '"'
                    '\'' -> '\''
                    else -> null
                }
                val nextChar = if (cursor < newText.length) newText[cursor] else null
                // Skip over closing bracket/quote if already present
                if ((inserted == ')' || inserted == ']' || inserted == '}' || inserted == '"' || inserted == '\'') &&
                    nextChar == inserted &&
                    (inserted != '"' && inserted != '\'' || countQuotesBefore(newText, cursor - 1, inserted) % 2 == 1)
                ) {
                    val skipped = newText.removeRange(cursor - 1, cursor)
                    return TextFieldValue(skipped, TextRange(cursor))
                }
                if (closeForOpen != null && (nextChar == null || nextChar.isWhitespace() || nextChar in ")]},:")) {
                    val paired = newText.substring(0, cursor) + closeForOpen + newText.substring(cursor)
                    return TextFieldValue(paired, TextRange(cursor))
                }
            }
        }

        // Backspace inside empty pair e.g. () -> delete both
        if (delta == -1 && autoClosePairs && oldVal.selection.collapsed && newVal.selection.collapsed &&
            cursor == oldVal.selection.start - 1 && cursor >= 0 && oldVal.selection.start < oldText.length) {
            val deleted = oldText[oldVal.selection.start - 1]
            val after = oldText[oldVal.selection.start]
            val isPair = (deleted == '(' && after == ')') ||
                (deleted == '[' && after == ']') ||
                (deleted == '{' && after == '}') ||
                (deleted == '"' && after == '"') ||
                (deleted == '\'' && after == '\'')
            if (isPair && newText.getOrNull(cursor) == after) {
                val cleaned = newText.removeRange(cursor, cursor + 1)
                return TextFieldValue(cleaned, TextRange(cursor))
            }
        }

        // Smart backspace dedent when deleting leading spaces
        if (delta == -1) {
            PythonIndentationHelper.smartBackspaceDedent(oldVal, newVal, tabWidth)?.let { return it }
        }

        return newVal
    }

    private fun countQuotesBefore(text: String, endIdx: Int, quote: Char): Int {
        var count = 0
        for (i in 0 until endIdx.coerceAtMost(text.length)) {
            if (text[i] == quote) {
                var backslashes = 0
                var j = i - 1
                while (j >= 0 && text[j] == '\\') {
                    backslashes++
                    j--
                }
                if (backslashes % 2 == 0) count++
            }
        }
        return count
    }
}
