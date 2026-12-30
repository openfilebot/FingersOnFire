package fingersonfire.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.fill

/** Getting in tune: what to do about it, one string on its way, or all of them. */
class TuneScreen {
    sealed interface Wish {
        object Back : Wish; object Tune : Wish; object Move : Wish; object Already : Wish; object Finish : Wish; object Skip : Wish; object Hear : Wish
        class To(val name: kotlin.String) : Wish
        class String(val k: Int) : Wish
    }

    /** A string: its note as it is and as it should be, and how far that is in words. */
    class Peg(val from: String, val to: String, val by: String, val changes: Boolean, val done: Boolean, val on: Boolean)

    /** What can be done about another tuning. [move] says what moving the song would mean, or is null when it cannot be. */
    class Choices(val tune: String, val move: String?, val care: String?, val moveFirst: Boolean)

    class View(
        val title: String, val lead: String, val strings: List<Peg>, val note: String = "", val say: String = "",
        /** 0 waiting, 1 not there yet, 2 right. */
        val mood: Int = 0,
        val cents: Double? = null, val choices: Choices? = null, val canSkip: Boolean = false,
        val tunings: List<String>? = null, val tuning: String = "", val finish: String? = null,
    )

    fun draw(ui: Ui, v: View, colours: Array<FloatArray>): Wish? = ui.within(840f, 725f) { whole(ui, v, colours) }

    private fun whole(ui: Ui, v: View, colours: Array<FloatArray>): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.Back else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Back
        ui.heading("In tune", 150 * u, 36 * u, 26f)
        val mid = ui.width / 2
        val wide = min(ui.width - 72 * u, 1000 * u)
        ui.text(v.title, mid, 96 * u, 40f, Colours.WHITE, align = 0.5f, bold = true, most = wide)
        ui.words(v.lead, mid - min(ui.width(v.lead, 19f), wide) / 2, 152 * u, wide, 19f, Colours.PALE)
        ui.tell("tune title", "${v.title}. ${v.lead}", Box(mid - wide / 2, 96 * u, wide, 90 * u))
        if (v.choices != null) choices(ui, v, v.choices, colours, mid, wide)?.let { wish = it }
        else needle(ui, v, colours, mid)?.let { wish = it }
        ui.settle()
        return wish
    }

    private fun pegs(ui: Ui, v: View, colours: Array<FloatArray>, mid: Float, y: Float, tap: Boolean): Wish? {
        val u = ui.unit
        var wish: Wish? = null
        val w = min(124 * u, (ui.width - 72 * u) / v.strings.size)
        val x0 = mid - v.strings.size * w / 2
        v.strings.forEachIndexed { s, p ->
            val b = Box(x0 + s * w + 6 * u, y, w - 12 * u, 124 * u)
            val t = colours[s].let { c -> FloatArray(3) { Math.pow(c[it].toDouble(), 1 / 2.2).toFloat() } }
            val says = "${if (p.changes) "${p.from} to ${p.to}, ${p.by}" else p.to}${if (p.done) ", in tune" else ""}"
            if (tap) { if (ui.hit("string $s", b, Role.BUTTON, "Only this string: $says")) wish = Wish.String(s) } else ui.tell("string $s", says, b)
            ui.panel(b, if (p.on) t else Colours.GLASS, if (p.on) 0.55f else if (p.changes) 0.85f else 0.5f, Colours.INK, 0.9f, corner = 14f, edge = if (p.on || tap && ui.over(b)) 1f else if (p.changes) 0.6f else 0.2f)
            if (tap) ui.ring("string $s", b, 14f)
            ui.panel(Box(b.x + 16 * u, b.bottom - 14 * u, b.w - 32 * u, 4 * u), t, 1f, corner = 2f)
            // What was is small and what is wanted large: that is the one to remember.
            if (p.changes) { ui.text(p.from, b.x + b.w * 0.23f, b.y + 22 * u, 19f, Colours.DIM, align = 0.5f); ui.panel(Box(b.x + b.w * 0.38f, b.y + 34 * u, b.w * 0.12f, 2.5f * u), Colours.DIM, 0.9f, corner = 1f); ui.text(p.to, b.x + b.w * 0.72f, b.y + 12 * u, 34f, Colours.WHITE, align = 0.5f, bold = true) }
            else ui.text(p.to, b.x + b.w / 2, b.y + 12 * u, 34f, Colours.WHITE, 0.75f, align = 0.5f, bold = true)
            ui.text(if (p.done) "in tune" else p.by, b.x + b.w / 2, b.y + 72 * u, 14f, if (p.done) Colours.GOOD else if (p.changes) Colours.GOLD else Colours.DIM, align = 0.5f, bold = p.done || p.changes, most = b.w - 8 * u)
        }
        return wish
    }

    private fun choices(ui: Ui, v: View, c: Choices, colours: Array<FloatArray>, mid: Float, wide: Float): Wish? {
        val u = ui.unit
        var wish: Wish? = null
        pegs(ui, v, colours, mid, ui.height * 0.29f, false)
        val n = if (c.move != null) 2 else 1
        val w = min(440 * u, (wide - 24 * u) / n)
        val y = ui.height * 0.29f + 170 * u
        var x = mid - (n * w + (n - 1) * 24 * u) / 2
        fun card(id: String, label: String, text: String, warn: Boolean, main: Boolean, to: Wish) {
            val b = Box(x, y, w, 190 * u)
            ui.panel(b, if (main) Colours.WARM else Colours.GLASS, if (main) 0.55f else 0.6f, Colours.INK, 0.9f, corner = 18f, edge = if (main) 0.9f else 0.3f)
            ui.words(text, b.x + 24 * u, b.y + 22 * u, b.w - 48 * u, 17f, if (warn) Colours.GOLD else Colours.PALE)
            if (ui.button(id, label, Box(b.x + 22 * u, b.bottom - 78 * u, b.w - 44 * u, 58 * u), if (main) Ui.Look.MAIN else Ui.Look.PLAIN, size = 20f, says = "$label. $text")) wish = to
            x += w + 24 * u
        }
        card("tune now", c.tune, c.care ?: if (v.strings.any { it.changes }) "String by string. The game says which way, and how far." else "The strings stay as they are.", c.care != null, !c.moveFirst, Wish.Tune)
        if (c.move != null) card("move", "Move the song instead", c.move, false, c.moveFirst, Wish.Move)
        if (ui.button("already", "It is tuned like this already", Box(mid - 160 * u, y + 214 * u, 320 * u, 48 * u), Ui.Look.QUIET, size = 17f)) wish = Wish.Already
        return wish
    }

    private fun needle(ui: Ui, v: View, colours: Array<FloatArray>, mid: Float): Wish? {
        val u = ui.unit
        var wish: Wish? = null
        val top = ui.height * 0.225f
        val c = if (v.mood == 2) Colours.GOOD else if (v.cents == null) Colours.PALE else if (abs(v.cents) < 15) Colours.GOLD else Colours.HOT
        ui.text(v.note, mid, top, 104f, if (v.mood == 2) Colours.GOOD else if (v.cents == null) Colours.DIM else Colours.WHITE, align = 0.5f, bold = true)
        ui.text(v.say, mid, top + 146 * u, 24f, c, align = 0.5f, bold = true, most = ui.width - 72 * u)
        ui.text(v.cents?.takeIf { abs(it) < 95 }?.let { "%+.1f cents".fill(it) } ?: "", mid, top + 182 * u, 16f, Colours.DIM, align = 0.5f)
        ui.tell("tuning", (if (v.note == "-") v.say else "${v.note}. ${v.say}") + (v.cents?.takeIf { abs(it) < 95 }?.let { ", %+.0f cents".fill(it) } ?: ""), Box(mid - 300 * u, top, 600 * u, 200 * u))

        // Near the note a needle; far from it, how much of the way is left.
        val g = Box(mid - 380 * u, top + 220 * u, 760 * u, 56 * u)
        ui.panel(g, Colours.INK, 0.9f, corner = 12f, edge = 0.3f)
        val near = v.cents == null || abs(v.cents) <= 60
        val whole = if (near) 50.0 else 600.0
        for (k in -10..10) ui.panel(Box(mid + k * 36 * u - 1 * u, g.y + (if (k % 5 == 0) 12 else 21) * u, 2 * u, g.h - (if (k % 5 == 0) 24 else 42) * u), if (k == 0) Colours.GOOD else Colours.DIM, if (k == 0) 1f else 0.6f, corner = 0f)
        if (v.cents != null) {
            val x = mid + (v.cents / whole).coerceIn(-1.0, 1.0).toFloat() * 360 * u
            if (!near) ui.panel(Box(min(x, mid), g.y + 24 * u, max(2 * u, abs(x - mid)), g.h - 48 * u), c, 0.5f, corner = 3f)
            ui.panel(Box(x - 5 * u, g.y - 6 * u, 10 * u, g.h + 12 * u), c, 1f, corner = 5f, edge = 0.8f)
        }
        val y = g.bottom + 34 * u
        pegs(ui, v, colours, mid, y, v.finish != null || v.tunings != null)?.let { wish = it }
        val foot = y + 148 * u
        if (v.canSkip) {
            if (ui.button("hear", "Hear the note", Box(mid - 190 * u, foot, 180 * u, 52 * u), size = 17f)) wish = Wish.Hear
            if (ui.button("skip string", "Skip this string", Box(mid + 10 * u, foot, 180 * u, 52 * u), Ui.Look.QUIET, size = 17f)) wish = Wish.Skip
        } else if (v.finish != null) { if (ui.button("finish", v.finish, Box(mid - 110 * u, foot, 220 * u, 58 * u), Ui.Look.MAIN, size = 20f, says = "${v.finish}: near enough")) wish = Wish.Finish }
        v.tunings?.let { all ->
            // As many to a row as fit.
            var x = 0f
            var row = 0
            val gap = 8 * u
            val places = all.map { t -> val w = ui.width(t, 15f) + 30 * u; if (x + w > ui.width - 72 * u) { x = 0f; row++ }; Triple(x, row, w).also { x += w + gap } }
            places.forEachIndexed { k, (px, r, w) ->
                val long = places.filter { it.second == r }.let { l -> l.last().first + l.last().third }
                val b = Box(mid - long / 2 + px, foot + r * 50 * u, w, 42 * u)
                if (ui.button("to ${all[k]}", all[k], b, if (all[k] == v.tuning) Ui.Look.MAIN else Ui.Look.PLAIN, size = 15f, says = "Tune to ${all[k]}${if (all[k] == v.tuning) ", chosen" else ""}")) wish = Wish.To(all[k])
            }
        }
        return wish
    }
}
