package np.com.rabbitsolutions.naap

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.Surface
import android.view.ViewGroup
import android.view.WindowManager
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
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity(), GLSurfaceView.Renderer {

    enum class Mode(val title: String) {
        LENGTH("Length"), AREA("Area"), HEIGHT("Height"), ROOM("Room"), BOX("Box"), BOARD("Board"), DISTANCE("Distance")
    }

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
    private var heightTop: Float? = null   // live height for Height, Room and Box
    private var done = false
    private var testA4 = false             // accuracy check against an A4 sheet
    private val samples = ArrayDeque<Pair<Long, FloatArray>>()
    private var live: FloatArray? = null
    private var liveDist = 0f
    private var lastDist = 0f
    private var steady = false
    private var wasSteady = false
    private var heldPlane: Pair<FloatArray, FloatArray>? = null // point, normal (from real planes only)
    private var heldUntil = 0L
    private var lastHitAt = 0L
    private var lastCamPos: FloatArray? = null
    private var lastCamAt = 0L
    private var camSpeed = 0f
    private var frameNo = 0L
    private val loupeBmp = arrayOfNulls<Bitmap>(2)
    private var loupeBuf: ByteBuffer? = null
    private val invVP = FloatArray(16)
    private var liveNormal: FloatArray? = null
    @Volatile private var snapScreen: FloatArray? = null   // corner found in the camera picture, in screen pixels
    private var cornerHit: Corner.Hit? = null
    private var snapped = false
    private var wasSnapped = false
    private var lastBuzz = 0L
    @Volatile private var snapOn = true
    @Volatile private var lastParts: List<Part> = emptyList()
    @Volatile private var lastShape: List<FloatArray>? = null

    @Volatile private var unit = "cm"
    @Volatile private var cal = 1f
    @Volatile private var useDepth = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this); Fx.init(this)

        surface = findViewById(R.id.surface)
        overlay = findViewById(R.id.overlay)
        surface.preserveEGLContextOnPause = true
        surface.setEGLContextClientVersion(2)
        surface.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        surface.setRenderer(this)
        surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        val start = intent.getStringExtra("mode")?.let { n -> Mode.values().firstOrNull { it.name == n } } ?: Mode.LENGTH
        mode = start
        buildModes(start)
        findViewById<TextView>(R.id.btnUnit).setOnClickListener {
            unit = Units.ALL[(Units.ALL.indexOf(unit) + 1) % Units.ALL.size]
            store.unit = unit; (it as TextView).text = unit; Fx.tap(it)
        }
        listOf(R.id.btnAdd, R.id.btnUndo, R.id.btnSave, R.id.btnSaved, R.id.btnUnit).forEach { Ui.pressable(findViewById(it)) }
        findViewById<TextView>(R.id.btnAdd).setOnClickListener { jobs.add { addPoint() } }
        findViewById<TextView>(R.id.btnUndo).setOnClickListener { Fx.tap(it); jobs.add { undo() } }
        findViewById<TextView>(R.id.btnUndo).setOnLongClickListener { jobs.add { clear() }; Fx.done(it); true }
        findViewById<TextView>(R.id.btnSave).setOnClickListener { Fx.tap(it); saveDialog(lastParts, lastShape) }
        findViewById<TextView>(R.id.btnSaved).setOnClickListener { finish() }
        if (intent.getBooleanExtra("testA4", false)) startA4Test()
    }

    private fun buildModes(sel: Mode) {
        val box = findViewById<LinearLayout>(R.id.modes)
        box.removeAllViews()
        Mode.values().forEach { m ->
            val t = TextView(this).apply {
                text = m.title; gravity = Gravity.CENTER; textSize = 13f
                setTextColor(Ui.INK); setBackgroundResource(R.drawable.mode_chip)
                setPadding(Ui.dpi(this@MainActivity, 13), 0, Ui.dpi(this@MainActivity, 13), 0)
                isSelected = m == sel
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                setOnClickListener {
                    Fx.tap(it)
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

    // ---------- lifecycle ----------

    override fun onResume() {
        super.onResume()
        unit = store.unit; cal = store.cal; snapOn = store.snap; Fx.init(this)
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
            if (frameNo++ % 2 == 0L) grabLoupe()
        } catch (e: Throwable) {
            // keep the camera running; one bad frame should never stop measuring
        }
    }

    /** Copy a small square of the camera picture around the ring, for the magnifier. */
    private fun grabLoupe() {
        val sc = overlay.scene
        if (sc.reticleState < 2) { overlay.loupe = null; return }
        val size = max(64, (min(viewW, viewH) * 0.12f).toInt())
        if (viewW < size || viewH < size) return
        val c = floatArrayOf(viewW / 2f, viewH / 2f)
        val x = (c[0] - size / 2).toInt().coerceIn(0, viewW - size)
        val y = (viewH - c[1] - size / 2).toInt().coerceIn(0, viewH - size)
        val buf = loupeBuf?.takeIf { it.capacity() == size * size * 4 } ?: ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder()).also { loupeBuf = it }
        buf.position(0)
        GLES20.glReadPixels(x, y, size, size, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        val k = (frameNo / 2 % 2).toInt()
        val b = loupeBmp[k]?.takeIf { it.width == size } ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { loupeBmp[k] = it }
        buf.position(0); b.copyPixelsFromBuffer(buf)
        overlay.loupe = b
        // look for a clear corner near the ring
        if (snapOn && pointMode()) {
            val radius = min(size / 2f - 6, 18 * resources.displayMetrics.density)
            val h = Corner.find(buf, size, radius, cornerHit)
            cornerHit = h
            snapScreen = h?.let { floatArrayOf(x + it.x, viewH - y - size + it.y) }
        } else { cornerHit = null; snapScreen = null }
    }

    /** Modes where the ring picks a point on a surface (not while aiming at a height). */
    private fun pointMode() = !aimsHeight() && mode != Mode.DISTANCE

    /** Full camera picture for the saved photo (taken on the camera thread). */
    private fun grabFrame(): Bitmap {
        val buf = ByteBuffer.allocateDirect(viewW * viewH * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, viewW, viewH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        val b = Bitmap.createBitmap(viewW, viewH, Bitmap.Config.ARGB_8888)
        buf.position(0); b.copyPixelsFromBuffer(buf)
        val m = android.graphics.Matrix().apply { preScale(1f, -1f) }
        return Bitmap.createBitmap(b, 0, 0, viewW, viewH, m, false)
    }

    private fun step(frame: Frame) {
        val cam = frame.camera
        val now = SystemClock.uptimeMillis()
        val proj = FloatArray(16); val view = FloatArray(16); val vp = FloatArray(16)
        cam.getProjectionMatrix(proj, 0, 0.03f, 100f)
        cam.getViewMatrix(view, 0)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        Matrix.invertM(invVP, 0, vp, 0)
        val scr: (FloatArray?) -> FloatArray? = { p ->
            if (p == null) null else {
                val o = FloatArray(4)
                Matrix.multiplyMV(o, 0, vp, 0, floatArrayOf(p[0], p[1], p[2], 1f), 0)
                if (o[3] <= 0.0001f) null else floatArrayOf((o[0] / o[3] + 1) / 2 * viewW, (1 - o[1] / o[3]) / 2 * viewH)
            }
        }

        if (cam.trackingState != TrackingState.TRACKING) {
            live = null; samples.clear(); steady = false; wasSteady = false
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
        // Prefer, in order: a mapped plane, a depth point, then a feature point. Planes are the most exact.
        var bestRank = 9
        for (h in frame.hitTest(viewW / 2f, viewH / 2f)) {
            val t = h.trackable
            val p = h.hitPose.translation
            val d = V.dist(p, cp)
            if (d < 0.08f || d > 6f) continue
            val rank = when (t) {
                is Plane -> if (t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(h.hitPose) && t.subsumedBy == null) 0 else 9
                is DepthPoint -> if (useDepth && d <= 4f) 1 else 9
                is Point -> if (t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL && d <= 3f) 2 else 9
                else -> 9
            }
            // a plane just behind a stray point still wins
            if (rank < bestRank && (hitPos == null || d - V.dist(hitPos!!, cp) < 0.05f)) {
                bestRank = rank; hitPos = p; liveNormal = h.hitPose.yAxis
                if (t is Plane) { heldPlane = p to h.hitPose.yAxis; heldUntil = now + 5000 }
            }
            if (bestRank == 0) break
        }
        if (hitPos != null) lastHitAt = now
        val dir = cam.pose.zAxis.let { floatArrayOf(-it[0], -it[1], -it[2]) }
        if (hitPos == null) {
            // keep measuring on the last real surface for a few seconds
            val hp = heldPlane
            if (hp != null && now < heldUntil) {
                val den = V.dot(hp.second, dir)
                if (abs(den) > 0.64f) {
                    val t = V.dot(V.sub(hp.first, cp), hp.second) / den
                    if (t in 0.08f..6f) { hitPos = V.add(cp, V.mul(dir, t)); held = true; liveNormal = hp.second }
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
        // Corner snap: move the point to the corner seen in the picture, on the same surface,
        // but only if it lands close by. Otherwise keep the plain aim.
        snapped = false
        val ss = snapScreen; val ln = liveNormal; val lv0 = live
        if (snapOn && ss != null && ln != null && lv0 != null && pointMode()) {
            val ray = rayAt(ss[0], ss[1])
            if (ray != null) {
                val den = V.dot(ln, ray.second)
                if (abs(den) > 0.2f) {
                    val t = V.dot(V.sub(lv0, ray.first), ln) / den
                    val q = V.add(ray.first, V.mul(ray.second, t))
                    if (t in 0.08f..6f && V.dist(q, lv0) < 0.08f) { live = q; snapped = true }
                }
            }
        }
        if (((steady && !wasSteady) || (snapped && !wasSnapped)) && now - lastBuzz > 400) { lastBuzz = now; runOnUiThread { Fx.snap(overlay) } }
        wasSteady = steady; wasSnapped = snapped

        // Heights are read from the aim: Height after the base, Room after the floor, Box after 3 corners.
        if (!done && aimsHeight()) {
            val base = pts().last()
            heightTop = V.rayHeight(base, cp, dir)?.takeIf { it > 0.01f && it < 8f }
        }

        val away = if (live != null) String.format(Locale.US, " · %.2f m away", liveDist * cal) else ""
        val chip = when {
            live == null -> ""
            snapped -> "Corner$away"
            held -> "Held surface$away"
            steady -> "Steady$away"
            else -> "Hold still…$away"
        }
        val banner = when {
            live != null || aimsHeight() -> ""
            camSpeed > 0.9f -> "Moving too fast. Slow down."
            lastHitAt == 0L -> "Point at the floor and move the phone slowly."
            now - lastHitAt > 1500 -> "No surface here. Aim at the floor, a wall or a table."
            else -> ""
        }
        publish(frame, scr, chip, banner, if (live == null) 1 else if (steady) 3 else 2)
    }

    /** Camera ray through a screen pixel: origin and direction. */
    private fun rayAt(sx: Float, sy: Float): Pair<FloatArray, FloatArray>? {
        val nx = 2 * sx / viewW - 1; val ny = 1 - 2 * sy / viewH
        val a = FloatArray(4); val b = FloatArray(4)
        Matrix.multiplyMV(a, 0, invVP, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(b, 0, invVP, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        if (abs(a[3]) < 1e-9f || abs(b[3]) < 1e-9f) return null
        val p = floatArrayOf(a[0] / a[3], a[1] / a[3], a[2] / a[3]); val q = floatArrayOf(b[0] / b[3], b[1] / b[3], b[2] / b[3])
        val d = V.sub(q, p); val l = V.len(d)
        return if (l < 1e-6f) null else p to V.mul(d, 1 / l)
    }

    private fun aimsHeight() = (mode == Mode.HEIGHT && anchors.size == 1) || (mode == Mode.ROOM && floorClosed) || (mode == Mode.BOX && anchors.size == 3)

    private fun pts(): List<FloatArray> = anchors.filter { it.trackingState != TrackingState.STOPPED }.map { it.pose.translation }

    private fun addPoint() {
        val s = session ?: return
        if (done) clear()
        if (aimsHeight()) {
            if (heightTop != null) { done = true; runOnUiThread { Fx.done(overlay) } }
            else runOnUiThread { Ui.toast(this, "Aim at the top edge, straight above the last point.") }
            return
        }
        val p = live
        if (p == null) { runOnUiThread { Ui.toast(this, "Aim the ring at a surface first.") }; return }
        if ((mode == Mode.AREA || mode == Mode.ROOM) && anchors.size >= 3 && V.dist(pts().first(), p) < 0.12f) {
            floorClosed = true
            if (mode == Mode.AREA) done = true
            runOnUiThread { Fx.done(overlay) }
            return
        }
        anchors += s.createAnchor(Pose.makeTranslation(p[0], p[1], p[2]))
        if ((mode == Mode.LENGTH && testA4 && anchors.size == 2) || (mode == Mode.BOARD && anchors.size == 3) || mode == Mode.DISTANCE) {
            done = true; runOnUiThread { Fx.done(overlay) }
        } else runOnUiThread { Fx.place(overlay) }
        if (testA4 && done) {
            val d = V.dist(pts()[0], pts()[1])
            runOnUiThread { a4Result(d) }
        }
    }

    private fun undo() {
        when {
            done && (mode == Mode.HEIGHT || mode == Mode.ROOM || mode == Mode.BOX) -> done = false
            mode == Mode.ROOM && floorClosed -> floorClosed = false
            mode == Mode.AREA && done -> { done = false; floorClosed = false }
            else -> { done = false; if (anchors.isNotEmpty()) anchors.removeAt(anchors.size - 1).detach() }
        }
        heightTop = null
    }

    private fun clear() {
        anchors.forEach { it.detach() }; anchors.clear()
        heightTop = null; done = false; floorClosed = false; lastParts = emptyList(); lastShape = null
    }

    private fun publish(frame: Frame, scr: (FloatArray?) -> FloatArray?, chip: String, banner: String, ret: Int) {
        val u = unit; val k = cal
        val p = pts().toMutableList()
        val labels = mutableListOf<Pair<FloatArray, String>>()
        val ticks = mutableListOf<FloatArray>()
        var big = ""; var sub = ""
        var closed = false; var rubber = false
        var hline: Pair<FloatArray?, FloatArray?>? = null
        val parts = mutableListOf<Part>()
        var shape: List<FloatArray>? = null
        val dp = resources.displayMetrics.density
        val lv = live

        fun seg(a: FloatArray, b: FloatArray, label: Boolean = true) {
            val d = V.dist(a, b)
            OverlayView.ticks(a, b, scr, d, dp, ticks)
            if (!label) return
            val sa = scr(a); val sb = scr(b)
            if (sa != null && sb != null) labels += OverlayView.beside(sa, sb, 20 * dp) to Units.len(d * k, u)
        }
        fun segs(list: List<FloatArray>, close: Boolean) {
            val n = list.size; val e = if (close && n > 2) n else n - 1
            for (i in 0 until e) seg(list[i], list[(i + 1) % n])
        }
        fun heightAt(base: FloatArray, h: Float) {
            val top = floatArrayOf(base[0], base[1] + h, base[2])
            hline = scr(base) to scr(top)
            seg(base, top, false)
        }

        when (mode) {
            Mode.LENGTH -> {
                rubber = !done && p.isNotEmpty() && lv != null
                val q = if (rubber) p + lv!! else p
                segs(p, false)
                if (rubber) seg(p.last(), lv!!, false)
                if (q.size >= 2) {
                    val total = V.pathLen(q, false) * k
                    val last = V.dist(q[q.size - 2], q.last()) * k
                    big = Units.len(if (q.size == 2) last else total, u)
                    sub = if (q.size > 2) "This side ${Units.len(last, u)} · ${q.size - 1} sides" else if (testA4) "Now tap + on the other end of the long side" else "Tap + to add a point · hold ↶ to clear"
                    for (i in 1 until q.size) parts += Part("len", V.dist(q[i - 1], q[i]) * k)
                    if (q.size > 2) {
                        parts += Part("total", total)
                        for (i in 1 until q.size - 1) {
                            val ang = V.angleAt(q[i - 1], q[i], q[i + 1]); parts += Part("ang", ang)
                            scr(q[i])?.let { labels += floatArrayOf(it[0], it[1] - 34 * dp) to String.format(Locale.US, "%.0f°", ang) }
                        }
                    }
                    if (total > 20f) sub = "That looks too long. Aim at a surface closer to you."
                } else sub = if (testA4) "Lay an A4 sheet flat. Tap + on one end of its long side" else "Tap + to set the start"
            }
            Mode.AREA, Mode.ROOM -> {
                closed = floorClosed
                rubber = !closed && p.isNotEmpty() && lv != null
                val q = if (rubber && p.size >= 2) p + lv!! else p
                segs(p, closed)
                if (rubber) seg(p.last(), lv!!, false)
                if (q.size >= 3) {
                    val fa = V.polyArea(q) * k * k; val per = V.pathLen(q, true) * k
                    big = Units.area(fa, u)
                    if (mode == Mode.AREA) {
                        sub = "Perimeter ${Units.len(per, u)}" + (Units.landArea(fa)?.let { " · $it" } ?: "") + if (!closed) " · tap the first point to close" else ""
                        parts += Part("area", fa); parts += Part("per", per)
                    } else {
                        parts += Part("floor", fa); parts += Part("per", per)
                        // floor outline seen from above, for the floor plan
                        val o = q[0]; shape = q.map { floatArrayOf((it[0] - o[0]) * k, (it[2] - o[2]) * k) }
                        if (!closed) sub = "Floor corners · aim back at the first corner and tap + to close"
                        else {
                            val h = heightTop
                            if (h != null) {
                                heightAt(p.last(), h)
                                parts += Part("h", h * k); parts += Part("wall", per * h * k); parts += Part("vol", fa * h * k)
                                sub = "Height ${Units.len(h * k, u)} · walls ${Units.area(per * h * k, u)}" + if (!done) " · tap + to set" else ""
                            } else sub = "Now aim at the ceiling straight above the last corner"
                        }
                    }
                } else sub = if (mode == Mode.ROOM) "Walk the floor: tap + on each corner of the room" else "Tap + on each corner"
            }
            Mode.HEIGHT -> {
                if (p.isEmpty()) sub = "Tap + where it meets the floor, like a person's feet"
                else {
                    heightTop?.let { h -> heightAt(p[0], h); big = Units.len(h * k, u); parts += Part("h", h * k) }
                    sub = if (done) "Tap + to start again" else "Aim at the top, then tap +"
                }
            }
            Mode.BOX -> {
                // two corners give the length, a third the width, then aim at the top for the height
                if (p.size >= 2) {
                    val a = p[0]; val b = p[1]
                    val ab = V.sub(b, a); val abLen = V.len(ab)
                    var w = 0f
                    val third = if (p.size >= 3) p[2] else lv
                    var outline = listOf(a, b)
                    if (third != null && abLen > 0) {
                        val u1 = V.mul(ab, 1 / abLen)
                        val bc = V.sub(third, b)
                        val perp = V.sub(bc, V.mul(u1, V.dot(bc, u1)))
                        w = V.len(perp)
                        outline = listOf(a, b, V.add(b, perp), V.add(a, perp))
                    }
                    if (p.size >= 3) { p.clear(); p.addAll(outline); closed = true }
                    segs(outline, outline.size == 4)
                    val l = abLen * k; val wd = w * k
                    big = if (w > 0) "${Units.len(l, u)} × ${Units.len(wd, u)}" else Units.len(l, u)
                    parts += Part("len", l); if (w > 0) parts += Part("w", wd)
                    val h = heightTop
                    if (closed && h != null) {
                        heightAt(p[2], h)
                        val vol = l * wd * h * k
                        parts += Part("h", h * k); parts += Part("vol", vol)
                        big = "${Units.len(l, u)} × ${Units.len(wd, u)} × ${Units.len(h * k, u)}"
                        sub = "Volume ${Units.vol(vol, u)}" + String.format(Locale.US, " · %.0f litres", vol * 1000) + if (!done) " · tap + to set" else ""
                    } else sub = if (closed) "Aim at the top edge above the third corner" else "Tap + on the third corner"
                } else {
                    if (p.size == 1 && lv != null) { rubber = true; seg(p[0], lv, false) }
                    sub = if (p.isEmpty()) "Tap + on a bottom corner of the box" else "Tap + on the next corner along one side"
                }
            }
            Mode.BOARD -> {
                if (p.size == 3) { p += V.add(p[0], V.sub(p[2], p[1])); closed = true }
                else rubber = !done && p.isNotEmpty() && lv != null
                segs(p, closed)
                if (rubber) seg(p.last(), lv!!, false)
                if (p.size == 4) {
                    val w = V.dist(p[0], p[1]) * k; val h = V.dist(p[1], p[2]) * k
                    val ang = V.angleAt(p[0], p[1], p[2])
                    big = "${Units.len(w, u)} × ${Units.len(h, u)}"
                    sub = String.format(Locale.US, "Area %s · corner %.1f°%s", Units.area(w * h, u), ang, if (abs(ang - 90) < 0.6f) " (square)" else "")
                    parts += Part("w", w); parts += Part("ht", h); parts += Part("area", w * h); parts += Part("diag", V.dist(p[0], p[2]) * k); parts += Part("ang", ang)
                } else sub = "Tap + on 3 corners: top left, top right, bottom right"
            }
            Mode.DISTANCE -> {
                if (!done) lastDist = liveDist
                if (done || lv != null) { big = Units.len(lastDist * k, u); parts += Part("dist", lastDist * k) }
                sub = if (done) "From your phone to that point · tap + to measure again" else "Aim at anything. Tap + to keep the reading"
            }
        }
        lastParts = parts; lastShape = shape

        val aiming = aimsHeight() && !done
        overlay.scene = Scene(
            pts = p.map { scr(it) }, closed = closed, labels = labels, live = scr(lv),
            rubber = rubber, reticleState = if (aiming) 2 else if (snapped) 3 else ret, heightLine = hline, ticks = ticks, corner = snapped && !aiming,
            big = big, sub = sub, chip = if (aiming) "Aim at the top" else chip, banner = banner
        )
    }

    // ---------- accuracy check, saving ----------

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

    private fun saveDialog(parts: List<Part>, shape: List<FloatArray>?) {
        if (parts.isEmpty()) { Ui.toast(this, "Measure something first."); return }
        val m = mode
        val isRoom = m == Mode.ROOM && parts.any { it.k == "wall" }
        // take the picture now, before the sheet covers the view
        var shot: Bitmap? = null
        jobs.add { val b = grabFrame(); runOnUiThread { shot = compose(b) } }
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Save"))
            col.addView(Ui.text(this, Units.describe(parts.filter { it.k != "ang" || m == Mode.BOARD }, unit), 15f, Ui.GOLD).apply { setPadding(0, 0, 0, Ui.dpi(this@MainActivity, 12)) })
            val name = Ui.field(this, "Name, like Kitchen wall")
            val note = Ui.field(this, "Note (optional)")
            col.addView(name); col.addView(note, Ui.lp(top = Ui.dpi(this, 8)))
            col.addView(Ui.button(this, "Save", true) {
                val label = name.text.toString().ifBlank { "${m.title} " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()) }
                val item = Saved(store.newId(), label, System.currentTimeMillis(), "ar", parts, note.text.toString(), isRoom, null, if (isRoom) shape else null)
                store.add(item)
                shot?.let { b -> try { FileOutputStream(store.thumb(item.id)).use { b.compress(Bitmap.CompressFormat.JPEG, 86, it) } } catch (e: Exception) {} }
                close(); Fx.done(overlay); Ui.toast(this, "Saved with a photo"); jobs.add { clear() }
            }, Ui.lp(top = Ui.dpi(this, 14)))
        }
    }

    /** Camera picture with the tape and labels drawn on top, scaled down for storage. */
    private fun compose(cam: Bitmap): Bitmap {
        val out = cam.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val keepLoupe = overlay.loupe; overlay.loupe = null
        overlay.draw(c)
        overlay.loupe = keepLoupe
        val w = 720; val h = (out.height * w / out.width.toFloat()).toInt()
        return Bitmap.createScaledBitmap(out, w, h, true)
    }
}
