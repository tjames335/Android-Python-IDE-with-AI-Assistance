package com.example

import androidx.test.platform.app.InstrumentationRegistry
import com.example.runtime.CPythonSession
import kotlinx.coroutines.*
import org.junit.Assert.assertEquals
import org.junit.Test

class CPythonSessionTest {
    @Test fun scientificImportsAndChartDelivery() = runBlocking {
        withContext(Dispatchers.Main) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val session = CPythonSession(context)
            val charts = mutableListOf<String>()
            val errors = mutableListOf<String>()
            val code = """
                import numpy as np, pandas as pd, sympy, openpyxl
                import seaborn as sns, matplotlib.pyplot as plt
                import plotly.graph_objects as go
                from PIL import Image
                import sys
                if sys.version_info[:2] == (3, 10):
                    from sklearn.linear_model import LinearRegression
                    from scipy.integrate import quad
                    assert abs(quad(lambda x: x*x, 0, 1)[0] - 1/3) < 1e-6
                    assert np.isclose(LinearRegression().fit([[1],[2]], [2,4]).predict([[3]])[0], 6)
                sns.heatmap(pd.DataFrame([[1,2],[3,4]]))
                plt.show()
                go.Figure(go.Bar(y=[1,2])).show()
            """.trimIndent()
            try {
                val result = session.execute("main.py", code, { kind, text, _ ->
                    if (kind == 3) charts.add(text)
                    if (kind == 1) errors.add(text)
                }) { "" }
                assertEquals(errors.joinToString("\n"), 0, result)
                assertEquals(listOf("png", "html"), charts.map { it.substringAfterLast('.') })
                for (chart in charts) check(java.io.File(context.cacheDir, "charts/$chart").length() > 0)
            } finally {
                session.close()
            }
        }
    }

    @Test fun nativeScriptInputAndRepl() = runBlocking {
        withContext(Dispatchers.Main) {
            val session = CPythonSession(InstrumentationRegistry.getInstrumentation().targetContext)
            val output = mutableListOf<String>()
            val emit = { _: Int, text: String, _: Int -> output.add(text); Unit }
            try {
                assertEquals(0, session.execute("main.py",
                    "import sys\nassert sys.version_info[:2] == tuple(map(int, '${BuildConfig.PYTHON_VERSION}'.split('.')))\nx = int(input('Value'))\nprint(x)",
                    emit) { "41" })
                assertEquals(0, session.execute("", "x + 1", emit) { "" })
                assertEquals(listOf("41", "42"), output)
                assertEquals(2, session.execute("main.py", "x = 1\nx / 0", emit) { "" })
            } finally {
                session.close()
            }
        }
    }
}
