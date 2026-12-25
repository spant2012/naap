package np.com.rabbitsolutions.naap

import android.app.Activity
import android.view.ViewGroup
import java.util.Locale

/** Settings sheet, shared by the home screen and the camera screen. */
object Settings {
    fun open(a: Activity, changed: () -> Unit = {}) {
        val store = Store(a)
        Ui.sheet(a) { col, close ->
            col.addView(Ui.title(a, "Settings"))
            col.addView(Ui.text(a, "Units", 13f, Ui.MUTED).apply { setPadding(0, Ui.dpi(a, 8), 0, Ui.dpi(a, 6)) })
            val ur = Ui.hbox(a)
            Units.ALL.forEach { un ->
                ur.addView(Ui.button(a, un, un == store.unit) { store.unit = un; changed(); close(); open(a, changed) },
                    Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dpi(a, 6) })
            }
            col.addView(ur)
            fun toggle(name: String, hint: String, get: () -> Boolean, set: (Boolean) -> Unit) {
                val r = Ui.hbox(a).apply { setPadding(0, Ui.dpi(a, 14), 0, Ui.dpi(a, 4)) }
                val left = Ui.vbox(a)
                left.addView(Ui.text(a, name, 16f, Ui.INK, true)); left.addView(Ui.text(a, hint, 12.5f, Ui.MUTED))
                r.addView(left, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(android.widget.Switch(a).apply { isChecked = get(); setOnCheckedChangeListener { _, v -> set(v); Fx.init(a); changed() } })
                col.addView(r)
            }
            col.addView(Ui.text(a, "Nepali land units next to areas", 13f, Ui.MUTED).apply { setPadding(0, Ui.dpi(a, 14), 0, Ui.dpi(a, 6)) })
            val lr = Ui.hbox(a)
            listOf("off" to "Off", "ropani" to "Ropani", "bigha" to "Bigha").forEach { (k, n) ->
                lr.addView(Ui.button(a, n, store.land == k) { store.land = k; Fx.init(a); changed(); close(); open(a, changed) },
                    Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = Ui.dpi(a, 6) })
            }
            col.addView(lr)
            toggle("Snap to corners", "The ring jumps to a clear corner of a board, door or sheet near it", { store.snap }) { store.snap = it }
            toggle("Sounds", "A soft tick when a point is set", { store.sound }) { store.sound = it }
            toggle("Vibration", "A small buzz on taps and when the aim is steady", { store.haptic }) { store.haptic = it }
            toggle("Use depth", "Better on plain walls. Turn off if points jump.", { store.depth }) { store.depth = it }
            val c = store.cal
            col.addView(Ui.row(a, "Accuracy correction", if (c == 1f) "None" else String.format(Locale.US, "%+.1f%%", (c - 1) * 100), Ui.INK))
            if (c != 1f) col.addView(Ui.button(a, "Remove correction") { store.cal = 1f; changed(); close(); Ui.toast(a, "Correction removed") }, Ui.lp(top = Ui.dpi(a, 4)))
            col.addView(Ui.button(a, "Show the tour again") { close(); Onboarding.show(a) {} }, Ui.lp(top = Ui.dpi(a, 10)))
            col.addView(Ui.text(a, "Naap ${BuildConfig.VERSION_NAME}. Your measurements and photos stay on this phone.", 12f, Ui.MUTED).apply { setPadding(0, Ui.dpi(a, 16), 0, 0) })
        }
    }
}
