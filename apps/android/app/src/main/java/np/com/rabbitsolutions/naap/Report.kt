package np.com.rabbitsolutions.naap

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Base64
import android.view.View
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.Date
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Pictures to share, the PDF report and the backup file. */
object Report {
    private fun bold(size: Float, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private fun plain(size: Float, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color }

    /** The saved photo with a gold results card under it. */
    fun card(c: Context, s: Saved, unit: String): Bitmap {
        val store = Store(c)
        val photo = store.thumb(s.id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        val w = 1080
        val ph = photo?.let { (it.height * w / it.width.toFloat()).toInt().coerceAtMost(1300) } ?: 0
        val lines = s.parts.filter { it.k != "ang" || s.parts.none { p -> p.k == "total" } }
        val plan = s.shape?.takeIf { it.size >= 3 }
        val planH = if (plan != null) 560 else 0
        val h = ph + 200 + lines.size * 70 + planH + 120
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawColor(Ui.BG)
        if (photo != null) cv.drawBitmap(photo, null, RectF(0f, 0f, w.toFloat(), ph.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        var y = ph + 100f
        cv.drawText(s.label, 60f, y, bold(54f, Ui.INK)); y += 56
        cv.drawText(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.t)), 60f, y, plain(32f, Ui.MUTED)); y += 70
        lines.forEach { p ->
            cv.drawText(Units.NAMES[p.k] ?: p.k, 60f, y, plain(38f, Ui.MUTED))
            val v = Units.part(p, unit); val vp = bold(42f, Ui.GOLD)
            cv.drawText(v, w - 60f - vp.measureText(v), y, vp); y += 70
        }
        if (plan != null) { drawPlan(cv, plan, RectF(60f, y, w - 60f, y + planH - 40), unit, 2.6f); y += planH }
        val brand = bold(30f, Ui.GOLD)
        cv.drawText("Measured with Naap", 60f, h - 60f, brand)
        return b
    }

    fun shareCard(a: Activity, s: Saved, unit: String) {
        try {
            val dir = File(a.cacheDir, "share").apply { mkdirs() }
            val f = File(dir, "naap-${s.id}.jpg")
            FileOutputStream(f).use { card(a, s, unit).compress(Bitmap.CompressFormat.JPEG, 90, it) }
            val uri = FileProvider.getUriForFile(a, "${a.packageName}.files", f)
            a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_TEXT, "${s.label}: ${Units.describe(s.parts.take(3), unit, ", ")}").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share picture"))
        } catch (e: Exception) { Ui.toast(a, "Could not make the picture") }
    }

    /** Floor outline seen from above, with each wall's length. */
    fun drawPlan(c: Canvas, shape: List<FloatArray>, box: RectF, unit: String, scaleText: Float = 1f) {
        val minX = shape.minOf { it[0] }; val maxX = shape.maxOf { it[0] }; val minY = shape.minOf { it[1] }; val maxY = shape.maxOf { it[1] }
        val sw = max(maxX - minX, 0.01f); val shh = max(maxY - minY, 0.01f)
        val pad = 40f * scaleText
        val k = min((box.width() - 2 * pad) / sw, (box.height() - 2 * pad) / shh)
        val ox = box.left + (box.width() - sw * k) / 2; val oy = box.top + (box.height() - shh * k) / 2
        val pts = shape.map { floatArrayOf(ox + (it[0] - minX) * k, oy + (it[1] - minY) * k) }
        val grid = Paint().apply { color = Color.argb(30, 255, 255, 255); strokeWidth = 1f }
        val m = k  // one grid line per metre
        if (m > 8) { var x = ox; while (x <= ox + sw * k + 1) { c.drawLine(x, oy, x, oy + shh * k, grid); x += m }; var y = oy; while (y <= oy + shh * k + 1) { c.drawLine(ox, y, ox + sw * k, y, grid); y += m } }
        val path = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(p[0], p[1]) else lineTo(p[0], p[1]) }; close() }
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 255, 210, 63) })
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GOLD; style = Paint.Style.STROKE; strokeWidth = 3f * scaleText; strokeJoin = Paint.Join.ROUND })
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.INK; textSize = 12f * scaleText; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
        val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 20, 21, 24) }
        for (i in pts.indices) {
            val a = pts[i]; val b = pts[(i + 1) % pts.size]
            val len = hypot(shape[(i + 1) % shape.size][0] - shape[i][0], shape[(i + 1) % shape.size][1] - shape[i][1])
            val txt = Units.len(len, unit)
            val mx = (a[0] + b[0]) / 2; val my = (a[1] + b[1]) / 2
            val tw = t.measureText(txt) + 14 * scaleText
            c.drawRoundRect(RectF(mx - tw / 2, my - 11 * scaleText, mx + tw / 2, my + 11 * scaleText), 11 * scaleText, 11 * scaleText, bgP)
            c.drawText(txt, mx, my + 4.2f * scaleText, t)
        }
    }

    /** A PDF with every saved measurement, its photo and values. */
    fun writePdf(c: Context, uri: Uri) {
        val store = Store(c); val unit = store.unit
        val doc = PdfDocument()
        val W = 595; val H = 842
        var page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, 1).create())
        var cv = page.canvas; var y = 60f; var n = 1
        val ink = Color.parseColor("#141210"); val muted = Color.parseColor("#6B675E"); val gold = Color.parseColor("#B8860B")
        fun header() {
            cv.drawText("Naap measurements", 40f, y, bold(20f, ink))
            cv.drawText(DateFormat.getDateInstance(DateFormat.LONG).format(Date()), 40f, y + 18, plain(10f, muted)); y += 46
        }
        header()
        store.all().forEach { s ->
            val photo = store.thumb(s.id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            val lines = s.parts.filter { it.k != "ang" }
            val blockH = max(if (photo != null) 170f else 0f, 44f + lines.size * 15f) + (if (s.shape != null) 170f else 0f) + 24
            if (y + blockH > H - 40) {
                doc.finishPage(page); n++
                page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, n).create()); cv = page.canvas; y = 60f; header()
            }
            var tx = 40f
            if (photo != null) {
                val pw = 120f; val phh = min(160f, photo.height * pw / photo.width)
                cv.drawBitmap(photo, null, RectF(40f, y, 40f + pw, y + phh), Paint(Paint.FILTER_BITMAP_FLAG)); tx = 176f
            }
            var ty = y + 14
            cv.drawText(s.label, tx, ty, bold(13f, ink)); ty += 15
            cv.drawText(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.t)) + if (s.note.isNotBlank()) "  ·  ${s.note}" else "", tx, ty, plain(9f, muted)); ty += 18
            lines.forEach { p ->
                cv.drawText(Units.NAMES[p.k] ?: p.k, tx, ty, plain(10.5f, muted))
                cv.drawText(Units.part(p, unit), tx + 120, ty, bold(10.5f, gold)); ty += 15
            }
            var bottom = max(if (photo != null) y + 170f else 0f, ty)
            s.shape?.takeIf { it.size >= 3 }?.let { sh ->
                val r = RectF(tx, bottom, tx + 260f, bottom + 160f)
                cv.drawRect(r, Paint().apply { color = Color.parseColor("#101114") })
                drawPlan(cv, sh, r, unit, 0.8f); bottom += 170f
            }
            y = bottom + 14
            cv.drawLine(40f, y - 7, W - 40f, y - 7, Paint().apply { color = Color.parseColor("#E2DED5") })
        }
        doc.finishPage(page)
        c.contentResolver.openOutputStream(uri)?.use { doc.writeTo(it) }
        doc.close()
    }

    /** Everything, photos included, in one file you can keep anywhere. */
    fun writeBackup(c: Context, uri: Uri) {
        val store = Store(c)
        val items = JSONArray(); val photos = JSONObject()
        store.all().forEach { s ->
            items.put(s.toJson())
            val f = store.thumb(s.id)
            if (f.exists()) photos.put(s.id, Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
        }
        val o = JSONObject().put("app", "naap").put("version", 1).put("saved", items).put("photos", photos)
            .put("cal", store.cal.toDouble()).put("unit", store.unit)
        c.contentResolver.openOutputStream(uri)?.use { it.write(o.toString().toByteArray()) }
    }

    /** Adds measurements from a backup; ones already on the phone are kept as they are. Returns how many were added. */
    fun readBackup(c: Context, uri: Uri): Int {
        val store = Store(c)
        val text = c.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return 0
        val o = JSONObject(text)
        if (o.optString("app") != "naap") throw IllegalArgumentException("not a Naap backup")
        val have = store.all(); val ids = have.map { it.id }.toSet()
        val arr = o.getJSONArray("saved"); val photos = o.optJSONObject("photos")
        val add = mutableListOf<Saved>()
        for (i in 0 until arr.length()) {
            val s = Saved.from(arr.getJSONObject(i))
            if (s.id in ids) continue
            add += s
            photos?.optString(s.id)?.takeIf { it.isNotEmpty() }?.let { store.thumb(s.id).writeBytes(Base64.decode(it, Base64.NO_WRAP)) }
        }
        store.save((add + have).sortedByDescending { it.t })
        return add.size
    }
}

class PlanView(c: Context, private val shape: List<FloatArray>, private val unit: String) : View(c) {
    override fun onDraw(cv: Canvas) {
        cv.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 18 * resources.displayMetrics.density, 18 * resources.displayMetrics.density,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#101114") })
        Report.drawPlan(cv, shape, RectF(0f, 0f, width.toFloat(), height.toFloat()), unit, resources.displayMetrics.density)
    }
}
