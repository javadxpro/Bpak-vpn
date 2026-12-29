package com.bpak.vpn.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bpak.vpn.core.ConnectionState
import com.bpak.vpn.util.LogBus
import com.bpak.vpn.util.VpnSnapshot
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Live download-speed chart with eased updates and a smooth cubic curve. */
class SpeedChartView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(1).toFloat() }
    private var fromValues = FloatArray(0)
    private var toValues = FloatArray(0)
    private var progress = 1f
    private var submitted: List<Long> = emptyList()
    private var animator: ValueAnimator? = null

    init {
        line.strokeWidth = context.dp(2).toFloat()
        contentDescription = "Live download speed chart"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun submit(values: List<Long>) {
        val next = values.takeLast(60).map { it.coerceAtLeast(0L) }
        if (next == submitted) return
        submitted = next
        val current = currentValues()
        val incoming = FloatArray(next.size) { next[it].toFloat() }
        val count = max(current.size, incoming.size).coerceAtMost(60)
        if (count == 0) {
            fromValues = FloatArray(0)
            toValues = FloatArray(0)
            progress = 1f
            animator?.cancel()
            animator = null
            contentDescription = "Live download speed chart. No traffic samples yet."
            invalidate()
            return
        }
        fromValues = resample(current, count)
        toValues = resample(incoming, count)
        animator?.cancel()
        if (!context.uiMotionEnabled() || current.isEmpty()) {
            progress = 1f
        } else {
            progress = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320L
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        val latest = next.lastOrNull() ?: 0L
        contentDescription = "Live download speed chart. Current download speed ${formatBytes(latest)} per second."
        invalidate()
    }

    private fun currentValues(): FloatArray {
        if (fromValues.isEmpty() || toValues.isEmpty()) return toValues
        return FloatArray(toValues.size) { index ->
            val start = fromValues[index]
            val end = toValues[index]
            start + (end - start) * progress
        }
    }

    private fun resample(values: FloatArray, size: Int): FloatArray {
        if (size <= 0) return FloatArray(0)
        if (values.isEmpty()) return FloatArray(size)
        if (values.size == size) return values.copyOf()
        if (size == 1) return floatArrayOf(values.last())
        return FloatArray(size) { i ->
            val position = i.toFloat() * (values.size - 1) / (size - 1)
            val low = position.toInt().coerceIn(0, values.lastIndex)
            val high = (low + 1).coerceAtMost(values.lastIndex)
            val fraction = position - low
            values[low] + (values[high] - values[low]) * fraction
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val palette = Theme.current
        canvas.drawColor(palette.surface)
        grid.color = palette.divider
        line.color = palette.primary
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        for (i in 1..3) {
            val y = h * i / 4f
            canvas.drawLine(0f, y, w, y, grid)
        }
        val values = currentValues()
        if (values.size < 2) {
            fill.color = palette.muted
            fill.textSize = context.dp(12).toFloat()
            canvas.drawText("Waiting for traffic samples", context.dp(6).toFloat(), h * 0.55f, fill)
            return
        }
        val maxValue = (values.maxOrNull() ?: 1f).coerceAtLeast(1f) * 1.18f
        val points = ArrayList<Pair<Float, Float>>(values.size)
        val xStep = w / (values.size - 1).coerceAtLeast(1)
        for (i in values.indices) {
            val x = i * xStep
            val normalized = (values[i] / maxValue).coerceIn(0f, 1f)
            val y = h - normalized * h * 0.88f - h * 0.04f
            points += x to y
        }
        val curve = Path().apply {
            moveTo(points.first().first, points.first().second)
            for (i in 0 until points.lastIndex) {
                val p0 = points[(i - 1).coerceAtLeast(0)]
                val p1 = points[i]
                val p2 = points[i + 1]
                val p3 = points[(i + 2).coerceAtMost(points.lastIndex)]
                val c1x = p1.first + (p2.first - p0.first) / 6f
                val c1y = p1.second + (p2.second - p0.second) / 6f
                val c2x = p2.first - (p3.first - p1.first) / 6f
                val c2y = p2.second - (p3.second - p1.second) / 6f
                cubicTo(c1x, c1y, c2x, c2y, p2.first, p2.second)
            }
        }
        val area = Path(curve).apply {
            lineTo(points.last().first, h)
            lineTo(points.first().first, h)
            close()
        }
        fill.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.argb(70, Color.red(palette.primary), Color.green(palette.primary), Color.blue(palette.primary)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(area, fill)
        fill.shader = null
        canvas.drawPath(curve, line)
        val last = points.last()
        fill.color = palette.primary
        canvas.drawCircle(last.first, last.second, context.dp(3).toFloat(), fill)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}

/** A restrained, animated status visual driven by the actual VPN lifecycle. */
class ConnectionStatusView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var snapshot = VpnSnapshot()
    private var motionEnabled = context.uiMotionEnabled()

    init {
        contentDescription = "VPN disconnected"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = false
    }

    fun submit(next: VpnSnapshot) {
        if (next.state == snapshot.state && next.profileName == snapshot.profileName) return
        snapshot = next
        contentDescription = "VPN ${stateLabel(next.state)}"
        invalidate()
    }

    private fun stateLabel(state: ConnectionState): String = when (state) {
        ConnectionState.DISCONNECTED -> "disconnected"
        ConnectionState.WAITING_FOR_PERMISSION -> "waiting for permission"
        ConnectionState.STARTING_TUN -> "starting secure tunnel"
        ConnectionState.HANDSHAKING -> "handshaking with server"
        ConnectionState.CONNECTED -> "connected"
        ConnectionState.RECONNECTING -> "reconnecting"
        ConnectionState.DISCONNECTING -> "disconnecting"
        ConnectionState.FAILED -> "connection failed"
    }

    private fun currentColor(): Int = when (snapshot.state) {
        ConnectionState.CONNECTED -> Theme.current.success
        ConnectionState.FAILED -> Theme.current.danger
        ConnectionState.DISCONNECTED -> Theme.current.primary
        else -> Theme.current.warning
    }

    private fun isMoving(): Boolean = snapshot.state == ConnectionState.CONNECTED ||
        snapshot.state == ConnectionState.WAITING_FOR_PERMISSION || snapshot.state == ConnectionState.STARTING_TUN ||
        snapshot.state == ConnectionState.HANDSHAKING || snapshot.state == ConnectionState.RECONNECTING ||
        snapshot.state == ConnectionState.DISCONNECTING

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val radius = min(w * 0.23f, h * 0.34f).coerceAtLeast(context.dp(32).toFloat())
        val moving = isMoving() && motionEnabled
        val time = if (moving) SystemClock.uptimeMillis() / 1_000f else 0f
        val color = currentColor()
        val breathe = if (moving) 0.5f + 0.5f * sin(time * 1.8f) else 0.5f
        val outerRadius = radius * (1.38f + breathe * if (snapshot.state == ConnectionState.CONNECTED) 0.08f else 0.035f)

        paint.shader = RadialGradient(
            cx, cy, outerRadius * 1.1f,
            intArrayOf(withAlpha(color, if (moving) 48 else 32), withAlpha(color, 14), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, outerRadius * 1.1f, paint)
        paint.shader = null

        stroke.color = withAlpha(color, if (snapshot.state == ConnectionState.FAILED) 120 else 54)
        stroke.strokeWidth = context.dp(1).toFloat()
        canvas.drawCircle(cx, cy, radius * 1.48f, stroke)
        stroke.color = withAlpha(color, if (moving) 112 else 72)
        stroke.strokeWidth = context.dp(1).toFloat()
        val ringRadius = radius * (1.20f + if (moving) 0.045f * sin(time * 2.2f) else 0f)
        canvas.drawCircle(cx, cy, ringRadius, stroke)

        val coreRadius = radius * (0.90f + if (moving) 0.035f * breathe else 0f)
        paint.shader = RadialGradient(
            cx - coreRadius * 0.28f, cy - coreRadius * 0.35f, coreRadius * 1.55f,
            intArrayOf(Color.WHITE, color, shade(color, 0.68f)), null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreRadius, paint)
        paint.shader = null

        // A small orbit marker gives a quiet visual cue while the tunnel is active.
        if (moving) {
            val angle = time * 0.8f
            val orbitX = cx + cos(angle) * radius * 1.48f
            val orbitY = cy + sin(angle) * radius * 1.48f
            paint.color = Color.WHITE
            canvas.drawCircle(orbitX.toFloat(), orbitY.toFloat(), context.dp(3).toFloat(), paint)
        }

        drawStateGlyph(canvas, cx, cy, radius * 0.44f)
        if (moving && isAttachedToWindow && isShown) postInvalidateDelayed(32L)
    }

    private fun drawStateGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        stroke.color = Color.WHITE
        stroke.strokeWidth = context.dp(3).toFloat()
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        val path = Path()
        when (snapshot.state) {
            ConnectionState.CONNECTED -> {
                path.moveTo(cx - size * 0.58f, cy + size * 0.02f)
                path.lineTo(cx - size * 0.15f, cy + size * 0.45f)
                path.lineTo(cx + size * 0.64f, cy - size * 0.46f)
                canvas.drawPath(path, stroke)
            }
            ConnectionState.FAILED -> {
                canvas.drawLine(cx - size * 0.43f, cy - size * 0.43f, cx + size * 0.43f, cy + size * 0.43f, stroke)
                canvas.drawLine(cx + size * 0.43f, cy - size * 0.43f, cx - size * 0.43f, cy + size * 0.43f, stroke)
            }
            ConnectionState.DISCONNECTED -> {
                // A simple shield outline reinforces that this is a VPN status indicator.
                path.moveTo(cx, cy - size * 0.62f)
                path.lineTo(cx + size * 0.52f, cy - size * 0.38f)
                path.lineTo(cx + size * 0.43f, cy + size * 0.25f)
                path.lineTo(cx, cy + size * 0.62f)
                path.lineTo(cx - size * 0.43f, cy + size * 0.25f)
                path.lineTo(cx - size * 0.52f, cy - size * 0.38f)
                path.close()
                canvas.drawPath(path, stroke)
                canvas.drawLine(cx - size * 0.4f, cy + size * 0.42f, cx + size * 0.4f, cy - size * 0.42f, stroke)
            }
            else -> {
                canvas.drawLine(cx, cy - size * 0.52f, cx, cy + size * 0.12f, stroke)
                paint.color = Color.WHITE
                canvas.drawCircle(cx, cy + size * 0.48f, context.dp(2).toFloat(), paint)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        motionEnabled = context.uiMotionEnabled()
        invalidate()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun shade(color: Int, factor: Float): Int = Color.rgb(
        (Color.red(color) * factor).toInt().coerceIn(0, 255),
        (Color.green(color) * factor).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor).toInt().coerceIn(0, 255)
    )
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
