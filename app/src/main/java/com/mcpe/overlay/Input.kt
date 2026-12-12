package com.mcpe.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.pm.PackageManager
import android.graphics.Path
import android.os.IBinder
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.util.concurrent.Executors

interface InputBackend {
    val name: String
    val supportsKeys: Boolean
    fun key(code: Int, down: Boolean)
    fun mouseButton(button: Int, down: Boolean, x: Float, y: Float)
    fun mouseHover(x: Float, y: Float)
    fun mouseRelative(dx: Float, dy: Float)
}

object Input {
    fun backend(): InputBackend = if (ShizukuBackend.ready()) ShizukuBackend else AccessibilityBackend
}

/** Real KeyEvent / MotionEvent injection via IInputManager running with shell privileges (Shizuku). */
object ShizukuBackend : InputBackend {
    override val name = "Shizuku"
    override val supportsKeys = true

    private val exec = Executors.newSingleThreadExecutor()
    private var im: Any? = null
    private var buttons = 0
    private var lx = 0f
    private var ly = 0f

    fun ready(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun manager(): Any? = im ?: runCatching {
        val binder = ShizukuBinderWrapper(SystemServiceHelper.getSystemService("input"))
        Class.forName("android.hardware.input.IInputManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
    }.getOrNull().also { im = it }

    private val inject by lazy {
        Class.forName("android.hardware.input.IInputManager")
            .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }

    private fun send(e: InputEvent) { exec.execute { runCatching { inject.invoke(manager(), e, 0) } } }

    override fun key(code: Int, down: Boolean) {
        val t = SystemClock.uptimeMillis()
        send(KeyEvent(t, t, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
    }

    private fun motion(action: Int, x: Float, y: Float, source: Int, actionButton: Int = 0, dx: Float = 0f, dy: Float = 0f): MotionEvent {
        val t = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x; this.y = y; pressure = 1f; size = 1f
            setAxisValue(MotionEvent.AXIS_RELATIVE_X, dx)
            setAxisValue(MotionEvent.AXIS_RELATIVE_Y, dy)
        })
        return MotionEvent.obtain(t, t, action, 1, props, coords, 0, buttons, 1f, 1f, 0, 0, source, 0).also {
            if (actionButton != 0) it.actionButton = actionButton
        }
    }

    override fun mouseButton(button: Int, down: Boolean, x: Float, y: Float) {
        val mask = if (button == MOUSE_R) MotionEvent.BUTTON_SECONDARY else MotionEvent.BUTTON_PRIMARY
        lx = x; ly = y
        if (down) {
            buttons = buttons or mask
            send(motion(MotionEvent.ACTION_DOWN, x, y, InputDevice.SOURCE_MOUSE))
            send(motion(MotionEvent.ACTION_BUTTON_PRESS, x, y, InputDevice.SOURCE_MOUSE, mask))
        } else {
            buttons = buttons and mask.inv()
            send(motion(MotionEvent.ACTION_BUTTON_RELEASE, x, y, InputDevice.SOURCE_MOUSE, mask))
            if (buttons == 0) send(motion(MotionEvent.ACTION_UP, x, y, InputDevice.SOURCE_MOUSE))
        }
    }

    override fun mouseHover(x: Float, y: Float) {
        lx = x; ly = y
        send(motion(MotionEvent.ACTION_HOVER_MOVE, x, y, InputDevice.SOURCE_MOUSE))
    }

    /** Relative motion, delivered to the app when it holds pointer capture (in-game camera). */
    override fun mouseRelative(dx: Float, dy: Float) {
        send(motion(MotionEvent.ACTION_MOVE, lx, ly, InputDevice.SOURCE_MOUSE_RELATIVE, 0, dx, dy))
    }
}

/** Non-root fallback: can only dispatch touch gestures (taps, swipes). Cannot send keyboard keys. */
object AccessibilityBackend : InputBackend {
    override val name = "Accessibility (gestures only)"
    override val supportsKeys = false
    @Volatile var svc: AccessibilityService? = null
    private var busy = false
    private var ax = 0f
    private var ay = 0f

    override fun key(code: Int, down: Boolean) {}
    override fun mouseHover(x: Float, y: Float) {}

    override fun mouseButton(button: Int, down: Boolean, x: Float, y: Float) {
        if (!down) gesture(Path().apply { moveTo(x, y) }, if (button == MOUSE_R) 450L else 40L)
    }

    override fun mouseRelative(dx: Float, dy: Float) {
        ax += dx; ay += dy
        val s = svc ?: return
        if (busy || (ax * ax + ay * ay) < 1f) return
        val m = s.resources.displayMetrics
        val cx = m.widthPixels * 0.7f
        val cy = m.heightPixels * 0.5f
        val p = Path().apply { moveTo(cx, cy); lineTo(cx + ax, cy + ay) }
        ax = 0f; ay = 0f; busy = true
        gesture(p, 20L) { busy = false }
    }

    private fun gesture(p: Path, dur: Long, done: () -> Unit = {}) {
        val s = svc ?: return done()
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, dur)).build()
        val ok = s.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) = done()
            override fun onCancelled(d: GestureDescription?) = done()
        }, null)
        if (!ok) done()
    }
}
