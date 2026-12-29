"""Matplotlib Agg backend with an Android console display target."""
from matplotlib.backends.backend_agg import FigureCanvasAgg
from matplotlib.backend_bases import FigureManagerBase
from matplotlib._pylab_helpers import Gcf
from pypocket_charts import publish


class FigureManager(FigureManagerBase):
    def show(self):
        publish(".png", lambda path: self.canvas.figure.savefig(path, format="png"))


class FigureCanvas(FigureCanvasAgg):
    manager_class = FigureManager


def show(*, block=None):
    for manager in Gcf.get_all_fig_managers():
        manager.show()
        if block is not False:
            Gcf.destroy(manager)
