package com.example

import com.example.python.PyInterpreter
import com.example.python.PyRuntimeError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InterpreterAuditTest {
    @get:Rule val folder = TemporaryFolder()

    private fun runCode(source: String): String = runBlocking {
        val output = StringBuilder()
        PyInterpreter(folder.root, onStdout = { output.append(it) }, onInput = { "" })
            .executeScript(source.trimIndent())
        output.toString().trimEnd()
    }

    private fun fails(kind: String, source: String) {
        val error = assertThrows(PyRuntimeError::class.java) { runCode(source) }
        assertEquals(kind, error.errorType)
    }

    @Test fun contextManagersUnwindOnlyAfterEntryAndCanSuppress() {
        assertEquals("True boom True\ncontinued\nnormal\nTrue enter True", runCode("""
            class C:
                def __enter__(self): return self
                def __exit__(self, kind, value, tb):
                    if kind is None:
                        print("normal")
                    else:
                        print(kind is ValueError, value.args[0], tb is not None)
                    return True
            class Bad(C):
                def __enter__(self): raise ValueError("enter")
            with C():
                with C():
                    raise ValueError("boom")
                print("continued")
            with C(), Bad():
                print("unreachable")
        """))
        fails("ValueError", """
            class C:
                def __enter__(self): return self
                def __exit__(self, *args): return False
            with C():
                raise ValueError("boom")
        """)
    }

    @Test fun inheritedSuperStartsAtDefinition() {
        assertEquals("['B', 'A']", runCode("""
            class A:
                def f(self): return ["A"]
            class B(A):
                def f(self): return ["B"] + super().f()
            class C(B): pass
            print(C().f())
        """))
    }

    @Test fun localBindingsAreKnownEvenBeforeUnreachableAssignments() {
        assertEquals("2 9", runCode("""
            def f():
                i = 9
                values = [(last := i) for i in [1, 2]]
                print(last, i)
            f()
        """))
        fails("UnboundLocalError", """
            x = 1
            def f():
                print(x)
                if False:
                    x = 2
            f()
        """)
        assertEquals("3 4", runCode("""
            x = 1
            def outer():
                y = 2
                def inner():
                    global x
                    nonlocal y
                    x += 2
                    y += 2
                inner()
                print(x, y)
            outer()
        """))
    }

    @Test fun numericOrderIsExactAndNanIsUnordered() {
        assertEquals("False False False False\nTrue True False", runCode("""
            n = float("nan")
            print(1 < n, n > 1, n <= n, n >= 1)
            x = 9007199254740993
            print(x > 9007199254740992.0, 9007199254740992.0 < x, -0.0 < 0.0)
        """))
    }

    @Test fun augmentedContainersKeepIdentity() {
        assertEquals("True True\nTrue True\nTrue True\nTrue True\nTrue 2", runCode("""
            a = {1}
            b = a
            a |= {2}
            print(a is b, b == {1, 2})
            a &= {2}
            print(a is b, b == {2})
            a ^= {2, 3}
            print(a is b, b == {3})
            a -= a
            print(a is b, len(b) == 0)
            d = {"a": 1}
            e = d
            d |= {"b": 2}
            print(d is e, e["b"])
        """))
    }

    @Test fun frameChecksWidestRow() {
        for (names in listOf("['a']", "['a','b','c']")) {
            fails("ValueError", "import pandas as pd\npd.DataFrame([[1,2]], columns=$names)")
        }
        assertEquals("(2, 2)", runCode("import pandas as pd\nprint(pd.DataFrame([[1],[2,3]], columns=['a','b']).shape)"))
    }

    @Test fun frameValuesIsAnArrayProperty() {
        assertEquals("(2, 2) b 1", runCode("""
            import pandas as pd
            a = pd.DataFrame({"x": [1,2], "y": ["a","b"]}).values
            print(a.shape, a[1,1], a[0][0])
        """))
        assertEquals("(2, 1) 2", runCode("""
            import pandas as pd
            df = pd.DataFrame({"x": [1,2]})
            print(df.values.shape, int(df.values[1,0]))
        """))
    }

    @Test fun seriesValuesPreserveObjectsAndBooleans() {
        assertEquals("bool [True, False]\n['a', 'b'] b\n[1, None, 'x']", runCode("""
            import pandas as pd
            a = pd.Series([True, False]).values
            print(a.dtype, a.tolist())
            b = pd.Series(["a", "b"]).values
            print(b.tolist(), b[1])
            print(pd.Series([1, None, "x"]).values.tolist())
        """))
    }

    @Test fun duplicateKeywordsFailAtTheCorrectStage() {
        fails("SyntaxError", "missing(x=1, x=2)")
        fails("TypeError", "dict(x=1, **{'x': 2})")
        fails("TypeError", "dict(**{'x': 1}, x=2)")
        fails("TypeError", "dict(**{'x': 1}, **{'x': 2})")
    }

    @Test fun dictUpdateMergesPairsThenKeywords() {
        assertEquals("2 3 4", runCode("""
            d = {}
            d.update([("a", 1), ("b", 3)], a=2)
            d.update(c=4)
            print(d["a"], d["b"], d["c"])
        """))
        fails("ValueError", "{}.update([(1,2,3)])")
        fails("TypeError", "{}.update({}, {})")
    }

    @Test fun countExcludesNanAndNone() {
        assertEquals("1 1", runCode("""
            import pandas as pd
            df = pd.DataFrame({"g": ["x","x","x"], "v": [1.0, float("nan"), None]})
            print(df["v"].count(), df.groupby("g").count()["v"].tolist()[0])
        """))
    }

    @Test fun reductionsKeepInfinities() {
        assertEquals("inf inf inf -inf\ninf inf", runCode("""
            import pandas as pd
            df = pd.DataFrame({"g": ["x","x"], "v": [1.0, float("inf")]})
            s = df["v"]
            print(s.sum(), s.mean(), s.max(), pd.Series([-float("inf"), 1]).min())
            print(df.sum()["v"], df.groupby("g").mean()["v"].tolist()[0])
        """))
    }

    @Test fun stringMethodsRespectBoundsCountsAndSigns() {
        assertEquals("a+b-c -01 +02\nTrue True True\n['a-b'] ['a b  ']\n.a.b", runCode("""
            print("a-b-c".replace("-", "+", 1), "-1".zfill(3), "+2".zfill(3))
            print("abc".startswith("b", 1), "abc".endswith("b", 0, 2), "🌍abc".startswith(("x","a"), 1))
            print("a-b".split("-", 0), "  a b  ".split(None, 0))
            print("ab".replace("", ".", 2))
        """))
        fails("ValueError", "'ab'.split('')")
    }
}
