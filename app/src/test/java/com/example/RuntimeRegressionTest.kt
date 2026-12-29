package com.example

import com.example.python.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RuntimeRegressionTest {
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

    @Test fun fileModesAndSharedCursor() {
        val file = File(folder.root, "input.txt").apply { writeText("old") }
        fails("OSError", "open('input.txt').write('lost')")
        assertEquals("old", file.readText())
        fails("FileExistsError", "open('input.txt','x')")
        fails("FileNotFoundError", "open('missing','r+')")
        runCode("open('input.txt','w').close()\nopen('new','a').close()")
        assertEquals("", file.readText())
        assertTrue(File(folder.root, "new").exists())
        file.writeText("first\nsecond\nlast")
        assertEquals("first\nsec\nond\nlast\n0", runCode("""
            f = open('input.txt')
            print(f.readline().strip())
            print(f.read(3))
            print(f.readline().strip())
            print(f.read())
            print(len(f.read()))
        """))
    }

    @Test fun lazyIterationAndLargeLengths() {
        assertEquals("4611686018427387904\n9223372036854775806\n7\n8\n9\ndone", runCode("""
            values = range(0, 9223372036854775807, 2)
            print(len(values))
            print(values[-1])
            def numbers():
                for i in range(7, 100000000000):
                    yield i
                yield -1
            seq = numbers()
            print(next(seq))
            for n in seq:
                print(n)
                if n == 9:
                    break
            print("done")
        """))
        assertEquals("start\n[1, 2]\n[]", runCode("""
            def gen():
                yield 1
                yield 2
            g = gen()
            print('start')
            print(list(g))
            print(list(g))
        """))
    }

    @Test fun controlFlowAndSideEffects() {
        assertEquals("body\nelse\nfinally\n[11, 20]\n[11, 20, 11, 20]", runCode("""
            try:
                print('body')
            except:
                pass
            else:
                print('else')
            finally:
                print('finally')
            a = [10,20]
            indices = [0,1]
            a[indices.pop(0)] += 1
            print(a)
            b = a
            a *= 2
            print(b)
        """))
    }

    @Test fun numericKeysSlicesAndUnicode() {
        assertEquals("1 1\n9.0 -10.0\n[3, 1]\n3 😀 B😀A", runCode("""
            print(len({1, True, 1.0}), len({0, -0.0, False}))
            print(1.0 // 0.1, -1.0 // 0.1)
            print([0,1,2,3][99::-2])
            s = 'A😀B'
            print(len(s), s[1], s[::-1])
        """))
    }

    @Test fun resourceLimitsNeverShortenResults() {
        assertEquals("100005\nTrue\n(100005,)\n(3,)\n(3,)", runCode("""
            import itertools
            import numpy as np
            print(len(list(itertools.repeat(1, 100005))))
            print(2**100001 == 2**100000 * 2)
            print(np.arange(100005).shape)
            for step in [1e-13, -1e-13]:
                print(np.arange(0, 3 * step, step).shape)
        """))
    }

    @Test fun arrayShapesValuesAndMasks() {
        assertEquals("(2, 4) (4, 2)\nTrue True\n(1, 2) (2,)", runCode("""
            import numpy as np
            a = np.array([[1,2],[3,4]])
            print(np.hstack([a,a]).shape, np.vstack([a,a]).shape)
            print(np.sum(a,0)[0] == 4, np.sum(a,axis=-1)[1] == 7)
            print(a[np.array([1,0])>0].shape, a[a>2].shape)
        """))
        fails("IndexError", "import numpy as np\nprint(np.array([1,2])[np.array([1])>0])")
        fails("ValueError", "import numpy as np\nnp.vstack([[1,2],[3]])")
    }

    @Test fun seriesLabelsAndValidation() {
        assertEquals("True True\n3", runCode("""
            import pandas as pd
            a = pd.Series([1,2],index=['x','y'])
            b = pd.Series([10,20],index=['y','x'])
            c = a + b
            print(c['x'] == 21, c['y'] == 12)
            print(len(a + pd.Series([1],index=['z'])))
        """))
        fails("ValueError", "import pandas as pd\npd.Series([1,2],index=['x'])")
        fails("ValueError", "import pandas as pd\npd.Series([1],index=['a']) == pd.Series([1],index=['b'])")
    }

    @Test fun csvRoundTripAndColumnUnion() {
        assertEquals("True\n2 2", runCode("""
            import pandas as pd
            value = 'one,"two"\nthree'
            a = pd.DataFrame({'a,b':[value]})
            a.to_csv('data.csv')
            b = pd.read_csv('data.csv')
            print(b['a,b'][0] == value)
            c = pd.concat([a,pd.DataFrame({'other':[3]})])
            print(len(c.columns), len(c))
        """))
    }

    @Test fun oversizedOperationsPreserveTheOriginalSequence() {
        for (n in listOf("4294967296", "2**90")) {
            fails("IndexError", "print([1,2][$n])")
            fails("IndexError", "a=[3,4]\na[-($n)] = 1")
            fails("OverflowError", "print('x' * ($n))")
            assertEquals("[3, 4]", runCode("""
                a = [3,4]
                try:
                    a *= ($n)
                except OverflowError:
                    print(a)
            """))
        }
    }

    @Test fun generatorSurvivesSeparateReplJobs() {
        val python = PyInterpreter(folder.root, onStdout = {}, onInput = { "" })
        fun command(code: String) = runBlocking { python.evalRepl(code)?.toPyString() }
        command("def seq():\n    for i in range(3):\n        yield i\ng = seq()")
        for (n in 0..2) assertEquals(n.toString(), command("next(g)"))
        assertEquals("done", command("next(g,'done')"))
    }

    @Test fun consumersStopAtTheFirstDecisiveItem() {
        assertEquals("True 2\nFalse 1\nTrue 3\nFalse\n0 [(7, 1)] 2", runCode("""
            def seq():
                for i in range(4):
                    yield i
            g = seq()
            print(any(g), next(g))
            g = seq()
            print(all(g), next(g))
            g = seq()
            print(2 in g, next(g))
            print(4 in g)
            g = seq()
            pairs = zip([7],g)
            print(next(g), list(pairs), next(g))
        """))
    }

    @Test fun lazyZipStillFeedsDataConstructors() {
        assertEquals("(2, 2)\n2 4", runCode("""
            import numpy as np
            import pandas as pd
            print(np.array(zip([1,2],[3,4])).shape)
            df = pd.DataFrame(zip([1,2],[3,4]), columns=['x','y'])
            print(df['x'][1], df['y'][1])
        """))
    }

    @Test fun unicodeSearchOffsetsCanBeUsedAsIndices() {
        assertEquals("1 3 a 5 1 3", runCode("""
            s = '😀a😀a'
            print(s.find('a'), s.rfind('a'), s[s.index('a')], s.count(''), s.count('😀',1), s.index('a',-2))
        """))
    }

    @Test fun iterationPreservesTheUnreadFileAndByteOffsets() {
        val file = File(folder.root, "sample")
        file.writeText("a😀\nbcdef")
        assertEquals("bc", runCode("""
            f = open('sample','r+')
            for line in f:
                break
            print(f.read(2))
            f.write('é')
            f.close()
        """))
        assertEquals("a😀\nbcéf", file.readText())
        fails("UnicodeError", "open('sample','r+').write('xy')")
        assertEquals("a😀\nbcéf", file.readText())
    }

    @Test fun fileErrorsAreCatchableBySpecificClassAndParent() {
        File(folder.root, "sample").writeText("keep")
        for (kind in listOf("FileExistsError", "OSError", "Exception")) {
            assertEquals("caught", runCode("try:\n    open('sample','x')\nexcept $kind:\n    print('caught')"))
        }
        assertEquals("keep", File(folder.root, "sample").readText())
    }

    @Test fun labelReadsWritesAndMasksAgree() {
        assertEquals("99 10\n42\n20", runCode("""
            import pandas as pd
            s = pd.Series([10,20],index=[1,0])
            s[0] = 99
            print(s[0],s[1])
            t = pd.Series([10,20],index=['x','y'])
            t['x'] = 42
            print(t['x'])
            mask = pd.Series([True,False],index=['y','x'])
            print(t[mask]['y'])
        """))
    }

    @Test fun masksAndArangeUseShapeAndArgumentNames() {
        assertEquals("[1.0, 4.0]\n[1.0, 3.0]\n[5.0, 3.0, 1.0]\n[0.0, 2.0]", runCode("""
            import numpy as np
            a = np.array([[1,2],[3,4]])
            mask = np.array([[True,False],[False,True]])
            print(a[mask].tolist())
            print(np.arange(1,5,step=2).tolist())
            print(np.arange(stop=0,start=5,step=-2).tolist())
            print(np.arange(4,step=2).tolist())
        """))
        fails("TypeError", "import numpy as np\nnp.arange(1,5,2,step=3)")
    }
}
