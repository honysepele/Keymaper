package com.keymaper.app

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.ScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class LimitedScroll(c: Context, private val maxH: () -> Int) : ScrollView(c) {
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH(), MeasureSpec.AT_MOST))
    }
}

fun mappingName(m: Mapping): String = m.name.ifEmpty {
    when (m.type) {
        MapType.STICK -> "Gerak"
        MapType.LOOK -> "Bidik"
        MapType.CURSOR_TOGGLE -> "Panah"
        MapType.CURSOR_CLICK -> "Klik"
        else -> "Tombol"
    }
}

fun mappingKey(m: Mapping): String = when (m.type) {
    MapType.STICK -> "WASD/Analog"
    MapType.LOOK -> "Mouse/R"
    else -> keyLabel(m.key)
}

class MarkerView(c: Context) : View(c) {
    var items: List<Mapping> = emptyList()
    var draft: Mapping? = null
    var editing = false
    var showMarkers = true
    var showLegend = true
    var showAnalog = true
    var diag: List<String> = emptyList()
    var selectedId: String? = null
    var onTap: ((Float, Float, Int, Int) -> Unit)? = null
    var onSelect: ((String) -> Unit)? = null
    var onMove: ((String, Float, Float) -> Unit)? = null
    var onDrop: (() -> Unit)? = null
    private var dragId: String? = null
    private var moved = false
    private var sx = 0f
    private var sy = 0f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val ltxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun colorOf(m: Mapping): Int = when (m.type) {
        MapType.CURSOR_TOGGLE, MapType.CURSOR_CLICK -> 0xFFC4B5FD.toInt()
        MapType.STICK, MapType.LOOK -> 0xFF6D28D9.toInt()
        else -> 0xFF8B5CF6.toInt()
    }

    override fun onDraw(cv: Canvas) {
        val d = resources.displayMetrics.density
        val a = (Store.opacity(context) * 255).toInt()
        val r = Store.size(context) * d
        if (editing) cv.drawColor(0x44000000)
        items.forEach { m ->
            val big = m.type == MapType.STICK || m.type == MapType.LOOK
            if (editing || (if (big) showAnalog else showMarkers)) draw(cv, m, r, a, d, false)
        }
        draft?.let { draw(cv, it, r, 255, d, true) }
        if (showLegend) legend(cv, d)
        if (diag.isNotEmpty()) diagCard(cv, d)
    }

    private fun draw(cv: Canvas, m: Mapping, r: Float, a: Int, d: Float, isDraft: Boolean) {
        val cx = m.x * width
        val cy = m.y * height
        val big = m.type == MapType.STICK || m.type == MapType.LOOK
        val rr = if (big) m.radius * min(width, height) else r
        val sel = m.id == selectedId
        fill.color = if (isDraft) 0xFFC4B5FD.toInt() else colorOf(m)
        fill.alpha = if (big) a / 3 else a
        line.color = if (sel || editing) Color.WHITE else 0xFFC4B5FD.toInt()
        line.alpha = if (sel) 255 else a
        line.strokeWidth = (if (sel) 3f else 1.5f) * d
        if (editing || isDraft) cv.drawCircle(cx, cy, rr, fill)
        cv.drawCircle(cx, cy, rr, line)
        if (big) {
            fill.alpha = a
            if (editing || isDraft) cv.drawCircle(cx, cy, r * 0.75f, fill)
            cv.drawCircle(cx, cy, r * 0.75f, line)
        }
        txt.alpha = if (editing || isDraft) 255 else maxOf(a, 130)
        if (isDraft) {
            txt.textSize = 14f * d
            cv.drawText("?", cx, cy + 5f * d, txt)
        } else if (big) {
            txt.textSize = 8f * d
            cv.drawText(mappingName(m).take(6), cx, cy + 3f * d, txt)
        } else {
            txt.textSize = 8.5f * d
            cv.drawText(mappingName(m).take(7), cx, cy - 2f * d, txt)
            txt.textSize = 11f * d
            cv.drawText(keyLabel(m.key), cx, cy + 11f * d, txt)
        }
    }

    private fun legend(cv: Canvas, d: Float) {
        if (items.isEmpty()) return
        val rows = items.take(12)
        ltxt.textSize = 10f * d
        val pad = 9f * d
        val lh = 16f * d
        var w = ltxt.measureText("Keterangan")
        rows.forEach { w = maxOf(w, ltxt.measureText(mappingName(it)) + ltxt.measureText(mappingKey(it)) + 38f * d) }
        val bw = w + pad * 2
        val bh = pad * 2 + lh * (rows.size + 1)
        val left = width - bw - 12f * d
        val top = 16f * d
        fill.color = 0xCC000000.toInt()
        cv.drawRoundRect(left, top, left + bw, top + bh, 16f * d, 16f * d, fill)
        line.color = 0x33FFFFFF
        line.strokeWidth = d
        cv.drawRoundRect(left, top, left + bw, top + bh, 16f * d, 16f * d, line)
        var y = top + pad + lh * 0.75f
        ltxt.color = 0x99FFFFFF.toInt()
        ltxt.textAlign = Paint.Align.LEFT
        cv.drawText("Keterangan", left + pad, y, ltxt)
        ltxt.color = Color.WHITE
        rows.forEach { m ->
            y += lh
            fill.color = colorOf(m)
            cv.drawCircle(left + pad + 4f * d, y - 4f * d, 4f * d, fill)
            ltxt.textAlign = Paint.Align.LEFT
            cv.drawText(mappingName(m), left + pad + 14f * d, y, ltxt)
            ltxt.textAlign = Paint.Align.RIGHT
            cv.drawText(mappingKey(m), left + bw - pad, y, ltxt)
        }
        ltxt.textAlign = Paint.Align.LEFT
    }

    private fun diagCard(cv: Canvas, d: Float) {
        ltxt.textSize = 10f * d
        ltxt.textAlign = Paint.Align.LEFT
        val pad = 8f * d
        val lh = 15f * d
        var w = 0f
        diag.forEach { w = maxOf(w, ltxt.measureText(it)) }
        val left = 12f * d
        val top = 110f * d
        fill.color = 0xCC000000.toInt()
        cv.drawRoundRect(left, top, left + w + pad * 2, top + pad * 2 + lh * diag.size, 12f * d, 12f * d, fill)
        ltxt.color = Color.WHITE
        diag.forEachIndexed { i, t -> cv.drawText(t, left + pad, top + pad + lh * (i + 0.8f), ltxt) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) return false
        val d = resources.displayMetrics.density
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                val hr = Store.size(context) * d * 1.3f
                val hit = items.lastOrNull { hypot(it.x * width - e.x, it.y * height - e.y) < hr }
                if (hit != null) {
                    dragId = hit.id
                    moved = false
                    sx = e.x
                    sy = e.y
                } else onTap?.invoke(e.x / width, e.y / height, width, height)
            }
            MotionEvent.ACTION_MOVE -> dragId?.let {
                if (!moved && hypot(e.x - sx, e.y - sy) > 8f * d) moved = true
                if (moved) onMove?.invoke(it, (e.x / width).coerceIn(0f, 1f), (e.y / height).coerceIn(0f, 1f))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragId?.let { if (moved) onDrop?.invoke() else onSelect?.invoke(it) }
                dragId = null
            }
        }
        return true
    }
}

class InputCatcher(c: Context) : FrameLayout(c) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        Bus.catcherFocus = hasWindowFocus
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            Bus.service?.feedMotion(e)
            return true
        }
        return super.dispatchGenericMotionEvent(e)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val s = Bus.service
        if (s != null && s.feedKey(e)) return true
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) s?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}

class OverlayService : Service() {
    companion object {
        const val EXTRA_PKG = "pkg"
        const val ACTION_TOGGLE = "com.keymaper.app.TOGGLE"
        const val ACTION_CLOSE = "com.keymaper.app.CLOSE"
        private const val CH = "keymaper_overlay"
    }

    private lateinit var wm: WindowManager
    private var layer: MarkerView? = null
    private var root: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var cursorLayer: FrameLayout? = null
    private var inputCatcher: InputCatcher? = null
    // Avoid stealing game focus while the game is still starting/loading.
    private var catcherReady = false
    private var catcherReadyJob: Runnable? = null
    private var mouseArrow: ImageView? = null
    private var padArrow: ImageView? = null
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var layerLp: WindowManager.LayoutParams
    private var pkg = ""
    private var land = false
    private var editing = false
    private var hidden = false
    private var panelExpanded = false
    private var pendingType: MapType? = null
    private var draft: Mapping? = null
    private var selectedId: String? = null
    private var namingId: String? = null
    private var showMarkers = true
    private var showAnalog = true
    private var showLegend = false
    private var legendPinned = false
    private var diagOn = false
    private val ui = Handler(Looper.getMainLooper())
    private var legendJob: Runnable? = null
    private var icLp: WindowManager.LayoutParams? = null
    private var list = mutableListOf<Mapping>()
    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = onInputDevicesChanged()
        override fun onInputDeviceRemoved(deviceId: Int) = onInputDevicesChanged()
        override fun onInputDeviceChanged(deviceId: Int) = onInputDevicesChanged()
    }

    private fun onInputDevicesChanged() {
        if (Build.VERSION.SDK_INT in 24..33 && Bus.gameFg && hasConnectedGamepad() &&
            !catcherReady && catcherReadyJob == null) {
            scheduleInputCatcher()
        } else {
            updateInputCatcher()
        }
    }

    override fun onCreate() {
        super.onCreate()
        (getSystemService(Context.INPUT_SERVICE) as InputManager)
            .registerInputDeviceListener(inputDeviceListener, ui)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    private fun overlayType() =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private fun dpi(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_CLOSE -> {
                stopOverlay()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                setHidden(!hidden)
                return START_STICKY
            }
        }
        // START_STICKY may restart this service with a null Intent after process reclaim.
        // Keep the selected game package so the overlay can rebuild instead of shutting down.
        val p = i?.getStringExtra(EXTRA_PKG)
        if (!p.isNullOrBlank()) {
            pkg = p
            getSharedPreferences("keymaper_runtime", MODE_PRIVATE)
                .edit().putString("active_pkg", p).apply()
        } else if (pkg.isEmpty()) {
            pkg = getSharedPreferences("keymaper_runtime", MODE_PRIVATE)
                .getString("active_pkg", "") ?: ""
        }
        if (pkg.isEmpty() || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startFg()
        if (root == null) build()
        Bus.gameFg = true
        scheduleInputCatcher()
        reload()
        applyVisibility()
        return START_STICKY
    }

    private fun stopOverlay() {
        getSharedPreferences("keymaper_runtime", MODE_PRIVATE)
            .edit().remove("active_pkg").apply()
        stopSelf()
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, "Overlay Keymaper", NotificationManager.IMPORTANCE_LOW))
        }
        ServiceCompat.startForeground(
            this, 1, notif(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
    }

    private fun notif(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_TOGGLE), flags
        )
        val close = PendingIntent.getService(
            this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_CLOSE), flags
        )
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Keymaper aktif")
            .setContentText(if (hidden) "Overlay disembunyikan" else "Overlay tampil")
            .setOngoing(true)
            .addAction(0, if (hidden) "Tampilkan" else "Sembunyikan", toggle)
            .addAction(0, "Tutup", close)
            .build()
    }

    private fun layerFlags(touch: Boolean): Int {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touch) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return f
    }

    private fun bg(color: Int, r: Int, stroke: Int = 0x33FFFFFF) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpi(r).toFloat()
        setStroke(dpi(1), stroke)
    }

    private fun build() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val type = overlayType()
        val mv = MarkerView(this)
        showMarkers = Store.showMarkers(this)
        showAnalog = Store.showAnalog(this)
        mv.showMarkers = showMarkers
        mv.showAnalog = showAnalog
        mv.showLegend = false
        mv.onTap = { fx, fy, w, h -> onLayerTap(fx, fy, w, h) }
        mv.onSelect = { id -> select(id) }
        mv.onMove = { id, fx, fy ->
            list = list.map { if (it.id == id) it.copy(x = fx, y = fy) else it }.toMutableList()
            mv.items = list.toList()
            mv.invalidate()
        }
        mv.onDrop = { persist() }
        layer = mv
        layerLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type, layerFlags(false), PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            layerLp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        wm.addView(mv, layerLp)

        // Android 7–13 need a tiny focusable catcher for gamepad key/hat events.
        // It is attached only while a physical gamepad is connected; Android 14+
        // relies on AccessibilityService input delivery and never gets this window.
        updateInputCatcher()

        val cl = FrameLayout(this)
        cursorLayer = cl
        mouseArrow = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_START; visibility = View.GONE; cl.addView(this) }
        padArrow = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_START; visibility = View.GONE; cl.addView(this) }
        applyCursors()
        wm.addView(
            cl,
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type, layerFlags(false), PixelFormat.TRANSLUCENT
            ).apply {
                if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
        )
        Bus.cursorUi = { kind, x, y, vis -> moveCursor(kind, x, y, vis) }
        Bus.onFg = { foreground ->
            applyVisibility()
            if (foreground) scheduleInputCatcher() else {
                catcherReadyJob?.let { ui.removeCallbacks(it) }
                catcherReadyJob = null
                catcherReady = false
                updateInputCatcher()
            }
        }
        Bus.refresh = {
            applyCursors()
            layer?.invalidate()
        }

        val bubble = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            setPadding(dpi(6), dpi(6), dpi(6), dpi(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF000000.toInt())
                setStroke(dpi(2), 0xFF8B5CF6.toInt())
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setOval(0, 0, v.width, v.height)
                }
            }
            layoutParams = LinearLayout.LayoutParams(dpi(40), dpi(40))
        }
        val pn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpi(7), dpi(5), dpi(7), dpi(7))
        }
        panel = pn
        panelExpanded = getSharedPreferences("keymaper_runtime", MODE_PRIVATE)
            .getBoolean("panel_expanded", false)
        val host = LimitedScroll(this) { (resources.displayMetrics.heightPixels * 0.62f).toInt() }.apply {
            visibility = if (panelExpanded) View.VISIBLE else View.GONE
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(pn, LinearLayout.LayoutParams(dpi(154), LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(5), dpi(4), dpi(8), dpi(4))
            addView(bubble)
            addView(TextView(this@OverlayService).apply {
                text = "KEYMAPER"
                setTextColor(Color.WHITE)
                textSize = 11f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dpi(8), 0, 0, 0)
            })
            addView(TextView(this@OverlayService).apply {
                text = "⌄"
                setTextColor(0xFFC4B5FD.toInt())
                textSize = 18f
                gravity = Gravity.CENTER
                setPadding(dpi(8), 0, dpi(2), 0)
            })
        }
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = bg(0xF20D0D12.toInt(), 16, 0xFF6D28D9.toInt())
            setPadding(dpi(3), dpi(3), dpi(3), dpi(3))
            addView(header)
            addView(host)
        }
        root = r
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpi(12)
            y = dpi(80)
        }
        header.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var ox = 0
            var oy = 0
            var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - sx).toInt()
                        val dy = (e.rawY - sy).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        if (moved) {
                            lp.x = ox + dx
                            lp.y = oy + dy
                            wm.updateViewLayout(r, lp)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) {
                        panelExpanded = host.visibility != View.VISIBLE
                        host.visibility = if (panelExpanded) View.VISIBLE else View.GONE
                        getSharedPreferences("keymaper_runtime", MODE_PRIVATE)
                            .edit().putBoolean("panel_expanded", panelExpanded).apply()
                    }
                }
                return true
            }
        })
        wm.addView(r, lp)
        refreshPanel()
        applyVisibility()
    }

    private fun btn(text: String, accent: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            val glyph = when {
                text.contains("Edit") || text == "Main" -> "✎"
                text.contains("Tombol") -> "＋"
                text.contains("Tahan") -> "◉"
                text.contains("Stick") -> "✥"
                text.contains("Look") -> "⌖"
                text.contains("Panah") -> "➤"
                text.contains("Klik") -> "◎"
                text == "Preset" -> "▤"
                text == "Reset" || text == "Hapus" -> "⌫"
                text == "Mapping" -> "▦"
                text == "Analog" -> "✥"
                text == "Info" -> "ⓘ"
                text == "Uji" -> "⌁"
                text == "Sembunyi" -> "◌"
                text == "Tutup" -> "×"
                text == "Nama" -> "✎"
                text == "Selesai" || text == "Lewati" -> "✓"
                text == "Batal" -> "↶"
                else -> "◆"
            }
            this.text = "$glyph   $text"
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            setPadding(dpi(12), 0, dpi(8), 0)
            background = bg(if (accent) 0xFF6D28D9.toInt() else 0xFF202027.toInt(), 9,
                if (accent) 0xFF9B7AFB.toInt() else 0x33FFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpi(35)).apply {
                topMargin = dpi(3)
                bottomMargin = dpi(3)
            }
            setOnClickListener { onClick() }
        }

    private fun hint(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFFC4B5FD.toInt())
        textSize = 10f
        maxLines = 1
        setPadding(dpi(10), 0, dpi(4), 0)
    }

    private fun refreshPanel() {
        val p = panel ?: return
        p.removeAllViews()
        val nid = namingId
        if (nid != null) {
            p.addView(hint("Fungsi tombol:"))
            listOf("Serang", "Lompat", "Skill 1", "Skill 2", "Skill 3", "Jongkok", "Reload", "Item", "Lari", "Interaksi")
                .forEach { n -> p.addView(btn(n) { setName(nid, n) }) }
            p.addView(btn("Lewati", true) { namingId = null; refreshPanel() })
            return
        }
        if (draft != null) {
            p.addView(hint("Tekan tombol FISIK gamepad atau keyboard"))
            p.addView(hint("Keyboard layar tidak diterima"))
            p.addView(btn("Batal") { cancelDraft() })
            return
        }
        p.addView(btn(if (editing) "Main" else "Edit", true) { toggleEdit() })
        if (editing) {
            val sid = selectedId
            if (sid != null) {
                p.addView(hint("Geser untuk pindah"))
                p.addView(btn("Nama") { namingId = sid; refreshPanel() })
                p.addView(btn("Hapus") { list.removeAll { it.id == sid }; select(null); persist() })
                p.addView(btn("Selesai") { select(null) })
            } else if (pendingType != null) {
                p.addView(hint("1. Ketuk posisi tombol di layar"))
                p.addView(hint("2. Tekan tombol fisik gamepad/keyboard"))
                p.addView(btn("Batal") { pendingType = null; refreshPanel() })
            } else {
                p.addView(btn("+Tombol") { startAdd(MapType.TAP) })
                p.addView(btn("+Tahan") { startAdd(MapType.HOLD) })
                p.addView(btn("+Stick") { startAdd(MapType.STICK) })
                p.addView(btn("+Look") { startAdd(MapType.LOOK) })
                p.addView(btn("+Panah") { startAdd(MapType.CURSOR_TOGGLE) })
                p.addView(btn("+Klik") { startAdd(MapType.CURSOR_CLICK) })
                p.addView(btn("Preset") { managePresets() })
                p.addView(btn("Reset") { list.clear(); persist() })
            }
        }
        p.addView(btn("Mapping", showMarkers) { toggleMarkers() })
        p.addView(btn("Analog", showAnalog) { toggleAnalog() })
        p.addView(btn("Info", showLegend) { toggleLegend() })
        p.addView(btn("Uji", diagOn) { toggleDiag() })
        p.addView(btn("Sembunyi") { setHidden(true) })
        p.addView(btn("Tutup") { stopOverlay() })
    }

    private fun showServiceDialog(builder: AlertDialog.Builder): AlertDialog {
        val dialog = builder.create()
        // Service tidak memiliki Activity window token; gunakan tipe window overlay.
        dialog.window?.setType(overlayType())
        dialog.show()
        return dialog
    }

    private fun managePresets() {
        val saved = runCatching { Store.presets(this) }.getOrElse {
            Toast.makeText(this, "Gagal membaca preset: ${it.message}", Toast.LENGTH_LONG).show()
            emptyList()
        }
        val choices = mutableListOf("＋ Simpan mapping saat ini sebagai preset")
        choices.addAll(saved.map { "Terapkan: ${it.name}" })
        choices.addAll(saved.map { "Ekspor: ${it.name}" })
        choices.addAll(saved.map { "Hapus: ${it.name}" })
        showServiceDialog(AlertDialog.Builder(this).setTitle("Preset mapping")
            .setItems(choices.toTypedArray()) { _, which ->
                when {
                    which == 0 -> {
                        val field = EditText(this).apply {
                            hint = "Nama preset (mis. FPS)"
                            setSingleLine(true)
                        }
                        showServiceDialog(AlertDialog.Builder(this)
                            .setTitle("Simpan mapping sebagai preset")
                            .setMessage("Simpan ${list.size} mapping untuk dipakai di game lain.")
                            .setView(field)
                            .setNegativeButton("Batal", null)
                            .setPositiveButton("Simpan") { _, _ ->
                                val name = field.text.toString().trim()
                                if (name.isBlank()) {
                                    Toast.makeText(this, "Nama preset wajib diisi", Toast.LENGTH_LONG).show()
                                } else if (list.isEmpty()) {
                                    Toast.makeText(this, "Belum ada mapping untuk disimpan", Toast.LENGTH_LONG).show()
                                } else {
                                    runCatching { Store.savePreset(this, name, list.toList()) }
                                        .onSuccess { Toast.makeText(this, "Preset $name tersimpan", Toast.LENGTH_LONG).show() }
                                        .onFailure { Toast.makeText(this, "Gagal menyimpan preset: ${it.message}", Toast.LENGTH_LONG).show() }
                                }
                            })
                    }
                    which <= saved.size -> {
                        val preset = saved.getOrNull(which - 1) ?: return@setItems
                        runCatching { Store.applyPreset(this, pkg, land, preset) }
                            .onSuccess { applied ->
                                list = applied.toMutableList()
                                Bus.mappings = list.toList()
                                layer?.items = list.toList()
                                layer?.invalidate()
                                persist()
                                refreshPanel()
                                Toast.makeText(this, "Preset ${preset.name} diterapkan", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure { Toast.makeText(this, "Gagal menerapkan preset: ${it.message}", Toast.LENGTH_LONG).show() }
                    }
                    which <= saved.size * 2 -> {
                        val preset = saved.getOrNull(which - saved.size - 1) ?: return@setItems
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_SUBJECT, "Preset Keymaper - ${preset.name}")
                            putExtra(Intent.EXTRA_TEXT, Store.exportPreset(preset))
                        }
                        startActivity(Intent.createChooser(share, "Ekspor preset ${preset.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    else -> {
                        val preset = saved.getOrNull(which - saved.size * 2 - 1) ?: return@setItems
                        showServiceDialog(AlertDialog.Builder(this).setMessage("Hapus preset ${preset.name}?")
                            .setNegativeButton("Batal", null)
                            .setPositiveButton("Hapus") { _, _ ->
                                runCatching { Store.deletePreset(this, preset.name) }
                                    .onSuccess { Toast.makeText(this, "Preset dihapus", Toast.LENGTH_SHORT).show() }
                                    .onFailure { Toast.makeText(this, "Gagal menghapus preset", Toast.LENGTH_LONG).show() }
                            })
                    }
                }
            }.setNegativeButton("Tutup", null))
    }

    private fun startAdd(t: MapType) {
        pendingType = t
        refreshPanel()
    }

    private fun cancelDraft() {
        draft = null
        pendingType = null
        Bus.bindListener = null
        layer?.draft = null
        layer?.invalidate()
        refreshPanel()
    }

    private fun toggleEdit() {
        editing = !editing
        Bus.playing = !editing
        layerLp.flags = layerFlags(editing)
        layer?.editing = editing
        layer?.let { wm.updateViewLayout(it, layerLp) }
        if (!editing) {
            selectedId = null
            namingId = null
            layer?.selectedId = null
            cancelDraft()
            persist()
            setLegend(false, false)
        }
        refreshPanel()
        layer?.invalidate()
    }

    private fun setHidden(h: Boolean) {
        if (h && editing) toggleEdit()
        hidden = h
        applyVisibility()
        getSystemService(NotificationManager::class.java).notify(1, notif())
    }

    private fun select(id: String?) {
        selectedId = id
        layer?.selectedId = id
        refreshPanel()
        layer?.invalidate()
    }

    private fun setName(id: String, n: String) {
        list = list.map { if (it.id == id) it.copy(name = n) else it }.toMutableList()
        namingId = null
        persist()
        refreshPanel()
    }

    private fun toggleMarkers() {
        showMarkers = !showMarkers
        Store.setShowMarkers(this, showMarkers)
        layer?.showMarkers = showMarkers
        layer?.invalidate()
        refreshPanel()
    }

    private fun toggleAnalog() {
        showAnalog = !showAnalog
        Store.setShowAnalog(this, showAnalog)
        layer?.showAnalog = showAnalog
        layer?.invalidate()
        refreshPanel()
    }

    private fun setLegend(on: Boolean, pin: Boolean) {
        legendJob?.let { ui.removeCallbacks(it) }
        legendJob = null
        showLegend = on
        legendPinned = on && pin
        layer?.showLegend = on
        layer?.invalidate()
        refreshPanel()
        if (on && !pin) {
            val r = Runnable { if (!legendPinned) setLegend(false, false) }
            legendJob = r
            ui.postDelayed(r, 8000)
        }
    }

    private fun toggleLegend() = setLegend(!showLegend, true)

    private fun toggleDiag() {
        diagOn = !diagOn
        if (diagOn) diagTick() else {
            layer?.diag = emptyList()
            layer?.invalidate()
        }
        refreshPanel()
    }

    private fun diagTick() {
        if (!diagOn) return
        fun f(v: Float) = String.format("%.1f", v)
        layer?.diag = listOf(
            "Fokus input: " + (if (Bus.catcherFocus) "Ya" else "Tidak"),
            "Game aktif: " + (if (Bus.gameFg) "Ya" else "Tidak"),
            "L: ${f(Bus.dbgAx)}, ${f(Bus.dbgAy)}",
            "R: ${f(Bus.dbgRx)}, ${f(Bus.dbgRy)}",
            "Hat: ${f(Bus.dbgHx)}, ${f(Bus.dbgHy)}",
            "Tombol: ${Bus.lastKey}"
        )
        layer?.invalidate()
        ui.postDelayed({ diagTick() }, 300)
    }

    private fun hasConnectedGamepad(): Boolean =
        InputDevice.getDeviceIds().any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            if (device.isVirtual) return@any false
            val sources = device.sources
            (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
        }

    private fun removeInputCatcher() {
        inputCatcher?.let { view -> runCatching { wm.removeView(view) } }
        inputCatcher = null
        icLp = null
        Bus.catcherFocus = false
    }

    private fun scheduleInputCatcher() {
        catcherReadyJob?.let { ui.removeCallbacks(it) }
        catcherReady = false
        removeInputCatcher()
        if (Build.VERSION.SDK_INT !in 24..33 || !Store.focusInput(this) ||
            !Bus.gameFg || !hasConnectedGamepad()) return
        // Let the game's first activity/window finish startup before requesting focus.
        val job = Runnable {
            catcherReadyJob = null
            catcherReady = true
            updateInputCatcher()
        }
        catcherReadyJob = job
        ui.postDelayed(job, 2500L)
    }

    private fun updateInputCatcher() {
        if (root == null) return
        val shouldAttach = Build.VERSION.SDK_INT in 24..33 &&
            catcherReady && Store.focusInput(this) && Bus.gameFg && hasConnectedGamepad()
        if (!shouldAttach) {
            removeInputCatcher()
            return
        }
        if (inputCatcher != null) return

        val catcher = InputCatcher(this)
        val params = WindowManager.LayoutParams(
            1, 1, overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        runCatching {
            wm.addView(catcher, params)
            inputCatcher = catcher
            icLp = params
            catcher.requestFocus()
        }.onFailure {
            inputCatcher = null
            icLp = null
            Bus.catcherFocus = false
        }
    }

    private fun applyVisibility() {
        root?.visibility = if (hidden) View.GONE else View.VISIBLE
        val gameVisible = !hidden && Bus.gameFg
        layer?.visibility = if (gameVisible) View.VISIBLE else View.GONE
        cursorLayer?.visibility = if (gameVisible) View.VISIBLE else View.GONE
    }

    private fun onLayerTap(fx: Float, fy: Float, w: Int, h: Int) {
        if (!editing || draft != null) return
        if (selectedId != null) {
            select(null)
            return
        }
        val t = pendingType ?: run {
            Toast.makeText(this, "Pilih jenis tombol dulu", Toast.LENGTH_SHORT).show()
            return
        }
        if (t == MapType.STICK || t == MapType.LOOK) {
            list.removeAll { it.type == t }
            list.add(Mapping(UUID.randomUUID().toString(), t, 0, fx, fy, name = if (t == MapType.STICK) "Gerak" else "Bidik"))
            pendingType = null
            persist()
            refreshPanel()
        } else {
            val nm = when (t) {
                MapType.CURSOR_TOGGLE -> "Panah"
                MapType.CURSOR_CLICK -> "Klik"
                else -> ""
            }
            val d = Mapping(UUID.randomUUID().toString(), t, 0, fx, fy, name = nm)
            draft = d
            layer?.draft = d
            if (Bus.service == null) {
                Toast.makeText(this, "Aktifkan layanan aksesibilitas di Pengaturan", Toast.LENGTH_LONG).show()
            }
            Bus.bindStartedAt = android.os.SystemClock.uptimeMillis()
            Bus.bindListener = { code -> finishBind(code) }
            refreshPanel()
            layer?.invalidate()
        }
    }

    private fun finishBind(code: Int) {
        val d = draft ?: return
        list.removeAll { it.key == code && it.type != MapType.STICK && it.type != MapType.LOOK }
        list.add(d.copy(key = code))
        namingId = if (d.type == MapType.TAP || d.type == MapType.HOLD) d.id else null
        draft = null
        pendingType = null
        Bus.bindListener = null
        layer?.draft = null
        persist()
        refreshPanel()
        Toast.makeText(this, "Tombol ${keyLabel(code)} terpasang", Toast.LENGTH_SHORT).show()
    }

    private fun applyCursors() {
        val sz = (Store.cursorSize(this) * resources.displayMetrics.density).toInt()
        listOf(mouseArrow to 0, padArrow to 1).forEach { (iv, k) ->
            iv?.let {
                it.layoutParams = FrameLayout.LayoutParams(sz, sz)
                applyCursor(it, k)
            }
        }
    }

    private fun moveCursor(kind: Int, x: Float, y: Float, vis: Boolean) {
        val iv = (if (kind == 1) padArrow else mouseArrow) ?: return
        val show = vis && (kind == 1 || Store.mouseArrow(this))
        iv.visibility = if (show) View.VISIBLE else View.GONE
        iv.translationX = x
        iv.translationY = y
    }

    private fun persist() {
        Store.saveMappings(this, pkg, land, list)
        Bus.mappings = list.toList()
        layer?.items = list.toList()
        layer?.invalidate()
    }

    private fun reload() {
        land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        list = Store.mappings(this, pkg, land).toMutableList()
        Bus.mappings = list.toList()
        Bus.playing = !editing
        Bus.active = true
        Bus.gamePkg = pkg
        Bus.gameFg = true
        layer?.items = list.toList()
        layer?.invalidate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (root != null) reload()
    }

    override fun onDestroy() {
        (getSystemService(Context.INPUT_SERVICE) as InputManager)
            .unregisterInputDeviceListener(inputDeviceListener)
        catcherReadyJob?.let { ui.removeCallbacks(it) }
        catcherReadyJob = null
        catcherReady = false
        Bus.catcherFocus = false
        Bus.playing = false
        Bus.active = false
        Bus.bindListener = null
        Bus.cursorUi = null
        Bus.refresh = null
        Bus.onFg = null
        diagOn = false
        ui.removeCallbacksAndMessages(null)
        Bus.mappings = emptyList()
        runCatching { layer?.let { wm.removeView(it) } }
        runCatching { inputCatcher?.let { wm.removeView(it) } }
        inputCatcher = null
        runCatching { cursorLayer?.let { wm.removeView(it) } }
        runCatching { root?.let { wm.removeView(it) } }
        layer = null
        cursorLayer = null
        mouseArrow = null
        padArrow = null
        root = null
        super.onDestroy()
    }
}
