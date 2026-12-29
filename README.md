# PyPocket

Android Python editor with two offline engines, a console, scientific libraries, plots, a file explorer and an AI assistant.

## Choose a Python engine

Open **Editor Settings** and turn on **CPython** for the current editor session. The setting controls both Run and the console. A new editor session defaults to Kotlin. Switch engines while idle. Switching clears console variables. PyPocket never retries a failed script on another engine, so file writes and other side effects aren't repeated.

- **Kotlin** implements a Python subset with the built-in scientific APIs and plot viewer described below.
- **CPython** runs in a private Android service using Chaquopy. The standard build targets Python 3.11. Both builds include NumPy, pandas, Matplotlib, Seaborn, Plotly, SymPy, openpyxl and Pillow alongside the Android standard library.
- **Scientific build** targets Python 3.10 to include SciPy and scikit-learn on 32-bit and 64-bit ARM and x86. Use Python 3.10 syntax and single-process workloads. Some Seaborn functions such as kernel density estimation need SciPy. The two APKs share the application ID and replace each other. There is no runtime pip installer.

Use `plt.show()` for a Matplotlib or Seaborn image and `fig.show()` for an interactive offline Plotly chart. The Plots tab keeps up to eight recent CPython charts in the app cache, with a limit of 24 MiB per chart. Save a permanent copy with `plt.savefig("chart.png")` before show or `fig.write_html("chart.html")`. Network-based map tiles are unavailable in the offline viewer.

```python
import seaborn as sns
import matplotlib.pyplot as plt
import plotly.graph_objects as go

sns.heatmap([[1, 2], [3, 4]], annot=True)
plt.show()
go.Figure(go.Bar(x=["A", "B"], y=[2, 5])).show()
```

**Only run trusted code in CPython.** It has the app's permissions, including access to private app files and the network. The separate process lets Stop interrupt native work. It is not a security sandbox. Stopping CPython ends its console session and may interrupt file writes.

Scripts start in the workspace root and can import saved modules from the script directory and workspace. Each Run creates a new main namespace. The console retains that namespace after Run. For example, run `from fractions import Fraction` followed by `x = Fraction(1, 3)` in a script, then enter `x + x` in the console to see `Fraction(2, 3)`.

The Android app connects directly to Gemini. Editing, Python execution, files, the console and plots work offline.

## Scientific Python in the Kotlin interpreter

PyPocket implements a subset of these APIs locally. For example, the following script solves two simultaneous equations, calculates a moving average and plots the result.

```python
import numpy as np
import pandas as pd
import matplotlib.pyplot as plt

print(np.linalg.solve([[2, 1], [1, 1]], [5, 3]).tolist())
df = pd.DataFrame({"day": [1, 2, 3, 4], "sales": [5, 9, 3, 7]})
trend = df["sales"].rolling(2, min_periods=1).mean()
print(trend.tolist())
plt.fill_between(df["day"], trend, alpha=0.35)
plt.plot(df["day"], trend)
plt.show()
```

The solution is `[2.0, 1.0]` and the trend is `[5.0, 7.0, 6.0, 5.0]`.

| Feature | Supported inputs and limits |
| --- | --- |
| `np.linalg` | Real square matrices for `det`, `inv`, and `solve`. The right side may be a vector or matrix. Singular solves raise `ValueError`. The eigenvalue functions accept real symmetric matrices only. `norm` uses the Euclidean or Frobenius norm. |
| Arrays | Nested rectangular inputs, explicit axis permutations, trailing-axis broadcasting, dense and sparse N-dimensional `meshgrid`, integer and slice selection, masks and paired one-dimensional indexes. The same selections support assignment. Copies preserve the input dtype. Full mixed-index, view and assignment semantics are incomplete. |
| Array operations | Real-valued `dot` contracts axes and `matmul` broadcasts matrix batches. `where` returns per-axis coordinates or broadcasts the condition and both choices. Reductions and sorting accept a single axis, including negative axes. `corrcoef` accepts vectors or matrices with variables in rows or columns. |
| Numeric types | `array`, `asarray`, `zeros`, `ones`, `full`, `empty`, `arange`, `linspace` and `astype` support explicit bool, int8/16/32/64, uint8/16/32 and float32/64 conversions. Storage is double-backed, with exact integer conversions limited to ±(2⁵³−1). Default numeric arrays remain float64. Type promotion is partial. |
| Complex numbers | Imaginary literals such as `3+4j`, numeric `complex(real, imag)`, 1D complex128 arrays, arithmetic, magnitudes, conjugates, angles, real and imaginary parts. Multidimensional complex arrays and full complex linear algebra are unavailable. |
| Polynomials | Coefficients in descending degree order for `polyval`, `polyadd`, `polysub`, `polymul`, `polyder`, and `polyint`. Differentiation and integration accept nonnegative orders. Integration accepts a scalar constant or one constant per step. |
| `np.fft` | One-dimensional `fft`, `ifft`, `rfft`, `irfft`, `fftfreq`, and `rfftfreq`. Use `.real`, `.imag`, or `np.abs` on spectra. Complex arithmetic is limited. Power-of-two lengths use radix-2 FFT. Other lengths use Bluestein’s algorithm with a direct transform fallback when scratch memory is limited. Pass the original `n` to `irfft` for odd lengths. |
| Table selection | Read and update existing cells with `loc` and `iloc` on Series and DataFrames, including lists and inclusive string or numeric label slices with existing endpoints. Assignment uses positions, without automatic Series label alignment. |
| Indexes | `MultiIndex.from_tuples`, `from_product`, `from_arrays`, full tuple lookup, `get_level_values`, `set_index` and `reset_index`. Partial-key slicing, column MultiIndex and level-aware aggregation are incomplete. |
| Combining tables | `merge` supports shared key names and inner, left, right and outer joins. `join` matches the right index. Missing cells use `None`. Row order can differ from pandas. |
| Reshaping | Use named `index`, `columns`, and `values` with a single column each for `pivot` and `pivot_table`. Aggregations include mean, sum, count, min and max. Output column labels are strings. |
| Analysis | `DataFrame.apply` for scalar results along either axis. Numeric Series and DataFrames support fixed-size `rolling` and `expanding` with `min_periods` and sum, mean, count, min or max. |
| JSON | `pd.read_json` reads workspace files with records, line-delimited records or columns. |
| Excel | `pd.read_excel("data.xlsx", sheet_name=0)` and `df.to_excel("data.xlsx", index=False)` for basic values. Saving replaces the workbook with one sheet. Reading accepts a sheet name or number and up to 8 MiB of uncompressed XML. Formulas use cached values only. Legacy XLS, formatting, formulas, Excel date conversion, and external links are unsupported. |
| Dates | `date_range`, `to_datetime`, duration-based `rolling`, and `resample` use UTC ISO strings and fixed intervals in ms, s, min, h, D or W. Timed rolling uses (start, end] on increasing dates. Resampling anchors bins at midnight on the first day. Calendar offsets, time zones and full Timestamp objects are unsupported. |
| Charts | `imshow` accepts a numeric matrix with upper or lower origin. Color maps approximate viridis, gray, hot and coolwarm. `contour(Z, levels=...)` uses unit grid spacing. `fill_between` accepts equal-length curves or scalar boundaries. Vertical `boxplot` and `violinplot` accept samples or groups of samples. |
| Subplots | Use `plt.subplots(2, 2)` with `axes[0, 1]`, `plt.subplot(221)` or `fig.add_subplot(2, 2, 1)`. A figure has a single fixed grid of up to 100 axes. |
| 3D | `fig.add_subplot(111, projection="3d")` supports projected lines, points, wireframes and surfaces. Call `view_init(elev=..., azim=...)` before plotting. This is a fixed orthographic projection without interactive rotation. |
| Animation | `matplotlib.animation.FuncAnimation` takes 1–300 finite frames, an interval in milliseconds and a repeat flag. The callback runs eagerly. Use `ax.clear()` and redraw, or change a line with `set_data`, `set_xdata` or `set_ydata`. Large sequences consume more memory. Playback is in the app only. |
| Export | Use `plt.savefig` or `fig.savefig` with a workspace filename ending in .png, .svg or .pdf. Animated figures export a still frame. The SVG renderer has independent styling. |

These implementations run in Kotlin. They do not load CPython, native Python packages or pip. Many upstream APIs and optional arguments remain unsupported. Some optional styling arguments have no effect.

For example, this script builds a two-panel figure and saves the same data as an Excel workbook.

```python
import pandas as pd
import matplotlib.pyplot as plt

dates = pd.date_range("2024-02-28", periods=4, freq="D")
df = pd.DataFrame({"sales": [5, 9, 3, 7]}, index=dates)
df.loc["2024-02-29", "sales"] = 10
df.to_excel("daily.xlsx", index_label="day")
fig, axes = plt.subplots(1, 2)
axes[0].plot(df["sales"])
axes[0].set_title("Daily sales")
axes[1].plot(df["sales"].rolling("2D").mean())
axes[1].set_title("Two-day mean")
fig.savefig("daily.svg")
plt.show()
```

## Testing with other users

On the Windows account that holds the signing key, run `.\build-secure-release.ps1` to build `apk/release.apk`. Share only the signed APK. Before switching to a build signed with a different key, export your files. Uninstalling the previous app deletes its local data.

For AI, open Editor Settings, enter your own Gemini API key and tap Done. The app encrypts the key on the device. You can remove it from the same screen. AI requests send prompts and relevant file content to Gemini.

Check editing and autosave across tabs, close/reopen, folder rename/delete with open files, import/export, images, Python run/stop/input, REPL, plots, AI actions, rotation, and offline behavior. The automated tests cover the runtime and the reliability fixes, but a real-device pass remains useful.

The AI assistant can create new text files from ordinary prompts, including inside folders. For example: “Create `utils/helpers.py` with a function that adds two numbers” or “Create an empty `tests/__init__.py`.” Missing folders are created automatically; existing files are not overwritten. With Auto-Edit on, creation happens automatically and the chat reports the created paths after saving. With it off, use the proposal's Create file(s) button. Empty files stay zero bytes, and non-Python or extensionless filenames are preserved.

You can also prompt “Delete `utils/old.py`” or “Delete the `scratch` folder and its contents.” With Auto-Edit on, the assistant deletes the requested workspace entries and reports completion; with it off, use Delete in the proposal. Folder deletion removes its contents. The workspace root, paths outside it, and internal workspace metadata are protected. Open tabs for deleted files are closed and their autosaves are cancelled. Stopping an unfinished proposal does not execute it; stopping a batch leaves already completed deletions in place.

The selected file is default context, not a restriction on chat prompts. Ask “Edit `utils/helpers.py` and update `main.py` to use it,” “Change `config/settings.json`,” or “Rename `old_utils` to `utils` and update imports.” The assistant can inspect workspace folders and read unopened text files before proposing edits, then apply multiple edits and file/folder moves. It can also create empty folders. Folder moves preserve their contents and remap open tabs/autosaves. Existing move destinations are not overwritten. Text edits check the file version read by the assistant; if it has changed, ask the assistant to read it again. With Auto-Edit off, review and use Apply workspace changes. Inspection supports text files up to 64 KiB each, 20 paths per read, and 20 changes per proposal; large tasks can be split into smaller requests.

Ordinary chat applies file edits through explicit workspace proposals; plain Python code examples are not automatically written into the context file. Existing selected-file quick actions and manual code Insert/Replace/Apply controls remain available.

## Build and verify

Use Android Studio with JDK 21 and Android SDK platform 36.1. Set `sdk.dir` in your ignored `local.properties` or set `ANDROID_HOME`. Keep the application ID unchanged for installed app updates. Install the matching build Python (3.11 or 3.10) with venv support. Pass `-PbuildPythonPath=...` with the path to the executable if Gradle cannot find it. Build the two variants sequentially. The first build downloads dependencies.

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain
.\gradlew.bat -PfullScience=true assembleDebug --console=plain
# Optional smaller APK for a single architecture
.\gradlew.bat -PfullScience=true -PdeviceAbi=arm64-v8a assembleDebug
python -B app/src/test/python/test_runtime.py
# On a desktop with all ten scientific libraries installed
python -B app/src/test/python/test_science.py
# With an Android device or emulator connected
.\gradlew.bat connectedDebugAndroidTest
```

On macOS/Linux use `bash gradlew`. CI runs these checks on pushes and pull requests. The debug APK is in `app/build/outputs/apk/debug/`.

For local debug builds only, you can set `GEMINI_API_KEY` in an ignored `.env` file. A debug APK embeds this key. Keep it private.

## Reliability changes

Workspace paths now reject traversal and protect the root. Editor writes use atomic replacement. Saves preserve newer edits arriving during disk IO. Each tab has an independent autosave timer; backgrounding requests a save of all dirty tabs. Folder renames remap open child tabs and autosaves. Import/duplicate preserve binary bytes. REPL shares the script execution guard and stop action. The manifest blocks cleartext traffic.

