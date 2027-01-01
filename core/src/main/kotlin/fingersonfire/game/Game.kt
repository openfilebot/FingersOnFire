package fingersonfire.game

import kotlin.math.abs
import kotlin.math.max
import fingersonfire.audio.Tone
import fingersonfire.chart.Part
import fingersonfire.chart.fill
import fingersonfire.explore.*
import fingersonfire.gfx.Gfx
import fingersonfire.own.Qr
import fingersonfire.rules.Arcade
import fingersonfire.rules.Level
import fingersonfire.rules.Table
import fingersonfire.scene.Scenery
import fingersonfire.time.ClockMap
import fingersonfire.ui.*

/**
 * The game: which screen is on, and what leads where. [frame] belongs to the drawing thread, as do the
 * functions for mouse, fingers and keys; [render] belongs to the audio thread and [heard] to the input thread.
 */
class Game(g: Gfx, private val host: Host) {
    private enum class At(val hears: Boolean = false) { HOME, SONG, PLAY(true), JAM(true), GEAR, SETUP(true), TUNE(true), SETTINGS, READING, ACCOUNT, WELCOME, REPORT, ARCADE }

    private val d = Desk(g, host)
    private val menu = MenuVoice(host)
    private val preview = SongPreview()
    private var focusEpoch = 0
    private var refused = false
    private val ui = d.ui
    private val gear = GearRoom(d)
    private val scenery = Scenery(g)
    private var at = if (host.store.read(MET) == null) At.WELCOME else At.HOME
    private var refreshing = false

    init { d.changed = { play?.settle() }; refresh() }

    // ---- sound, from its own threads
    /**
     * The next [n] frames of sound, interleaved. Returns how many have been made in all: the device's clock
     * readings, [Host.output], must be given in this count.
     */
    fun render(out: FloatArray, n: Int): Long {
        val made = d.render(out, n)
        if (host.previewAllowed) preview.render(out, n)
        menu.mix(out, n)
        return made
    }

    /** What the guitar's input brought in. Returns how much has come in all, the count for [Host.input]. */
    fun heard(x: FloatArray, n: Int): Long = d.input(x, n)

    // ---- what the player does
    fun point(x: Float, y: Float) { ui.point(x, y); d.pointerAt = d.seconds }
    /** [ns] is when it happened, on the system's clock. */
    fun press(x: Float, y: Float, ns: Long = 0) {
        ui.press(x, y)
        // A tap on the strike line plays; it should not bring up the controls over the notes.
        if (ns > 0 && play?.let { !it.exploring && !it.paused } == true && ui.seen.none { it.usable && x >= it.box.x && x < it.box.right && y >= it.box.y && y < it.box.bottom }) play?.touch(x, y, ns) else d.pointerAt = d.seconds
    }

    /** Another finger than the first. */
    fun touch(x: Float, y: Float, ns: Long) { play?.touch(x, y, ns) }

    /** A key that stands for a lane, from 0 on the left, for playing without a guitar. */
    fun strike(lane: Int, ns: Long) { play?.strike(lane, ns) }
    fun release(x: Float, y: Float) = ui.release(x, y)
    fun gone() = ui.leave()
    fun scroll(by: Float) { ui.scroll(by); d.pointerAt = d.seconds }
    fun key(k: Go) { ui.key(k); d.pointerAt = d.seconds }

    /** A screen reader pressing something, by its name in [seen]. */
    fun use(id: String) { ui.use(id); d.pointerAt = d.seconds }

    /** A screen reader moving a slider. */
    fun nudge(id: String, k: Go) { ui.focus = id; key(k) }
    val seen get() = ui.seen

    /** Keys that do one thing whatever has the focus. */
    enum class Quick { STOP_AND_GO, BACK_A_NOTE, ON_A_NOTE, SLOWER, FASTER, LOOP, SOUND }
    fun quick(q: Quick) {
        if (q != Quick.STOP_AND_GO) d.pointerAt = d.seconds
        play?.quick(q)
    }

    /** With a screen reader on, controls do not hide. */
    var reader = false

    /** The player went elsewhere: the song waits. */
    fun away() { focusEpoch++; preview.stop(); menu.stop(); play?.pause() }

    val settings get() = d.settings
    val playing get() = play != null
    var profile: FrameProfile? = null

    /** True on the first screen, where going back leaves the game. */
    val home get() = at == At.HOME || at == At.WELCOME

    // ---- each frame
    private var sizeSince = -1.0
    private var hearing = false

    /** Draws one frame, which will be seen at system time [ns]. */
    fun frame(width: Int, height: Int, ns: Long) {
        profile?.begin()
        val prior = at
        refused = false
        val now = ns / 1e9
        val dt = (now - d.seconds).coerceIn(0.0, 0.1).toFloat()
        d.seconds = now
        if (reader) d.pointerAt = now
        if (width != d.width || height != d.height) { d.width = width; d.height = height; sizeSince = now }
        // A window being dragged to another size changes every frame; what is costly waits until it rests.
        if (sizeSince >= 0 && now - sizeSince > 0.15) { sizeSince = -1.0; play?.resize() }
        d.listen(::hear)
        if (coverShelf !== host.source.cards) resetShelf(host.source.cards)
        // A stage is built between two frames, never inside one.
        starting?.let { starting = null; it() }
        if (at.hears != hearing) { hearing = at.hears; host.listen(hearing) }
        if (at != At.PLAY) {
            // First everything is made, then drawn: making something in between would upset the picture begun.
            val worn = d.gear()
            scenery.size(max(64, width / 2), max(64, height / 2))
            if (at == At.GEAR) gear.make()
            ui.scenery = scenery.draw(worn, now % 100_000, d.settings.lessMotion)
            if (at == At.GEAR) gear.draw()
        }
        ui.begin(width, height, d.settings.textSize)
        if (at != At.PLAY) d.g.begin(0, width, height, floatArrayOf(0.02f, 0.015f, 0.05f, 1f))
        val busy = d.busy ?: if (afterAudio != null) "Preparing audio" else null
        when (at) {
            At.HOME -> home(busy != null)
            At.SONG -> page(busy != null)
            At.ARCADE -> lobby(busy != null)
            At.PLAY -> play?.frame(ns, dt, profile)?.let(::over)
            At.JAM -> jam()
            At.GEAR -> { if (gear.frame()) at = At.HOME; gear.asked?.let { gear.asked = null; report = Reported(it.id, it.name, it.by, it.owner, At.GEAR); at = At.REPORT } }
            At.REPORT -> reporting()
            At.SETUP -> if (setup?.frame() != false) { setup = null; at = setupFrom }
            At.TUNE -> tuning()
            At.SETTINGS -> settingsPage()
            At.READING -> reading()
            At.ACCOUNT -> account()
            At.WELCOME -> Welcome().draw(ui)?.let { w -> if (w == Welcome.Wish.CALM) d.change(d.settings.copy(lessFlash = true, lessMotion = true)); host.store.write(MET, "1"); at = At.HOME }
        }
        if (busy != null || refreshing && at == At.HOME) waiting(if (host.wallet.asking) "Confirm in your wallet" else busy ?: "Looking for your songs", busy != null)
        ui.end()
        val selected = if (at == At.SONG || at == At.ARCADE && songId == lobbySong) song else null
        if (selected != null && selected.ready && host.previewAllowed && starting == null && afterAudio == null && d.settings.songLevel > 0f) {
            preview.select(selected, d.settings.songLevel)
        } else preview.stop()
        if (at.hears || d.settings.songLevel <= 0f) menu.stop()
        else if (refused && prior == at) menu.play(menu.refused, d.settings.songLevel)
        else if (prior != at && !prior.hears && prior != At.WELCOME) {
            when {
                prior == At.HOME || prior == At.SETTINGS && at == At.READING -> menu.play(menu.enter, d.settings.songLevel)
                at == At.HOME || prior == At.READING && at == At.SETTINGS -> menu.play(menu.back, d.settings.songLevel)
            }
        }
        if (at == At.HOME || at == At.ARCADE) restoreArt()
        profile?.end()
    }

    private fun waiting(what: String, stop: Boolean) {
        val u = ui.unit
        val b = Box((ui.width - 440 * u) / 2, ui.height - 92 * u, 440 * u, 58 * u)
        ui.panel(b, Colours.INK, 0.96f, corner = 14f, edge = 0.8f)
        val k = (d.seconds * 0.7 % 1).toFloat()
        ui.panel(Box(b.x + 16 * u + (b.w - 112 * u) * k, b.bottom - 9 * u, 80 * u, 3 * u), Colours.HOT, 1f, corner = 2f)
        ui.text(what, b.x + 20 * u, b.y + 15 * u, 17f, Colours.WHITE, bold = true, most = b.w - 130 * u)
        ui.tell("busy", what, b)
        if (stop && ui.button("give up", "Stop", Box(b.right - 92 * u, b.y + 8 * u, 80 * u, 40 * u), Ui.Look.QUIET, size = 15f)) {
            if (afterAudio != null) afterAudio = null else { host.wallet.stop(); d.giveUp() }
        }
    }

    private fun hear(x: FloatArray, n: Int, lost: Long) {
        when (at) {
            At.PLAY -> play?.input(x, n, lost)
            At.JAM -> free?.input(x, n)
            At.SETUP -> setup?.input(x, n)
            At.TUNE -> tuner?.input(x, n)
            else -> {}
        }
    }

    // ---- home
    private var tasks: List<Task>? = null

    private fun refresh() {
        if (refreshing) return
        refreshing = true
        d.away(null, { host.source.refresh() }) { tasks = null; gear.dress() }
        // Whatever comes of it, the player may ask again.
        d.away(null, {}) { refreshing = false }
    }

    private var choosingTuning = false
    private fun home(busy: Boolean) {
        val s = host.source
        if (NightDrive.ID !in covers) covers[NightDrive.ID] = NightDrive.cover().let { d.g.texture(it.width, it.height, it.rgba) }
        val all = songs()
        val today = tasks ?: d.progress.today(host.day(), all.filter { it.state == null }.map { it.id }.toSet()).also { tasks = it }
        val catalog = d.catalog
        val cards = catalog.select(all).map { c ->
            SongCard(c.id, c.title, c.artist, c.length, c.state, covers[c.id] ?: 0, d.progress.learned(c.id),
                c.sample, c.owner, catalog.liked(c.id), catalog.plays(c.id), catalog.tunings(c), c.published)
        }
        val view = Home(catalog.favorites, catalog.order, catalog.tuning, catalog.choices, choosingTuning)
        val ask = view.draw(ui, cards, today, s.account, host.cable, d.note ?: s.note, all.firstOrNull { it.id == d.scores.song && it.state == null }.let { c -> if (c == null) "Four levels, and a table for each." else "Last time: ${c.title}, ${d.scores.level.label}." }) ?: return
        if (busy) return
        when (ask) {
            is Ask.Song -> open(ask.id) {}
            is Ask.Heart -> catalog.toggle(ask.id)
            is Ask.Favorites -> catalog.showFavorites(ask.only)
            is Ask.Sort -> catalog.sort(ask.order)
            Ask.Tunings -> choosingTuning = !choosingTuning
            is Ask.Filter -> { catalog.filter(ask.name); choosingTuning = false }
            is Ask.Do -> begin(ask.task)
            Ask.Jam -> jamming()
            Ask.Tune -> tune(false, null, At.HOME, null)
            Ask.Arcade -> enter(all.firstOrNull { it.id == d.scores.song && it.state == null }?.id ?: all.first { it.state == null }.id, At.HOME)
            Ask.Gear -> at = At.GEAR
            Ask.Settings -> at = At.SETTINGS
            Ask.Cable -> { host.askForInput(); if (host.cableReady) setUp(At.HOME) }
            Ask.Account -> { d.note = null; at = At.ACCOUNT }
            Ask.Refresh -> refresh()
            else -> {}
        }
    }

    // ---- what others have published
    private class Reported(val id: String, val title: String, val by: String, val owner: String, val from: At)
    private var report: Reported? = null

    private fun reporting() {
        val r = report ?: return run { at = At.HOME }
        when (ReportScreen().draw(ui, r.title, r.by, host.reports.isNotEmpty(), d.note, r.id.takeIf { r.from == At.SONG })) {
            ReportScreen.Wish.BACK -> { d.note = null; at = r.from }
            ReportScreen.Wish.HIDE -> gone(r.id, r)
            ReportScreen.Wish.HIDE_ALL -> gone(if (r.owner.isEmpty()) r.id else "by ${r.owner}", r)
            ReportScreen.Wish.REPORT -> {
                fun safe(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
                val text = "What it is: ${r.title}, by ${r.by}\nIts number: ${r.id}\nIts publisher: ${r.owner}\n\nWhat is wrong with it:\n"
                if (!host.visit("mailto:${host.reports}?subject=${safe("Report: ${r.title}")}&body=${safe(text)}")) d.note = "No mail app on this device. Write to ${host.reports} and name ${r.id}."
            }
            null -> {}
        }
    }

    private fun gone(what: String, r: Reported) {
        d.hide(what)
        gear.undress()
        if (r.id == songId) { song = null; songId = "" }
        tasks = null
        d.note = null
        at = if (r.from == At.GEAR) At.GEAR else At.HOME
    }

    // ---- the account
    private var code = 0
    private var coded: String? = null

    private fun account() {
        val w = host.wallet
        val link = w.link
        if (link != coded) { coded = link; if (code > 0) d.g.free(code); code = link?.let(::picture) ?: 0 }
        val s = host.source
        when (AccountScreen().draw(ui, w.address, s.cards.count { it.state == null }, s.items.count { it.why == null }, code, d.busy != null && w.address == null, d.note)) {
            AccountScreen.Wish.Back -> { if (d.busy != null) { w.stop(); d.giveUp() }; d.note = null; at = At.HOME }
            AccountScreen.Wish.Connect -> d.away("Waiting for your wallet", { w.connect() }) { changed() }
            AccountScreen.Wish.Here -> link?.let { if (!host.visit(it)) d.note = "No wallet on this device takes the link. Scan the code with your phone instead." }
            AccountScreen.Wish.Leave -> { s.leave(); d.away(null, { w.leave() }) { changed() } }
            null -> {}
        }
    }

    /** The code as black squares on white, with the quiet edge a camera needs. */
    private fun picture(link: String): Int {
        val q = Qr(link)
        val n = (q.size + 8) * SQUARE
        val b = ByteArray(n * n * 4) { -1 }
        for (y in 0 until q.size * SQUARE) for (x in 0 until q.size * SQUARE) if (q.dark(x / SQUARE, y / SQUARE)) for (k in 0..2) b[((y + 4 * SQUARE) * n + x + 4 * SQUARE) * 4 + k] = 0
        return d.g.texture(n, n, b)
    }

    /** The account has changed: other songs, other gear. What was open of the last one is let go. */
    private fun changed() {
        if (songId != NightDrive.ID) { song = null; songId = "" }
        d.met.keys.removeAll { it != NightDrive.ID }
        for (k in covers.keys.filter { it != NightDrive.ID }) covers.remove(k)?.let(d.g::free)
        d.note = null
        tasks = null
        refresh()
    }

    /** One of today's tasks: its song, its part, and then its piece or all of it. */
    private fun begin(task: String) {
        val key = task.substringBefore('|')
        open(key.substringBeforeLast('/')) { s ->
            part = s.parts.indexOfFirst { it.info.id == key.substringAfterLast('/') }.coerceAtLeast(0)
            val k = s.maps[part].pieces.indexOfFirst { it.name == task.substringAfter('|') }
            if (k >= 0) practise(k) else through(false)
        }
    }

    // ---- a song
    /** The account's songs, and the one everyone has. */
    private val demo = SongCard(NightDrive.ID, NightDrive.TITLE, NightDrive.ARTIST, NightDrive.LENGTH, null, sample = true, tunings = listOf("Standard"))
    private fun songs() = host.source.cards.filter { !d.hides(it.id, it.owner) } + demo

    private var song: Opened? = null
        set(value) {
            if (field?.plain !== value?.plain) {
                preparing = null
                afterAudio = null
                audioError = null
            }
            field = value
        }
    private var songId = ""
    private var part = 0
    private var notes = 1f
    private val covers = LinkedHashMap<String, Int>()
    private var coverShelf: List<SongCard>? = null
    private val missingArt = HashSet<String>()
    private var readingArt = false

    /** A new index can reuse a record key with a new piece, or revoke access. */
    private fun resetShelf(cards: List<SongCard>) {
        coverShelf = cards
        d.catalog.resetTunings()
        if (cards.isNotEmpty()) d.away(null, { host.source.localTunings() }) { found ->
            if (host.source.cards === cards) d.catalog.updateTunings(found)
        }
        missingArt.clear()
        for (id in covers.keys.filter { it != NightDrive.ID }) covers.remove(id)?.let(d.g::free)
        if (songId != NightDrive.ID) { songId = ""; song = null }
    }

    /** The UI also lists offscreen items for accessibility. Decode visible covers only, one at a time. */
    private fun restoreArt() {
        if (readingArt || d.busy != null) return
        val shelf = coverShelf ?: return
        if (shelf.isEmpty()) return
        val prefix = if (at == At.HOME) "song " else "arcade "
        val visible = ui.seen.asSequence().filter {
            it.role == Role.ITEM && it.id.startsWith(prefix) && it.box.bottom > 0 && it.box.y < ui.height
        }.map { it.id.removePrefix(prefix) }.toSet()
        val id = visible.firstOrNull { key ->
            key != NightDrive.ID && key !in covers && key !in missingArt && shelf.any { it.id == key && it.state == null }
        } ?: return
        readingArt = true
        d.away(null, {
            try { host.source.cover(id) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        }) { art ->
            readingArt = false
            if (host.source.cards !== shelf || id in covers) return@away
            if (art == null) missingArt += id
            else {
                while (covers.size >= 48) {
                    val old = covers.keys.firstOrNull { it != NightDrive.ID && it !in visible && it != songId } ?: break
                    covers.remove(old)?.let(d.g::free)
                }
                covers[id] = d.g.texture(art.width, art.height, art.rgba)
            }
        }
    }
    private var news: String? = null

    private fun open(id: String, then: (Opened) -> Unit) {
        val card = songs().firstOrNull { it.id == id } ?: return
        if (card.state != null) { d.note = "${card.title}: ${card.state}."; refused = true; return }
        news = null
        song?.takeIf { id == songId }?.let { at = At.SONG; then(it); return }
        val needCover = id !in covers
        val shelf = host.source.cards
        val screen = at
        val epoch = focusEpoch
        fun reject() {
            if (at == screen && epoch == focusEpoch && (id == NightDrive.ID || shelf === host.source.cards)) refused = true
        }
        d.away("Opening ${card.title}", { if (id == NightDrive.ID) NightDrive.browse(d.rate, needCover) else host.source.browse(id, d.rate, needCover) }, failed = ::reject) { s ->
            if (id != NightDrive.ID && shelf !== host.source.cards) return@away
            if (s.parts.isEmpty()) { d.note = s.refused.firstOrNull()?.second ?: "This song has no part for guitar or bass."; reject(); return@away }
            song = s
            songId = id
            d.catalog.updateTunings(mapOf(id to s.parts.sortedBy { it.info.bass }.map { Words.tuning(it.info.tuning, it.info.bass) }.distinct()))
            notes = 1f
            part = s.parts.indices.maxByOrNull { k -> s.parts[k].info.let { p -> (if (p.id == "lead") 2 else 0) + if (p.bass) 0 else 1 } }!!
            s.cover?.let { if (id !in covers) covers[id] = d.g.texture(it.width, it.height, it.rgba) }
            d.met[id] = s.title to s.parts
            s.parts.forEachIndexed { k, p -> d.progress.part(id, p.info.id, s.title, p.info.name, s.maps[k].pieces.size, p.strikes.size) }
            at = At.SONG
            prepare(s)
            then(s)
        }
    }

    private fun page(busy: Boolean) {
        val s = song ?: return run { at = At.HOME }
        val p = s.parts[part]
        val map = s.maps[part]
        val done = d.progress[songId, p.info.id]?.pieces.orEmpty()
        val shown = map.pieces.mapNotNull { x -> done[x.name]?.let { x to SongPage.Progress(it.memory, it.best, it.speed) } }.toMap()
        val parts = s.parts.map { Triple(it.info.id, it.info.name, null as String?) } + s.refused.map { (n, why) -> Triple("no $n", n, why) }

        val status = audioError ?: news ?: d.note ?: if (!s.ready) "Preparing audio" else null
        val ask = SongPage().draw(ui, s.title, s.artist, covers[songId] ?: 0, parts, p.info.id, p, map, shown, host.day(), status, Words.tuning(p), notes, songId != NightDrive.ID, s.by) ?: return
        if (busy && !(afterAudio != null && ask == Ask.Back)) return
        when (ask) {
            Ask.Back -> { afterAudio = null; news = null; d.note = null; tasks = null; at = At.HOME }
            is Ask.PartOf -> { part = s.parts.indexOfFirst { it.info.id == ask.id }.coerceAtLeast(0); news = null }
            is Ask.Practise -> practise(ask.piece)
            is Ask.PlayAll -> through(ask.explore)
            Ask.Arcade -> enter(songId, At.SONG)
            is Ask.Notes -> notes = ask.share
            Ask.Tune -> if (s.by != 0) { song = s.plain; news = "The song sounds as it was recorded again." } else tune(p.info.bass, p, At.SONG, null)
            Ask.About -> { val c = host.source.cards.firstOrNull { it.id == songId }; report = Reported(songId, s.title, c?.artist ?: s.artist, c?.owner.orEmpty(), At.SONG); d.note = null; at = At.REPORT }
            else -> {}
        }
    }

    // ---- playing
    internal var play: Play? = null
        private set
    private var playFrom = At.SONG

    /** The chosen part, with all its notes or the share asked for. */
    private fun chosen(): Part { val s = song!!; val p = s.parts[part]; return if (notes > 0.95f) p else s.easier(p, notes.toDouble()) }

    private fun practise(k: Int): Unit = inTune({ chosen() }) {
        val s = song ?: return@inTune
        val piece = s.maps[part].pieces[k]
        val span = piece.places[0]
        val known = d.progress[songId, s.parts[part].info.id]?.pieces?.get(piece.name)
        // What was learned is only checked; the rest begins where it last went well.
        val speed = when { known == null -> 0.7; known.memory.learned -> 1.0; known.best >= 0.8 -> known.speed.coerceAtMost(1.0); else -> max(0.5, known.speed - 0.15) }
        start(At.SONG) { Play(d, s, songId, part, chosen(), span.from, span.to, piece.name, false, false, speed, span.from, notes > 0.95f) }
    }

    private fun through(explore: Boolean, from: Double? = null): Unit = inTune({ if (explore) null else chosen() }) {
        val s = song ?: return@inTune
        val p = chosen()
        // From just before the first note, not through a long silence.
        val a = max(0.0, (p.strikes.firstOrNull()?.time ?: 0.0) - 1.5)
        start(At.SONG) { Play(d, s, songId, part, p, if (explore) 0.0 else a, p.length, null, true, explore, 1.0, from ?: a, notes > 0.95f) }
    }

    // Serialize large mixes. Skip obsolete queued jobs; never interrupt a running platform codec.
    private val audioLane = Any()
    @Volatile private var preparing: Opened? = null
    private var afterAudio: (() -> Unit)? = null
    private var audioError: String? = null

    private fun prepare(selected: Opened) {
        val base = selected.plain
        if (base.ready || preparing === base) return
        audioError = null
        preparing = base
        d.away(null, {
            try {
                synchronized(audioLane) { if (preparing === base) base.prepare() }
                null
            } catch (e: fingersonfire.chart.FormatException) {
                e.message ?: "The song's sound could not be opened."
            } catch (_: OutOfMemoryError) {
                "Not enough memory for this song's audio."
            } catch (_: Exception) {
                "The song's audio could not be prepared."
            }
        }) { failure ->
            if (preparing !== base || song?.plain !== base) return@away
            preparing = null
            audioError = failure
            val next = afterAudio
            afterAudio = null
            if (failure == null && base.ready && next != null) starting = next
        }
    }

    private var starting: (() -> Unit)? = null
    private fun start(back: At, make: () -> Play) {
        val selected = if (back == At.JAM) null else song
        val launch = {
            if (selected == null || selected === song) {
                leave(); play = make(); playFrom = back; at = At.PLAY; news = null; d.note = null
            }
        }
        if (selected == null || selected.ready) starting = launch
        else { afterAudio = launch; prepare(selected) }
    }

    private fun leave() { play?.close(); play = null }

    private fun over(o: Out) {
        leave()
        at = playFrom
        when (o) {
            Out.Leave -> {}
            is Out.Learned -> news = o.news
            is Out.Other -> open(o.song) { part = o.part.coerceIn(it.parts.indices); through(true, o.at) }
        }
    }

    // ---- the arcade
    private var lobbySong = ""
    private var lobbyFrom = At.HOME
    /** Keys instead of a guitar: as the player chose, or by what is plugged in. */
    private var keysChosen: Boolean? = null
    private val byKeys get() = keysChosen ?: !host.cableThere
    /** The chosen part at every level, once they are made. */
    private var hard: List<Part>? = null
    private var hardOf: Any? = null

    private fun enter(id: String, from: At) { lobbyFrom = from; toLobby(id) }

    private fun toLobby(id: String) { lobbySong = id; d.note = null; at = At.ARCADE; if (id != songId || song == null) open(id) { at = At.ARCADE } }

    private fun lobby(busy: Boolean) {
        val s = song?.takeIf { songId == lobbySong }
        val p = s?.parts?.get(part)
        if (s != null && p != null && hardOf != p) {
            hardOf = p
            hard = null
            d.away(null, { Level.entries.map { if (it == Level.EXPERT) p else s.easier(p, it.share) } }) { if (hardOf == p) hard = it }
        }
        val parts = hard.takeIf { hardOf == p }
        val c = d.scores
        val card = songs().firstOrNull { it.id == lobbySong }
        val chosen = parts?.get(c.level.ordinal)
        fun best(l: Level) = if (p == null) null else c.of(songId, p.info.id, l, byKeys).firstOrNull()
        val tuning = if (p == null || byKeys) "" else if (s.by != 0) "Moved to fit your guitar" else Words.tuning(p).let { if (it == "Standard") "" else it }
        val v = Lobby(
            songs().filter { it.state == null }.map { SongCard(it.id, it.title, it.artist, it.length, null, covers[it.id] ?: 0) }, lobbySong, s?.title ?: card?.title.orEmpty(), s?.artist ?: card?.artist.orEmpty(),
            s?.parts?.map { it.info.id to it.info.name } ?: emptyList(), p?.info?.id.orEmpty(),
            Level.entries.map { l -> Lobby.Choice(l.label, parts?.get(l.ordinal)?.let { "${it.strikes.size} notes" } ?: "", best(l)?.stars ?: 0, best(l)?.points ?: 0) }, c.level.ordinal,
            if (chosen == null || p == null) emptyList() else Table.of(c.of(songId, p.info.id, c.level, byKeys), Arcade.most(chosen)), byKeys, c.noFail, tuning, c::stars, audioError ?: d.note ?: if (s?.ready == false) "Preparing audio" else null, chosen != null && !busy, d.seconds,
        )
        val w = ArcadeScreen().draw(ui, v)
        if (afterAudio != null) {
            if (w != ArcadeScreen.Wish.Back && w !is ArcadeScreen.Wish.Song) return
            afterAudio = null
        }
        when (w) {
            ArcadeScreen.Wish.Back -> { d.giveUp(); d.note = null; tasks = null; news = null; at = if (lobbyFrom == At.SONG && s != null) At.SONG else At.HOME }
            ArcadeScreen.Wish.Learn -> if (s != null) { d.note = null; at = At.SONG }
            is ArcadeScreen.Wish.Song -> { d.giveUp(); toLobby(w.id) }
            is ArcadeScreen.Wish.Part -> part = s?.parts?.indexOfFirst { it.info.id == w.id }?.coerceAtLeast(0) ?: part
            is ArcadeScreen.Wish.Level -> c.chose(c.song, Level.entries[w.k], c.noFail)
            is ArcadeScreen.Wish.NoFail -> c.chose(c.song, c.level, w.on)
            is ArcadeScreen.Wish.Keys -> keysChosen = w.on
            ArcadeScreen.Wish.Start -> if (chosen != null) run()
            null -> {}
        }
    }

    /** Starts a run with what was chosen, once the guitar is in tune for it. */
    private fun run() {
        val l = d.scores.level
        val keys = byKeys
        d.scores.chose(songId, l, d.scores.noFail)
        fun part() = song?.let { s -> s.parts[part].let { if (l == Level.EXPERT) it else s.easier(it, l.share) } }
        fun go() {
            val s = song ?: return
            val p = part() ?: return
            val a = max(0.0, (p.strikes.firstOrNull()?.time ?: 0.0) - 1.5)
            start(At.ARCADE) { Play(d, s, songId, part, p, a, p.length, null, true, false, 1.0, a, false, Arcade(p, l, d.scores.noFail), keys) }
        }
        if (keys) go() else inTune(::part, then = ::go)
    }

    /** Letters are being typed, for the table. */
    val spelling get() = play?.spelling == true
    fun type(c: Char) { play?.type(c) }

    // ---- free playing
    private var free: Capture? = null
    private var freeOpens = Part.GUITAR

    private fun jamming() = inTune({ null }, bass = false) { playFreely(); d.chain.tone = Tone.BUILT_IN[tone]; at = At.JAM }

    /** Listens for a guitar in the tuning it was last given. */
    private fun playFreely() {
        val i = d.strung(false).info(false)
        freeOpens = Part.GUITAR.mapIndexed { s, v -> v + i.tuning[s] }
        free = Capture(d.rate, i, ::playedFree).also { it.threshold = d.threshold }
    }
    private var key = Key(9, true)
    private var said = ""
    private var saidNotes = ""
    private var chord: Chord? = null
    private val lit = ArrayList<Triple<Int, Int, Double>>()
    private var tone = 0

    private fun playedFree(n: Played) {
        val weights = DoubleArray(12).also { w -> n.pitches.forEach { w[it % 12] += 1.0 } }
        chord = if (n.pitches.map { it % 12 }.toSet().size >= 3) Harmony.chordOf(weights, n.pitches.first() % 12) else null
        said = chord?.name ?: if (n.pitches.size == 1) Words.pitch(n.pitches[0]) else n.pitches.joinToString(" ") { Harmony.name(it) }
        saidNotes = n.pitches.joinToString("  ") { Harmony.name(it) }
        Fretting(freeOpens).place(listOf(n.at to n.pitches)).single()?.forEach { lit += Triple(it.string, it.fret, d.seconds) }
    }

    private fun jam() {
        lit.removeAll { d.seconds - it.third > 1.2 }
        val now = chord ?: Chord(key.root, if (key.minor) Chord.Kind.MINOR else Chord.Kind.MAJOR)
        val wish = Jam().draw(ui, freeOpens, { p -> val c = p % 12; if (c == now.root) Fit.ROOT else if (c in now.notes) Fit.CHORD else if (c in key.scale) Fit.SCALE else Fit.TENSION },
            lit.map { Lit(it.first, it.second, (d.seconds - it.third).toFloat()) }, said, saidNotes, key.name, Tone.BUILT_IN[tone].name, free?.last?.isNotEmpty() == true, d.strings, d.settings.leftHanded)
        when (wish) {
            Jam.Wish.Back -> { free?.forget(); free = null; said = ""; saidNotes = ""; chord = null; at = At.HOME }
            Jam.Wish.Tune -> tune(false, null, At.JAM, null)
            Jam.Wish.Replay -> free?.asPart()?.let { p ->
                val a = max(0.0, p.strikes.first().time - 0.2)
                start(At.JAM) { Play(d, null, "", 0, p, a, p.length, null, false, false, 0.8, a) }
            }
            is Jam.Wish.Key -> key = Key((key.root + wish.by + 12) % 12, key.minor)
            Jam.Wish.Minor -> key = Key(key.root, !key.minor)
            Jam.Wish.Tone -> { tone = (tone + 1) % Tone.BUILT_IN.size; d.chain.tone = Tone.BUILT_IN[tone] }
            null -> {}
        }
    }

    // ---- the cable, tuning, settings and reading
    private var setup: Setup? = null
    private var setupFrom = At.SETTINGS
    private fun setUp(from: At) { setup = Setup(d) { stringsChecked += false }; setupFrom = from; at = At.SETUP }
    private var tuner: TuneUp? = null
    private var tuneFrom = At.HOME
    private var tuned: (() -> Unit)? = null

    private var wanted: () -> Part? = { null }
    /** Which have been heard in tune, string by string, since the app was opened: false the guitar, true the bass. Not kept. */
    internal val stringsChecked = HashSet<Boolean>()

    private fun tune(bass: Boolean, p: Part?, back: At, then: (() -> Unit)?) { tuner = TuneUp(d, bass, p, then != null); tuneFrom = back; tuned = then; d.note = null; at = At.TUNE }

    /**
     * Before the guitar is listened to. The first time since the app was opened, and whenever it is not tuned as
     * [part] wants it, that comes first and [then] after. The song may already have been moved to fit; whether that
     * still fits is asked again each time. A cable that still waits for the player's permission counts: the tuning
     * screen is where it is waited for. [bass] is the chosen part's, unless no song is meant.
     */
    private fun inTune(part: () -> Part?, bass: Boolean? = song?.let { it.parts[this.part].info.bass }, then: () -> Unit) {
        if (!host.cableThere) return then()
        if (bass == null) return
        fun fits(p: Part) = Change(d.strung(p.info.bass), Strung.of(p), p.used).none
        var p = part()
        if (p != null && !fits(p)) { song = song?.plain; p = part() ?: return then() }
        if (bass in stringsChecked && (p == null || fits(p))) return then()
        wanted = part
        tune(bass, p, at.takeIf { it != At.TUNE && it != At.PLAY } ?: At.SONG, then)
    }

    private fun tuning() {
        val t = tuner ?: return run { at = At.HOME }
        val out = t.frame() ?: return
        if (t.verified) stringsChecked += t.bass
        val then = tuned
        val again = wanted
        tuner = null
        tuned = null
        at = tuneFrom
        if (tuneFrom == At.JAM) playFreely()
        when (out) {
            TuneUp.Out.Back, TuneUp.Out.Skip -> {}
            TuneUp.Out.Ready -> then?.invoke()
            // The moved song is asked about like any other: the strings may still have to be heard.
            is TuneUp.Out.Move -> song?.let { s -> d.away("Moving the song", { s.moved(out.by) }) { song = it; if (then != null) inTune(again, then = then) else news = "The song now sounds ${Words.steps(out.by)} ${if (out.by > 0) "higher" else "lower"}, to fit your guitar." } }
        }
    }

    private var sure = false
    private var page = Page.PRIVACY
    private enum class Page { PRIVACY, NOTICES, LAB, KEYS }

    private fun settingsPage() {
        val w = SettingsScreen().draw(ui, d.settings, d.delayBy.ifEmpty { "Not set up yet." }, sure, d.hidden.size) ?: return
        if (w != SettingsScreen.Wish.Forget) sure = false
        when (w) {
            SettingsScreen.Wish.Back -> at = At.HOME
            is SettingsScreen.Wish.Change -> d.change(w.to)
            SettingsScreen.Wish.Cable -> setUp(At.SETTINGS)
            SettingsScreen.Wish.Forget -> if (sure) { d.progress.forget(); d.scores.forget(); d.catalog.clearPlays(); tasks = null; sure = false } else sure = true
            SettingsScreen.Wish.Privacy -> { page = Page.PRIVACY; at = At.READING }
            SettingsScreen.Wish.Notices -> { page = Page.NOTICES; at = At.READING }
            SettingsScreen.Wish.ShowAll -> { d.hide(null); tasks = null }
            SettingsScreen.Wish.Keys -> { page = Page.KEYS; at = At.READING }
            SettingsScreen.Wish.Lab -> { page = Page.LAB; frames = 0; late = 0; last = 0.0; at = At.READING }
        }
    }

    private fun reading() {
        val u = ui.unit
        backdrop(ui)
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f) || ui.back) at = At.SETTINGS
        ui.heading(when (page) { Page.PRIVACY -> "Privacy"; Page.NOTICES -> "Notices"; Page.LAB -> "Latency lab"; Page.KEYS -> "Keys" }, 150 * u, 36 * u, 26f)
        val text = when (page) { Page.PRIVACY -> host.privacy(); Page.NOTICES -> host.notices(); Page.LAB -> lab(); Page.KEYS -> KEYS }
        val sheet = Box(36 * u, 90 * u, minOf(ui.width - 72 * u, 940 * u), ui.height - 114 * u)
        ui.panel(sheet, Colours.INK, 0.88f, corner = 16f, edge = 0.2f)
        ui.scroll("reading $page", sheet.inset(12 * u)) { b ->
            ui.tell("text", text, b)
            var y = b.y + 10 * u
            // A short line without a full stop is a heading.
            for (l in text.split('\n')) y += if (l.isEmpty()) 14 * u else if (l.length < 60 && l.last() !in ".:,;") ui.words(l, b.x + 20 * u, y, b.w - 50 * u, 19f, Colours.GOLD) + 2 * u else ui.words(l, b.x + 20 * u, y, b.w - 50 * u, 17f)
            y - b.y + 24 * u
        }
        ui.settle()
    }

    private var frames = 0
    private var late = 0
    private var last = 0.0
    private var usual = 1 / 60.0

    /** What the game can say about its own timing, as measured. */
    private fun lab(): String {
        if (last > 0) { frames++; val gap = d.seconds - last; usual = if (frames == 1) gap else minOf(usual * 1.0002, gap.coerceAtLeast(0.002)); if (gap > 1.5 * usual) late++ }
        last = d.seconds
        fun clock(name: String, c: ClockMap) = if (!c.fitted) "$name clock: no readings yet." else "$name clock: ${c.pairs} readings. Jumps followed: ${c.steps}${if (c.steps > 0) ", the last of %.1f ms".fill(abs(c.lastStepMs)) else ""}."
        return listOf(
            clock("Sound", host.output), clock("Guitar", host.input), "",
            "Guitar delay in use: ${d.settings.guitarMs} ms. ${d.delayBy.ifEmpty { "Not measured yet" }}.", "Screen delay in use: ${d.settings.screenMs} ms.", "",
            "Frames drawn on this page: $frames, of which late: $late.", "A pluck counts from ${"%.2f".fill(d.threshold * 100)} % of full scale.", "",
            "Notes are judged by the moment the string was struck, not by when the game noticed it. The readings above are what the device reports. Only the pickup test measures the whole way, from the speaker through the guitar and the cable.",
        ).joinToString("\n")
    }

    companion object {
        /** Set once the welcome has been read. */
        private const val MET = "met"
        private val KEYS = """
            Everywhere
            Arrows and Tab move from one thing to the next. Enter presses it. Escape goes back.

            While a song is on
            Space stops it and lets it go on.
            Minus and equals: slower and faster.
            Comma and full stop: one note back and on while exploring, one piece back and on while practising.
            L goes round the piece that is playing. S opens the sound levels.
            On the song chart, drag to loop a stretch, or press to jump there.

            Without a guitar
            The keys 1 to 6 strike the six strings, the low one first, and so does a tap on a string where it crosses the fretboard. A chord wants all its strings. In practice this is for trying a song, and does not count as learned. In the arcade it counts, on a table of its own.

            In the arcade
            Enter starts, goes on when energy has run out, and puts your letters on the table. Type the letters, or choose them with the arrows. Escape stops the song for a while.
        """.trimIndent()
        /** Pixels a side of each square of a code. */
        private const val SQUARE = 8
        val SLOTS = listOf("Stage", "Character", "Guitar", "Notes", "Strike plates", "Effects")
    }
}
