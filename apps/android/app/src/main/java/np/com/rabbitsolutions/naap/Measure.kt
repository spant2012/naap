package np.com.rabbitsolutions.naap

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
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

    /** Height along the vertical line through [b] where the camera ray (c, d) passes closest. */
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

/** 2D projective maps for photo measuring. */
object H {
    /** Homography mapping 4 points [src] onto 4 points [dst]. */
    fun solve(src: List<DoubleArray>, dst: List<DoubleArray>): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = src[i][0]; val y = src[i][1]; val u = dst[i][0]; val v = dst[i][1]
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (c in 0 until 8) {
            var p = c
            for (r in c + 1 until 8) if (abs(a[r][c]) > abs(a[p][c])) p = r
            if (abs(a[p][c]) < 1e-12) return null
            val t = a[c]; a[c] = a[p]; a[p] = t
            for (r in 0 until 8) if (r != c) {
                val f = a[r][c] / a[c][c]
                for (k in c until 9) a[r][k] -= f * a[c][k]
            }
        }
        return DoubleArray(9) { if (it < 8) a[it][8] / a[it][it] else 1.0 }
    }

    fun apply(h: DoubleArray, x: Double, y: Double): DoubleArray {
        val w = h[6] * x + h[7] * y + h[8]
        return doubleArrayOf((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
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
            var f = floor(t / 12).toInt(); val i = t - f * 12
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

    fun vol(v: Float, u: String): String =
        if (imperial(u)) String.format(Locale.US, "%.1f ft³", v / 0.0283168f) else String.format(Locale.US, "%.2f m³", v)

    val NAMES = mapOf(
        "len" to "Length", "total" to "Total", "area" to "Area", "per" to "Perimeter", "h" to "Height",
        "wall" to "Wall area", "vol" to "Volume", "ang" to "Angle", "floor" to "Floor area",
        "w" to "Width", "ht" to "Height", "diag" to "Diagonal", "dist" to "Distance"
    )

    /** Optional Nepali land units next to areas: "ropani" (hills) or "bigha" (Terai). */
    var land = "off"

    fun landArea(a: Float, mode: String = land): String? {
        fun split(v: Float, sizes: FloatArray, names: List<String>): String {
            var r = v; val out = mutableListOf<String>()
            sizes.forEachIndexed { i, s ->
                val n = if (i == sizes.size - 1) Math.round(r / s).toInt() else (r / s).toInt()
                r -= n * s
                if (n > 0 || (i == sizes.size - 1 && out.isEmpty())) out += "$n ${names[i]}"
            }
            return out.joinToString(" ")
        }
        return when (mode) {
            "ropani" -> split(a, floatArrayOf(508.72f, 31.80f, 7.95f, 1.99f), listOf("ropani", "aana", "paisa", "daam"))
            "bigha" -> split(a, floatArrayOf(6772.63f, 338.63f, 16.93f), listOf("bigha", "kattha", "dhur"))
            else -> null
        }
    }

    fun part(p: Part, u: String): String = when (p.k) {
        "area", "floor" -> area(p.v, u) + (landArea(p.v)?.let { " ($it)" } ?: "")
        "wall" -> area(p.v, u)
        "vol" -> vol(p.v, u)
        "ang" -> String.format(Locale.US, "%.1f°", p.v)
        else -> len(p.v, u)
    }

    fun describe(parts: List<Part>, u: String, sep: String = "\n") =
        parts.joinToString(sep) { "${NAMES[it.k] ?: it.k}: ${part(it, u)}" }
}

data class Part(val k: String, val v: Float)

data class Saved(
    val id: String, val label: String, val t: Long, val src: String, val parts: List<Part>,
    val note: String = "", val room: Boolean = false, val plan: JSONObject? = null,
    val shape: List<FloatArray>? = null   // floor outline seen from above, in metres
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("label", label).put("t", t).put("src", src)
        .put("note", note).put("room", room).put("plan", plan ?: JSONObject.NULL)
        .put("parts", JSONArray().apply { parts.forEach { put(JSONObject().put("k", it.k).put("v", it.v.toDouble())) } })
        .put("shape", shape?.let { s -> JSONArray().apply { s.forEach { put(JSONArray().put(it[0].toDouble()).put(it[1].toDouble())) } } } ?: JSONObject.NULL)

    companion object {
        fun from(o: JSONObject): Saved {
            val ps = o.optJSONArray("parts") ?: JSONArray()
            return Saved(
                o.optString("id", o.optLong("t").toString()), o.optString("label", "Measurement"), o.optLong("t"),
                o.optString("src", "ar"),
                (0 until ps.length()).map { Part(ps.getJSONObject(it).getString("k"), ps.getJSONObject(it).getDouble("v").toFloat()) },
                o.optString("note", ""), o.optBoolean("room", false), o.optJSONObject("plan"),
                o.optJSONArray("shape")?.let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { floatArrayOf(it.getDouble(0).toFloat(), it.getDouble(1).toFloat()) } } }
            )
        }
    }
}

/** Paint and tile planner for a saved room. */
object Planner {
    data class In(var doors: Int = 1, var windows: Int = 1, var coats: Int = 2, var coverage: Float = 10f, var tileCm: Float = 60f)
    data class Out(val paintable: Float, val litres: Float, val tiles: Int, val skirting: Float)

    fun read(o: JSONObject?) = In(
        o?.optInt("doors", 1) ?: 1, o?.optInt("windows", 1) ?: 1, o?.optInt("coats", 2) ?: 2,
        (o?.optDouble("coverage", 10.0) ?: 10.0).toFloat(), (o?.optDouble("tile", 60.0) ?: 60.0).toFloat()
    )

    fun write(i: In): JSONObject = JSONObject().put("doors", i.doors).put("windows", i.windows).put("coats", i.coats)
        .put("coverage", i.coverage.toDouble()).put("tile", i.tileCm.toDouble())

    fun calc(parts: List<Part>, i: In): Out {
        val wall = parts.firstOrNull { it.k == "wall" }?.v ?: 0f
        val floorA = parts.firstOrNull { it.k == "floor" }?.v ?: 0f
        val per = parts.firstOrNull { it.k == "per" }?.v ?: 0f
        val paintable = max(0f, wall - i.doors * 1.9f - i.windows * 1.5f)
        val litres = if (i.coverage > 0) paintable * i.coats / i.coverage else 0f
        val t = i.tileCm / 100f
        val tiles = if (t > 0) ceil(floorA / (t * t) * 1.1f).toInt() else 0
        return Out(paintable, litres, tiles, max(0f, per - 0.9f * i.doors))
    }
}

/** Settings and saved measurements, kept on the phone only. */
class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("naap", Context.MODE_PRIVATE)

    var unit: String
        get() = sp.getString("unit", "cm") ?: "cm"
        set(v) { sp.edit().putString("unit", v).apply() }
    var cal: Float
        get() = sp.getFloat("cal", 1f)
        set(v) { sp.edit().putFloat("cal", v).putLong("calAt", if (v == 1f) 0 else System.currentTimeMillis()).apply() }
    val calAt: Long get() = sp.getLong("calAt", 0)
    var haptic: Boolean
        get() = sp.getBoolean("haptic", true)
        set(v) { sp.edit().putBoolean("haptic", v).apply() }
    var sound: Boolean
        get() = sp.getBoolean("sound", true)
        set(v) { sp.edit().putBoolean("sound", v).apply() }
    var land: String
        get() = sp.getString("land", "off") ?: "off"
        set(v) { sp.edit().putString("land", v).apply() }
    var snap: Boolean
        get() = sp.getBoolean("snap", true)
        set(v) { sp.edit().putBoolean("snap", v).apply() }
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) { sp.edit().putBoolean("onboarded", v).apply() }
    var depth: Boolean
        get() = sp.getBoolean("depth", true)
        set(v) { sp.edit().putBoolean("depth", v).apply() }
    var levelZero: FloatArray
        get() = floatArrayOf(sp.getFloat("lx", 0f), sp.getFloat("ly", 0f), sp.getFloat("le", 0f))
        set(v) { sp.edit().putFloat("lx", v[0]).putFloat("ly", v[1]).putFloat("le", v[2]).apply() }

    fun all(): MutableList<Saved> {
        val arr = try { JSONArray(sp.getString("saved", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { try { Saved.from(arr.getJSONObject(it)) } catch (e: Exception) { null } }.toMutableList()
    }

    fun save(list: List<Saved>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        sp.edit().putString("saved", arr.toString()).apply()
    }

    fun add(s: Saved) = save(listOf(s) + all())
    fun update(s: Saved) = save(all().map { if (it.id == s.id) s else it })
    fun delete(id: String) { thumb(id).delete(); save(all().filter { it.id != id }) }

    /** Picture kept with each measurement. */
    fun thumb(id: String): java.io.File = java.io.File(dir, "$id.jpg")
    private val dir = java.io.File(ctx.filesDir, "thumbs").apply { mkdirs() }

    fun newId() = java.lang.Long.toString(System.currentTimeMillis(), 36) + (1000..9999).random()
}
