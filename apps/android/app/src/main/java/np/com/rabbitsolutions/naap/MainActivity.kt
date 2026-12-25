package np.com.rabbitsolutions.naap

import android.Manifest
import android.content.pm.PackageManager
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.InstantPlacementPoint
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

    private enum class Mode(val title: String) { LENGTH("Length"), AREA("Area"), HEIGHT("Height"), BOARD("Board") }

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
    private var heightTop: Float? = null
    private var done = false
    private val samples = ArrayDeque<Pair<Long, FloatArray>>()
    private var live: FloatArray? = null
    private var liveFull = false
    private var steady = false
    private var heldPlane: Pair<FloatArray, FloatArray>? = null // point, normal
    private var heldUntil = 0L
    private var lastHitAt = 0L
    private var lastCamPos: FloatArray? = null
    private var lastCamAt = 0L
    private var camSpeed = 0f
    private var lastParts: List<Part> = emptyList()

    @Volatile private var unit = "cm"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this)
        unit = store.unit

        surface = findViewById(R.id.surface)
        overlay = findViewById(R.id.overlay)
        surface.preserveEGLContextOnPause = true
        surface.setEGLContextClientVersion(2)
        surface.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        surface.setRenderer(this)
        surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        buildModes()
        val unitBtn = findViewById<TextView>(R.id.btnUnit)
        unitBtn.text = unit
        unitBtn.setOnClickListener {
            unit = Units.ALL[(Units.ALL.indexOf(unit) + 1) % Units.ALL.size]
            store.unit = unit; unitBtn.text = unit
        }
        findViewById<TextView>(R.id.btnAdd).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            jobs.add { addPoint(it) }
        }
        findViewById<TextView>(R.id.btnUndo).setOnClickListener { jobs.add { undo() } }
        findViewById<TextView>(R.id.btnUndo).setOnLongClickListener { jobs.add { clear() }; true }
        findViewById<TextView>(R.id.btnSave).setOnClickListener { jobs.add { val p = lastParts; runOnUiThread { saveDialog(p) } } }
        findViewById<TextView>(R.id.btnSaved).setOnClickListener { showSaved() }
    }

    private fun buildModes() {
        val box = findViewById<LinearLayout>(R.id.modes)
        Mode.values().forEach { m ->
            val t = TextView(this).apply {
                text = m.title; gravity = android.view.Gravity.CENTER; textSize = 13f
                setTextColor(0xFFF4F2EC.toInt()); setBackgroundResource(R.drawable.mode_chip)
                isSelected = m == Mode.LENGTH
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    for (i in 0 until box.childCount) box.getChildAt(i).isSelected = false
                    isSelected = true
                    jobs.add { clear(); mode = m }
                }
            }
            box.addView(t)
        }
    }

    // ---------- lifecycle ----------

    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1); return
        }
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
                    // Instant placement lets a point appear before a surface is fully mapped.
                    instantPlacementMode = Config.InstantPlacementMode.LOCAL_Y_UP
                    // Depth works from motion on most ARCore phones; a depth sensor is not needed.
                    depthMode = if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
                }
                s.configure(cfg)
                session = s
            } catch (e: UnavailableException) {
                toast("This phone can't run AR: ${e.javaClass.simpleName.removeSuffix("Exception")}")
                return
            } catch (e: Exception) {
                toast("AR could not start: ${e.message}"); return
            }
        }
        try { session?.resume() } catch (e: Exception) { toast("Camera is busy. Close other camera apps and try again."); session = null; return }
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
            toast("Naap needs the camera to measure."); finish()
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
        fun scr(p: FloatArray?): FloatArray? {
            if (p == null) return null
            val v = floatArrayOf(p[0], p[1], p[2], 1f); val o = FloatArray(4)
            Matrix.multiplyMV(o, 0, vp, 0, v, 0)
            if (o[3] <= 0.0001f) return null
            return floatArrayOf((o[0] / o[3] + 1) / 2 * viewW, (1 - o[1] / o[3]) / 2 * viewH)
        }

        if (cam.trackingState != TrackingState.TRACKING) {
            live = null; samples.clear()
            val why = when (cam.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark. Turn on a light."
                TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast. Slow down."
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Plain surface. Aim at something with texture."
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "Camera is busy."
                else -> "Move the phone slowly to start."
            }
            publish(frame, ::scr, "Starting AR", why, 1)
            return
        }

        // camera speed, for the "too fast" hint
        val cp = cam.pose.translation
        lastCamPos?.let { val dt = (now - lastCamAt) / 1000f; if (dt > 0) camSpeed = camSpeed * 0.8f + 0.2f * V.dist(it, cp) / dt }
        lastCamPos = cp; lastCamAt = now

        // aim at the screen centre
        var hitPos: FloatArray? = null
        var full = false
        for (h in frame.hitTest(viewW / 2f, viewH / 2f)) {
            val t = h.trackable
            val ok = when (t) {
                is Plane -> t.isPoseInPolygon(h.hitPose) && t.subsumedBy == null
                is DepthPoint -> true
                is Point -> t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL
                else -> false
            }
            if (ok) {
                hitPos = h.hitPose.translation; full = true
                heldPlane = h.hitPose.translation to h.hitPose.yAxis
                heldUntil = now + 5000; lastHitAt = now
                break
            }
        }
        var held = false
        if (hitPos == null) {
            // keep measuring on the last surface for a few seconds
            val hp = heldPlane
            if (hp != null && now < heldUntil) {
                val dir = cam.pose.zAxis.let { floatArrayOf(-it[0], -it[1], -it[2]) }
                val den = V.dot(hp.second, dir)
                if (abs(den) > 0.64f) {
                    val t = V.dot(V.sub(hp.first, cp), hp.second) / den
                    if (t in 0.05f..8f) { hitPos = V.add(cp, V.mul(dir, t)); full = true; held = true }
                }
            }
        }
        if (hitPos == null) {
            // a rough guess before any surface is mapped; shown, but taps wait for a real surface
            frame.hitTestInstantPlacement(viewW / 2f, viewH / 2f, 1.2f).firstOrNull()?.let { h ->
                val ip = h.trackable as? InstantPlacementPoint
                if (ip != null) { hitPos = h.hitPose.translation; full = ip.trackingMethod == InstantPlacementPoint.TrackingMethod.FULL_TRACKING }
            }
        }

        // smooth: median of the last 320 ms
        if (hitPos != null && full) {
            samples.addLast(now to hitPos!!)
            while (samples.isNotEmpty() && now - samples.first().first > 320) samples.removeFirst()
            val m = floatArrayOf(
                V.median(samples.map { it.second[0] }), V.median(samples.map { it.second[1] }), V.median(samples.map { it.second[2] }))
            val spread = samples.maxOf { V.dist(it.second, m) }
            steady = samples.size >= 5 && spread < 0.004f
            live = m
        } else {
            samples.clear(); steady = false; live = hitPos
        }
        liveFull = full && hitPos != null

        val chip = when {
            !liveFull && live != null -> "Finding the surface…"
            live == null -> ""
            held -> "Held surface"
            steady -> "Steady"
            else -> "Hold still…"
        }
        val banner = when {
            liveFull -> ""
            camSpeed > 0.9f -> "Moving too fast. Slow down."
            now - lastHitAt > 2500 && lastHitAt > 0 -> "Surface lost. Aim back at the floor or wall."
            lastHitAt == 0L -> "Point at the floor and move the phone slowly."
            else -> ""
        }
        publish(frame, ::scr, chip, banner, if (live == null) 1 else if (steady) 3 else 2)
    }

    private fun pts(): List<FloatArray> = anchors.filter { it.trackingState != TrackingState.STOPPED }.map { it.pose.translation }

    private fun addPoint(frame: Frame) {
        val s = session ?: return
        if (done) clear()
        val p = live
        if (p == null || !liveFull) { runOnUiThread { toast("Wait for the dot to settle on a surface.") }; return }
        if (mode == Mode.HEIGHT && anchors.size == 1) {
            heightTop?.let { done = true }; return
        }
        anchors += s.createAnchor(Pose.makeTranslation(p[0], p[1], p[2]))
        when (mode) {
            Mode.LENGTH -> if (anchors.size == 2) done = true
            Mode.BOARD -> if (anchors.size == 3) done = true
            else -> {}
        }
        if (mode == Mode.AREA && anchors.size >= 3) {
            val a = pts()
            if (V.dist(a.first(), a.last()) < 0.03f) { anchors.removeAt(anchors.size - 1).detach(); done = true }
        }
    }

    private fun undo() {
        if (mode == Mode.HEIGHT && done) { done = false; return }
        done = false
        if (anchors.isNotEmpty()) anchors.removeAt(anchors.size - 1).detach()
        heightTop = null
    }

    private fun clear() { anchors.forEach { it.detach() }; anchors.clear(); heightTop = null; done = false; lastParts = emptyList() }

    private fun publish(frame: Frame, scr: (FloatArray?) -> FloatArray?, chip: String, banner: String, ret: Int) {
        val u = unit
        val p = pts().toMutableList()
        val liveS = scr(live)
        val labels = mutableListOf<Pair<FloatArray, String>>()
        var big = ""; var sub = ""
        var closed = false; var rubber = false
        var hline: Pair<FloatArray?, FloatArray?>? = null
        val parts = mutableListOf<Part>()
        val dp = resources.displayMetrics.density

        fun segLabels(list: List<FloatArray>, close: Boolean) {
            val n = list.size; val e = if (close && n > 2) n else n - 1
            for (i in 0 until e) {
                val a = list[i]; val b = list[(i + 1) % n]
                val sa = scr(a); val sb = scr(b)
                if (sa != null && sb != null) labels += OverlayView.beside(sa, sb, 18 * dp) to Units.len(V.dist(a, b), u)
            }
        }

        when (mode) {
            Mode.LENGTH -> {
                val q = if (!done && live != null && liveFull && p.size == 1) p + live!! else p
                rubber = !done && p.size == 1 && live != null
                if (q.size == 2) {
                    val d = V.dist(q[0], q[1]); big = Units.len(d, u)
                    sub = if (done) "Tap + to start again" else "Tap + to set the end"
                    parts += Part("len", d)
                    if (done) segLabels(q, false)
                } else sub = if (p.isEmpty()) "Tap + to set the start" else ""
            }
            Mode.AREA -> {
                rubber = !done && p.isNotEmpty() && live != null
                closed = done
                val q = if (!done && live != null && liveFull && p.size >= 2) p + live!! else p
                segLabels(p, done)
                if (q.size >= 3) {
                    val a = V.polyArea(q); big = Units.area(a, u)
                    val per = V.pathLen(q, true)
                    sub = "Perimeter ${Units.len(per, u)}" + if (!done) " · tap the first point to close" else ""
                    parts += Part("area", a); parts += Part("per", per)
                } else sub = "Tap + on each corner"
            }
            Mode.HEIGHT -> {
                if (p.isEmpty()) sub = "Tap + where it meets the floor"
                else {
                    val base = p[0]
                    if (!done) {
                        val cam = frame.camera.pose
                        val d = cam.zAxis.let { floatArrayOf(-it[0], -it[1], -it[2]) }
                        heightTop = V.rayHeight(base, cam.translation, d)?.takeIf { it > 0f }
                    }
                    heightTop?.let { h ->
                        val top = floatArrayOf(base[0], base[1] + h, base[2])
                        hline = scr(base) to scr(top)
                        big = Units.len(h, u); parts += Part("h", h)
                        scr(top)?.let { labels += floatArrayOf(it[0] + 60 * dp, it[1]) to Units.len(h, u) }
                    }
                    sub = if (done) "Tap + to start again" else "Aim at the top, then tap +"
                }
            }
            Mode.BOARD -> {
                if (p.size == 3) { p += V.add(p[0], V.sub(p[2], p[1])); closed = true }
                else rubber = !done && p.isNotEmpty() && live != null
                segLabels(p, closed)
                if (p.size == 4) {
                    val w = V.dist(p[0], p[1]); val h = V.dist(p[1], p[2])
                    val ang = V.angleAt(p[0], p[1], p[2])
                    big = "${Units.len(w, u)} × ${Units.len(h, u)}"
                    sub = String.format(Locale.US, "Area %s · corner %.1f°%s", Units.area(w * h, u), ang, if (abs(ang - 90) < 0.6f) " (square)" else "")
                    parts += Part("w", w); parts += Part("ht", h); parts += Part("area", w * h); parts += Part("diag", V.dist(p[0], p[2]))
                } else sub = "Tap + on 3 corners: top left, top right, bottom right"
            }
        }
        lastParts = parts

        overlay.scene = Scene(
            pts = p.map { scr(it) }, closed = closed, labels = labels, live = liveS,
            rubber = rubber, reticleState = ret, heightLine = hline, big = big, sub = sub,
            chip = chip, banner = banner
        )
        overlay.postInvalidate()
    }

    // ---------- saved ----------

    private fun saveDialog(parts: List<Part>) {
        if (parts.isEmpty()) { toast("Measure something first."); return }
        val input = EditText(this).apply { hint = "Name (optional)"; setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle("Save measurement")
            .setMessage(describe(parts))
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().ifBlank { "${mode.title} " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()) }
                store.add(Saved(name, System.currentTimeMillis(), parts))
                toast("Saved")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun describe(parts: List<Part>): String = parts.joinToString("\n") { p ->
        val n = mapOf("len" to "Length", "area" to "Area", "per" to "Perimeter", "h" to "Height", "w" to "Width", "ht" to "Height", "diag" to "Diagonal")[p.k] ?: p.k
        "$n: " + if (p.k == "area") Units.area(p.v, unit) else Units.len(p.v, unit)
    }

    private fun showSaved() {
        val list = store.all()
        if (list.isEmpty()) { toast("Nothing saved yet."); return }
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val items = list.map { "${it.label}\n${describe(it.parts).replace("\n", " · ")}\n${df.format(Date(it.t))}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Saved")
            .setItems(items) { _, i -> share(list[i]) }
            .setNeutralButton("Delete all") { _, _ ->
                AlertDialog.Builder(this).setMessage("Delete all saved measurements?")
                    .setPositiveButton("Delete") { _, _ -> store.save(emptyList()) }
                    .setNegativeButton("Cancel", null).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun share(s: Saved) {
        val text = "${s.label}\n${describe(s.parts)}\nMeasured with Naap"
        startActivity(android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text), "Share"))
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
