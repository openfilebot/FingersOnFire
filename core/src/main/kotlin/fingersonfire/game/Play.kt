package fingersonfire.game

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import fingersonfire.audio.*
import fingersonfire.chart.Part
import fingersonfire.chart.ToneChange
import fingersonfire.chart.Beat
import fingersonfire.chart.fill
import fingersonfire.explore.*
import fingersonfire.gfx.Lent
import fingersonfire.listen.Tape
import fingersonfire.practice.*
import fingersonfire.rules.Arcade
import fingersonfire.rules.Entry
import fingersonfire.rules.Grade
import fingersonfire.rules.Level as Hard
import fingersonfire.rules.Score
import fingersonfire.rules.Table
import fingersonfire.scene.Run
import fingersonfire.scene.Screen
import fingersonfire.scene.Show
import fingersonfire.time.SongClock
import fingersonfire.ui.*

/** Sorted beats. A skip uses only the last bar in (before, t], including ties at t. */
internal inline fun List<Beat>.crossedBar(before: Double, t: Double, visit: (Double, Double) -> Unit) {
    if (t <= before) return
    var lo = 0
    var hi = size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].time <= t) lo = mid + 1 else hi = mid
    }
    if (lo == size) return // No following bar to determine the duration.
    for (i in lo - 1 downTo 0) {
        val start = this[i]
        if (start.time <= before) return
        if (start.bar < 0) continue
        for (j in lo until size) {
            val next = this[j]
            if (next.bar >= 0) {
                visit(start.time, next.time - start.time)
                return
            }
        }
        return
    }
}

/** The song's tone bank stays fixed while playback can switch parts or seek in either direction. */
internal class SongTones(private val bank: Map<String, Tone>) {
    private val guitar = bank.values.firstOrNull { !it.forBass }
    private val bass = bank.values.firstOrNull { it.forBass } ?: Tone.BASS
    private var checked: List<ToneChange>? = null
    private var ordered = false

    fun at(part: Part, now: Double): Tone? {
        val changes = part.tones
        if (checked !== changes) {
            ordered = (1 until changes.size).all { changes[it - 1].time <= changes[it].time }
            checked = changes
        }
        val name = if (ordered) {
            // Upper bound: the last change wins when several share a timestamp.
            var lo = 0
            var hi = changes.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (changes[mid].time <= now) lo = mid + 1 else hi = mid
            }
            if (lo == 0) null else changes[lo - 1].name
        } else changes.lastOrNull { it.time <= now }?.name
        return (if (name != null) bank[name] else null) ?: if (part.info.bass) bass else guitar
    }
}

/** What a song that is on asks of the rest of the game. */
internal sealed interface Out {
    object Leave : Out
    /** Learned: back to the song's page with [news]. */
    class Learned(val news: String) : Out
    class Other(val song: String, val part: Int, val at: Double) : Out
}

/**
 * A song that is on: practised in a loop, explored freely, or played through. One is turned into another
 * without stopping, at the same place.
 *
 * [song] is null for something that was just played and has no song to it.
 */
internal class Play(private val d: Desk, private val song: Opened?, private val id: String, private var at: Int, part: Part, private var from: Double, private var to: Double, private var piece: String?, private var whole: Boolean, exploring: Boolean, startSpeed: Double, startAt: Double, private val every: Boolean = true, private var arcade: Arcade? = null, private val byKeys: Boolean = false) {
    private val rate = d.rate
    private val ui = d.ui
    private val clock = SongClock(rate)
    private val mix = song?.mix ?: Mix(listOf(Pcm(rate, ShortArray(((part.length + 1) * rate).toInt() * 2))))
    private val player = Player(mix, part.beats, clock, 2.0.pow((song?.by ?: 0) / 1200.0))

    /** The part as the chart has it, and as it is played now: perhaps elsewhere on the neck. */
    private var home = part
    var part = part
        private set
    private var map = PartMap(part)
    private var lent = Lent(d.g)
    private var screen = Screen(lent, part, d.width, d.height, d.gear(), d.strings, d.neck)
    var show = Show(part.strikes.size)
        private set

    /** The input frame at which the session began to listen. */
    private var base = d.heard
    var session = listener()
        private set
    private var ear = Capture(rate, part.info, ::played)
    var exploring = exploring
        private set
    var speed = startSpeed
        private set
    var paused = false
        private set
    private var pausedAt = 0.0
    private var runUp = -1.0
    /** The song time on the picture. */
    var now = startAt
        private set
    private var score = Score()
    private val passes = ArrayList<Pair<Double, Double>>()
    private var advice: Advice? = null
    var news: String? = null
        private set
    private var newsUntil = 0.0
    var held: Int? = null
        private set
    private val offs = ArrayList<Double>()
    private var partial = startAt > from + 0.1
    private var result: (() -> Turn?)? = null
    private var resultAt = 0.0
    private var barShown = 1f
    private var mixing = false
    private var neck = false
    private var looping = !whole
    private var out: Out? = null

    private fun listener() = Session(part, player, clock, rate) { f -> d.heardAt((f + base).toDouble()) }.also { base = d.heard; it.threshold = d.threshold; if (byKeys || !d.host.canHear) { it.keys = d::heardNow; it.strict = arcade != null } }

    /** Takes over the settings, also while playing. */
    fun settle() {
        val s = d.settings
        screen.road.let { r ->
            r.leftHanded = s.leftHanded; r.pace = 14f * s.roadSpeed; r.plain = s.contrast; r.still = s.lessMotion; r.calm = s.lessFlash
            // Practice is looked at for an hour: calmer than a song played for show.
            r.amount = s.effects * if (whole) 1f else 0.6f
            d.effects?.let { e -> r.effects = r.effects + e }
        }
        player.level = s.songLevel
        session.threshold = d.threshold
        ear.threshold = d.threshold
    }

    /** Begins practising, exploring or playing at [t]. */
    private fun go(t: Double) {
        held = null; paused = false; advice = null; hearing = false; take = null
        show.practising = !whole || exploring
        show.quiet = exploring
        show.loop = if (exploring && !looping || whole) null else from to to
        show.caption = piece ?: part.info.name
        show.chosen = -1
        show.speed = speed
        arcade?.let(::curtain)
        screen.road.amount = d.settings.effects * if (whole && !exploring) 1f else 0.6f
        if (exploring) { session.stop(); player.speed(speed); if (looping) player.loop(from, to) else player.endLoop(); player.play(t) }
        else { session.climbing = climbing && !whole; session.practise(from, to, speed, t, once = whole) }
    }

    fun close() { player.stop(); d.onAir = null; lent.close() }

    /** The window has another size now. */
    fun resize() { lent.close(); lent = Lent(d.g); screen = Screen(lent, part, d.width, d.height, d.gear(), d.strings, d.neck); settle() }

    /** Stops for a while, because the player is elsewhere. */
    fun pause() {
        if (paused || held != null || result != null || ending != null) return
        paused = true
        pausedAt = now
        if (exploring || hearing) player.stop() else session.pause()
    }

    private fun resume() {
        if (!paused) return
        show.chosen = -1
        if (exploring) { paused = false; if (looping) player.loop(from, to) else player.endLoop(); player.play(if (pausedAt >= part.length - 0.1) from else pausedAt) }
        else if (hearing) { hearing = false; go(from) }
        else { session.resume(pausedAt); paused = false; runUp = d.seconds + 0.5 }
    }

    // ---- what comes in
    private var long: Tape? = null
    fun input(x: FloatArray, n: Int, lost: Long) {
        base += lost
        if (exploring) { ear.input(x, n); return }
        val t = long ?: Tape(rate, KEEP + 3).also { t -> long = t; longFrom = d.heard }
        if (lost > 0) { longFrom += lost; take = null }
        t.write(x, n)
        session.input(x, n)
    }
    private var longFrom = 0L

    private var said = ""
    private var saidAt = -9.0
    private val lit = ArrayList<Triple<Int, Int, Double>>()
    private fun played(p: Played) {
        said = p.pitches.joinToString(" ") { if (p.pitches.size == 1) Words.pitch(it) else Harmony.name(it) }
        saidAt = d.seconds
        Fretting(Words.opens(part)).place(listOf(p.at to p.pitches)).single()?.forEach { lit += Triple(it.string, it.fret, d.seconds) }
    }

    // ---- each frame
    fun frame(ns: Long, dt: Float, profile: FrameProfile? = null): Out? {
        val waiting = held
        val t = if (waiting != null) part.strikes[waiting].time else if (paused) pausedAt else clock.at(d.shownAt(ns))
        // Back by a run-up after a pause is not a new pass.
        if (t < now - 0.4 && !exploring && d.seconds > runUp) again()
        if (whole && !exploring) overdrive(now, t)
        now = t
        for (e in session.update()) when (e) {
            is Session.Struck -> struck(e)
            is Session.Waits -> { held = e.strike; if (e.strike != null) show.streak = 0 }
            is Session.PassDone -> passed(e)
        }
        hearOn()
        guideAhead()
        tone()
        if (exploring && !paused && !looping && now > part.length + 0.3) { pause(); pausedAt = part.length }
        out?.let { return it }
        show.speed = speed
        arcade?.let(::hud)
        profile?.drawing()
        screen.draw(now, d.seconds % 1000, show, profile)
        arcade?.let { floor(it, dt); ui.settle(); return out }
        val r = result
        if (r != null) { if (d.seconds > resultAt) r()?.let(::turn); ui.settle(); return out }
        if (exploring) look()
        val want = if (paused || held != null || mixing || d.seconds - d.pointerAt < if (exploring) 5.0 else 3.0) 1f else 0f
        barShown += (want - barShown) * (1 - exp(-dt * 10))
        val c = screen.chartAt
        if (exploring && neck) neckView()
        PlayBar().draw(ui, standing(), barShown, song?.let { Box(c[0], c[1], c[2], c[3]) })?.let(::turn)
        if (exploring) scrub()
        ui.settle()
        return out
    }

    /** The loop has come round: a clean road for the next pass. */
    private fun again() {
        for (k in part.strikes.indices) if (part.strikes[k].time > now - 60) show.grades[k] = null
        if (!whole) show.streak = 0
    }

    private fun overdrive(before: Double, t: Double) {
        val score = arcade?.score ?: score
        if (score.at(t)) { show.driving = false; show.driveEnd = t }
        if (score.readyForBar) part.beats.crossedBar(before, t) { start, length ->
            if (score.bar(start, length)) { show.driving = true; show.driveAt = start }
        }
        show.charge = score.charge
        show.times = score.times
    }

    private fun struck(e: Session.Struck) {
        var r = e.result
        val run = arcade
        // In the arcade, standing still costs energy: once the guitar has been heard, silence is the player's own.
        if (run != null && r.grade == Grade.UNHEARD) {
            if (run.judged > 0 && (byKeys || d.host.cableReady)) r = fingersonfire.rules.Result(r.strike, Grade.MISSED, null, r.struck, null)
            else if (++unheard == 6) call("NO SIGNAL", 2)
        }
        if (r.grade == Grade.UNHEARD) return
        val k = r.strike
        show.grades[k] = r.grade
        show.at[k] = now
        show.known[k] = if (r.hit) show.known[k] + 1 else 0
        val a = arcade
        if (a != null) { a.add(r); a.score.let { show.streak = it.streak; show.times = it.times; show.charge = it.charge }; show.score = a.points; if (a.energy.empty && fallenAt < 0) fall() }
        else if (whole) { score.add(r); show.score = score.points; show.streak = score.streak; show.times = score.times; show.charge = score.charge }
        else if (r.hit) show.streak++ else show.streak = 0
        outOfTune(r)
        r.offMs?.let { offs += it; show.landed[k] = (show.landed[k].orEmpty() + it.toFloat()).takeLast(5) }
    }

    /** By string, how far what was heard lay from what was wanted on its last single notes, and at which fret. */
    private val apart = Array(6) { ArrayDeque<Pair<Int, Int>>() }
    private var warned = false

    /** The same distance on one string again and again, whatever the fret, is the string and not the hand. */
    private fun outOfTune(r: fingersonfire.rules.Result) {
        val n = part.strikes[r.strike].notes.singleOrNull() ?: return
        val off = if (r.hit) 0 else (r.instead ?: return) - part.pitch(n)
        val a = apart[n.string]
        a.addLast(off to n.fret)
        if (a.size > 4) a.removeFirst()
        if (warned || off == 0 || abs(off) > 7 || a.size < 4 || a.any { it.first != off } || a.map { it.second }.toSet().size < 2) return
        warned = true
        say("Your ${Words.STRINGS[n.string]} string sounds ${Words.steps(off * 100)} ${if (off > 0) "high" else "low"} on every note. Is it the tuning? This part is ${Strung.of(part).said(part.info.bass)}.", 9.0)
    }

    /** Notes struck by keys or fingers since the pass began: fun, and a help to some, but no proof of a skill. */
    private var keyed = 0

    /** Only as lanes do the strings change sides for a left-handed player. */
    private val turned get() = d.settings.leftHanded && d.neck == Screen.Neck.LANES

    /** A key for [lane], from 0 on the left, struck at system time [ns]. */
    fun strike(lane: Int, ns: Long) {
        if (exploring || result != null || ending != null || paused || lane !in 0..5) return
        val o = d.host.output
        if (session.press(fingersonfire.chart.Lanes.of(lane, turned), if (o.fitted) o.frameAt(ns) else d.idle.made.toDouble())) keyed++
    }

    /** A finger or the mouse at a place on the picture. */
    fun touch(x: Float, y: Float, ns: Long) {
        val s = screen.road.ring(x, y)
        if (s >= 0) strike(fingersonfire.chart.Lanes.of(s, turned), ns)
    }

    private fun say(s: String, long: Double = 5.0) { news = s; newsUntil = d.seconds + long }

    private fun passed(e: Session.PassDone) {
        val clean = e.pass.clean
        arcade?.let { a -> if (clean != null && e.steady && keyed == 0 && !byKeys && a.again == 0) d.learn(id, e.pass.results.mapNotNull { it.offMs }); end(a, false); return }
        if (clean == null) { say(if (d.host.cableReady) "Nothing was heard. Is the guitar's volume up?" else d.host.cable); if (whole) finish(0.0, false); return }
        val timing = if (e.pass.speed >= 0.995 && e.steady) d.learn(id, e.pass.results.mapNotNull { it.offMs }) else null
        if (whole) { finish(clean, true); timing?.let(::say); return }
        passes += clean to e.pass.speed
        advice = e.advice
        keep(e)
        val percent = "${(clean * 100).toInt()} %"
        val name = piece
        val byHand = keyed == 0
        keyed = 0
        val counts = name != null && every && song != null && byHand
        if (counts) d.progress.pass(id, part.info.id, name, clean, e.pass.speed, e.pass.results.size)
        if (session.waiting) return
        speed = session.climb.speed
        val proof = e.pass.to > to + 0.1 && e.next == Climb.Next.AGAIN
        when (e.next) {
            Climb.Next.FASTER -> say("$percent. Up to ${percent(speed)}.")
            Climb.Next.SLOWER -> say("$percent. A little slower: ${percent(speed)}.")
            Climb.Next.SPLIT -> { from = session.from; to = session.to; piece = null; show.loop = from to to; say("Half of it for now.") }
            Climb.Next.PROOF -> say("$percent at full speed. Now in the song, from two bars before.", 8.0)
            Climb.Next.DONE -> {
                if (!counts) { out = Out.Learned(if (byHand) "That works, at full speed and in the song." else "All right with the keys. Now with a guitar."); return }
                d.progress.proof(id, part.info.id, name, true, d.host.day())
                val days = d.progress[id, part.info.id]!!.pieces.getValue(name).memory.due - d.host.day()
                out = Out.Learned("$name is learned. It comes back in $days ${if (days == 1L) "day" else "days"}.")
            }
            Climb.Next.AGAIN -> {
                if (proof && counts) d.progress.proof(id, part.info.id, name, false, d.host.day())
                say(if (proof) "$percent in the song. Once more on its own, then again." else if (clean >= Climb.CLEAN && session.climbing) "$percent. Once more like that and it speeds up." else percent)
            }
        }
        if (timing != null) say(timing, 9.0)
    }

    private fun percent(v: Double) = "${(v * 100).roundToInt()} %"

    private fun finish(clean: Double, heard: Boolean) {
        val counts = heard && song != null && every && !partial && speed >= 0.995 && keyed == 0
        val best = counts && d.progress.through(id, part.info.id, clean, score.points)
        val tip = if (heard) Coach(part).advise(session.passes)?.takeIf { it.cause != null } else null
        session.stop()
        show.ending = if (best) "record" else if (clean >= 0.995) "perfect" else if (clean >= 0.9) "clean" else "done"
        show.endAt = now
        val off = offs.takeIf { it.isNotEmpty() }?.average()
        resultAt = d.seconds + 1.6
        result = { PlayBar().result(ui, clean, score.points, score.best, off, best, tip) }
    }

    /** The guitar takes on the song's own sound, where the song says which. */
    private val songTones = song?.let { SongTones(it.tones) }

    private fun tone() {
        val t = songTones?.at(part, now) ?: return
        if (d.chain.tone != t) d.chain.tone = t
    }

    // ---- hearing the last pass again
    private class Take(val sound: FloatArray, val from: Double, val to: Double, val speed: Double)
    private var take: Take? = null
    private var hearing = false
    private var hearFrom = -1

    /** Keeps the pass that has just ended, if it was played without a break and is not too long. */
    private fun keep(e: Session.PassDone) {
        take = null
        val n = ((e.pass.to - e.startAt) / e.pass.speed * rate + rate * 0.4).toInt()
        if (!e.steady || n !in 1..(KEEP * rate).toInt()) return
        // The input frame at which the pass began to be heard.
        var f = e.startFrame
        repeat(3) { f -= d.heardAt(f) - e.startFrame }
        val x = FloatArray(n)
        val t = long ?: return
        val at = (f - longFrom).toLong()
        if (t.read(at, min(n.toLong(), t.end - at).toInt().coerceAtLeast(0), x)) take = Take(x, e.startAt, e.pass.to, e.pass.speed)
    }

    private fun hearBack() {
        if (hearing) { hearing = false; go(from); return }
        val t = take ?: return
        session.stop()
        val tone = d.chain.tone
        val gate = d.threshold
        d.away(null, {
            val both = FloatArray(t.sound.size * 2)
            ToneChain(rate).also { it.tone = tone; it.threshold = gate }.add(t.sound, t.sound.size, both, 1f)
            FloatArray(t.sound.size) { both[2 * it] }
        }) { x ->
            hearing = true
            hearWave = x
            hearFrom = clock.changes
            player.endLoop()
            player.speed(t.speed)
            player.play(t.from)
        }
    }
    private var hearWave: FloatArray? = null

    /** Lays the take under the song once it has started, and goes back to practising when it is over. */
    private fun hearOn() {
        if (!hearing) return
        val w = hearWave
        if (w != null) for (n in hearFrom until clock.changes) { val c = clock.change(n) ?: continue; if (c.third > 0) { player.sound(w, 1f, at = c.first, song = true); hearWave = null; break } }
        val t = take
        if (hearWave == null && !paused && (t == null || now >= t.to + 0.2)) { hearing = false; val k = take; go(from); take = k }
    }

    // ---- the part on the built-in guitar
    private var guide: Guide? = null
    private var guideLevel = 0f
    private var making = false
    private fun guideAhead() {
        if (guideLevel <= 0f) { player.guide = null; guide = null; return }
        val g = guide?.takeIf { it.speed == speed } ?: Guide(part, rate, speed).also { guide = it }
        g.level = guideLevel
        player.guide = g
        if (making) return
        val ahead = 5 * speed
        val want = g.missing(now - 0.2, now + ahead) + if (looping || !exploring && !whole) g.missing(from - 2, min(to, from + ahead)) else emptyList()
        if (want.isEmpty()) { g.forget(min(now, from) - 5, max(now + 30, if (whole) 0.0 else to)); return }
        making = true
        d.away(null, { want.distinct().take(24).forEach(g::make) }) { making = false }
    }

    private fun levels(): List<Level> {
        val out = ArrayList<Level>()
        val s = d.settings
        if (song != null && mix.stems.size > 1) mix.stems.indices.forEach { out += Level(song.stems[it], mix.gains[it], 1.5f) }
        else { out += Level("Song", s.songLevel, 1.5f) }
        out += Level("Guide: the ${part.info.name.lowercase()} part", guideLevel, 1.5f)
        if (s.hearGuitar) out += Level("You", s.guitarLevel, 1.5f)
        if (song != null && mix.stems.size == 1) out += Level("", 0f, 0f, "This song is one recording, so its guitar cannot be turned down by itself.")
        return out
    }

    private fun level(k: Int, v: Float) {
        val stems = if (song != null && mix.stems.size > 1) mix.stems.size else 0
        when {
            k < stems -> mix.gains[k] = v
            stems == 0 && k == 0 -> d.change(d.settings.copy(songLevel = v))
            k == max(1, stems) -> guideLevel = v
            else -> d.change(d.settings.copy(guitarLevel = v))
        }
    }

    // ---- exploring
    private fun around(t: Double): Pair<Piece, Span>? = map.order.lastOrNull { it.second.from <= t + 0.05 } ?: map.order.firstOrNull()

    private var known: Pair<Piece, Span>? = null
    private var places: List<Place> = emptyList()
    private var place = -1
    private var others: List<Out.Other> = emptyList()

    /** When another piece begins: where else on the neck it can be played, and in which other songs it is found. */
    private fun look() {
        val here = around(now)
        if (here?.second == known?.second) return
        if (place >= 0) { place = -1; put(home, false) }
        known = here
        places = emptyList()
        others = emptyList()
        val span = here?.second ?: return
        val p = home
        val met = d.met.filterKeys { it != id }.map { it.key to it.value.second }
        d.away(null, {
            val found = met.flatMap { (song, parts) -> RiffSearch.find(p, span.firstStrike, span.endStrike, parts).map { m -> Out.Other(song, parts.indexOf(m.part), m.from) }.take(1) }
            Elsewhere.of(p, span.firstStrike, span.endStrike) to found
        }) { (a, b) -> if (known?.second == span) { places = a; others = b } }
    }

    /** Puts another part on the road at the same moment. */
    private fun put(p: Part, other: Boolean) {
        part = p
        screen.part = p
        val old = show
        show = Show(p.strikes.size)
        show.practising = old.practising; show.quiet = old.quiet; show.loop = old.loop; show.fading = old.fading; show.chosen = if (other) -1 else old.chosen; show.caption = if (other) p.info.name else old.caption
        session.stop()
        session = listener()
        guide = null
        if (other) { home = p; map = PartMap(p); ear = Capture(rate, p.info, ::played).also { it.threshold = d.threshold }; known = null; place = -1; passes.clear() }
        settle()
    }

    private fun scrub() {
        val road = Box(ui.width * 0.2f, 120 * ui.unit, ui.width * 0.6f, ui.height - 280 * ui.unit)
        val by = ui.pull(road) / ui.height * 4 + ui.wheel(road) * 0.25f
        if (by != 0f) { pause(); pausedAt = (pausedAt + by).coerceIn(0.0, part.length); show.chosen = -1 }
        if (neck) return
        ui.tapped(road)?.let { (x, y) -> screen.road.pick(x, y, now)?.let { choose(it.first) } }
    }

    private fun choose(k: Int) {
        pause()
        show.chosen = k
        val g = Guide(part, rate, 1.0)
        d.away(null, { g.wave(k) }) { player.sound(it, 0.9f) }
    }

    private fun step(by: Int) {
        pause()
        val s = part.strikes
        val k = if (show.chosen >= 0) show.chosen + by else if (by > 0) s.indexOfFirst { it.time >= pausedAt - 0.01 } else s.indexOfLast { it.time < pausedAt - 0.01 }
        if (k !in s.indices) return
        pausedAt = s[k].time
        choose(k)
    }

    private fun neckView() {
        val u = ui.unit
        lit.removeAll { d.seconds - it.third > 1.2 }
        val box = Box(ui.width * 0.34f, 126 * u, ui.width * 0.32f, ui.height - 250 * u)
        val h = song?.harmony
        Neck().draw(ui, box, Words.opens(part), { p -> h?.fit(p, now) ?: Fit.TENSION }, lit.map { Lit(it.first, it.second, (d.seconds - it.third).toFloat()) }, d.strings, d.settings.leftHanded, 0.97f)
    }

    private fun standing(): Standing {
        val h = song?.harmony?.takeIf { exploring }
        val k = show.chosen
        val about = if (exploring && k in part.strikes.indices) part.strikes[k].let { s ->
            About(Words.title(part, k), if (s.notes.size == 1) Words.place(s.notes[0]) else "Low to high: " + (0..5).joinToString(" ") { i -> s.notes.firstOrNull { it.string == i }?.let { if (it.has(fingersonfire.chart.Tech.MUTE)) "x" else "${it.fret}" } ?: "-" }, s.notes.flatMap(Words::how).distinct().take(2))
        } else null
        val here = if (exploring && song != null) around(now) else null
        val again = here?.let { (p, span) -> if (p.places.size > 1) "${p.places.indexOf(span) + 1} of ${p.places.size}. Next" else others.firstOrNull()?.let { "In ${d.met[it.song]?.first}" } }
        return Standing(
            piece ?: part.info.name, !paused, speed, session.waiting, climbing, show.fading, passes, advice, news?.takeIf { d.seconds < newsUntil },
            held?.let { "Play " + part.strikes[it].let { s -> s.shape?.name?.takeIf { n -> n.isNotBlank() } ?: s.notes.joinToString(" and ") { n -> Words.place(n) } } },
            whole, exploring, h?.chordAt(now)?.name.orEmpty(), h?.nextChord(now)?.let { (t, c) -> "then ${c.name} in %.1f s".fill((t - now) / speed) }.orEmpty(), h?.key?.name.orEmpty(), if (d.seconds - saidAt < 2.5) said else "",
            about, if (mixing) levels() else null, player.clicking, take != null, hearing,
            if (exploring && song != null) places.size else 0, if (place >= 0) "About fret ${places[place].fret}" else "", song?.parts?.takeIf { it.size > 1 }?.let { part.info.name }, again, neck, looping,
            if (song == null) "" else screen.chartTime.label(now, part.length),
        )
    }

    // ---- the arcade
    private class Ending(val failed: Boolean, val since: Double, val keys: Boolean, val stars: Int, var rows: List<Entry>, var mine: Int, val note: String, val advice: Advice?) { var saved = mine < 0; var letters = "AAA"; var cursor = 0; var told = 0 }
    private var ending: Ending? = null
    private var fallenAt = -1.0
    private var hush = false
    private var ticked = 0
    private var calledAt = -9.0
    private var gone = false
    private var rows: List<Entry> = emptyList()
    private val run get() = show.run

    /** The table that this run would go to. */
    private fun rows(a: Arcade, keys: Boolean) = Table.of(d.scores.of(id, part.info.id, a.level, keys), a.most)

    private fun call(text: String, kind: Int = 0, big: Boolean = false) { run?.let { it.call = text; it.kind = kind; it.big = big; calledAt = d.seconds } }

    private fun curtain(a: Arcade) {
        show.run = Run(a.level.label)
        show.caption = "${a.level.label} ${part.info.name}"
        rows = rows(a, byKeys)
        gone = false
        call("READY")
    }

    /** What the picture shows of the run, and the words of the moment, one after another. */
    private fun hud(a: Arcade) {
        val r = run ?: return
        r.energy = if (a.noFail || ending != null) -1f else a.energy.now
        r.low = !a.noFail && a.energy.now < fingersonfire.rules.Energy.LOW && ending == null
        r.stars = a.star
        val next = rows.lastOrNull { it.points > a.points }
        if (r.rival.isNotEmpty() && a.points > r.rivalPoints && (next == null || next.points > r.rivalPoints)) waiting += Arcade.Call("PASSED ${r.rival}")
        r.rival = next?.name.orEmpty()
        r.rivalPoints = next?.points ?: (a.points - (rows.firstOrNull()?.points ?: 0))
        if (!gone && now > (part.strikes.firstOrNull()?.time ?: 0.0) - 0.75) { gone = true; call("GO", big = true) }
        while (true) waiting += a.next() ?: break
        r.age = (d.seconds - calledAt).toFloat()
        if (r.age > 0.8 && gone && ending == null) waiting.removeFirstOrNull()?.let { c ->
            call(c.text, when (c.kind) { Arcade.Kind.STAR -> 1; Arcade.Kind.LOW -> 2; Arcade.Kind.CLEAR -> 3; else -> 0 }, c.big)
            if (c.kind == Arcade.Kind.STAR) player.sound(d.chimes.star, 0.35f)
            r.age = 0f
        }
    }
    private val waiting = ArrayDeque<Arcade.Call>()
    private var unheard = 0
    private var plugged = false

    /** Energy is gone. The song stops where it is, and the player decides. */
    private fun fall() {
        pausedAt = now
        paused = true
        fallenAt = d.seconds
        hush = false
        ticked = 0
        session.pause()
        waiting.clear()
        player.sound(d.chimes.fall, 0.6f)
    }

    /** What lies over the road during a run, and what the player makes of it. */
    private fun floor(a: Arcade, dt: Float) {
        val e = ending
        if (e != null) { if (d.seconds > e.since) { over(a, e); run?.over = true }; return }
        val bar = ArcadeBar()
        if (fallenAt >= 0) {
            val gone = d.seconds - fallenAt
            // A strum goes on too, once the last one has died away.
            if (gone > 0.6 && d.level < 0.05f) hush = true
            val strummed = hush && d.level > 0.2f && !byKeys
            if (gone.toInt() > ticked) { ticked = gone.toInt(); player.sound(d.chimes.tick, 0.4f) }
            val w = if (gone > 0.35) bar.fallen(ui, 10 - gone, if (byKeys || !d.host.cableReady) "Enter to go on" else "Strum to go on") else null
            when {
                w == ArcadeBar.Wish.GoOn || strummed -> { a.goOn(); fallenAt = -1.0; show.score = 0; show.streak = 0; show.driving = false; show.charge = 0f; show.times = 1; call("AGAIN", big = true); resume() }
                w == ArcadeBar.Wish.Over || gone >= 10 -> end(a, true)
            }
            return
        }
        if (paused) {
            when (bar.paused(ui)) { ArcadeBar.Wish.GoOn -> resume(); ArcadeBar.Wish.Again -> anew(a); ArcadeBar.Wish.Leave -> out = Out.Leave; else -> {} }
            return
        }
        barShown += ((if (d.seconds - d.pointerAt < 3) 1f else 0f) - barShown) * (1 - exp(-dt * 10))
        // A cable that falls out is nobody's fault.
        if (d.host.cableReady) plugged = true else if (plugged && !byKeys) { plugged = false; pause() }
        if (bar.playing(ui, barShown) == ArcadeBar.Wish.Pause) pause()
    }

    /** The run is over: because the song is, or because energy is. */
    private fun end(a: Arcade, failed: Boolean) {
        fallenAt = -1.0
        val keys = byKeys || keyed > 0
        val heard = a.judged > 0
        val stars = if (failed || !heard) 0 else if (a.gold) 6 else a.star.toInt()
        val rows = rows(a, keys)
        val mine = if (a.noFail || !heard) -1 else Table.place(rows, a.points)
        val clean = clean(a)
        if (a.level == Hard.EXPERT && !failed && !keys && a.again == 0 && heard) d.progress.through(id, part.info.id, clean / 100.0, a.score.points)
        val tip = if (heard) Coach(part).advise(session.passes)?.takeIf { it.cause != null } else null
        val note = when { !heard -> if (byKeys) "Not a key was struck. The keys 1 to 6 are the six strings, the low one first." else if (d.host.cableReady) "Nothing was heard. Is the guitar's volume up?" else d.host.cable; a.noFail -> "Played with no fail: this one stays off the table."; a.gold -> "Every single note."; failed -> "Practise it, or take a lower level: energy holds there with fewer hits."; stars in 1..4 && a.again == 0 -> "%,d more points for the next star.".fill(a.toNext); else -> "" }
        session.stop()
        ending = Ending(failed, d.seconds + if (failed) 0.3 else 1.8, keys, stars, if (mine < 0) rows else (rows.take(mine) + Entry(d.scores.letters, a.points, stars, clean) + rows.drop(mine)).take(Table.SIZE), mine, note, tip).also { it.letters = d.scores.letters }
        if (!failed) { show.ending = if (mine == 0) "record" else if (a.gold) "perfect" else if (stars >= 4) "clean" else "done"; show.endAt = now; call(if (a.gold) "FLAWLESS" else if (stars >= 4) "BLAZING" else if (stars >= 2) "DONE" else "MADE IT", if (stars >= 4) 1 else 0, true) }
        ui.focus = if (mine >= 0) "save" else "again"
    }

    private fun clean(a: Arcade) = if (a.judged == 0) 0 else a.hits * 100 / a.judged

    private fun over(a: Arcade, e: Ending) {
        val age = (d.seconds - e.since).toFloat()
        // Each star is heard as it lands.
        if (e.told < min(5, e.stars) && age * 2.2f - 0.4f > e.told) { e.told++; player.sound(d.chimes.star, 0.4f) }
        fun n(vararg g: Grade) = g.sumOf { a.grades[it.ordinal] }
        val title = if (e.failed) "GAME OVER" else if (a.gold) "FLAWLESS" else if (e.mine == 0) "TOP OF THE TABLE" else if (e.mine > 0) "A NEW HIGH SCORE" else if (a.judged == 0) "NOTHING HEARD" else "DONE"
        val w = ArcadeBar().result(ui, ArcadeBar.End(title, a.points, e.stars, clean(a), listOf("blazing" to n(Grade.BLAZING), "great" to n(Grade.GREAT), "good" to n(Grade.GOOD, Grade.LOOSE), "missed" to n(Grade.MISSED, Grade.WRONG), "% hit" to clean(a)), a.score.best, a.cleared, e.rows, e.mine, e.letters.takeIf { !e.saved }, e.note, e.advice, age, "${a.level.label}, ${part.info.name}, ${if (e.keys) "keys" else "guitar"}"))
        when (w) {
            is ArcadeBar.Wish.Letter -> { spell(e, e.letters.replaceRange(w.k, w.k + 1, ALPHABET[(ALPHABET.indexOf(e.letters[w.k]) + w.by + ALPHABET.length) % ALPHABET.length].toString())); e.cursor = w.k }
            ArcadeBar.Wish.Save -> { save(a, e); player.sound(if (e.mine == 0) d.chimes.record else d.chimes.enter, 0.5f); ui.focus = "again" }
            ArcadeBar.Wish.Again -> { save(a, e); anew(a) }
            ArcadeBar.Wish.Leave -> { save(a, e); out = Out.Leave }
            is ArcadeBar.Wish.Follow -> { save(a, e); arcade = null; ending = null; show.ending = ""; follow(w.advice, true) }
            else -> {}
        }
    }

    private fun spell(e: Ending, s: String) { e.letters = s; e.rows = e.rows.mapIndexed { k, r -> if (k == e.mine) r.copy(name = s) else r } }

    /** A score is never lost for want of a name. */
    private fun save(a: Arcade, e: Ending) { if (e.saved) return; e.saved = true; d.scores.add(id, part.info.id, a.level, e.keys, e.rows[e.mine]) }

    /** The same again from the start. */
    private fun anew(a: Arcade) { arcade = Arcade(part, a.level, a.noFail); ending = null; fallenAt = -1.0; waiting.clear(); show.ending = ""; replay(from) }

    /** Letters are being typed. */
    val spelling get() = ending.let { it != null && !it.saved && d.seconds > it.since }

    /** A letter from the keyboard, or a backspace. */
    fun type(c: Char) {
        val e = ending?.takeIf { spelling } ?: return
        if (c == '\b') { e.cursor = max(0, e.cursor - 1); return }
        val u = c.uppercaseChar()
        if (u !in ALPHABET || e.cursor > 2) return
        spell(e, e.letters.replaceRange(e.cursor, e.cursor + 1, u.toString()))
        e.cursor++
    }

    /** How the arcade run stands, for tests. */
    internal val standing get() = arcade

    private var climbing = true

    /** Where a string's ring lies on the picture, for a simulated finger. */
    internal fun ringAt(string: Int): Pair<Float, Float> { for (y in d.height * 6 / 10 until d.height * 9 / 10 step 5) for (x in 0 until d.width step 9) if (screen.road.ring(x.toFloat(), y.toFloat()) == string) return x + 20f to y + 20f; return -1f to -1f }

    /** The light the flash limiter believes to have let through, by cell of its map. */
    internal fun guess(k: Int) = screen.road.guard.guess(k)

    /** Where the song is at an output frame, for a simulated guitarist. */
    internal fun songAt(frame: Double) = clock.at(frame)

    /** The beat nearest to [t]. */
    private fun snap(t: Double) = part.beats.minByOrNull { abs(it.time - t) }?.time ?: t

    private fun turn(t: Turn) {
        when (t) {
            Turn.Leave -> out = Out.Leave
            Turn.Pause -> if (held != null) session.skip() else if (paused) resume() else pause()
            Turn.Skip -> session.skip()
            Turn.Again -> { result = null; show.ending = ""; replay(from) }
            Turn.WholeSong -> { whole = true; piece = null; exploring = false; looping = false; from = 0.0; to = part.length; replay(0.0) }
            is Turn.Speed -> {
                speed = t.to
                if (exploring) player.speed(speed) else session.speed(speed)
            }
            is Turn.Waiting -> { session.waiting = t.on; if (!t.on && held != null) session.skip() }
            is Turn.Climb -> { climbing = t.on; session.climbing = t.on }
            is Turn.Fading -> show.fading = t.on
            is Turn.Click -> player.clicking = t.on
            is Turn.Follow -> follow(t.advice)
            Turn.Swap -> swap()
            Turn.HearBack -> hearBack()
            Turn.Sound -> mixing = !mixing
            is Turn.Level -> level(t.k, t.to)
            is Turn.Loop -> {
                val a = snap(t.from * part.length); val b = snap(t.to * part.length)
                if (b - a < Player.MIN_LOOP * 2) return
                show.loop = a to b
                if (!t.done) return
                // One of the song's own pieces, if it is nearly that.
                piece = map.order.firstOrNull { abs(it.second.from - a) < 0.3 && abs(it.second.to - b) < 0.3 }?.first?.name
                from = a; to = b; whole = false; looping = true; passes.clear(); go(a)
            }
            is Turn.Jump -> jump(t.to * part.length)
            is Turn.Piece -> { val k = map.order.indexOfLast { it.second.from <= now + 0.05 }; map.order.getOrNull(k + t.by)?.let { jump(it.second.from) } }
            is Turn.Step -> step(t.by)
            Turn.Elsewhere -> if (places.isNotEmpty()) { place = if (place + 1 >= places.size) -1 else place + 1; put(if (place < 0) home else places[place].part, false) }
            Turn.Neck -> neck = !neck
            Turn.Instrument -> { val s = song ?: return; at = (at + 1) % s.parts.size; val t0 = now; put(s.parts[at], true); say(part.info.name); if (!paused) { looping = false; go(t0) } }
            Turn.NextPlace -> { val h = around(now) ?: return; val p = h.first.places; if (p.size > 1) jump(p[(p.indexOf(h.second) + 1) % p.size].from) else others.firstOrNull()?.let { out = it } }
            Turn.Round -> { looping = !looping; if (looping) around(now)?.second?.let { from = it.from; to = it.to }; show.loop = if (looping) from to to else null; if (!paused) { if (looping) player.loop(from, to) else player.endLoop() } }
        }
    }

    /** Keys that do one thing, whether the bar is there to be seen or not. */
    fun quick(q: Game.Quick) {
        if (result != null) return
        if (arcade != null) { if (q == Game.Quick.STOP_AND_GO && ending == null && fallenAt < 0) { if (paused) resume() else pause() } else if (q == Game.Quick.STOP_AND_GO) ui.key(Go.PRESS); return }
        fun to(by: Int) = Turn.Speed(((speed * 20).roundToInt() + by).coerceIn(5, 30) / 20.0)
        when (q) {
            Game.Quick.STOP_AND_GO -> turn(Turn.Pause)
            Game.Quick.BACK_A_NOTE -> turn(if (exploring) Turn.Step(-1) else Turn.Piece(-1))
            Game.Quick.ON_A_NOTE -> turn(if (exploring) Turn.Step(1) else Turn.Piece(1))
            Game.Quick.SLOWER -> turn(to(-1))
            Game.Quick.FASTER -> turn(to(1))
            Game.Quick.LOOP -> if (exploring) turn(Turn.Round)
            Game.Quick.SOUND -> turn(Turn.Sound)
        }
    }

    private fun restart(t: Double) { keyed = 0; score = Score(); offs.clear(); show = Show(part.strikes.size).also { it.fading = show.fading }; partial = false; now = t; go(t) }

    private fun jump(t: Double) {
        val s = around(t)
        if (exploring) {
            show.chosen = -1
            if (looping && s != null) { from = s.second.from; to = s.second.to; show.loop = from to to }
            if (paused) pausedAt = t else go(t)
        } else if (whole) { partial = true; now = t; go(t); partial = true }
        else if (s != null) { from = s.second.from; to = s.second.to; piece = s.first.name; passes.clear(); go(from) }
    }

    private fun swap() {
        val t = now
        if (exploring) {
            if (!looping) around(t)?.let { from = it.second.from; to = it.second.to; piece = it.first.name } ?: return
            exploring = false; whole = false; neck = false
            if (d.host.cableReady && !Change(d.strung(part.info.bass), Strung.of(part), part.used).none) say("This part is ${Strung.of(part).said(part.info.bass)}, and your guitar was last ${d.strung(part.info.bass).said(part.info.bass)}.", 9.0)
            show = Show(part.strikes.size).also { it.fading = show.fading }
            speed = min(1.0, speed)
            go(from)
        } else { looping = !whole; exploring = true; passes.clear(); go(t) }
    }

    /** Does what the coach suggests: the smaller stretch, the lower speed, and the help that fits the cause. */
    private fun follow(a: Advice, anew: Boolean = false) {
        if (abs(a.from - from) > 0.05 || abs(a.to - to) > 0.05) piece = null
        val was = anew || result != null
        result = null
        show.ending = ""
        whole = false; looping = true
        from = a.from; to = a.to; speed = a.speed
        passes.clear()
        if (was) restart(from) else go(from)
        if (a.cause == Cause.RUSHING || a.cause == Cause.DRAGGING) player.clicking = true
        if (a.cause == Cause.WRONG_FRET || a.cause == Cause.WRONG_STRING) session.waiting = true
    }

    // Explicit replays count, but seeks, automatic practice loops and resumes do not.
    private fun replay(t: Double) { restart(t); if (song != null) d.catalog.played(id) }

    // Last, so that everything above has its first value.
    init {
        settle()
        go(startAt)
        d.onAir = player
        if (song != null) d.catalog.played(id)
    }

    private companion object {
        /** The longest pass that can be heard again, in seconds. */
        const val KEEP = 60.0
        const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    }
}
