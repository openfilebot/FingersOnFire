package fingersonfire.test

import java.awt.*
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.*
import fingersonfire.practice.*
import fingersonfire.ui.*
import fingersonfire.ui.Box

/** Ordinary text painted by Java, standing in for Android's. */
object AwtWriter : Writer {
    private val probe = BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY).createGraphics()
    private fun font(size: Float, bold: Boolean) = Font(Font.SANS_SERIF, if (bold) Font.BOLD else Font.PLAIN, 1).deriveFont(size)
    override fun width(text: String, size: Float, bold: Boolean) = probe.getFontMetrics(font(size, bold)).stringWidth(text).toFloat()
    override fun paint(text: String, size: Float, bold: Boolean): Writer.Drawn {
        val m = probe.getFontMetrics(font(size, bold)); val w = maxOf(1, m.stringWidth(text) + 2); val h = maxOf(1, m.height); val i = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY)
        i.createGraphics().run { setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); font = font(size, bold); color = Color.WHITE; drawString(text, 0, m.ascent); dispose() }
        return Writer.Drawn(w, h, (i.raster.dataBuffer as java.awt.image.DataBufferByte).data)
    }
}

private val SONGS = listOf(SongCard("a", SampleSong.TITLE, SampleSong.ARTIST, SampleSong.LENGTH, null, learned = 0.45f), SongCard("b", "Night Drive", "FingersOnFire", 164.0, null, sample = true), SongCard("c", "Glass Horizon", "The Quiet Engines", 241.0, null, learned = 0.9f), SongCard("d", "Ein ziemlich langer Titel, der nicht passt", "Straßenmusik", 199.0, null),
    SongCard("e", "Members Only", "0x22…2222", 210.0, "Not in your account"), SongCard("f", "夜の弦", "月光", 187.0, null, learned = 0.2f), SongCard("g", "Copper Wire", "Low Tide", 305.0, "Could not be checked"))
private val TODAY = listOf(Task("warm", "Warm up with Part A of ${SampleSong.TITLE}", "You had this at full speed on Friday. One clean pass is enough.", 2), Task("due", "Part C comes back today", "", 4), Task("weak", "The slide into bar 9", "", 6), Task("all", "The whole song", "", 3))

private val LOBBY = Lobby(List(9) { SongCard("s$it", "Song $it", "Me", 100.0, null) }, "s4", "A song with a rather long name, live", "Somebody", listOf("lead" to "Lead", "rhythm" to "Rhythm", "bass" to "Bass", "combo" to "Combo"), "lead",
    listOf("Easy", "Medium", "Hard", "Expert").map { Lobby.Choice(it, "123 notes and chords", 3, 41_200) }, 3, List(5) { fingersonfire.rules.Entry("ABC", 127_970L - it, 6 - it, 90) }, false, false, "Drop D", { 3 }, "A note.", true, 1.0)

val uiTest = suite("ui") {
    fun ui() = Ui(Recorder(1600, 900), AwtWriter)
    fun home(u: Ui, w: Int = 1600, h: Int = 900, size: Float = 1f): Ask? { u.begin(w, h, size); return Home().draw(u, SONGS, TODAY, null, "Real Tone Cable ready", null).also { u.end() } }
    fun Seen.middle() = box.x + box.w / 2 to box.y + box.h / 2
    case("accessibility snapshots preserve old frames across control and layout changes") {
        val u = ui()
        fun frame(x: Float = 10f, state: String = "on", enabled: Boolean = true, label: String = "Listen",
                  note: Boolean = true, role: Role = Role.SWITCH, id: String = "sound"): List<Seen> {
            u.begin(1600, 900)
            u.hit(id, Box(x, 20f, 60f, 40f), role, label, state, enabled)
            if (note) u.tell("note", "Ready", Box(100f, 20f, 60f, 40f))
            u.end()
            return u.seen
        }
        val original = frame()
        same(11f, frame(x = 11f).first().box.x)
        same("off", frame(state = "off").first().state)
        same(false, frame(enabled = false).first().usable)
        same("Mute", frame(label = "Mute").first().says)
        same(Role.SLIDER, frame(role = Role.SLIDER).first().role)
        same("other", frame(id = "other").first().id)
        same(1, frame(note = false).size)
        same(2, frame().size)
        same(listOf("sound", "note"), original.map { it.id })
        val first = original.first()
        check(first.box.x == 10f && first.usable && first.state == "on" && first.says == "Listen" && first.role == Role.SWITCH)
    }
    case("hidden play bar keeps chart input, back and side controls active") {
        val u = ui()
        val chart = Box(100f, 10f, 800f, 60f)
        val s = Standing("Test", true, 1.0, passes = listOf(0.9 to 1.0), canHearBack = true)
        fun frame(shown: Float): Turn? {
            u.begin(1600, 900)
            return PlayBar().draw(u, s, shown, chart).also { u.end() }
        }
        frame(1f)
        check(u.seen.any { it.id == "pause" })
        frame(0.01f)
        check(u.seen.none { it.id == "pause" })
        check(u.seen.any { it.id == "chart" })
        val (x, y) = u.seen.first { it.id == "hear back" }.middle()
        u.press(x, y); frame(0f); u.release(x, y)
        same(Turn.HearBack, frame(0f))
        u.press(500f, 40f); frame(0f); u.release(500f, 40f)
        check(frame(0f) is Turn.Jump)
        u.key(Go.BACK)
        same(Turn.Leave, frame(0f))
        frame(1f)
        check(u.seen.any { it.id == "pause" })
    }
    case("a thing is pressed by mouse or finger only when pressed and let go on it") {
        val u = ui(); home(u); val s = u.seen.first { it.id == "song b" }.middle()
        u.press(s.first, s.second); same(null, home(u)); u.release(s.first, s.second); same("b", (home(u) as Ask.Song).id); same(null, home(u), "once only")
        u.press(s.first, s.second); home(u); u.release(5f, 5f); same(null, home(u), "let go elsewhere")
    }
    case("everything that can be used can be reached with the keys, and pressed") {
        val u = ui(); home(u); val want = u.seen.filter { it.usable }.map { it.id }.toSet(); val found = HashSet<String>(); val r = java.util.Random(2)
        repeat(1500) { u.key(listOf(Go.UP, Go.DOWN, Go.LEFT, Go.RIGHT)[r.nextInt(4)]); home(u); u.focus?.let { found += it } }; same(emptySet(), want - found, "never reached")
        u.focus = "jam"; u.key(Go.PRESS); same(true, home(u) is Ask.Jam)
    }
    case("what is scrolled out of sight is reached with the keys, and comes into view") {
        val u = ui(); fun draw() { u.begin(1280, 640, 1.3f); SettingsScreen().draw(u, Settings(), "", hidden = 2); u.end() }; draw(); val want = u.seen.filter { it.usable }.map { it.id }.toSet(); same(true, "show all" in want); val found = HashSet<String>(); val r = java.util.Random(3)
        repeat(3000) { u.key(listOf(Go.UP, Go.DOWN, Go.DOWN, Go.LEFT, Go.RIGHT)[r.nextInt(5)]); draw(); draw(); draw(); u.focus?.let { f -> found += f; val b = u.seen.first { it.id == f }.box; same(true, b.bottom > 60 && b.y < 640, "$f is chosen but out of sight at ${b.y}") } }; same(emptySet(), want - found, "never reached")
    }
    case("a screen reader is told what everything is and can press it") {
        val u = ui(); home(u); for (s in u.seen) same(true, s.says.isNotBlank(), "${s.id} says nothing"); same("45 percent learned", u.seen.first { it.id == "song a" }.state); same(u.seen.size, u.seen.map { it.id }.toSet().size, "names used twice"); u.use("gear"); same(true, home(u) is Ask.Gear)
    }
    case("targets are large enough, and stay on the screen, in every window and text size") {
        for ((w, h) in listOf(1600 to 900, 1280 to 800, 1500 to 1000, 2560 to 1080, 900 to 700)) for (size in listOf(1f, 1.3f)) { val u = ui(); home(u, w, h, size)
            for (s in u.seen.filter { it.usable }) { same(true, s.box.x >= -1 && s.box.right <= w + 1, "${s.id} runs off a $w by $h window at text $size: ${s.box.x}..${s.box.right}"); same(true, s.box.h >= 36 * u.unit && s.box.w >= 36 * u.unit, "${s.id} is small") } }
    }
    case("every other screen: large enough targets that stay on the screen, and words for a screen reader") {
        val key = fingersonfire.explore.Fit.SCALE
        val screens = mapOf<String, (Ui) -> Unit>(
            "practice" to { PlayBar().draw(it, Standing("Part C", true, 0.75, climbing = true, passes = listOf(.9 to .8), advice = Advice(null, "Slower.", 0.0, 1.0, 0.6), news = "News", held = "Play the 10", canHearBack = true)) }, "exploring" to { PlayBar().draw(it, Standing("Part C", false, 0.75, exploring = true, key = "C", about = About("A3", "fret 2", listOf("Bend.")), places = 3, instrument = "Lead", again = "1 of 3. Next"), 1f, Box(20f, 10f, 800f, 60f)) }, "sound" to { PlayBar().draw(it, Standing("Part C", false, 0.75, levels = listOf(Level("Song", 1f, 1.5f), Level("Bass", 1f, 1.5f), Level("", 0f, 0f, "One recording."))), 1f) }, "tuner" to { TuneScreen().draw(it, TuneScreen.View("In tune", "String 1 of 6.", listOf("D", "A", "D", "G", "B", "E"), List(6) { k -> fingersonfire.explore.Words.STRINGS[k] }, 0, List(6) { false }, "Pluck it and let it ring", 0, null, tunings = listOf("Standard", "Drop D"), tuning = "Drop D"), fingersonfire.scene.Look.CLASSIC) }, "tune song" to { TuneScreen().draw(it, TuneScreen.View("Tune the low E string to D", "This part is in Drop D. Your guitar was last in Standard. String 1 of 6.", listOf("D", "A", "D", "G", "B", "E"), List(6) { k -> fingersonfire.explore.Words.STRINGS[k] }, 0, List(6) { false }, "Pluck it and let it ring", 0, null, "The song sounds two half steps higher, at the same speed. Your guitar stays as it is."), fingersonfire.scene.Look.CLASSIC) }, "result" to { PlayBar().result(it, 0.9, 100, 5, null, false, null) },
            "jam" to { Jam().draw(it, Part.GUITAR, { key }, emptyList(), "", "", "A minor", "Clean", true, fingersonfire.scene.Look.CLASSIC) }, "gear" to { Locker().draw(it, listOf("Stage", "Guitar"), 0, listOf(GearCard("a", "One", "me", null, false)), 0, null) },
            "arcade" to { ArcadeScreen().draw(it, LOBBY) }, "arcade result" to { ArcadeBar().result(it, ArcadeBar.End("TOP OF THE TABLE", 127_970, 4, 95, List(5) { k -> "word $k" to k }, 38, 4, LOBBY.rows, 0, "ABC", "", Advice(null, "You rush: the notes come earlier and earlier through this part. Slower, and with the click on.", 0.0, 1.0, 0.6), 3f, "Expert, Lead, guitar")) },
            "arcade continue" to { ArcadeBar().fallen(it, 5.0, "Strum to go on") }, "arcade pause" to { ArcadeBar().paused(it) },
            "setup" to { CableSetup().draw(it, 0, 5, CableSetup.Step("T", "A", 0f, 0f, null, true, true)) }, "settings" to { SettingsScreen().draw(it, Settings(), "") })
        for ((name, draw) in screens) for ((w, h) in listOf(1600 to 900, 1280 to 800, 2560 to 1080, 1000 to 760)) for (size in if (name[0] in "at") listOf(1f, 1.3f, 1.5f) else listOf(1f, 1.3f)) { val u = ui(); u.begin(w, h, size); draw(u); u.end(); same(true, u.seen.any { it.usable }, name)
            for (s in u.seen) { same(true, s.says.isNotBlank(), "$name: ${s.id} says nothing"); if (s.usable) { same(true, s.box.x >= -1 && s.box.right <= w + 1 && s.box.y >= -1 && (name[0] !in "at" || s.box.bottom <= h + 1), "$name: ${s.id} runs off a $w by $h window at text $size: ${s.box.x}..${s.box.right}, ${s.box.y}..${s.box.bottom}"); if (name[0] in "at") for (o in u.seen) if (o.usable && o.id > s.id) same(false, min(o.box.right, s.box.right) - max(o.box.x, s.box.x) > 1 && min(o.box.bottom, s.box.bottom) - max(o.box.y, s.box.y) > 1, "$name: ${s.id} and ${o.id} overlap in a $w by $h window at text $size"); same(true, s.box.h >= 36 * u.unit / (if (name[0] in "at") size else 1f) - 0.5f, "$name: ${s.id} is small") } } }
    }
    case("a slider follows the finger and the keys, in steps") {
        val u = ui(); var v = 0.5f; fun draw() { u.begin(1000, 900); v = u.slider("s", "Speed", Box(100f, 100f, 400f, 60f), v, 0.25f, 1.5f, 0.05f, "x"); u.end() }
        draw(); u.press(480f, 140f); draw(); near(1.5, v.toDouble(), 0.051); u.release(480f, 140f); draw(); u.focus = "s"; val at = v; u.key(Go.LEFT); draw(); near(at - 0.05, v.toDouble(), 1e-3)
    }
}

/** screen <home|song> <width> <height> <page.html> [text size]: one screen as a web page. */
fun screenTool(a: List<String>) {
    val w = a[1].toInt(); val h = a[2].toInt(); val g = Recorder(w, h); val song = Feedpak.open(SampleSong.bytes); val art = PICTURES.read(song.cover()!!)!!; val u = Ui(g, AwtWriter); val cover = g.texture(art.width, art.height, art.rgba); val size = a.getOrNull(4)?.toFloat() ?: 1f
    if (a[0] != "practice" && a[0] != "exploring") g.begin(0, w, h, floatArrayOf(0f, 0f, 0f, 1f)) // the highway begins the frame itself
    u.begin(w, h, size)
    when (a[0]) {
        "home" -> Home().draw(u, SONGS.map { s -> if (s.id == "a") SongCard("a", s.title, s.artist, s.length, null, cover, s.learned) else s }, TODAY, "0x11…1111", "Real Tone Cable ready", null)
        "song" -> { val p = song.load(song.parts.first { it.id == "lead" }); val m = PartMap(p)
            val done = mapOf(m.pieces[0] to SongPage.Progress(Memory(1, 104), 0.98, 1.0), m.pieces[2] to SongPage.Progress(Memory(0, 99), 0.94, 1.0), m.pieces[4] to SongPage.Progress(Memory(), 0.71, 0.75))
            SongPage().draw(u, song.title, song.artist, cover, song.parts.map { Triple(it.id, it.name, it.problem) } + Triple("x", "7-string", "This part is for 7 strings. The highway has six."), "lead", p, m, done, 100) }
        "practice", "exploring" -> { val p = song.load(song.parts.first { it.id == "lead" }); val show = fingersonfire.scene.Show(p.strikes.size); val now = 17.0; p.strikes.forEachIndexed { k, s -> if (s.time <= now) { show.grades[k] = if (k % 7 == 3) fingersonfire.rules.Grade.MISSED else fingersonfire.rules.Grade.BLAZING; show.at[k] = s.time; show.streak = k % 7 } }; show.loop = 14.9 to 21.5; show.speed = 0.75; show.caption = "Part C"
            show.practising = true; if (a[0] == "exploring") { show.chosen = p.strikes.indexOfFirst { it.time > 17.4 }; show.grades.fill(null) }
            val sc = fingersonfire.scene.Screen(g, p, w, h, fingersonfire.scene.Gear(g, fingersonfire.scene.Worn(), PICTURES, fingersonfire.scene.Look.STORM)); sc.draw(now, now, show)
            val bar = PlayBar(); val chart = sc.chartAt.let { Box(it[0], it[1], it[2], it[3]) }
            if (a[0] == "exploring") { val k = show.chosen; bar.draw(u, Standing("Part C", false, 0.75, exploring = true, chord = "Fmaj7", next = "then C in 1.2 s", key = "C major", played = "A2", about = About(fingersonfire.explore.Words.title(p, k), fingersonfire.explore.Words.place(p.strikes[k].notes[0]), listOf("Slide to fret 9 without letting go.")), places = 4, place = "About fret 7", instrument = "Lead", again = "2 of 7. Next", looping = true), 1f, chart) }
            else bar.draw(u, Standing("Part C", true, 0.75, climbing = true, passes = listOf(.62 to .9, .71 to .85, .78 to .8, .84 to .75, .92 to .75, .95 to .75), advice = Advice(Cause.AFTER_MOVE, "The misses come just after your hand moves. Practise the move on its own.", 0.0, 1.0, 0.6), news = "92 %. Once more like that and it speeds up.", canHearBack = true), 1f, chart) }
        "result" -> { backdrop(u); PlayBar().result(u, 0.93, 41250, 58, -14.0, true, Advice(Cause.WEAK_STRING, "The G string is not ringing in this chord. Press it alone, then add the others.", 0.0, 1.0, 0.7)) }
        "jam" -> { val key = fingersonfire.explore.Key(9, true); val chord = setOf(9, 0, 4); Jam().draw(u, Part.GUITAR, { p -> val c = p % 12; if (c == 9) fingersonfire.explore.Fit.ROOT else if (c in chord) fingersonfire.explore.Fit.CHORD else if (c in key.scale) fingersonfire.explore.Fit.SCALE else fingersonfire.explore.Fit.TENSION }, listOf(Lit(3, 9, 0.1f), Lit(2, 7, 0.4f)), "Am7", "A  C  E  G", "A minor", "Crunch", true, fingersonfire.scene.Look.CLASSIC) }
        "tuner" -> TuneScreen().draw(u, TuneScreen.View("Tune the low E string to D", "Once more: one string's pull moves the others. String 1 of 6.", listOf("D", "A", "D", "G", "B", "E"), List(6) { fingersonfire.explore.Words.STRINGS[it] }, 0, List(6) { false }, "Tighten it: 7 cents to go", 1, -7.4, tunings = fingersonfire.explore.Words.TUNINGS.keys.toList(), tuning = "Drop D"), fingersonfire.scene.Look.CLASSIC)
        "gear" -> Locker().draw(u, listOf("Stage", "Character", "Guitar", "Notes", "Strike plates", "Effects"), 1, listOf(GearCard("0", "Nobody", "FingersOnFire", null, false), GearCard("1", "Chrome Robot", "0x22…2222", null, true), GearCard("2", "Bee", "hive.eth", null, false), GearCard("3", "Giant", "0x41…9f00", "It has more than 150000 triangles.", false), GearCard("4", "Member's Fox", "fox.eth", "Not in your account", false)), 0, null)
        "setup" -> CableSetup().draw(u, 4, 5, CableSetup.Step("Measure the delay", "Hold your guitar's pickups against the laptop's speaker, or against a headphone. Turn its volume up. You will hear 16 clicks.", 0.62f, 0.45f, "10 of 16 clicks heard so far.", true, false))
        "settings" -> SettingsScreen().draw(u, Settings(hearGuitar = true, guitarMs = 38), "Delay measured with the pickups: 38 ms")
    }
    u.end(); g.save(File(a[3]))
}
