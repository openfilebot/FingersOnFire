package fingersonfire.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import fingersonfire.chart.fill
import fingersonfire.practice.Advice
import fingersonfire.rules.Entry

/** Five stars in a row, [n] of them won; 6 is all of them in gold. Returns their width. */
internal fun stars(ui: Ui, n: Int, x: Float, y: Float, size: Float, align: Float = 0f, shown: Float = 9f): Float {
    val step = size * 1.22f * ui.unit
    val w = step * 5 - size * 0.22f * ui.unit
    for (k in 0 until 5) {
        val won = k < min(5, n) && k < shown
        // A star that is just being won arrives large.
        val fresh = if (won) max(0f, 1f - (shown - k) * 1.4f) else 0f
        val s = size * (1f + 0.7f * fresh * fresh)
        ui.title("*", x - w * align + k * step - (s - size) * ui.unit / 2, y - (s - size) * ui.unit / 2, s, if (won) (if (n > 5) Colours.GOLD else Colours.WHITE) else Colours.DIM, if (won) 1f else 0.28f, slant = 0f)
    }
    return w
}

private fun table(ui: Ui, b: Box, title: String, rows: List<Entry>, mine: Int = -1) {
    val u = ui.unit
    ui.panel(b, Colours.INK, 0.86f, Colours.INK, 0.94f, corner = 18f, edge = 0.45f)
    ui.title(title.uppercase(), b.x + 24 * u, b.y + 22 * u, 15f, Colours.GOLD)
    val h = (b.h - 66 * u) / 5
    for (k in 0 until 5) {
        val y = b.y + 54 * u + k * h
        val e = rows.getOrNull(k)
        if (k == mine) ui.panel(Box(b.x + 10 * u, y, b.w - 20 * u, h - 5 * u), Colours.HOT, 0.45f, Colours.WARM, 0.45f, corner = 9f, edge = 0.8f)
        val c = if (k == mine) Colours.WHITE else if (e == null || e.house) Colours.DIM else Colours.PALE
        val mid = y + h / 2 - 2.5f * u
        ui.title("${k + 1}", b.x + 26 * u, mid - 9 * u, 18f, Colours.DIM)
        ui.title(e?.name ?: "---", b.x + 62 * u, mid - 12 * u, 24f, c)
        ui.title(e?.let { "%,d".fill(it.points) } ?: "-", b.x + b.w * 0.70f, mid - 10 * u, 20f, c, align = 1f)
        if (e != null) stars(ui, e.stars, b.right - 24 * u, mid - 6 * u, 13f, align = 1f)
        ui.tell("row $k", if (e == null) "Place ${k + 1} is free" else "${k + 1}. ${e.name}${if (e.house) ", the house's own" else ""}, ${e.points} points, ${count(min(5, e.stars))}${if (e.stars > 5) " in gold" else ""}", Box(b.x, y, b.w, h))
    }
}

/** What there is to choose before a run. */
class Lobby(
    val songs: List<SongCard>, val song: String, val title: String, val artist: String, val parts: List<Pair<String, String>>, val part: String,
    val levels: List<Choice>, val level: Int, val rows: List<Entry>, val keys: Boolean, val noFail: Boolean, val tuning: String, val stars: (String) -> Int, val note: String?, val ready: Boolean, val seconds: Double,
) {
    class Choice(val name: String, val notes: String, val stars: Int, val points: Long)
}

/** The arcade's front: a song, a level, and the table to beat. */
class ArcadeScreen {
    sealed interface Wish {
        object Back : Wish; object Start : Wish; object Learn : Wish
        class Song(val id: String) : Wish
        class Part(val id: String) : Wish
        class Level(val k: Int) : Wish
        class NoFail(val on: Boolean) : Wish
        class Keys(val on: Boolean) : Wish
    }

    fun draw(ui: Ui, v: Lobby): Wish? = ui.within(1100f, 640f) { lobby(ui, v) }

    private fun lobby(ui: Ui, v: Lobby): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.Back else null
        val page = Box(36 * u, 26 * u, ui.width - 72 * u, ui.height - 40 * u)
        if (ui.button("back", "Back", Box(page.x, page.y, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Back
        ui.heading("Arcade", 150 * u, 36 * u, 26f, Colours.HOT)
        if (ui.button("learn", "Practise this song", Box(page.right - 190 * u, page.y, 190 * u, 42 * u), Ui.Look.QUIET, usable = v.ready, size = 16f)) wish = Wish.Learn

        // The songs, the chosen one in the middle and larger.
        val at = v.songs.indexOfFirst { it.id == v.song }.coerceAtLeast(0)
        // With large text the covers give way first.
        val room = ui.height / u
        val row = Box(0f, 80 * u, ui.width, (room - 545).coerceIn(96f, 262f) * u)
        val big = row.h - 16 * u
        val side = big * 0.7f
        for (k in v.songs.indices) {
            val d = k - at
            val x = ui.width / 2 + if (d == 0) -big / 2 else if (d > 0) big / 2 + 22 * u + (d - 1) * (side + 18 * u) else -big / 2 - 22 * u + d * (side + 18 * u) + 18 * u
            val s = if (d == 0) big else side
            val b = Box(x, row.y + (row.h - s) / 2, s, s)
            // Songs beyond the edges are reached with the arrows beside, not lost.
            if (b.x < 92 * u || b.right > ui.width - 92 * u) continue
            val c = v.songs[k]
            val id = "arcade ${c.id}"
            if (ui.hit(id, b, Role.ITEM, "${c.title}, ${c.artist}", if (d == 0) "chosen" else "") && d != 0) wish = Wish.Song(c.id)
            val on = d == 0 || ui.over(b)
            if (d == 0) { val glow = 0.5f + 0.12f * sin(v.seconds * 2.2).toFloat(); ui.panel(Box(b.x - 9 * u, b.y - 9 * u, b.w + 18 * u, b.h + 18 * u), Colours.HOT, glow, Colours.WARM, glow, corner = 20f, edge = 0.8f) }
            if (c.cover > 0) ui.picture(c.cover, b, 12f, if (on) 1f else 0.6f) else { ui.panel(b, Colours.INK, 1f, corner = 12f); pattern(ui, b, c.id.hashCode()) }
            if (!on) ui.panel(b, Colours.INK, 0.35f, corner = 12f)
            ui.ring(id, b, 14f)
            val n = v.stars(c.id)
            if (n > 0) { ui.panel(Box(b.x + 6 * u, b.bottom - 26 * u, b.w - 12 * u, 20 * u), Colours.INK, 0.8f, corner = 8f); stars(ui, n, b.x + b.w / 2, b.bottom - 22 * u, 12f, align = 0.5f) }
        }
        if (at > 0 && ui.button("song before", "<", Box(page.x, row.y + row.h / 2 - 30 * u, 48 * u, 60 * u), size = 22f, says = "The song before: ${v.songs[at - 1].title}")) wish = Wish.Song(v.songs[at - 1].id)
        if (at < v.songs.size - 1 && ui.button("song after", ">", Box(page.right - 48 * u, row.y + row.h / 2 - 30 * u, 48 * u, 60 * u), size = 22f, says = "The next song: ${v.songs[at + 1].title}")) wish = Wish.Song(v.songs[at + 1].id)

        val left = Box(page.x, row.bottom + 14 * u, page.w * 0.575f, 0f)
        ui.text(v.title, left.x, left.y, 36f, Colours.WHITE, bold = true, most = left.w - 250 * u)
        ui.text(v.artist + if (v.tuning.isEmpty()) "" else "   ${v.tuning}", left.x, left.y + 50 * u, 17f, Colours.PALE, most = left.w - 250 * u)
        ui.tell("song", "${v.title} by ${v.artist}. ${v.tuning}", Box(left.x, left.y, left.w, 80 * u))
        var x = left.x
        for ((id, name) in v.parts) {
            val b = Box(x, left.y + 88 * u, 112 * u, 44 * u)
            if (ui.button("part $id", name, b, if (id == v.part) Ui.Look.PLAIN else Ui.Look.QUIET, size = 16f, says = name + if (id == v.part) ", chosen" else "")) wish = Wish.Part(id)
            if (id == v.part) ui.panel(Box(b.x + 12 * u, b.bottom - 5 * u, b.w - 24 * u, 3 * u), Colours.HOT, 1f, corner = 2f)
            x += 120 * u
        }
        // Which hands: a guitar, or the keys from 1 to 6. Each has its own table.
        val how = Box(left.right - 226 * u, left.y + 10 * u, 226 * u, 44 * u)
        for (k in 0..1) { val b = Box(how.x + k * 115 * u, how.y, 111 * u, how.h); val on = v.keys == (k == 1); if (ui.button(if (k == 0) "by guitar" else "by keys", if (k == 0) "Guitar" else "Keys", b, if (on) Ui.Look.PLAIN else Ui.Look.QUIET, size = 16f, says = (if (k == 0) "Play with a guitar" else "Play with the keys 1 to 6, or by tapping") + if (on) ", chosen" else "")) wish = Wish.Keys(k == 1); if (on) ui.panel(Box(b.x + 12 * u, b.bottom - 5 * u, b.w - 24 * u, 3 * u), Colours.COOL, 1f, corner = 2f) }

        val y = left.y + 154 * u
        val w = (left.w - 3 * 14 * u) / 4
        val high = (room - 470).coerceIn(136f, 162f) * u
        val tints = listOf(Colours.GOOD, Colours.COOL, Colours.GOLD, Colours.HOT)
        v.levels.forEachIndexed { k, l ->
            val b = Box(left.x + k * (w + 14 * u), y, w, high)
            val on = k == v.level
            val id = "level ${l.name}"
            if (ui.hit(id, b, Role.BUTTON, "${l.name}, ${l.notes}", if (on) "chosen" else if (l.points > 0) "best ${l.points}" else "") && !on) wish = Wish.Level(k)
            ui.panel(b, tints[k], if (on) 0.62f else if (ui.over(b)) 0.30f else 0.14f, Colours.INK, 0.9f, corner = 16f, edge = if (on) 1f else 0.3f)
            ui.ring(id, b, 16f)
            ui.title(l.name.uppercase(), b.x + b.w / 2, b.y + 20 * u, min(22f, 22f * (b.w - 20 * u) / (ui.width("${l.name}MM", 24f, true))), Colours.WHITE, if (on) 1f else 0.8f, align = 0.5f)
            ui.text(l.notes, b.x + b.w / 2, b.y + 50 * u, 14f, if (on) Colours.WHITE else Colours.DIM, align = 0.5f, most = b.w - 12 * u)
            stars(ui, l.stars, b.x + b.w / 2, b.y + high * 0.54f, 19f, align = 0.5f)
            ui.text(if (l.points > 0) "%,d".fill(l.points) else "not played", b.x + b.w / 2, b.y + high * 0.75f, 15f, if (l.points > 0) Colours.GOLD else Colours.DIM, align = 0.5f)
        }
        val foot = Box(left.x, y + high + 22 * u, left.w, 88 * u)
        if (ui.switch("no fail", "No fail", Box(foot.x, foot.y + 6 * u, min(330 * u, foot.w * 0.5f), 62 * u), v.noFail, "Never stops. Stays off the table.") != v.noFail) wish = Wish.NoFail(!v.noFail)
        val glow = 0.18f + 0.14f * sin(v.seconds * 3).toFloat()
        val go = Box(foot.right - min(330 * u, foot.w * 0.46f), foot.y, min(330 * u, foot.w * 0.46f), 84 * u)
        if (v.ready) ui.panel(Box(go.x - 8 * u, go.y - 8 * u, go.w + 16 * u, go.h + 16 * u), Colours.HOT, glow, Colours.WARM, glow, corner = 20f)
        if (ui.button("start", "", go, Ui.Look.MAIN, usable = v.ready, says = "Start")) wish = Wish.Start
        ui.title("START", go.x + go.w / 2, go.y + 27 * u, 32f, Colours.WHITE, if (v.ready) 1f else 0.4f, align = 0.5f)
        v.note?.let { ui.text(it, foot.x, foot.bottom + 8 * u, 15f, Colours.GOLD, most = foot.w); ui.tell("note", it, foot) }

        table(ui, Box(left.right + 28 * u, left.y, page.right - left.right - 28 * u, foot.bottom - left.y), "${v.levels.getOrNull(v.level)?.name ?: ""}, ${v.parts.firstOrNull { it.first == v.part }?.second ?: ""}, ${if (v.keys) "keys" else "guitar"}", v.rows)
        ui.settle()
        return wish
    }
}

/** What an arcade run asks of the player while it is on, and after it. */
class ArcadeBar {
    sealed interface Wish { object Pause : Wish; object GoOn : Wish; object Over : Wish; object Again : Wish; object Leave : Wish; class Letter(val k: Int, val by: Int) : Wish; object Save : Wish; class Follow(val advice: Advice) : Wish }

    fun playing(ui: Ui, shown: Float): Wish? {
        val u = ui.unit
        if (ui.back) return Wish.Pause
        if (shown < 0.05f) return null
        return if (ui.button("pause", "Pause", Box(24 * u, ui.height - 66 * u * shown, 104 * u, 48 * u), size = 16f)) Wish.Pause else null
    }

    fun paused(ui: Ui): Wish? = ui.within(480f, 440f) { menu(ui) }

    private fun menu(ui: Ui): Wish? {
        val u = ui.unit
        val b = Box((ui.width - 420 * u) / 2, ui.height * 0.30f, 420 * u, 300 * u)
        ui.panel(b, Colours.WARM, 0.45f, Colours.INK, 0.96f, corner = 22f, edge = 0.8f)
        ui.title("PAUSED", b.x + b.w / 2, b.y + 32 * u, 32f, align = 0.5f)
        var wish: Wish? = if (ui.back) Wish.Leave else null
        if (ui.button("go on", "Go on", Box(b.x + 40 * u, b.y + 90 * u, b.w - 80 * u, 56 * u), Ui.Look.MAIN, size = 20f)) wish = Wish.GoOn
        if (ui.button("again", "Start over", Box(b.x + 40 * u, b.y + 158 * u, b.w - 80 * u, 50 * u), size = 18f)) wish = Wish.Again
        if (ui.button("leave", "Leave", Box(b.x + 40 * u, b.y + 220 * u, b.w - 80 * u, 50 * u), Ui.Look.QUIET, size = 18f)) wish = Wish.Leave
        return wish
    }

    /** Energy has run out: [left] seconds to decide. */
    fun fallen(ui: Ui, left: Double, how: String): Wish? = ui.within(640f, 600f) { counting(ui, left, how) }

    private fun counting(ui: Ui, left: Double, how: String): Wish? {
        val u = ui.unit
        ui.panel(Box(0f, 0f, ui.width, ui.height), Colours.INK, 0.55f, Colours.INK, 0.75f, corner = 0f)
        val mid = ui.width / 2
        var wish: Wish? = if (ui.back) Wish.Over else null
        ui.title("CONTINUE?", mid, ui.height * 0.24f, 62f, Colours.GOLD, align = 0.5f)
        val n = left.toInt().coerceIn(0, 9)
        // Each figure lands large and settles.
        val f = 1f - (left - n).toFloat().coerceIn(0f, 1f)
        val s = 150f * (1f + 0.25f * max(0f, 1f - f * 5f))
        ui.title("$n", mid, ui.height * 0.24f + 104 * u - (s - 150f) * u / 2, s, if (n < 4) Colours.BAD else Colours.WHITE, align = 0.5f)
        ui.tell("continue", "Out of energy. Continue? $n seconds. The points start again from nothing", Box(mid - 300 * u, ui.height * 0.24f, 600 * u, 260 * u))
        if (ui.button("go on", how, Box(mid - 190 * u, ui.height * 0.24f + 290 * u, 380 * u, 64 * u), Ui.Look.MAIN, size = 20f, says = "Continue")) wish = Wish.GoOn
        ui.text("The points start again from nothing.", mid, ui.height * 0.24f + 366 * u, 15f, Colours.PALE, align = 0.5f)
        if (ui.button("over", "That was it", Box(mid - 90 * u, ui.height * 0.24f + 398 * u, 180 * u, 46 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Over
        return wish
    }

    /** [age] is how long the result has been there, in seconds. [letters] is null once the name stands, or when there is no place for it. */
    class End(val title: String, val points: Long, val stars: Int, val clean: Int, val grades: List<Pair<String, Int>>, val streak: Int, val cleared: Int, val rows: List<Entry>, val mine: Int, val letters: String?, val note: String, val advice: Advice?, val age: Float, val table: String)

    fun result(ui: Ui, e: End): Wish? = ui.within(1060f, 650f) { sheet(ui, e) }

    private fun sheet(ui: Ui, e: End): Wish? {
        val u = ui.unit
        var wish: Wish? = if (ui.back) Wish.Leave else null
        val wide = min(ui.width - 48 * u, 1130 * u)
        val b = Box((ui.width - wide) / 2, min(ui.height * 0.145f, (ui.height - 610 * u) / 2 + 20 * u), wide, 610 * u)
        ui.panel(b, Colours.WARM, 0.5f, Colours.INK, 0.97f, corner = 24f, edge = 0.9f)
        val left = Box(b.x + 36 * u, b.y, b.w * 0.52f - 36 * u, b.h)
        val mid = left.x + left.w / 2
        ui.title(e.title, mid, b.y + 32 * u, 40f, if (e.stars > 0) Colours.GOLD else Colours.WHITE, align = 0.5f)
        stars(ui, e.stars, mid, b.y + 96 * u, 54f, align = 0.5f, shown = e.age * 2.2f - 0.4f)
        // The points run up to what they are.
        val t = min(1f, e.age / 1.4f)
        ui.title("%,d".fill((e.points * (1 - (1 - t) * (1 - t))).toLong()), mid, b.y + 180 * u, 58f, align = 0.5f)
        ui.tell("result", "${e.title}. ${e.points} points, ${count(min(5, e.stars))}, ${e.clean} percent of the notes. Longest streak ${e.streak}. ${e.note}", left)
        val cells = e.grades + listOf("streak" to e.streak, "cleared" to e.cleared)
        val w = left.w / 4
        cells.forEachIndexed { k, (n, v) -> val x = left.x + w * (k % 4 + 0.5f); val y = b.y + (262 + k / 4 * 62) * u; ui.text("$v", x, y, 24f, Colours.WHITE, align = 0.5f, bold = true); ui.text(n, x, y + 30 * u, 13f, Colours.DIM, align = 0.5f, most = w - 4 * u) }
        val foot = b.bottom - 78 * u
        if (e.advice != null) {
            ui.words(e.advice.text, left.x, b.y + 404 * u, left.w, 16f, Colours.PALE)
            if (ui.button("follow", "Work on it", Box(left.x, foot, left.w * 0.42f, 54 * u), size = 18f, says = "Work on it: ${e.advice.text}")) wish = Wish.Follow(e.advice)
        } else if (e.note.isNotEmpty()) ui.words(e.note, left.x, b.y + 404 * u, left.w, 16f, Colours.PALE)
        if (ui.button("again", "Again", Box(left.right - left.w * 0.54f, foot, left.w * 0.27f, 54 * u), Ui.Look.MAIN, size = 18f)) wish = Wish.Again
        if (ui.button("leave", "Done", Box(left.right - left.w * 0.24f, foot, left.w * 0.24f, 54 * u), size = 18f)) wish = Wish.Leave

        val right = Box(left.right + 34 * u, b.y + 30 * u, b.right - left.right - 64 * u, b.h - 60 * u)
        val l = e.letters
        if (l == null) { table(ui, right, e.table, e.rows, e.mine); return wish }
        table(ui, right.top(right.h * 0.56f), e.table, e.rows, e.mine)
        val s = Box(right.x, right.y + right.h * 0.56f + 16 * u, right.w, right.h * 0.44f - 16 * u)
        ui.panel(s, Colours.HOT, 0.35f, Colours.INK, 0.9f, corner = 18f, edge = 0.7f)
        ui.title("YOUR LETTERS", s.x + s.w / 2, s.y + 16 * u, 15f, Colours.GOLD, align = 0.5f)
        val cw = min(84 * u, (s.w - 190 * u) / 3)
        for (k in 0..2) {
            val c = Box(s.x + 24 * u + k * (cw + 8 * u), s.y + 82 * u, cw, 66 * u)
            val id = "letter $k"
            if (ui.hit(id, c, Role.SLIDER, "Letter ${k + 1}", "${l[k]}")) wish = Wish.Letter(k, 1)
            ui.nudge(id).let { if (it != 0) wish = Wish.Letter(k, it) }
            ui.panel(c, Colours.INK, 0.95f, corner = 10f, edge = if (ui.focus == id) 1f else 0.5f)
            ui.ring(id, c)
            ui.title("${l[k]}", c.x + c.w / 2, c.y + 12 * u, 42f, align = 0.5f, slant = 0f)
            if (ui.button("up $k", "+", Box(c.x, c.y - 40 * u, c.w, 36 * u), size = 17f, says = "Letter ${k + 1} on")) wish = Wish.Letter(k, 1)
            if (ui.button("down $k", "-", Box(c.x, c.bottom + 4 * u, c.w, 36 * u), size = 17f, says = "Letter ${k + 1} back")) wish = Wish.Letter(k, -1)
        }
        if (ui.button("save", "Enter", Box(s.right - 134 * u, s.y + 82 * u, 112 * u, 66 * u), Ui.Look.MAIN, size = 20f, says = "Put ${l.toList().joinToString(" ")} on the table")) wish = Wish.Save
        ui.text("Type them, or choose with the arrows.", s.x + s.w / 2, s.bottom - 27 * u, 13f, Colours.DIM, align = 0.5f, most = s.w - 20 * u)
        return wish
    }
}

private fun count(n: Int) = if (n == 1) "1 star" else "$n stars"
