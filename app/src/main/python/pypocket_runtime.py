"""Entry point for the private Android CPython service."""
import builtins
from collections import deque
import contextlib
import io
import linecache
import os
import sys
import traceback
import types
import pypocket_charts

_session = None
_workspace = None
_repl_sources = deque()
_repl_id = 0


class Output(io.TextIOBase):
    def __init__(self, console, kind):
        self.console, self.kind, self.pending = console, kind, ""

    @property
    def encoding(self):
        return "utf-8"

    def writable(self):
        return True

    def write(self, text):
        parts = (self.pending + text).split("\n")
        self.pending = parts.pop()
        for line in parts:
            self.send(line)
        while len(self.pending) >= 8192:
            self.send(self.pending[:8192])
            self.pending = self.pending[8192:]
        return len(text)

    def send(self, line):
        for start in range(0, max(1, len(line)), 8192):
            self.console.emit(self.kind, line[start:start + 8192], 0)

    def flush(self):
        if self.pending:
            self.send(self.pending)
            self.pending = ""


class Input(io.TextIOBase):
    def __init__(self, console):
        self.console = console
        self.pending = ""

    def readable(self):
        return True

    def read(self, size=-1):
        # The Android console supplies whole lines and has no EOF action.
        if size is None or size < 0:
            return self.readline()
        chunks = []
        while size:
            chunk = self.readline(size)
            if not chunk:
                break
            chunks.append(chunk)
            size -= len(chunk)
        return "".join(chunks)

    def readline(self, size=-1):
        if size == 0:
            return ""
        if not self.pending:
            self.pending = str(self.console.readLine("")) + "\n"
        end = len(self.pending) if size < 0 else size
        result, self.pending = self.pending[:end], self.pending[end:]
        return result


def execute(root, path, source, console, cache=None):
    global _session, _workspace, _repl_id
    if path:
        filename = os.path.join(root, path)
        while _repl_sources:
            linecache.cache.pop(_repl_sources.popleft(), None)
    else:
        _repl_id += 1
        filename = f"<repl-{_repl_id}>"
        # Bound traceback history in long-lived interactive sessions.
        if len(_repl_sources) >= 256:
            linecache.cache.pop(_repl_sources.popleft(), None)
        _repl_sources.append(filename)
    if path or _session is None:
        if _workspace:
            for name, mod in list(sys.modules.items()):
                if str(getattr(mod, "__file__", "")).startswith(_workspace + os.sep):
                    sys.modules.pop(name, None)
        _workspace = root
        os.chdir(root)
        sys.dont_write_bytecode = True
        sys.path[:] = [os.path.dirname(filename) if path else root, root] + [
            p for p in sys.path if p != root and not p.startswith(root + os.sep)]
        sys.argv = [filename]
        _session = sys.modules["__main__"] = types.ModuleType("__main__")
        if path:
            _session.__file__ = filename

    out, err = Output(console, 0), Output(console, 1)
    old_input, old_stdin, old_hook = builtins.input, sys.stdin, sys.displayhook

    def ask(prompt=""):
        out.flush()
        err.flush()
        return str(console.readLine(str(prompt)[-8192:]))

    def display(value):
        if value is not None:
            builtins._ = value
            result = repr(value)
            out.flush()
            err.flush()
            Output(console, 2).send(result)

    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        builtins.input, sys.stdin, sys.displayhook = ask, Input(console), display
        try:
            if cache:
                pypocket_charts.start(cache, console, vars(_session), bool(path))
            linecache.cache[filename] = (len(source), None, source.splitlines(True), filename)
            exec(compile(source, filename, "exec" if path else "single"), vars(_session))
            return 0
        except BaseException as exc:
            if isinstance(exc, SystemExit) and exc.code in (None, 0):
                return 0
            out.flush()
            err.flush()
            tb = exc.__traceback__.tb_next
            line = next((f.lineno for f in reversed(traceback.extract_tb(tb))
                         if f.filename == filename), 0)
            if isinstance(exc, SyntaxError) and exc.filename == filename:
                line = exc.lineno or 0
            for part in traceback.format_exception(type(exc), exc, tb):
                for row in part.splitlines():
                    console.emit(1, row[:8192], line)
            return line or -1
        finally:
            pypocket_charts.finish()
            builtins.input, sys.stdin, sys.displayhook = old_input, old_stdin, old_hook
            out.flush()
            err.flush()
