package np.com.rabbitsolutions.naap

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Measure from a photo: mark a sheet of known size, then draw lines and areas on the same flat surface. */
class PhotoActivity : Activity() {
    private lateinit var store: Store
    private lateinit var pv: PhotoView
    private lateinit var info: TextView
    private lateinit var bar: LinearLayout

    data class Ref(val name: String, val w: Double, val h: Double)
    private val refs = mutableListOf(
        Ref("A4", 0.210, 0.297), Ref("A5", 0.148, 0.210), Ref("A3", 0.297, 0.420), Ref("Bank card", 0.05398, 0.0856), Ref("Custom", 0.0, 0.0)
    )
    private var ref = refs[0]
    private var step = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val (root, col) = Ui.screen(this, "Photo")
        pv = PhotoView(this) { update() }
        col.addView(pv, Ui.lp(h = 0, weight = 1f))
        info = Ui.text(this, "", 14f, Ui.INK).apply { minLines = 4; maxLines = 6;  setPadding(Ui.dpi(this@PhotoActivity, 18), Ui.dpi(this@PhotoActivity, 10), Ui.dpi(this@PhotoActivity, 18), Ui.dpi(this@PhotoActivity, 4)) }
        col.addView(info)
        bar = Ui.vbox(this).apply { setPadding(Ui.dpi(this@PhotoActivity, 14), Ui.dpi(this@PhotoActivity, 6), Ui.dpi(this@PhotoActivity, 14), Ui.dpi(this@PhotoActivity, 20)) }
        col.addView(bar)
        setContentView(root)
        pick()
        renderBar()
    }

    private fun pick() = startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 3)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 3 || resultCode != RESULT_OK) return
        val bmp = load(uri)
        if (bmp == null) { Ui.toast(this, "Could not open that photo"); return }
        pv.setPhoto(bmp); step = 0; renderBar(); update()
    }

    private fun load(uri: Uri): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (max(o.outWidth, o.outHeight) / sample > 2600) sample *= 2
        val b = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        val rot = contentResolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f
            }
        } ?: 0f
        if (b != null && rot != 0f) Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot) }, true) else b
    } catch (e: Exception) { null }

    private fun renderBar() {
        bar.removeAllViews()
        if (pv.bmp == null) {
            bar.addView(Ui.button(this, "Choose a photo", true) { pick() })
            info.text = "Take a photo of the wall or floor with an A4 sheet (or a bank card) lying flat on it, square to the camera if you can."
            return
        }
        if (step == 0) {
            val chips = Ui.hbox(this)
            refs.forEach { r ->
                chips.addView(Ui.button(this, r.name, r == ref) {
                    if (r.name == "Custom") custom() else { ref = r; renderBar(); update() }
                }.apply { textSize = 13f; setPadding(Ui.dpi(this@PhotoActivity, 14), Ui.dpi(this@PhotoActivity, 10), Ui.dpi(this@PhotoActivity, 14), Ui.dpi(this@PhotoActivity, 10)) },
                    Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = Ui.dpi(this@PhotoActivity, 6) })
            }
            bar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
            val r = Ui.hbox(this)
            r.addView(Ui.button(this, "New photo") { pick() }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(Ui.button(this, "Next", true) {
                if (pv.homography(ref.w, ref.h) == null) Ui.toast(this, "Drag the 4 gold corners onto the sheet's corners.")
                else { step = 1; pv.step = 1; if (pv.items.isEmpty()) pv.addLine(); renderBar(); update() }
            }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@PhotoActivity, 8) })
            bar.addView(r, Ui.lp(top = Ui.dpi(this, 10)))
        } else {
            val r = Ui.hbox(this)
            val lp = { Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dpi(this@PhotoActivity, 6) } }
            r.addView(Ui.button(this, "+ Line") { pv.addLine(); update() }, lp())
            r.addView(Ui.button(this, "+ Area") { pv.addArea(); update() }, lp())
            r.addView(Ui.button(this, "Delete") { pv.deleteSelected(); update() }, lp())
            bar.addView(r)
            val r2 = Ui.hbox(this)
            r2.addView(Ui.button(this, "Sheet") { step = 0; pv.step = 0; renderBar(); update() }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r2.addView(Ui.button(this, "Save", true) { save() }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@PhotoActivity, 8) })
            bar.addView(r2, Ui.lp(top = Ui.dpi(this, 8)))
        }
    }

    private fun custom() {
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Custom size"))
            val w = Ui.field(this, "Width in cm", number = true); val h = Ui.field(this, "Height in cm", number = true)
            col.addView(w); col.addView(h, Ui.lp(top = Ui.dpi(this, 8)))
            col.addView(Ui.button(this, "Use this size", true) {
                val a = w.text.toString().replace(',', '.').toDoubleOrNull(); val b = h.text.toString().replace(',', '.').toDoubleOrNull()
                if (a == null || b == null || a <= 0 || b <= 0) { Ui.toast(this, "Type both sizes in cm"); return@button }
                ref = Ref("Custom", min(a, b) / 100, max(a, b) / 100); refs[4] = ref; close(); renderBar(); update()
            }, Ui.lp(top = Ui.dpi(this, 12)))
        }
    }

    private fun results(): List<Pair<String, List<Part>>> {
        val h = pv.homography(ref.w, ref.h) ?: return emptyList()
        return pv.items.mapIndexed { i, it ->
            val q = it.pts.map { p -> H.apply(h, p[0].toDouble(), p[1].toDouble()) }
            if (it.area) {
                var a = 0.0; var per = 0.0
                for (j in q.indices) { val p1 = q[j]; val p2 = q[(j + 1) % q.size]; a += p1[0] * p2[1] - p2[0] * p1[1]; per += hypot(p2[0] - p1[0], p2[1] - p1[1]) }
                "Area ${i + 1}" to listOf(Part("area", (kotlin.math.abs(a) / 2).toFloat()), Part("per", per.toFloat()))
            } else "Line ${i + 1}" to listOf(Part("len", hypot(q[1][0] - q[0][0], q[1][1] - q[0][1]).toFloat()))
        }
    }

    private fun update() {
        if (pv.bmp == null) return
        val u = store.unit
        info.text = if (step == 0) "Drag the 4 gold corners onto the corners of the ${ref.name.lowercase(Locale.US)} sheet. Pinch to zoom for precision."
        else {
            val r = results()
            if (r.isEmpty()) "Add a line or an area." else r.mapIndexed { i, (n, ps) ->
                (if (i == pv.sel) "▶ " else "") + "$n: " + ps.joinToString(", ") { Units.part(it, u) }
            }.joinToString("\n") + "\nOnly things on the same flat surface as the sheet measure correctly."
        }
        pv.labels = if (step == 1) results().map { (_, ps) -> Units.part(ps[0], u) } else emptyList()
        pv.invalidate()
    }

    private fun save() {
        val r = results()
        if (r.isEmpty()) { Ui.toast(this, "Add a line or an area first."); return }
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Save"))
            val name = Ui.field(this, "Name, like Hall wall"); val note = Ui.field(this, "Note (optional)")
            col.addView(name); col.addView(note, Ui.lp(top = Ui.dpi(this, 8)))
            col.addView(Ui.button(this, "Save", true) {
                val parts = r.flatMap { it.second }
                val item = Saved(store.newId(), name.text.toString().ifBlank { "Photo" }, System.currentTimeMillis(), "photo", parts, note.text.toString())
                store.add(item)
                try {
                    val b = Bitmap.createBitmap(pv.width, pv.height, Bitmap.Config.ARGB_8888)
                    pv.draw(Canvas(b))
                    val w = 720; val small = Bitmap.createScaledBitmap(b, w, (b.height * w / b.width.toFloat()).toInt(), true)
                    java.io.FileOutputStream(store.thumb(item.id)).use { small.compress(Bitmap.CompressFormat.JPEG, 86, it) }
                } catch (e: Exception) {}
                close(); Fx.done(pv); Ui.toast(this, "Saved with the photo")
            }, Ui.lp(top = Ui.dpi(this, 12)))
        }
    }
}

class PhotoView(c: Context, val changed: () -> Unit) : View(c) {
    data class Item(val area: Boolean, val pts: MutableList<FloatArray>)

    var bmp: Bitmap? = null
    var step = 0
    val quad = mutableListOf<FloatArray>()      // reference sheet corners, in photo pixels
    val items = mutableListOf<Item>()
    var sel = -1
    var labels: List<String> = emptyList()

    private val dp = resources.displayMetrics.density
    private val m = Matrix(); private val inv = Matrix()
    private var scale = 1f; private var tx = 0f; private var ty = 0f
    private var drag: FloatArray? = null
    private var dragAt: FloatArray? = null
    private var lastX = 0f; private var lastY = 0f
    private val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GOLD; style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val goldFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(50, 255, 210, 63) }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f * dp; setShadowLayer(3 * dp, 0f, 0f, Color.BLACK) }
    private val selP = Paint(white).apply { color = Ui.GOLD }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 14, 15, 18) }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13 * dp; textAlign = Paint.Align.CENTER }
    private val loupeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GOLD; style = Paint.Style.STROKE; strokeWidth = 2 * dp }

    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val f = d.scaleFactor; val ns = (scale * f).coerceIn(baseScale(), baseScale() * 8)
            val k = ns / scale
            tx = d.focusX - (d.focusX - tx) * k; ty = d.focusY - (d.focusY - ty) * k; scale = ns
            invalidate(); return true
        }
    })

    fun setPhoto(b: Bitmap) {
        bmp = b; step = 0; items.clear(); sel = -1
        val w = b.width.toFloat(); val h = b.height.toFloat()
        quad.clear()
        quad += floatArrayOf(w * 0.35f, h * 0.38f); quad += floatArrayOf(w * 0.65f, h * 0.38f)
        quad += floatArrayOf(w * 0.65f, h * 0.62f); quad += floatArrayOf(w * 0.35f, h * 0.62f)
        fit(); invalidate()
    }

    private fun baseScale(): Float { val b = bmp ?: return 1f; return min(width / b.width.toFloat(), height / b.height.toFloat()) }
    private fun fit() { val b = bmp ?: return; scale = baseScale(); tx = (width - b.width * scale) / 2; ty = (height - b.height * scale) / 2 }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // keep the user's zoom when the screen below changes size; only fit on first layout
        if (ow == 0 || oh == 0 || scale == 0f) fit() else { tx += (w - ow) / 2f; ty += (h - oh) / 2f; scale = scale.coerceAtLeast(baseScale()) }
    }

    private fun toScreen(p: FloatArray) = floatArrayOf(p[0] * scale + tx, p[1] * scale + ty)
    private fun toPhoto(x: Float, y: Float) = floatArrayOf((x - tx) / scale, (y - ty) / scale)

    fun addLine() {
        val b = bmp ?: return; val cx = b.width / 2f; val cy = b.height / 2f; val s = min(b.width, b.height) * 0.18f
        items += Item(false, mutableListOf(floatArrayOf(cx - s, cy + s * 0.6f), floatArrayOf(cx + s, cy + s * 0.6f))); sel = items.size - 1; changed()
    }

    fun addArea() {
        val b = bmp ?: return; val cx = b.width / 2f; val cy = b.height / 2f; val s = min(b.width, b.height) * 0.2f
        items += Item(true, mutableListOf(floatArrayOf(cx - s, cy - s), floatArrayOf(cx + s, cy - s), floatArrayOf(cx + s, cy + s), floatArrayOf(cx - s, cy + s)))
        sel = items.size - 1; changed()
    }

    fun deleteSelected() { if (sel in items.indices) { items.removeAt(sel); sel = items.size - 1 } }

    /** Map from photo pixels to metres on the sheet's surface, or null if the corners are not a proper quad. */
    fun homography(w: Double, h: Double): DoubleArray? {
        if (quad.size != 4 || w <= 0) return null
        val c = floatArrayOf(quad.map { it[0] }.average().toFloat(), quad.map { it[1] }.average().toFloat())
        // order corners around the centre, starting at the top-left
        val o = quad.sortedBy { atan2((it[1] - c[1]).toDouble(), (it[0] - c[0]).toDouble()) }.toMutableList()
        val tl = o.indices.minByOrNull { o[it][0] + o[it][1] } ?: 0
        val q = (0 until 4).map { o[(tl + it) % 4] }
        val top = hypot(q[1][0] - q[0][0], q[1][1] - q[0][1]); val side = hypot(q[2][0] - q[1][0], q[2][1] - q[1][1])
        val long = max(w, h); val short = min(w, h)
        val (W, Hh) = if (top > side) long to short else short to long
        val dst = listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(W, 0.0), doubleArrayOf(W, Hh), doubleArrayOf(0.0, Hh))
        // reject crossed or degenerate shapes
        for (i in 0 until 4) {
            val a = q[i]; val b = q[(i + 1) % 4]; val d = q[(i + 2) % 4]
            val cross = (b[0] - a[0]) * (d[1] - b[1]) - (b[1] - a[1]) * (d[0] - b[0])
            if (cross <= 0f) return null
        }
        return H.solve(q.map { doubleArrayOf(it[0].toDouble(), it[1].toDouble()) }, dst)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        if (bmp == null) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = e.x; lastY = e.y
                val cand = if (step == 0) quad.map { it to -1 } else items.flatMapIndexed { i, it -> it.pts.map { p -> p to i } }
                val best = cand.minByOrNull { val s = toScreen(it.first); hypot(s[0] - e.x, s[1] - e.y) }
                if (best != null) {
                    val s = toScreen(best.first)
                    if (hypot(s[0] - e.x, s[1] - e.y) < 40 * dp) { drag = best.first; if (best.second >= 0) { sel = best.second; changed() } }
                }
                dragAt = floatArrayOf(e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount > 1) { drag = null; dragAt = null; return true }
                val d = drag
                if (d != null) {
                    // move by the finger's motion so the handle stays visible beside the finger
                    d[0] += (e.x - lastX) / scale; d[1] += (e.y - lastY) / scale
                    val b = bmp!!; d[0] = d[0].coerceIn(0f, b.width.toFloat()); d[1] = d[1].coerceIn(0f, b.height.toFloat())
                    changed()
                } else { tx += e.x - lastX; ty += e.y - lastY }
                lastX = e.x; lastY = e.y; dragAt = floatArrayOf(e.x, e.y); invalidate()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // carry on panning from the finger that stays down, without a jump
                val keep = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(keep); lastY = e.getY(keep)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { drag = null; dragAt = null; invalidate() }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        m.reset(); m.postScale(scale, scale); m.postTranslate(tx, ty)
        c.drawBitmap(b, m, null)
        // reference sheet
        val qs = quad.map { toScreen(it) }
        val path = Path().apply { qs.forEachIndexed { i, p -> if (i == 0) moveTo(p[0], p[1]) else lineTo(p[0], p[1]) }; close() }
        if (step == 0) c.drawPath(path, goldFill)
        c.drawPath(path, gold)
        if (step == 0) qs.forEach { c.drawCircle(it[0], it[1], 11 * dp, gold); c.drawCircle(it[0], it[1], 2.5f * dp, dot) }
        // measurements
        if (step == 1) items.forEachIndexed { i, it ->
            val ps = it.pts.map { p -> toScreen(p) }
            val paint = if (i == sel) selP else white
            for (j in 1 until ps.size) c.drawLine(ps[j - 1][0], ps[j - 1][1], ps[j][0], ps[j][1], paint)
            if (it.area) c.drawLine(ps.last()[0], ps.last()[1], ps[0][0], ps[0][1], paint)
            ps.forEach { p -> c.drawCircle(p[0], p[1], 8 * dp, paint); c.drawCircle(p[0], p[1], 2.2f * dp, dot) }
            labels.getOrNull(i)?.let { t ->
                val mx = ps.map { p -> p[0] }.average().toFloat(); val my = ps.map { p -> p[1] }.average().toFloat() - 22 * dp
                val w = txt.measureText(t) + 18 * dp
                c.drawRoundRect(RectF(mx - w / 2, my - 13 * dp, mx + w / 2, my + 13 * dp), 13 * dp, 13 * dp, pill)
                c.drawText(t, mx, my + 4.5f * dp, txt)
            }
        }
        // magnifier while dragging a handle
        val d = drag; val at = dragAt
        if (d != null && at != null) {
            val r = 62 * dp; val z = 3f
            val cx = if (at[0] < width / 2) width - r - 16 * dp else r + 16 * dp; val cy = r + 16 * dp
            val sh = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val mm = Matrix(); mm.postScale(scale * z, scale * z)
            val ds = toScreen(d)
            mm.postTranslate(cx - (ds[0] - tx) * z, cy - (ds[1] - ty) * z)
            sh.setLocalMatrix(mm)
            val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sh }
            c.drawCircle(cx, cy, r, lp); c.drawCircle(cx, cy, r, loupeRing)
            c.drawLine(cx - 12 * dp, cy, cx + 12 * dp, cy, loupeRing); c.drawLine(cx, cy - 12 * dp, cx, cy + 12 * dp, loupeRing)
        }
    }
}
