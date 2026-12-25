package np.com.rabbitsolutions.naap

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.atan2
import kotlin.math.max

/** What the camera thread wants drawn this frame, already in screen pixels. */
data class Scene(
    val pts: List<FloatArray?> = emptyList(),      // tapped points on screen (null = behind camera)
    val closed: Boolean = false,                    // draw a closing edge (area, board)
    val labels: List<Pair<FloatArray, String>> = emptyList(), // label anchors on screen
    val live: FloatArray? = null,                   // reticle position on screen
    val rubber: Boolean = false,                    // line from last point to reticle
    val reticleState: Int = 0,                      // 0 none, 1 searching, 2 found, 3 steady
    val heightLine: Pair<FloatArray?, FloatArray?>? = null,
    val big: String = "",                           // large reading at the top
    val sub: String = "",                           // small line under it
    val chip: String = "",                          // status chip
    val banner: String = "",                        // help banner when lost
)

class OverlayView(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    @Volatile var scene = Scene()
    private val dp = resources.displayMetrics.density
    private val gold = Color.parseColor("#FFD23F")

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.2f * dp; strokeCap = Paint.Cap.ROUND; color = Color.WHITE
        setShadowLayer(4 * dp, 0f, 0f, Color.argb(140, 0, 0, 0))
    }
    private val dash = Paint(line).apply {
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(10 * dp, 8 * dp), 0f); alpha = 210
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = gold; style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 210, 63) }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 14, 15, 18) }
    private val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1 * dp; color = Color.argb(50, 255, 255, 255) }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 14 * dp; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textAlign = Paint.Align.CENTER
    }
    private val bigTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 40 * dp; typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER
        setShadowLayer(10 * dp, 0f, 2 * dp, Color.argb(160, 0, 0, 0))
    }
    private val subTxt = Paint(txt).apply { textSize = 13 * dp; color = Color.argb(200, 255, 255, 255); setShadowLayer(6 * dp, 0f, 1 * dp, Color.BLACK) }
    private val chipTxt = Paint(txt).apply { textSize = 12 * dp }
    private val ret = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * dp }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bigTxt.shader = LinearGradient(0f, 0f, 0f, 44 * dp, Color.parseColor("#FFF1B8"), gold, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val s = scene
        val pts = s.pts

        // filled shape for area / board
        if (s.closed && pts.size >= 3 && pts.all { it != null }) {
            val p = android.graphics.Path()
            pts.forEachIndexed { i, q -> if (i == 0) p.moveTo(q!![0], q[1]) else p.lineTo(q!![0], q[1]) }
            p.close(); c.drawPath(p, fill)
        }
        for (i in 1 until pts.size) seg(c, pts[i - 1], pts[i], line)
        if (s.closed && pts.size >= 3) seg(c, pts.last(), pts[0], line)
        if (s.rubber && pts.isNotEmpty()) seg(c, pts.last(), s.live, dash)
        s.heightLine?.let { seg(c, it.first, it.second, line) }
        pts.forEach { q -> if (q != null) { c.drawCircle(q[0], q[1], 6 * dp, dot); c.drawCircle(q[0], q[1], 9 * dp, dotRing) } }

        for ((at, t) in s.labels) label(c, at[0], at[1], t)

        // reticle
        val cx = width / 2f; val cy = height / 2f
        val r = s.live
        when (s.reticleState) {
            0, 1 -> {
                ret.color = Color.argb(170, 255, 255, 255)
                c.drawCircle(cx, cy, 22 * dp, ret)
            }
            else -> {
                val x = r?.get(0) ?: cx; val y = r?.get(1) ?: cy
                ret.color = if (s.reticleState == 3) gold else Color.WHITE
                c.drawCircle(x, y, 14 * dp, ret)
                c.drawCircle(x, y, 2.5f * dp, dot)
                val k = 5 * dp
                c.drawLine(x - 22 * dp, y, x - 22 * dp + k, y, ret); c.drawLine(x + 22 * dp - k, y, x + 22 * dp, y, ret)
                c.drawLine(x, y - 22 * dp, x, y - 22 * dp + k, ret); c.drawLine(x, y + 22 * dp - k, x, y + 22 * dp, ret)
            }
        }

        // top reading
        val top = 104 * dp
        if (s.big.isNotEmpty()) c.drawText(s.big, cx, top + 40 * dp, bigTxt)
        if (s.sub.isNotEmpty()) c.drawText(s.sub, cx, top + 62 * dp, subTxt)
        if (s.chip.isNotEmpty()) chip(c, cx, top + (if (s.big.isEmpty()) 14 else 86) * dp, s.chip)
        if (s.banner.isNotEmpty()) chip(c, cx, height - 150 * dp, s.banner)
    }

    private fun seg(c: Canvas, a: FloatArray?, b: FloatArray?, p: Paint) {
        if (a == null || b == null) return
        c.drawLine(a[0], a[1], b[0], b[1], p)
    }

    private fun label(c: Canvas, x: Float, y: Float, t: String) {
        val w = txt.measureText(t) + 20 * dp; val h = 28 * dp
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        c.drawRoundRect(r, h / 2, h / 2, pill); c.drawRoundRect(r, h / 2, h / 2, pillStroke)
        c.drawText(t, x, y + 5 * dp, txt)
    }

    private fun chip(c: Canvas, x: Float, y: Float, t: String) {
        val w = max(chipTxt.measureText(t) + 26 * dp, 60 * dp); val h = 30 * dp
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        c.drawRoundRect(r, h / 2, h / 2, pill); c.drawRoundRect(r, h / 2, h / 2, pillStroke)
        c.drawText(t, x, y + 4.5f * dp, chipTxt)
    }

    companion object {
        /** Offset a label sideways from a segment so it doesn't sit on the line. */
        fun beside(a: FloatArray, b: FloatArray, by: Float): FloatArray {
            val ang = atan2(b[1] - a[1], b[0] - a[0])
            val mx = (a[0] + b[0]) / 2; val my = (a[1] + b[1]) / 2
            return floatArrayOf(mx - kotlin.math.sin(ang) * by, my + kotlin.math.cos(ang) * by)
        }
    }
}
