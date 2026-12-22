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
    @Volatile var bindStartedAt = 0L
    @Volatile var service: KeyMapperService? = null
    @Volatile var cursorUi: ((Int, Float, Float, Boolean) -> Unit)? = null
    @Volatile var refresh: (() -> Unit)? = null
    @Volatile var gameFg = true
    @Volatile var gamePkg = ""
    @Volatile var onFg: ((Boolean) -> Unit)? = null
    @Volatile var catcherFocus = false
    @Volatile var lastKey = "-"
    @Volatile var dbgAx = 0f
    @Volatile var dbgAy = 0f
    @Volatile var dbgRx = 0f
    @Volatile var dbgRy = 0f
    @Volatile var dbgHx = 0f
    @Volatile var dbgHy = 0f
}

class KeyMapperService : AccessibilityService() {
    private val h = Handler(Looper.getMainLooper())
    private val down = HashSet<Int>()
    private val cursorDpadDown = HashSet<Int>()
    private val holds = HashMap<Int, Runnable>()
    private var buttons = 0
    private var ax = 0f
    private var ay = 0f
    private var rx = 0f
    private var ry = 0f
    private var hx = 0f
    private var hy = 0f
    private var stickJob: Runnable? = null
    private var stickStroke: GestureDescription.StrokeDescription? = null
    private var stickDispatching = false
    private var stickLastX = 0f
    private var stickLastY = 0f
    private var lookJob: Runnable? = null
    private var cursorJob: Runnable? = null
    private var padOn = false
    private var tUp = 0L
    private var tDown = 0L
    private var hatUp = false
    private var hatDn = false
    private var hatLeft = false
    private var hatRight = false
    private var bindAxisX = 0
    private var bindAxisY = 0
    private var cx = Float.NaN
    private var cy = 0f
    private var mouseX = Float.NaN
    private var mouseY = 0f
    private var lookDx = 0f
    private var lookDy = 0f
    private var lastLook = 0L
    private var lastScroll = 0L

    private val dpadKeys = setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT
    )
    private val clickDefaults = setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)
    private val stickKeys = setOf(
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui" || pkg.contains("inputmethod") || pkg.contains("keyboard")) return
        val g = Bus.gamePkg
        val now = g.isEmpty() || pkg == g
        if (now != Bus.gameFg) {
            Bus.gameFg = now
            onGameForegroundChanged(now)
            Bus.onFg?.invoke(now)
        }
    }

    override fun onInterrupt() {}

    // Preserve the user's cursor-toggle choice while the game is temporarily backgrounded.
    // Stop pending gestures while away, then restore the cursor and movement on return.
    fun onGameForegroundChanged(foreground: Boolean) {
        if (!foreground) {
            holds.values.forEach { h.removeCallbacks(it) }
            holds.clear()
            stickJob?.let { h.removeCallbacks(it) }
            stickJob = null
            stickStroke = null
            stickDispatching = false
            stickLastX = 0f
            stickLastY = 0f
            lookJob?.let { h.removeCallbacks(it) }
            lookJob = null
            cursorJob?.let { h.removeCallbacks(it) }
            cursorJob = null
            down.clear()
            cursorDpadDown.clear()
            if (padOn) Bus.cursorUi?.invoke(1, cx, cy, false)
        } else {
            if (padOn) setCursor(true)
            updateStick()
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        stopAll()
        Bus.service = null
        return super.onUnbind(intent)
    }

    private fun stopAll() {
        holds.values.forEach { h.removeCallbacks(it) }
        holds.clear()
        stickJob?.let { h.removeCallbacks(it) }
        lookJob?.let { h.removeCallbacks(it) }
        cursorJob?.let { h.removeCallbacks(it) }
        stickJob = null
        stickStroke = null
        stickDispatching = false
        stickLastX = 0f
        stickLastY = 0f
        lookJob = null
        cursorJob = null
        if (padOn) Bus.cursorUi?.invoke(1, cx, cy, false)
        padOn = false
        down.clear()
        cursorDpadDown.clear()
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
        // Backgrounding suspends cursor movement but must not forget that the
        // user had enabled the gamepad arrow; it is restored on foreground.
        if (padOn && !Bus.playing) setCursor(false)
    }

    private fun setCursor(on: Boolean) {
        padOn = on
        down.removeAll(dpadKeys)
        cursorDpadDown.clear()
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
        var x = curve(ax)
        var y = curve(ay)
        if (KeyEvent.KEYCODE_DPAD_LEFT in cursorDpadDown) x -= 1f
        if (KeyEvent.KEYCODE_DPAD_RIGHT in cursorDpadDown) x += 1f
        if (KeyEvent.KEYCODE_DPAD_UP in cursorDpadDown) y -= 1f
        if (KeyEvent.KEYCODE_DPAD_DOWN in cursorDpadDown) y += 1f
        val l = hypot(x, y)
        if (l > 1f) {
            x /= l
            y /= l
        }
        return x to y
    }

    private fun isPhysicalButtonDevice(event: KeyEvent): Boolean {
        val device = InputDevice.getDevice(event.deviceId) ?: return false
        if (device.isVirtual) return false
        val sources = device.sources
        val keyboard = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD
        val gamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
            (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        return keyboard || gamepad
    }

    private fun isSystemKey(code: Int): Boolean = code in setOf(
        KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE
    )

    private fun processKeyEvent(e: KeyEvent): Boolean {
        val binding = Bus.bindListener
        if (binding != null) {
            // Only fresh physical presses are accepted after the 350 ms arming delay.
            // Repeated key-down events and system navigation/volume keys are ignored.
            if (isSystemKey(e.keyCode)) return false
            if (!isPhysicalButtonDevice(e)) return true
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 &&
                SystemClock.uptimeMillis() - Bus.bindStartedAt >= 350L) {
                binding(e.keyCode)
            }
            return true
        }
        return handle(e.keyCode, e.action == KeyEvent.ACTION_DOWN)
    }

    override fun onKeyEvent(e: KeyEvent): Boolean = processKeyEvent(e)

    private fun handle(code: Int, isDown: Boolean): Boolean {
        syncState()
        if (isDown) Bus.lastKey = keyLabel(code)
        val bl = Bus.bindListener
        if (bl != null) {
            if (isDown) bl(code)
            return true
        }
        if (!Bus.playing || !Bus.gameFg) return false
        val list = Bus.mappings
        val cursorDpad = padOn && code in dpadKeys
        if (cursorDpad) {
            if (isDown) cursorDpadDown.add(code) else cursorDpadDown.remove(code)
        }
        if (code == KeyEvent.KEYCODE_BUTTON_SELECT) {
            if (isDown && down.add(code)) setCursor(!padOn)
            if (!isDown) down.remove(code)
            return true
        }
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
        if (padOn && code in clickDefaults && list.none { it.type == MapType.CURSOR_CLICK }) {
            if (isDown) {
                if (down.add(code)) swipe(cx, cy, cx, cy, 30)
            } else down.remove(code)
            return true
        }
        val hits = list.filter { it.key == code && (it.type == MapType.TAP || it.type == MapType.HOLD) }
        val stick = code in stickKeys && list.any { it.type == MapType.STICK }
        if (hits.isEmpty() && !stick) return cursorDpad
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
        var x = if (padOn) 0f else ax
        var y = if (padOn) 0f else ay
        if (KeyEvent.KEYCODE_A in down) x -= 1f
        if (KeyEvent.KEYCODE_D in down) x += 1f
        if (KeyEvent.KEYCODE_W in down) y -= 1f
        if (KeyEvent.KEYCODE_S in down) y += 1f
        val l = hypot(x, y)
        if (l > 1f) {
            x /= l
            y /= l
        }
        return x to y
    }

    private fun updateStick() {
        val (vx, vy) = stickVec()
        if (Build.VERSION.SDK_INT < 26) {
            if (vx == 0f && vy == 0f) {
                stickJob?.let { h.removeCallbacks(it) }
                stickJob = null
                stickLastX = 0f
                stickLastY = 0f
                return
            }
            if (stickJob != null) return
            // Android 7 has no continueStroke(). Keep each fallback segment connected
            // to the previous endpoint instead of jumping back to the stick center.
            val initialMapping = Bus.mappings.firstOrNull { it.type == MapType.STICK } ?: return
            val (initialW, initialH) = screen()
            stickLastX = initialMapping.x * initialW
            stickLastY = initialMapping.y * initialH
            val r = object : Runnable {
                override fun run() {
                    val task = this
                    val (x, y) = stickVec()
                    val m = Bus.mappings.firstOrNull { it.type == MapType.STICK }
                    if ((x == 0f && y == 0f) || m == null || stickJob !== task) {
                        if (stickJob === task) stickJob = null
                        return
                    }
                    if (stickDispatching) return
                    val (w, hh) = screen()
                    val rad = m.radius * min(w, hh)
                    val targetX = (m.x * w + x * rad).coerceIn(0f, w - 1f)
                    val targetY = (m.y * hh + y * rad).coerceIn(0f, hh - 1f)
                    val startX = stickLastX
                    val startY = stickLastY
                    val path = Path().apply {
                        moveTo(startX, startY)
                        lineTo(targetX, targetY)
                    }
                    val gesture = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                        .build()
                    stickDispatching = true
                    val accepted = dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                stickLastX = targetX
                                stickLastY = targetY
                                stickDispatching = false
                                val currentJob = stickJob
                                val (nextX, nextY) = stickVec()
                                if (currentJob != null && (nextX != 0f || nextY != 0f)) {
                                    h.post(currentJob)
                                } else if (currentJob != null) {
                                    stickJob = null
                                    stickLastX = 0f
                                    stickLastY = 0f
                                }
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                stickDispatching = false
                                if (stickJob === task) stickJob = null
                                stickLastX = 0f
                                stickLastY = 0f
                            }
                        },
                        h
                    )
                    if (!accepted) {
                        stickDispatching = false
                        if (stickJob === task) stickJob = null
                        stickLastX = 0f
                        stickLastY = 0f
                    }
                }
            }
            stickJob = r
            h.post(r)
            return
        }
        dispatchAnalogFrame()
    }

    // Serialize both analog axes into one Accessibility gesture. Android cancels
    // an in-flight gesture when dispatchGesture() is called again, so L and R
    // must never dispatch independently while both are active.
    private fun updateLook() {
        if (Build.VERSION.SDK_INT >= 26) {
            dispatchAnalogFrame()
            return
        }
        if (rx == 0f && ry == 0f) {
            lookJob = null
            return
        }
        if (lookJob != null) return
        val task = object : Runnable {
            override fun run() {
                val currentTask = this
                if (lookJob !== currentTask) return
                val x = rx
                val y = ry
                val m = Bus.mappings.firstOrNull { it.type == MapType.LOOK }
                if ((x == 0f && y == 0f) || m == null) {
                    lookJob = null
                    return
                }
                val (w, hh) = screen()
                val rad = m.radius * min(w, hh) * Store.lookSpeed(this@KeyMapperService)
                val path = Path().apply {
                    moveTo(m.x * w, m.y * hh)
                    lineTo(m.x * w + x * rad, m.y * hh + y * rad)
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                    .build()
                val accepted = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (lookJob !== currentTask) return
                            if (rx != 0f || ry != 0f) h.post(currentTask) else lookJob = null
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (lookJob === currentTask) lookJob = null
                        }
                    }, h
                )
                if (!accepted && lookJob === currentTask) lookJob = null
            }
        }
        lookJob = task
        h.post(task)
    }

    private fun dispatchAnalogFrame() {
        if (Build.VERSION.SDK_INT < 26 || stickDispatching) return
        val stickMapping = Bus.mappings.firstOrNull { it.type == MapType.STICK }
        val lookMapping = Bus.mappings.firstOrNull { it.type == MapType.LOOK }
        val (vx, vy) = stickVec()
        val stickActive = vx != 0f || vy != 0f
        val lookActive = (rx != 0f || ry != 0f) && lookMapping != null
        val previous = stickStroke
        val finishing = !stickActive && previous != null
        if (!stickActive && !lookActive && !finishing) return
        val builder = GestureDescription.Builder()
        var nextStick: GestureDescription.StrokeDescription? = null
        val (w, hh) = screen()

        if ((stickActive || finishing) && stickMapping != null) {
            val rad = stickMapping.radius * min(w, hh)
            val baseX = stickMapping.x * w
            val baseY = stickMapping.y * hh
            val targetX = baseX + vx * rad
            val targetY = baseY + vy * rad
            val path = Path().apply {
                if (previous == null) {
                    moveTo(baseX, baseY)
                    lineTo(targetX, targetY)
                    stickLastX = targetX
                    stickLastY = targetY
                } else {
                    moveTo(stickLastX, stickLastY)
                    if (finishing) lineTo(stickLastX + 0.1f, stickLastY)
                    else {
                        lineTo(targetX, targetY)
                        stickLastX = targetX
                        stickLastY = targetY
                    }
                }
            }
            nextStick = if (previous == null)
                GestureDescription.StrokeDescription(path, 0, 50, true)
            else previous.continueStroke(path, 0, 50, !finishing)
            builder.addStroke(nextStick)
        }

        if (lookActive && lookMapping != null) {
            val rad = lookMapping.radius * min(w, hh) * Store.lookSpeed(this)
            val path = Path().apply {
                moveTo(lookMapping.x * w, lookMapping.y * hh)
                lineTo(
                    (lookMapping.x * w + rx * rad).coerceIn(0f, w.toFloat()),
                    (lookMapping.y * hh + ry * rad).coerceIn(0f, hh.toFloat())
                )
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0, 60))
        }

        stickDispatching = true
        val accepted = dispatchGesture(
            builder.build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    stickStroke = if (finishing) null else nextStick
                    stickDispatching = false
                    if (finishing) {
                        stickLastX = 0f
                        stickLastY = 0f
                    }
                    if (stickVec().let { it.first != 0f || it.second != 0f } || rx != 0f || ry != 0f) {
                        h.post { dispatchAnalogFrame() }
                    }
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    stickStroke = null
                    stickDispatching = false
                    stickLastX = 0f
                    stickLastY = 0f
                    if (stickVec().let { it.first != 0f || it.second != 0f } || rx != 0f || ry != 0f) {
                        h.post { dispatchAnalogFrame() }
                    }
                }
            }, h
        )
        if (!accepted) {
            stickStroke = null
            stickDispatching = false
            stickLastX = 0f
            stickLastY = 0f
        } else if (previous == null && nextStick != null) {
            stickStroke = nextStick
        }
    }

    override fun onMotionEvent(event: MotionEvent) {
        syncState()
        if (!Bus.active) return
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) mouse(event)
        else if (event.isFromSource(InputDevice.SOURCE_JOYSTICK)) joy(event)
    }

    // A smaller dead zone preserves gentle analog movement without amplifying drift.
    private fun dz(v: Float) = if (abs(v) < 0.12f) 0f else v

    fun feedKey(event: KeyEvent): Boolean = processKeyEvent(event)

    fun feedMotion(e: MotionEvent) {
        syncState()
        if (!Bus.active) return
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) joy(e)
    }

    private fun hat(v: Float, horizontal: Boolean = false) {
        val negative = v < -0.5f
        val positive = v > 0.5f
        val negativeCode = if (horizontal) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_UP
        val positiveCode = if (horizontal) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN
        val wasNegative = if (horizontal) hatLeft else hatUp
        val wasPositive = if (horizontal) hatRight else hatDn
        val binding = Bus.bindListener
        if (binding != null) {
            if (negative && !wasNegative) binding(negativeCode)
            if (positive && !wasPositive) binding(positiveCode)
        } else {
            if (negative) down.add(negativeCode) else down.remove(negativeCode)
            if (positive) down.add(positiveCode) else down.remove(positiveCode)
        }
        if (horizontal) {
            hatLeft = negative
            hatRight = positive
        } else {
            hatUp = negative
            hatDn = positive
        }
    }

    private fun joy(e: MotionEvent) {
        ax = dz(e.getAxisValue(MotionEvent.AXIS_X))
        ay = dz(e.getAxisValue(MotionEvent.AXIS_Y))
        val z = dz(e.getAxisValue(MotionEvent.AXIS_Z))
        val rz = dz(e.getAxisValue(MotionEvent.AXIS_RZ))
        rx = if (z != 0f) z else dz(e.getAxisValue(MotionEvent.AXIS_RX))
        ry = if (rz != 0f) rz else dz(e.getAxisValue(MotionEvent.AXIS_RY))
        hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        Bus.dbgAx = ax
        Bus.dbgAy = ay
        Bus.dbgRx = rx
        Bus.dbgRy = ry
        Bus.dbgHx = hx
        Bus.dbgHy = hy
        hat(hy)
        hat(hx, true)
        if (Bus.bindListener != null) {
            val bx = when { ax < -0.55f -> -1; ax > 0.55f -> 1; else -> 0 }
            val by = when { ay < -0.55f -> -1; ay > 0.55f -> 1; else -> 0 }
            if (bx != bindAxisX) {
                if (bx < 0) Bus.bindListener?.invoke(KeyEvent.KEYCODE_DPAD_LEFT)
                if (bx > 0) Bus.bindListener?.invoke(KeyEvent.KEYCODE_DPAD_RIGHT)
                bindAxisX = bx
            }
            if (by != bindAxisY) {
                if (by < 0) Bus.bindListener?.invoke(KeyEvent.KEYCODE_DPAD_UP)
                if (by > 0) Bus.bindListener?.invoke(KeyEvent.KEYCODE_DPAD_DOWN)
                bindAxisY = by
            }
        } else {
            bindAxisX = 0
            bindAxisY = 0
        }
        if (Bus.mappings.any { it.type == MapType.STICK }) updateStick()
        if (padOn) {
            scrollWithRightStick()
        } else {
            updateLook()
        }
    }

    // In arrow/cursor mode, the right stick becomes a scroll wheel.
    // Throttle the swipe stream so Android and the game can consume each scroll step.
    private fun scrollWithRightStick() {
        val value = ry
        if (abs(value) < 0.25f) return
        val now = SystemClock.uptimeMillis()
        if (now - lastScroll < 140L) return
        val (w, hh) = screen()
        if (cx.isNaN()) {
            cx = w / 2f
            cy = hh / 2f
        }
        val distance = (abs(value) * 110f).coerceAtLeast(45f)
        val direction = if (value < 0f) 1f else -1f
        val x = cx.coerceIn(1f, w - 2f)
        val y = cy.coerceIn(60f, hh - 60f)
        swipe(x, y, x, (y + direction * distance).coerceIn(1f, hh - 1f), 180)
        lastScroll = now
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
