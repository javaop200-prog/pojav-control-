package com.mcpe.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil

@Suppress("DEPRECATION")
class OverlayService : Service(), GroupView.Host {
    private lateinit var wm: WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var state = Defaults.state()
    private var lastJson = ""
    private var editing = false
    private var cursorMode = false
    private var menuOpen = false
    private var menuX = 24
    private var menuY = 24
    private var sw = 0
    private var sh = 0
    private var cx = 0f
    private var cy = 0f
    private var cursorView: View? = null
    private val views = mutableListOf<View>()
    private val held = mutableSetOf<Int>()
    private val d get() = resources.displayMetrics.density

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("overlay", "Overlay", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "overlay")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("Control overlay running")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        scope.launch {
            Store.flow(this@OverlayService).collect { s ->
                val j = s.toJson()
                if (j == lastJson || editing) return@collect
                lastJson = j; state = s
                rebuild()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra("edit", false) == true) scope.launch {
            while (lastJson.isEmpty()) delay(50)
            delay(250)
            if (!editing) enterEdit()
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); rebuild() }
    override fun onDestroy() { clear(); scope.cancel(); super.onDestroy() }

    // ---- GroupView.Host: turn button events into injected input ---------------------------------
    override fun press(b: ButtonSpec, down: Boolean) {
        val be = Input.backend()
        when (b.code) {
            LOOK -> {}
            MOUSE_L, MOUSE_R -> be.mouseButton(b.code, down, cx, cy)
            else -> { if (down) held += b.code else held -= b.code; be.key(b.code, down) }
        }
    }

    override fun look(dx: Float, dy: Float) {
        val t = state.tuning
        val be = Input.backend()
        if (cursorMode) {
            cx = (cx + dx * t.cursorSpeed * t.xMul).coerceIn(0f, sw.toFloat())
            cy = (cy + dy * t.cursorSpeed * t.yMul).coerceIn(0f, sh.toFloat())
            cursorView?.let { v ->
                val lp = v.layoutParams as WindowManager.LayoutParams
                lp.x = cx.toInt(); lp.y = cy.toInt(); wm.updateViewLayout(v, lp)
            }
            be.mouseHover(cx, cy)
        } else {
            be.mouseRelative(dx * t.lookSens * t.xMul, dy * t.lookSens * t.yMul)
        }
    }

    // ---- Window management ----------------------------------------------------------------------
    private fun params(w: Int, h: Int, x: Int, y: Int, focusable: Boolean, touchable: Boolean = true): WindowManager.LayoutParams {
        var f = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH
        if (!focusable) f = f or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (!touchable) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, f, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x; this.y = y
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            if (!touchable) alpha = 0.8f   // Android 12+ blocks touches through overlays with alpha > 0.8
        }
    }

    private fun addWin(v: View, lp: WindowManager.LayoutParams) { wm.addView(v, lp); views += v }

    private fun clear() {
        val be = Input.backend()
        held.forEach { be.key(it, false) }; held.clear()
        views.forEach { runCatching { wm.removeView(it) } }
        views.clear(); cursorView = null
    }

    private fun rebuild() {
        clear()
        val b = wm.currentWindowMetrics.bounds
        sw = b.width(); sh = b.height()
        if (cx == 0f) { cx = sw / 2f; cy = sh / 2f }
        if (editing) buildEditor() else if (state.tuning.hudVisible) buildHud()
        buildMenu()
        if (cursorMode) buildCursor()
    }

    private fun save() { val j = state.toJson(); lastJson = j; scope.launch { Store.saveRaw(this@OverlayService, j) } }
    private fun enterEdit() { editing = true; rebuild() }
    private fun exitEdit() { editing = false; save(); rebuild() }
    private fun profile() = state.profiles[state.active.coerceIn(0, state.profiles.lastIndex)]

    private fun buildHud() {
        val swipe = state.tuning.swipeThresholdDp * d
        profile().buttons.groupBy { it.group ?: it.id }.values.forEach { members ->
            val rects = members.map { it.rect(sw, sh, d) }
            val u = RectF(rects.first()).also { r -> rects.forEach { r.union(it) } }
            u.inset(-2f * d, -2f * d)
            val ox = u.left.toInt(); val oy = u.top.toInt()
            val items = members.zip(rects).map { (b, r) -> b to RectF(r).apply { offset(-ox.toFloat(), -oy.toFloat()) } }
            addWin(GroupView(this, items, this, swipe), params(ceil(u.width()).toInt(), ceil(u.height()).toInt(), ox, oy, focusable = false))
        }
    }

    private fun buildCursor() {
        val s = (state.tuning.cursorSizeDp * d).toInt()
        val v = CursorView(this)
        addWin(v, params(s, s, cx.toInt(), cy.toInt(), focusable = false, touchable = false))
        cursorView = v
    }

    // ---- Floating menu bubble -------------------------------------------------------------------
    @SuppressLint("ClickableViewAccessibility")
    private fun buildMenu() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val lp = params(-2, -2, menuX, menuY, focusable = false)
        fun chip(t: String): TextView = TextView(this).apply {
            text = t; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable().apply { cornerRadius = 18 * d; setColor(0xCC2B2B2B.toInt()) }
        }
        val bubble = chip(if (menuOpen) "<" else "MENU")
        var dx = 0f; var dy = 0f; var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX - menuX; dy = e.rawY - menuY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val nx = (e.rawX - dx).toInt(); val ny = (e.rawY - dy).toInt()
                    if (abs(nx - menuX) + abs(ny - menuY) > 8) moved = true
                    if (moved) { menuX = nx; menuY = ny; lp.x = nx; lp.y = ny; wm.updateViewLayout(box, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) box.post { menuOpen = !menuOpen; rebuild() }
            }
            true
        }
        box.addView(bubble)
        if (menuOpen) {
            val m = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = (4 * d).toInt() }
            fun item(t: String, a: () -> Unit) {
                val c = chip(t)
                c.setOnClickListener { c.post { a() } }
                box.addView(c, m)
            }
            item(if (editing) "Lock" else "Edit") { if (editing) exitEdit() else enterEdit() }
            item(if (state.tuning.hudVisible) "HUD: on" else "HUD: off") { state.tuning.hudVisible = !state.tuning.hudVisible; save(); rebuild() }
            item("Profile: ${profile().name}") { state.active = (state.active + 1) % state.profiles.size; save(); rebuild() }
            item(if (cursorMode) "Cursor: on" else "Cursor: off") { cursorMode = !cursorMode; rebuild() }
            item("Stop") { stopSelf() }
        }
        addWin(box, lp)
    }

    // ---- Edit mode: canvas + property panel -----------------------------------------------------
    @SuppressLint("SetTextI18n")
    private fun buildEditor() {
        val p = profile()
        var sel: ButtonSpec? = null
        var populating = false
        lateinit var ev: EditorView
        val props = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val refresh = mutableListOf<(ButtonSpec) -> Unit>()

        fun seek(name: String, max: Int, get: (ButtonSpec) -> Float, set: (ButtonSpec, Float) -> Unit) {
            val tv = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f }
            val sb = SeekBar(this).apply { this.max = max }
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    sel?.let { set(it, v.toFloat()); tv.text = "$name: $v"; ev.invalidate() }
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { save() }
            })
            props.addView(tv); props.addView(sb)
            refresh.add { b -> val v = get(b).toInt(); sb.progress = v; tv.text = "$name: $v" }
        }

        fun field(hint: String, get: (ButtonSpec) -> String, set: (ButtonSpec, String) -> Unit) {
            val et = EditText(this).apply {
                this.hint = hint; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); textSize = 14f; setSingleLine()
            }
            et.doAfterTextChanged { t -> if (!populating) sel?.let { set(it, t.toString()); ev.invalidate(); save() } }
            props.addView(et)
            refresh.add { b -> et.setText(get(b)) }
        }

        fun check(name: String, get: (ButtonSpec) -> Boolean, set: (ButtonSpec, Boolean) -> Unit) {
            val cb = CheckBox(this).apply { text = name; setTextColor(Color.WHITE) }
            cb.setOnCheckedChangeListener { _, v -> if (!populating) sel?.let { set(it, v); save() } }
            props.addView(cb)
            refresh.add { b -> cb.isChecked = get(b) }
        }

        fun select(b: ButtonSpec?) {
            sel = b
            props.visibility = if (b == null) View.GONE else View.VISIBLE
            if (b != null) { populating = true; refresh.forEach { it(b) }; populating = false }
        }

        field("Label", { it.label }, { b, t -> b.label = t })
        field("Key: W SPACE SHIFT F5 1 ESC LMB RMB LOOK", { keyName(it.code) }, { b, t -> keyCodeFor(t)?.let { c -> b.code = c } })
        seek("Width dp", 300, { it.w }, { b, v -> b.w = maxOf(24f, v) })
        seek("Height dp", 300, { it.h }, { b, v -> b.h = maxOf(24f, v) })
        seek("Corner radius", 60, { it.radius }, { b, v -> b.radius = v })
        seek("Opacity %", 100, { it.alpha * 100 }, { b, v -> b.alpha = v / 100f })
        seek("Border", 8, { it.stroke }, { b, v -> b.stroke = v })
        field("Slide group name", { it.group ?: "" }, { b, t -> b.group = t.ifBlank { null } })
        check("Slide-to-activate", { it.slide }, { b, v -> b.slide = v })
        check("Toggle (sticky)", { it.toggle }, { b, v -> b.toggle = v })

        ev = EditorView(this, p, state.tuning, sw, sh, onSelect = { select(it) }, onCommit = { save() })

        fun btn(t: String, a: () -> Unit) = Button(this).apply {
            text = t; textSize = 11f; isAllCaps = false; minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0)
            setOnClickListener { post { a() } }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val w1 = LinearLayout.LayoutParams(0, -2, 1f)
        bar.addView(btn("+Add") {
            val nb = ButtonSpec(label = "X", code = KeyEvent.KEYCODE_X)
            p.buttons.add(nb); ev.current = nb; select(nb); save()
        }, w1)
        bar.addView(btn("Copy") {
            sel?.let {
                val nb = it.copy(id = java.util.UUID.randomUUID().toString(), xf = (it.xf + 0.03f).coerceAtMost(0.9f), yf = (it.yf + 0.03f).coerceAtMost(0.9f))
                p.buttons.add(nb); ev.current = nb; select(nb); save()
            }
        }, w1)
        bar.addView(btn("Del") { sel?.let { p.buttons.remove(it); ev.current = null; select(null); save() } }, w1)
        bar.addView(btn("Done") { exitEdit() }, w1)

        val pad = (8 * d).toInt()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad); setBackgroundColor(0xE61C1C1C.toInt())
            addView(bar); addView(props)
        }
        val root = FrameLayout(this)
        root.addView(ev, FrameLayout.LayoutParams(-1, -1))
        root.addView(ScrollView(this).apply { addView(panel) }, FrameLayout.LayoutParams((230 * d).toInt(), -1, Gravity.END))
        addWin(root, params(-1, -1, 0, 0, focusable = true))
    }
}
