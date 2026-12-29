package com.example.python

import java.io.File
import java.io.Writer
import java.util.Locale
import kotlin.math.*

private fun escapeSvg(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
private fun paint(c: Long) = "#" + (c and 0xffffffL).toString(16).padStart(6,'0')

internal fun saveSvg(figure: PyPlotFigure, file: File) {
    file.bufferedWriter().use { out ->
        out.write("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1200 820" width="1200" height="820" font-family="sans-serif" fill="#ced9eb">""")
        out.panel(figure)
        out.write("</svg>")
    }
}

private fun Writer.panel(fig: PyPlotFigure) {
    fun text(x: Double,y: Double,s: String,size: Int=19,anchor: String="middle") {
        write("""<text x="$x" y="$y" text-anchor="$anchor" font-size="$size">${escapeSvg(s)}</text>""")
    }
    write("""<rect width="1200" height="820" fill="#0f172a"/>""")
    text(600.0,48.0,fig.title,32)
    if (fig.panels.isNotEmpty()) {
        val w = 1200.0/fig.columns
        val top = if (fig.title.isEmpty()) 0.0 else 60.0
        val h = (820-top)/(fig.panels.size/fig.columns)
        fig.panels.forEachIndexed { i,p ->
            write("""<svg x="${(i%fig.columns)*w}" y="${top+i/fig.columns*h}" width="$w" height="$h" viewBox="0 0 1200 820">""")
            panel(p)
            write("</svg>")
        }
        return
    }
    val palette = PyPlotModuleFactory.DEFAULT_PALETTE
    val bars = fig.series.filterIsInstance<PlotSeries.Bar>()
    val horizontal = bars.isNotEmpty() && bars.all { it.horizontal }
    val (xmin,xmax,ymin,ymax) = PlotBitmapExporter.computeBounds(fig,bars.isNotEmpty() && !horizontal,horizontal)
    fun x(v: Double) = 110.0 + (v-xmin)*1020/(xmax-xmin)
    fun y(v: Double) = 710.0 - (v-ymin)*620/(ymax-ymin)
    fun line(x1: Double,y1: Double,x2: Double,y2: Double,c: String,dash: Boolean=false) {
        val style = if (dash) "stroke-dasharray='10 6'" else ""
        write("""<line x1="$x1" y1="$y1" x2="$x2" y2="$y2" stroke="$c" stroke-width="2" $style/>""")
    }
    fun rect(x1: Double,y1: Double,x2: Double,y2: Double,c: String) {
        write("""<rect x="${min(x1,x2)}" y="${min(y1,y2)}" width="${abs(x2-x1)}" height="${abs(y2-y1)}" fill="$c"/>""")
    }
    fun point(x1: Double, y1: Double,r: Double,c: String) {
        write("""<circle cx="$x1" cy="$y1" r="$r" fill="$c"/>""")
    }
    if (fig.series.singleOrNull() !is PlotSeries.Pie) {
        for (i in 0..5) {
            val px = 110.0+i*204
            val py = 710.0-i*124
            if (fig.showGrid) {
                line(px,90.0,px,710.0,"#28364d")
                line(110.0,py,1130.0,py,"#28364d")
            }
            if (bars.isEmpty() || horizontal)
                text(px,744.0,String.format(Locale.ROOT,"%.4g",xmin+(xmax-xmin)*i/5))
            if (!horizontal)
                text(100.0,py+6,String.format(Locale.ROOT,"%.4g",ymin+(ymax-ymin)*i/5),18,"end")
        }
        line(110.0,90.0,110.0,710.0,"#8293ae")
        line(110.0,710.0,1130.0,710.0,"#8293ae")
        text(620.0,795.0,fig.xLabel,23)
        write("""<text transform="translate(22 400) rotate(-90)" text-anchor="middle" font-size="23">${escapeSvg(fig.yLabel)}</text>""")
    }
    for (ref in fig.refLines) {
        val c = paint(ref.colorHex ?: 0xffbbbbbbL)
        if (ref.isHorizontal) line(110.0,y(ref.value),1130.0,y(ref.value),c,ref.dashed)
        else line(x(ref.value),90.0,x(ref.value),710.0,c,ref.dashed)
    }
    fig.series.forEachIndexed { index,s ->
        val argb = s.colorHex ?: palette[index%palette.size]
        val c = paint(argb)
        write("""<g opacity="${(argb ushr 24 and 255)/255.0}">""")
        when (s) {
            is PlotSeries.Line -> {
                val tag = if (s.filled) "polygon" else "polyline"
                val style = if (s.dashed) "stroke-dasharray='10 6'" else ""
                write("""<$tag stroke="$c" fill="${if (s.filled) c else "none"}" stroke-width="${s.lineWidth}" $style points="""" )
                for (i in s.x.indices) if (s.x[i].isFinite() && s.y[i].isFinite()) write("${x(s.x[i])},${y(s.y[i])} ")
                write("\"/>")
                if (s.showMarkers) for (i in s.x.indices) point(x(s.x[i]),y(s.y[i]),5.0,c)
            }
            is PlotSeries.Scatter -> for (i in s.x.indices) point(x(s.x[i]),y(s.y[i]),s.radius.toDouble(),c)
            is PlotSeries.Image -> for (i in s.pixels.indices) {
                if (s.pixels[i] == 0L) continue
                val r = i/s.cols
                val j = i%s.cols
                rect(x(j-0.5),y(r-0.5),x(j+0.5),y(r+0.5),paint(s.pixels[i]))
            }
            is PlotSeries.Bar -> s.values.forEachIndexed { i,v ->
                if (s.horizontal) {
                    rect(x(0.0),y(i+0.1),x(v),y(i+0.9),c)
                    text(100.0,y(i+0.5),s.categories[i],17,"end")
                } else {
                    rect(x(i+0.1),y(0.0),x(i+0.9),y(v),c)
                    text(x(i+0.5),744.0,s.categories[i])
                }
            }
            is PlotSeries.Hist -> for (i in s.counts.indices)
                rect(x(s.binEdges[i]),y(0.0),x(s.binEdges[i+1]),y(s.counts[i]),c)
            is PlotSeries.Pie -> {
                val total = s.values.sum()
                var angle = -PI/2
                for ((i,v) in s.values.withIndex()) {
                    if (total <= 0 || v <= 0) continue
                    val end = angle+2*PI*v/total
                    val shade = paint(palette[i%palette.size])
                    if (v == total) point(600.0,410.0,280.0,shade)
                    else write("""<path fill="$shade" d="M600 410 L${600+280*cos(angle)} ${410+280*sin(angle)} A280 280 0 ${if (v>total/2) 1 else 0} 1 ${600+280*cos(end)} ${410+280*sin(end)} Z"/>""")
                    val mid = (angle+end)/2
                    text(600+325*cos(mid),410+325*sin(mid),s.labels.getOrNull(i).orEmpty())
                    angle=end
                }
            }
        }
        write("</g>")
        if (fig.showLegend && !s.label.isNullOrEmpty()) {
            point(930.0,105.0+index*25,6.0,c)
            text(948.0,111.0+index*25,s.label.orEmpty(),18,"start")
        }
    }
}
