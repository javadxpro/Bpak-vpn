package com.bpak.vpn.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bpak.vpn.util.LogBus

/** Live download-speed chart drawn without any charting dependency. */
class SpeedChartView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private var values: List<Long> = emptyList()

    fun submit(values: List<Long>) { this.values = values; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = Theme.current
        canvas.drawColor(p.surface)
        grid.color = p.divider
        line.color = p.primary
        fill.color = Color.argb(45, Color.red(p.primary), Color.green(p.primary), Color.blue(p.primary))
        val w = width.toFloat(); val h = height.toFloat()
        for (i in 1..3) {
            val y = h * i / 4f
            canvas.drawLine(0f, y, w, y, grid)
        }
        if (values.size < 2) return
        val max = (values.maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat() * 1.2f
        val step = w / (values.size - 1).coerceAtLeast(1)
        val points = values.mapIndexed { i, v -> i * step to h - (v / max) * h * 0.9f }
        val path = android.graphics.Path().apply {
            moveTo(points.first().first, h)
            points.forEach { (x, y) -> lineTo(x, y) }
            lineTo(points.last().first, h)
            close()
        }
        canvas.drawPath(path, fill)
        for (i in 1 until points.size) {
            canvas.drawLine(points[i - 1].first, points[i - 1].second, points[i].first, points[i].second, line)
        }
    }
}

/** Scrollable, redacted diagnostic log view. */
class LogView(context: Context) : LinearLayout(context) {
    private val text = TextView(context).apply {
        setTextColor(Theme.current.muted)
        textSize = 11f
        typeface = android.graphics.Typeface.MONOSPACE
    }
    private val scroller = ScrollView(context).apply { addView(this@LogView.text) }
    private val listener: () -> Unit = {
        post {
            val lines = LogBus.snapshot().takeLast(200)
            text.text = lines.joinToString("\n")
            scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
        }
    }

    init {
        orientation = VERTICAL
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(240)))
        LogBus.addListener(listener)
        listener()
    }

    override fun onDetachedFromWindow() {
        LogBus.removeListener(listener)
        super.onDetachedFromWindow()
    }
}
