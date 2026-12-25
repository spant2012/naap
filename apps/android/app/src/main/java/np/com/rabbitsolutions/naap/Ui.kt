package np.com.rabbitsolutions.naap

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Shared look: dark glass, warm gold, generous spacing. Views are built in code. */
object Ui {
    val GOLD = Color.parseColor("#FFD23F")
    val GOLD_DEEP = Color.parseColor("#E0A82E")
    val BG = Color.parseColor("#08090B")
    val CARD = Color.parseColor("#15161A")
    val CARD2 = Color.parseColor("#1D1F24")
    val LINE = Color.parseColor("#2A2C32")
    val INK = Color.parseColor("#F4F2EC")
    val MUTED = Color.parseColor("#9A988F")
    val GOOD = Color.parseColor("#7BD88F")
    val WARN = Color.parseColor("#FFB454")

    fun dp(c: Context, v: Float) = (v * c.resources.displayMetrics.density)
    fun dpi(c: Context, v: Int) = dp(c, v.toFloat()).toInt()

    fun round(c: Context, color: Int, r: Float = 18f, stroke: Int? = LINE): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = dp(c, r)
            if (stroke != null) setStroke(dpi(c, 1), stroke)
        }

    fun gold(c: Context, r: Float = 18f) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#FFE58A"), GOLD, GOLD_DEEP)
    ).apply { cornerRadius = dp(c, r) }

    fun text(c: Context, s: CharSequence, size: Float = 15f, color: Int = INK, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        setLineSpacing(0f, 1.15f)
    }

    fun button(c: Context, label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(c).apply {
        text = label; textSize = 15f; gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(if (primary) Color.parseColor("#141210") else INK)
        background = if (primary) gold(c, 16f) else round(c, CARD2, 16f)
        setPadding(dpi(c, 18), dpi(c, 14), dpi(c, 18), dpi(c, 14))
        isClickable = true; isFocusable = true
        pressable(this)
        setOnClickListener { Fx.tap(this); onClick() }
    }

    /** Gentle shrink while pressed, spring back on release. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun pressable(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
            }
            false
        }
    }

    fun vbox(c: Context, pad: Int = 0) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dpi(c, pad), dpi(c, pad), dpi(c, pad), dpi(c, pad))
    }

    fun hbox(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top }

    fun field(c: Context, hint: String, value: String = "", number: Boolean = false) = EditText(c).apply {
        this.hint = hint; setText(value); setTextColor(INK); setHintTextColor(MUTED); textSize = 16f
        background = round(c, CARD2, 14f)
        setPadding(dpi(c, 14), dpi(c, 12), dpi(c, 14), dpi(c, 12))
        if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        setSingleLine()
    }

    /** A rounded bottom sheet. [build] fills the column and gets a function that closes the sheet. */
    fun sheet(a: Activity, build: (LinearLayout, () -> Unit) -> Unit): Dialog {
        val d = Dialog(a)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = vbox(a, 22)
        val scroll = ScrollView(a).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111215"))
                val r = dp(a, 26f); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dpi(a, 1), LINE)
            }
            addView(col)
        }
        val handle = View(a).apply { background = round(a, Color.parseColor("#3A3C42"), 3f, null) }
        col.addView(handle, LinearLayout.LayoutParams(dpi(a, 40), dpi(a, 5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dpi(a, 14) })
        build(col) { d.dismiss() }
        d.setContentView(scroll)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setWindowAnimations(R.style.SheetAnim)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setDimAmount(0.55f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
        return d
    }

    fun title(c: Context, s: String) = text(c, s, 21f, INK, true).apply { setPadding(0, 0, 0, dpi(c, 6)) }

    fun row(c: Context, label: String, value: String, valueColor: Int = GOLD) = hbox(c).apply {
        setPadding(0, dpi(c, 9), 0, dpi(c, 9))
        addView(text(c, label, 15f, MUTED), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(text(c, value, 16f, valueColor, true))
    }

    fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()

    /** A screen root with a title bar and a back arrow. */
    fun screen(a: Activity, titleText: String): Pair<FrameLayout, LinearLayout> {
        a.window.statusBarColor = BG; a.window.navigationBarColor = BG
        val root = FrameLayout(a).apply { setBackgroundColor(BG) }
        val col = vbox(a, 0)
        val bar = hbox(a).apply { setPadding(dpi(a, 12), dpi(a, 14), dpi(a, 16), dpi(a, 6)) }
        bar.addView(text(a, "‹", 30f, INK).apply {
            gravity = Gravity.CENTER; setOnClickListener { a.finish() }; contentDescription = "Back"
        }, LinearLayout.LayoutParams(dpi(a, 44), dpi(a, 44)))
        bar.addView(text(a, titleText, 20f, INK, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(bar)
        root.addView(col)
        return root to col
    }
}
