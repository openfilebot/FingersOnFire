package fingersonfire.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.Lanes
import fingersonfire.chart.fill
import fingersonfire.explore.Fit
import fingersonfire.explore.Harmony
import fingersonfire.practice.Advice

/** What is asked for while a song is on. */
sealed interface Turn {
    object Pause : Turn
    object Leave : Turn
    object Skip : Turn
    object Again : Turn
    class Speed(val to: Double) : Turn
    class Waiting(val on: Boolean) : Turn
    class Climb(val on: Boolean) : Turn
    class Fading(val on: Boolean) : Turn
    class Follow(val advice: Advice) : Turn
    /** From practising to exploring at the same place, or back. */
    object Swap : Turn
    object WholeSong : Turn
    /** The last pass again, with the song. */
    object HearBack : Turn
    /** The panel with the levels, open or shut. */
    object Sound : Turn
    /** The level of one sound, by its place in the panel. */
    class Level(val k: Int, val to: Float) : Turn
    class Click(val on: Boolean) : Turn
    /** The song chart: a loop between two shares of the song, or a jump. [done] once let go. */
    class Loop(val from: Float, val to: Float, val done: Boolean) : Turn
    class Jump(val to: Float) : Turn
    /** To the piece before or after. */
    class Piece(val by: Int) : Turn
    /** One note back or on, while exploring. */
    class Step(val by: Int) : Turn
    object Elsewhere : Turn
    object Neck : Turn
    object Instrument : Turn
    object NextPlace : Turn
    /** Goes round the piece that is playing, or stops going round. */
    object Round : Turn
}

/** One sound that can be made louder or softer. [note] says why not, if not. */
class Level(val name: String, val at: Float, val most: Float, val note: String? = null)

/** The card about a note while exploring: what it is, where and how. */
class About(val title: String, val where: String, val how: List<String>)

/** How practice stands, for the bar along the foot of the screen. */
class Standing(
    val piece: String, val playing: Boolean, val speed: Double, val waiting: Boolean = false, val climbing: Boolean = false, val fading: Boolean = false,
    /** Share of notes hit in the last passes, newest last, each with its speed. */
    val passes: List<Pair<Double, Double>> = emptyList(), val advice: Advice? = null, val news: String? = null, val held: String? = null,
    val whole: Boolean = false, val exploring: Boolean = false, val chord: String = "", val next: String = "", val key: String = "", val played: String = "",
    val about: About? = null, val levels: List<Level>? = null, val click: Boolean = false, val canHearBack: Boolean = false, val hearing: Boolean = false,
    /** Other fingerings: how many there are and which is on, "" for the chart's own. */
    val places: Int = 0, val place: String = "", val instrument: String? = null, val again: String? = null, val neck: Boolean = false, val looping: Boolean = false, val time: String = "",
)

/** The controls over the highway while practising or exploring. They keep to the edges: the notes own the middle. */
class PlayBar {
    private class Item(val wide: Float, val draw: (Box) -> Unit)

    /** [shown] from 0 to 1: the bar slides away while playing, because it covers the nearest frets. [chart] is the song chart. */
    fun draw(ui: Ui, s: Standing, shown: Float = 1f, chart: Box? = null): Turn? {
        val u = ui.unit
        var turn: Turn? = null
        if (ui.back) turn = Turn.Leave
        if (chart != null) {
            ui.drag("chart", chart, "Song chart. Drag to loop a stretch", s.time)?.let { d -> if (d.far * chart.w > 10 * u) turn = Turn.Loop(min(d.from, d.to), max(d.from, d.to), d.done) else if (d.done) turn = Turn.Jump(d.to) }
            ui.nudge("chart").let { if (it != 0) turn = Turn.Piece(it) }
        }

        // Only the sound panel needs the sliding bar's top when its controls are hidden.
        val visible = shown > 0.01f
        if (!visible && s.levels == null) return beside(ui, s, ui.height) ?: turn

        // ---- the bar: one row, or two in a narrow window or with large text
        val h = 50 * u
        val items = ArrayList<Item>()
        fun button(id: String, label: String, wide: Float, look: Ui.Look, to: Turn, says: String = label) { items += Item(wide) { b -> if (ui.button(id, label, b, look, size = 16f, says = says)) turn = to } }
        fun tick(id: String, label: String, on: Boolean, wide: Float, to: Turn) { items += Item(wide) { b ->
            if (ui.hit(id, b, Role.SWITCH, label, if (on) "on" else "off")) turn = to
            ui.panel(b, if (on) Colours.WARM else Colours.GLASS, if (on) 0.75f else 0.55f, corner = 10f, edge = if (ui.over(b)) 0.9f else 0.3f)
            ui.ring(id, b)
            ui.text(label, b.x + b.w / 2, b.y + b.h / 2 - 11 * u, 15f, Colours.WHITE, if (on) 1f else 0.75f, 0.5f, bold = on, most = b.w - 10 * u)
        } }
        button("leave", "Done", 78f, Ui.Look.QUIET, Turn.Leave)
        button("pause", if (s.playing) "Pause" else "Play", 92f, Ui.Look.MAIN, Turn.Pause)
        items += Item(214f) { b ->
            val v = ui.slider("speed", "Speed", Box(b.x, b.y - 4 * u, b.w, b.h + 8 * u), s.speed.toFloat(), 0.25f, 1.5f, 0.05f, "${(s.speed * 100 + 0.5).toInt()} %")
            if (abs(v - s.speed) > 0.01) turn = Turn.Speed(v.toDouble())
        }
        if (s.exploring) {
            if (!s.playing) { button("back note", "< Note", 84f, Ui.Look.PLAIN, Turn.Step(-1), "One note back"); button("next note", "Note >", 84f, Ui.Look.PLAIN, Turn.Step(1), "One note on") }
            tick("loop", "Loop", s.looping, 74f, Turn.Round)
            tick("neck", "Neck", s.neck, 74f, Turn.Neck)
            if (s.instrument != null) button("instrument", s.instrument, 96f, Ui.Look.PLAIN, Turn.Instrument, "Instrument: ${s.instrument}. Press for the next")
        } else {
            tick("wait", "Wait for me", s.waiting, 118f, Turn.Waiting(!s.waiting))
            if (!s.whole) { tick("climb", "Speed up", s.climbing, 100f, Turn.Climb(!s.climbing)); tick("fade", "From memory", s.fading, 124f, Turn.Fading(!s.fading)) }
        }
        tick("sound", "Sound", s.levels != null, 84f, Turn.Sound)
        button("swap", if (s.exploring) "Practise this" else "Explore this", 132f, if (s.exploring) Ui.Look.MAIN else Ui.Look.PLAIN, Turn.Swap)
        val room = ui.width - 72 * u
        val rows = ArrayList<ArrayList<Item>>().also { it += ArrayList<Item>() }
        var used = 0f
        for (i in items) { val w = (i.wide + 8) * u; if (used + w > room && rows.last().isNotEmpty()) { rows += ArrayList<Item>(); used = 0f }; rows.last() += i; used += w }
        val high = rows.size * (h + 8 * u) + 16 * u
        val top = ui.height - (high + 14 * u) * shown
        if (visible) {
            ui.panel(Box(24 * u, top, ui.width - 48 * u, high), Colours.INK, 0.86f, corner = 16f, edge = 0.35f)
            rows.forEachIndexed { r, row ->
                // What is left of a row lies before its last thing, which so keeps to the edge.
                val left = room - row.sumOf { (it.wide + 8.0) * u }.toFloat()
                var x = 36 * u
                row.forEachIndexed { k, i -> if (k == row.size - 1 && r == rows.size - 1 && row.size > 1) x += left; i.draw(Box(x, top + 12 * u + r * (h + 8 * u), i.wide * u, h)); x += (i.wide + 8) * u }
            }
        }

        return beside(ui, s, top) ?: turn
    }

    private fun beside(ui: Ui, s: Standing, top: Float): Turn? {
        val u = ui.unit
        var turn: Turn? = null
        if (s.levels != null) sound(ui, s, top)?.let { turn = it }
        else if (s.passes.isNotEmpty() && !s.exploring) {
            val some = s.passes.takeLast(12)
            val wide = min(210 * u, ui.width * SIDE - 24 * u)
            val b = Box(ui.width - 24 * u - wide, ui.height * 0.30f + 130 * u, wide, if (s.canHearBack) 166 * u else 118 * u)
            ui.panel(b, Colours.INK, 0.74f, corner = 12f, edge = 0.25f)
            ui.text(s.piece, b.x + 14 * u, b.y + 8 * u, 15f, Colours.WHITE, bold = true)
            val w = (b.w - 28 * u) / 12
            val foot = b.y + 104 * u
            some.forEachIndexed { k, (clean, speed) -> val t = 60 * u * clean.toFloat(); val c = if (clean >= 0.9) (if (speed >= 0.995) Colours.GOLD else Colours.GOOD) else if (clean < 0.7) Colours.BAD else Colours.COOL; ui.panel(Box(b.x + 14 * u + k * w, foot - t, w - 3 * u, max(2 * u, t)), c, 0.95f, c, 0.45f, corner = 3f) }
            ui.panel(Box(b.x + 14 * u, foot - 54 * u, b.w - 28 * u, 1.2f * u), Colours.PALE, 0.35f, corner = 0f)
            ui.tell("passes", "Last pass ${(some.last().first * 100).toInt()} percent at ${(some.last().second * 100).toInt()} percent speed", b)
            if (s.canHearBack && ui.button("hear back", if (s.hearing) "Stop" else "Hear that back", Box(b.x + 12 * u, foot + 14 * u, b.w - 24 * u, 40 * u), size = 15f, says = "Hear your last pass with the song")) turn = Turn.HearBack
        }

        // Whatever the size of the window or the text, what lies beside the road stays beside it.
        val card = Box(24 * u, ui.height * 0.30f + (if (s.exploring) -40 else if (s.whole) 250 else 100) * u, min(270 * u, ui.width * SIDE - 24 * u), 0f)
        if (s.exploring) explore(ui, s, card)?.let { turn = it }
        else s.advice?.let { a ->
            val b = Box(card.x, card.y, card.w, ui.tall(a.text, card.w - 32 * u, 15f) + 106 * u)
            ui.panel(b, Colours.INK, 0.88f, corner = 14f, edge = 0.6f)
            ui.title("TRY THIS", b.x + 16 * u, b.y + 16 * u, 12f, Colours.GOLD)
            ui.words(a.text, b.x + 16 * u, b.y + 38 * u, b.w - 32 * u, 15f, Colours.WHITE)
            ui.tell("advice", a.text, b)
            if (ui.button("follow", "Do it at ${(a.speed * 100 + 0.5).toInt()} %", Box(b.x + 14 * u, b.bottom - 52 * u, b.w - 28 * u, 40 * u), Ui.Look.MAIN, size = 16f)) turn = Turn.Follow(a)
        }
        // What has just happened, or what the song waits for: under the song chart, where the road is far away.
        (s.held ?: s.news)?.let { n ->
            val wide = min(ui.width * 0.6f, 620 * u)
            val b = Box((ui.width - wide) / 2, 116 * u, wide, 46 * u)
            ui.panel(b, if (s.held != null) Colours.WARM else Colours.INK, 0.86f, corner = 14f, edge = 0.5f)
            ui.text(n, b.x + (b.w - if (s.held != null) 90 * u else 0f) / 2, b.y + 11 * u, 17f, Colours.WHITE, align = 0.5f, bold = true, most = b.w - 110 * u)
            ui.tell("news", n, b)
            if (s.held != null && ui.button("skip", "Skip", Box(b.right - 86 * u, b.y + 4 * u, 80 * u, 38 * u), Ui.Look.QUIET, size = 15f)) turn = Turn.Skip
        }
        return turn
    }

    /** The share of the picture on either side of the road, at the strike line. */
    private companion object { const val SIDE = 0.235f }

    /** Every sound's level: the song's stems, the part on the built-in guitar, and the click. */
    private fun sound(ui: Ui, s: Standing, above: Float): Turn? {
        val u = ui.unit
        val levels = s.levels ?: return null
        var turn: Turn? = null
        val row = 56 * u
        val notes = levels.count { it.note != null }
        val high = 58 * u + levels.size * row - notes * 8 * u + 58 * u
        val b = Box(ui.width - 24 * u - 300 * u, min(ui.height * 0.30f + 130 * u, above - high - 12 * u).coerceAtLeast(100 * u), 300 * u, high)
        ui.panel(b, Colours.INK, 0.94f, corner = 14f, edge = 0.5f)
        ui.heading("Sound", b.x + 18 * u, b.y + 18 * u, 14f, Colours.GOLD)
        var y = b.y + 44 * u
        levels.forEachIndexed { k, l ->
            if (l.note != null) { ui.words(l.note, b.x + 18 * u, y, b.w - 36 * u, 13f, Colours.DIM); ui.tell("level note $k", l.note, b); y += row - 8 * u; return@forEachIndexed }
            val v = ui.slider("level $k", l.name, Box(b.x + 4 * u, y, b.w - 8 * u, row - 4 * u), l.at, 0f, l.most, 0.05f, if (l.at < 0.01f) "off" else "${(l.at * 100 + 0.5f).toInt()} %")
            if (abs(v - l.at) > 0.01f) turn = Turn.Level(k, v)
            y += row
        }
        if (ui.switch("click", "Click on the beat", Box(b.x + 4 * u, y, b.w - 8 * u, 50 * u), s.click) != s.click) turn = Turn.Click(!s.click)
        return turn
    }

    /** What sounds now, what was played, and what there is to know about the note pointed at. */
    private fun explore(ui: Ui, s: Standing, at: Box): Turn? {
        val u = ui.unit
        var turn: Turn? = null
        val a = Box(at.x, at.y, at.w, 172 * u)
        ui.panel(a, Colours.INK, 0.80f, corner = 14f, edge = 0.35f)
        ui.text(s.key, a.x + 16 * u, a.y + 10 * u, 14f, Colours.DIM)
        ui.text(s.chord.ifEmpty { "No chord" }, a.x + 16 * u, a.y + 30 * u, 36f, Colours.WHITE, bold = true, most = a.w - 32 * u)
        ui.text(s.next, a.x + 16 * u, a.y + 86 * u, 15f, Colours.GOLD, most = a.w - 32 * u)
        ui.text("You play", a.x + 16 * u, a.y + 118 * u, 13f, Colours.DIM)
        ui.text(s.played.ifEmpty { "-" }, a.x + 16 * u, a.y + 136 * u, 20f, Colours.COOL, bold = true, most = a.w - 32 * u)
        ui.tell("harmony", "${s.key}. Chord ${s.chord}. ${s.next}. You play ${s.played.ifEmpty { "nothing" }}", a)
        val i = s.about
        if (i != null) {
            val inner = at.w - 32 * u
            val b = Box(at.x, a.bottom + 12 * u, at.w, 66 * u + ui.tall(i.where, inner, 14f) + i.how.sumOf { ui.tall(it, inner, 13f) + 4.0 * u }.toFloat())
            ui.panel(b, Colours.INK, 0.90f, corner = 14f, edge = 0.6f)
            ui.text(i.title, b.x + 16 * u, b.y + 10 * u, 28f, Colours.WHITE, bold = true, most = b.w - 32 * u)
            ui.words(i.where, b.x + 16 * u, b.y + 50 * u, b.w - 32 * u, 14f, Colours.PALE)
            var y = b.y + 58 * u + ui.tall(i.where, inner, 14f)
            for (h in i.how) y += ui.words(h, b.x + 16 * u, y, b.w - 32 * u, 13f, Colours.GOLD) + 4 * u
            ui.tell("about", "${i.title}. ${i.where}. ${i.how.joinToString(" ")}", b)
        }
        // On the other side: the same phrase elsewhere, on the neck and in the song.
        if (s.levels == null) {
            val wide = min(210 * u, ui.width * SIDE - 24 * u)
            val right = ui.width - 24 * u - wide
            var y = ui.height * 0.30f + 130 * u
            fun way(id: String, over: String, label: String, to: Turn) { ui.text(over, right + 4 * u, y, 13f, Colours.DIM, most = wide - 4 * u); if (ui.button(id, label, Box(right, y + 20 * u, wide, 42 * u), size = 15f, says = "$over: $label")) turn = to; y += 74 * u }
            if (s.places > 0) way("elsewhere", "Same phrase on the neck", s.place.ifEmpty { "Show other places" }, Turn.Elsewhere)
            if (s.again != null) way("again there", "Same riff in the song", s.again, Turn.NextPlace)
        }
        return turn
    }

    /** At the end of a song played through. */
    fun result(ui: Ui, clean: Double, score: Long, streak: Int, off: Double?, best: Boolean, advice: Advice?): Turn? {
        val u = ui.unit
        var turn: Turn? = if (ui.back) Turn.Leave else null
        val b = Box((ui.width - 620 * u) / 2, ui.height * 0.20f, 620 * u, 470 * u)
        ui.panel(b, Colours.WARM, 0.55f, Colours.INK, 0.95f, corner = 22f, edge = 0.8f)
        ui.title(if (clean >= 0.995) "PERFECT" else if (best) "A NEW BEST" else if (clean >= 0.9) "CLEAN" else "DONE", b.x + b.w / 2, b.y + 34 * u, 38f, if (best || clean >= 0.9) Colours.GOLD else Colours.WHITE, align = 0.5f)
        ui.text("${(clean * 100).toInt()} %", b.x + b.w / 2, b.y + 92 * u, 72f, Colours.WHITE, align = 0.5f, bold = true)
        ui.tell("result", "${(clean * 100).toInt()} percent of the notes. Score $score. Longest streak $streak.", b)
        listOf("%,d".fill(score) to "score", "$streak" to "longest streak", (off?.let { if (abs(it) < 6) "on time" else "${abs(it).toInt()} ms ${if (it < 0) "early" else "late"}" } ?: "-") to "on average").forEachIndexed { k, (v, l) ->
            val x = b.x + b.w * (k + 0.5f) / 3
            ui.text(v, x, b.y + 206 * u, 22f, Colours.WHITE, align = 0.5f, bold = true)
            ui.text(l, x, b.y + 238 * u, 14f, Colours.DIM, align = 0.5f)
        }
        if (advice != null) {
            ui.words(advice.text, b.x + 60 * u, b.y + 282 * u, b.w - 120 * u, 17f, Colours.PALE)
            if (ui.button("follow", "Work on it", Box(b.x + 40 * u, b.bottom - 88 * u, 230 * u, 58 * u), Ui.Look.MAIN, size = 20f)) turn = Turn.Follow(advice)
        }
        if (ui.button("again", "Again", Box(b.right - 300 * u, b.bottom - 88 * u, 124 * u, 58 * u), if (advice == null) Ui.Look.MAIN else Ui.Look.PLAIN)) turn = Turn.Again
        if (ui.button("leave", "Done", Box(b.right - 164 * u, b.bottom - 88 * u, 124 * u, 58 * u))) turn = Turn.Leave
        return turn
    }
}

/** A note played on the neck, [age] seconds ago. */
class Lit(val string: Int, val fret: Int, val age: Float)

/** The whole neck in lanes as on the highway, fret 0 furthest away, lit by what fits and what is played. */
class Neck {
    fun draw(ui: Ui, neck: Box, opens: List<Int>, fit: (Int) -> Fit, lit: List<Lit>, strings: Array<FloatArray>, leftHanded: Boolean = false, alpha: Float = 1f) {
        val u = ui.unit
        val frets = 15
        ui.panel(neck, floatArrayOf(.10f, .055f, .05f), alpha, floatArrayOf(.055f, .03f, .035f), alpha, corner = 10f, edge = 0.35f)
        val lane = neck.w / 6
        fun x(s: Int) = neck.x + lane * (Lanes.of(s, leftHanded) + 0.5f)
        // Rows grow a little towards the player.
        val rows = FloatArray(frets + 2)
        for (f in 0..frets) rows[f + 1] = rows[f] + (0.82f + 0.36f * f / frets)
        fun y(f: Int) = neck.y + rows[f] / rows[frets + 1] * neck.h
        val tall = neck.h / (frets + 1)
        for (f in 0..frets) {
            ui.panel(Box(neck.x, y(f + 1) - 1.5f * u, neck.w, if (f == 0) 5 * u else 2 * u), if (f == 0) Colours.WHITE else Colours.DIM, if (f == 0) 0.9f else 0.45f, corner = 0f)
            if (f in setOf(3, 5, 7, 9, 12, 15) || f == 0) ui.text(if (f == 0) "open" else "$f", neck.x - 14 * u, (y(f) + y(f + 1)) / 2 - 11 * u, 15f, if (f == 12) Colours.GOLD else Colours.DIM, align = 1f, bold = f == 12)
        }
        for (s in 0 until 6) {
            val c = strings[s].let { v -> FloatArray(3) { Math.pow(v[it].toDouble(), 1 / 2.2).toFloat() } }
            ui.panel(Box(x(s) - 1.5f * u, neck.y, (3.4f - s * 0.4f) * u, neck.h), c, 0.8f, corner = 1f)
            for (f in 0..frets) {
                val how = fit(opens[s] + f)
                if (how == Fit.TENSION) continue
                val cy = (y(f) + y(f + 1)) / 2
                val r = min(15 * u, tall * 0.40f) * if (how == Fit.ROOT) 1f else if (how == Fit.CHORD) 0.9f else 0.5f
                val tint = if (how == Fit.ROOT) Colours.GOLD else if (how == Fit.CHORD) Colours.HOT else Colours.COOL
                ui.panel(Box(x(s) - r, cy - r, 2 * r, 2 * r), tint, if (how == Fit.SCALE) 0.75f else 0.92f, corner = if (how == Fit.ROOT) 5f else 15f)
                if (how != Fit.SCALE) { val t = min(14f, r / u * 0.95f); ui.text(Harmony.name(opens[s] + f), x(s), cy - t * u * 0.68f, t, if (how == Fit.ROOT) Colours.INK else Colours.WHITE, align = 0.5f, bold = true) }
            }
        }
        for (n in lit) if (n.fret <= frets && n.age < 1.2f) { val cy = (y(n.fret) + y(n.fret + 1)) / 2; val a = 1 - n.age / 1.2f; val r = (22 + 16 * n.age) * u; ui.panel(Box(x(n.string) - r, cy - r, 2 * r, 2 * r), Colours.WHITE, 0.55f * a, corner = 40f, edge = a) }
    }
}

/** Free playing: the whole neck, and what is played on it by name. */
class Jam {
    sealed interface Wish { object Back : Wish; object Replay : Wish; class Key(val by: Int) : Wish; object Minor : Wish; object Tone : Wish; object Tune : Wish }

    fun draw(ui: Ui, opens: List<Int>, fit: (Int) -> Fit, lit: List<Lit>, said: String, notes: String, key: String, tone: String, canReplay: Boolean, strings: Array<FloatArray>, leftHanded: Boolean = false): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.Back else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Back
        if (ui.button("tune", "Tune", Box(134 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f, says = "Tune the guitar")) wish = Wish.Tune
        val neck = Box(ui.width * 0.33f, 30 * u, min(ui.width * 0.34f, 560 * u), ui.height - 60 * u)
        Neck().draw(ui, neck, opens, fit, lit, strings, leftHanded)

        val l = Box(36 * u, 120 * u, neck.x - 110 * u, 0f)
        ui.text("You played", l.x, l.y, 15f, Colours.DIM)
        ui.text(said.ifEmpty { "Play something" }, l.x, l.y + 22 * u, 52f, Colours.WHITE, bold = true, most = l.w)
        ui.text(notes, l.x, l.y + 96 * u, 18f, Colours.PALE, most = l.w)
        ui.tell("played", if (said.isEmpty()) "Play something" else "You played $said", l)
        if (ui.button("replay", "What did I just play?", Box(l.x, l.y + 160 * u, min(l.w, 300 * u), 64 * u), Ui.Look.MAIN, usable = canReplay, size = 19f)) wish = Wish.Replay
        ui.words("Turns your last half minute into a highway that you can loop, slow down and practise. It is kept only while you are here.", l.x, l.y + 238 * u, min(l.w, 300 * u), 14f, Colours.DIM)

        val r = Box(neck.right + 40 * u, 120 * u, ui.width - neck.right - 76 * u, 0f)
        ui.text("Notes that fit", r.x, r.y, 15f, Colours.DIM)
        ui.text(key, r.x, r.y + 22 * u, 34f, Colours.WHITE, bold = true, most = r.w)
        ui.tell("key", "Showing the notes of $key", r)
        val third = min(110 * u, (r.w - 16 * u) / 3)
        if (ui.button("key down", "Lower", Box(r.x, r.y + 78 * u, third, 46 * u), size = 16f, says = "Key down a half step")) wish = Wish.Key(-1)
        if (ui.button("key up", "Higher", Box(r.x + third + 8 * u, r.y + 78 * u, third, 46 * u), size = 16f, says = "Key up a half step")) wish = Wish.Key(1)
        if (ui.button("minor", if ("minor" in key) "Major" else "Minor", Box(r.x + 2 * (third + 8 * u), r.y + 78 * u, third, 46 * u), size = 16f, says = "Change between major and minor")) wish = Wish.Minor
        listOf(Triple(Colours.GOLD, "Home", "always at rest"), Triple(Colours.HOT, "Chord", "safe to stay on"), Triple(Colours.COOL, "Scale", "good to pass through")).forEachIndexed { k, (c, a, b) ->
            val y = r.y + (150 + k * 34) * u
            ui.panel(Box(r.x, y + 2 * u, 20 * u, 20 * u), c, 0.95f, corner = if (k == 0) 5f else 12f)
            ui.text(a, r.x + 32 * u, y, 16f, Colours.WHITE, bold = true)
            ui.text(b, r.x + 96 * u, y + 1 * u, 15f, Colours.DIM, most = r.w - 96 * u)
        }
        ui.text("Your sound", r.x, r.y + 280 * u, 15f, Colours.DIM)
        if (ui.button("tone", tone, Box(r.x, r.y + 304 * u, min(r.w, 240 * u), 52 * u), size = 18f, says = "Your sound: $tone. Press for the next")) wish = Wish.Tone
        ui.settle()
        return wish
    }
}
