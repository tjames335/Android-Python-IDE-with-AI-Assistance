import os
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main/python"))
from pypocket_runtime import execute


class ScienceTest(unittest.TestCase):
    def emit(self, kind, text, line):
        if kind == 3:
            self.charts.append(text)
        elif kind == 1:
            print(text, file=sys.__stderr__)

    def test_scientific_script(self):
        self.charts = []
        with tempfile.TemporaryDirectory() as folder:
            previous = os.getcwd()
            try:
                code = """
import numpy as np, pandas as pd
from scipy.integrate import quad
from sklearn.linear_model import LinearRegression
import sympy, openpyxl
from PIL import Image
assert abs(quad(lambda x: x*x, 0, 1)[0] - 1/3) < 1e-6
assert np.isclose(LinearRegression().fit([[1],[2]], [2,4]).predict([[3]])[0], 6)
import seaborn as sns
import matplotlib.pyplot as plt
sns.heatmap(pd.DataFrame([[1,2],[3,4]]))
plt.show()
import plotly.graph_objects as go
go.Figure(go.Bar(y=[1,2])).show()
"""
                self.assertEqual(0, execute(folder, "main.py", code, self, folder))
                self.assertEqual(0, execute(folder, "", "go.Figure().show()", self, folder))
                paths = [Path(folder, "charts", name) for name in self.charts]
                self.assertEqual([".png", ".html", ".html"], [p.suffix for p in paths])
                self.assertTrue(paths[0].read_bytes().startswith(b"\x89PNG"))
                self.assertIn("Plotly.newPlot", paths[1].read_text(encoding="utf-8"))
            finally:
                os.chdir(previous)


if __name__ == "__main__":
    unittest.main()
