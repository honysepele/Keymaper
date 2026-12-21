package com.keymaper.app

import android.app.Notification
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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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

class LimitedScroll(c: Context, private val maxW: () -> Int) : HorizontalScrollView(c) {
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(MeasureSpec.makeMeasureSpec(maxW(), MeasureSpec.AT_MOST), h)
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
        MapType.CURSOR_TOGGLE, MapType.CURSOR_CLICK -> 0xFF14B8A6.toInt()
        MapType.STICK, MapType.LOOK -> 0xFF3B82F6.toInt()
        else -> 0xFF8B3DFF.toInt()
    }

    override fun onDraw(cv: Canvas) {
        val d = resources.displayMetrics.density
        val a = (Store.opacity(context) * 255).toInt()
        val r = Store.size(context) * d
        if (editing) cv.drawColor(0x44000000)
        if (showMarkers || editing) {
            items.forEach { draw(cv, it, r, a, d, false) }
            draft?.let { draw(cv, it, r, 255, d, true) }
        }
        if (showLegend) legend(cv, d)
    }

    private fun draw(cv: Canvas, m: Mapping, r: Float, a: Int, d: Float, isDraft: Boolean) {
        val cx = m.x * width
        val cy = m.y * height
        val big = m.type == MapType.STICK || m.type == MapType.LOOK
        val rr = if (big) m.radius * min(width, height) else r
        val sel = m.id == selectedId
        fill.color = if (isDraft) 0xFFFFB020.toInt() else colorOf(m)
        fill.alpha = if (big) a / 3 else a
        line.color = if (sel) 0xFFFFD27A.toInt() else Color.WHITE
        line.alpha = if (sel) 255 else a
        line.strokeWidth = (if (sel) 3f else 1.5f) * d
        cv.drawCircle(cx, cy, rr, fill)
        cv.drawCircle(cx, cy, rr, line)
        if (big) {
            fill.alpha = a
            cv.drawCircle(cx, cy, r * 0.75f, fill)
            cv.drawCircle(cx, cy, r * 0.75f, line)
        }
        txt.alpha = 255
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
        ltxt.textSize = 12f * d
        val pad = 10f * d
        val lh = 19f * d
        var w = ltxt.measureText("Keterangan")
        rows.forEach { w = maxOf(w, ltxt.measureText(mappingName(it)) + ltxt.measureText(mappingKey(it)) + 38f * d) }
        val bw = w + pad * 2
        val bh = pad * 2 + lh * (rows.size + 1)
        val left = width - bw - 12f * d
        val top = 16f * d
        fill.color = 0xD9140A2B.toInt()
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

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) return false
        val d = resources.displayMetrics.density
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                val hr = Store.size(context) * d * 1.3f
                val hit = items.lastOrNull { m ->
                    val targetRadius = if (m.type == MapType.STICK || m.type == MapType.LOOK) {
                        m.radius * min(width, height)
                    } else hr
                    hypot(m.x * width - e.x, m.y * height - e.y) < maxOf(hr, targetRadius)
                }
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
    private var mouseArrow: ImageView? = null
    private var padArrow: ImageView? = null
    private var statsView: TextView? = null
    private val statsHandler = Handler(Looper.getMainLooper())
    private val statsTick = object : Runnable {
        override fun run() {
            val hz = runCatching { wm.defaultDisplay.refreshRate }.getOrDefault(0f)
            statsView?.text = if (hz > 0f) "Layar ${hz.toInt()} Hz" else "Refresh layar"
            statsHandler.postDelayed(this, 1500)
        }
    }
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var layerLp: WindowManager.LayoutParams
    private var pkg = ""
    private var land = false
    private var editing = false
    private var hidden = false
    private var pendingType: MapType? = null
    private var draft: Mapping? = null
    private var selectedId: String? = null
    private var namingId: String? = null
    private var showMarkers = true
    private var showLegend = true
    private var list = mutableListOf<Mapping>()

    override fun onBind(intent: Intent?): IBinder? = null

    private fun dpi(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_CLOSE -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                setHidden(!hidden)
                return START_STICKY
            }
        }
        val p = i?.getStringExtra(EXTRA_PKG)
        if (p != null) pkg = p
        if (pkg.isEmpty() || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startFg()
        if (root == null) build()
        reload()
        return START_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Overlay Keymaper", NotificationManager.IMPORTANCE_LOW))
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
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val mv = MarkerView(this)
        showMarkers = Store.showMarkers(this)
        showLegend = Store.showLegend(this)
        mv.showMarkers = showMarkers
        mv.showLegend = showLegend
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
        val stats = TextView(this).apply {
            text = "Layar -- Hz"
            setTextColor(Color.WHITE)
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dpi(10), dpi(6), dpi(10), dpi(6))
            background = bg(0xB8140A2B.toInt(), 14)
        }
        statsView = stats
        wm.addView(
            stats,
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type, layerFlags(false), PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dpi(10)
                y = dpi(42)
                if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
        )
        statsHandler.post(statsTick)
        Bus.cursorUi = { kind, x, y, vis -> moveCursor(kind, x, y, vis) }
        Bus.refresh = {
            applyCursors()
            layer?.invalidate()
        }

        val bubble = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            setPadding(dpi(6), dpi(6), dpi(6), dpi(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE6140A2B.toInt())
                setStroke(dpi(1), 0x66FFFFFF)
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setOval(0, 0, v.width, v.height)
                }
            }
            layoutParams = LinearLayout.LayoutParams(dpi(46), dpi(46))
        }
        val pn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(4), 0, dpi(4), 0)
        }
        panel = pn
        val host = LimitedScroll(this) { resources.displayMetrics.widthPixels - dpi(90) }.apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            addView(pn)
        }
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg(0xCC140A2B.toInt(), 30)
            setPadding(dpi(3), dpi(3), dpi(3), dpi(3))
            addView(bubble)
            addView(host)
        }
        root = r
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpi(12)
            y = dpi(80)
        }
        bubble.setOnTouchListener(object : View.OnTouchListener {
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
                        host.visibility = if (host.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    }
                }
                return true
            }
        })
        wm.addView(r, lp)
        refreshPanel()
    }

    private fun btn(text: String, accent: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            background = bg(if (accent) 0xFF8B3DFF.toInt() else 0x33FFFFFF, 18)
            layoutParams = LinearLayout.LayoutParams(dpi(78), dpi(38)).apply { marginStart = dpi(6) }
            setOnClickListener { onClick() }
        }

    private fun hint(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFFFFD27A.toInt())
        textSize = 12f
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
            p.addView(hint("Tekan tombol keyboard/gamepad/mouse"))
            p.addView(btn("Batal") { cancelDraft() })
            return
        }
        p.addView(btn(if (editing) "Main" else "Edit", true) { toggleEdit() })
        if (editing) {
            val sid = selectedId
            if (sid != null) {
                val selected = list.firstOrNull { it.id == sid }
                p.addView(hint(if (selected?.type == MapType.STICK) "Geser analog ke sudut yang diinginkan" else "Geser untuk pindah"))
                if (selected?.type == MapType.STICK || selected?.type == MapType.LOOK) {
                    p.addView(btn("Ukuran −") { resizeSelected(-0.02f) })
                    p.addView(btn("Ukuran +") { resizeSelected(0.02f) })
                }
                p.addView(btn("Nama") { namingId = sid; refreshPanel() })
                p.addView(btn("Hapus") { list.removeAll { it.id == sid }; select(null); persist() })
                p.addView(btn("Selesai") { select(null) })
            } else if (pendingType != null) {
                p.addView(hint("Ketuk posisi di layar"))
                p.addView(btn("Batal") { pendingType = null; refreshPanel() })
            } else {
                p.addView(btn("+Tombol") { startAdd(MapType.TAP) })
                p.addView(btn("+Tahan") { startAdd(MapType.HOLD) })
                p.addView(btn("+Stick") { startAdd(MapType.STICK) })
                p.addView(btn("+Look") { startAdd(MapType.LOOK) })
                p.addView(btn("+Panah") { startAdd(MapType.CURSOR_TOGGLE) })
                p.addView(btn("+Klik") { startAdd(MapType.CURSOR_CLICK) })
                p.addView(btn("Reset") { list.clear(); persist() })
            }
        }
        p.addView(btn(if (showMarkers) "Tombol On" else "Tombol Off") { toggleMarkers() })
        p.addView(btn(if (showLegend) "Info On" else "Info Off") { toggleLegend() })
        p.addView(btn("Sembunyi") { setHidden(true) })
        p.addView(btn("Tutup") { stopSelf() })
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
        }
        refreshPanel()
        layer?.invalidate()
    }

    private fun setHidden(h: Boolean) {
        if (h && editing) toggleEdit()
        hidden = h
        val v = if (h) View.GONE else View.VISIBLE
        root?.visibility = v
        layer?.visibility = v
        cursorLayer?.visibility = v
        statsView?.visibility = v
        getSystemService(NotificationManager::class.java).notify(1, notif())
    }

    private fun resizeSelected(delta: Float) {
        val id = selectedId ?: return
        list = list.map {
            if (it.id == id && (it.type == MapType.STICK || it.type == MapType.LOOK)) {
                it.copy(radius = (it.radius + delta).coerceIn(0.06f, 0.32f))
            } else it
        }.toMutableList()
        persist()
        refreshPanel()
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

    private fun toggleLegend() {
        showLegend = !showLegend
        Store.setShowLegend(this, showLegend)
        layer?.showLegend = showLegend
        layer?.invalidate()
        refreshPanel()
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
        iv.translationX = x - iv.width / 2f
        iv.translationY = y - iv.height / 2f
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
        layer?.items = list.toList()
        layer?.invalidate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (root != null) reload()
    }

    override fun onDestroy() {
        Bus.playing = false
        Bus.active = false
        Bus.bindListener = null
        Bus.cursorUi = null
        Bus.refresh = null
        Bus.mappings = emptyList()
        runCatching { layer?.let { wm.removeView(it) } }
        statsHandler.removeCallbacks(statsTick)
        runCatching { statsView?.let { wm.removeView(it) } }
        runCatching { cursorLayer?.let { wm.removeView(it) } }
        runCatching { root?.let { wm.removeView(it) } }
        layer = null
        cursorLayer = null
        statsView = null
        mouseArrow = null
        padArrow = null
        root = null
        super.onDestroy()
    }
}
