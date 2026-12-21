package com.keymaper.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

object Bus {
    @Volatile var playing = false
    @Volatile var active = false
    @Volatile var mappings: List<Mapping> = emptyList()
    @Volatile var bindListener: ((Int) -> Unit)? = null
    @Volatile var service: KeyMapperService? = null
    @Volatile var cursorUi: ((Int, Float, Float, Boolean) -> Unit)? = null
    @Volatile var refresh: (() -> Unit)? = null
}

class KeyMapperService : AccessibilityService() {
    private val h = Handler(Looper.getMainLooper())
    private val down = HashSet<Int>()
    private val cursorDpad = HashSet<Int>()
    private val holds = HashMap<Int, Runnable>()
    private var buttons = 0
    private var ax = 0f
    private var ay = 0f
    private var rx = 0f
    private var ry = 0f
    private var hx = 0f
    private var hy = 0f
    private var stickStroke: GestureDescription.StrokeDescription? = null
    private var stickDispatching = false
    private var stickStopRequested = false
    private var stickGeneration = 0
    private var stickLastX = Float.NaN
    private var stickLastY = Float.NaN
    private var lookJob: Runnable? = null
    private var lookStroke: GestureDescription.StrokeDescription? = null
    private var lookDispatching = false
    private var lookStopRequested = false
    private var lookGeneration = 0
    private var lookLastX = Float.NaN
    private var lookLastY = Float.NaN
    private var cursorJob: Runnable? = null
    private var padOn = false
    private var cx = Float.NaN
    private var cy = 0f
    private var mouseX = Float.NaN
    private var mouseY = 0f
    private var lookDx = 0f
    private var lookDy = 0f
    private var lastLook = 0L

    private val dpadKeys = setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT
    )
    private val stickKeys = dpadKeys + setOf(
        KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D
    )

    override fun onServiceConnected() {
        Bus.service = this
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                val info = serviceInfo
                info.motionEventSources = InputDevice.SOURCE_MOUSE or InputDevice.SOURCE_JOYSTICK
                serviceInfo = info
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        stopAll()
        Bus.service = null
        return super.onUnbind(intent)
    }

    private fun stopAll() {
        holds.values.forEach { h.removeCallbacks(it) }
        holds.clear()
        stickGeneration++
        stickStroke = null
        stickDispatching = false
        stickStopRequested = false
        stickLastX = Float.NaN
        stickLastY = Float.NaN
        lookGeneration++
        lookStroke = null
        lookDispatching = false
        lookStopRequested = false
        lookLastX = Float.NaN
        lookLastY = Float.NaN
        lookJob?.let { h.removeCallbacks(it) }
        cursorJob?.let { h.removeCallbacks(it) }
        lookJob = null
        cursorJob = null
        if (padOn) Bus.cursorUi?.invoke(1, cx, cy, false)
        padOn = false
        down.clear()
        cursorDpad.clear()
    }

    private fun screen(): Pair<Int, Int> {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, dur: Long) {
        val p = Path().apply {
            moveTo(x1, y1)
            if (x1 != x2 || y1 != y2) lineTo(x2, y2)
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, dur))
            .build()
        dispatchGesture(g, null, null)
    }

    private fun tap(m: Mapping) {
        val (w, hh) = screen()
        swipe(m.x * w, m.y * hh, m.x * w, m.y * hh, 30)
    }

    private fun syncState() {
        if (padOn && !Bus.playing) setCursor(false)
    }

    private fun setCursor(on: Boolean) {
        padOn = on
        down.removeAll(dpadKeys)
        cursorDpad.clear()
        if (on) {
            val (w, hh) = screen()
            if (cx.isNaN()) {
                cx = w / 2f
                cy = hh / 2f
            }
            if (cursorJob == null) {
                val r = object : Runnable {
                    override fun run() {
                        if (!padOn) {
                            cursorJob = null
                            return
                        }
                        val (vx, vy) = cursorVec()
                        if (vx != 0f || vy != 0f) {
                            val (sw, sh) = screen()
                            val sp = Store.cursorSpeed(this@KeyMapperService) * resources.displayMetrics.density
                            cx = (cx + vx * sp).coerceIn(0f, sw - 1f)
                            cy = (cy + vy * sp).coerceIn(0f, sh - 1f)
                            Bus.cursorUi?.invoke(1, cx, cy, true)
                        }
                        h.postDelayed(this, 16)
                    }
                }
                cursorJob = r
                h.post(r)
            }
            Bus.cursorUi?.invoke(1, cx, cy, true)
        } else {
            cursorJob?.let { h.removeCallbacks(it) }
            cursorJob = null
            Bus.cursorUi?.invoke(1, if (cx.isNaN()) 0f else cx, cy, false)
        }
        updateStick()
    }

    private fun curve(v: Float): Float = (v * abs(v)).coerceIn(-1f, 1f)

    private fun cursorVec(): Pair<Float, Float> {
        var x = curve(ax + hx)
        var y = curve(ay + hy)
        if (KeyEvent.KEYCODE_DPAD_LEFT in cursorDpad) x -= 1f
        if (KeyEvent.KEYCODE_DPAD_RIGHT in cursorDpad) x += 1f
        if (KeyEvent.KEYCODE_DPAD_UP in cursorDpad) y -= 1f
        if (KeyEvent.KEYCODE_DPAD_DOWN in cursorDpad) y += 1f
        val l = hypot(x, y)
        if (l > 1f) {
            x /= l
            y /= l
        }
        return x to y
    }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        val d = e.action == KeyEvent.ACTION_DOWN
        if (d && e.repeatCount > 0 && Bus.bindListener != null) return true
        return handle(e.keyCode, d)
    }

    private fun handle(code: Int, isDown: Boolean): Boolean {
        syncState()
        val bl = Bus.bindListener
        if (bl != null) {
            if (isDown) bl(code)
            return true
        }
        if (!Bus.playing) return false
        val list = Bus.mappings
        if (list.any { it.key == code && it.type == MapType.CURSOR_TOGGLE }) {
            if (isDown) {
                if (down.add(code)) setCursor(!padOn)
            } else down.remove(code)
            return true
        }
        if (padOn && list.any { it.key == code && it.type == MapType.CURSOR_CLICK }) {
            if (isDown) {
                if (down.add(code)) swipe(cx, cy, cx, cy, 30)
            } else down.remove(code)
            return true
        }
        if (padOn && code in dpadKeys) {
            if (isDown) cursorDpad.add(code) else cursorDpad.remove(code)
            return true
        }
        val hits = list.filter { it.key == code && (it.type == MapType.TAP || it.type == MapType.HOLD) }
        val stick = code in stickKeys && list.any { it.type == MapType.STICK }
        if (hits.isEmpty() && !stick) return false
        if (isDown) {
            if (down.add(code)) {
                hits.forEach { press(it) }
                if (stick) updateStick()
            }
        } else {
            down.remove(code)
            hits.forEach { release(it) }
            if (stick) updateStick()
        }
        return true
    }

    private fun press(m: Mapping) {
        tap(m)
        if (m.type == MapType.HOLD) {
            holds.remove(m.key)?.let { h.removeCallbacks(it) }
            val r = object : Runnable {
                override fun run() {
                    tap(m)
                    h.postDelayed(this, 70)
                }
            }
            holds[m.key] = r
            h.postDelayed(r, 70)
        }
    }

    private fun release(m: Mapping) {
        holds.remove(m.key)?.let { h.removeCallbacks(it) }
    }

    private fun stickVec(): Pair<Float, Float> {
        // Combine the left analog stick, D-pad buttons and hat-switch D-pad.
        var x = if (padOn) 0f else ax + hx
        var y = if (padOn) 0f else ay + hy
        if (KeyEvent.KEYCODE_A in down || (!padOn && KeyEvent.KEYCODE_DPAD_LEFT in down)) x -= 1f
        if (KeyEvent.KEYCODE_D in down || (!padOn && KeyEvent.KEYCODE_DPAD_RIGHT in down)) x += 1f
        if (KeyEvent.KEYCODE_W in down || (!padOn && KeyEvent.KEYCODE_DPAD_UP in down)) y -= 1f
        if (KeyEvent.KEYCODE_S in down || (!padOn && KeyEvent.KEYCODE_DPAD_DOWN in down)) y += 1f
        val l = hypot(x, y)
        if (l > 1f) {
            x /= l
            y /= l
        }
        return x to y
    }

    private fun updateStick() {
        val v = stickVec()
        if (v.first == 0f && v.second == 0f) {
            stickStopRequested = true
            if (!stickDispatching) finishStickGesture()
            return
        }
        stickStopRequested = false
        if (!stickDispatching) dispatchStickSegment(stickGeneration)
    }

    // Continue one held gesture instead of issuing separate short swipes.
    private fun dispatchStickSegment(generation: Int) {
        if (generation != stickGeneration || stickDispatching || stickStopRequested) return
        val m = Bus.mappings.firstOrNull { it.type == MapType.STICK } ?: return
        val (vx, vy) = stickVec()
        if (vx == 0f && vy == 0f) {
            stickStopRequested = true
            finishStickGesture()
            return
        }
        val (w, hh) = screen()
        val centerX = m.x * w
        val centerY = m.y * hh
        val radius = m.radius * min(w, hh)
        val targetX = (centerX + vx * radius).coerceIn(0f, w - 1f)
        val targetY = (centerY + vy * radius).coerceIn(0f, hh - 1f)
        val path = Path().apply {
            moveTo(if (stickLastX.isNaN()) centerX else stickLastX,
                   if (stickLastY.isNaN()) centerY else stickLastY)
            lineTo(targetX, targetY)
        }
        val stroke = runCatching {
            val previous = stickStroke
            if (previous == null) GestureDescription.StrokeDescription(path, 0, 70, true)
            else previous.continueStroke(path, 0, 70, true)
        }.getOrElse {
            stickStroke = null
            stickLastX = Float.NaN
            stickLastY = Float.NaN
            GestureDescription.StrokeDescription(path, 0, 70, true)
        }
        stickStroke = stroke
        stickDispatching = true
        val accepted = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    stickDispatching = false
                    stickLastX = targetX
                    stickLastY = targetY
                    if (generation != stickGeneration) return
                    if (stickStopRequested || stickVec() == (0f to 0f)) finishStickGesture()
                    else dispatchStickSegment(generation)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    stickDispatching = false
                    stickStroke = null
                    stickLastX = Float.NaN
                    stickLastY = Float.NaN
                    if (generation == stickGeneration && !stickStopRequested && stickVec() != (0f to 0f)) {
                        h.postDelayed({ dispatchStickSegment(generation) }, 50)
                    }
                }
            }, h
        )
        if (!accepted) {
            stickDispatching = false
            stickStroke = null
            h.postDelayed({ dispatchStickSegment(generation) }, 50)
        }
    }

    private fun finishStickGesture() {
        if (stickDispatching) return
        val previous = stickStroke
        if (previous == null || stickLastX.isNaN() || stickLastY.isNaN()) {
            stickStroke = null
            stickLastX = Float.NaN
            stickLastY = Float.NaN
            stickStopRequested = false
            return
        }
        val x = stickLastX
        val y = stickLastY
        val path = Path().apply { moveTo(x, y); lineTo(x, y) }
        val finalStroke = runCatching { previous.continueStroke(path, 0, 40, false) }.getOrNull()
        if (finalStroke == null) {
            stickStroke = null
            stickLastX = Float.NaN
            stickLastY = Float.NaN
            stickStopRequested = false
            return
        }
        stickDispatching = true
        dispatchGesture(
            GestureDescription.Builder().addStroke(finalStroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    stickDispatching = false
                    stickStroke = null
                    stickLastX = Float.NaN
                    stickLastY = Float.NaN
                    stickStopRequested = false
                    if (stickVec() != (0f to 0f)) dispatchStickSegment(stickGeneration)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    stickDispatching = false
                    stickStroke = null
                    stickLastX = Float.NaN
                    stickLastY = Float.NaN
                    stickStopRequested = false
                }
            }, h
        )
    }

    // Keep the camera finger pressed and move it continuously with the right stick.
    private fun updateLook() {
        if (rx == 0f && ry == 0f) {
            lookStopRequested = true
            if (!lookDispatching) finishLookGesture()
            return
        }
        lookStopRequested = false
        if (!lookDispatching) dispatchLookSegment(lookGeneration)
    }

    private fun dispatchLookSegment(generation: Int) {
        if (generation != lookGeneration || lookDispatching || lookStopRequested) return
        val m = Bus.mappings.firstOrNull { it.type == MapType.LOOK } ?: return
        val (w, hh) = screen()
        val centerX = m.x * w
        val centerY = m.y * hh
        val radius = m.radius * min(w, hh)
        val targetX = (centerX + rx * radius).coerceIn(0f, w - 1f)
        val targetY = (centerY + ry * radius).coerceIn(0f, hh - 1f)
        val path = Path().apply {
            moveTo(if (lookLastX.isNaN()) centerX else lookLastX,
                   if (lookLastY.isNaN()) centerY else lookLastY)
            lineTo(targetX, targetY)
        }
        val stroke = runCatching {
            val previous = lookStroke
            if (previous == null) GestureDescription.StrokeDescription(path, 0, 70, true)
            else previous.continueStroke(path, 0, 70, true)
        }.getOrElse {
            lookStroke = null
            lookLastX = Float.NaN
            lookLastY = Float.NaN
            GestureDescription.StrokeDescription(path, 0, 70, true)
        }
        lookStroke = stroke
        lookDispatching = true
        val accepted = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    lookDispatching = false
                    lookLastX = targetX
                    lookLastY = targetY
                    if (generation != lookGeneration) return
                    if (lookStopRequested || (rx == 0f && ry == 0f)) finishLookGesture()
                    else dispatchLookSegment(generation)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    lookDispatching = false
                    lookStroke = null
                    lookLastX = Float.NaN
                    lookLastY = Float.NaN
                    if (generation == lookGeneration && !lookStopRequested && (rx != 0f || ry != 0f)) {
                        h.postDelayed({ dispatchLookSegment(generation) }, 50)
                    }
                }
            }, h
        )
        if (!accepted) {
            lookDispatching = false
            lookStroke = null
            h.postDelayed({ dispatchLookSegment(generation) }, 50)
        }
    }

    private fun finishLookGesture() {
        if (lookDispatching) return
        val previous = lookStroke
        if (previous == null || lookLastX.isNaN() || lookLastY.isNaN()) {
            lookStroke = null
            lookLastX = Float.NaN
            lookLastY = Float.NaN
            lookStopRequested = false
            return
        }
        val x = lookLastX
        val y = lookLastY
        val path = Path().apply { moveTo(x, y); lineTo(x, y) }
        val finalStroke = runCatching { previous.continueStroke(path, 0, 40, false) }.getOrNull()
        if (finalStroke == null) {
            lookStroke = null
            lookLastX = Float.NaN
            lookLastY = Float.NaN
            lookStopRequested = false
            return
        }
        lookDispatching = true
        dispatchGesture(
            GestureDescription.Builder().addStroke(finalStroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    lookDispatching = false
                    lookStroke = null
                    lookLastX = Float.NaN
                    lookLastY = Float.NaN
                    lookStopRequested = false
                    if (rx != 0f || ry != 0f) dispatchLookSegment(lookGeneration)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    lookDispatching = false
                    lookStroke = null
                    lookLastX = Float.NaN
                    lookLastY = Float.NaN
                    lookStopRequested = false
                }
            }, h
        )
    }

    override fun onMotionEvent(event: MotionEvent) {
        syncState()
        if (!Bus.active) return
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) mouse(event)
        else if (event.isFromSource(InputDevice.SOURCE_JOYSTICK)) joy(event)
    }

    private fun dz(v: Float) = if (abs(v) < 0.2f) 0f else v

    private fun joy(e: MotionEvent) {
        ax = dz(e.getAxisValue(MotionEvent.AXIS_X))
        ay = dz(e.getAxisValue(MotionEvent.AXIS_Y))
        // Android gamepads commonly expose the right stick as RX/RY.
        // Keep Z/RZ as a fallback for controllers using the alternate layout.
        val rightRx = e.getAxisValue(MotionEvent.AXIS_RX)
        val rightRy = e.getAxisValue(MotionEvent.AXIS_RY)
        if (abs(rightRx) + abs(rightRy) > 0.02f) {
            rx = dz(rightRx)
            ry = dz(rightRy)
        } else {
            rx = dz(e.getAxisValue(MotionEvent.AXIS_Z))
            ry = dz(e.getAxisValue(MotionEvent.AXIS_RZ))
        }
        hx = dz(e.getAxisValue(MotionEvent.AXIS_HAT_X))
        hy = dz(e.getAxisValue(MotionEvent.AXIS_HAT_Y))
        if (Bus.mappings.any { it.type == MapType.STICK }) updateStick()
        updateLook()
    }

    private fun mouse(e: MotionEvent) {
        Bus.cursorUi?.invoke(0, e.rawX, e.rawY, true)
        val now = e.buttonState
        val ch = now xor buttons
        buttons = now
        val pairs = listOf(
            MotionEvent.BUTTON_PRIMARY to MOUSE_LEFT,
            MotionEvent.BUTTON_SECONDARY to MOUSE_RIGHT,
            MotionEvent.BUTTON_TERTIARY to MOUSE_MIDDLE
        )
        for ((bit, code) in pairs) {
            if ((ch and bit) != 0) handle(code, (now and bit) != 0)
        }
        if (!Bus.playing || Bus.bindListener != null) return
        val m = Bus.mappings.firstOrNull { it.type == MapType.LOOK } ?: return
        val a = e.actionMasked
        if (a != MotionEvent.ACTION_HOVER_MOVE && a != MotionEvent.ACTION_MOVE) return
        if (!mouseX.isNaN()) {
            lookDx += e.x - mouseX
            lookDy += e.y - mouseY
        }
        mouseX = e.x
        mouseY = e.y
        val t = SystemClock.uptimeMillis()
        if (t - lastLook > 50 && (lookDx != 0f || lookDy != 0f)) {
            val (w, hh) = screen()
            val cxl = m.x * w
            val cyl = m.y * hh
            val k = 2.5f
            swipe(
                cxl, cyl,
                (cxl + lookDx * k).coerceIn(0f, w.toFloat()),
                (cyl + lookDy * k).coerceIn(0f, hh.toFloat()),
                40
            )
            lookDx = 0f
            lookDy = 0f
            lastLook = t
        }
    }
}
