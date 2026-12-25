package np.com.rabbitsolutions.naap

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Saved measurements: search, open, note, share, export, delete, plan a room. */
class SavedActivity : Activity() {
    private lateinit var store: Store
    private lateinit var list: LinearLayout
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val (root, col) = Ui.screen(this, "Saved")
        val search = Ui.field(this, "Search names and notes")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s.toString(); render() }
        })
        val top = Ui.hbox(this).apply { setPadding(Ui.dpi(this@SavedActivity, 16), Ui.dpi(this@SavedActivity, 6), Ui.dpi(this@SavedActivity, 16), Ui.dpi(this@SavedActivity, 8)) }
        top.addView(search, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(Ui.button(this, "Export") { export() }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = Ui.dpi(this@SavedActivity, 8) })
        col.addView(top)
        list = Ui.vbox(this, 16)
        col.addView(ScrollView(this).apply { addView(list) }, Ui.lp(h = ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        Fx.init(this)
        render()
        intent.getStringExtra("open")?.let { id -> store.all().firstOrNull { it.id == id }?.let { open(it) } }
    }

    private fun render() {
        list.removeAllViews()
        val u = store.unit
        val items = store.all().filter { query.isBlank() || it.label.contains(query, true) || it.note.contains(query, true) }
        if (items.isEmpty()) {
            list.addView(Ui.text(this, if (query.isBlank()) "Nothing saved yet.\nMeasure something and tap ✓ to keep it here." else "No match.", 15f, Ui.MUTED).apply {
                setPadding(0, Ui.dpi(this@SavedActivity, 40), 0, 0); gravity = android.view.Gravity.CENTER
            })
            return
        }
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        items.forEach { s ->
            val card = Ui.vbox(this, 16).apply {
                background = Ui.round(this@SavedActivity, Ui.CARD, 20f)
                val tf = store.thumb(s.id)
                if (tf.exists()) {
                    val img = android.widget.ImageView(this@SavedActivity).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                        background = Ui.round(this@SavedActivity, Ui.CARD2, 14f, null)
                        setImageBitmap(android.graphics.BitmapFactory.decodeFile(tf.path))
                    }
                    addView(img, Ui.lp(h = Ui.dpi(this@SavedActivity, 150)).apply { bottomMargin = Ui.dpi(this@SavedActivity, 12) })
                }
                Ui.pressable(this)
                val head = Ui.hbox(this@SavedActivity)
                head.addView(Ui.text(this@SavedActivity, s.label, 16.5f, Ui.INK, true), Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                head.addView(Ui.text(this@SavedActivity, when { s.room -> "Room"; s.src == "photo" -> "Photo"; else -> "AR" }, 11.5f, Ui.GOLD, true).apply {
                    background = Ui.round(this@SavedActivity, Ui.CARD2, 10f); setPadding(Ui.dpi(this@SavedActivity, 9), Ui.dpi(this@SavedActivity, 4), Ui.dpi(this@SavedActivity, 9), Ui.dpi(this@SavedActivity, 4))
                })
                addView(head)
                addView(Ui.text(this@SavedActivity, Units.describe(s.parts.filter { it.k != "ang" }.take(4), u, "  ·  "), 14f, Ui.GOLD).apply { setPadding(0, Ui.dpi(this@SavedActivity, 6), 0, 0) })
                if (s.note.isNotBlank()) addView(Ui.text(this@SavedActivity, s.note, 13.5f, Ui.INK).apply { setPadding(0, Ui.dpi(this@SavedActivity, 4), 0, 0) })
                addView(Ui.text(this@SavedActivity, df.format(Date(s.t)), 12f, Ui.MUTED).apply { setPadding(0, Ui.dpi(this@SavedActivity, 4), 0, 0) })
                setOnClickListener { open(s) }
            }
            list.addView(card, Ui.lp(top = Ui.dpi(this, 10)))
        }
    }

    private fun text(s: Saved) = "${s.label}\n${Units.describe(s.parts, store.unit)}" + (if (s.note.isNotBlank()) "\n${s.note}" else "") + "\nMeasured with Naap"

    private fun share(t: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Share"))

    private fun open(s: Saved) {
        Ui.sheet(this) { col, close ->
            val tf = store.thumb(s.id)
            if (tf.exists()) col.addView(android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                background = Ui.round(this@SavedActivity, Ui.CARD2, 18f, null)
                setImageBitmap(android.graphics.BitmapFactory.decodeFile(tf.path))
            }, Ui.lp(h = Ui.dpi(this, 220)).apply { bottomMargin = Ui.dpi(this@SavedActivity, 12) })
            val name = Ui.field(this, "Name", s.label)
            col.addView(name)
            col.addView(Ui.text(this, DateFormat.getDateTimeInstance().format(Date(s.t)), 12f, Ui.MUTED).apply { setPadding(0, Ui.dpi(this@SavedActivity, 6), 0, Ui.dpi(this@SavedActivity, 6)) })
            s.parts.forEach { col.addView(Ui.row(this, Units.NAMES[it.k] ?: it.k, Units.part(it, store.unit))) }
            s.shape?.takeIf { it.size >= 3 }?.let { sh ->
                col.addView(Ui.text(this, "Floor plan", 13f, Ui.MUTED).apply { setPadding(0, Ui.dpi(this@SavedActivity, 12), 0, Ui.dpi(this@SavedActivity, 6)) })
                col.addView(PlanView(this, sh, store.unit), Ui.lp(h = Ui.dpi(this, 230)))
            }
            val note = Ui.field(this, "Note", s.note).apply { isSingleLine = false; minLines = 2 }
            col.addView(note, Ui.lp(top = Ui.dpi(this, 10)))
            fun keep(): Saved { val n = s.copy(label = name.text.toString().ifBlank { s.label }, note = note.text.toString()); store.update(n); return n }
            val r1 = Ui.hbox(this)
            r1.addView(Ui.button(this, "Share picture", true) { Report.shareCard(this, keep(), store.unit) }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r1.addView(Ui.button(this, "Text") { share(text(keep())) }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@SavedActivity, 8) })
            r1.addView(Ui.button(this, "Delete") {
                store.delete(s.id); close(); render(); Ui.toast(this, "Deleted")
            }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@SavedActivity, 8) })
            col.addView(r1, Ui.lp(top = Ui.dpi(this, 14)))
            if (s.room) col.addView(Ui.button(this, "Paint and tiles for this room") { val n = keep(); close(); planner(n) }, Ui.lp(top = Ui.dpi(this, 8)))
            val lens = s.parts.filter { it.k == "len" }
            if (s.src == "ar" && lens.size == 1) col.addView(Ui.button(this, "I know the real length: correct readings") { keep(); close(); calibrate(lens[0].v) }, Ui.lp(top = Ui.dpi(this, 8)))
            col.addView(Ui.button(this, "Done", true) { keep(); close(); render() }, Ui.lp(top = Ui.dpi(this, 8)))
        }
    }

    private fun calibrate(shown: Float) {
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Correct readings"))
            col.addView(Ui.text(this, "Naap measured ${Units.len(shown, "cm")}. Type the real length from a tape measure.", 14f, Ui.MUTED))
            val f = Ui.field(this, "Real length in cm", number = true)
            col.addView(f, Ui.lp(top = Ui.dpi(this, 10)))
            col.addView(Ui.button(this, "Correct", true) {
                val real = f.text.toString().replace(',', '.').toFloatOrNull()?.div(100f)
                if (real == null || real <= 0f) { Ui.toast(this, "Type the real length in cm"); return@button }
                val raw = shown / store.cal
                val factor = real / raw
                if (factor !in 0.85f..1.15f) { Ui.toast(this, "That is more than 15% off. Measure again in good light first."); return@button }
                store.cal = factor; close()
                Ui.toast(this, String.format(Locale.US, "Readings corrected by %+.1f%%", (factor - 1) * 100))
            }, Ui.lp(top = Ui.dpi(this, 12)))
        }
    }

    private fun planner(s: Saved) {
        val i = Planner.read(s.plan)
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Paint and tiles"))
            col.addView(Ui.text(this, s.label, 14f, Ui.MUTED))
            val out = Ui.vbox(this)
            fun num(label: String, v: String, set: (Float) -> Unit) {
                val r = Ui.hbox(this).apply { setPadding(0, Ui.dpi(this@SavedActivity, 6), 0, Ui.dpi(this@SavedActivity, 6)) }
                r.addView(Ui.text(this, label, 15f, Ui.INK), Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val f = Ui.field(this, "", v, number = true)
                f.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(e: Editable?) { e.toString().replace(',', '.').toFloatOrNull()?.let { set(it); show(out, s, i) } }
                })
                r.addView(f, Ui.lp(Ui.dpi(this, 96)))
                col.addView(r)
            }
            num("Doors", "${i.doors}") { i.doors = it.toInt() }
            num("Windows", "${i.windows}") { i.windows = it.toInt() }
            num("Coats of paint", "${i.coats}") { i.coats = it.toInt() }
            num("Paint covers (m² per litre)", fmt(i.coverage)) { i.coverage = it }
            num("Tile size (cm)", fmt(i.tileCm)) { i.tileCm = it }
            col.addView(out, Ui.lp(top = Ui.dpi(this, 10)))
            show(out, s, i)
            col.addView(Ui.button(this, "Save plan", true) { store.update(s.copy(plan = Planner.write(i))); close(); render() }, Ui.lp(top = Ui.dpi(this, 12)))
        }
    }

    private fun fmt(v: Float) = if (v == v.toInt().toFloat()) "${v.toInt()}" else "$v"

    private fun show(out: LinearLayout, s: Saved, i: Planner.In) {
        out.removeAllViews()
        val r = Planner.calc(s.parts, i); val u = store.unit
        out.addView(Ui.row(this, "Wall to paint", Units.area(r.paintable, u)))
        out.addView(Ui.row(this, "Paint", String.format(Locale.US, "%.1f litres", r.litres)))
        out.addView(Ui.row(this, "Floor tiles (+10%)", "${r.tiles} tiles"))
        out.addView(Ui.row(this, "Skirting", Units.len(r.skirting, u)))
        out.addView(Ui.text(this, "Doors count as 1.9 m² and windows as 1.5 m².", 12f, Ui.MUTED))
    }

    private fun export() {
        val all = store.all()
        if (all.isEmpty()) { Ui.toast(this, "Nothing to export yet."); return }
        Ui.sheet(this) { col, close ->
            col.addView(Ui.title(this, "Export ${all.size} measurements"))
            col.addView(Ui.text(this, "Save a spreadsheet file (CSV) that opens in Excel or Google Sheets, or share them as text.", 14f, Ui.MUTED))
            col.addView(Ui.button(this, "Save spreadsheet file", true) {
                close()
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv")
                    .putExtra(Intent.EXTRA_TITLE, "naap-measurements.csv"), 7)
            }, Ui.lp(top = Ui.dpi(this, 14)))
            col.addView(Ui.button(this, "PDF report with photos") {
                close()
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf")
                    .putExtra(Intent.EXTRA_TITLE, "naap-report.pdf"), 8)
            }, Ui.lp(top = Ui.dpi(this, 8)))
            col.addView(Ui.button(this, "Share as text") { close(); share(all.joinToString("\n\n") { text(it) }) }, Ui.lp(top = Ui.dpi(this, 8)))
            col.addView(Ui.text(this, "Backup", 13f, Ui.MUTED).apply { setPadding(0, Ui.dpi(this@SavedActivity, 16), 0, 0) })
            col.addView(Ui.text(this, "Keep a copy of everything, photos included, in your files or Drive. Nothing is uploaded by Naap.", 13f, Ui.MUTED))
            val br = Ui.hbox(this)
            br.addView(Ui.button(this, "Back up") {
                close()
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, "naap-backup.json"), 9)
            }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            br.addView(Ui.button(this, "Restore") {
                close()
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 10)
            }, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dpi(this@SavedActivity, 8) })
            col.addView(br, Ui.lp(top = Ui.dpi(this, 8)))
        }
    }

    private fun csv(): String {
        val q = { v: String -> "\"" + v.replace("\"", "\"\"") + "\"" }
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val sb = StringBuilder("Name,Date,Source,What,Value (m, m², m³ or °),Note\n")
        store.all().forEach { s -> s.parts.forEach { p ->
            sb.append(listOf(q(s.label), q(df.format(Date(s.t))), s.src, q(Units.NAMES[p.k] ?: p.k), String.format(Locale.US, "%.4f", p.v), q(s.note)).joinToString(",")).append('\n')
        } }
        return sb.toString()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null && requestCode in 8..10) {
            try {
                when (requestCode) {
                    8 -> { Report.writePdf(this, uri); Ui.toast(this, "Report saved") }
                    9 -> { Report.writeBackup(this, uri); Ui.toast(this, "Backup saved") }
                    10 -> { val n = Report.readBackup(this, uri); render(); Ui.toast(this, if (n == 0) "Nothing new in that backup" else "Added $n measurements") }
                }
            } catch (e: Exception) { Ui.toast(this, if (requestCode == 10) "That isn't a Naap backup file" else "Could not save the file") }
            return
        }
        if (requestCode == 7 && resultCode == RESULT_OK && uri != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(csv().toByteArray()) }
                Ui.toast(this, "Saved")
            } catch (e: Exception) { Ui.toast(this, "Could not save the file") }
        }
    }
}
