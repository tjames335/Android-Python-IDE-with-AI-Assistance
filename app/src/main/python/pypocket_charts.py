"""Offline renderers for CPython. Import plotting dependencies only on demand."""
import builtins
import os
from pathlib import Path
import sys
import tempfile

_console = None
_folder = None


def start(cache, console, namespace, reset):
    global _console, _folder
    _folder = Path(cache) / "charts"
    _folder.mkdir(parents=True, exist_ok=True)
    _console = console
    os.environ.setdefault("MPLCONFIGDIR", str(Path(cache) / "matplotlib"))
    os.environ.setdefault("MPLBACKEND", "module://pypocket_mpl")
    os.environ.setdefault("JOBLIB_MULTIPROCESSING", "0")
    if reset and "matplotlib.pyplot" in sys.modules:
        sys.modules["matplotlib.pyplot"].close("all")
    # Existing REPL functions keep a reference to this dictionary. Always
    # reconnect input and the last expression to the current Binder callback.
    bindings = namespace.setdefault("__builtins__", dict(vars(builtins), __import__=_chart_import))
    if isinstance(bindings, dict):
        bindings["input"] = builtins.input
        if hasattr(builtins, "_"):
            bindings["_"] = builtins._


def finish():
    global _console
    _console = None


def _chart_import(name, globals=None, locals=None, fromlist=(), level=0):
    module = builtins.__import__(name, globals, locals, fromlist, level)
    if name == "plotly" or name.startswith("plotly."):
        import plotly.io as pio
        if "pypocket" not in pio.renderers:
            from plotly.io._base_renderers import ExternalRenderer

            class PocketRenderer(ExternalRenderer):
                def render(self, fig_dict):
                    publish(".html", lambda path: pio.write_html(
                        fig_dict, str(path), include_plotlyjs=True, auto_open=False,
                        config={"responsive": True, "scrollZoom": True}))

            pio.renderers["pypocket"] = PocketRenderer()
            pio.renderers.default = "pypocket"
    return module


def publish(suffix, write):
    if _console is None:
        raise RuntimeError("No active PyPocket console")
    with tempfile.NamedTemporaryFile(dir=_folder, suffix=suffix, delete=False) as stream:
        path = Path(stream.name)
    try:
        write(path)
        if path.stat().st_size > 24 * 1024 * 1024:
            raise ValueError("Chart exceeds 24 MiB. Save it to a workspace file instead.")
        _console.emit(3, path.name, 0)
    except BaseException:
        path.unlink(missing_ok=True)
        raise
    for old in sorted(_folder.glob("tmp*"), key=lambda p: p.stat().st_mtime_ns, reverse=True)[8:]:
        if old.suffix in (".png", ".html"):
            old.unlink(missing_ok=True)
