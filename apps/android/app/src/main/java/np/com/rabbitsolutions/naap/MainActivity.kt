package np.com.rabbitsolutions.naap

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.UnavailableException
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

class MainActivity : AppCompatActivity(), GLSurfaceView.Renderer {

    enum class Mode(val title: String) { LENGTH("Length"), AREA("Area"), HEIGHT("Height"), ROOM("Room"), BOARD("Board") }

    private lateinit var surface: GLSurfaceView
    private lateinit var overlay: OverlayView
    private lateinit var store: Store
    private val bg = BackgroundRenderer()

    private var session: Session? = null
    private var installAsked = false
    private var viewW = 1; private var viewH = 1
    @Volatile private var geometryChanged = false

    // Work handed from the UI thread to the camera thread.
    private val jobs = ConcurrentLinkedQueue<(Frame) -> Unit>()

    // State touched only on the camera thread.
    private var mode = Mode.LENGTH
    private val anchors = mutableListOf<Anchor>()
    private var floorClosed = false        // area / room outline closed
    private var heightTop: Float? = null   // live height for Height and Room
    private var done = false
    private var testA4 = false             // accuracy check against an A4 sheet
    private val samples = ArrayDeque<Pair<Long, FloatArray>>()
    private var live: FloatArray? = null
    private var liveDist = 0f
    private var steady = false
    private var heldPlane: Pair<FloatArray, FloatArray>? = null // point, normal (from real planes only)
    private var heldUntil = 0L
    private var lastHitAt = 0L
    private var lastCamPos: FloatArray? = null
    private var lastCamAt = 0L
    private var camSpeed = 0f
    @Volatile private var lastParts: List<Part> = emptyList()

    @Volatile private var unit = "cm"
    @Volatile private var cal = 1f
    @Volatile private var useDepth = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this)

        surface = findViewById(R.id.surface)
        overlay = findViewById(R.id.overlay)
        surface.preserveEGLContextOnPause = true
        surface.setEGLContextClientVersion(2)
        surface.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        surface.setRenderer(this)
        surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        buildModes()
        findViewById<TextView>(R.id.btnUnit).setOnClickListener {
            unit = Units.ALL[(Units.ALL.indexOf(unit) + 1) % Units.ALL.size]
            store.unit = unit; (it as TextView).text = unit
        }
        findViewById<TextView>(R.id.btnAdd).setOnClickListener { jobs.add { addPoint() } }
        findViewById<TextView>(R.id.btnUndo).setOnClickListener { jobs.add { undo() } }
        findViewById<TextView>(R.id.btnUndo).setOnLongClickListener { jobs.add { clear() }; buzz(); true }
        findViewById<TextView>(R.id.btnSave).setOnClickListener { val p = lastParts; saveDialog(p) }
        findViewById<TextView>(R.id.btnSaved).setOnClickListener { menu() }
        if (intent.getBooleanExtra("testA4", false)) startA4Test()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getBooleanExtra("testA4", false)) startA4Test()
    }

    private fun buildModes() {
        val box = findViewById<LinearLayout>(R.id.modes)
        box.removeAllViews()
        Mode.values().forEach { m ->
            val t = TextView(this).apply {
                text = m.title; gravity = Gravity.CENTER; textSize = 12.5f
                setTextColor(Ui.INK); setBackgroundResource(R.drawable.mode_chip)
                isSelected = m == Mode.LENGTH
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    for (i in 0 until box.childCount) box.getChildAt(i).isSelected = false
                    isSelected = true
                    jobs.add { clear(); testA4 = false; mode = m }
                }
            }
            box.addView(t)
        }
    }

    private fun selectMode(m: Mode) {
        val box = findViewById<LinearLayout>(R.id.modes)
        for (i in 0 until box.childCount) box.getChildAt(i).isSelected = i == m.ordinal
    }

    private fun buzz() { if (store.haptic) overlay.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

    // ---------- lifecycle ----------

    override fun onResume() {
        super.onResume()
        unit = store.unit; cal = store.cal
        findViewById<TextView>(R.id.btnUnit).text = unit
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1); return
        }
        val wantDepth = store.depth
        if (session != null && wantDepth != useDepth) { session?.close(); session = null }
        useDepth = wantDepth
        if (session == null) {
            try {
                when (ArCoreApk.getInstance().requestInstall(this, !installAsked)) {
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { installAsked = true; return }
                    ArCoreApk.InstallStatus.INSTALLED -> {}
                }
                val s = Session(this)
                val cfg = Config(s).apply {
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                    focusMode = Config.FocusMode.AUTO
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    lightEstimationMode = Config.LightEstimationMode.DISABLED
                    instantPlacementMode = Config.InstantPlacementMode.DISABLED
                    // Depth from motion works on most ARCore phones; no depth sensor needed.
                    depthMode = if (useDepth && s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
                }
                s.configure(cfg)
                session = s
            } catch (e: UnavailableException) {
                Ui.toast(this, "This phone can't run AR (${e.javaClass.simpleName.removeSuffix("Exception")}). Photo measuring still works.")
                return
            } catch (e: Exception) {
                Ui.toast(this, "AR could not start: ${e.message}"); return
            }
        }
        try { session?.resume() } catch (e: Exception) {
            Ui.toast(this, "Camera is busy. Close other camera apps and try again."); session = null; return
        }
        geometryChanged = true
        surface.onResume()
    }

    override fun onPause() {
        super.onPause()
        surface.onPause()
        session?.pause()
    }

    override fun onDestroy() {
        session?.close(); session = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(rc: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(rc, perms, res)
        if (res.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            Ui.toast(this, "Naap needs the camera to measure."); finish()
        }
    }

    // ---------- camera thread ----------

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        bg.create()
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        viewW = w; viewH = h
        geometryChanged = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return
        try {
            s.setCameraTextureName(bg.textureId)
            if (geometryChanged) { s.setDisplayGeometry(Surface.ROTATION_0, viewW, viewH); geometryChanged = false }
            val frame = s.update()
            bg.draw(frame)
            while (true) { val j = jobs.poll() ?: break; j(frame) }
            step(frame)
        } catch (e: Throwable) {
            // keep the camera running; one bad frame should never stop measuring
        }
    }

    private fun step(frame: Frame) {
        val cam = frame.camera
        val now = SystemClock.uptimeMillis()
        val proj = FloatArray(16); val view = FloatArray(16); val vp = FloatArray(16)
        cam.getProjectionMatrix(proj, 0, 0.03f, 100f)
        cam.getViewMatrix(view, 0)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        val scr: (FloatArray?) -> FloatArray? = { p ->
            if (p == null) null else {
                val o = FloatArray(4)
                Matrix.multiplyMV(o, 0, vp, 0, floatArrayOf(p[0], p[1], p[2], 1f), 0)
                if (o[3] <= 0.0001f) null else floatArrayOf((o[0] / o[3] + 1) / 2 * viewW, (1 - o[1] / o[3]) / 2 * viewH)
            }
        }

        if (cam.trackingState != TrackingState.TRACKING) {
            live = null; samples.clear(); steady = false
            val why = when (cam.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark. Turn on a light."
                TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast. Slow down."
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Plain surface. Aim at something with texture."
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "Camera is busy."
                else -> "Move the phone slowly from side to side to start."
            }
            publish(frame, scr, "Starting AR", why, 1)
            return
        }

        val cp = cam.pose.translation
        lastCamPos?.let { val dt = (now - lastCamAt) / 1000f; if (dt > 0) camSpeed = camSpeed * 0.8f + 0.2f * V.dist(it, cp) / dt }
        lastCamPos = cp; lastCamAt = now

        // Aim at the screen centre. Only trust hits that are a sensible distance away:
        // a stray feature point far away is what makes a reading jump by many metres.
        var hitPos: FloatArray? = null
        var held = false
        for (h in frame.hitTest(viewW / 2f, viewH / 2f)) {
            val t = h.trackable
            val p = h.hitPose.translation
            val d = V.dist(p, cp)
            if (d < 0.08f || d > 6f) continue
            val ok = when (t) {
                is Plane -> t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(h.hitPose) && t.subsumedBy == null
                is DepthPoint -> useDepth && d <= 4f
                is Point -> t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL && d <= 3f
                else -> false
            }
            if (!ok) continue
            hitPos = p
            if (t is Plane) { heldPlane = p to h.hitPose.yAxis; heldUntil = now + 5000 }
            lastHitAt = now
            break
        }
        val dir = cam.pose.zAxis.let { floatArrayOf(-it[0], -it[1], -it[2]) }
        if (hitPos == null) {
            // keep measuring on the last real surface for a few seconds
            val hp = heldPlane
            if (hp != null && now < heldUntil) {
                val den = V.dot(hp.second, dir)
                if (abs(den) > 0.64f) {
                    val t = V.dot(V.sub(hp.first, cp), hp.second) / den
                    if (t in 0.08f..6f) { hitPos = V.add(cp, V.mul(dir, t)); held = true }
                }
            }
        }

        // Smooth: median of the last 300 ms. "Steady" allows more wobble further away.
        val hp = hitPos
        if (hp != null) {
            samples.addLast(now to hp)
            while (samples.isNotEmpty() && now - samples.first().first > 300) samples.removeFirst()
            val m = floatArrayOf(
                V.median(samples.map { it.second[0] }), V.median(samples.map { it.second[1] }), V.median(samples.map { it.second[2] }))
            val spread = samples.maxOf { V.dist(it.second, m) }
            liveDist = V.dist(m, cp)
            steady = samples.size >= 4 && spread < 0.003f + 0.006f * liveDist
            live = m
        } else {
            samples.clear(); steady = false; live = null
        }

        // Height for Height mode, and ceiling height for Room once the floor is closed.
        if (!done && ((mode == Mode.HEIGHT && anchors.size == 1) || (mode == Mode.ROOM && floorClosed))) {
            val base = pts().first()
            heightTop = V.rayHeight(base, cp, dir)?.takeIf { it > 0.05f && it < 8f }
        }

        val away = if (live != null) String.format(Locale.US, " · %.2f m away", liveDist * cal) else ""
        val chip = when {
            live == null -> ""
            held -> "Held surface$away"
            steady -> "Steady$away"
            else -> "Hold still…$away"
        }
        val banner = when {
            live != null -> ""
            camSpeed > 0.9f -> "Moving too fast. Slow down."
            lastHitAt == 0L -> "Point at the floor and move the phone slowly."
            now - lastHitAt > 1500 -> "No surface here. Aim at the floor, a wall or a table."
            else -> ""
        }
        publish(frame, scr, chip, banner, if (live == null) 1 else if (steady) 3 else 2)
    }

    private fun pts(): List<FloatArray> = anchors.filter { it.trackingState != TrackingState.STOPPED }.map { it.pose.translation }

    private fun addPoint() {
        val s = session ?: return
        if (done) clear()
        // Height and the room's ceiling are read from the aim, not from a surface.
        if ((mode == Mode.HEIGHT && anchors.size == 1) || (mode == Mode.ROOM && floorClosed)) {
            if (heightTop != null) { done = true; runOnUiThread { buzz() } }
            else runOnUiThread { Ui.toast(this, "Aim at the top edge, straight above the point.") }
            return
        }
        val p = live
        if (p == null) { runOnUiThread { Ui.toast(this, "Aim the ring at a surface first.") }; return }
        if ((mode == Mode.AREA || mode == Mode.ROOM) && anchors.size >= 3 && V.dist(pts().first(), p) < 0.12f) {
            floorClosed = true
            if (mode == Mode.AREA) done = true
            runOnUiThread { buzz() }
            return
        }
        anchors += s.createAnchor(Pose.makeTranslation(p[0], p[1], p[2]))
        if ((mode == Mode.LENGTH && testA4 && anchors.size == 2) || (mode == Mode.BOARD && anchors.size == 3)) done = true
        runOnUiThread { buzz() }
        if (testA4 && done) {
            val d = V.dist(pts()[0], pts()[1])
            runOnUiThread { a4Result(d) }
        }
    }

    private fun undo() {
        when {
            done && (mode == Mode.HEIGHT || mode == Mode.ROOM) -> done = false
            mode == Mode.ROOM && floorClosed -> floorClosed = false
            mode == Mode.AREA && done -> { done = false; floorClosed = false }
            else -> { done = false; if (anchors.isNotEmpty()) anchors.removeAt(anchors.size - 1).detach() }
        }
        heightTop = null
    }

    private fun clear() {
        anchors.forEach { it.detach() }; anchors.clear()
        heightTop = null; done = false; floorClosed = false; lastParts = emptyList()
    }

    private fun publish(frame: Frame, scr: (FloatArray?) -> FloatArray?, chip: String, banner: String, ret: Int) {
        val u = unit; val k = cal
        val p = pts().toMutableList()
        val labels = mutableListOf<Pair<FloatArray, String>>()
        var big = ""; var sub = ""
        var closed = false; var rubber = false
        var hline: Pair<FloatArray?, FloatArray?>? = null
        val parts = mutableListOf<Part>()
        val dp = resources.displayMetrics.density
        val lv = live

        fun segLabels(list: List<FloatArray>, close: Boolean) {
            val n = list.size; val e = if (close && n > 2) n else n - 1
            for (i in 0 until e) {
                val a = list[i]; val b = list[(i + 1) % n]
                val sa = scr(a); val sb = scr(b)
                if (sa != null && sb != null) labels += OverlayView.beside(sa, sb, 18 * dp) to Units.len(V.dist(a, b) * k, u)
            }
        }

        when (mode) {
            Mode.LENGTH -> {
                rubber = !done && p.isNotEmpty() && lv != null
                val q = if (rubber) p + lv!! else p
                segLabels(p, false)
                if (q.size >= 2) {
                    val total = V.pathLen(q, false) * k
                    val last = V.dist(q[q.size - 2], q.last()) * k
                    big = Units.len(if (q.size == 2) last else total, u)
                    sub = if (q.size > 2) "This side ${Units.len(last, u)} · ${q.size - 1} sides" else if (testA4) "Now tap + on the other end of the long side" else "Tap + to add a point, hold ↶ to start again"
                    for (i in 1 until q.size) parts += Part("len", V.dist(q[i - 1], q[i]) * k)
                    if (q.size > 2) {
                        parts += Part("total", total)
                        for (i in 1 until q.size - 1) {
                            val ang = V.angleAt(q[i - 1], q[i], q[i + 1]); parts += Part("ang", ang)
                            scr(q[i])?.let { labels += floatArrayOf(it[0], it[1] - 34 * dp) to String.format(Locale.US, "%.0f°", ang) }
                        }
                    }
                    if (total > 20f) sub = "That looks too long. Aim at a surface closer to you."
                } else sub = if (testA4) "Put an A4 sheet flat. Tap + on one end of its long side" else "Tap + to set the start"
            }
            Mode.AREA -> {
                closed = floorClosed
                rubber = !closed && p.isNotEmpty() && lv != null
                val q = if (rubber && p.size >= 2) p + lv!! else p
                segLabels(p, closed)
                if (q.size >= 3) {
                    val a = V.polyArea(q) * k * k; val per = V.pathLen(q, true) * k
                    big = Units.area(a, u)
                    sub = "Perimeter ${Units.len(per, u)}" + if (!closed) " · tap the first point to close" else ""
                    parts += Part("area", a); parts += Part("per", per)
                } else sub = "Tap + on each corner"
            }
            Mode.HEIGHT -> {
                if (p.isEmpty()) sub = "Tap + where it meets the floor"
                else {
                    val base = p[0]
                    heightTop?.let { h ->
                        val top = floatArrayOf(base[0], base[1] + h, base[2])
                        hline = scr(base) to scr(top)
                        big = Units.len(h * k, u); parts += Part("h", h * k)
                    }
                    sub = if (done) "Tap + to start again" else "Aim at the top, then tap +"
                }
            }
            Mode.ROOM -> {
                closed = floorClosed
                rubber = !closed && p.isNotEmpty() && lv != null
                val q = if (rubber && p.size >= 2) p + lv!! else p
                segLabels(p, closed)
                if (q.size >= 3) {
                    val fa = V.polyArea(q) * k * k; val per = V.pathLen(q, true) * k
                    big = Units.area(fa, u)
                    parts += Part("floor", fa); parts += Part("per", per)
                    if (!closed) sub = "Floor corners · aim back at the first corner and tap + to close"
                    else {
                        val h = heightTop
                        if (h != null) {
                            val base = p[0]
                            hline = scr(base) to scr(floatArrayOf(base[0], base[1] + h, base[2]))
                            parts += Part("h", h * k); parts += Part("wall", per * h * k); parts += Part("vol", fa * h * k)
                            sub = "Height ${Units.len(h * k, u)} · walls ${Units.area(per * h * k, u)}" + if (!done) " · tap + to set" else ""
                        } else sub = "Now aim at the ceiling above the first corner"
                    }
                } else sub = "Walk the floor: tap + on each corner of the room"
            }
            Mode.BOARD -> {
                if (p.size == 3) { p += V.add(p[0], V.sub(p[2], p[1])); closed = true }
                else rubber = !done && p.isNotEmpty() && lv != null
                segLabels(p, closed)
                if (p.size == 4) {
                    val w = V.dist(p[0], p[1]) * k; val h = V.dist(p[1], p[2]) * k
                    val ang = V.angleAt(p[0], p[1], p[2])
                    big = "${Units.len(w, u)} × ${Units.len(h, u)}"
                    sub = String.format(Locale.US, "Area %s · corner %.1f°%s", Units.area(w * h, u), ang, if (abs(ang - 90) < 0.6f) " (square)" else "")
                    parts += Part("w", w); parts += Part("ht", h); parts += Part("area", w * h); parts += Part("diag", V.dist(p[0], p[2]) * k); parts += Part("ang", ang)
                } else sub = "Tap + on 3 corners: top left, top right, bottom right"
            }
        }
        lastParts = parts

        overlay.scene = Scene(
            pts = p.map { scr(it) }, closed = closed, labels = labels, live = scr(lv),
            rubber = rubber, reticleState = ret, heightLine = hline, big = big, sub = sub,
            chip = chip, banner = banner
        )
        overlay.postInvalidate()
    }

    // ---------- menu, accuracy check, saving ----------

    private fun menu() {
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Naap"))
            col.addView(Ui.text(this, "Measure with the camera, a photo or the level.", 14f, Ui.MUTED))
            val grid = GridLayout(this).apply { columnCount = 2 }
            fun tile(icon: String, name: String, hint: String, go: () -> Unit) {
                val t = Ui.vbox(this, 16).apply {
                    background = Ui.round(this@MainActivity, Ui.CARD, 20f)
                    addView(Ui.text(this@MainActivity, icon, 24f, Ui.GOLD))
                    addView(Ui.text(this@MainActivity, name, 16f, Ui.INK, true).apply { setPadding(0, Ui.dpi(this@MainActivity, 8), 0, 0) })
                    addView(Ui.text(this@MainActivity, hint, 12.5f, Ui.MUTED))
                    setOnClickListener { close(); go() }
                }
                grid.addView(t, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                    width = 0; setMargins(Ui.dpi(this@MainActivity, 5), Ui.dpi(this@MainActivity, 5), Ui.dpi(this@MainActivity, 5), Ui.dpi(this@MainActivity, 5))
                })
            }
            tile("☰", "Saved", "${store.all().size} measurements") { startActivity(Intent(this, SavedActivity::class.java)) }
            tile("▣", "Photo", "Measure from a photo with an A4 sheet") { startActivity(Intent(this, PhotoActivity::class.java)) }
            tile("◎", "Level", "Check if a surface is flat") { startActivity(Intent(this, LevelActivity::class.java)) }
            tile("✓", "Check accuracy", "Measure an A4 sheet and correct") { startA4Test() }
            tile("⚙", "Settings", "Units, vibration, depth") { settings() }
            tile("?", "Tips", "Getting exact readings") { tips() }
            col.addView(grid, Ui.lp(top = Ui.dpi(this, 14)))
            col.addView(Ui.text(this, "Naap ${BuildConfig.VERSION_NAME} · works offline", 12f, Ui.MUTED).apply {
                gravity = Gravity.CENTER; setPadding(0, Ui.dpi(this@MainActivity, 14), 0, 0)
            })
        }
    }

    private fun startA4Test() {
        selectMode(Mode.LENGTH)
        jobs.add { clear(); mode = Mode.LENGTH; testA4 = true }
        Ui.toast(this, "Lay an A4 sheet flat, then tap + on both ends of its long side (29.7 cm).")
    }

    private fun a4Result(measuredRaw: Float) {
        val real = 0.297f
        val shown = measuredRaw * store.cal
        val err = (shown - real) / real * 100
        val factor = real / measuredRaw
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Accuracy check"))
            col.addView(Ui.row(this, "A4 long side", "29.7 cm", Ui.INK))
            col.addView(Ui.row(this, "Naap measured", Units.len(shown, "cm")))
            col.addView(Ui.row(this, "Difference", String.format(Locale.US, "%+.1f%%", err), if (abs(err) < 2) Ui.GOOD else Ui.WARN))
            val ok = factor in 0.85f..1.15f
            col.addView(Ui.text(this,
                if (!ok) "That's too far off to correct. Try again in good light, with the sheet on a patterned surface, holding the phone about 40 cm above it."
                else if (abs(err) < 1) "Naap is already accurate on this phone."
                else "Naap can correct every reading on this phone by this amount.", 14f, Ui.MUTED).apply { setPadding(0, Ui.dpi(this@MainActivity, 8), 0, 0) })
            val r = Ui.hbox(this)
            r.addView(Ui.button(this, "Try again") { close(); startA4Test() }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (ok && abs(err) >= 1) r.addView(Ui.button(this, "Correct readings", true) {
                store.cal = factor.coerceIn(0.85f, 1.15f); cal = store.cal; close(); jobs.add { clear(); testA4 = false }
                Ui.toast(this, "Readings corrected")
            }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@MainActivity, 10) })
            else r.addView(Ui.button(this, "Done", true) { close(); jobs.add { clear(); testA4 = false } },
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@MainActivity, 10) })
            col.addView(r, Ui.lp(top = Ui.dpi(this, 16)))
        }
    }

    private fun settings() {
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Settings"))
            col.addView(Ui.text(this, "Units", 13f, Ui.MUTED).apply { setPadding(0, Ui.dpi(this@MainActivity, 8), 0, Ui.dpi(this@MainActivity, 6)) })
            val ur = Ui.hbox(this)
            Units.ALL.forEach { un ->
                ur.addView(Ui.button(this, un, un == unit) { unit = un; store.unit = un; findViewById<TextView>(R.id.btnUnit).text = un; close(); settings() },
                    Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dpi(this@MainActivity, 6) })
            }
            col.addView(ur)
            fun toggle(name: String, hint: String, get: () -> Boolean, set: (Boolean) -> Unit) {
                val r = Ui.hbox(this).apply { setPadding(0, Ui.dpi(this@MainActivity, 14), 0, Ui.dpi(this@MainActivity, 4)) }
                val left = Ui.vbox(this)
                left.addView(Ui.text(this, name, 16f, Ui.INK, true)); left.addView(Ui.text(this, hint, 12.5f, Ui.MUTED))
                r.addView(left, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val sw = android.widget.Switch(this).apply { isChecked = get(); setOnCheckedChangeListener { _, v -> set(v) } }
                r.addView(sw)
                col.addView(r)
            }
            toggle("Vibrate on tap", "A small buzz when a point is set", { store.haptic }) { store.haptic = it }
            toggle("Use depth", "Better on plain walls. Turn off if points jump.", { store.depth }) { store.depth = it; Ui.toast(this, "Takes effect when you reopen Naap") }
            val c = store.cal
            col.addView(Ui.row(this, "Correction", if (c == 1f) "None" else String.format(Locale.US, "%+.1f%%", (c - 1) * 100), Ui.INK))
            if (c != 1f) col.addView(Ui.button(this, "Remove correction") { store.cal = 1f; cal = 1f; close(); Ui.toast(this, "Correction removed") }, Ui.lp(top = Ui.dpi(this, 4)))
            col.addView(Ui.text(this, "Naap ${BuildConfig.VERSION_NAME}. Your measurements stay on this phone.", 12f, Ui.MUTED).apply { setPadding(0, Ui.dpi(this@MainActivity, 16), 0, 0) })
        }
    }

    private fun tips() {
        Ui.sheet(this) { col, _ ->
            col.addView(Ui.title(this, "Getting exact readings"))
            listOf(
                "Start by moving the phone slowly from side to side for a few seconds, so it can map the room.",
                "Use good light. Plain white walls and shiny floors are hard; a rug, tiles or a newspaper help.",
                "Hold the phone 30 cm to 1.5 m from what you measure, and wait for the gold ring (Steady).",
                "The chip shows how far away the ring is. If that number looks wrong, the point is wrong.",
                "Run Check accuracy once with an A4 sheet, and Naap corrects every reading on this phone."
            ).forEach { col.addView(Ui.text(this, "•  $it", 14.5f, Ui.INK).apply { setPadding(0, Ui.dpi(this@MainActivity, 6), 0, Ui.dpi(this@MainActivity, 6)) }) }
        }
    }

    private fun saveDialog(parts: List<Part>) {
        if (parts.isEmpty()) { Ui.toast(this, "Measure something first."); return }
        val isRoom = mode == Mode.ROOM && parts.any { it.k == "wall" }
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Save"))
            col.addView(Ui.text(this, Units.describe(parts.filter { it.k != "ang" || mode == Mode.BOARD }, unit), 15f, Ui.GOLD).apply { setPadding(0, 0, 0, Ui.dpi(this@MainActivity, 12)) })
            val name = Ui.field(this, "Name, like Kitchen wall")
            val note = Ui.field(this, "Note (optional)")
            col.addView(name); col.addView(note, Ui.lp(top = Ui.dpi(this, 8)))
            col.addView(Ui.button(this, "Save", true) {
                val label = name.text.toString().ifBlank { "${mode.title} " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()) }
                store.add(Saved(store.newId(), label, System.currentTimeMillis(), "ar", parts, note.text.toString(), isRoom))
                close(); Ui.toast(this, "Saved"); jobs.add { clear() }
            }, Ui.lp(top = Ui.dpi(this, 14)))
        }
    }
}
