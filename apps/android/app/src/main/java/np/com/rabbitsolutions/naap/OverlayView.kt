package np.com.rabbitsolutions.naap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the camera thread wants drawn this frame, already in screen pixels. */
data class Scene(
    val pts: List<FloatArray?> = emptyList(),
    val closed: Boolean = false,
    val labels: List<Pair<FloatArray, String>> = emptyList(),
    val live: FloatArray? = null,
    val rubber: Boolean = false,
    val reticleState: Int = 0,                      // 0 none, 1 searching, 2 found, 3 steady
    val heightLine: Pair<FloatArray?, FloatArray?>? = null,
    val ticks: List<FloatArray> = emptyList(),      // x1, y1, x2, y2, major (0 or 1)
    val corner: Boolean = false,                    // the ring has snapped to a corner
    val big: String = "",
    val sub: String = "",
    val chip: String = "",
    val banner: String = "",
)

class OverlayView(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    @Volatile var scene = Scene()
    @Volatile var loupe: Bitmap? = null
    private val dp = resources.displayMetrics.density
    private val gold = Ui.GOLD
    private val born = HashMap<Int, Long>()   // when each point appeared, for the pop animation

    private val tape = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9 * dp; color = Color.argb(230, 255, 210, 63) }
    private val tapeEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 11.5f * dp; color = Color.argb(140, 40, 26, 0) }
    private val rubberTape = Paint(tape).apply { color = Color.argb(150, 255, 230, 150) }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.2f * dp; color = Color.argb(225, 30, 22, 6) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; setShadowLayer(4 * dp, 0f, 0f, Color.argb(150, 0, 0, 0)) }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = gold; style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 210, 63) }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(232, 14, 15, 18) }
    private val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1 * dp; color = Color.argb(80, 255, 210, 63) }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 14 * dp; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = Paint.Align.CENTER
    }
    private val bigTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 44 * dp; typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER
        setShadowLayer(12 * dp, 0f, 2 * dp, Color.argb(170, 0, 0, 0))
    }
    private val subTxt = Paint(txt).apply { textSize = 13 * dp; typeface = Typeface.DEFAULT; color = Color.argb(215, 255, 255, 255); setShadowLayer(6 * dp, 0f, 1 * dp, Color.BLACK) }
    private val chipTxt = Paint(txt).apply { textSize = 12 * dp }
    private val ret = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * dp; setShadowLayer(4 * dp, 0f, 0f, Color.argb(120, 0, 0, 0)) }
    private val retFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(45, 255, 210, 63) }
    private val loupeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp; color = gold }
    private val loupeCross = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.2f * dp; color = Color.WHITE }
    private val loupePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bigTxt.shader = LinearGradient(0f, 110 * dp, 0f, 150 * dp, Color.parseColor("#FFF1B8"), gold, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val s = scene
        val now = SystemClock.uptimeMillis()
        val pts = s.pts

        if (s.closed && pts.size >= 3 && pts.all { it != null }) {
            val p = Path()
            pts.forEachIndexed { i, q -> if (i == 0) p.moveTo(q!![0], q[1]) else p.lineTo(q!![0], q[1]) }
            p.close(); c.drawPath(p, fill)
        }
        // the tape: a gold band, with ticks drawn on it
        fun band(a: FloatArray?, b: FloatArray?, paint: Paint = tape) {
            if (a == null || b == null) return
            c.drawLine(a[0], a[1], b[0], b[1], tapeEdge); c.drawLine(a[0], a[1], b[0], b[1], paint)
        }
        for (i in 1 until pts.size) band(pts[i - 1], pts[i])
        if (s.closed && pts.size >= 3) band(pts.last(), pts[0])
        if (s.rubber && pts.isNotEmpty()) band(pts.last(), s.live, rubberTape)
        s.heightLine?.let { band(it.first, it.second) }
        for (t in s.ticks) {
            tick.strokeWidth = (if (t[4] > 0.5f) 1.7f else 1f) * dp
            c.drawLine(t[0], t[1], t[2], t[3], tick)
        }

        pts.forEachIndexed { i, q ->
            if (q == null) return@forEachIndexed
            val t0 = born.getOrPut(i) { now }
            val k = ((now - t0) / 280f).coerceIn(0f, 1f)
            val pop = 1f + 0.7f * sin(k * Math.PI.toFloat()) * (1 - k)
            c.drawCircle(q[0], q[1], 9 * dp * pop, dotRing); c.drawCircle(q[0], q[1], 5.5f * dp * pop, dot)
        }
        born.keys.filter { it >= pts.size }.forEach { born.remove(it) }

        for ((at, t) in s.labels) label(c, at[0], at[1], t)

        // reticle: breathes while searching, tightens and turns gold when steady
        val cx = width / 2f; val cy = height / 2f
        val breath = 0.5f + 0.5f * sin(now / 380f)
        if (s.reticleState <= 1) {
            ret.color = Color.argb((120 + 90 * breath).toInt(), 255, 255, 255)
            c.drawCircle(cx, cy, (22 + 4 * breath) * dp, ret)
            c.drawCircle(cx, cy, 2.5f * dp, dot)
        } else {
            val x = s.live?.get(0) ?: cx; val y = s.live?.get(1) ?: cy
            if (s.corner) {
                // gold brackets around the corner it found, and a thin line back to the middle
                val g = 14 * dp; val k = 7 * dp
                ret.color = gold
                c.drawLine(cx, cy, x, y, Paint(ret).apply { alpha = 90; strokeWidth = 1.4f * dp })
                for ((sx, sy) in listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)) {
                    c.drawLine(x + sx * g, y + sy * g, x + sx * (g - k), y + sy * g, ret)
                    c.drawLine(x + sx * g, y + sy * g, x + sx * g, y + sy * (g - k), ret)
                }
                c.drawCircle(x, y, 3.2f * dp, Paint(dot).apply { color = gold })
            } else {
            val steady = s.reticleState == 3
            val rad = (if (steady) 13f else 17f + 2 * breath) * dp
            ret.color = if (steady) gold else Color.WHITE
            if (steady) c.drawCircle(x, y, rad, retFill)
            c.drawCircle(x, y, rad, ret)
            c.drawCircle(x, y, 2.6f * dp, dot)
            val g = 25 * dp; val k = 6 * dp
            c.drawLine(x - g, y, x - g + k, y, ret); c.drawLine(x + g - k, y, x + g, y, ret)
            c.drawLine(x, y - g, x, y - g + k, ret); c.drawLine(x, y + g - k, x, y + g, ret)
            }
        }

        // magnifier of what's under the ring
        val lb = loupe
        if (lb != null && s.reticleState >= 2) {
            val lr = 52 * dp; val lx = width - lr - 16 * dp; val ly = 176 * dp + lr
            val sh = BitmapShader(lb, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = Matrix(); val sc = (2 * lr) / lb.width
            // the camera picture comes bottom-up, so flip it
            m.postScale(sc, -sc); m.postTranslate(lx - lr, ly + lr); sh.setLocalMatrix(m)
            loupePaint.shader = sh
            c.drawCircle(lx, ly, lr, loupePaint)
            c.drawCircle(lx, ly, lr, loupeRing)
            c.drawLine(lx - 9 * dp, ly, lx + 9 * dp, ly, loupeCross); c.drawLine(lx, ly - 9 * dp, lx, ly + 9 * dp, loupeCross)
        }

        val top = 104 * dp
        if (s.big.isNotEmpty()) c.drawText(s.big, cx, top + 42 * dp, bigTxt)
        if (s.sub.isNotEmpty()) c.drawText(s.sub, cx, top + 66 * dp, subTxt)
        if (s.chip.isNotEmpty()) chip(c, cx, top + (if (s.big.isEmpty()) 14 else 92) * dp, s.chip)
        if (s.banner.isNotEmpty()) chip(c, cx, height - 156 * dp, s.banner)
        postInvalidateOnAnimation()
    }

    private fun label(c: Canvas, x: Float, y: Float, t: String) {
        val w = txt.measureText(t) + 22 * dp; val h = 30 * dp
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        c.drawRoundRect(r, h / 2, h / 2, pill); c.drawRoundRect(r, h / 2, h / 2, pillStroke)
        c.drawText(t, x, y + 5 * dp, txt)
    }

    private fun chip(c: Canvas, x: Float, y: Float, t: String) {
        val w = max(chipTxt.measureText(t) + 28 * dp, 60 * dp); val h = 32 * dp
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        c.drawRoundRect(r, h / 2, h / 2, pill); c.drawRoundRect(r, h / 2, h / 2, pillStroke)
        c.drawText(t, x, y + 4.5f * dp, chipTxt)
    }

    companion object {
        /** Offset a label sideways from a segment so it doesn't sit on the tape. */
        fun beside(a: FloatArray, b: FloatArray, by: Float): FloatArray {
            val ang = atan2(b[1] - a[1], b[0] - a[0])
            val mx = (a[0] + b[0]) / 2; val my = (a[1] + b[1]) / 2
            return floatArrayOf(mx - sin(ang) * by, my + cos(ang) * by)
        }

        /** Tick marks along a 3D segment, every cm, 10 cm or metre depending on how close it is. */
        fun ticks(a3: FloatArray, b3: FloatArray, scr: (FloatArray?) -> FloatArray?, metres: Float, dp: Float, out: MutableList<FloatArray>) {
            val sa = scr(a3) ?: return; val sb = scr(b3) ?: return
            if (metres <= 0.005f) return
            val pxPerM = hypot(sb[0] - sa[0], sb[1] - sa[1]) / metres
            val step = when { pxPerM * 0.01f >= 5 * dp -> 0.01f; pxPerM * 0.1f >= 5 * dp -> 0.1f; else -> 1f }
            val n = min((metres / step).toInt(), 400)
            val ang = atan2(sb[1] - sa[1], sb[0] - sa[0])
            val nx = -sin(ang); val ny = cos(ang)
            val edge = 4.5f * dp
            for (i in 1..n) {
                val t = i * step / metres
                val p = scr(floatArrayOf(a3[0] + (b3[0] - a3[0]) * t, a3[1] + (b3[1] - a3[1]) * t, a3[2] + (b3[2] - a3[2]) * t)) ?: continue
                val cm = (i * step * 100).roundToInt()
                val major = if (step >= 1f) true else cm % (if (step >= 0.1f) 100 else 10) == 0
                val mid = !major && step < 0.1f && cm % 5 == 0
                val len = (if (major) 7f else if (mid) 4.5f else 3f) * dp
                out += floatArrayOf(p[0] - nx * edge, p[1] - ny * edge, p[0] - nx * (edge - len), p[1] - ny * (edge - len), if (major) 1f else 0f)
            }
            @Suppress("UNUSED_VARIABLE") val unused = abs(0f)
        }
    }
}
