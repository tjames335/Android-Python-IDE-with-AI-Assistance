import os
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main/python"))
from pypocket_runtime import execute


class RuntimeTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        self.root = tmp.name
        self.events = []

    def emit(self, kind, text, line):
        self.events.append((kind, text, line))

    def readLine(self, prompt):
        self.events.append(("prompt", prompt))
        return "42"

    def run_script(self, source):
        return execute(self.root, "main.py", source, self)

    def test_script_and_repl(self):
        Path(self.root, "helper.py").write_text("number = 7")
        self.assertEqual(0, self.run_script(
            "from helper import number\nfrom pathlib import Path\n"
            "x = int(input('Value? '))\nprint(x)\nPath('result').write_text(str(x))"))
        self.assertEqual("42", Path(self.root, "result").read_text())
        self.assertEqual(0, execute(self.root, "", "x + number", self))
        self.assertEqual([("prompt", "Value? "), (0, "42", 0), (2, "49", 0)], self.events)
        self.assertEqual(0, self.run_script("assert 'x' not in globals()"))

    def test_tracebacks(self):
        self.assertEqual(2, self.run_script("x = 1\nx / 0"))
        self.assertIn("ZeroDivisionError", self.events[-1][1])
        self.assertEqual(1, self.run_script("if :"))
        self.assertEqual(0, self.run_script("raise SystemExit(0)"))

    def test_chart_hooks_keep_repl_input_and_last_result(self):
        self.assertEqual(0, execute(self.root, "main.py", "def ask(): return input('x')", self, self.root))
        other = RuntimeTest()
        other.events = []
        self.assertEqual(0, execute(self.root, "", "int(ask())", other, self.root))
        self.assertEqual(0, execute(self.root, "", "_ + 1", other, self.root))
        self.assertEqual([("prompt", "x"), (2, "42", 0), (2, "43", 0)], other.events)

    def test_stdin_reads_share_pending_characters(self):
        self.assertEqual(0, self.run_script(
            "import sys\ns = sys.stdin\nassert s.read(0) == ''\n"
            "assert s.read(1) == '4'\nassert s.readline(1) == '2'\n"
            "assert s.read(2) == '\\n4'\nassert s.readline() == '2\\n'"))
        self.assertEqual([("prompt", "")] * 2, self.events)

    def test_repl_traceback_retains_definition(self):
        self.run_script("pass")
        self.assertEqual(0, execute(self.root, "", "def bad(): 1/0\n", self))
        self.assertEqual(1, execute(self.root, "", "bad()", self))
        lines = [text.strip() for kind, text, _ in self.events if kind == 1]
        self.assertIn("bad()", lines)
        self.assertIn("def bad(): 1/0", lines)

    def test_repl_flushes_before_result(self):
        self.run_script("pass")
        self.assertEqual(0, execute(self.root, "", 'print("a", end=""); 2', self))
        self.assertEqual([(0, "a", 0), (2, "2", 0)], self.events)

    def test_streams(self):
        self.assertEqual(0, self.run_script(
            "import sys\nprint('error', file=sys.stderr)\nprint(sys.stdin.readline().strip(), end='')"))
        self.assertEqual([(1, "error", 0), ("prompt", ""), (0, "42", 0)], self.events)


if __name__ == "__main__":
    unittest.main()
