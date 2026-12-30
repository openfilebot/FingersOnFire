package fingersonfire.ui

import kotlin.math.max
import kotlin.math.min

/** Something that can be worn in a place. [why] says why it cannot be used, if it cannot. */
class GearCard(val id: String, val name: String, val by: String, val why: String?, val worn: Boolean)

/** The gear locker: a place on the left, what the account owns for it below, and all of it on show, turning. */
class Locker {
    sealed interface Wish { object Back : Wish; class Place(val k: Int) : Wish; class Wear(val id: String) : Wish; object About : Wish }

    fun draw(ui: Ui, places: List<String>, chosen: Int, items: List<GearCard>, preview: Int, note: String?, published: Boolean = false): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.Back else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Back
        ui.heading("Gear", 150 * u, 36 * u, 26f)
        val side = Box(36 * u, 96 * u, 190 * u, 0f)
        places.forEachIndexed { k, p -> val b = Box(side.x, side.y + k * 58 * u, side.w, 50 * u); if (ui.button("place $k", p, b, if (k == chosen) Ui.Look.PLAIN else Ui.Look.QUIET, says = p + if (k == chosen) ", chosen" else "")) wish = Wish.Place(k); if (k == chosen) ui.panel(Box(b.x, b.y + 10 * u, 4 * u, b.h - 20 * u), Colours.HOT, 1f, corner = 2f) }
        val show = Box(ui.width * 0.52f, 96 * u, ui.width * 0.48f - 36 * u, ui.height - 132 * u)
        ui.panel(show, Colours.WARM, 0.22f, Colours.INK, 0.9f, corner = 18f, edge = 0.4f)
        if (preview > 0) ui.picture(preview, show.inset(3 * u), 16f, drawn = true, shape = if (preview == ui.scenery) ui.width / ui.height else 0f)
        ui.tell("preview", "How it looks", show)
        if (published && ui.button("about", "Hide or report", Box(show.right - 166 * u, show.bottom - 54 * u, 154 * u, 42 * u), size = 15f)) wish = Wish.About
        ui.scroll("items", Box(side.right + 24 * u, 96 * u, show.x - side.right - 48 * u, ui.height - 132 * u)) { b ->
            var y = b.y
            if (note != null) y += ui.words(note, b.x, y, b.w, 15f, Colours.DIM) + 12 * u
            for (i in items) {
                val row = Box(b.x, y, b.w - 10 * u, 78 * u)
                val id = "item ${i.id}"
                if (ui.hit(id, row, Role.ITEM, "${i.name} by ${i.by}", i.why ?: if (i.worn) "in use" else "", usable = i.why == null) && !i.worn) wish = Wish.Wear(i.id)
                val over = ui.over(row) && i.why == null
                ui.panel(row, if (i.worn) Colours.WARM else Colours.GLASS, if (i.worn) 0.6f else if (over) 0.85f else 0.6f, Colours.INK, 0.8f, corner = 12f, edge = if (i.worn || over) 0.8f else 0.2f)
                ui.ring(id, row, 12f)
                ui.text(i.name, row.x + 18 * u, row.y + 13 * u, 18f, Colours.WHITE, if (i.why == null) 1f else 0.6f, bold = true, most = row.w - 130 * u)
                ui.text(i.why ?: "by ${i.by}", row.x + 18 * u, row.y + 42 * u, 14f, if (i.why == null) Colours.DIM else Colours.GOLD, most = row.w - 36 * u)
                if (i.worn) ui.text("in use", row.right - 18 * u, row.y + 15 * u, 14f, Colours.GOLD, align = 1f, bold = true)
                y += 88 * u
            }
            y - b.y
        }
        ui.settle()
        return wish
    }
}

/** Setting up the Real Tone Cable: one step at a time, each answered by playing. */
class CableSetup {
    sealed interface Wish { object Next : Wish; object Skip : Wish; object Back : Wish }
    class Step(val title: String, val ask: String, val progress: Float, val level: Float, val answer: String?, val good: Boolean, val ready: Boolean, val action: String = "Next")

    fun draw(ui: Ui, step: Int, of: Int, s: Step): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.Back else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Back
        val b = Box((ui.width - 820 * u) / 2, ui.height * 0.16f, 820 * u, 560 * u)
        ui.panel(b, Colours.INK, 0.85f, corner = 22f)
        ui.panel(b, Colours.WARM, 0.35f, Colours.INK, 0.92f, corner = 22f, edge = 0.6f)
        for (k in 0 until of) ui.panel(Box(b.x + 48 * u + k * 52 * u, b.y + 40 * u, 44 * u, 5 * u), if (k <= step) Colours.HOT else Colours.GLASS, 1f, corner = 3f)
        ui.text("Step ${step + 1} of $of", b.right - 48 * u, b.y + 31 * u, 14f, Colours.DIM, align = 1f)
        ui.text(s.title, b.x + 48 * u, b.y + 70 * u, 36f, Colours.WHITE, bold = true, most = b.w - 96 * u)
        ui.tell("step", "Step ${step + 1} of $of. ${s.title}. ${s.ask}", b)
        ui.words(s.ask, b.x + 48 * u, b.y + 128 * u, b.w - 96 * u, 20f, Colours.PALE)
        // The guitar as it comes in, so that it is plain at once whether anything does.
        val m = Box(b.x + 48 * u, b.y + 268 * u, b.w - 96 * u, 46 * u)
        ui.panel(m, Colours.INK, 1f, corner = 10f, edge = 0.3f)
        val n = 48
        val w = (m.w - 16 * u) / n
        for (k in 0 until n) { val on = k < s.level * n; val c = if (k > n * 0.92f) Colours.BAD else if (k > n * 0.75f) Colours.GOLD else Colours.GOOD; ui.panel(Box(m.x + 8 * u + k * w, m.y + 9 * u, w - 3 * u, m.h - 18 * u), c, if (on) 0.95f else 0.10f, corner = 2f) }
        ui.tell("level", "Input level ${(s.level * 100).toInt()} percent", m)
        val p = Box(m.x, m.bottom + 22 * u, m.w, 8 * u)
        ui.panel(p, Colours.GLASS, 1f, corner = 4f)
        if (s.progress > 0) ui.panel(p.left(max(8 * u, p.w * s.progress)), Colours.WARM, 1f, Colours.HOT, 1f, corner = 4f)
        s.answer?.let { ui.words(it, m.x, p.bottom + 20 * u, m.w, 18f, if (s.good) Colours.GOOD else Colours.GOLD); ui.tell("answer", it, p) }
        if (ui.button("next", s.action, Box(b.right - 248 * u, b.bottom - 86 * u, 200 * u, 58 * u), Ui.Look.MAIN, usable = s.ready, size = 20f)) wish = Wish.Next
        if (ui.button("skip", "Skip", Box(b.x + 40 * u, b.bottom - 86 * u, 110 * u, 58 * u), Ui.Look.QUIET, size = 17f)) wish = Wish.Skip
        ui.settle()
        return wish
    }
}

/** What the player has set. Kept on the device, with scores, and nowhere else. */
data class Settings(
    val textSize: Float = 1f, val effects: Float = 1f, val lessMotion: Boolean = false, val lessFlash: Boolean = false, val contrast: Boolean = false, val leftHanded: Boolean = false,
    val roadSpeed: Float = 1f, val screenMs: Int = 0, val guitarMs: Int = 0, val learnTiming: Boolean = true, val hearGuitar: Boolean = false, val songLevel: Float = 1f, val guitarLevel: Float = 0.8f, val palette: Int = 0, val neck: Int = 0,
)

class SettingsScreen {
    sealed interface Wish { object Back : Wish; class Change(val to: Settings) : Wish; object Cable : Wish; object Lab : Wish; object Forget : Wish; object Privacy : Wish; object Notices : Wish; object Keys : Wish; object ShowAll : Wish }

    fun draw(ui: Ui, s: Settings, delay: String, sure: Boolean = false, hidden: Int = 0): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.Back else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Back
        ui.heading("Settings", 150 * u, 36 * u, 26f)
        var now = s
        val area = Box(36 * u, 92 * u, ui.width - 72 * u, ui.height - 110 * u)
        ui.scroll("settings", area) { b ->
            val columns = if (b.w > 980 * u) 2 else 1
            val w = (b.w - 28 * u * (columns - 1)) / columns
            val ys = FloatArray(columns) { b.y }
            fun group(c: Int, name: String, high: Int, body: (Box, (Int) -> Box) -> Unit) {
                val k = c.coerceAtMost(columns - 1)
                val g = Box(b.x + k * (w + 28 * u), ys[k], w, (high * 62 + 58) * u)
                ui.panel(g, Colours.GLASS, 0.45f, Colours.INK, 0.8f, corner = 16f, edge = 0.2f)
                ui.heading(name, g.x + 22 * u, g.y + 20 * u, 15f, Colours.GOLD)
                body(g) { i -> Box(g.x + 8 * u, g.y + (46 + i * 62) * u, g.w - 16 * u, 58 * u) }
                ys[k] = g.bottom + 22 * u
            }
            group(0, "Guitar", 5) { _, row ->
                row(0).let { r -> ui.text("Real Tone Cable", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text(delay, r.x + 14 * u, r.y + 31 * u, 13f, Colours.DIM, most = r.w - 180 * u); if (ui.button("cable", "Set up", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), size = 16f, says = "Set up the Real Tone Cable")) wish = Wish.Cable }
                now = now.copy(hearGuitar = ui.switch("hear", "Hear my guitar", row(1), now.hearGuitar, "Through the song's own sound. Best with headphones."))
                now = now.copy(guitarLevel = ui.slider("guitar level", "Guitar", row(2), now.guitarLevel, 0f, 1.5f, 0.05f, "${(now.guitarLevel * 100).toInt()} %"))
                now = now.copy(songLevel = ui.slider("song level", "Song", row(3), now.songLevel, 0f, 1.5f, 0.05f, "${(now.songLevel * 100).toInt()} %"))
                now = now.copy(leftHanded = ui.switch("left", "Left-handed", row(4), now.leftHanded, "The neck the other way round."))
            }
            group(0, "Timing", 4) { _, row ->
                now = now.copy(learnTiming = ui.switch("learn", "Learn my timing from playing", row(0), now.learnTiming, "You are told when it changes something."))
                now = now.copy(guitarMs = ui.slider("guitar ms", "Guitar delay", row(1), now.guitarMs.toFloat(), -100f, 250f, 1f, "${now.guitarMs} ms").toInt())
                now = now.copy(screenMs = ui.slider("screen ms", "Screen delay", row(2), now.screenMs.toFloat(), -100f, 150f, 1f, "${now.screenMs} ms").toInt())
                row(3).let { r -> ui.text("Latency lab", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text("Measures clocks, delays and frames.", r.x + 14 * u, r.y + 31 * u, 13f, Colours.DIM); if (ui.button("lab", "Open", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), size = 16f, says = "Open the latency lab")) wish = Wish.Lab }
            }
            group(1, "Picture", 7) { _, row ->
                row(6).let { r -> ui.text("The neck", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text(listOf("Frets across, low string at the top.", "Frets across, low string at the bottom.", "Six lanes, one for each string.")[now.neck], r.x + 14 * u, r.y + 31 * u, 13f, Colours.DIM, most = r.w - 170 * u); if (ui.button("neck view", "Change", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), size = 16f, says = "How the neck lies: ${listOf("frets across, low string at the top", "frets across, low string at the bottom", "six lanes")[now.neck]}. Press for the next")) now = now.copy(neck = (now.neck + 1) % 3) }
                now = now.copy(effects = ui.slider("effects", "Effects", row(0), now.effects, 0f, 1f, 0.1f, if (now.effects == 0f) "off" else "${(now.effects * 100 + 0.5f).toInt()} %"))
                now = now.copy(roadSpeed = ui.slider("road", "Road speed", row(1), now.roadSpeed, 0.5f, 1.8f, 0.1f, "${(now.roadSpeed * 100 + 0.5f).toInt()} %"))
                now = now.copy(lessFlash = ui.switch("flash", "Fewer flashes", row(2), now.lessFlash, "Large ones are always kept to three a second at most."))
                now = now.copy(lessMotion = ui.switch("motion", "Less motion", row(3), now.lessMotion, "A still camera and stage."))
                now = now.copy(contrast = ui.switch("contrast", "High contrast", row(4), now.contrast, "A plain dark stage behind the notes."))
                now = now.copy(palette = ui.slider("palette", "String colours", row(5), now.palette.toFloat(), 0f, 2f, 1f, listOf("classic", "for red-green", "for blue-yellow")[now.palette]).toInt())
            }
            group(1, "Reading and keys", 2) { _, row ->
                now = now.copy(textSize = ui.slider("text", "Text size", row(0), now.textSize, 0.9f, 1.5f, 0.1f, "${(now.textSize * 100 + 0.5f).toInt()} %"))
                row(1).let { r -> ui.text("Keys", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text("Shortcuts, and playing without a guitar.", r.x + 14 * u, r.y + 31 * u, 13f, Colours.DIM, most = r.w - 170 * u); if (ui.button("keys", "Read", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), size = 16f, says = "Read about the keys")) wish = Wish.Keys }
            }
            group(1, "About", if (hidden > 0) 4 else 3) { _, row ->
                if (hidden > 0) row(3).let { r -> ui.text("Hidden by you", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text(if (hidden == 1) "One song, item or publisher." else "$hidden songs, items or publishers.", r.x + 14 * u, r.y + 31 * u, 13f, Colours.DIM, most = r.w - 170 * u); if (ui.button("show all", "Show again", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), size = 15f, says = "Show everything hidden again")) wish = Wish.ShowAll }
                row(0).let { r -> ui.text("Privacy", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text("Your guitar is never recorded or sent.", r.x + 14 * u, r.y + 31 * u, 13f, Colours.DIM, most = r.w - 170 * u); if (ui.button("privacy", "Read", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), size = 16f, says = "Read the privacy policy")) wish = Wish.Privacy }
                row(1).let { r -> ui.text("Scores and progress", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text(if (sure) "This cannot be undone." else "Kept on this device only.", r.x + 14 * u, r.y + 31 * u, 13f, if (sure) Colours.BAD else Colours.DIM); if (ui.button("forget", if (sure) "Erase all" else "Erase", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), if (sure) Ui.Look.MAIN else Ui.Look.PLAIN, size = 16f, says = if (sure) "Yes, erase all scores and progress" else "Erase scores and progress")) wish = Wish.Forget }
                row(2).let { r -> ui.text("Notices", r.x + 14 * u, r.y + 8 * u, 17f, Colours.WHITE); ui.text("Whose work this is built on.", r.x + 14 * u, r.y + 31 * u, 13f, Colours.DIM); if (ui.button("notices", "Read", Box(r.right - 140 * u, r.y + 8 * u, 126 * u, 42 * u), size = 16f, says = "Read the notices")) wish = Wish.Notices }
            }
            (ys.max() - b.y)
        }
        ui.settle()
        return wish ?: if (now != s) Wish.Change(now) else null
    }
}
