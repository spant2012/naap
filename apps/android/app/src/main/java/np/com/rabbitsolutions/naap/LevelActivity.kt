package np.com.rabbitsolutions.naap

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** Bubble level: lay the phone flat, or stand it on its long edge against a shelf or frame. */
class LevelActivity : Activity(), SensorEventListener {
    private lateinit var sm: SensorManager
    private lateinit var view: LevelView
    private lateinit var store: Store
    private var g = floatArrayOf(0f, 0f, 9.81f)
    private var edge = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this)
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val (root, col) = Ui.screen(this, "Level")
        view = LevelView(this)
        col.addView(view, Ui.lp(h = 0, weight = 1f))
        val bar = Ui.hbox(this).apply { setPadding(Ui.dpi(this@LevelActivity, 16), 0, Ui.dpi(this@LevelActivity, 16), Ui.dpi(this@LevelActivity, 24)) }
        val modeBtn = Ui.button(this, "On its edge") {}
        modeBtn.setOnClickListener { edge = !edge; modeBtn.text = if (edge) "Lying flat" else "On its edge" }
        bar.addView(modeBtn, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(Ui.button(this, "Set 0°") {
            store.levelZero = floatArrayOf(view.rawX, view.rawY, view.rawE)
            Ui.toast(this, "Zero set. Do this on a surface you know is level.")
        }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@LevelActivity, 8) })
        bar.addView(Ui.button(this, "Reset") { store.levelZero = floatArrayOf(0f, 0f, 0f); Ui.toast(this, "Zero reset") },
            Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@LevelActivity, 8) })
        col.addView(bar)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val s = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (s == null) Ui.toast(this, "This phone has no motion sensor.")
        else sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onPause() { super.onPause(); sm.unregisterListener(this) }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val k = if (e.sensor.type == Sensor.TYPE_GRAVITY) 0.5f else 0.12f
        for (i in 0..2) g[i] += (e.values[i] - g[i]) * k
        val n = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]).coerceAtLeast(0.1f)
        val x = Math.toDegrees(atan2(g[0].toDouble(), g[2].toDouble())).toFloat()   // left-right tilt when flat
        val y = Math.toDegrees(atan2(g[1].toDouble(), g[2].toDouble())).toFloat()   // top-bottom tilt when flat
        // standing on an edge: angle between the phone's long or short side and true vertical
        val major = if (abs(g[0]) > abs(g[1])) g[0] else g[1]
        val minor = if (abs(g[0]) > abs(g[1])) -g[1] * Math.signum(g[0]) else g[0] * Math.signum(g[1])
        val eAng = Math.toDegrees(atan2(minor.toDouble(), abs(major).toDouble())).toFloat()
        val z = store.levelZero
        view.update(x, y, eAng, x - z[0], y - z[1], eAng - z[2], edge, abs(g[2] / n) > 0.6f)
    }
}

class LevelView(c: Context) : View(c) {
    var rawX = 0f; var rawY = 0f; var rawE = 0f
    private var ax = 0f; private var ay = 0f; private var ae = 0f
    private var edge = false; private var flatOk = true
    private var wasLevel = false
    private val dp = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp; color = Color.argb(70, 255, 255, 255) }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 64 * dp; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 15 * dp; color = Ui.MUTED }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.CARD2 }

    fun update(x: Float, y: Float, e: Float, cx: Float, cy: Float, ce: Float, edgeMode: Boolean, flat: Boolean) {
        rawX = x; rawY = y; rawE = e; ax = cx; ay = cy; ae = ce; edge = edgeMode; flatOk = flat
        val level = if (edge) abs(ae) < 0.3f else hypot(ax, ay) < 0.3f
        if (level && !wasLevel) performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        wasLevel = level
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val cx = w / 2; val cy = h * 0.42f
        if (!edge) {
            val r = min(w, h) * 0.36f
            c.drawCircle(cx, cy, r, ring); c.drawCircle(cx, cy, r * 0.12f, ring)
            c.drawLine(cx - r, cy, cx + r, cy, ring); c.drawLine(cx, cy - r, cx, cy + r, ring)
            val tot = hypot(ax, ay)
            val k = (r * 0.88f) / 10f
            val bx = (ax * k).coerceIn(-r * 0.88f, r * 0.88f); val by = (-ay * k).coerceIn(-r * 0.88f, r * 0.88f)
            val ok = tot < 0.3f
            bubble.color = if (ok) Ui.GOLD else Color.argb(235, 255, 255, 255)
            c.drawCircle(cx + bx, cy + by, r * 0.1f, bubble)
            big.color = if (ok) Ui.GOLD else Ui.INK
            c.drawText(String.format(Locale.US, "%.1f°", tot), cx, cy + r + 90 * dp, big)
            c.drawText(if (!flatOk) "Lay the phone flat, or switch to On its edge" else if (ok) "Level" else hint(ax, ay), cx, cy + r + 122 * dp, small)
        } else {
            val bw = w * 0.82f; val bh = 56 * dp
            c.drawRoundRect(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2, bh / 2, bh / 2, bar)
            c.drawLine(cx - 22 * dp, cy - bh / 2, cx - 22 * dp, cy + bh / 2, ring); c.drawLine(cx + 22 * dp, cy - bh / 2, cx + 22 * dp, cy + bh / 2, ring)
            val ok = abs(ae) < 0.3f
            val bx = (ae * (bw / 2 - bh / 2) / 10f).coerceIn(-(bw / 2 - bh / 2), bw / 2 - bh / 2)
            bubble.color = if (ok) Ui.GOLD else Color.argb(235, 255, 255, 255)
            c.drawCircle(cx + bx, cy, bh * 0.36f, bubble)
            big.color = if (ok) Ui.GOLD else Ui.INK
            c.drawText(String.format(Locale.US, "%.1f°", abs(ae)), cx, cy + 130 * dp, big)
            c.drawText(if (ok) "Level" else "Off level: the bubble shows the high side", cx, cy + 162 * dp, small)
        }
    }

    private fun hint(x: Float, y: Float): String {
        val a = mutableListOf<String>()
        if (abs(x) >= 0.3f) a += if (x > 0) "raise the left side" else "raise the right side"
        if (abs(y) >= 0.3f) a += if (y > 0) "raise the bottom" else "raise the top"
        return a.joinToString(" and ").replaceFirstChar { it.uppercase() }
    }
}
