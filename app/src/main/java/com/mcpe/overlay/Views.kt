package com.mcpe.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.round

class ButtonPainter(private val d: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }

    fun draw(c: Canvas, r: RectF, b: ButtonSpec, pressed: Boolean, selected: Boolean = false) {
        val a = if (pressed) minOf(1f, b.alpha + 0.35f) else b.alpha
        val g = if (pressed) 210 else 110
        fill.color = Color.argb((a * 255).toInt(), g, g, g)
        c.drawRoundRect(r, b.radius * d, b.radius * d, fill)
        line.strokeWidth = (if (selected) 3f else b.stroke) * d
        line.color = if (selected) Color.YELLOW else Color.argb(220, 255, 255, 255)
        if (line.strokeWidth > 0f) c.drawRoundRect(r, b.radius * d, b.radius * d, line)
        text.textSize = minOf(r.width(), r.height()) * 0.32f
        val tw = text.measureText(b.label)
        if (tw > r.width() * 0.9f) text.textSize *= r.width() * 0.9f / tw
        c.drawText(b.label, r.centerX(), r.centerY() - (text.descent() + text.ascent()) / 2f, text)
    }
}

/**
 * One window holding one or more buttons. Multi-touch: each pointer is tracked independently.
 * Buttons with slide=true hand a pointer over to a neighbouring slide button once the finger
 * has moved past the swipe threshold (hotbar sweeping etc.).
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class GroupView(
    ctx: Context,
    private val items: List<Pair<ButtonSpec, RectF>>,   // rects are local to this window
    private val host: Host,
    private val swipePx: Float,
) : View(ctx) {
    interface Host {
        fun press(b: ButtonSpec, down: Boolean)
        fun look(dx: Float, dy: Float)
    }

    private val painter = ButtonPainter(resources.displayMetrics.density)
    private val owner = HashMap<Int, ButtonSpec>()
    private val start = HashMap<Int, PointF>()
    private val last = HashMap<Int, PointF>()
    private val toggled = HashSet<String>()

    private fun hit(x: Float, y: Float) = items.lastOrNull { it.second.contains(x, y) }?.first

    override fun onDraw(c: Canvas) {
        for ((b, r) in items) painter.draw(c, r, b, b.id in toggled || owner.values.any { it.id == b.id })
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                hit(e.getX(i), e.getY(i))?.let { b ->
                    owner[id] = b
                    start[id] = PointF(e.getX(i), e.getY(i))
                    last[id] = PointF(e.getX(i), e.getY(i))
                    when {
                        b.code == LOOK -> {}
                        b.toggle -> {
                            if (!toggled.remove(b.id)) toggled.add(b.id)
                            host.press(b, b.id in toggled)
                        }
                        else -> host.press(b, true)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) move(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_CANCEL -> owner.keys.toList().forEach { release(it) }
        }
        invalidate()
        return true
    }

    private fun move(id: Int, x: Float, y: Float) {
        val b = owner[id] ?: return
        if (b.code == LOOK) {
            val l = last[id] ?: return
            host.look(x - l.x, y - l.y); l.set(x, y); return
        }
        if (!b.slide || b.toggle) return
        val s = start[id] ?: return
        if (hypot(x - s.x, y - s.y) < swipePx) return
        val nb = hit(x, y)
        if (nb != null && nb.id != b.id && nb.slide && !nb.toggle) {
            host.press(b, false); owner[id] = nb; host.press(nb, true)
        }
    }

    private fun release(id: Int) {
        val b = owner.remove(id) ?: return
        start.remove(id); last.remove(id)
        if (!b.toggle && b.code != LOOK) host.press(b, false)
    }
}

/** Full-screen edit canvas: tap to select, drag to move (grid snap), yellow handle to resize. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class EditorView(
    ctx: Context,
    private val profile: Profile,
    private val tuning: Tuning,
    private val sw: Int,
    private val sh: Int,
    private val onSelect: (ButtonSpec?) -> Unit,
    private val onCommit: () -> Unit,
) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val painter = ButtonPainter(d)
    private val gridPaint = Paint().apply { color = 0x22FFFFFF; strokeWidth = 1f }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.YELLOW }
    private var mode = 0   // 0 none, 1 drag, 2 resize
    private var offX = 0f
    private var offY = 0f

    var current: ButtonSpec? = null
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        c.drawColor(0x66000000)
        if (tuning.snap) {
            val g = tuning.gridDp * d
            var x = 0f; while (x < sw) { c.drawLine(x, 0f, x, sh.toFloat(), gridPaint); x += g }
            var y = 0f; while (y < sh) { c.drawLine(0f, y, sw.toFloat(), y, gridPaint); y += g }
        }
        for (b in profile.buttons) painter.draw(c, b.rect(sw, sh, d), b, false, b === current)
        current?.let { val r = it.rect(sw, sh, d); c.drawCircle(r.right, r.bottom, 10 * d, handle) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val s = current
                if (s != null && hypot(x - s.rect(sw, sh, d).right, y - s.rect(sw, sh, d).bottom) < 22 * d) {
                    mode = 2
                } else {
                    val b = profile.buttons.lastOrNull { it.rect(sw, sh, d).contains(x, y) }
                    current = b; onSelect(b)
                    if (b != null) { mode = 1; val r = b.rect(sw, sh, d); offX = x - r.left; offY = y - r.top } else mode = 0
                }
            }
            MotionEvent.ACTION_MOVE -> current?.let { b ->
                val g = tuning.gridDp
                if (mode == 1) {
                    var nx = x - offX; var ny = y - offY
                    if (tuning.snap) { nx = round(nx / (g * d)) * g * d; ny = round(ny / (g * d)) * g * d }
                    b.xf = (nx / sw).coerceIn(0f, max(0f, 1f - b.w * d / sw))
                    b.yf = (ny / sh).coerceIn(0f, max(0f, 1f - b.h * d / sh))
                } else if (mode == 2) {
                    val r = b.rect(sw, sh, d)
                    var nw = (x - r.left) / d; var nh = (y - r.top) / d
                    if (tuning.snap) { nw = round(nw / g) * g; nh = round(nh / g) * g }
                    b.w = max(24f, nw); b.h = max(24f, nh)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> { if (mode != 0) onCommit(); mode = 0; onSelect(current) }
        }
        return true
    }
}

/** Arrow drawn at the virtual cursor position; its window is not touchable. */
class CursorView(ctx: Context) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 3f }

    override fun onDraw(c: Canvas) {
        val s = width.toFloat()
        val p = Path().apply { moveTo(1f, 1f); lineTo(1f, s * 0.9f); lineTo(s * 0.28f, s * 0.68f); lineTo(s * 0.62f, s * 0.62f); close() }
        c.drawPath(p, fill); c.drawPath(p, edge)
    }
}
