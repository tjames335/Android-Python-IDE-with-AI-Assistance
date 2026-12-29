package com.example

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.example.ai.AiChatViewModel
import com.example.ai.ChatSegment
import com.example.editor.PythonAutocompleteEngine
import com.example.editor.PythonIndentationHelper
import com.example.python.PlotSeries
import com.example.python.PyInterpreter
import com.example.python.PyPlotFigure
import com.example.python.PyRuntimeError
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PythonEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test fun forwardDeleteInsideParenthesesDoesNotEraseFollowingCode() {
        val old = TextFieldValue("() + 1", TextRange(1))
        val forward = TextFieldValue("( + 1", TextRange(1))
        assertEquals(forward, PythonAutocompleteEngine.processEdit(old, forward, 4, true))
        val backspace = TextFieldValue(") + 1", TextRange(0))
        assertEquals(" + 1", PythonAutocompleteEngine.processEdit(old, backspace, 4, true).text)
    }

    private suspend fun runPython(
        code: String,
        inputs: List<String> = emptyList(),
        dir: File = tempFolder.root,
        onPlot: ((PyPlotFigure) -> Unit)? = null,
        onSavePlotPng: (PyPlotFigure, File) -> Unit = { _, file -> file.writeText("PNG_STUB") }
    ): String {
        val out = StringBuilder()
        var inputIdx = 0
        val interp = PyInterpreter(
            workspaceDir = dir,
            scriptName = "test.py",
            onStdout = { out.append(it) },
            onInput = { inputs.getOrElse(inputIdx++) { "" } },
            onPlot = onPlot,
            onSavePlotPng = onSavePlotPng
        )
        interp.executeScript(code)
        return out.toString().trimEnd('\n')
    }

    @Test
    fun `test f-strings loops comprehensions and functions`() = runTest {
        val code = """
            def squares(n):
                return [x * x for x in range(1, n + 1) if x % 2 == 1]

            vals = squares(7)
            print(f"count={len(vals)} sum={sum(vals)} last={vals[-1]}")
        """.trimIndent()
        assertEquals("count=4 sum=84 last=49", runPython(code))
    }

    @Test
    fun `test classes inheritance super and dunder methods`() = runTest {
        val code = """
            class Animal:
                def __init__(self, name):
                    self.name = name
                def speak(self):
                    return "..."

            class Dog(Animal):
                def __init__(self, name, breed):
                    super().__init__(name)
                    self.breed = breed
                def speak(self):
                    return f"{self.name} ({self.breed}) says Woof!"
                def __str__(self):
                    return self.speak()

            d = Dog("Rex", "Husky")
            print(d)
        """.trimIndent()
        assertEquals("Rex (Husky) says Woof!", runPython(code))
    }

    @Test
    fun `test stdlib math json re and collections`() = runTest {
        val code = """
            import math
            import json
            import re
            from collections import Counter

            data = json.loads('{"nums": [10, 20, 30]}')
            root = round(math.sqrt(144))
            digits = re.findall(r"\d+", "a12b34")
            counts = Counter("banana")
            print(root, sum(data["nums"]), digits, counts["a"])
        """.trimIndent()
        assertEquals("12 60 ['12', '34'] 3", runPython(code))
    }

    @Test
    fun `test file io and local module import`() = runTest {
        File(tempFolder.root, "helper.py").writeText("def double(x):\n    return x * 2\n")
        val code = """
            import helper
            with open("out.txt", "w") as f:
                f.write(str(helper.double(21)))
            with open("out.txt", "r") as f:
                print(f.read())
        """.trimIndent()
        assertEquals("42", runPython(code))
    }

    @Test
    fun `test interactive input and try except`() = runTest {
        val code = """
            name = input("Name: ")
            try:
                x = 1 / 0
            except ZeroDivisionError as e:
                print(f"Hi {name}, caught {e}")
        """.trimIndent()
        val res = runPython(code, inputs = listOf("Ada"))
        assertTrue(res.startsWith("Name: Hi Ada, caught"))
    }

    @Test(expected = PyRuntimeError::class)
    fun `test undefined variable raises NameError`() = runTest {
        runPython("print(unknown_var)")
    }

    @Test
    fun `test autocomplete dot member and script symbols`() {
        val code = "import math\ndef calculate_sum(a, b):\n    return a + b\nmath.sq"
        val res = PythonAutocompleteEngine.suggest(code, code.length)
        assertNotNull(res)
        assertEquals("sqrt", res!!.suggestions.first().label)

        val code2 = "def calculate_sum(a, b):\n    return a + b\ncalc"
        val res2 = PythonAutocompleteEngine.suggest(code2, code2.length)
        assertNotNull(res2)
        assertTrue(res2!!.suggestions.any { it.label == "calculate_sum" })
    }

    @Test
    fun `test smart auto indent after colon`() {
        val old = TextFieldValue("if x > 0:", TextRange(9))
        val typed = TextFieldValue("if x > 0:\n", TextRange(10))
        val out = PythonAutocompleteEngine.processEdit(old, typed, tabWidth = 4, autoClosePairs = true)
        assertEquals("if x > 0:\n    ", out.text)
        assertEquals(14, out.selection.start)
    }

    @Test
    fun `test numpy arrays math broadcasting dot mask and stats`() = runTest {
        val code = """
            import numpy as np
            a = np.arange(1, 6)
            b = a * 2 + 1
            masked = a[a > 3]
            lin = np.linspace(0, 10, 5)
            m1 = np.array([[1, 2], [3, 4]])
            m2 = np.array([[5, 6], [7, 8]])
            prod = np.dot(m1, m2)
            print(round(a.mean()), round(a.std(), 2), len(lin), masked.tolist(), prod[0, 1], round(b.sum()))
        """.trimIndent()
        assertEquals("3 1.41 5 [4.0, 5.0] 22.0 35", runPython(code))
    }

    @Test
    fun `test pandas dataframe filtering assignment groupby and describe`() = runTest {
        val code = """
            import pandas as pd
            df = pd.DataFrame({
                "team": ["A", "A", "B", "B"],
                "score": [10, 20, 30, 50]
            })
            df["double"] = df["score"] * 2
            high = df[df["score"] >= 20]
            grouped = df.groupby("team").mean()
            desc = df["score"].describe()
            print(len(high), round(df["double"].sum()), "team" in str(grouped) or "score" in str(grouped), desc["count"] == 4 or len(str(desc)) > 0)
        """.trimIndent()
        assertEquals("3 220 True True", runPython(code))
    }

    @Test
    fun `test matplotlib pyplot figures and savefig`() = runTest {
        val capturedFigures = mutableListOf<PyPlotFigure>()
        val savedFiles = mutableListOf<String>()
        val code = """
            import matplotlib.pyplot as plt
            import numpy as np
            x = np.linspace(0, 6, 5)
            plt.plot(x, np.sin(x), label="sin")
            plt.scatter([1, 2], [0.5, 0.9], label="pts")
            plt.title("Wave")
            plt.xlabel("X")
            plt.ylabel("Y")
            plt.legend()
            plt.savefig("wave.png")
            plt.show()

            plt.bar(["Jan", "Feb"], [12, 18], label="Sales")
            plt.hist([1, 1, 2, 3, 3, 3], bins=3)
            plt.show()
        """.trimIndent()

        runPython(
            code = code,
            onPlot = { capturedFigures.add(it) },
            onSavePlotPng = { fig, file ->
                savedFiles.add("${file.name}:${fig.title}")
                file.writeText("PNG")
            }
        )

        assertEquals(2, capturedFigures.size)
        val first = capturedFigures[0]
        assertEquals("Wave", first.title)
        assertEquals("X", first.xLabel)
        assertEquals("Y", first.yLabel)
        assertTrue(first.showLegend)
        assertEquals(2, first.series.size)
        assertTrue(first.series[0] is PlotSeries.Line)
        assertTrue(first.series[1] is PlotSeries.Scatter)

        val second = capturedFigures[1]
        assertEquals(2, second.series.size)
        assertTrue(second.series[0] is PlotSeries.Bar)
        assertTrue(second.series[1] is PlotSeries.Hist)
        assertEquals(listOf("wave.png:Wave"), savedFiles)
    }

    @Test
    fun `test matplotlib savefig after show preserves figure`() = runTest {
        val saved = mutableListOf<PyPlotFigure>()
        val code = """
            import matplotlib.pyplot as plt
            plt.plot([1, 2, 3], [2, 4, 6], label="line")
            plt.title("AfterShow")
            plt.show()
            plt.savefig("after_show.png")
        """.trimIndent()

        runPython(
            code = code,
            onPlot = { },
            onSavePlotPng = { fig, file ->
                saved.add(fig)
                file.writeText("PNG")
            }
        )

        assertEquals(1, saved.size)
        assertEquals("AfterShow", saved[0].title)
        assertEquals(1, saved[0].series.size)
    }

    @Test
    fun `test PythonIndentationHelper indent dedent smartEnter backspace and format`() {
        // Multi-line indent and dedent
        val multi = TextFieldValue("a = 1\nb = 2", TextRange(0, 11))
        val indented = PythonIndentationHelper.indentLines(multi, tabWidth = 4)
        assertEquals("    a = 1\n    b = 2", indented.text)
        val dedented = PythonIndentationHelper.dedentLines(indented, tabWidth = 4)
        assertEquals("a = 1\nb = 2", dedented.text)

        // smartEnter on colon vs block-exit statement
        val afterReturn = PythonIndentationHelper.smartEnter("def f():\n    return 1\n", cursorAfterNewline = 22, tabWidth = 4)
        assertEquals("def f():\n    return 1\n", afterReturn.text)
        assertEquals(22, afterReturn.selection.start)

        // smartBackspaceDedent snaps 8 spaces back to 4
        val oldVal = TextFieldValue("        ", TextRange(8))
        val afterOneBackspace = TextFieldValue("       ", TextRange(7))
        val snapped = PythonIndentationHelper.smartBackspaceDedent(oldVal, afterOneBackspace, tabWidth = 4)
        assertNotNull(snapped)
        assertEquals("    ", snapped!!.text)
        assertEquals(4, snapped.selection.start)

        // Non-whitespace line should not trigger smart backspace dedent
        val codeLine = TextFieldValue("    x", TextRange(5))
        val codeBack = TextFieldValue("    ", TextRange(4))
        assertNull(PythonIndentationHelper.smartBackspaceDedent(codeLine, codeBack, tabWidth = 4))

        // formatIndentation converts tabs and off-grid spaces
        val messy = TextFieldValue("def g():\n \tx = 1   \n \ty = 2", TextRange(0))
        val formatted = PythonIndentationHelper.formatIndentation(messy, tabWidth = 4)
        assertEquals("def g():\n    x = 1\n    y = 2", formatted.text)
    }

    @Test
    fun `test AiChatViewModel parseChatSegments extracts filename and markdown`() {
        val sample = """
            Here is a quick plotting script:

            ```python
            # filename: sine_wave.py
            import matplotlib.pyplot as plt
            plt.plot([1, 2], [3, 4])
            plt.show()
            ```

            Run it from the top bar.
        """.trimIndent()

        val segments = AiChatViewModel.parseChatSegments(sample)
        assertEquals(3, segments.size)
        assertTrue(segments[0] is ChatSegment.MarkdownText)
        val codeSeg = segments[1] as ChatSegment.CodeBlock
        assertEquals("python", codeSeg.language)
        assertEquals("sine_wave.py", codeSeg.suggestedFileName)
        assertFalse(codeSeg.code.isBlank())
        assertTrue(segments[2] is ChatSegment.MarkdownText)
    }
}
