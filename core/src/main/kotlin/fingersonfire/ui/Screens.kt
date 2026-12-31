package fingersonfire.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.Part
import fingersonfire.chart.fill
import fingersonfire.practice.Memory
import fingersonfire.practice.PartMap
import fingersonfire.practice.Piece

/** A song as the shelves show it. [state] is null when it can be opened, else why it cannot. */
class SongCard(val id: String, val title: String, val artist: String, val length: Double, val state: String?, val cover: Int = 0, val learned: Float = 0f, val sample: Boolean = false, val owner: String = "", val favorite: Boolean = false, val plays: Int = 0, val tunings: List<String> = emptyList(), val published: Boolean = false)

enum class SongOrder(val label: String) { DEFAULT("Default"), MOST("Most played"), LEAST("Least played"), TITLE("Title A-Z") }

/** What the home screen suggests for today, in order. */
class Task(val id: String, val what: String, val why: String, val minutes: Int)

/** What the player asked for on a screen. */
sealed interface Ask {
    class Song(val id: String) : Ask
    class Heart(val id: String) : Ask
    class Favorites(val only: Boolean) : Ask
    class Sort(val order: SongOrder) : Ask
    object Tunings : Ask
    class Filter(val name: String?) : Ask
    class Do(val task: String) : Ask
    class Practise(val piece: Int) : Ask
    class PlayAll(val explore: Boolean) : Ask
    class PartOf(val id: String) : Ask
    object Jam : Ask
    /** The arcade, with the song of last time or the one whose page this is. */
    object Arcade : Ask
    /** Hide or report a song that somebody has published. */
    object About : Ask
    object Tune : Ask
    /** How many of the notes to show, where the chart has easier levels. */
    class Notes(val share: Float) : Ask
    object Gear : Ask
    object Settings : Ask
    object Cable : Ask
    object Account : Ask
    object Refresh : Ask
    object Back : Ask
}

private fun clock(t: Double) = "%d:%02d".fill((t / 60).toInt(), (t % 60).toInt())

/** Home: one thing to do today, then everything the account owns. */
class Home(private val favorites: Boolean = false, private val order: SongOrder = SongOrder.DEFAULT,
    private val tuning: String? = null, private val choices: List<String> = emptyList(), private val expanded: Boolean = false) {
    fun draw(ui: Ui, songs: List<SongCard>, today: List<Task>, account: String?, cable: String, note: String?, arcade: String = ""): Ask? {
        val u = ui.unit
        var ask: Ask? = null
        val page = Box(36 * u, 26 * u, ui.width - 72 * u, ui.height - 40 * u)
        backdrop(ui)
        ui.heading("FingersOnFire", page.x, page.y + 4 * u, 34f)
        // Along the top, from the right.
        var x = page.right
        fun top(id: String, label: String, wide: Float, to: Ask) { x -= wide * u; if (ui.button(id, label, Box(x, page.y, wide * u, 44 * u), Ui.Look.QUIET, size = 16f)) ask = to; x -= 6 * u }
        top("settings", "Settings", 104f, Ask.Settings)
        top("account", account ?: "Connect account", 176f, Ask.Account)
        top("gear", "Gear", 84f, Ask.Gear)
        top("jam", "Jam", 84f, Ask.Jam)
        top("tune", "Tune", 84f, Ask.Tune)
        val line = Box(page.x + 288 * u, page.y + 2 * u, max(0f, x - page.x - 300 * u), 40 * u)
        if (line.w > 60 * u) {
            if (ui.hit("cable", line, Role.BUTTON, cable)) ask = Ask.Cable
            if (ui.over(line)) ui.panel(line, Colours.GLASS, 0.4f)
            ui.ring("cable", line)
            ui.text(cable, line.x + 12 * u, page.y + 13 * u, 14f, if (cable.startsWith("Real Tone Cable ready")) Colours.GOOD else Colours.DIM, most = line.w - 24 * u)
        }

        ui.scroll("home", page.below(66 * u)) { b ->
            var y = b.y + if (today.isEmpty()) 16 * u else 0f
            if (today.isNotEmpty()) {
                val first = today[0]
                val hero = Box(b.x, y, b.w, 190 * u)
                ui.panel(hero, Colours.WARM, 0.42f, Colours.INK, 0.80f, corner = 18f, edge = 0.55f)
                ui.title("TODAY", hero.x + 28 * u, hero.y + 26 * u, 15f, Colours.GOLD)
                ui.text("about ${today.sumOf { it.minutes }} minutes", hero.x + 104 * u, hero.y + 21 * u, 15f, Colours.PALE)
                ui.text(first.what, hero.x + 28 * u, hero.y + 58 * u, 30f, Colours.WHITE, bold = true, most = hero.w - 290 * u)
                ui.text(first.why, hero.x + 28 * u, hero.y + 104 * u, 17f, Colours.PALE, most = hero.w - 290 * u)
                if (ui.button("today", "Start", Box(hero.right - 230 * u, hero.y + 58 * u, 200 * u, 64 * u), Ui.Look.MAIN, size = 22f, says = "Start: ${first.what}. ${first.why}")) ask = Ask.Do(first.id)
                var tx = hero.x + 28 * u
                for ((k, t) in today.drop(1).withIndex()) { if (tx > hero.right - 260 * u) break; tx += ui.text("then  ${t.what}", tx, hero.y + 148 * u, 14f, Colours.DIM, most = 300 * u) + 26 * u; ui.tell("then $k", "Then: ${t.what}", hero) }
                y = hero.bottom + 30 * u
            }
            // The arcade: one press from the first screen, with the song and the level of last time.
            val door = Box(b.x, y, b.w, 116 * u)
            ui.panel(door, Colours.HOT, 0.62f, Colours.WARM, 0.30f, corner = 18f, edge = 0.8f)
            val name = ui.title("ARCADE", door.x + 28 * u, door.y + 34 * u, 46f)
            val tx = door.x + name + 64 * u
            ui.text("Keep the energy up. Earn the stars. Take the table.", tx, door.y + 28 * u, 19f, Colours.WHITE, bold = true, most = door.right - tx - 270 * u)
            ui.text(arcade, tx, door.y + 60 * u, 16f, Colours.PALE, most = door.right - tx - 270 * u)
            if (ui.button("arcade", "Play", Box(door.right - 230 * u, door.y + 26 * u, 200 * u, 64 * u), Ui.Look.MAIN, size = 22f, says = "Arcade. $arcade")) ask = Ask.Arcade
            y = door.bottom + 30 * u
            ui.heading("Your songs", b.x, y, 20f)
            val label = tuning?.let { "Tuning: $it" } ?: "All tunings"
            val tw = min(256 * u, b.w - 286 * u)
            if (ui.button("tunings", if (expanded) "Close tunings" else label, Box(b.right - 112 * u - tw, y - 12 * u, tw, 40 * u),
                    if (tuning == null) Ui.Look.PLAIN else Ui.Look.MAIN, size = 15f, says = "Filter by tuning, $label")) ask = Ask.Tunings
            if (ui.button("refresh", "Refresh", Box(b.right - 100 * u, y - 10 * u, 100 * u, 38 * u), Ui.Look.QUIET, size = 15f)) ask = Ask.Refresh
            y += 40 * u
            if (expanded) {
                val options = listOf<String?>(null) + choices
                val across = max(1, (b.w / (180 * u)).toInt())
                val slot = (b.w + 6 * u) / across
                options.forEachIndexed { index, option ->
                    val box = Box(b.x + index % across * slot, y + index / across * 50 * u, slot - 6 * u, 44 * u)
                    val name = option ?: "All tunings"
                    if (ui.button("tuning $name", name, box, if (option == tuning) Ui.Look.MAIN else Ui.Look.PLAIN,
                            size = 15f, says = name + if (option == tuning) ", selected" else "")) ask = Ask.Filter(option)
                }
                y += ((options.size + across - 1) / across * 50 + 10) * u
            }
            val controls = listOf("All songs", "Favorites") + SongOrder.entries.map { it.label }
            val columns = if (b.w >= 750 * u) 6 else 3
            val cell = (b.w + 6 * u) / columns
            controls.forEachIndexed { i, label ->
                val selected = when (i) { 0 -> !favorites; 1 -> favorites; else -> order.ordinal == i - 2 }
                val box = Box(b.x + i % columns * cell, y + i / columns * 50 * u, cell - 6 * u, 44 * u)
                val says = (if (i < 2) label else "Sort by $label") + if (selected) ", selected" else ""
                if (ui.button("catalog $label", label, box, if (selected) Ui.Look.MAIN else Ui.Look.PLAIN, size = 15f, says = says))
                    ask = if (i < 2) Ask.Favorites(i == 1) else Ask.Sort(SongOrder.entries[i - 2])
            }
            y += (controls.size / columns * 50 + 10) * u
            if (tuning != null && songs.isEmpty()) {
                if (ui.button("clear tuning", "No matches for $tuning. Show all tunings", Box(b.x, y, b.w, 48 * u))) ask = Ask.Filter(null)
                y += 62 * u
            } else if (favorites && songs.isEmpty()) {
                val hint = "No favorites here yet. Select All songs and tap a heart to add a song."
                ui.tell("empty favorites", hint, Box(b.x, y, b.w, 44 * u))
                y += ui.words(hint, b.x, y, b.w, 17f, Colours.PALE) + 16 * u
            }
            if (note != null) y += ui.words(note, b.x, y, b.w * 0.7f, 16f, Colours.DIM) + 14 * u
            val wide = 236 * u
            val n = max(1, ((b.w + 18 * u) / (wide + 18 * u)).toInt())
            val w = (b.w - (n - 1) * 18 * u) / n
            val h = w * 0.62f + 176 * u
            songs.forEachIndexed { k, s ->
                val c = Box(b.x + (k % n) * (w + 18 * u), y + (k / n) * (h + 18 * u), w, h)
                val plays = if (s.plays == 1) "1 play" else "${s.plays} plays"
                if (card(ui, s, Box(c.x, c.y, c.w, c.h - 48 * u), plays)) ask = Ask.Song(s.id)
                ui.text(plays, c.x + 14 * u, c.bottom - 33 * u, 15f, Colours.PALE)
                val action = if (s.favorite) "Remove ${s.title} from favorites" else "Add ${s.title} to favorites"
                if (ui.button("heart ${s.id}", if (s.favorite) "♥" else "♡", Box(c.right - 54 * u, c.bottom - 46 * u, 52 * u, 44 * u),
                        if (s.favorite) Ui.Look.MAIN else Ui.Look.PLAIN, size = 24f, says = action)) ask = Ask.Heart(s.id)
            }
            y - b.y + ((songs.size + n - 1) / n) * (h + 18 * u) + 20 * u
        }
        ui.settle()
        return ask
    }

    private fun card(ui: Ui, s: SongCard, b: Box, plays: String): Boolean {
        val u = ui.unit
        val id = "song ${s.id}"
        val tunings = s.tunings.joinToString(" / ").ifEmpty { "Tuning unknown" }
        val description = listOfNotNull(s.title, s.artist.ifBlank { null }, tunings, plays, if (s.published) "Arkiv ID: ${s.id}" else null)
        val used = ui.hit(id, b, Role.ITEM, description.joinToString(", "), s.state ?: if (s.learned > 0) "${(s.learned * 100).toInt()} percent learned" else "", usable = true)
        val lift = if (ui.over(b)) 1f else 0f
        ui.panel(b, Colours.GLASS, 0.70f + 0.2f * lift, Colours.INK, 0.85f, corner = 14f, edge = 0.22f + 0.6f * lift)
        ui.ring(id, b, 14f)
        val art = Box(b.x + 10 * u, b.y + 10 * u, b.w - 20 * u, b.w * 0.62f - 10 * u)
        if (s.cover > 0) { val d = art.h; ui.panel(art, Colours.INK, 1f, corner = 8f); ui.picture(s.cover, Box(art.x + (art.w - d) / 2, art.y, d, d)) } else pattern(ui, art, s.id.hashCode())
        if (s.state != null) ui.panel(art, Colours.INK, 0.62f, corner = 8f)
        ui.text(s.title, b.x + 14 * u, art.bottom + 11 * u, 18f, Colours.WHITE, if (s.state == null) 1f else 0.6f, bold = true, most = b.w - 28 * u)
        ui.text(s.state ?: s.artist.ifBlank { "Guitar" }, b.x + 14 * u, art.bottom + 38 * u, 14f, if (s.state == null) Colours.PALE else Colours.GOLD, most = b.w - if (s.length > 0) 80 * u else 28 * u)
        ui.text(tunings, b.x + 14 * u, art.bottom + 60 * u, 16f, if (s.tunings.isEmpty()) Colours.DIM else Colours.GOOD, bold = true, most = b.w - 28 * u)
        if (s.published) {
            val entity = if (s.id.length <= 19) s.id else s.id.take(10) + "…" + s.id.takeLast(8)
            ui.text("Arkiv ID: $entity", b.x + 14 * u, art.bottom + 85 * u, 13f, Colours.DIM, most = b.w - 28 * u)
        }
        if (s.length > 0) ui.text(clock(s.length), b.right - 14 * u, art.bottom + 38 * u, 14f, Colours.DIM, align = 1f)
        val bar = Box(b.x + 14 * u, b.bottom - 10 * u, b.w - 28 * u, 3 * u)
        if (s.learned > 0) { ui.panel(bar, Colours.GLASS, 1f, corner = 2f); ui.panel(bar.left(bar.w * s.learned), Colours.GOOD, 1f, corner = 2f) }
        return used
    }

}

/** A cover for what has none, always the same for the same song. */
internal fun pattern(ui: Ui, b: Box, seed: Int) {
    val tints = listOf(Colours.HOT, Colours.WARM, Colours.COOL, Colours.GOLD, Colours.GOOD)
    val a = tints[(seed and 0x7fffffff) % 5]; val c = tints[(seed ushr 4 and 0x7fffffff) % 5]
    ui.panel(b, a, 0.55f, Colours.INK, 1f, corner = 8f)
    // The name's own number, stirred until every bar is its own.
    var h1 = seed * -1640531535 xor 0x5bd1e995
    for (k in 0 until 14) { h1 = h1 * 1664525 + 1013904223; val h = b.h * (0.15f + 0.6f * ((h1 ushr 24) / 255f)); ui.panel(Box(b.x + b.w * (k + 0.5f) / 15, b.bottom - h, b.w / 22, h), c, 0.75f, a, 0.15f, corner = 3f) }
}

/** Behind every menu: the player's stage, dimmed so that anything written on it reads well. */
internal fun backdrop(ui: Ui) {
    val all = Box(0f, 0f, ui.width, ui.height)
    if (ui.scenery > 0) ui.picture(ui.scenery, all, 0f, drawn = true)
    ui.panel(all, floatArrayOf(.075f, .045f, .16f), if (ui.scenery > 0) 0.50f else 1f, floatArrayOf(.018f, .014f, .045f), if (ui.scenery > 0) 0.80f else 1f, corner = 0f)
    ui.panel(Box(0f, ui.height * 0.86f, ui.width, ui.height * 0.14f), Colours.INK, 0f, Colours.HOT, 0.10f, corner = 0f)
}

/** A song's page: its parts, and how it is built. Each piece can be practised with one press. */
class SongPage {
    class Progress(val memory: Memory, val best: Double, val speed: Double)

    fun draw(ui: Ui, title: String, artist: String, cover: Int, parts: List<Triple<String, String, String?>>, chosen: String, part: Part?, map: PartMap?, progress: Map<Piece, Progress>, today: Long, news: String? = null, tuning: String = "", notes: Float? = null, published: Boolean = false, moved: Int = 0): Ask? {
        val u = ui.unit
        var ask: Ask? = null
        backdrop(ui)
        val page = Box(36 * u, 26 * u, ui.width - 72 * u, ui.height - 40 * u)
        if (ui.button("back", "Back", Box(page.x, page.y, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f) || ui.back) ask = Ask.Back
        if (published && ui.button("about", "Hide or report", Box(page.right - 150 * u, page.y, 150 * u, 42 * u), Ui.Look.QUIET, size = 15f)) ask = Ask.About
        val head = Box(page.x, page.y + 56 * u, page.w, 150 * u)
        val art = if (cover > 0) 150 * u else 0f
        if (cover > 0) ui.picture(cover, Box(head.x, head.y, art, art), 12f)
        val tx = head.x + art + if (cover > 0) 26 * u else 0f
        ui.text(title, tx, head.y, 40f, Colours.WHITE, bold = true, most = head.right - tx - 440 * u)
        ui.tell("title", "$title by $artist", head)
        ui.text(artist, tx, head.y + 58 * u, 19f, Colours.PALE)
        var x = tx
        for ((id, name, why) in parts) {
            val b = Box(x, head.y + 98 * u, 116 * u, 44 * u)
            if (ui.button("part $id", name, b, if (id == chosen) Ui.Look.PLAIN else Ui.Look.QUIET, usable = why == null, size = 16f, says = if (why == null) "$name${if (id == chosen) ", chosen" else ""}" else "$name. $why")) ask = Ask.PartOf(id)
            if (id == chosen) ui.panel(Box(b.x + 12 * u, b.bottom - 5 * u, b.w - 24 * u, 3 * u), Colours.HOT, 1f, corner = 2f)
            x += 124 * u
        }
        if (part == null || map == null) return ask.also { ui.settle() }
        val bw = 200 * u
        if (ui.button("arcade", "Arcade", Box(head.right - bw, head.y - 4 * u, bw, 54 * u), Ui.Look.MAIN, size = 20f)) ask = Ask.Arcade
        if (ui.button("play", "Play it through", Box(head.right - bw, head.y + 58 * u, bw, 44 * u), size = 17f)) ask = Ask.PlayAll(false)
        if (ui.button("explore", "Explore", Box(head.right - bw, head.y + 110 * u, bw, 44 * u), size = 17f)) ask = Ask.PlayAll(true)

        val side = Box(head.right - 2 * bw - 14 * u, head.y, bw, 64 * u)
        if (moved != 0) { if (ui.button("tune", "Moved ${if (moved > 0) "up" else "down"}: undo", Box(side.x, side.y, bw, 52 * u), Ui.Look.QUIET, size = 16f, says = "The song sounds ${fingersonfire.explore.Words.steps(moved)} ${if (moved > 0) "higher" else "lower"} to fit your guitar. Press to undo that")) ask = Ask.Tune }
        else if (tuning.isNotEmpty() && ui.button("tune", "Tune: $tuning", Box(side.x, side.y, bw, 52 * u), Ui.Look.QUIET, size = 16f, says = "The tuning of this part: $tuning. Tune the guitar")) ask = Ask.Tune
        if (notes != null) { val v = ui.slider("notes", "Notes", Box(side.x, side.y + 64 * u, bw, 60 * u), notes, 0.1f, 1f, 0.1f, if (notes > 0.95f) "all" else "${(notes * 100 + 0.5f).toInt()} %"); if (abs(v - notes) > 0.01f) ask = Ask.Notes(v) }

        // How the song is built: every place of every piece, in time.
        val strip = Box(page.x, head.bottom + 30 * u, page.w, 74 * u)
        ui.panel(strip, Colours.INK, 0.8f, corner = 12f, edge = 0.25f)
        map.order.forEach { (piece, at) ->
            val c = tint(map.pieces.indexOf(piece))
            val a = strip.x + 8 * u + (at.from / part.length).toFloat() * (strip.w - 16 * u)
            val e = strip.x + 8 * u + (at.to / part.length).toFloat() * (strip.w - 16 * u)
            val known = progress[piece]?.memory?.learned == true
            val b = Box(a + 1.5f * u, strip.y + 10 * u, max(3 * u, e - a - 3 * u), 34 * u)
            ui.panel(b, c, if (known) 0.95f else 0.40f, c, if (known) 0.65f else 0.22f, corner = 6f, edge = 0.4f)
            if (b.w > 20 * u) ui.title(piece.name.removePrefix("Part "), b.x + b.w / 2, b.y + 11 * u, 13f, Colours.WHITE, align = 0.5f, slant = 0f)
        }
        for (s in part.sections) { val a = strip.x + 8 * u + (s.start / part.length).toFloat() * (strip.w - 16 * u); val room = ((s.end - s.start) / part.length).toFloat() * strip.w - 8 * u; if (room > 30 * u) ui.text(s.name.replaceFirstChar { it.uppercase() }, a + 2 * u, strip.y + 49 * u, 12f, Colours.DIM, most = room) }

        ui.scroll("pieces", page.below(strip.bottom + 22 * u - page.y)) { b ->
            val h = ui.heading("What there is to learn", b.x, b.y, 18f)
            if (news != null) { ui.text(news, b.x + h + 30 * u, b.y - 3 * u, 16f, Colours.GOOD, bold = true, most = b.w - h - 40 * u); ui.tell("news", news, b) }
            var y = b.y + 36 * u
            val two = b.w > 900 * u
            val all = b.w - 12 * u
            val w = if (two) (all - 16 * u) / 2 else all
            val rows = map.pieces.sortedByDescending { it.places.size * it.places[0].strikes }
            rows.forEachIndexed { i, piece ->
                val k = map.pieces.indexOf(piece)
                val row = Box(b.x + (if (two && i % 2 == 1) w + 16 * u else 0f), y + (if (two) i / 2 else i) * 86 * u, w, 76 * u)
                val p = progress[piece]
                val share = piece.places.sumOf { it.strikes } * 100 / max(1, part.strikes.size)
                val state = when { p == null -> "Not played yet"; p.memory.learned && p.memory.due <= today -> "Due again: ${(p.best * 100).toInt()} % at ${(p.speed * 100).toInt()} % speed"; p.memory.learned -> "Learned. Comes back ${if (p.memory.due - today == 1L) "tomorrow" else "in ${p.memory.due - today} days"}"; else -> "Best ${(p.best * 100).toInt()} % at ${(p.speed * 100).toInt()} % speed" }
                val id = "piece $k"
                if (ui.hit(id, row, Role.ITEM, "Practise ${piece.name}, played ${piece.places.size} times, $share percent of the song", state)) ask = Ask.Practise(k)
                val over = ui.over(row)
                ui.panel(row, Colours.GLASS, if (over) 0.85f else 0.6f, Colours.INK, 0.8f, corner = 12f, edge = if (over) 0.8f else 0.2f)
                ui.ring(id, row, 12f)
                ui.panel(Box(row.x + 12 * u, row.y + 12 * u, 52 * u, 52 * u), tint(k), 0.85f, tint(k), 0.45f, corner = 10f)
                ui.title(piece.name.removePrefix("Part "), row.x + 38 * u, row.y + 28 * u, 22f, Colours.WHITE, align = 0.5f, slant = 0f)
                ui.text(if (piece.places.size == 1) "Played once" else "Played ${piece.places.size} times", row.x + 80 * u, row.y + 14 * u, 18f, Colours.WHITE, bold = true)
                val n = piece.places[0].strikes
                ui.text("${if (share == 0) "under 1" else "$share"} % of the song, ${if (n == 1) "one note or chord" else "$n notes and chords"}", row.x + 80 * u + 170 * u, row.y + 17 * u, 14f, Colours.DIM, most = row.w - 270 * u)
                ui.text(state, row.x + 80 * u, row.y + 42 * u, 15f, if (p?.memory?.learned == true) (if (p.memory.due <= today) Colours.GOLD else Colours.GOOD) else Colours.PALE, most = row.w - 100 * u)
            }
            36 * u + (if (two) (rows.size + 1) / 2 else rows.size) * 86 * u + 20 * u
        }
        ui.settle()
        return ask
    }

    companion object {
        private val TINTS = listOf(Colours.COOL, Colours.HOT, Colours.GOLD, Colours.GOOD, Colours.WARM, floatArrayOf(.1f, .85f, .85f), floatArrayOf(1f, .5f, .2f), floatArrayOf(.75f, .55f, 1f))
        fun tint(k: Int) = TINTS[k % TINTS.size]
    }
}
