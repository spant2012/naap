package np.com.rabbitsolutions.naap

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Small 3D vector helpers; points are FloatArray(3) in metres. */
object V {
    fun sub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    fun add(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] + b[0], a[1] + b[1], a[2] + b[2])
    fun mul(a: FloatArray, s: Float) = floatArrayOf(a[0] * s, a[1] * s, a[2] * s)
    fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    fun cross(a: FloatArray, b: FloatArray) =
        floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    fun len(a: FloatArray) = sqrt(dot(a, a))
    fun dist(a: FloatArray, b: FloatArray) = len(sub(a, b))
    fun lerp(a: FloatArray, b: FloatArray, t: Float) = add(mul(a, 1 - t), mul(b, t))

    fun polyArea(p: List<FloatArray>): Float {
        var n = floatArrayOf(0f, 0f, 0f)
        for (i in p.indices) n = add(n, cross(p[i], p[(i + 1) % p.size]))
        return len(n) / 2f
    }

    fun pathLen(p: List<FloatArray>, closed: Boolean): Float {
        var s = 0f
        for (i in 1 until p.size) s += dist(p[i - 1], p[i])
        if (closed && p.size > 2) s += dist(p.last(), p[0])
        return s
    }

    fun angleAt(a: FloatArray, b: FloatArray, c: FloatArray): Float {
        val u = sub(a, b); val v = sub(c, b); val d = len(u) * len(v)
        if (d == 0f) return 0f
        return Math.toDegrees(acos((dot(u, v) / d).coerceIn(-1f, 1f)).toDouble()).toFloat()
    }

    /** Height along vertical line through base [b] where the camera ray (c, d) passes closest. */
    fun rayHeight(b: FloatArray, c: FloatArray, d: FloatArray, up: FloatArray = floatArrayOf(0f, 1f, 0f)): Float? {
        val w = sub(b, c)
        val aa = dot(up, up); val bb = dot(up, d); val cc = dot(d, d); val dd = dot(up, w); val ee = dot(d, w)
        val den = aa * cc - bb * bb
        if (abs(den) < 1e-6f) return null
        val t = (bb * ee - cc * dd) / den
        val s = (aa * ee - bb * dd) / den
        return if (s > 0) t else null
    }

    fun median(v: List<Float>): Float {
        val s = v.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2f
    }
}

/** Number formatting, same rules as the web app. */
object Units {
    val ALL = listOf("mm", "cm", "m", "in", "ft")
    private val FR = listOf("", "⅛", "¼", "⅜", "½", "⅝", "¾", "⅞")
    fun imperial(u: String) = u == "in" || u == "ft"

    fun len(m: Float, u: String): String = when (u) {
        "mm" -> "${(m * 1000).roundToInt()} mm"
        "cm" -> String.format(Locale.US, "%.1f cm", m * 100)
        "m" -> String.format(Locale.US, "%.3f m", m)
        "in" -> String.format(Locale.US, "%.2f in", m / 0.0254f)
        else -> {
            val t = (m / 0.0254f * 8).roundToInt() / 8f
            var f = floor(t / 12).toInt(); var i = t - f * 12
            var w = floor(i).toInt(); var r = ((i - w) * 8).roundToInt()
            if (r == 8) { w++; r = 0 }
            if (w == 12) { f++; w = 0 }
            "$f′ $w${FR[r]}″"
        }
    }

    fun area(a: Float, u: String): String =
        if (imperial(u)) String.format(Locale.US, "%.2f ft²", a / 0.09290304f)
        else if ((u == "mm" || u == "cm") && a < 0.1f) "${(a * 1e4f).roundToInt()} cm²"
        else String.format(Locale.US, "%.2f m²", a)
}

data class Part(val k: String, val v: Float)
data class Saved(val label: String, val t: Long, val parts: List<Part>)

/** Saved measurements kept on the phone (no account, no internet). */
class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("naap", Context.MODE_PRIVATE)

    var unit: String
        get() = sp.getString("unit", "cm") ?: "cm"
        set(v) { sp.edit().putString("unit", v).apply() }

    fun all(): MutableList<Saved> {
        val out = mutableListOf<Saved>()
        val arr = JSONArray(sp.getString("saved", "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val ps = o.getJSONArray("parts")
            out += Saved(o.getString("label"), o.getLong("t"),
                (0 until ps.length()).map { Part(ps.getJSONObject(it).getString("k"), ps.getJSONObject(it).getDouble("v").toFloat()) })
        }
        return out
    }

    fun save(list: List<Saved>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().put("label", s.label).put("t", s.t).put("parts",
                JSONArray().apply { s.parts.forEach { put(JSONObject().put("k", it.k).put("v", it.v.toDouble())) } }))
        }
        sp.edit().putString("saved", arr.toString()).apply()
    }

    fun add(s: Saved) { save(listOf(s) + all()) }
}
