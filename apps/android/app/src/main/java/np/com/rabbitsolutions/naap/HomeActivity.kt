package np.com.rabbitsolutions.naap

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.sin

/** The first screen: an animated tape, the tools, and what you measured lately. */
class HomeActivity : Activity() {
    private lateinit var store: Store
    private lateinit var recent: LinearLayout
    private lateinit var recentTitle: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this); Fx.init(this)
        window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG
        val col = Ui.vbox(this, 0)
        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG); isVerticalScrollBarEnabled = false; addView(col) }

        // header
        val head = Ui.hbox(this).apply { setPadding(Ui.dpi(this@HomeActivity, 22), Ui.dpi(this@HomeActivity, 20), Ui.dpi(this@HomeActivity, 14), 0) }
        val brand = Ui.vbox(this)
        brand.addView(Ui.text(this, "Naap", 30f, Ui.INK, true).apply { letterSpacing = -0.02f })
        brand.addView(Ui.text(this, "नाप · measure anything", 13.5f, Ui.MUTED))
        head.addView(brand, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Ui.text(this, "⚙", 22f, Ui.INK).apply {
            gravity = Gravity.CENTER; background = Ui.round(this@HomeActivity, Ui.CARD, 16f); contentDescription = "Settings"
            Ui.pressable(this); setOnClickListener { Fx.tap(it); Settings.open(this@HomeActivity) }
        }, LinearLayout.LayoutParams(Ui.dpi(this, 48), Ui.dpi(this, 48)))
        col.addView(head)

        // hero
        val hero = FrameLayout(this).apply { background = Ui.round(this@HomeActivity, Color.parseColor("#101114"), 28f) }
        hero.addView(TapeHero(this), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dpi(this, 150)))
        val heroText = Ui.vbox(this, 20).apply { gravity = Gravity.BOTTOM }
        heroText.addView(Ui.text(this, "Point. Tap. Measured.", 22f, Ui.INK, true))
        heroText.addView(Ui.text(this, "Live AR tape for lengths, rooms and heights. No depth sensor needed.", 13.5f, Ui.MUTED))
        val cta = Ui.button(this, "Start measuring", true) { open(MainActivity.Mode.LENGTH) }
        heroText.addView(cta, Ui.lp(top = Ui.dpi(this, 14)))
        hero.addView(heroText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dpi(this@HomeActivity, 120) })
        col.addView(hero, Ui.lp(top = Ui.dpi(this, 18)).apply { marginStart = Ui.dpi(this@HomeActivity, 16); marginEnd = Ui.dpi(this@HomeActivity, 16) })

        // tools
        col.addView(section("Tools"))
        val grid = GridLayout(this).apply { columnCount = 3; setPadding(Ui.dpi(this@HomeActivity, 11), 0, Ui.dpi(this@HomeActivity, 11), 0) }
        fun tile(kind: String, name: String, hint: String, go: () -> Unit) {
            val t = Ui.vbox(this, 12).apply {
                background = Ui.round(this@HomeActivity, Ui.CARD, 22f)
                addView(ToolIcon(this@HomeActivity, kind), LinearLayout.LayoutParams(Ui.dpi(this@HomeActivity, 38), Ui.dpi(this@HomeActivity, 38)))
                addView(Ui.text(this@HomeActivity, name, 14.5f, Ui.INK, true).apply { setPadding(0, Ui.dpi(this@HomeActivity, 10), 0, 0) })
                addView(Ui.text(this@HomeActivity, hint, 11.5f, Ui.MUTED).apply { maxLines = 2 })
                Ui.pressable(this); setOnClickListener { Fx.tap(it); go() }
            }
            grid.addView(t, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; height = Ui.dpi(this@HomeActivity, 128)
                setMargins(Ui.dpi(this@HomeActivity, 5), Ui.dpi(this@HomeActivity, 5), Ui.dpi(this@HomeActivity, 5), Ui.dpi(this@HomeActivity, 5))
            })
        }
        tile("len", "Length", "Point to point, with angles") { open(MainActivity.Mode.LENGTH) }
        tile("area", "Area", "Any shape on a surface") { open(MainActivity.Mode.AREA) }
        tile("h", "Height", "Doors, people, furniture") { open(MainActivity.Mode.HEIGHT) }
        tile("room", "Room", "Floor, walls, volume") { open(MainActivity.Mode.ROOM) }
        tile("board", "Board", "Frames and squareness") { open(MainActivity.Mode.BOARD) }
        tile("photo", "Photo", "Measure a picture with A4") { go(PhotoActivity::class.java) }
        tile("level", "Level", "Is it flat?") { go(LevelActivity::class.java) }
        tile("check", "Accuracy", "Check with an A4 sheet") { startActivity(Intent(this, MainActivity::class.java).putExtra("testA4", true)) }
        tile("saved", "Saved", "Your measurements") { go(SavedActivity::class.java) }
        col.addView(grid)

        // recent
        recentTitle = section("Recent")
        col.addView(recentTitle)
        recent = Ui.hbox(this).apply { setPadding(Ui.dpi(this@HomeActivity, 16), 0, Ui.dpi(this@HomeActivity, 16), 0) }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(recent) })

        col.addView(Ui.text(this, "Naap ${BuildConfig.VERSION_NAME} · works offline · nothing leaves your phone", 11.5f, Ui.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dpi(this@HomeActivity, 26), 0, Ui.dpi(this@HomeActivity, 30))
        })
        setContentView(scroll)

        // entrance animation
        for (i in 0 until col.childCount) col.getChildAt(i).apply {
            alpha = 0f; translationY = Ui.dp(this@HomeActivity, 18f)
            animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(420).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
        if (!store.onboarded) col.post { Onboarding.show(this) { store.onboarded = true } }
    }

    override fun onResume() { super.onResume(); Fx.init(this); renderRecent() }

    private fun section(t: String) = Ui.text(this, t, 13f, Ui.MUTED, true).apply {
        letterSpacing = 0.08f; text = t.uppercase(Locale.US)
        setPadding(Ui.dpi(this@HomeActivity, 22), Ui.dpi(this@HomeActivity, 26), 0, Ui.dpi(this@HomeActivity, 10))
    }

    private fun open(m: MainActivity.Mode) = startActivity(Intent(this, MainActivity::class.java).putExtra("mode", m.name))
    private fun go(c: Class<*>) = startActivity(Intent(this, c))

    private fun renderRecent() {
        recent.removeAllViews()
        val items = store.all().take(10)
        recentTitle.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        val u = store.unit
        items.forEach { s ->
            val card = Ui.vbox(this, 0).apply {
                background = Ui.round(this@HomeActivity, Ui.CARD, 20f); clipToOutline = true
                val f = store.thumb(s.id)
                val img = ImageView(this@HomeActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    if (f.exists()) setImageBitmap(BitmapFactory.decodeFile(f.path)) else setBackgroundColor(Ui.CARD2)
                }
                addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dpi(this@HomeActivity, 96)))
                val tx = Ui.vbox(this@HomeActivity, 12)
                tx.addView(Ui.text(this@HomeActivity, s.label, 13.5f, Ui.INK, true).apply { maxLines = 1 })
                val main = s.parts.firstOrNull { it.k in listOf("total", "area", "floor", "h", "len", "w") } ?: s.parts.firstOrNull()
                if (main != null) tx.addView(Ui.text(this@HomeActivity, Units.part(main, u), 15f, Ui.GOLD, true))
                tx.addView(Ui.text(this@HomeActivity, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(s.t)), 11f, Ui.MUTED))
                addView(tx)
                Ui.pressable(this); setOnClickListener { startActivity(Intent(this@HomeActivity, SavedActivity::class.java).putExtra("open", s.id)) }
            }
            recent.addView(card, LinearLayout.LayoutParams(Ui.dpi(this, 150), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = Ui.dpi(this@HomeActivity, 10) })
        }
    }
}

/** A gold tape that slowly draws itself out, with ticks and numbers. */
class TapeHero(c: Context) : View(c) {
    private val dp = resources.displayMetrics.density
    private val start = SystemClock.uptimeMillis()
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 20, 16, 8); strokeWidth = 1.4f * dp }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 20, 16, 8); textSize = 10 * dp; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val caseP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        val w = width.toFloat(); val h = height.toFloat()
        glow.shader = android.graphics.RadialGradient(w * 0.25f, h * 0.55f, w * 0.7f, Color.argb(60, 255, 210, 63), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, glow)
        val ext = 0.55f + 0.38f * (1 - 1 / (1 + t * 0.9f)) + 0.02f * sin(t * 1.3f)
        val cx = 26 * dp; val y = h * 0.52f; val th = 30 * dp
        val end = cx + (w - cx - 20 * dp) * ext
        body.shader = LinearGradient(0f, y - th / 2, 0f, y + th / 2, intArrayOf(Color.parseColor("#FFE58A"), Ui.GOLD, Ui.GOLD_DEEP), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(cx, y - th / 2, end, y + th / 2), 4 * dp, 4 * dp, body)
        val px = 7 * dp
        var i = 0; var x = cx + 40 * dp
        while (x < end - 2 * dp) {
            val len = if (i % 10 == 0) th * 0.55f else if (i % 5 == 0) th * 0.38f else th * 0.22f
            c.drawLine(x, y - th / 2, x, y - th / 2 + len, tick)
            if (i % 10 == 0 && i > 0) c.drawText("${i / 10}", x + 2 * dp, y + th / 2 - 4 * dp, num)
            x += px; i++
        }
        // the hook at the end
        c.drawRect(end - 2 * dp, y - th / 2 - 4 * dp, end + 3 * dp, y + th / 2 + 4 * dp, tick)
        // the case
        caseP.shader = LinearGradient(0f, y - 44 * dp, 0f, y + 44 * dp, Color.parseColor("#2A2C32"), Color.parseColor("#141518"), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(cx - 40 * dp, y - 42 * dp, cx + 46 * dp, y + 42 * dp), 22 * dp, 22 * dp, caseP)
        c.drawCircle(cx + 3 * dp, y, 16 * dp, body)
        postInvalidateOnAnimation()
    }
}

/** Simple line icons for the tool tiles, drawn in gold. */
class ToolIcon(c: Context, private val kind: String) : View(c) {
    private val dp = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GOLD; style = Paint.Style.STROKE; strokeWidth = 2.2f * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GOLD }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(34, 255, 210, 63) }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat(); val m = s * 0.24f; val a = m; val b = s - m
        c.drawRoundRect(RectF(0f, 0f, s, s), s * 0.3f, s * 0.3f, bg)
        when (kind) {
            "len" -> { c.drawLine(a, b, b, a, p); c.drawCircle(a, b, 2.6f * dp, f); c.drawCircle(b, a, 2.6f * dp, f) }
            "area" -> { val path = android.graphics.Path().apply { moveTo(a, a + 3 * dp); lineTo(b, a); lineTo(b - 2 * dp, b); lineTo(a + 3 * dp, b - 3 * dp); close() }; c.drawPath(path, p) }
            "h" -> { c.drawLine(s / 2, a, s / 2, b, p); c.drawLine(a + 3 * dp, a, b - 3 * dp, a, p); c.drawLine(a + 3 * dp, b, b - 3 * dp, b, p) }
            "room" -> { val path = android.graphics.Path().apply { moveTo(a, b); lineTo(a, a + 6 * dp); lineTo(s / 2, a - 1 * dp); lineTo(b, a + 6 * dp); lineTo(b, b); close() }; c.drawPath(path, p) }
            "board" -> { c.drawRect(a, a + 2 * dp, b, b - 2 * dp, p); c.drawLine(a, b - 2 * dp, b, a + 2 * dp, p) }
            "photo" -> { c.drawRoundRect(RectF(a - 2 * dp, a + 2 * dp, b + 2 * dp, b), 4 * dp, 4 * dp, p); c.drawCircle(s / 2, s / 2 + 2 * dp, 5 * dp, p) }
            "level" -> { c.drawRoundRect(RectF(a - 3 * dp, s / 2 - 6 * dp, b + 3 * dp, s / 2 + 6 * dp), 6 * dp, 6 * dp, p); c.drawCircle(s / 2, s / 2, 3.2f * dp, f) }
            "check" -> { c.drawRect(a + 1 * dp, a - 1 * dp, b - 1 * dp, b + 1 * dp, p); c.drawLine(a + 5 * dp, s / 2 + 1 * dp, s / 2 - 1 * dp, b - 5 * dp, p); c.drawLine(s / 2 - 1 * dp, b - 5 * dp, b - 4 * dp, a + 5 * dp, p) }
            else -> { for (k in 0..2) { val y = a + 3 * dp + k * (b - a - 6 * dp) / 2; c.drawLine(a, y, b, y, p) } }
        }
    }
}

/** A short first-run tour. */
object Onboarding {
    fun show(a: Activity, done: () -> Unit) {
        val pages = listOf(
            Triple("len", "Measure with the camera", "Move your phone slowly for a moment, aim the ring at a surface and tap + on each end."),
            Triple("check", "Exact on your phone", "Wait for the gold ring. Run Accuracy once with an A4 sheet and Naap corrects every reading."),
            Triple("photo", "Photos and the level", "Measure a wall from a photo with an A4 sheet in it, or check if a shelf is flat."),
        )
        var i = 0
        Ui.sheet(a) { col, close ->
            val icon = FrameLayout(a)
            val title = Ui.title(a, ""); val body = Ui.text(a, "", 15f, Ui.MUTED)
            val dots = Ui.hbox(a)
            val next = Ui.button(a, "Next", true) {}
            fun render() {
                icon.removeAllViews(); icon.addView(ToolIcon(a, pages[i].first), FrameLayout.LayoutParams(Ui.dpi(a, 64), Ui.dpi(a, 64)))
                title.text = pages[i].second; body.text = pages[i].third
                dots.removeAllViews()
                pages.indices.forEach { k ->
                    dots.addView(View(a).apply { background = Ui.round(a, if (k == i) Ui.GOLD else Ui.LINE, 4f, null) },
                        LinearLayout.LayoutParams(Ui.dpi(a, if (k == i) 22 else 8), Ui.dpi(a, 8)).apply { marginEnd = Ui.dpi(a, 6) })
                }
                next.text = if (i == pages.size - 1) "Start" else "Next"
                listOf(title, body).forEach { it.alpha = 0f; it.animate().alpha(1f).setDuration(300).start() }
            }
            col.addView(icon, Ui.lp(top = Ui.dpi(a, 4)))
            col.addView(title, Ui.lp(top = Ui.dpi(a, 16)))
            col.addView(body)
            col.addView(dots, Ui.lp(top = Ui.dpi(a, 18)))
            next.setOnClickListener { Fx.tap(it); if (i < pages.size - 1) { i++; render() } else { done(); close() } }
            col.addView(next, Ui.lp(top = Ui.dpi(a, 18)))
            render()
        }.setOnDismissListener { done() }
    }
}
