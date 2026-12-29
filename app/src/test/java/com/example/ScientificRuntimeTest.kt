package com.example

import com.example.python.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScientificRuntimeTest {
    @get:Rule val tempFolder = TemporaryFolder()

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

    @Test fun numericCastsAndIndexedWrites() = runTest {
        val out = runPython("""
            import numpy as np
            a = np.array([[1,2,3],[4,5,6]], dtype=np.int16)
            print(a.dtype, a[:,1].dtype)
            a[:,1] = [9,8]
            a[[0,1],[2,0]] = [7,6]
            print(a.tolist(), a[[1,0],[1,2]].tolist())
            a[a > 6] = -1
            print(a.tolist())
            print(np.array([-1,256], dtype=np.uint8).tolist())
            print(np.ones(3, dtype=bool).tolist())
            print(np.array([1.9,-2.5]).astype(int).tolist())
        """.trimIndent())
        assertEquals(listOf("int16 int16","[[1, 9, 7], [6, 8, 6]] [8, 7]",
            "[[1, -1, -1], [6, -1, 6]]", "[255, 0]", "[True, True, True]", "[1, -2]"), out.lines())
    }

    @Test fun complexVectorsAndFft() = runTest {
        val out = runPython("""
            import numpy as np
            z = 3 + 4j
            print(abs(z), (z * (3 - 4j)).real)
            a = np.array([1+2j, 2-3j])
            print((a * np.conj(a)).real.tolist())
            print((a + 1j).imag.tolist())
            print(np.abs(np.fft.ifft(np.fft.fft(a)) - a).max() < 0.000001)
            print((complex(2, 3) / (2 + 3j)).real)
        """.trimIndent())
        assertEquals(listOf("5.0 25.0", "[5.0, 13.0]", "[3.0, -2.0]", "True", "1.0"),out.lines())
    }

    @Test fun indexedAssignmentAndLevels() = runTest {
        val out = runPython("""
            import pandas as pd
            df = pd.DataFrame({"x":[1,2,3],"y":[4,5,6]}, index=["a","b","c"])
            df.loc["b":"c","x"] = [10,20]
            df.iloc[0,:] = [7,8]
            print(df["x"].tolist(), df["y"].tolist())
            ix = pd.MultiIndex.from_product([["A","B"],[1,2]], names=["team","id"])
            d = pd.DataFrame({"score":[2,3,4,5]}, index=ix)
            print(d.loc[("B",1),"score"])
            print(d.index.get_level_values("team").tolist())
            print(d.reset_index().set_index(["team","id"]).loc[("A",2),"score"])
        """.trimIndent())
        assertEquals(listOf("[7, 10, 20] [8, 5, 6]", "4", "['A', 'A', 'B', 'B']", "3"),out.lines())
    }

    @Test fun timedWindowsAndResampling() = runTest {
        val out = runPython("""
            import pandas as pd
            dates = pd.date_range("2024-02-28", periods=4, freq="D")
            s = pd.Series([1,2,3,4], index=dates)
            print(dates[1], s.rolling("2D").sum().tolist())
            print(s.resample("2D").mean().tolist())
            print(pd.to_datetime(["invalid"], errors="coerce").tolist())
        """.trimIndent())
        assertEquals(listOf("2024-02-29 [1.0, 3.0, 5.0, 7.0]", "[1.5, 3.5]", "[None]"),out.lines())
    }

    @Test fun workbookRoundTrip() = runTest {
        val out = runPython("""
            import pandas as pd
            df = pd.DataFrame({"who":["A & B","<C>"],"amount":[7,2.5],"ok":[True,False]})
            df.to_excel("data.xlsx", index=False, sheet_name="A & B")
            result = pd.read_excel("data.xlsx", sheet_name="A & B")
            print(result["who"].tolist())
            print(result["amount"].tolist(), result["ok"].tolist())
        """.trimIndent())
        assertEquals(listOf("['A & B', '<C>']", "[7, 2.5] [True, False]"),out.lines())
    }

    @Test fun gridAndVectorExport() = runTest {
        val plots = mutableListOf<PyPlotFigure>()
        runPython("""
            import matplotlib.pyplot as plt
            fig, ax = plt.subplots(2,2)
            ax[0,0].plot([0,1], [1,3])
            ax[1,1].imshow([[0,1],[1,0]])
            ax[0,0].set_title("A & B")
            ax[0,1].scatter([1,2],[3,4])
            ax[1,0].bar(["a","b"],[5,6])
            fig.savefig("grid.svg")
            plt.show()
        """.trimIndent(), onPlot = { plots.add(it) })
        val grid = plots.single()
        assertEquals(2,grid.columns)
        assertEquals("A & B",grid.panels.first().title)
        assertTrue(grid.panels[3].series.single() is PlotSeries.Image)
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(tempFolder.root,"grid.svg"))
        assertEquals(5,doc.getElementsByTagName("svg").length)
        assertEquals(1,doc.getElementsByTagName("polyline").length)
        assertTrue(doc.documentElement.textContent.contains("A & B"))
    }

    @Test fun projectionAndAnimation() = runTest {
        val plots = mutableListOf<PyPlotFigure>()
        runPython("""
            import numpy as np
            import matplotlib.pyplot as plt
            from matplotlib.animation import FuncAnimation
            fig = plt.figure()
            ax = fig.add_subplot(111, projection="3d")
            x, y = np.meshgrid([0,1,2], [0,1])
            ax.plot_surface(x,y,x+y)
            plt.show()
            f, ax = plt.subplots()
            def update(i):
                ax.clear()
                ax.plot([0,1],[0,i])
            animation = FuncAnimation(f,update,frames=3,interval=75,repeat=False)
            plt.show()
        """.trimIndent(), onPlot = { plots.add(it) })
        assertEquals(2, plots[0].series.size)
        assertTrue((plots[0].series.first() as PlotSeries.Line).filled)
        assertEquals(75L,plots[1].intervalMs)
        assertFalse(plots[1].repeat)
        assertEquals(listOf(0.0,1.0,2.0),plots[1].frames.map { (it.series.single() as PlotSeries.Line).y.last() })
    }

    @Test fun numericTypePropagationAndFailedWrites() = runTest {
        val out = runPython("""
            import numpy as np
            a = np.arange(3, dtype=np.uint8)
            print((a + 255).tolist(), (a + 1).dtype)
            print(np.linspace(-2, 1, 3, dtype=np.int32).tolist())
            try:
                a[:2] = [11, np.nan]
            except OverflowError:
                print(a.tolist())
            b = np.array([[1,2],[3,4]])
            b[:, :] = b[::-1]
            print(b.tolist())
        """.trimIndent())
        assertEquals(listOf("[255, 0, 1] uint8","[-2, -1, 1]","[0, 1, 2]",
            "[[3.0, 4.0], [1.0, 2.0]]"),out.lines())
    }

    @Test fun lineAnimationKeepsFrameHistory() = runTest {
        val plots = mutableListOf<PyPlotFigure>()
        runPython("""
            import matplotlib.pyplot as plt
            from matplotlib.animation import FuncAnimation
            fig, ax = plt.subplots()
            line = ax.plot([0, 1], [0, 0])[0]
            def update(i):
                line.set_ydata([i, i + 1])
            a = FuncAnimation(fig, update, frames=3)
            plt.show()
        """.trimIndent(), onPlot = { plots.add(it) })
        assertEquals(listOf(1.0,2.0,3.0),plots.single().frames.map {
            (it.series.single() as PlotSeries.Line).y.last()
        })
    }

    @Test fun fourierRoundTrips() = runTest {
        val out = runPython("""
            import numpy as np
            from numpy.fft import fft, ifft
            print(np.abs(fft([1,0,0,0])).tolist())
            print(np.fft.fftfreq(4).tolist())
            x = np.array([1,2,3,4,5])
            print(np.linalg.norm(ifft(fft(x)).real - x) < 0.000001)
            print(np.linalg.norm(np.fft.irfft(np.fft.rfft(x), n=5) - x) < 0.000001)
            print(np.fft.irfft(np.fft.rfft([1,2,3,4])).tolist())
        """.trimIndent())
        assertEquals(listOf("[1.0, 1.0, 1.0, 1.0]", "[0.0, 0.25, -0.5, -0.25]", "True", "True",
            "[1.0, 2.0, 3.0, 4.0]"), out.lines())
    }

    @Test fun multidimensionalArrays() = runTest {
        val out = runPython("""
            import numpy as np
            a = np.array([[[1, 2, 3]], [[4, 5, 6]]])
            print(a.shape, a[0].shape, a[:1].shape)
            print(a[:, 0, 1].tolist())
            print(a.T.tolist())
            print((a + np.array([[10], [20]])).shape)
            print(a[[1, 0]][0].tolist())
        """.trimIndent())
        assertEquals(listOf("(2, 1, 3) (1, 3) (1, 1, 3)", "[2.0, 5.0]",
            "[[[1.0, 4.0]], [[2.0, 5.0]], [[3.0, 6.0]]]", "(2, 2, 3)", "[[4.0, 5.0, 6.0]]"), out.lines())
    }

    @Test fun scientificMatrixAndPolynomialOperations() = runTest {
        val out = runPython("""
            import numpy as np
            from numpy.linalg import solve
            a = np.array([[0, 2], [1, 3]])
            print(int(np.linalg.det(a)))
            print(solve(a, [4, 7]).tolist())
            print(np.dot(a, np.linalg.inv(a)).tolist())
            print((np.array([[1], [2]]) + np.array([3, 4, 5])).tolist())
            print(np.polyval([1, 0, -1], [2, 3]).tolist())
            print(np.polymul([1, 1], [1, -1]).tolist())
            w, v = np.linalg.eigh([[2, 1], [1, 2]])
            print(abs(w[0] - 1) < 0.00001, abs(w[1] - 3) < 0.00001)
            print(np.linalg.norm(np.dot([[2, 1], [1, 2]], v) - v * w) < 0.00001)
            try:
                np.linalg.inv([[1, 2], [2, 4]])
            except ValueError:
                print("singular")
        """.trimIndent())
        assertEquals(listOf("-2", "[1.0, 2.0]", "[[1.0, 0.0], [0.0, 1.0]]",
            "[[4.0, 5.0, 6.0], [5.0, 6.0, 7.0]]", "[3.0, 8.0]", "[1.0, 0.0, -1.0]",
            "True True", "True", "singular"), out.lines())
    }

    @Test fun tableOperationsThroughInterpreter() = runTest {
        tempFolder.newFile("rows.json").writeText("""[{"id":1,"x":2},{"id":1,"x":4},{"id":2,"x":6}]""")
        val out = runPython("""
            import pandas as pd
            df = pd.read_json("rows.json")
            print(df.iloc[-1, 1], df.loc[0, "x"])
            print(df.iloc[1:]["x"].tolist())
            other = pd.DataFrame({"id": [1, 1, 3], "y": [8, 9, 7]})
            print(pd.merge(df, other, on="id", how="outer")["y"].tolist())
            print(df.join(pd.DataFrame({"z": [8, 9]}))["z"].tolist())
            print(df.apply(lambda row: row.sum(), axis=1).tolist())
            print(df["x"].rolling(2, min_periods=1).mean().tolist())
            print(df.expanding().sum()["x"].tolist())
            data = pd.DataFrame({"a": ["A","A","B"], "b": ["X","X","Y"], "n": [3,5,1]})
            print(data.pivot_table(index="a", columns="b", values="n", fill_value=0)["X"].tolist())
        """.trimIndent())
        assertEquals(listOf("6 2", "[4, 6]", "[8, 9, 8, 9, None, 7]", "[8, 9, None]",
            "[3.0, 5.0, 8.0]", "[2.0, 3.0, 5.0]", "[2.0, 6.0, 12.0]", "[4.0, 0]"), out.lines())
    }

    @Test fun scientificPlotGeometry() = runTest {
        val figures = mutableListOf<PyPlotFigure>()
        runPython("""
            import matplotlib.pyplot as plt
            plt.imshow([[0,1],[2,3]], cmap="gray")
            plt.show()
            plt.fill_between([0,1], [2,3], 1)
            plt.show()
            plt.boxplot([1,2,3,4,100])
            plt.show()
            plt.violinplot([1,2,3])
            plt.show()
            plt.contour([[0,1],[0,1]], levels=[0.5])
            plt.show()
        """.trimIndent(), onPlot = { figures.add(it) })
        val image = figures[0].series.single() as PlotSeries.Image
        assertEquals(0xff000000L, image.pixels.first())
        assertEquals(0xffffffffL, image.pixels.last())
        assertEquals(listOf(2.0,3.0,1.0,1.0), (figures[1].series.single() as PlotSeries.Line).y)
        assertEquals(listOf(100.0), (figures[2].series.last() as PlotSeries.Scatter).y)
        assertTrue((figures[3].series.single() as PlotSeries.Line).filled)
        assertEquals(listOf(0.5,0.5), (figures[4].series.single() as PlotSeries.Line).x)
    }


    @Test fun tensorProductsAndBroadcastSelection() = runTest {
        assertEquals("""
            [7.0, 10.0]
            6.0
            (2, 1, 2, 1)
            [[[5.0]], [[11.0]]]
            [[1.0, 2.0], [9.0, 9.0]]
            [0, 1] [1, 0]
            (3, 2, 2) [4.0, 5.0]
        """.trimIndent(), runPython("""
            import numpy as np
            print(np.dot([1,2], [[1,2],[3,4]]).tolist())
            print(np.dot(2,3))
            a = np.array([[[1,2]], [[3,4]]])
            b = np.array([[[1],[2]], [[1],[2]]])
            print(np.dot(a,b).shape)
            print(np.matmul(a,b).tolist())
            print(np.where([[1],[0]], [1,2], 9).tolist())
            i,j = np.where([[0,1],[1,0]])
            print(i.tolist(), j.tolist())
            x,y,z = np.meshgrid([1,2],[1,2,3],[4,5])
            print(x.shape, z[0][0].tolist())
        """.trimIndent()))
    }

    @Test fun axisOperationsAndPolynomialOrders() = runTest {
        assertEquals("""
            [1, 0] [0, 1]
            [True, False] [True, True]
            [[0.0, 3.0], [1.0, 2.0]] [[1, 0], [0, 1]]
            [2.5, 0.5]
            [12.0, 6.0] [1.0, 3.0, 4.0]
            (3, 3) True
        """.trimIndent(), runPython("""
            import numpy as np
            a = np.array([[3,0],[2,1]])
            print(a.argmin(0).tolist(), np.argmax(a,axis=0).tolist())
            print(np.all(a,0).tolist(), a.any(-1).tolist())
            print(np.sort(a).tolist(), np.argsort(a,0).tolist())
            print(np.median(a,axis=0).tolist())
            print(np.polyder([2,3,4,5],m=2).tolist(), np.polyint([2],2,k=[3,4]).tolist())
            c = np.corrcoef([[1,3,2],[2,2,4],[3,1,6]],rowvar=False)
            print(c.shape, abs(c[0,1]+1) < 0.000001)
        """.trimIndent()))
    }

    @Test fun primeAndCompositeSpectraMatchDirectTransform() = runTest {
        for (n in listOf(3, 6, 17, 35, 127)) {
            val x = DoubleArray(n) { kotlin.math.sin(it * 0.37) }
            val result = runPython("import numpy as np\ny=np.fft.fft(${x.toList()})\nprint(y.real.tolist())\nprint(y.imag.tolist())")
            val parts = result.lines().map { it.removeSurrounding("[", "]").split(", ").map(String::toDouble) }
            for (k in x.indices) {
                val angle = -2 * Math.PI * k / n
                assertEquals(x.indices.sumOf { x[it] * kotlin.math.cos(angle * it) }, parts[0][k], 1e-8)
                assertEquals(x.indices.sumOf { x[it] * kotlin.math.sin(angle * it) }, parts[1][k], 1e-8)
            }
        }
    }

    @Test fun numericBuiltinsAndHistogramRespectInput() = runTest {
        val figures = mutableListOf<PyPlotFigure>()
        assertEquals("2 -2 2.67 1200 100000000000000000001\n4 -2 10", runPython("""
            import matplotlib.pyplot as plt
            from functools import reduce
            print(round(2.5),round(-2.5),round(2.675,2),round(1250,-2),round(10**20+1))
            print(pow(3,-1,11),pow(2,3,-5),reduce(lambda x,y: x+y,range(5)))
            plt.hist([0,0.5,1],bins=100)
            plt.show()
        """.trimIndent(), onPlot = { figures.add(it) }))
        val hist = figures.single().series.single() as PlotSeries.Hist
        assertEquals(100, hist.counts.size)
        assertEquals(listOf(0,50,99), hist.counts.indices.filter { hist.counts[it] == 1.0 })
    }

    @Test fun explicitPermutationsAndArrayBounds() = runTest {
        assertEquals("""
            [[[1.0, 3.0]], [[2.0, 4.0]]]
            (2, 1, 2)
            [[2.0, 2.0], [3.0, 3.0]]
            [1.2, 2.8]
        """.trimIndent(), runPython("""
            import numpy as np
            a = np.array([[[1,2]],[[3,4]]])
            print(np.transpose(a,axes=(2,1,0)).tolist())
            print(a.transpose(-1,1,0).shape)
            print(np.clip([[1],[4]],[2,2],3).tolist())
            print(np.round([1.24,2.81],decimals=1).tolist())
        """.trimIndent()))
    }

    @Test fun signedRowCountsPreserveLabels() = runTest {
        assertEquals("[1, 2] [2, 3]\n2 2 0 3", runPython("""
            import pandas as pd
            df = pd.DataFrame({"x":[1,2,3]},index=["a","b","c"])
            s = df["x"]
            print(s.head(-1).tolist(), s.tail(n=-1).tolist())
            print(df.head(-1).loc["b","x"], df.tail(-1).loc["b","x"], len(s.tail(0)), len(df.head(10**30)))
        """.trimIndent()))
    }

    @Test fun samplingAndInvalidDimensions() = runTest {
        assertEquals("True (2, 0, 3)\nnegative\noverflow\ninvalid", runPython("""
            import numpy as np
            picks = np.random.choice(12, 12, replace=False)
            print(sorted(picks) == list(range(12)), np.random.randn(2,0,3).shape)
            try:
                np.random.normal(size=(-2,-2))
            except ValueError:
                print("negative")
            try:
                np.random.rand(65536,65536)
            except MemoryError:
                print("overflow")
            try:
                np.random.choice([1,2],3,replace=False)
            except ValueError:
                print("invalid")
        """.trimIndent()))
    }
}
