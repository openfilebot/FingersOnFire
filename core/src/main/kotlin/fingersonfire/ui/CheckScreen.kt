package fingersonfire.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.fill

/** The neck with its open strings, the one to play now lit, and how far it is from its note. */
class CheckScreen {
    enum class Wish { BACK, HEAR }

    /** [now] is the string asked for; those before it are in tune, and at [notes].size all are. [mood]: 0 waiting, 1 not there yet, 2 right. */
    class View(val title: String, val lead: String, val notes: List<String>, val names: List<String>, val now: Int, val say: String, val mood: Int, val cents: Double?)

    fun draw(ui: Ui, v: View, colours: Array<FloatArray>, lowBelow: Boolean = false, leftHanded: Boolean = false): Wish? = ui.within(840f, 725f) { whole(ui, v, colours, lowBelow, leftHanded) }

    private fun whole(ui: Ui, v: View, colours: Array<FloatArray>, lowBelow: Boolean, leftHanded: Boolean): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.BACK else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.BACK
        ui.heading("Check your strings", 150 * u, 36 * u, 26f)
        val mid = ui.width / 2
        val wide = min(ui.width - 72 * u, 1000 * u)
        ui.text(v.title, mid, 88 * u, 40f, Colours.WHITE, align = 0.5f, bold = true, most = wide)
        ui.text(v.lead, mid, 144 * u, 19f, Colours.PALE, align = 0.5f, most = wide)
        ui.tell("check title", "${v.title}. ${v.lead}", Box(mid - wide / 2, 88 * u, wide, 80 * u))

        val neck = Box(mid - wide / 2, 184 * u, wide, 270 * u)
        neck(ui, neck, v, colours, lowBelow, leftHanded)

        val c = if (v.mood == 2) Colours.GOOD else if (v.cents == null) Colours.PALE else if (abs(v.cents) < 15) Colours.GOLD else Colours.HOT
        ui.text(v.say, mid, neck.bottom + 22 * u, 26f, c, align = 0.5f, bold = true, most = wide)
        ui.text(v.cents?.takeIf { abs(it) < 95 }?.let { "%+.1f cents".fill(it) } ?: "", mid, neck.bottom + 60 * u, 16f, Colours.DIM, align = 0.5f)
        ui.tell("tuning", v.say + (v.cents?.takeIf { abs(it) < 95 }?.let { ", %+.0f cents".fill(it) } ?: ""), Box(mid - wide / 2, neck.bottom + 22 * u, wide, 60 * u))
        gauge(ui, Box(mid - 380 * u, neck.bottom + 90 * u, 760 * u, 56 * u), v.cents, c)
        if (v.now < v.notes.size && ui.button("hear", "Hear the note", Box(mid - 110 * u, neck.bottom + 180 * u, 220 * u, 52 * u), size = 17f)) wish = Wish.HEAR
        ui.settle()
        return wish
    }

    /** Frets across and strings one above the other, lying as the player has the neck on the road. */
    private fun neck(ui: Ui, b: Box, v: View, colours: Array<FloatArray>, lowBelow: Boolean, leftHanded: Boolean) {
        val u = ui.unit
        val n = v.notes.size
        ui.panel(b, floatArrayOf(.10f, .055f, .05f), 1f, floatArrayOf(.055f, .03f, .035f), 1f, corner = 14f, edge = 0.35f)
        /** A place [a] units along from the head, for something [w] wide. */
        fun x(a: Float, w: Float = 0f) = if (leftHanded) b.right - a - w else b.x + a
        val nut = 96 * u
        val end = b.w - 110 * u
        val frets = 5
        val gap = (end - nut) / frets
        for (f in 0..frets) {
            val w = (if (f == 0) 10 else 2) * u
            ui.panel(Box(x(nut + f * gap - w / 2, w), b.y + 8 * u, w, b.h - 16 * u), if (f == 0) Colours.WHITE else Colours.DIM, if (f == 0) 0.9f else 0.45f, corner = 2f)
        }
        for (f in listOf(3, 5)) ui.panel(Box(x(nut + (f - 0.5f) * gap - 9 * u, 18 * u), b.y + b.h / 2 - 9 * u, 18 * u, 18 * u), Colours.DIM, 0.35f, corner = 9f)
        val row = (b.h - 24 * u) / n
        for (s in 0 until n) {
            val y = b.y + 12 * u + row * ((if (lowBelow) n - 1 - s else s) + 0.5f)
            val on = s == v.now
            val done = s < v.now
            val t = colours[s].let { c -> FloatArray(3) { Math.pow(c[it].toDouble(), 1 / 2.2).toFloat() } }
            if (on) ui.panel(Box(b.x + 6 * u, y - row / 2 + 2 * u, b.w - 12 * u, row - 4 * u), t, 0.28f, corner = 8f, edge = 0.9f)
            val thick = max(2f, 7f - s * 0.9f) * u
            ui.panel(Box(x(nut, end - nut), y - thick / 2, end - nut, thick), t, if (on) 1f else if (done) 0.9f else 0.4f, corner = 2f)
            ui.text(v.notes[s], x(46 * u), y - 17 * u, 27f, if (on || done) Colours.WHITE else Colours.DIM, align = 0.5f, bold = true)
            // An open string: nothing is pressed, so the ring stands before the nut.
            if (on) ui.panel(Box(x(nut - 30 * u, 20 * u), y - 10 * u, 20 * u, 20 * u), Colours.WHITE, 0.15f, corner = 10f, edge = 1.6f)
            ui.text(if (done) "in tune" else if (on) "play" else "", x(end + 55 * u), y - 11 * u, 16f, if (done) Colours.GOOD else Colours.GOLD, align = 0.5f, bold = true)
            ui.tell("string $s", "${v.names[s]} string, ${if (done) "in tune" else if (on) "play it now" else "waiting"}", Box(b.x, y - row / 2, b.w, row))
        }
    }
}

/** Near the note a needle; far from it, how much of the way is left. */
internal fun gauge(ui: Ui, g: Box, cents: Double?, colour: FloatArray) {
    val u = ui.unit
    val mid = g.x + g.w / 2
    ui.panel(g, Colours.INK, 0.9f, corner = 12f, edge = 0.3f)
    val near = cents == null || abs(cents) <= 60
    val whole = if (near) 50.0 else 600.0
    for (k in -10..10) ui.panel(Box(mid + k * 36 * u - 1 * u, g.y + (if (k % 5 == 0) 12 else 21) * u, 2 * u, g.h - (if (k % 5 == 0) 24 else 42) * u), if (k == 0) Colours.GOOD else Colours.DIM, if (k == 0) 1f else 0.6f, corner = 0f)
    if (cents != null) {
        val x = mid + (cents / whole).coerceIn(-1.0, 1.0).toFloat() * 360 * u
        if (!near) ui.panel(Box(min(x, mid), g.y + 24 * u, max(2 * u, abs(x - mid)), g.h - 48 * u), colour, 0.5f, corner = 3f)
        ui.panel(Box(x - 5 * u, g.y - 6 * u, 10 * u, g.h + 12 * u), colour, 1f, corner = 5f, edge = 0.8f)
    }
}
